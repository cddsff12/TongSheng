package com.tongsheng.app.pipeline

import android.util.Log
import com.tongsheng.app.AppContainer
import com.tongsheng.app.asr.AsrException
import com.tongsheng.app.data.UtteranceEntity
import com.tongsheng.app.translate.TranslateException
import com.tongsheng.app.tts.TtsException
import com.tongsheng.app.audio.WavUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 核心流水线 —— 整个 App 的大脑。
 *
 * ```
 * 麦克风 16kHz PCM
 *   ↓ AudioRecorder（独立线程，绝不阻塞）
 *   ↓ SpeechSegmenter（能量 VAD，静音 420ms 断句）
 *   ↓ Channel（把采集和处理解耦）
 *   ↓ ASR（/audio/transcriptions）
 *   ↓ 说话人判定（含汉字 = 我/中文，否则 = 对方/英文）
 *   ↓ 翻译（/chat/completions，带最近 6 句上下文）
 *   ├→ 数据库（历史记录）
 *   └→ 气泡上屏 + TTS
 *        ├→ 中文译文 → 蓝牙耳机
 *        └→ 英文译文 → 手机外放
 * ```
 *
 * ## 三个决定成败的机制
 *
 * ### 1. 采集与处理解耦（[onChunk] → [segments]）
 * 采集在 AudioRecorder 的独立线程里跑，**一阻塞缓冲就溢出、声音就丢**。
 * 所以采集线程只做一件事：把断好的句子 `trySend` 进 Channel。
 * 识别和翻译在另一个协程里串行消费，慢一点也没关系，队列会兜着。
 *
 * ### 2. 回声自激防护（[muteUntil]）
 * 外放英文时，麦克风会把自己的声音再收进去 → 识别成英文 → 翻成中文 → 再播 → 死循环。
 * 防护办法：播报前直接闭麦（muteUntil = MAX），播报完再躲 250ms 尾音，然后清 VAD 状态。
 * **副作用：外放期间用户插话会被丢弃。** 自然对话本来就轮流说，影响可控。
 *
 * ### 3. 说话人判定靠字符集
 * 不区分声纹，只看识别出的文本里有没有汉字。准确率约 90%，
 * 判错时用户点「⇄」手动指定下一句是谁说的。
 */
class PipelineManager(private val container: AppContainer) {

    companion object {
        private const val TAG = "Pipeline"

        /**
         * 回声尾音静音时长。
         *
         * 外放结束后再闭麦这么久，躲掉扬声器的余响和房间混响。
         * 250ms 是保守值 —— 实测如果还会自激（听到自己刚说的话被再翻一遍），
         * 把它加大到 400~600。
         */
        private const val ECHO_TAIL_MS = 250L

        /** 喂给翻译做上下文的历史句数 */
        private const val HISTORY_SIZE = 6

        /** 界面上最多留多少条气泡，防止长时间对话吃爆内存 */
        private const val MAX_BUBBLES = 200

        /** 模型判断「没听清」时返回的标记 */
        private const val NO_SPEECH_MARK = "-"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ------------------------------------------------------------------
    // 对外暴露的状态
    // ------------------------------------------------------------------

    private val _state = MutableStateFlow<PipelineState>(PipelineState.Idle)
    val state: StateFlow<PipelineState> = _state.asStateFlow()

    /** 当前会话的气泡，新→旧？不，旧→新，UI 直接顺序渲染并滚到底 */
    private val _utterances = MutableStateFlow<List<Utterance>>(emptyList())
    val utterances: StateFlow<List<Utterance>> = _utterances.asStateFlow()

    /** 顶部状态条文字：「聆听中…」「识别中…」「翻译中…」「播报中…」 */
    private val _status = MutableStateFlow("待机")
    val status: StateFlow<String> = _status.asStateFlow()

    /** 一次性提示（错误、警告），UI 弹出后调 [consumeNotice] 清掉 */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    // ------------------------------------------------------------------
    // 内部状态
    // ------------------------------------------------------------------

    private var mode: Mode = Mode.FACE_TO_FACE

    /** 断好的句子从这里流向消费者。每次 start 重建，避免上一轮残留 */
    private var segments: Channel<ShortArray> = Channel(Channel.BUFFERED)

    private var consumerJob: Job? = null

    @Volatile
    private var running = false

    @Volatile
    private var paused = false

    /**
     * 闭麦截止时间（毫秒时间戳）。当前时间小于它就丢弃麦克风数据。
     * 用 Long.MAX_VALUE 表示「无限期闭麦，等我播完」。
     */
    @Volatile
    private var muteUntil: Long = 0L

    /** 用户手动指定的下一句说话人，用完即清 */
    @Volatile
    private var manualSpeaker: Speaker? = null

    /** 最近几句，给翻译做上下文 */
    private val history = ArrayDeque<Utterance>()

    // ==================================================================
    // 生命周期
    // ==================================================================

    /** 开始工作。返回 false 表示麦克风打不开。 */
    fun start(mode: Mode): Boolean {
        if (running) return true

        val s = container.settings.value
        if (!s.ready) {
            _notice.value = "还没配置翻译服务。点右上角齿轮，填上 API Key 才能用。"
            _state.value = PipelineState.Idle
            return false
        }

        this.mode = mode
        segments = Channel(Channel.BUFFERED)
        muteUntil = 0L
        manualSpeaker = null
        paused = false

        _state.value = PipelineState.Starting

        val ok = container.recorder.start { chunk -> onChunk(chunk) }
        if (!ok) {
            _state.value = PipelineState.Failed("麦克风打开失败，请检查录音权限")
            return false
        }

        running = true
        _state.value = PipelineState.Running(mode)
        _status.value = if (mode == Mode.LISTEN) "在听" else "聆听中…"

        // 预热 TTS，省掉第一句话的额外等待
        scope.launch {
            runCatching { container.currentTts().prepare() }
        }

        startConsumer()
        return true
    }

    /**
     * 暂停。会真的把麦克风关掉 —— 一是省电，二是让用户确信「真的没在录」。
     * 恢复时重新开麦。
     */
    fun pause() {
        if (!running || paused) return
        paused = true
        container.recorder.stop()
        container.segmenter.reset()
        _state.value = PipelineState.Paused
        _status.value = "已暂停"
    }

    /** 从暂停恢复 */
    fun resume() {
        if (!running || !paused) return
        val ok = container.recorder.start { chunk -> onChunk(chunk) }
        if (!ok) {
            _state.value = PipelineState.Failed("麦克风恢复失败，请检查录音权限")
            running = false
            return
        }
        paused = false
        muteUntil = 0L
        container.segmenter.reset()
        _state.value = PipelineState.Running(mode)
        _status.value = if (mode == Mode.LISTEN) "在听" else "聆听中…"
    }

    /** 完全停止，释放麦克风。 */
    fun stop() {
        running = false
        paused = false
        muteUntil = 0L

        container.recorder.stop()
        container.segmenter.reset()
        container.router.stopCurrent()

        consumerJob?.cancel()
        consumerJob = null
        segments.close()

        history.clear()
        _state.value = PipelineState.Idle
        _status.value = "待机"
    }

    /** 页面销毁时调，彻底清干净 */
    fun destroy() {
        stop()
        // scope 是 CoroutineScope，cancelChildren 是 Job 的扩展，得先取出 Job
        scope.coroutineContext[Job]?.cancelChildren()
    }

    fun consumeNotice() {
        _notice.value = null
    }

    // ==================================================================
    // 采集侧：必须极快返回
    // ==================================================================

    /**
     * 麦克风每 20ms 回调一次。
     *
     * ⚠️ 这个方法跑在采集线程上，**里面任何耗时操作都会导致丢音**。
     * 只允许：判断闭麦、喂断句器、丢进 Channel。
     */
    private fun onChunk(chunk: ShortArray) {
        if (!running || paused) return

        // 回声防护第一道：闭麦期间直接丢，连断句器都不喂
        if (System.currentTimeMillis() < muteUntil) return

        val completed = container.segmenter.feed(chunk)
        for (pcm in completed) {
            // 用 trySend 而不是 send：宁可丢一句，也绝不能阻塞采集线程
            segments.trySend(pcm)
        }
    }

    // ==================================================================
    // 处理侧：串行消费
    // ==================================================================

    private fun startConsumer() {
        consumerJob = scope.launch {
            try {
                for (pcm in segments) {
                    try {
                        process(pcm)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "处理单句时未捕获异常", e)
                        _notice.value = "处理失败：${e.message ?: "未知错误"}"
                    }
                }
            } catch (e: CancellationException) {
                // 正常退场
            }
        }
    }

    /** 处理一句话：识别 → 判人 → 翻译 → 上屏 → 落库 → 播报 */
    private suspend fun process(pcm: ShortArray) {
        val s = container.settings.value

        // ---- 1. 识别 ----
        _status.value = "识别中…"
        val wav = WavUtils.encode(pcm)

        val asrText = try {
            container.asr.transcribe(wav).text.trim()
        } catch (e: AsrException) {
            reportFailure("识别失败", e.message)
            _status.value = "聆听中…"
            return
        }

        // 模型判断这段是噪音
        if (asrText.isBlank() || asrText == NO_SPEECH_MARK) {
            _status.value = if (mode == Mode.LISTEN) "在听" else "聆听中…"
            return
        }

        // ---- 2. 判断谁在说话 ----
        val speaker = manualSpeaker ?: autoDetectSpeaker(asrText)
        manualSpeaker = null // 手动指定只用一次

        val from = if (speaker == Speaker.ME) Lang.ZH else Lang.EN
        val to = from.opposite

        // ---- 3. 翻译 ----
        _status.value = "翻译中…"
        val translated = try {
            container.translator.translate(asrText, from, to, history.toList()).text
        } catch (e: TranslateException) {
            // 翻译失败也要把原文显示出来，让用户知道至少听到了什么
            val failed = Utterance(
                speaker = speaker,
                sourceText = asrText,
                translatedText = "",
                from = from,
                to = to,
                failed = true,
                errorMessage = e.message,
            )
            addBubble(failed)
            reportFailure("翻译失败", e.message)
            _status.value = "聆听中…"
            return
        }

        val utt = Utterance(
            speaker = speaker,
            sourceText = asrText,
            translatedText = translated,
            from = from,
            to = to,
        )

        // ---- 4. 上屏 + 落库 ----
        addBubble(utt)
        appendHistory(utt)
        withContext(Dispatchers.IO) {
            runCatching { container.dao.insert(UtteranceEntity.from(utt)) }
        }

        // ---- 5. 播报 ----
        val speakable = translated.isNotBlank() && translated.trim() != NO_SPEECH_MARK
        if (s.speakEnabled && speakable) {
            speak(utt, s)
        } else {
            _status.value = if (mode == Mode.LISTEN) "在听" else "聆听中…"
        }
    }

    /**
     * 播报一句话，并处理回声防护。
     *
     * 顺序很关键，别改：
     * 1. 要外放 → 立刻无限期闭麦 + 清 VAD
     * 2. 等播完（TTS 的 speak 是挂起函数，播完才返回）
     * 3. 再闭麦 250ms 躲尾音
     * 4. 再清一次 VAD，防止半句残留和新话粘一起
     */
    private suspend fun speak(u: Utterance, s: com.tongsheng.app.data.Settings) {
        val target = u.outputTarget

        // 要播到外放，或者根本没有私密设备（耳机会被降级成外放）→ 都必须闭麦
        val mustMute = target == OutputTarget.SPEAKER || !container.router.hasPrivateOutput()

        if (mustMute) {
            muteUntil = Long.MAX_VALUE
            container.segmenter.reset()
        }

        _status.value = "播报中…"
        try {
            val engine = container.currentTts(s)
            engine.speed = s.ttsSpeed
            engine.speak(u.translatedText, u.to, target)
        } catch (e: TtsException) {
            // 播报失败不致命，字幕已经上屏了
            Log.w(TAG, "播报失败：${e.message}")
            _notice.value = e.message
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "播报异常", e)
            _notice.value = "播报失败：${e.message ?: "未知错误"}"
        } finally {
            if (mustMute) {
                muteUntil = System.currentTimeMillis() + ECHO_TAIL_MS
                container.segmenter.reset()
            }
            _status.value = if (mode == Mode.LISTEN) "在听" else "聆听中…"
        }
    }

    // ==================================================================
    // 说话人判定
    // ==================================================================

    /**
     * 靠字符集判断谁在说话。
     *
     * 有汉字 → 我说的中文；没有 → 对方说的英文。
     *
     * 为什么不做声纹：V1 太重。声纹注册要用户先念几段话，
     * 识别还要额外模型和算力，而准确率在嘈杂环境反而不如字符集。
     * 字符集法的错判场景很集中（中英混说、专有名词），
     * 用户点一下就纠正了，成本远低于声纹。
     */
    private fun autoDetectSpeaker(text: String): Speaker =
        if (containsCjk(text)) Speaker.ME else Speaker.OTHER

    private fun containsCjk(text: String): Boolean = text.any { c ->
        val code = c.code
        code in 0x4E00..0x9FFF ||   // CJK 统一表意文字
            code in 0x3400..0x4DBF || // 扩展 A
            code in 0xF900..0xFAFF    // 兼容表意文字
    }

    /**
     * 「⇄ 手动切换」：指定下一句是谁说的。
     * 判错时用这个纠正，只对下一句生效。
     */
    fun toggleNextSpeaker() {
        val current = manualSpeaker ?: _utterances.value.lastOrNull()?.speaker
        val next = when (current) {
            Speaker.ME -> Speaker.OTHER
            Speaker.OTHER -> Speaker.ME
            null -> Speaker.OTHER
        }
        manualSpeaker = next
        _notice.value = if (next == Speaker.ME) {
            "下一句会当作你说的（中文）"
        } else {
            "下一句会当作对方说的（英文）"
        }
    }

    // ==================================================================
    // 会话记录
    // ==================================================================

    private fun addBubble(u: Utterance) {
        val list = _utterances.value.toMutableList()
        list.add(u)
        // 只保留最近 N 条
        if (list.size > MAX_BUBBLES) {
            list.subList(0, list.size - MAX_BUBBLES).clear()
        }
        _utterances.value = list
    }

    private fun appendHistory(u: Utterance) {
        if (u.failed || u.translatedText.isBlank()) return
        history.addLast(u)
        while (history.size > HISTORY_SIZE) history.removeFirst()
    }

    fun clearBubbles() {
        _utterances.value = emptyList()
        history.clear()
    }

    /** 把本次会话写过的记录也存进历史库（已经在 process 里逐条存了，这里不用做事） */
    fun flushToDb() = Unit

    // ==================================================================
    // 错误上报
    // ==================================================================

    /**
     * 上报失败。文案统一走「说人话」原则：
     * 标题告诉用户哪一步挂了，正文告诉他能怎么办。
     */
    private fun reportFailure(prefix: String, detail: String?) {
        val msg = if (detail.isNullOrBlank()) "处理失败" else "$prefix：$detail"
        _notice.value = msg
        Log.w(TAG, msg)
    }
}

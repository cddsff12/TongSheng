package com.tongsheng.app.audio

import kotlin.math.sqrt

/**
 * 断句器（能量 VAD）。
 *
 * 干的事很简单：一直收到 PCM 小块，判断「这句话说完了没有」，
 * 说完了就把整句音频吐出来交给 ASR。
 *
 * 为什么不用现成的 VAD 模型：这里只要「有没有声音」，不需要「是不是人声」。
 * 能量阈值足够用，而且零依赖、零延迟、不吃电。
 *
 * ## 两个参数最影响手感（实测时优先调这两个）
 *
 * - [silenceHoldMs]：静音多久算一句说完。**当前 420ms**。
 *   调小 → 反应快，但容易把一句话切成两半；
 *   调大 → 断句准，但延迟上升。
 *   中文说话句间停顿通常 300~500ms，420 是个折中值。
 *
 * - [energyThreshold]：多大声算「在说话」。当前 500（RMS 值，PCM16 满量程 32767）。
 *   环境嘈杂调高，离麦克风远调低。
 */
class SpeechSegmenter(
    private val sampleRate: Int = AudioRecorder.SAMPLE_RATE,
    val silenceHoldMs: Int = 420,
    /** 太短的片段当噪声丢掉，避免咳一声也去调接口 */
    private val minSpeechMs: Int = 240,
    /** 单句上限，防止用户一直说不停导致内存和延迟失控 */
    private val maxSpeechMs: Int = 15_000,
    /** 预卷：把开口前的一小段也带上，避免第一个字被削掉 */
    private val preRollMs: Int = 200,
    private val energyThreshold: Double = 500.0,
) {

    private val silenceHoldSamples = silenceHoldMs * sampleRate / 1000
    private val minSpeechSamples = minSpeechMs * sampleRate / 1000
    private val maxSpeechSamples = maxSpeechMs * sampleRate / 1000
    private val preRollSamples = preRollMs * sampleRate / 1000

    /** 当前这句话的样本 */
    private val current = ArrayList<Short>(sampleRate)

    /** 预卷环形缓冲，保存开口前的声音 */
    private val preRoll = ArrayDeque<Short>()

    private var silenceRun = 0
    private var inSpeech = false

    /**
     * 喂一小块音频，返回本次凑齐的完整句子（可能 0 句，也可能 1 句）。
     */
    fun feed(chunk: ShortArray): List<ShortArray> {
        if (chunk.isEmpty()) return emptyList()

        val rms = rms(chunk)
        val voiced = rms > energyThreshold

        if (!inSpeech) {
            // 还没开始说话：维护预卷缓冲
            for (s in chunk) {
                preRoll.addLast(s)
                if (preRoll.size > preRollSamples) preRoll.removeFirst()
            }
            if (!voiced) return emptyList()

            // 检测到开口：把预卷倒进当前句
            inSpeech = true
            current.clear()
            current.addAll(preRoll)
            preRoll.clear()
            current.addAll(chunk.toList())
            silenceRun = 0
            return emptyList()
        }

        // 已经在说话
        current.addAll(chunk.toList())

        if (voiced) {
            silenceRun = 0
        } else {
            silenceRun += chunk.size
        }

        // 超长强制断句，防止一直说个不停
        if (current.size >= maxSpeechSamples) {
            return listOf(finish(trimTail = false))
        }

        // 静音够久了 → 一句结束
        if (silenceRun >= silenceHoldSamples) {
            if (current.size - silenceRun < minSpeechSamples) {
                // 太短，当噪声丢弃
                resetInternal()
                return emptyList()
            }
            return listOf(finish(trimTail = true))
        }
        return emptyList()
    }

    /** 取出当前句并复位。trimTail=true 时切掉尾部静音。 */
    private fun finish(trimTail: Boolean): ShortArray {
        val end = if (trimTail) {
            (current.size - silenceRun).coerceAtLeast(0)
        } else {
            current.size
        }
        val out = ShortArray(end)
        for (i in 0 until end) out[i] = current[i]
        resetInternal()
        return out
    }

    private fun resetInternal() {
        current.clear()
        preRoll.clear()
        silenceRun = 0
        inSpeech = false
    }

    /**
     * 清空状态。
     *
     * ⚠️ 回声防护必须调用它：外放英文时麦克风会把自己的声音收进去，
     * 播完后如果不清空，残留的半句会在下一次开口时和新话粘在一起。
     */
    fun reset() = resetInternal()

    /** 当前是否处于「正在说话」状态，UI 用来显示「聆听中…」 */
    val isSpeaking: Boolean get() = inSpeech

    private fun rms(buf: ShortArray): Double {
        var sum = 0.0
        for (s in buf) {
            val v = s.toDouble()
            sum += v * v
        }
        return sqrt(sum / buf.size)
    }
}

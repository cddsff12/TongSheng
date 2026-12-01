package com.tongsheng.app.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.tongsheng.app.audio.AudioRouter
import com.tongsheng.app.pipeline.Lang
import com.tongsheng.app.pipeline.OutputTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 用手机自带 TTS 播报 —— 免费方案就走这条。
 *
 * ## 为什么不直接 tts.speak()
 * 因为 `TextToSpeech.speak()` 只会往**系统默认设备**播，没法指定「这一句走蓝牙耳机」。
 * 我们要做双路分离，就必须自己控制输出设备。
 *
 * 所以路线是：**先合成成 WAV 文件 → 再用 MediaPlayer 指定设备播放**。
 * 多一次落盘 IO，换来的是路由可控，这个交换在面对面场景里非常值。
 *
 * ## 已知问题
 * 部分手机没装中文语音包，`setLanguage` 会返回 LANG_MISSING_DATA，表现是「没声音」。
 * 这时给用户的提示是「设置里换云端语音」，而不是静默失败。
 */
class SystemTtsEngine(
    private val context: Context,
    private val router: AudioRouter,
) : TtsEngine {

    companion object {
        private const val TAG = "SystemTts"

        /** 合成一句最多等这么久，超时说明引擎卡死了 */
        private const val SYNTH_TIMEOUT_MS = 15_000L

        /** TTS 引擎初始化最多等这么久 */
        private const val INIT_TIMEOUT_MS = 8_000L
    }

    override var speed: Float = 1.0f

    private var tts: TextToSpeech? = null
    private var ready = false
    private val initLock = Mutex()

    /** 正在等待合成结果的句子：utteranceId → 完成信号 */
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    override suspend fun prepare() {
        ensureEngine()
    }

    private suspend fun ensureEngine(): TextToSpeech? = initLock.withLock {
        if (ready) return tts

        val initSignal = CompletableDeferred<Boolean>()
        val engine = try {
            TextToSpeech(context) { status ->
                if (!initSignal.isCompleted) initSignal.complete(status == TextToSpeech.SUCCESS)
            }
        } catch (e: Exception) {
            Log.e(TAG, "创建 TextToSpeech 失败", e)
            return null
        }

        val ok = withTimeoutOrNull(INIT_TIMEOUT_MS) { initSignal.await() } ?: false
        if (!ok) {
            Log.e(TAG, "TTS 初始化失败或超时")
            runCatching { engine.shutdown() }
            return null
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                utteranceId?.let { pending.remove(it)?.complete(true) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                utteranceId?.let { pending.remove(it)?.complete(false) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.e(TAG, "合成出错 utteranceId=$utteranceId code=$errorCode")
                utteranceId?.let { pending.remove(it)?.complete(false) }
            }
        })

        tts = engine
        ready = true
        return engine
    }

    override suspend fun speak(text: String, lang: Lang, target: OutputTarget): Boolean {
        if (text.isBlank()) return true

        val engine = ensureEngine() ?: throw TtsException("语音引擎启动失败，可能是手机没有可用的语音服务")

        val locale = if (lang == Lang.ZH) Locale.SIMPLIFIED_CHINESE else Locale.US
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA ||
            langResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            throw TtsException(
                "手机没装${lang.label}语音包，播报不出来。\n" +
                    "两个办法：去手机设置里装语音包，或者在设置页打开「用云端语音」。"
            )
        }

        engine.setSpeechRate(speed.coerceIn(0.5f, 2.0f))

        // 合成到临时文件。文件名必须以 .wav 结尾，系统才会写成 WAV
        val file = File(context.cacheDir, "tts_${System.nanoTime()}.wav")
        val utteranceId = file.nameWithoutExtension

        val signal = CompletableDeferred<Boolean>()
        pending[utteranceId] = signal

        val startResult = try {
            engine.synthesizeToFile(text, Bundle(), file, utteranceId)
        } catch (e: Exception) {
            pending.remove(utteranceId)
            Log.e(TAG, "synthesizeToFile 异常", e)
            throw TtsException("语音合成失败：${e.message}")
        }

        if (startResult != TextToSpeech.SUCCESS) {
            pending.remove(utteranceId)
            file.delete()
            throw TtsException("语音合成失败（返回码 $startResult）")
        }

        val done = withTimeoutOrNull(SYNTH_TIMEOUT_MS) { signal.await() } ?: false
        pending.remove(utteranceId)

        if (!done) {
            file.delete()
            throw TtsException("语音合成超时，这句话没能念出来")
        }

        return try {
            router.play(file, target)
        } finally {
            file.delete()
        }
    }

    override fun release() {
        pending.values.forEach { if (!it.isCompleted) it.complete(false) }
        pending.clear()
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        ready = false
    }
}

package com.tongsheng.app.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log

/**
 * 麦克风采集。
 *
 * 三条铁律，改之前先想清楚：
 *
 * 1. **采集循环必须跑在独立线程里，绝不能被阻塞。**
 *    一旦被阻塞，AudioRecord 的内部缓冲就溢出，声音直接丢，而且丢了补不回来。
 *    所以这里用裸 Thread，不用协程调度器——协程调度器线程池被占满时还是会被拖住。
 *
 * 2. **音源用 MIC，不用 VOICE_COMMUNICATION。**
 *    用 VOICE_COMMUNICATION 会让系统进入通话模式，把蓝牙 A2DP（高清音乐通道）
 *    压成 HFP（窄带通话通道），耳机音质会明显变差，尤其放中文译文时很难听。
 *    代价是系统不再自动帮你做回声消除，所以下面手动开 AEC / NS。
 *
 * 3. **采集格式固定 16kHz / 单声道 / PCM16。**
 *    这是 Whisper 系 ASR 的原生格式，也最省流量。改采样率要同步改 WAV 头和断句阈值。
 */
class AudioRecorder {

    companion object {
        private const val TAG = "AudioRecorder"

        /** ASR 通用采样率，别改 */
        const val SAMPLE_RATE = 16_000

        /** 每次读 20ms，够细，延迟低 */
        private const val CHUNK_MS = 20
    }

    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    val isRunning: Boolean get() = running

    /**
     * 开始采集。
     *
     * @param onChunk 每 20ms 回调一次 PCM 数据。**这个回调里不要做耗时操作**，
     *                只做「丢给断句器」这一件事。
     * @return 是否成功启动。麦克风被占用或没权限时返回 false。
     */
    @SuppressLint("MissingPermission")
    fun start(onChunk: (ShortArray) -> Unit): Boolean {
        if (running) return true

        val chunkSamples = SAMPLE_RATE / 1000 * CHUNK_MS
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            Log.e(TAG, "getMinBufferSize 返回 $minBuf，设备不支持 16k 单声道")
            return false
        }
        // 缓冲开 4 倍，留足余量给偶发的调度抖动
        val bufferBytes = minBuf * 4

        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (e: Exception) {
            Log.e(TAG, "创建 AudioRecord 失败", e)
            return false
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord 未初始化成功，可能麦克风被占用")
            rec.release()
            return false
        }

        // 手动开回声消除和降噪。设备不支持时返回 null，不影响主流程。
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
            }
        }

        record = rec
        running = true

        thread = Thread({
            val buf = ShortArray(chunkSamples)
            try {
                rec.startRecording()
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) {
                        // 只拷贝实际读到的部分，避免尾巴上的旧数据混进来
                        val data = if (n == buf.size) buf.copyOf() else buf.copyOf(n)
                        onChunk(data)
                    } else if (n < 0) {
                        Log.e(TAG, "read 返回 $n，停止采集")
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "采集循环异常", e)
            } finally {
                runCatching { rec.stop() }
            }
        }, "audio-capture").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
        return true
    }

    /** 停止采集并释放所有音频资源。可以重复调用。 */
    fun stop() {
        running = false
        thread?.let { t ->
            runCatching { t.join(800) }
        }
        thread = null

        runCatching { aec?.enabled = false; aec?.release() }
        runCatching { ns?.enabled = false; ns?.release() }
        aec = null
        ns = null

        record?.let { rec ->
            runCatching { if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop() }
            runCatching { rec.release() }
        }
        record = null
    }
}

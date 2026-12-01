package com.tongsheng.app.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 把裸 PCM 数据包成 WAV。
 *
 * 为什么必须包：ASR 接口（/audio/transcriptions）要的是一个能识别的音频文件，
 * 光给 PCM 字节它不知道采样率和位深，识别出来会是杂音。
 * WAV 头 44 字节，就是把这些参数写在前面。
 */
object WavUtils {

    private const val HEADER_SIZE = 44

    /**
     * @param pcm 16 位小端单声道 PCM
     * @param sampleRate 采样率，本项目固定 16000
     */
    fun encode(pcm: ShortArray, sampleRate: Int = AudioRecorder.SAMPLE_RATE): ByteArray {
        val dataSize = pcm.size * 2
        val out = ByteArrayOutputStream(HEADER_SIZE + dataSize)
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)

        val byteRate = sampleRate * 2 // 单声道 × 16bit

        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)          // 文件总长 - 8
        header.put("WAVE".toByteArray(Charsets.US_ASCII))

        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)                      // fmt 块长度
        header.putShort(1)                     // PCM 格式
        header.putShort(1)                     // 单声道
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(2)                     // 块对齐 = 声道数 × 位深/8
        header.putShort(16)                    // 位深

        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)

        out.write(header.array())

        // PCM 转字节，小端
        val body = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) body.putShort(s)
        out.write(body.array())

        return out.toByteArray()
    }

    /** PCM 转字节数组（不含 WAV 头），个别接口要裸 PCM 时用 */
    fun pcmToBytes(pcm: ShortArray): ByteArray {
        val body = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) body.putShort(s)
        return body.array()
    }

    /** 毫秒数换算成样本数，调阈值时方便 */
    fun msToSamples(ms: Int, sampleRate: Int = AudioRecorder.SAMPLE_RATE): Int =
        ms * sampleRate / 1000
}

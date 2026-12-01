package com.tongsheng.app.asr

import com.tongsheng.app.pipeline.AsrResult

/**
 * 语音识别接口。
 *
 * 抽成接口的目的：换供应商只换实现类，流水线一行都不用动。
 * 想接讯飞、阿里、本地 sherpa-onnx，写一个新的实现就行。
 */
interface AsrEngine {

    /**
     * 把一段 WAV 转成文字。
     *
     * @param wav 完整的 WAV 文件字节（含 44 字节头）
     * @return 识别结果。识别不出内容时 text 为空串，**不要返回 null**。
     * @throws AsrException 接口报错时抛这个，message 是可以直接显示给用户的中文
     */
    suspend fun transcribe(wav: ByteArray): AsrResult
}

/** ASR 失败。message 已经是人话，UI 直接显示即可。 */
class AsrException(message: String, cause: Throwable? = null) : Exception(message, cause)

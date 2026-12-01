package com.tongsheng.app.tts

import com.tongsheng.app.pipeline.Lang
import com.tongsheng.app.pipeline.OutputTarget

/**
 * 语音播报接口。
 *
 * **约定：speak() 必须在音频真正播完之后才返回。**
 * 上层靠这个时机解除闭麦，提前返回会让回声防护失效。
 */
interface TtsEngine {

    /**
     * @param target 播到哪个设备（耳机 / 外放）
     * @return 是否播完。失败返回 false 而不是抛异常 —— 播报失败不该中断整条流水线，
     *         字幕照常显示就行，用户至少能看。
     */
    suspend fun speak(text: String, lang: Lang, target: OutputTarget): Boolean

    /** 提前初始化（进对话页时调，省掉第一句话的等待） */
    suspend fun prepare() {}

    /** 释放资源 */
    fun release() {}

    /** 语速倍率，设置页可调 */
    var speed: Float
}

/** TTS 失败，message 是人话 */
class TtsException(message: String, cause: Throwable? = null) : Exception(message, cause)

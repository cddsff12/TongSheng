package com.tongsheng.app.translate

import com.tongsheng.app.pipeline.Lang
import com.tongsheng.app.pipeline.TranslateResult
import com.tongsheng.app.pipeline.Utterance

/**
 * 翻译接口。
 *
 * 换成 DeepL、Google、本地 NMT 都只需要换个实现类。
 */
interface TranslateEngine {

    /**
     * @param text 待翻译文本（ASR 输出）
     * @param from 源语言
     * @param to   目标语言
     * @param history 最近几句对话，用来消解代词和省略。模型靠这个把「它」翻对。
     */
    suspend fun translate(
        text: String,
        from: Lang,
        to: Lang,
        history: List<Utterance> = emptyList(),
    ): TranslateResult
}

/** 翻译失败。message 已经是人话。 */
class TranslateException(message: String, cause: Throwable? = null) : Exception(message, cause)

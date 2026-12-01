package com.tongsheng.app.pipeline

/**
 * 语言。
 *
 * 本项目只做「中文 ⇄ 英文」，不是通用翻译器。
 * 加语言要同步改：ASR 提示、翻译 prompt、TTS 语言包、说话人判定逻辑。
 */
enum class Lang(val code: String, val label: String) {
    ZH("zh", "中文"),
    EN("en", "英文");

    val opposite: Lang get() = if (this == ZH) EN else ZH
}

/**
 * 谁在说话。
 *
 * V1 不做声纹识别（太重、不可靠），靠「识别出来的文本里有没有汉字」判断：
 * 有汉字 = 我说的中文；没有 = 对方说的英文。
 * 准确率约 90%（中英混说的句子会判错），所以 UI 上留了「手动切换」兜底。
 */
enum class Speaker {
    /** 我（说中文） */
    ME,

    /** 对方（说英文） */
    OTHER,
}

/** 音频播到哪 */
enum class OutputTarget {
    /** 蓝牙/有线耳机 —— 只给我听（中文译文） */
    HEADPHONE,

    /** 手机外放 —— 给对方听（英文译文） */
    SPEAKER,

    /** 跟随系统默认 */
    AUTO,
}

/** 工作模式 */
enum class Mode {
    /** 双人面对面双向对话 —— 主场景 */
    FACE_TO_FACE,

    /** 单向连续听英文（听课、看视频） */
    LISTEN,
}

/**
 * 一句话的完整记录。既用于界面气泡，也用于历史记录。
 */
data class Utterance(
    val id: Long = 0L,
    val speaker: Speaker,
    val sourceText: String,
    val translatedText: String,
    val from: Lang,
    val to: Lang,
    val timestamp: Long = System.currentTimeMillis(),
    /** 翻译或识别失败时置 true，气泡上会显示原因 */
    val failed: Boolean = false,
    val errorMessage: String? = null,
) {
    /** 这句该往哪儿播：我说的中文 → 译文是英文 → 给对方听 → 外放 */
    val outputTarget: OutputTarget
        get() = if (speaker == Speaker.ME) OutputTarget.SPEAKER else OutputTarget.HEADPHONE
}

/** 流水线状态，驱动界面顶部那条状态提示 */
sealed interface PipelineState {
    /** 待机，还没开始 */
    data object Idle : PipelineState

    /** 正在启动（申请权限、开麦克风） */
    data object Starting : PipelineState

    /** 运行中 */
    data class Running(val mode: Mode, val listening: Boolean = true) : PipelineState

    /** 已暂停（暂停后不收音，也不产生费用） */
    data object Paused : PipelineState

    /** 出错了，msg 直接给用户看，说人话 */
    data class Failed(val message: String) : PipelineState
}

/** ASR 识别结果 */
data class AsrResult(
    val text: String,
    /** 接口返回的语言标记（SenseVoice 会返回），没有就 null */
    val detectedLang: String? = null,
)

/** 翻译结果 */
data class TranslateResult(
    val text: String,
    val from: Lang,
    val to: Lang,
)

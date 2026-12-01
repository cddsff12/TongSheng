package com.tongsheng.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// ============================================================================
// 免费方案默认值 —— 用户不花一分钱就能跑起来
// ----------------------------------------------------------------------------
// 已核实（2026-12-01 siliconflow.cn/pricing）：
//   翻译 tencent/Hunyuan-MT-7B      免费
//   识别 FunAudioLLM/SenseVoiceSmall 免费
//   播报 手机自带 TTS                免费
//
// ⚠️ 硬约束：免费模型需要实名认证，未实名会返回 403。
// ⚠️ 免费模型的速率上限是固定值，充值升会员也不会提高。
// ⚠️ CosyVoice2 是 ¥0.05/千字符，**不免费**，所以默认不开云端 TTS。
// ============================================================================
const val FREE_BASE_URL = "https://api.siliconflow.cn/v1"
const val FREE_CHAT_MODEL = "tencent/Hunyuan-MT-7B"
const val FREE_ASR_MODEL = "FunAudioLLM/SenseVoiceSmall"
const val CLOUD_TTS_MODEL = "FunAudioLLM/CosyVoice2-0.5B"

/**
 * 翻译风格。
 *
 * 注意：Hunyuan-MT-7B 是**翻译专用**模型，很可能只认 user message、
 * 不理会 system prompt 里的风格指令。真机上如果发现三种风格翻出来一个样，
 * 就是撞上这个问题了 —— 修法见 BUILD_GUIDE.md 的「已知问题」。
 */
enum class TranslateStyle(val label: String, val instruction: String) {
    /** 默认：说人话，不书面 */
    NATURAL("口语自然", "像真人在对话一样口语化，句子短、自然，不要书面语"),

    /** 贴着原文翻 */
    LITERAL("贴近直译", "尽量贴近原句结构和字面意思，不要额外发挥"),

    /** 商务、正式场合 */
    FORMAL("正式严谨", "用正式、规范的表达，适合商务或正式场合");

    companion object {
        fun fromName(n: String?): TranslateStyle =
            entries.firstOrNull { it.name == n } ?: NATURAL
    }
}

/**
 * 全部设置项。
 *
 * 所有字段都有默认值，意味着**用户第一次打开就能用免费方案**，
 * 只要去 siliconflow.cn 注册、实名、建 Key 粘进来。
 */
data class Settings(
    val baseUrl: String = FREE_BASE_URL,
    val apiKey: String = "",
    val chatModel: String = FREE_CHAT_MODEL,
    val asrModel: String = FREE_ASR_MODEL,
    val ttsModel: String = CLOUD_TTS_MODEL,

    /** false = 用手机自带 TTS（免费，机器味重）；true = 云端 TTS（好听，花钱） */
    val cloudTts: Boolean = false,

    /** 翻译风格 */
    val style: TranslateStyle = TranslateStyle.NATURAL,

    /** 总开关：关掉就只出字幕不出声 */
    val speakEnabled: Boolean = true,

    /** 语速倍率 */
    val ttsSpeed: Float = 1.0f,

    /** 字幕字号 */
    val subtitleSize: Int = 18,
) {
    val hasApiKey: Boolean get() = apiKey.isNotBlank()
    val hasBaseUrl: Boolean get() = baseUrl.isNotBlank()

    /** 能否开始工作：地址和 Key 必须有 */
    val ready: Boolean get() = hasApiKey && hasBaseUrl
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * 设置的读写。用 DataStore（官方推荐的 SharedPreferences 替代品），
 * 异步、不会阻塞主线程、不会丢写。
 */
class SettingsStore(private val context: Context) {

    private object Keys {
        val baseUrl = stringPreferencesKey("base_url")
        val apiKey = stringPreferencesKey("api_key")
        val chatModel = stringPreferencesKey("chat_model")
        val asrModel = stringPreferencesKey("asr_model")
        val ttsModel = stringPreferencesKey("tts_model")
        val cloudTts = booleanPreferencesKey("cloud_tts")
        val style = stringPreferencesKey("style")
        val speakEnabled = booleanPreferencesKey("speak_enabled")
        val ttsSpeed = floatPreferencesKey("tts_speed")
        val subtitleSize = intPreferencesKey("subtitle_size")
        val disclaimerAccepted = booleanPreferencesKey("disclaimer_accepted")
    }

    val settings: Flow<Settings> = context.settingsStore.data.map { p ->
        Settings(
            baseUrl = p[Keys.baseUrl] ?: FREE_BASE_URL,
            apiKey = p[Keys.apiKey] ?: "",
            chatModel = p[Keys.chatModel] ?: FREE_CHAT_MODEL,
            asrModel = p[Keys.asrModel] ?: FREE_ASR_MODEL,
            ttsModel = p[Keys.ttsModel] ?: CLOUD_TTS_MODEL,
            cloudTts = p[Keys.cloudTts] ?: false,
            style = TranslateStyle.fromName(p[Keys.style]),
            speakEnabled = p[Keys.speakEnabled] ?: true,
            ttsSpeed = p[Keys.ttsSpeed] ?: 1.0f,
            subtitleSize = p[Keys.subtitleSize] ?: 18,
        )
    }

    /** 隐私提示是否已确认过。首次使用要弹一次（录对方声音涉及隐私） */
    val disclaimerAccepted: Flow<Boolean> = context.settingsStore.data.map { p ->
        p[Keys.disclaimerAccepted] ?: false
    }

    suspend fun acceptDisclaimer() {
        context.settingsStore.edit { it[Keys.disclaimerAccepted] = true }
    }

    suspend fun save(s: Settings) {
        context.settingsStore.edit { p ->
            p[Keys.baseUrl] = s.baseUrl.trim()
            p[Keys.apiKey] = s.apiKey.trim()
            p[Keys.chatModel] = s.chatModel.trim()
            p[Keys.asrModel] = s.asrModel.trim()
            p[Keys.ttsModel] = s.ttsModel.trim()
            p[Keys.cloudTts] = s.cloudTts
            p[Keys.style] = s.style.name
            p[Keys.speakEnabled] = s.speakEnabled
            p[Keys.ttsSpeed] = s.ttsSpeed
            p[Keys.subtitleSize] = s.subtitleSize
        }
    }

    /**
     * 一键填入免费配置。
     * 刻意用「保留已填的 Key」策略 —— 用户点这个按钮的目的是修地址和模型，
     * 不是把自己的 Key 清掉。
     */
    suspend fun fillFreeDefaults() {
        context.settingsStore.edit { p ->
            p[Keys.baseUrl] = FREE_BASE_URL
            p[Keys.chatModel] = FREE_CHAT_MODEL
            p[Keys.asrModel] = FREE_ASR_MODEL
            p[Keys.ttsModel] = CLOUD_TTS_MODEL
            p[Keys.cloudTts] = false // 免费方案不花 TTS 的钱
        }
    }
}

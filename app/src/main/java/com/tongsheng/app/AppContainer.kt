package com.tongsheng.app

import android.content.Context
import com.tongsheng.app.asr.AsrEngine
import com.tongsheng.app.asr.OpenAiAsrEngine
import com.tongsheng.app.audio.AudioRecorder
import com.tongsheng.app.audio.AudioRouter
import com.tongsheng.app.audio.SpeechSegmenter
import com.tongsheng.app.data.ApiProbe
import com.tongsheng.app.data.Db
import com.tongsheng.app.data.Settings
import com.tongsheng.app.data.SettingsStore
import com.tongsheng.app.data.UtteranceDao
import com.tongsheng.app.net.Http
import com.tongsheng.app.pipeline.PipelineManager
import com.tongsheng.app.translate.LlmTranslateEngine
import com.tongsheng.app.translate.TranslateEngine
import com.tongsheng.app.tts.OpenAiTtsEngine
import com.tongsheng.app.tts.SystemTtsEngine
import com.tongsheng.app.tts.TtsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 手写依赖容器。
 *
 * **刻意不用 Hilt**：这个项目只有十几处依赖，引入 Hilt 要加编译器插件、
 * 加注解、加生成代码，排查问题时多一层黑盒。手写这点代码一分钟能看完，
 * 对非程序员用户后续维护更友好。
 */
class AppContainer(private val context: Context) {

    /** 全局后台作用域：读设置、落库这类不该跟着页面销毁的事 */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settingsStore = SettingsStore(context)

    /** 设置的内存缓存。网络层每次调用要同步拿到最新值，不能等 Flow 回调 */
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings

    val dao: UtteranceDao = Db.get(context).utteranceDao()

    val router = AudioRouter(context)
    val recorder = AudioRecorder()
    val segmenter = SpeechSegmenter()

    // 识别和翻译各自持有一个 client：识别要长读超时（传音频），翻译要短（面对面等不起）
    private val asrClient = Http.client(Http.ASR_READ_TIMEOUT_S)
    private val chatClient = Http.client(Http.READ_TIMEOUT_S)

    val asr: AsrEngine = OpenAiAsrEngine(asrClient).also {
        (it as OpenAiAsrEngine).bindSettings { _settings.value }
    }

    val translator: TranslateEngine = LlmTranslateEngine(chatClient).also {
        (it as LlmTranslateEngine).bindSettings { _settings.value }
    }

    val systemTts: TtsEngine = SystemTtsEngine(context, router)
    val cloudTts: TtsEngine = OpenAiTtsEngine(router, chatClient).also {
        (it as OpenAiTtsEngine).bindSettings { _settings.value }
    }

    val apiProbe = ApiProbe(chatClient)

    /**
     * 核心流水线。用 lazy 打破循环依赖（PipelineManager 要拿到 container）。
     *
     * **全局唯一的实例** —— 前台服务和界面共用它。
     * 如果做成每页一个，切页面就会出现两路麦克风抢设备、两个 TTS 抢输出。
     */
    val pipeline: PipelineManager by lazy { PipelineManager(this) }

    /** 按当前设置选播报引擎 */
    fun currentTts(s: Settings = _settings.value): TtsEngine =
        if (s.cloudTts) cloudTts else systemTts

    init {
        // 启动就把设置读进内存，避免第一次识别时拿到空配置
        appScope.launch {
            settingsStore.settings.collect { s ->
                _settings.value = s
                // 语速同步给两个 TTS 引擎
                systemTts.speed = s.ttsSpeed
                cloudTts.speed = s.ttsSpeed
            }
        }
    }

    fun saveSettings(s: Settings) {
        appScope.launch { settingsStore.save(s) }
    }

    fun fillFreeDefaults() {
        appScope.launch { settingsStore.fillFreeDefaults() }
    }

    fun release() {
        recorder.stop()
        systemTts.release()
        cloudTts.release()
        router.stopCurrent()
    }
}

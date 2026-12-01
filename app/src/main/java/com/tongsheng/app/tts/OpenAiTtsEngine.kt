package com.tongsheng.app.tts

import com.tongsheng.app.audio.AudioRouter
import com.tongsheng.app.data.Settings
import com.tongsheng.app.net.ApiErrors
import com.tongsheng.app.net.Http
import com.tongsheng.app.pipeline.Lang
import com.tongsheng.app.pipeline.OutputTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * 云端 TTS：音质好、有真人味，但**按字数收费**。
 *
 * 硅基流动的 CosyVoice2 是 ¥0.05/千字符。一段 20 字的译文约 ¥0.001，
 * 聊一小时大概是几毛钱 —— 不算贵，但不再是 0 元，所以默认关闭。
 *
 * 接口：POST {baseUrl}/audio/speech，返回音频二进制（mp3/wav）。
 */
class OpenAiTtsEngine(
    private val router: AudioRouter,
    private val client: OkHttpClient = Http.client(Http.READ_TIMEOUT_S),
) : TtsEngine {

    companion object {
        private const val ENDPOINT = "/audio/speech"

        /**
         * 音色。
         * 硅基流动的写法是「模型名:音色名」，anna 是通用女声。
         * 换音色改这里，可选值见他们家文档。
         */
        private const val DEFAULT_VOICE_SUFFIX = "anna"
    }

    override var speed: Float = 1.0f

    private var settingsProvider: () -> Settings = { Settings() }

    fun bindSettings(provider: () -> Settings) {
        settingsProvider = provider
    }

    override suspend fun speak(text: String, lang: Lang, target: OutputTarget): Boolean {
        if (text.isBlank()) return true

        val s = settingsProvider()
        if (s.apiKey.isBlank()) throw TtsException("还没填写 API Key，云端语音用不了")
        if (s.baseUrl.isBlank()) throw TtsException("还没填接口地址")

        // 音色串：如果用户填的模型名本身带 :音色，就不重复拼
        val voice = if (s.ttsModel.contains(":")) s.ttsModel
        else "${s.ttsModel}:$DEFAULT_VOICE_SUFFIX"

        val payload = JSONObject()
            .put("model", s.ttsModel)
            .put("input", text)
            .put("voice", voice)
            .put("response_format", "mp3")
            // 语速接进请求，1.0 是正常
            .put("speed", speed.coerceIn(0.5f, 2.0f).toDouble())
            .toString()

        val request = Request.Builder()
            .url(Http.join(s.baseUrl, ENDPOINT))
            .addHeader("Authorization", "Bearer ${s.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        val bytes = withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { resp ->
                    if (resp.code !in 200..299) {
                        val body = resp.body?.string().orEmpty()
                        throw TtsException(
                            ApiErrors.describe(resp.code, body, s.baseUrl, s.ttsModel)
                        )
                    }
                    resp.body?.bytes()
                }
            } catch (e: TtsException) {
                throw e
            } catch (e: Exception) {
                throw TtsException(ApiErrors.describeNetwork(e, s.baseUrl), e)
            }
        } ?: throw TtsException("云端语音没返回音频数据，模型名可能写错了：${s.ttsModel}")

        if (bytes.isEmpty()) {
            throw TtsException("云端语音返回了空音频，模型名可能写错了：${s.ttsModel}")
        }

        return router.playBytes(bytes, target)
    }
}

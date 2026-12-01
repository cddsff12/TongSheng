package com.tongsheng.app.asr

import com.tongsheng.app.data.Settings
import com.tongsheng.app.net.ApiErrors
import com.tongsheng.app.net.Http
import com.tongsheng.app.pipeline.AsrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * OpenAI Whisper 兼容的识别实现。硅基流动的 SenseVoiceSmall 也吃这套协议。
 *
 * 接口：POST {baseUrl}/audio/transcriptions
 * 表单：file=audio.wav, model=模型名
 *
 * ## ⚠️ 一个待验证的点（真机务必确认）
 * 官方公开协议只有 file + model 两个字段。我们额外发了
 * `response_format=json` 和 `temperature=0`。
 * 第三方经验是「多余字段会被忽略而不是报错」，但没有实测确认。
 * 如果真机上识别一直 400，**先把这两个字段删掉再试** ——
 * 开关就在下面的 [EXTRA_PARAMS_ENABLED]。
 */
class OpenAiAsrEngine(
    private val client: OkHttpClient = Http.client(Http.ASR_READ_TIMEOUT_S),
) : AsrEngine {

    companion object {
        private const val TAG = "OpenAiAsr"
        private const val ENDPOINT = "/audio/transcriptions"

        /**
         * 是否发送非标准参数。
         * 若某家服务商对多余字段报错，把这个改成 false 即可，不必动其他代码。
         */
        private const val EXTRA_PARAMS_ENABLED = true
    }

    override suspend fun transcribe(wav: ByteArray): AsrResult = withContext(Dispatchers.IO) {
        val s = currentSettings()

        if (s.apiKey.isBlank()) throw AsrException("还没填写 API Key，请到设置页填好再开始")
        if (s.baseUrl.isBlank()) throw AsrException("还没填接口地址")

        val url = Http.join(s.baseUrl, ENDPOINT)

        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file", "audio.wav",
                wav.toRequestBody("audio/wav".toMediaType())
            )
            .addFormDataPart("model", s.asrModel)

        if (EXTRA_PARAMS_ENABLED) {
            bodyBuilder.addFormDataPart("response_format", "json")
            bodyBuilder.addFormDataPart("temperature", "0")
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${s.apiKey}")
            .post(bodyBuilder.build())
            .build()

        val (code, respBody) = try {
            client.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            throw AsrException(ApiErrors.describeNetwork(e, s.baseUrl), e)
        }

        if (code !in 200..299) {
            throw AsrException(ApiErrors.describe(code, respBody, s.baseUrl, s.asrModel))
        }

        val text = try {
            JSONObject(respBody).optString("text", "")
        } catch (e: Exception) {
            // 有的服务商直接返回纯文本
            respBody.trim()
        }

        AsrResult(text = clean(text))
    }

    /**
     * 清理识别结果。
     *
     * SenseVoice 有时会输出 `[ laughter ]`、`(音乐)`、`♪` 这类标记，
     * 直接送进翻译会让模型翻出一堆废话，这里先剥掉。
     */
    private fun clean(raw: String): String {
        var t = raw.trim()
        // 去掉方括号/圆括号里的非语音标记
        t = t.replace(Regex("""\[[^\]]{0,20}]"""), " ")
        t = t.replace(Regex("""\([^)]{0,20}\)"""), " ")
        t = t.replace(Regex("""[♪♫#]"""), " ")
        // 收拾多余空白
        t = t.replace(Regex("""\s+"""), " ").trim()
        return t
    }

    /** 由 AppContainer 注入，避免每次识别都新建 client */
    private var settingsProvider: () -> Settings = { Settings() }

    fun bindSettings(provider: () -> Settings) {
        settingsProvider = provider
    }

    private fun currentSettings(): Settings = settingsProvider()
}

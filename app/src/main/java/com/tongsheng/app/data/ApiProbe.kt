package com.tongsheng.app.data

import com.tongsheng.app.net.ApiErrors
import com.tongsheng.app.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * 设置页的「测试连接」。
 *
 * 刻意**只发一句话、不录音**：用户点这个按钮是想确认 Key 和模型名对不对，
 * 不是为了测麦克风。发录音反而会让他以为在偷偷录。
 *
 * 请求内容固定是「把 hello 翻译成中文，只输出译文」，
 * 因为这句话能同时验证：网络通、Key 有效、模型名对、模型会按指令翻。
 */
class ApiProbe(
    private val client: OkHttpClient = Http.client(Http.READ_TIMEOUT_S),
) {

    data class Result(
        val ok: Boolean,
        val message: String,
    )

    suspend fun testChat(s: Settings): Result = withContext(Dispatchers.IO) {
        if (s.apiKey.isBlank()) return@withContext Result(false, "❌ 还没填 API Key")
        if (s.baseUrl.isBlank()) return@withContext Result(false, "❌ 还没填接口地址")

        val messages = JSONArray()
            .put(JSONObject().put("role", "user").put("content", "把 hello 翻译成中文，只输出译文"))

        val payload = JSONObject()
            .put("model", s.chatModel)
            .put("messages", messages)
            .put("temperature", 0.0)
            .put("stream", false)
            .toString()

        val request = Request.Builder()
            .url(Http.join(s.baseUrl, "/chat/completions"))
            .addHeader("Authorization", "Bearer ${s.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        val (code, body) = try {
            client.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            return@withContext Result(false, "❌ 连不上服务器：${ApiErrors.describeNetwork(e, s.baseUrl)}")
        }

        if (code !in 200..299) {
            return@withContext Result(false, "❌ 翻译模型不通（HTTP $code）\n" +
                ApiErrors.describe(code, body, s.baseUrl, s.chatModel))
        }

        val content = try {
            JSONObject(body).getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")
        } catch (e: Exception) {
            return@withContext Result(
                false,
                "⚠️ 通了，但返回格式不是 OpenAI 兼容格式。\n" +
                    "接口地址可能填错了：${s.baseUrl}"
            )
        }

        if (content.isBlank()) {
            return@withContext Result(
                false,
                "⚠️ 通了，但模型没返回内容。模型名可能写错了：${s.chatModel}"
            )
        }

        Result(true, "✅ 翻译模型可用，返回：${content.trim().take(60)}")
    }
}

package com.tongsheng.app.translate

import com.tongsheng.app.data.Settings
import com.tongsheng.app.data.TranslateStyle
import com.tongsheng.app.net.ApiErrors
import com.tongsheng.app.net.Http
import com.tongsheng.app.pipeline.Lang
import com.tongsheng.app.pipeline.TranslateResult
import com.tongsheng.app.pipeline.Utterance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * 走 /chat/completions 的翻译实现。
 *
 * 为什么用聊天接口而不是专门的翻译接口：因为要带上下文、要控风格，
 * 聊天接口的 system prompt 是唯一能塞这些的地方。
 *
 * ## ⚠️ 已知风险（真机要验证）
 * Hunyuan-MT-7B 是**翻译专用**模型，训练时只看「源文→译文」，
 * 很可能压根不读 system prompt，导致三种风格翻出来一模一样。
 * 如果真机确认如此，两个改法（按优先级）：
 *   1. 把风格指令塞进 user message（MT 模型通常只看 user）
 *   2. 换 XingChenAGI/Xing4.0-29B（免费的通用模型，听得懂指令，但更慢）
 * 代码里已经留了开关 [STYLE_IN_USER_MESSAGE]。
 */
class LlmTranslateEngine(
    private val client: OkHttpClient = Http.client(Http.READ_TIMEOUT_S),
) : TranslateEngine {

    companion object {
        private const val ENDPOINT = "/chat/completions"

        /**
         * 风格指令放哪。
         * false = 放 system（理想做法）
         * true  = 放 user 末尾（MT 模型不读 system 时的兜底）
         */
        private const val STYLE_IN_USER_MESSAGE = false

        /** 带几轮上下文。6 句够消解指代，再多会拖慢并增加 token 花费 */
        private const val HISTORY_TURNS = 6
    }

    private var settingsProvider: () -> Settings = { Settings() }

    fun bindSettings(provider: () -> Settings) {
        settingsProvider = provider
    }

    override suspend fun translate(
        text: String,
        from: Lang,
        to: Lang,
        history: List<Utterance>,
    ): TranslateResult = withContext(Dispatchers.IO) {
        val s = settingsProvider()

        if (s.apiKey.isBlank()) throw TranslateException("还没填写 API Key，请到设置页填好再开始")
        if (s.baseUrl.isBlank()) throw TranslateException("还没填接口地址")

        val input = text.trim()
        if (input.isEmpty()) return@withContext TranslateResult("", from, to)

        val payload = buildPayload(s, input, from, to, history)

        val request = Request.Builder()
            .url(Http.join(s.baseUrl, ENDPOINT))
            .addHeader("Authorization", "Bearer ${s.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        val (code, respBody) = try {
            client.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            throw TranslateException(ApiErrors.describeNetwork(e, s.baseUrl), e)
        }

        if (code !in 200..299) {
            throw TranslateException(ApiErrors.describe(code, respBody, s.baseUrl, s.chatModel))
        }

        val raw = try {
            JSONObject(respBody)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "")
        } catch (e: Exception) {
            throw TranslateException(
                "服务端返回的内容看不懂，可能不是 OpenAI 兼容接口。\n" +
                    respBody.take(200),
                e
            )
        }

        if (raw.isBlank()) {
            throw TranslateException("模型没返回内容，模型名可能写错了：${s.chatModel}")
        }

        TranslateResult(clean(raw), from, to)
    }

    /**
     * 组装请求体。
     *
     * temperature 给 0.3：翻译要稳，但完全 0 会让措辞死板、读起来像机翻。
     */
    private fun buildPayload(
        s: Settings,
        input: String,
        from: Lang,
        to: Lang,
        history: List<Utterance>,
    ): String {
        val sys = systemPrompt(from, to, s.style)
        val userText = buildUserText(input, history, s.style)

        val messages = JSONArray()

        if (!STYLE_IN_USER_MESSAGE) {
            messages.put(JSONObject().put("role", "system").put("content", sys))
        }

        messages.put(JSONObject().put("role", "user").put("content", userText))

        return JSONObject()
            .put("model", s.chatModel)
            .put("messages", messages)
            .put("temperature", 0.3)
            .put("stream", false)
            .toString()
    }

    /** user message：上下文 + 待翻内容 */
    private fun buildUserText(
        input: String,
        history: List<Utterance>,
        style: TranslateStyle,
    ): String {
        val sb = StringBuilder()

        val recent = history.takeLast(HISTORY_TURNS)
        if (recent.isNotEmpty()) {
            sb.append("刚才的对话内容，供理解上下文，不要翻译它们：\n")
            for (u in recent) {
                val who = if (u.from == Lang.ZH) "我" else "对方"
                sb.append("$who: ${u.sourceText} → ${u.translatedText}\n")
            }
            sb.append("\n")
        }

        sb.append(input)

        if (STYLE_IN_USER_MESSAGE) {
            sb.append("\n\n（请用「${style.label}」的风格翻译：${style.instruction}）")
        }
        return sb.toString()
    }

    /**
     * 系统提示词。
     *
     * 这六条硬性要求是从原版 App 的提示词里逐条还原的，效果已经被调过。
     * 尤其第 1 条（只输出译文）和第 6 条（噪音输出一个横杠）——
     * 删掉会导致气泡里出现「好的，这句话的意思是……」这种废话，
     * 或者把咳嗽声翻成一句正经台词。
     */
    private fun systemPrompt(from: Lang, to: Lang, style: TranslateStyle): String = buildString {
        appendLine("你是一名专业口译员，正在做面对面的实时口译。")
        appendLine("把用户发来的${from.label}口语，翻译成${to.label}。")
        appendLine("硬性要求：")
        appendLine("1. 只输出译文本身。不要解释、不要引号、不要“译文：”这类前缀、不要原文；")
        appendLine("2. 表达要${style.instruction}")
        appendLine("3. 忠实原意，不漏信息也不自由发挥；")
        appendLine("4. 人名、地名、品牌名保留原文；")
        appendLine("5. 原文如果是半句话或被切断，按最合理的意思补成完整一句；")
        append("6. 听不出内容（纯噪音、语气词、无意义音节）时，只输出一个横杠 - 。")
    }

    /**
     * 擦掉模型不听话时多出来的东西。
     *
     * 即使提示词写了「只输出译文」，小模型偶尔还是会加引号、
     * 加「译文：」前缀、或者把原文一起吐出来。这里兜一层。
     */
    private fun clean(raw: String): String {
        var t = raw.trim()

        // 去掉「译文：」「翻译：」「Translation:」这类前缀
        t = t.replace(Regex("""^(译文|翻译|英文|中文|Translation)\s*[:：]\s*""", RegexOption.IGNORE_CASE), "")

        // 去掉整体包裹的引号
        val quotePairs = listOf("\"" to "\"", "“" to "”", "'" to "'", "「" to "」", "『" to "』")
        for ((open, close) in quotePairs) {
            if (t.length >= 2 && t.startsWith(open) && t.endsWith(close)) {
                t = t.substring(open.length, t.length - close.length).trim()
            }
        }

        // 去掉 markdown 粗体
        t = t.replace(Regex("""\*\*(.+?)\*\*"""), "$1")

        return t.trim()
    }
}

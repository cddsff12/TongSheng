package com.tongsheng.app.net

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 统一的网络配置。
 *
 * ## 超时为什么是这个数（重要，改之前读一遍）
 *
 * 老版本读超时是 **60 秒**。对面对面聊天来说这是灾难：
 * 模型一卡住，用户要干等一分钟，还以为 App 死机了。
 *
 * 现在改成 **读取 10 秒**，配合上层「没听清，再说一次」的兜底提示。
 * 代价是极慢的网络下会误判超时，但比静默等一分钟好得多。
 *
 * 连接 15 秒是因为国内到硅基流动的握手偶尔要重试，给宽一点。
 */
object Http {

    const val CONNECT_TIMEOUT_S = 15L

    /** 从 60 秒改到 10 秒 —— 这是本次重写修掉的核心体验问题 */
    const val READ_TIMEOUT_S = 10L

    /** 上传音频（WAV 几百 KB）要走网络，写超时给足 */
    const val WRITE_TIMEOUT_S = 30L

    /** ASR 上传大文件时用这个更宽松的读超时 */
    const val ASR_READ_TIMEOUT_S = 20L

    fun client(
        readTimeoutS: Long = READ_TIMEOUT_S,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
        .readTimeout(readTimeoutS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_S, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 拼接口地址，容忍用户把结尾的斜杠写重或漏写 */
    fun join(baseUrl: String, path: String): String {
        val base = baseUrl.trim().trimEnd('/')
        val p = path.trimStart('/')
        return "$base/$p"
    }
}

/**
 * 把 HTTP 状态码翻译成「用户看得懂的一句话」。
 *
 * 这些文案是照着原版 App 的提示语还原的，用户已经见过的措辞，
 * 不要随意改写 —— 改了会让人以为换了产品。
 */
object ApiErrors {

    fun describe(
        code: Int,
        body: String,
        baseUrl: String,
        model: String,
    ): String = when (code) {
        401, 400 -> "API Key 无效或没填对。\n检查一下设置页的 Key 有没有粘全（注意别带空格）。"

        403 -> "没有权限：多半是免费模型需要先完成实名认证。\n" +
            "去 siliconflow.cn 完成实名后再试。免费模型不实名会一律返回 403。"

        404 -> "模型名或接口地址不对（可能是模型 ID 写错了）。\n" +
            "模型：$model\n接口地址：$baseUrl"

        429 -> "调用太频繁被限流了，等一会儿再试。免费模型有固定速率上限。"

        500, 502, 503, 504 -> "服务商那边出错了，通常等几分钟再试。\n" +
            "如果一直这样，可能是这个免费模型临时下线了。"

        else -> "请求失败（HTTP $code）。\n" +
            (body.take(200).ifBlank { "服务端没返回具体原因。" })
    }

    /** 网络层异常（连不上、超时）的提示 */
    fun describeNetwork(e: Throwable, baseUrl: String): String {
        val name = e.javaClass.simpleName
        return when {
            name.contains("Timeout", ignoreCase = true) ->
                "等太久了，没收到回复。\n网络可能不稳，或者这个模型现在很慢 —— 再说一次试试。"

            name.contains("UnknownHost", ignoreCase = true) ->
                "连不上服务器，域名解析失败。\n检查网络，或确认接口地址是不是 $baseUrl"

            name.contains("Connect", ignoreCase = true) ->
                "连不上服务器。\n检查网络，或确认接口地址是不是 $baseUrl"

            else -> "网络出错了（${e.message ?: name}）。"
        }
    }
}

package io.legado.app.help.http

import okhttp3.Interceptor
import okhttp3.Response
import java.net.URI

/**
 * 自定义 TTS 请求的跨源重定向防护（R-Q26-02）。
 *
 * 背景：OkHttp 跨 host 只剥离 `Authorization` / `Host`，用户配置在 TTS 上的
 * `X-Api-Key` / `Cookie` 等自定义头会被上游一个 302 带到用户没配置过的主机。
 *
 * 本拦截器**只对带 [TtsOrigin] tag 的请求生效**：当前 URL 与 tag 记录的原始 origin
 * 跨源（scheme / host / port 任一不同，默认端口归一化）时移除用户配置头，
 * 仅保留协议必需头；无 tag 请求直接透传，书源/订阅/封面等行为零变化。
 */
class TtsRedirectInterceptor : Interceptor {

    /** 标记「这条请求来自自定义 TTS」，并记录发起时的原始 URL */
    data class TtsOrigin(val url: String)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val origin = request.tag(TtsOrigin::class.java) ?: return chain.proceed(request)
        if (isSameOrigin(origin.url, request.url.toString())) {
            return chain.proceed(request)
        }
        val builder = request.newBuilder()
        request.headers.names().forEach { name ->
            if (name.lowercase() !in PROTOCOL_HEADERS) {
                builder.removeHeader(name)
            }
        }
        return chain.proceed(builder.build())
    }

    companion object {

        /** 协议必需头：跨源时也保留，避免请求本身不合法 */
        private val PROTOCOL_HEADERS = setOf(
            "host", "connection", "content-length", "content-type", "transfer-encoding",
            "accept", "accept-encoding", "accept-language", "user-agent"
        )

        /**
         * scheme / host / port 任一不同即跨源；默认端口 80 / 443 归一化。
         * 解析失败时退回字符串相等判定（保守：宁可视为同源，不误删同源凭据）。
         */
        fun isSameOrigin(from: String, to: String): Boolean = runCatching {
            val a = URI(from)
            val b = URI(to)
            a.scheme.equals(b.scheme, ignoreCase = true) &&
                a.host.equals(b.host, ignoreCase = true) &&
                effectivePort(a) == effectivePort(b)
        }.getOrDefault(from == to)

        private fun effectivePort(uri: URI): Int = when {
            uri.port != -1 -> uri.port
            uri.scheme.equals("https", ignoreCase = true) -> 443
            else -> 80
        }
    }
}

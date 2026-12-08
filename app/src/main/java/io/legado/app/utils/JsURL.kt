package io.legado.app.utils

import androidx.annotation.Keep
import java.net.URL
import java.net.URLDecoder

@Keep
@Suppress("MemberVisibilityCanBePrivate")
class JsURL(url: String, baseUrl: String? = null) {

    val searchParams: Map<String, String>?
    val host: String
    val origin: String
    val pathname: String

    init {
        val mUrl = if (!baseUrl.isNullOrEmpty()) {
            val base = URL(baseUrl)
            URL(base, url)
        } else {
            URL(url)
        }
        host = mUrl.host
        origin = if (mUrl.port > 0) {
            "${mUrl.protocol}://$host:${mUrl.port}"
        } else {
            "${mUrl.protocol}://$host"
        }
        // 2026-12-02：对齐浏览器 `new URL()` 语义 —— 纯源地址（无路径）的 pathname 应为 "/"，
        // 原实现返回空串会让规则脚本里的 `url.pathname` 字符串处理失效。
        pathname = mUrl.path.ifEmpty { "/" }
        val query = mUrl.query
        searchParams = query?.let { _ ->
            val map = hashMapOf<String, String>()
            query.split("&").forEach { pair ->
                if (pair.isEmpty()) return@forEach
                val x = pair.split("=", limit = 2)
                // 2026-12-02：`?flag`（无等号）在 JS URLSearchParams 中是 key→""，原实现整体丢键；
                // 且非法百分号转义（如 `%zz`）原样保留而不是抛异常（URLDecoder 严格解码会让整条规则失败）。
                val raw = if (x.size == 2) x[1] else ""
                map[x[0]] = runCatching { URLDecoder.decode(raw, "utf-8") }.getOrDefault(raw)
            }
            map
        }
    }


}
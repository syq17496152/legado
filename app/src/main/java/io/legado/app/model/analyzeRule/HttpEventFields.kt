package io.legado.app.model.analyzeRule

/**
 * NB-12a（G-4）：HTTP 结果事件字段契约（纯 Kotlin ⇒ JVM 可直接单测）。
 *
 * 此前 429/403/404 只能靠人工 grep 原始日志行判断；本契约把「成败判定 + 状态码标签」
 * 收敛为单点，保证不同网络通道（Cronet/OkHttp/WebView）产出同一口径。
 */
object HttpEventFields {

    fun isOk(httpCode: Int): Boolean = httpCode in 200..299

    /** 成功返回 null（事件里不写 code 字段），失败返回 `HTTP_<code>` */
    fun codeLabel(httpCode: Int): String? = if (isOk(httpCode)) null else "HTTP_$httpCode"

    fun extras(useWebView: Boolean, bodySize: Int, retryCount: Int): Map<String, Any?> = mapOf(
        "wv" to useWebView,
        "size" to bodySize,
        "retry" to retryCount
    )
}

package io.legado.app.help.http

/**
 * T0-05：`proxy` 请求头的识别与剥离（纯函数 ⇒ JVM 可单测）。
 *
 * 背景：`AnalyzeUrl` 只认小写 `proxy`，而 HTTP 头大小写不敏感 ——
 * `Proxy`/`PROXY` 会被当成普通请求头随请求外发（既可能泄露代理地址，也可能被站点判定异常）。
 * 口径：识别到任意大小写后取值为代理配置，并从 headerMap 中彻底移除。
 */
object ProxyHeaderPolicy {

    const val PROXY = "proxy"

    /** 返回 map 中任意大小写的 proxy 键（保持原始拼写，便于按原键移除）；无则 null */
    fun proxyKeyOf(headers: Map<*, *>?): String? {
        headers ?: return null
        return headers.keys.firstOrNull { it?.toString()?.equals(PROXY, ignoreCase = true) == true }
            ?.toString()
    }

    /** 全部大小写变体的 proxy 键（理论上只有一个，兜底多写） */
    fun proxyKeysOf(headers: Map<*, *>?): List<String> {
        headers ?: return emptyList()
        return headers.keys.mapNotNull { it?.toString() }
            .filter { it.equals(PROXY, ignoreCase = true) }
    }

    /**
     * 从 headerMap 中剥离全部 proxy 变体并返回其值（供 `AnalyzeUrl` 构造期调用）。
     *
     * 多写时以遍历到的最后一个为准，与原「逐键赋值」行为一致；未命中返回 null 且不改 map。
     */
    fun extractProxy(headers: MutableMap<String, String>): String? {
        var proxy: String? = null
        proxyKeysOf(headers).forEach { key ->
            proxy = headers.remove(key)
        }
        return proxy
    }

    /** 登录链 WebView 里 `proxy-*` 前缀头的识别口径（见 [stripProxy]）。 */
    private const val PROXY_PREFIX = PROXY + "-"

    /**
     * W1-2.1：登录 WebView 专用剥离 —— 返回移除 `proxy`（任意大小写）与 `proxy-*` 前缀键后的新 map。
     *
     * 为什么与 [extractProxy] 分开：`extractProxy` 只认**精确键** `proxy` 并返回其值，
     * 供 `AnalyzeUrl` 当作代理配置；若把前缀键也当配置，会把 `Proxy-Authorization` 这类
     * 普通头误吞。登录链不需要代理配置值，只需保证不把任何 `proxy*` 头交给网页。
     *
     * @return 无命中时返回**原 map 实例**（零拷贝，行为与接线前一致）
     */
    fun stripProxy(headers: Map<String, String>): Map<String, String> {
        if (headers.isEmpty()) return headers
        val drop = headers.keys.filter { key ->
            key.equals(PROXY, ignoreCase = true) || key.startsWith(PROXY_PREFIX, ignoreCase = true)
        }
        return if (drop.isEmpty()) headers else headers.filterKeys { it !in drop }
    }
}

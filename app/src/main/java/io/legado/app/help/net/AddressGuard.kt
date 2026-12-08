package io.legado.app.help.net

/**
 * A2 / R-MD3-03：内链地址判定（纯函数，无 Android 依赖 ⇒ JVM 可单测）。
 *
 * 设计口径（spec §4.1 A2）：
 * 1. 书源/正文内链**默认不跳出应用**；
 * 2. 仅 `http`/`https` 允许在内置 WebView 打开（`ws`/`wss` 只用于页面内资源/长连，不作为可导航 scheme）；
 * 3. `file`/`ftp`/`javascript`/`data`/`content`/`intent` 等一律拒绝并记日志；
 * 4. 内网与回环（字面量）拒绝。
 *
 * 为什么不用 `android.net.Uri`：Uri 在纯 JVM 单测里不可用（Stub! 异常），
 * 而地址判定是安全边界，必须有可断言的单测覆盖 ⇒ 手写最小解析。
 */
object AddressGuard {

    /** 拒绝原因；[label] 直接进日志/提示（不含原始 URL） */
    enum class RejectReason(val label: String) {
        MALFORMED("地址格式不合法"),
        SCHEME("协议不在白名单"),
        PRIVATE_HOST("内网/回环地址"),
    }

    private val SCHEME_REGEX = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*):")

    /** 可在内置浏览器中导航的协议 */
    private val BROWSABLE_SCHEMES = setOf("http", "https")

    /** WebView 允许的协议（含长连） */
    private val WEBVIEW_SCHEMES = setOf("http", "https", "ws", "wss")

    /** 解析 scheme（小写）；无 scheme 返回 null */
    fun schemeOf(url: String?): String? {
        val text = url?.trim().orEmpty()
        if (text.isEmpty()) return null
        return SCHEME_REGEX.find(text)?.groupValues?.get(1)?.lowercase()
    }

    fun isBrowsableScheme(scheme: String?): Boolean =
        scheme != null && scheme.lowercase() in BROWSABLE_SCHEMES

    fun isWebViewScheme(scheme: String?): Boolean =
        scheme != null && scheme.lowercase() in WEBVIEW_SCHEMES

    /**
     * 取 host：去掉 userinfo 与 port；IPv6 字面量去掉方括号。
     *
     * 仅支持 `scheme://authority...` 形态；缺失 authority（如 `file:/path`）返回 null。
     */
    fun hostOf(url: String?): String? {
        val text = url?.trim().orEmpty()
        val scheme = schemeOf(text) ?: return null
        val rest = text.substringAfter("$scheme:", "")
        if (!rest.startsWith("//")) return null
        val authority = rest.removePrefix("//")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if (authority.isEmpty()) return null
        val hostPart = authority.substringAfterLast('@')
        if (hostPart.isEmpty()) return null
        return if (hostPart.startsWith("[")) {
            hostPart.substringAfter('[').substringBefore(']').ifEmpty { null }
        } else {
            hostPart.substringBefore(':').ifEmpty { null }
        }
    }

    /**
     * 是否内网/回环/不可路由地址（字面量判定，不做 DNS）。
     *
     * 覆盖：`localhost`/`*.localhost`/`*.local`、单标签主机名（如 `intranet`）、
     * IPv4 私有段（10/8、172.16/12、192.168/16）、回环（127/8）、链路本地（169.254/16）、
     * 运营商级 NAT（100.64/10）、`0.0.0.0`；
     * IPv6：`::1`、`::`、ULA（fc00::/7）、链路本地（fe80::/10）、v4-mapped 回退到 IPv4 判定。
     */
    fun isPrivateHost(host: String?): Boolean {
        val h = host?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase() ?: return false
        if (h.isEmpty()) return true
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true

        if (h.contains(':')) {
            if (h == "::1" || h == "::") return true
            if (h.startsWith("::ffff:")) return isPrivateHost(h.removePrefix("::ffff:"))
            val first = h.substringBefore(':')
            if (first.startsWith("fc") || first.startsWith("fd")) return true // ULA
            if (first.startsWith("fe80")) return true // link-local
            return false
        }

        val octets = h.split('.')
        if (octets.size == 4 && octets.all { (it.toIntOrNull() ?: -1) in 0..255 }) {
            val a = octets[0].toInt()
            val b = octets[1].toInt()
            return a == 0 || a == 127 ||
                a == 10 ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 169 && b == 254) ||
                (a == 100 && b in 64..127)
        }

        // 非 IP 字面量：单标签主机名（无点）视为内网；公网域名必须带点
        return !h.contains('.')
    }

    /**
     * 一次性判定「能否在应用内打开」。
     *
     * @return null = 放行；非 null = 拒绝原因
     */
    fun check(url: String?): RejectReason? {
        val text = url?.trim().orEmpty()
        if (text.isEmpty()) return RejectReason.MALFORMED
        val scheme = schemeOf(text) ?: return RejectReason.MALFORMED
        if (!isBrowsableScheme(scheme)) return RejectReason.SCHEME
        val host = hostOf(text) ?: return RejectReason.MALFORMED
        if (isPrivateHost(host)) return RejectReason.PRIVATE_HOST
        return null
    }
}

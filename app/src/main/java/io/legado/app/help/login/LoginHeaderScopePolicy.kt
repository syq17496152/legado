package io.legado.app.help.login

/**
 * T0-04：登录头作用域策略（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 背景：登录页会把书源 `header` 交给 WebView（`loadUrl(url, headerMap)`）。
 * 若登录页跳转到**非书源二级域**（第三方登录 / CDN / 统计域），这些头会连同凭据一起外发。
 *
 * 本策略提供三件事：
 * 1. [isCrossScope]：判定「目标 URL 是否已越出源站注册域」；
 * 2. [sanitizeHeaders]：严格模式（开关开启）且跨域时剥离凭据类头；**默认模式原样返回**（零行为变化）；
 * 3. [hasCredentialHeaders]：供调用方决定是否写告警日志（不落域名，只记指纹）。
 */
object LoginHeaderScopePolicy {

    /** 凭据类头关键字（小写匹配，去 `-`/`_` 后比较） */
    private val CREDENTIAL_KEYWORDS = listOf(
        "cookie", "authorization", "auth", "token", "session", "sign", "secret", "apikey", "password"
    )

    /** 常见二级后缀（`co.uk` / `com.cn` 这类需要多取一段） */
    private val SECOND_LEVEL_SUFFIX = setOf("com", "co", "org", "gov", "net", "edu", "ac")

    /**
     * 注册域（简化版 public suffix：仅识别「ccTLD + com/co/...」两级组合）。
     *
     * @return 小写注册域；空/非法返回 null
     */
    fun registrableDomain(host: String?): String? {
        if (host.isNullOrBlank()) return null
        val normalized = host.lowercase().trim().trim('.')
        if (normalized.isEmpty()) return null
        // IPv6 字面量（含冒号）没有「注册域」概念：按完整地址比较。
        // 否则 `::ffff:1.2.3.4` 会被按点拆成末两段而与他站坍缩成同一注册域。
        if (normalized.contains(':')) return normalized
        val parts = normalized.split('.').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        // IPv4 字面量：按完整地址比较。原实现取末两段 ⇒ `10.1.2.3` 与 `192.168.2.3`
        // 都归成 "2.3"，strict 模式下跨站凭据外发会被漏判。
        if (parts.size == 4 && parts.all { it.length <= 3 && it.all(Char::isDigit) }) {
            return parts.joinToString(".")
        }
        if (parts.size <= 2) return parts.joinToString(".")
        val tldIsCountry = parts.last().length == 2
        return if (tldIsCountry && parts[parts.size - 2] in SECOND_LEVEL_SUFFIX) {
            parts.takeLast(3).joinToString(".")
        } else {
            parts.takeLast(2).joinToString(".")
        }
    }

    /** 从 URL 取主机（无协议时按「首个 / 前」截断；解析失败返回 null） */
    fun hostOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val withoutScheme = url.substringAfter("://", url)
        val hostPart = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        // 2026-12-02 修正：先剥 userinfo（`user:pass@host`），否则 `substringBefore(':')` 会把
        // 用户名当成主机 —— 同域登录地址会被误判为跨域并剥离凭据，或反过来把凭据发到真跨域站点。
        val authority = hostPart.substringAfterLast('@')
        val host = when {
            authority.startsWith("[") -> authority.substringAfter('[').substringBefore(']')
            else -> authority.substringBefore(':')
        }.trim()
        if (host.isEmpty() || host.contains(' ')) return null
        return host
    }

    /**
     * 目标是否越出源站注册域（跨域）。
     *
     * 判定口径（保守，宁可漏报不误报）：
     * - 任一侧域名解析失败 ⇒ 返回 false（不凭据剥离、不告警，避免把正常请求打坏）；
     * - 同注册域（含子域）⇒ false；
     * - 注册域不同 ⇒ true。
     */
    fun isCrossScope(sourceUrl: String?, targetUrl: String?): Boolean {
        val sourceDomain = registrableDomain(hostOf(sourceUrl)) ?: return false
        val targetDomain = registrableDomain(hostOf(targetUrl)) ?: return false
        return sourceDomain != targetDomain
    }

    /** 头名是否凭据类（大小写/连字符/下划线不敏感） */
    fun isCredentialHeader(name: String): Boolean {
        val normalized = name.lowercase().replace("-", "").replace("_", "")
        return CREDENTIAL_KEYWORDS.any { normalized.contains(it) }
    }

    /** 是否含凭据类头（告警日志的触发条件） */
    fun hasCredentialHeaders(headers: Map<String, String>): Boolean =
        headers.keys.any(::isCredentialHeader)

    /**
     * 按策略得到实际外发的头。
     *
     * @param strict 开关（`AppConfig.loginHeaderScopeStrict`，默认 false）
     * @return strict=false 或未跨域时**原样返回同一实例**（零行为变化）；否则剔除凭据类头
     */
    fun sanitizeHeaders(
        headers: Map<String, String>,
        strict: Boolean,
        sourceUrl: String?,
        targetUrl: String?
    ): Map<String, String> {
        if (!strict) return headers
        if (!isCrossScope(sourceUrl, targetUrl)) return headers
        return headers.filterKeys { !isCredentialHeader(it) }
    }
}

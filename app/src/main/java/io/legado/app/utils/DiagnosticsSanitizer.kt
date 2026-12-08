package io.legado.app.utils

/**
 * CT-06：诊断文本脱敏（纯函数，无 Android 依赖，JVM 单测可覆盖）。
 *
 * 目标：导出播放诊断时不泄露**完整 URL / Cookie / Authorization / 密钥类字段**（AD-06 安全边界）。
 * 口径：
 * - URL 只保留 `scheme://host/path`，query 折叠为 `<N params>`（query 里最常见 key/sign/token）；
 * - `name=value` / `name: value` 形式中命中敏感名 ⇒ 值整体替换为 `***`；
 * - `Bearer xxx` 折叠为 `Bearer ***`；
 * - 非 URL、非敏感字段的普通文本原样保留（诊断可读性优先）。
 */
object DiagnosticsSanitizer {

    /** 敏感字段名（小写比较）；命中即整值打码。 */
    private val SENSITIVE_NAMES = setOf(
        "cookie",
        "set-cookie",
        "authorization",
        "token",
        "access_token",
        "refresh_token",
        "secret",
        "secret_key",
        "key",
        "key_hex",
        "sign",
        "signature",
        "x-ss-stub",
        "x-argus",
        "x-gorgon",
        "x-ladon",
        "x-medusa",
        "x-helios",
        "password",
        "passwd",
        "ticket",
        "device_id",
        "install_id",
        "cdid",
        "openudid",
        "clientudid"
    )

    /** URL 片段（到空白/引号/尖括号/中文标点前为止，避免把整句吞掉）。 */
    private val URL_REGEX = Regex("""https?://[^\s"'<>，。；、）】]+""")

    /** `name=value` / `name: value`；值只吃到分隔符，防止吞掉后续正常文本。 */
    private val PAIR_REGEX = Regex(
        """(?i)\b(cookie|set-cookie|authorization|token|access_token|refresh_token|secret|secret_key|key_hex|key|signature|sign|x-ss-stub|x-argus|x-gorgon|x-ladon|x-medusa|x-helios|password|passwd|ticket|device_id|install_id|cdid|openudid|clientudid)\s*([:=])\s*([^\s,;&"']+)"""
    )

    private val BEARER_REGEX = Regex("""(?i)\bBearer\s+[^\s,;"']+""")

    fun isSensitiveName(name: String): Boolean = name.trim().lowercase() in SENSITIVE_NAMES

    /**
     * URL 脱敏：保留 `scheme://host/path`，query 折叠为 `<N params>`，去掉 fragment 与 userinfo。
     *
     * 非 http(s) 输入原样返回（本地路径 / 协议名等由调用方决定是否展示）。
     */
    fun sanitizeUrl(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty()) return null
        val schemeEnd = text.indexOf("://")
        if (schemeEnd <= 0) return text
        val scheme = text.substring(0, schemeEnd)
        if (!scheme.equals("http", true) && !scheme.equals("https", true)) return text
        val rest = text.substring(schemeEnd + 3)
        val cut = rest.indexOfFirst { it == '?' || it == '#' }
        val hostAndPathRaw = if (cut < 0) rest else rest.substring(0, cut)
        val query = if (cut >= 0 && rest[cut] == '?') rest.substring(cut + 1).substringBefore('#') else ""
        val paramCount = if (query.isBlank()) 0 else query.split('&').count { it.isNotBlank() }
        // userinfo（user:pass@host）整体去掉：可能是凭据
        val at = hostAndPathRaw.indexOf('@')
        val hostAndPath = if (at > 0 && hostAndPathRaw.substring(0, at).contains(':')) {
            hostAndPathRaw.substring(at + 1)
        } else {
            hostAndPathRaw
        }
        return if (paramCount > 0) {
            "$scheme://$hostAndPath?<$paramCount params>"
        } else {
            "$scheme://$hostAndPath"
        }
    }

    /** 单行 header 脱敏：敏感名整值打码，其余走 [sanitizeText]。 */
    fun sanitizeHeader(name: String, value: String?): String {
        if (value.isNullOrBlank()) return ""
        return if (isSensitiveName(name)) "***" else sanitizeText(value)
    }

    /** 通用文本脱敏：URL → 折叠；敏感 `name=value` → `***`；Bearer → `***`。 */
    fun sanitizeText(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        var out = URL_REGEX.replace(text) { match ->
            sanitizeUrl(match.value) ?: "***"
        }
        out = BEARER_REGEX.replace(out, "Bearer ***")
        out = PAIR_REGEX.replace(out) { match ->
            val name = match.groupValues[1]
            val sep = match.groupValues[2]
            "$name$sep***"
        }
        return out
    }
}

package io.legado.app.help.log

/**
 * W4-5.15（R-NS-04）应用内日志**默认脱敏**。
 *
 * 背景：日志常夹带 Cookie/鉴权头/口令/API Key（书源登录、WebDAV、AI 渠道），
 * 直接展示或复制会把凭据带出应用。本对象只处理「键值对形式」的敏感字段，
 * 保留键名与上下文，值统一替换为 `***`（可定位问题但不泄露内容）。
 *
 * 纯函数（可 JVM 单测）；不改变 AppLog 内存原文，只在**查看/复制/导出**时套用。
 */
object LogRedactor {

    /** 值结束边界：空白、逗号、分号、`&`、引号、尖括号、换行 */
    private const val VALUE = """["']?([^\s,;&"'<>]+)"""

    /** 敏感键（大小写不敏感，允许 `-`/`_` 连接） */
    private const val KEYS =
        "set-cookie|cookie|authorization|proxy-authorization|token|access_token|refresh_token|" +
            "id_token|password|passwd|pwd|secret|client_secret|api[-_]?key|x-api-key|sessionid|session_id"

    private val kvPattern = Regex("""(?i)\b($KEYS)\b(\s*[:=]\s*)""" + VALUE)

    /** `Bearer xxx` / `Basic xxx` 认证头值 */
    private val bearerPattern = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]{8,}""")

    /**
     * 脱敏文本；`null` 返回 null，空串原样返回。
     *
     * 两层规则：键值对（保留键）→ 认证方案值（保留方案名）。
     */
    fun redact(text: String?): String {
        if (text.isNullOrEmpty()) return text ?: ""
        // 先处理键值对；`Authorization: Bearer xxx` 只遮值（方案名留给下一层处理）
        var result = kvPattern.replace(text) { match ->
            val value = match.groupValues[3]
            if (value.equals("Bearer", ignoreCase = true) || value.equals("Basic", ignoreCase = true)) {
                match.value
            } else {
                "${match.groupValues[1]}${match.groupValues[2]}***"
            }
        }
        result = bearerPattern.replace(result) { match ->
            "${match.groupValues[1]} ***"
        }
        return result
    }
}

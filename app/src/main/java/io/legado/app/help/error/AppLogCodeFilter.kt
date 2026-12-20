package io.legado.app.help.error

/**
 * R30.8 AppLogDialog 按错误码检索（纯函数，无 Android 依赖）。
 *
 * 口径：对日志消息做「包含匹配」，忽略大小写与查询首尾空白；空白查询视为不过滤。
 * 只做文本匹配，不解析/不访问任何业务数据。
 */
object AppLogCodeFilter {

    /** 归一化查询词：空串/纯空白返回 null（表示不过滤）。 */
    fun normalizeQuery(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

    /** 单条消息是否命中查询词；查询词为空恒命中。 */
    fun matches(message: String?, query: String?): Boolean {
        val q = normalizeQuery(query) ?: return true
        return message.orEmpty().contains(q, ignoreCase = true)
    }

    /** 按查询词过滤消息列表（空白查询返回原列表）。 */
    fun filterMessages(messages: List<String?>, query: String?): List<String> {
        val q = normalizeQuery(query) ?: return messages.mapNotNull { it }
        return messages.mapNotNull { msg -> msg?.takeIf { it.contains(q, ignoreCase = true) } }
    }
}

package io.legado.app.help.source

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.security.MessageDigest

/**
 * T0-08：规则集内容摘要（订阅内容指纹）。
 *
 * 目的：识别「上游内容是否真的变了」，避免同一订阅每次启动都重弹确认，也避免内容被替换后无提示落库。
 *
 * 规范化口径（保证字段顺序/源顺序抖动不影响摘要）：
 * - 对象按字段名升序输出；
 * - 数组元素先各自规范化再按字典序排序（规则集是集合，顺序无业务含义）；
 * - 无法解析为 JSON 时退回「原文摘要」，只用于识别变化。
 */
object RuleSetDigest {

    /** 摘要算法版本：算法变更时递增，避免旧信任记录被误判为「内容变化」。 */
    const val VERSION = 1

    fun digest(raw: String): String = sha256(canonical(raw))

    fun canonical(raw: String): String {
        val element = kotlin.runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return raw
        return buildString { appendCanonical(element) }
    }

    private fun StringBuilder.appendCanonical(element: JsonElement) {
        when {
            element.isJsonObject -> {
                append('{')
                element.asJsonObject.entrySet()
                    .sortedBy { it.key }
                    .forEachIndexed { index, entry ->
                        if (index > 0) append(',')
                        append(JsonPrimitive(entry.key))
                        append(':')
                        appendCanonical(entry.value)
                    }
                append('}')
            }

            element.isJsonArray -> {
                // 数组按规范化文本排序：源列表顺序抖动不应触发「内容已变化」
                val items = element.asJsonArray.map { item ->
                    buildString { appendCanonical(item) }
                }.sorted()
                append('[')
                items.forEachIndexed { index, item ->
                    if (index > 0) append(',')
                    append(item)
                }
                append(']')
            }

            else -> append(element.toString())
        }
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

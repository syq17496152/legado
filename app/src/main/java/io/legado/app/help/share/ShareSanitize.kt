package io.legado.app.help.share

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * R28.3 分享前脱敏检查（纯函数，无 Android 依赖）。
 *
 * 只按 JSON 键名识别敏感字段（cookie/header/loginUrl/token 等），不读取、不记录字段值；
 * 「移除后分享」返回去掉敏感键的 JSON 副本，调用方原对象（本地源）不受影响。
 */
data class SensitiveField(
    /** JSON 路径，如 `header` 或 `sources[0].loginUrl`；仅用于定位，不含字段值 */
    val path: String,
    /** 命中的键名（保留原始大小写） */
    val fieldName: String
)

data class ShareSanitizeResult(
    /** 命中的敏感字段列表（按遍历顺序） */
    val hits: List<SensitiveField>,
    /** 去除敏感字段后的 JSON 文本；输入非法/为空时原样返回 */
    val sanitizedJson: String
) {
    val hasSensitive: Boolean get() = hits.isNotEmpty()

    /** 命中字段名（去重、保序） */
    val hitFieldNames: List<String>
        get() = hits.map { it.fieldName }.distinct()
}

object ShareSanitize {

    /**
     * 视为敏感的键名（小写比较）。
     * 覆盖设计文档 §2.2 的 cookie/header/loginUrl/loginUi/token 及同类登录凭据。
     */
    private val SENSITIVE_KEYS: Set<String> = setOf(
        "cookie", "cookies",
        "header", "headers",
        "loginurl", "loginui",
        "token", "accesstoken", "refreshtoken",
        "authorization", "apikey", "password", "secret"
    )

    fun isSensitiveKey(key: String?): Boolean =
        key != null && key.trim().lowercase() in SENSITIVE_KEYS

    /** 仅扫描命中字段，不修改内容。 */
    fun scan(json: String?): List<SensitiveField> {
        val root = parse(json) ?: return emptyList()
        val hits = mutableListOf<SensitiveField>()
        collect(root, "", hits)
        return hits
    }

    /**
     * 扫描并生成脱敏副本。
     * 非法/空白 JSON：hits 为空且 sanitizedJson 原样返回（不抛异常）。
     * 无命中：sanitizedJson 为输入原文，避免无谓重排。
     */
    fun sanitize(json: String?): ShareSanitizeResult {
        val raw = json.orEmpty()
        val root = parse(raw) ?: return ShareSanitizeResult(emptyList(), raw)
        val hits = mutableListOf<SensitiveField>()
        collect(root, "", hits)
        if (hits.isEmpty()) return ShareSanitizeResult(emptyList(), raw)
        return ShareSanitizeResult(hits, removeSensitive(root).toString())
    }

    /**
     * 日志摘要：只输出字段名与数量，禁止包含字段值。
     * 示例：`share_sanitize fields=header,cookie count=2`
     */
    fun logSummary(hits: List<SensitiveField>): String {
        if (hits.isEmpty()) return "share_sanitize fields= count=0"
        val names = hits.map { it.fieldName }.distinct().joinToString("|")
        return "share_sanitize fields=$names count=${hits.size}"
    }

    private fun parse(json: String?): JsonElement? {
        val raw = json?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return kotlin.runCatching { JsonParser.parseString(raw) }.getOrNull()
    }

    private fun collect(element: JsonElement, path: String, hits: MutableList<SensitiveField>) {
        when {
            element.isJsonObject -> {
                val obj = element.asJsonObject
                for ((key, value) in obj.entrySet()) {
                    val childPath = if (path.isEmpty()) key else "$path.$key"
                    if (isSensitiveKey(key)) {
                        hits.add(SensitiveField(childPath, key))
                    }
                    collect(value, childPath, hits)
                }
            }
            element.isJsonArray -> {
                val array = element.asJsonArray
                for (index in 0 until array.size()) {
                    val childPath = if (path.isEmpty()) "[$index]" else "$path[$index]"
                    collect(array[index], childPath, hits)
                }
            }
        }
    }

    /** 深拷贝并去掉敏感键；原始 JsonElement 不被修改。 */
    private fun removeSensitive(element: JsonElement): JsonElement {
        return when {
            element.isJsonObject -> {
                val source = element.asJsonObject
                val copy = JsonObject()
                for ((key, value) in source.entrySet()) {
                    if (isSensitiveKey(key)) continue
                    copy.add(key, removeSensitive(value))
                }
                copy
            }
            element.isJsonArray -> {
                val source = element.asJsonArray
                val copy = JsonArray()
                for (item in source) {
                    copy.add(removeSensitive(item))
                }
                copy
            }
            else -> element.deepCopy()
        }
    }
}

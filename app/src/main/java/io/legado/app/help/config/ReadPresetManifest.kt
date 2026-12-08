package io.legado.app.help.config

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.utils.GSON

/**
 * W4-5.18（R-NG-02）阅读预设的资源化清单（纯函数，便于 JVM 单测）。
 *
 * 形态：主题包 `theme.json` 的**可选** `preset` 字段，或一个**只含预设**的小清单：
 * ```json
 * { "name": "我的预设", "preset": { id, name, config, prefs } }
 * ```
 *
 * 约束：
 * - 只读取 `preset` 段；主题资产（config/背景图）不在此层解释；
 * - 解析失败/缺字段一律返回 null（调用方按「不是预设包」继续走原有主题导入），
 *   绝不让一次坏 JSON 阻断主题包导入。
 */
object ReadPresetManifest {

    private const val KEY_PRESET = "preset"

    /** 序列化「仅预设」资源包（不含任何主题资产字段）。 */
    fun encode(preset: ReadPreset): String {
        val root = JsonObject()
        root.addProperty("name", preset.name)
        root.add(KEY_PRESET, GSON.toJsonTree(preset))
        return GSON.toJson(root)
    }

    /** 从清单 JSON 中取出预设；无 `preset` 段或解析失败返回 null。 */
    fun decode(json: String?): ReadPreset? {
        if (json.isNullOrBlank()) return null
        return kotlin.runCatching {
            val root = JsonParser.parseString(json)
            if (!root.isJsonObject) return null
            val presetNode = root.asJsonObject.get(KEY_PRESET) ?: return null
            GSON.fromJson(presetNode, ReadPreset::class.java)
        }.getOrNull()
    }

    /** 该 JSON 是否是「只含预设」的资源包（无主题 config 段）。 */
    fun isPresetOnly(json: String?): Boolean {
        if (decode(json) == null) return false
        return kotlin.runCatching {
            val obj = JsonParser.parseString(json).asJsonObject
            !obj.has("config") && !obj.has("light") && !obj.has("dark")
        }.getOrDefault(false)
    }
}

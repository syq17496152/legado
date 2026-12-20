package io.legado.app.help.config

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * R27.2 主题包导入校验器（纯函数，无 Android 依赖）。
 *
 * 三档结果：
 *  - 拒绝：空文件 / JSON 解析失败 / 非对象 ⇒ 无 config + 可读拒绝原因；
 *  - 静默修复：类型错误字段跳过、越界值钳制到边界、未知字段忽略、缺字段用默认值；
 *  - 提示：所有修复合并成**一条**可读提示（不逐字段弹窗）。
 *
 * 运行期消费点仍保留 `coerceIn` 兜底（双保险）；不加 schema version（AD-17 靠字段名 + 禁删字段）。
 */
object ThemePackageValidator {

    const val REJECT_MESSAGE = "文件损坏或不是主题包"

    /** 允许的字段集合（与 ThemeConfig.Config 字段一一对应；新增字段须同步此处）。 */
    private val KNOWN_FIELDS = setOf(
        "themeName", "isNightTheme", "primaryColor", "accentColor", "backgroundColor",
        "bottomBackground", "transparentNavBar", "backgroundImgPath", "backgroundImgBlur",
        "backgroundImgCrop", "bookInfoBackgroundImgPath", "bookInfoScrimStrength",
        "panelBackgroundImgPath", "panelBackgroundScaleType", "panelBorderColor",
        "panelBorderAlpha", "uiCornerScale", "uiLayoutAlpha", "dialogAlpha", "cardColor",
        "mutedColor", "searchFieldBackgroundColor", "tabBackgroundColor", "shelfColor",
        "cardShadow", "cardBackgroundBlur", "uiCornerSearchFollow", "fontScale",
        "uiFontPath", "titleFontPath", "uiFontColor", "titleFontColor"
    )

    /** 字段 → 可读标签（仅用于合并提示）。 */
    private val FIELD_LABELS = mapOf(
        "bookInfoScrimStrength" to "遮罩强度",
        "panelBorderAlpha" to "面板描边透明度",
        "uiLayoutAlpha" to "界面不透明度",
        "dialogAlpha" to "弹窗不透明度",
        "fontScale" to "字号缩放",
        "cardShadow" to "卡片阴影",
        "cardBackgroundBlur" to "卡片背景模糊",
        "uiCornerScale" to "圆角比例"
    )

    data class Clamp(val field: String, val from: String, val to: String)

    data class Report(
        val config: ThemeConfig.Config?,
        val rejected: Boolean,
        val message: String?,
        val typeErrorCount: Int,
        val unknownFields: List<String>,
        val clamps: List<Clamp>,
        val repairedCount: Int
    ) {
        val accepted: Boolean get() = !rejected && config != null
    }

    /** 校验原始配置 JSON 文本（主题包内 `*.json` 的 config 内容）。 */
    fun validate(rawJson: String?): Report {
        if (rawJson.isNullOrBlank()) return rejected()
        val element = try {
            JsonParser.parseString(rawJson)
        } catch (_: Throwable) {
            return rejected()
        }
        if (element == null || !element.isJsonObject) return rejected()
        return validate(element.asJsonObject)
    }

    /** 校验已解析的 JSON 对象（供包解析链路直接复用）。 */
    fun validate(obj: JsonObject): Report {
        var typeErrors = 0
        val unknown = obj.keySet().filter { it !in KNOWN_FIELDS }

        fun str(key: String, default: String?): String? {
            val e = obj.get(key) ?: return default
            if (e.isJsonNull) return default
            if (!e.isJsonPrimitive || !e.asJsonPrimitive.isString) {
                typeErrors++
                return default
            }
            return e.asString
        }

        fun bool(key: String, default: Boolean): Boolean {
            val e = obj.get(key) ?: return default
            if (e.isJsonNull) return default
            if (!e.isJsonPrimitive || !e.asJsonPrimitive.isBoolean) {
                typeErrors++
                return default
            }
            return e.asBoolean
        }

        fun intOrNull(key: String): Int? {
            val e = obj.get(key) ?: return null
            if (e.isJsonNull) return null
            val v = numberOrNull(e)
            if (v == null || !isIntegral(v)) {
                typeErrors++
                return null
            }
            return v.toInt()
        }

        fun floatOrNull(key: String): Float? {
            val e = obj.get(key) ?: return null
            if (e.isJsonNull) return null
            val v = numberOrNull(e)
            if (v == null) {
                typeErrors++
                return null
            }
            return v.toFloat()
        }

        val clamps = mutableListOf<Clamp>()

        fun clampInt(value: Int?, min: Int, max: Int, field: String): Int? {
            if (value == null) return null
            val clamped = value.coerceIn(min, max)
            if (clamped != value) {
                clamps.add(Clamp(field, value.toString(), clamped.toString()))
            }
            return clamped
        }

        fun clampFloat(value: Float?, min: Float, max: Float, field: String): Float? {
            if (value == null) return null
            val clamped = value.coerceIn(min, max)
            if (clamped != value) {
                clamps.add(Clamp(field, value.toString(), clamped.toString()))
            }
            return clamped
        }

        // 缺字段用默认值（不提示）；类型错误计次并回落默认值。
        val themeName = str("themeName", "") ?: ""
        val isNightTheme = bool("isNightTheme", false)
        val primaryColor = str("primaryColor", DEFAULT_PRIMARY) ?: DEFAULT_PRIMARY
        val accentColor = str("accentColor", DEFAULT_ACCENT) ?: DEFAULT_ACCENT
        val backgroundColor = str("backgroundColor", DEFAULT_BG_DAY) ?: DEFAULT_BG_DAY
        val bottomBackground = str("bottomBackground", DEFAULT_BOTTOM_DAY) ?: DEFAULT_BOTTOM_DAY
        val transparentNavBar = bool("transparentNavBar", true)
        val backgroundImgPath = str("backgroundImgPath", null)
        val backgroundImgBlur = intOrNull("backgroundImgBlur") ?: 0
        val backgroundImgCrop = str("backgroundImgCrop", null)
        val bookInfoBackgroundImgPath = str("bookInfoBackgroundImgPath", null)
        val bookInfoScrimStrength = clampInt(intOrNull("bookInfoScrimStrength"), 0, 100, "bookInfoScrimStrength")
        val panelBackgroundImgPath = str("panelBackgroundImgPath", null)
        val rawScaleType = str("panelBackgroundScaleType", ThemeConfig.PANEL_BG_CROP)
        val panelBackgroundScaleType = if (
            rawScaleType == ThemeConfig.PANEL_BG_CROP || rawScaleType == ThemeConfig.PANEL_BG_FIT
        ) {
            rawScaleType
        } else {
            clamps.add(
                Clamp("panelBackgroundScaleType", rawScaleType ?: "", ThemeConfig.PANEL_BG_CROP)
            )
            ThemeConfig.PANEL_BG_CROP
        }
        val panelBorderColor = str("panelBorderColor", null)
        val panelBorderAlpha = clampInt(intOrNull("panelBorderAlpha"), 0, 100, "panelBorderAlpha")
        val uiCornerScale = clampFloat(floatOrNull("uiCornerScale"), 0f, 3f, "uiCornerScale")
        val uiLayoutAlpha = clampInt(intOrNull("uiLayoutAlpha"), 0, 100, "uiLayoutAlpha")
        val dialogAlpha = clampInt(intOrNull("dialogAlpha"), 0, 100, "dialogAlpha")
        val cardColor = str("cardColor", null)
        val mutedColor = str("mutedColor", null)
        val searchFieldBackgroundColor = str("searchFieldBackgroundColor", null)
        val tabBackgroundColor = str("tabBackgroundColor", null)
        val shelfColor = str("shelfColor", null)
        val cardShadow = clampInt(intOrNull("cardShadow"), 0, 24, "cardShadow")
        val cardBackgroundBlur = clampFloat(floatOrNull("cardBackgroundBlur"), 0f, 25f, "cardBackgroundBlur")
        val uiCornerSearchFollow = optBool("uiCornerSearchFollow", obj) { typeErrors++ }
        val fontScale = clampInt(intOrNull("fontScale"), 0, 16, "fontScale")
        val uiFontPath = str("uiFontPath", null)
        val titleFontPath = str("titleFontPath", null)
        val uiFontColor = str("uiFontColor", null)
        val titleFontColor = str("titleFontColor", null)

        val config = ThemeConfig.Config(
            themeName = themeName,
            isNightTheme = isNightTheme,
            primaryColor = primaryColor,
            accentColor = accentColor,
            backgroundColor = backgroundColor,
            bottomBackground = bottomBackground,
            transparentNavBar = transparentNavBar,
            backgroundImgPath = backgroundImgPath,
            backgroundImgBlur = backgroundImgBlur,
            backgroundImgCrop = backgroundImgCrop,
            bookInfoBackgroundImgPath = bookInfoBackgroundImgPath,
            bookInfoScrimStrength = bookInfoScrimStrength,
            panelBackgroundImgPath = panelBackgroundImgPath,
            panelBackgroundScaleType = panelBackgroundScaleType,
            panelBorderColor = panelBorderColor,
            panelBorderAlpha = panelBorderAlpha,
            uiCornerScale = uiCornerScale,
            uiLayoutAlpha = uiLayoutAlpha,
            dialogAlpha = dialogAlpha,
            cardColor = cardColor,
            mutedColor = mutedColor,
            searchFieldBackgroundColor = searchFieldBackgroundColor,
            tabBackgroundColor = tabBackgroundColor,
            shelfColor = shelfColor,
            cardShadow = cardShadow,
            cardBackgroundBlur = cardBackgroundBlur,
            uiCornerSearchFollow = uiCornerSearchFollow,
            fontScale = fontScale,
            uiFontPath = uiFontPath,
            titleFontPath = titleFontPath,
            uiFontColor = uiFontColor,
            titleFontColor = titleFontColor
        )

        val parts = mutableListOf<String>()
        if (typeErrors > 0) parts.add("$typeErrors 个字段类型错误，已跳过")
        if (clamps.isNotEmpty()) {
            parts.add(clamps.joinToString("、") { clamp ->
                val label = FIELD_LABELS[clamp.field] ?: clamp.field
                "$label ${clamp.from} → ${clamp.to}"
            })
        }
        if (unknown.isNotEmpty()) parts.add("${unknown.size} 个未知字段已忽略")
        val message = parts.takeIf { it.isNotEmpty() }?.joinToString("；")

        return Report(
            config = config,
            rejected = false,
            message = message,
            typeErrorCount = typeErrors,
            unknownFields = unknown,
            clamps = clamps,
            repairedCount = typeErrors + clamps.size + unknown.size
        )
    }

    /**
     * R27.6 三档校验的「仅观感提示」：只有越界钳制会改变显示观感时才进用户提示；
     * 类型错 / 未知字段属于静默修复，不打扰普通用户。
     */
    fun visualHint(report: Report): String? {
        if (report.rejected || report.clamps.isEmpty()) return null
        return report.clamps.joinToString("、") { clamp ->
            val label = FIELD_LABELS[clamp.field] ?: clamp.field
            "$label ${clamp.from} → ${clamp.to}"
        }
    }

    private fun rejected() = Report(
        config = null,
        rejected = true,
        message = REJECT_MESSAGE,
        typeErrorCount = 0,
        unknownFields = emptyList(),
        clamps = emptyList(),
        repairedCount = 0
    )

    private fun numberOrNull(e: JsonElement): Double? {
        if (!e.isJsonPrimitive || !e.asJsonPrimitive.isNumber) return null
        return try {
            e.asDouble
        } catch (_: Throwable) {
            null
        }
    }

    private fun isIntegral(v: Double): Boolean = v == Math.floor(v) && !v.isInfinite()

    private fun optBool(key: String, obj: JsonObject, onTypeError: () -> Unit): Boolean? {
        val e = obj.get(key) ?: return null
        if (e.isJsonNull) return null
        if (!e.isJsonPrimitive || !e.asJsonPrimitive.isBoolean) {
            onTypeError()
            return null
        }
        return e.asBoolean
    }

    private const val DEFAULT_PRIMARY = "#795548"
    private const val DEFAULT_ACCENT = "#E53935"
    private const val DEFAULT_BG_DAY = "#F5F5F5"
    private const val DEFAULT_BOTTOM_DAY = "#EEEEEE"
}

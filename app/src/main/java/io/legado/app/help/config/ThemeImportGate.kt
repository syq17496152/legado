package io.legado.app.help.config

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * R27.6 主题包导入三档校验门（纯函数，无 Android 依赖）。
 *
 * - [Tier.REJECTED]：manifest 非 JSON 对象 / config 非对象 / 校验器拒绝 ⇒ 阻断并给一条可读原因
 * - [Tier.SILENT_REPAIRED]：仅有类型错或未知字段 ⇒ 静默采用修复后的配置，不打扰用户
 * - [Tier.HINTED]：仅越界钳制影响观感 ⇒ 采用修复后配置，并给普通用户一条提示
 * - [Tier.UNCHANGED]：无需修复
 */
object ThemeImportGate {

    enum class Tier { UNCHANGED, SILENT_REPAIRED, HINTED, REJECTED }

    data class Result(
        val tier: Tier,
        val config: ThemeConfig.Config?,
        val hint: String?,
        val message: String?
    )

    /** 校验 theme.json 原始文本；只校验其 `config` 字段（缺失或 null 视为旧版包/无配置包，不改动）。 */
    fun validateManifest(rawJson: String): Result {
        val root = kotlin.runCatching { JsonParser.parseString(rawJson) }.getOrNull()
        if (root == null || !root.isJsonObject) return rejected()
        val configElement = root.asJsonObject.get("config")
        if (configElement == null || configElement.isJsonNull) {
            return Result(Tier.UNCHANGED, null, null, null)
        }
        if (!configElement.isJsonObject) return rejected()
        return validateConfig(configElement.asJsonObject)
    }

    /** 直接校验 config 对象（供单测与复用）。 */
    fun validateConfig(obj: JsonObject): Result {
        val report = ThemePackageValidator.validate(obj)
        if (report.rejected || report.config == null) {
            return Result(Tier.REJECTED, null, null, report.message)
        }
        val hint = ThemePackageValidator.visualHint(report)
        val tier = when {
            hint != null -> Tier.HINTED
            report.repairedCount > 0 -> Tier.SILENT_REPAIRED
            else -> Tier.UNCHANGED
        }
        return Result(tier, report.config, hint, hint)
    }

    private fun rejected() = Result(
        tier = Tier.REJECTED,
        config = null,
        hint = null,
        message = ThemePackageValidator.REJECT_MESSAGE
    )
}

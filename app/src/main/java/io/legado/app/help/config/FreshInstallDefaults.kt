package io.legado.app.help.config

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean

/**
 * AD-06 / 3.3 + 4.1：全新安装首启默认值（只影响首装，老用户升级零感知）。
 *
 * 触发条件：`LocalConfig.versionCode == 0L`（全新安装）且未写过幂等标记 [PreferKey.uiFreshDefaultsApplied]。
 * 调用点：`App.onCreate` 暗夜紫首装块（L260）之后、`applyDayNightInit`（L261）之前**同步**执行——
 * 此时业务尚未读这些 computed getter，不会出现「单例已加载旧值」的竞态。
 *
 * 默认键共 **10 个**（见 [buildFreshInstallDefaults]），另单写幂等标记 1 个。
 * - 底栏 = 常规（`mainLayoutPreset=regular`），非磨砂/悬浮；顶栏 = regular
 * - 发现/订阅 = 经典版（`discoveryPageMode=legacy` + `modernDiscoveryPage=false` + `modernRssPage=false`）
 * - 书架 = 文件夹（`bookGroupStyle=1`）；订阅 = 按分组 + 文件夹（`sourceGroupStyle=2` + `sourceGroupMode=1`）
 * - `sourceConfigMigrated=true` 阻止布局迁移在首启读值时重写
 * - `manageBgAlpha=0`（管理页 0=透出底图，AD-07）
 *
 * 升级安装（versionCode>0）不写任何键；暗夜紫套件 binding preset=REGULAR 已写 regular，无需补写。
 */
internal object FreshInstallDefaults {

    /**
     * 纯函数：给定 versionCode 与是否已应用，返回要写入的默认键集合（空 ⇒ 不写）。
     * `versionCode==0L` 且未应用 ⇒ 恰好 10 个键；其它情况返回空 Map。
     */
    internal fun buildFreshInstallDefaults(
        versionCode: Long,
        alreadyApplied: Boolean
    ): Map<String, Any?> {
        if (versionCode != 0L || alreadyApplied) return emptyMap()
        return linkedMapOf(
            PreferKey.mainLayoutPreset to "regular",
            PreferKey.defaultTopBarStyle to "regular",
            PreferKey.discoveryPageMode to "legacy",
            PreferKey.modernDiscoveryPage to false,
            PreferKey.modernRssPage to false,
            PreferKey.bookGroupStyle to 1,
            PreferKey.sourceGroupStyle to 2,
            PreferKey.sourceGroupMode to 1,
            PreferKey.sourceConfigMigrated to true,
            PreferKey.manageBgAlpha to 0
        )
    }

    /** 在 `App.onCreate` 同步调用：需要时单 editor 原子写入 10 键 + 幂等标记。 */
    fun ensureApplied(context: Context) {
        val versionCode = LocalConfig.versionCode
        val alreadyApplied = context.getPrefBoolean(PreferKey.uiFreshDefaultsApplied, false)
        val defaults = buildFreshInstallDefaults(versionCode, alreadyApplied)
        if (defaults.isEmpty()) return
        val edit = context.defaultSharedPreferences.edit()
        defaults.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Int -> edit.putInt(key, value)
                else -> Unit
            }
        }
        // 幂等标记与 defaults 同批提交，避免中途被杀后重复执行
        edit.putBoolean(PreferKey.uiFreshDefaultsApplied, true)
        edit.apply()
    }
}

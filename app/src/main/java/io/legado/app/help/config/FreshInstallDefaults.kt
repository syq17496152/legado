package io.legado.app.help.config

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean

/**
 * AD-06 / 3.3 + 4.1 + `set-fresh-install-defaults-20261220`：全新安装首启默认值（只影响首装，老用户升级零感知）。
 *
 * 触发条件：`LocalConfig.versionCode == 0L`（全新安装）且未写过幂等标记 [PreferKey.uiFreshDefaultsApplied]。
 * 调用点：`App.onCreate` 首装主题块之后、`applyDayNightInit` 之前**同步**执行——
 * 此时业务尚未读这些 computed getter，不会出现「单例已加载旧值」的竞态。
 *
 * 默认键共 **20 个**（见 [buildFreshInstallDefaults]），另单写幂等标记 1 个：
 * - 主题：`themeMode=2`（夜间）；`uiFreshFlowKitPending=true` 通知 IO 启动阶段一次性自动套用流光幻境套件
 * - 布局：书架/订阅/发现三端文件夹（`bookGroupStyle=1`、`sourceGroupStyle=2`+`sourceGroupMode=1`、`exploreFolderView=true`）
 * - 发现/订阅走经典版（`discoveryPageMode=legacy` + `modernDiscoveryPage=false` + `modernRssPage=false`），保证文件夹形态可见
 * - 底栏/顶栏基线：`mainLayoutPreset=regular`、`defaultTopBarStyle=regular`（流光幻境套件套用后按其规范投影为悬浮玻璃+文字）
 * - 优质特性默认开：书架未读强调/阅读进度/最后更新时间/追更数/快滑条、文件夹面板液态玻璃（Android 13+ 生效）、正文插图超时重试
 * - `sourceConfigMigrated=true` 阻止布局迁移在首启读值时重写；`manageBgAlpha=0`（管理页透出底图，AD-07）
 *
 * 升级安装（versionCode>0）不写任何键；不改任何 AppConfig getter 默认值，存量用户行为零变化。
 */
internal object FreshInstallDefaults {

    /**
     * 纯函数：给定 versionCode 与是否已应用，返回要写入的默认键集合（空 ⇒ 不写）。
     * `versionCode==0L` 且未应用 ⇒ 恰好 20 个键；其它情况返回空 Map。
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
            PreferKey.manageBgAlpha to 0,
            // 首装默认主题：夜间模式 + 流光幻境套件（IO 预置后一次性自动套用）
            PreferKey.themeMode to "2",
            PreferKey.uiFreshFlowKitPending to true,
            // 发现端文件夹模式显式固化（AppConfig 缺省虽为 true，写入防后续默认漂移）
            PreferKey.exploreFolderView to true,
            // 优质特性默认开启（仅全新安装；均有设置开关可自行关闭）
            PreferKey.bookshelfUnreadEmphasis to true,
            PreferKey.showBookshelfReadProgress to true,
            PreferKey.showLastUpdateTime to true,
            PreferKey.showWaitUpCount to true,
            PreferKey.showBookshelfFastScroller to true,
            PreferKey.folderPanelLiquidGlass to true,
            PreferKey.imageLoadPolicyEnabled to true
        )
    }

    /** 在 `App.onCreate` 同步调用：需要时单 editor 原子写入 20 键 + 幂等标记。 */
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

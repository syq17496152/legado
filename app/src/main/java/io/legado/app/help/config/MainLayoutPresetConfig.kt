package io.legado.app.help.config

import android.content.Context
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

object MainLayoutPresetConfig {

    const val PRESET_DEFAULT = "default"
    const val PRESET_REGULAR = "regular"
    const val PRESET_SIDEBAR = "sidebar"

    private val validPresets = setOf(PRESET_DEFAULT, PRESET_REGULAR, PRESET_SIDEBAR)

    fun currentPreset(): String {
        return appCtx.getPrefString(PreferKey.mainLayoutPreset, PRESET_DEFAULT)
            ?.takeIf { it in validPresets }
            ?: PRESET_DEFAULT
    }

    fun defaultBottomLayoutMode(): String {
        return when (currentPreset()) {
            PRESET_REGULAR -> "standard"
            PRESET_SIDEBAR -> "sidebar"
            else -> "floating"
        }
    }

    fun defaultTopBarStyle(): String {
        return appCtx.getPrefString(PreferKey.defaultTopBarStyle, TopBarConfig.STYLE_DEFAULT)
            ?.takeIf { it in setOf(TopBarConfig.STYLE_DEFAULT, TopBarConfig.STYLE_REGULAR) }
            ?: when (currentPreset()) {
                PRESET_REGULAR -> TopBarConfig.STYLE_REGULAR
                else -> TopBarConfig.STYLE_DEFAULT
            }
    }

    // 默认 true：底栏悬浮搜索按钮删除后，顶栏搜索是「书架 / 我的」的搜索入口（用户裁决 2026-09-27）
    fun defaultTopBarShowSearch(): Boolean {
        return appCtx.getPrefBoolean(PreferKey.defaultTopBarShowSearch, true)
    }

    /** 预设 → 底栏布局模式（纯函数，可单测）。 */
    internal fun bottomLayoutModeOf(preset: String): String {
        return when (preset) {
            PRESET_REGULAR -> "standard"
            PRESET_SIDEBAR -> "sidebar"
            else -> "floating"
        }
    }

    /** 预设 → 默认顶栏样式（纯函数，可单测）。 */
    internal fun topBarStyleOf(preset: String): String {
        return when (preset) {
            PRESET_REGULAR -> TopBarConfig.STYLE_REGULAR
            else -> TopBarConfig.STYLE_DEFAULT
        }
    }

    fun apply(context: Context, preset: String, notify: Boolean = true) {
        val nextPreset = preset.takeIf { it in validPresets } ?: PRESET_DEFAULT
        val topBarStyle = topBarStyleOf(nextPreset)
        val bottomLayoutMode = bottomLayoutModeOf(nextPreset)
        context.putPrefString(PreferKey.mainLayoutPreset, nextPreset)
        context.putPrefString(PreferKey.defaultTopBarStyle, topBarStyle)
        context.putPrefString(PreferKey.navigationBarPackageDay, NavigationBarIconConfig.DEFAULT_DIR_NAME)
        context.putPrefString(PreferKey.navigationBarPackageNight, NavigationBarIconConfig.DEFAULT_DIR_NAME)
        context.putPrefString(PreferKey.topBarPackageDay, TopBarConfig.DEFAULT_DIR_NAME)
        context.putPrefString(PreferKey.topBarPackageNight, TopBarConfig.DEFAULT_DIR_NAME)
        context.putPrefBoolean(PreferKey.defaultTopBarShowSearch, true)
        AppConfig.bottomBarLayoutMode = bottomLayoutMode
        AppConfig.bottomBarSidebarGravity = "start"
        // 2026-12-13 修复「悬浮底栏毛玻璃凭空消失」：预设不再按布局写 effectMode。
        // 原因：standard 模式在 MainActivity 里本就强制走实色壳（effectMode 对其无效），
        // 而写 "solid" 会污染悬浮模式的偏好 —— 用户切过「常规」再切回「悬浮」后底栏仍是实色。
        // 预设语义是「一键复位外观」，故统一复位为玻璃；用户随后可在导航栏管理里改回实色。
        AppConfig.bottomBarEffectMode = "glass"
        if (bottomLayoutMode == "sidebar") {
            context.putPrefBoolean(PreferKey.mergeDiscoveryRss, false)
        }
        if (notify) {
            postEvent(EventBus.NOTIFY_MAIN, true)
        }
    }
}
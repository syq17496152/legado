package io.legado.app.help.config

import android.content.Context
import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

/**
 * R44：五套内置主题底栏身份单一真源。
 *
 * 内置主题名 → 底栏规范（布局/材质/文字）：
 * - 默认（内置日间主题/内置夜间主题）：standard + solid + 文字
 * - 暗夜紫：floating + glass + 文字
 * - 磨砂晨昏（晨雨/夜雨磨砂玻璃）：floating + glass + 无文字
 * - 流光幻境：floating + glass + 文字
 * - 新春纳福：floating + glass + 无文字（图标包由套件绑定）
 *
 * 仅在显式应用主题/套装、主题配色页应用/恢复默认、日/夜规范不同切换模式、启动一次性迁移时落盘；
 * 未知/自定义主题不触碰用户底栏偏好。
 */
object ThemeBottomBarSpecs {

    private const val VERSION_KEY = "themeBottomBarSpecVersion"
    private const val VERSION_VALUE = "1"
    private const val DEFAULT_DAY_NAME = "内置日间主题"
    private const val DEFAULT_NIGHT_NAME = "内置夜间主题"
    private const val DEFAULT_EN_DAY_ALIAS = "Built-in day"
    private const val DEFAULT_EN_NIGHT_ALIAS = "Built-in night"
    private const val DARK_PURPLE_NAME = "暗夜紫"
    private const val FROSTED_DAY_NAME = "晨雨磨砂玻璃"
    private const val FROSTED_NIGHT_NAME = "夜雨磨砂玻璃"
    private const val FLOW_IMAGE_NAME = "流光幻境"
    private const val NEW_YEAR_NAME = "新春纳福"

    private val VALID_LAYOUTS = setOf("floating", "sidebar", "standard")
    private val VALID_EFFECTS = setOf("solid", "glass", "frosted")

    private val DEFAULT_SPEC = Spec(layoutMode = "standard", effectMode = "solid", showLabels = true)
    private val DARK_PURPLE_SPEC = Spec(layoutMode = "floating", effectMode = "glass", showLabels = true)
    private val FROSTED_SPEC = Spec(layoutMode = "floating", effectMode = "glass", showLabels = false)
    private val FLOW_IMAGE_SPEC = Spec(layoutMode = "floating", effectMode = "glass", showLabels = true)
    private val NEW_YEAR_SPEC = Spec(layoutMode = "floating", effectMode = "glass", showLabels = false)

    /** 底栏规范：布局模式（standard/floating）、材质（solid/glass）、图标下是否显示文字。 */
    data class Spec(
        val layoutMode: String,
        val effectMode: String,
        val showLabels: Boolean
    )

    /** 主题名 → 底栏规范；未知/空主题返回 null（不改任何底栏偏好）。 */
    internal fun specOf(themeName: String?): Spec? {
        val name = themeName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when (name) {
            DEFAULT_DAY_NAME, DEFAULT_NIGHT_NAME, DEFAULT_EN_DAY_ALIAS, DEFAULT_EN_NIGHT_ALIAS -> DEFAULT_SPEC
            DARK_PURPLE_NAME -> DARK_PURPLE_SPEC
            FROSTED_DAY_NAME, FROSTED_NIGHT_NAME -> FROSTED_SPEC
            FLOW_IMAGE_NAME -> FLOW_IMAGE_SPEC
            NEW_YEAR_NAME -> NEW_YEAR_SPEC
            else -> null
        }
    }

    /** 底栏规范 → 布局预设：常规（standard）对应 PRESET_REGULAR，其余对应 PRESET_DEFAULT。 */
    internal fun presetFor(spec: Spec): String {
        return if (spec.layoutMode == "standard") {
            MainLayoutPresetConfig.PRESET_REGULAR
        } else {
            MainLayoutPresetConfig.PRESET_DEFAULT
        }
    }

    /**
     * 按主题名落盘底栏规范：写 mainLayoutPreset + bottomBarLayoutMode/EffectMode/ShowLabels，
     * 并在当前模式底栏图标包布局/材质与规范冲突时回落默认图标包（保留兼容图标包）。
     * 未知主题不写任何偏好并返回 false。
     */
    fun apply(context: Context, themeName: String?): Boolean {
        val spec = specOf(themeName) ?: return false
        context.putPrefString(PreferKey.mainLayoutPreset, presetFor(spec))
        AppConfig.bottomBarLayoutMode = spec.layoutMode
        AppConfig.bottomBarEffectMode = spec.effectMode
        AppConfig.bottomBarShowLabels = spec.showLabels
        ensureNavigationBarCompatible(context, spec)
        return true
    }

    /**
     * 日/夜两套生效主题均为内置规范且规范不同（如日间暗夜紫 + 夜间磨砂晨昏）时，
     * 切换显示模式后应按新激活主题同步底栏；规范相同或任一为自定义/空主题不写底栏（保留手动调整）。
     */
    internal fun shouldApplyOnModeSwitch(dayThemeName: String?, nightThemeName: String?): Boolean {
        val day = specOf(dayThemeName) ?: return false
        val night = specOf(nightThemeName) ?: return false
        return day != night
    }

    /** 日/夜模式切换后调用：仅当日/夜主题规范不同，按新激活模式主题名应用底栏规范。 */
    fun applyOnModeSwitchIfNeeded(isNight: Boolean): Boolean {
        val dayName = appCtx.getPrefString(PreferKey.dThemeName)
        val nightName = appCtx.getPrefString(PreferKey.dNThemeName)
        if (!shouldApplyOnModeSwitch(dayName, nightName)) return false
        return apply(appCtx, if (isNight) nightName else dayName)
    }

    /**
     * 一次性迁移：存量用户升级首启按当前生效主题同步一次底栏规范（版本键幂等）。
     * 无论是否命中内置规范都写版本，避免每次启动重复尝试。
     */
    fun ensureMigratedOnce() {
        if (appCtx.getPrefString(VERSION_KEY) == VERSION_VALUE) return
        val isNight = AppConfig.isNightTheme
        val themeName = appCtx.getPrefString(if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName)
        apply(appCtx, themeName)
        appCtx.putPrefString(VERSION_KEY, VERSION_VALUE)
    }

    /**
     * 当前模式底栏图标包（非默认包）的布局/材质与规范冲突时，把当前模式导航图标包写回默认包，
     * 使 defaultEntry 按新的 mainLayoutPreset 生效；兼容时保留当前图标包。
     */
    private fun ensureNavigationBarCompatible(context: Context, spec: Spec) {
        val isNight = AppConfig.isNightTheme
        if (NavigationBarIconConfig.activeDirName(isNight) == NavigationBarIconConfig.DEFAULT_DIR_NAME) return
        val config = NavigationBarIconConfig.currentEntry(isNight).config
        val layout = config.layoutMode.takeIf { it in VALID_LAYOUTS } ?: "floating"
        val effect = if (layout == "standard") {
            "solid"
        } else {
            config.effectMode.takeIf { it in VALID_EFFECTS } ?: "glass"
        }
        if (layout == spec.layoutMode && effect == spec.effectMode) return
        context.putPrefString(
            if (isNight) PreferKey.navigationBarPackageNight else PreferKey.navigationBarPackageDay,
            NavigationBarIconConfig.DEFAULT_DIR_NAME
        )
    }
}

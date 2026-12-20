package io.legado.app.ui.config

import io.legado.app.R
import io.legado.app.constant.PreferKey

/**
 * 装扮中心纯模型层（decoration-center-20261204）。
 *
 * 本文件**只允许**依赖 Kotlin 标准库与 `R` 的 `Int` 资源 id：
 * 禁止 import `android.*` / `Context` / `Activity`，以保证 `DecorationRoutingTest` 等可跑 JVM 单测。
 *
 * 覆盖三件事：
 * 1. 旧 `ConfigTag` → 新落点（Hub / 外观细节 / 原子管理页）映射；
 * 2. 搜索注册表（只登记真实存在的设置项，死键/投影键禁止登记）；
 * 3. 摘要格式化与布局切换确认判定（纯函数）。
 */

/** 可直接打开的原子管理页（UI 层再映射为具体 Activity）。 */
enum class DecorationActivityTarget {
    THEME_MANAGE,
    TOP_BAR,
    NAV_BAR,
    COVER,
    BUBBLE,
    /** R47：文件夹封面集合管理页（主题套件绑定 + 合集图片编辑）。 */
    FOLDER_COVER,
    READER_TEMPLATE,
    EPUB_LOADING,

    /** R39.2：欢迎页配置（由「外观细节」迁出，唯一入口落在「首屏与欢迎」格内）。 */
    WELCOME
}

/** 搜索/深链落点。 */
sealed interface DecorationTarget {
    data object Hub : DecorationTarget
    data object Appearance : DecorationTarget
    data class Activity(val activity: DecorationActivityTarget) : DecorationTarget
}

/** Hub / 外观细节页内的滚动锚点（与 LazyColumn item key 一一对应）。 */
object DecorationAnchor {
    // Hub
    const val PREVIEW = "preview"
    const val KITS = "kits"
    const val LAYOUT = "layout"
    const val GRID = "grid"
    const val RESOURCES = "resources"

    // Hub 宫格子锚点（点击直达，不参与滚动定位）
    const val GRID_THEME = "grid_theme"
    const val GRID_TOPBAR = "grid_topbar"
    const val GRID_NAVBAR = "grid_navbar"
    const val GRID_COVER = "grid_cover"
    const val GRID_BUBBLE = "grid_bubble"
    const val GRID_FOLDER_COVER = "grid_folder_cover"
    const val GRID_READER = "grid_reader"
    const val GRID_LOADING = "grid_loading"
    const val GRID_APPEARANCE = "grid_appearance"
    const val GRID_DISCOVERY = "grid_discovery"

    // 外观细节页
    const val APPEARANCE_UI = "appearance_ui"
    const val APPEARANCE_COVER = "appearance_cover"
    const val APPEARANCE_WELCOME = "appearance_welcome"
    const val APPEARANCE_RESOURCES = "appearance_resources"

    /** Hub 区块滚动顺序（细锚点先归一到所属区块）。 */
    // Delta v2.1：预览卡与布局卡合并为「当前装扮」卡，LAYOUT 不再独立成 item
    // R39.3：资源区并入「外观细节」三级页 ⇒ Hub 仅剩 预览 → 换装 → 宫格（宫格下方无独立功能入口）
    val HUB_ORDER = listOf(PREVIEW, KITS, GRID)

    /** 外观细节页锚点顺序。 */
    val APPEARANCE_ORDER = listOf(
        APPEARANCE_UI,
        APPEARANCE_COVER,
        APPEARANCE_WELCOME,
        APPEARANCE_RESOURCES
    )

    /** 细锚点 → 所属 Hub 区块。 */
    fun hubSectionOf(anchor: String?): String = when (anchor) {
        // Delta v2.1：LAYOUT 已并入「当前装扮」合并卡（PREVIEW），深链/搜索仍可用
        null, "", PREVIEW, LAYOUT, KITS, GRID -> when (anchor) {
            LAYOUT -> PREVIEW
            else -> anchor.orEmpty()
        }
        // R39.3：RESOURCES 区块已取消（迁入外观细节三级页），旧深链落到宫格
        RESOURCES,
        GRID_THEME, GRID_TOPBAR, GRID_NAVBAR, GRID_COVER,
        GRID_BUBBLE, GRID_READER, GRID_LOADING, GRID_APPEARANCE,
        GRID_DISCOVERY, GRID_FOLDER_COVER -> GRID
        else -> PREVIEW
    }

    /**
     * 外观细节页锚点 → 该分组首个设置项 key。
     *
     * `ComposeSettingFragment` 只认 `activity.intent` 的 `targetKey`，
     * 因此深链锚点进入该页前会先经此函数归一为真实 item key。
     */
    fun appearanceTargetKey(anchor: String?): String = when (anchor) {
        APPEARANCE_COVER -> "coverRule"
        APPEARANCE_WELCOME -> PreferKey.welcomeShowTime
        APPEARANCE_RESOURCES -> DECORATION_RESOURCE_REGISTRY_KEY
        // 界面组首项跟随 API：启动图标仅在 API≥26 可见，锚点统一落到始终可见的沉浸开关
        else -> PreferKey.immersiveManageBar
    }

    const val DECORATION_RESOURCE_REGISTRY_KEY = "resourceRegistry"
}

/**
 * R39.1：九宫格显示顺序（**从大到小**：影响范围 → 页面主次 → 使用频率）。
 *
 * 1. 主题配色：全应用色板；
 * 2. 顶栏：全站顶栏；
 * 3. 导航栏与底栏：全站导航；
 * 4. 发现与订阅：主 Tab 内容区；
 * 5. 阅读主题：阅读主界面；
 * 6. 外观细节：界面/封面等细节集合；
 * 7. 首屏与欢迎：进入阅读器的首屏 + 欢迎页；
 * 8. 封面：列表/详情的小面积图像；
 * 9. 气泡：点击反馈等微细节。
 *
 * 宫格与 [DecorationAnchor.GRID] 及单测共用本列表（单源）。
 */
object DecorationGridOrder {
    val anchors: List<String> = listOf(
        DecorationAnchor.GRID_THEME,
        DecorationAnchor.GRID_TOPBAR,
        DecorationAnchor.GRID_NAVBAR,
        DecorationAnchor.GRID_DISCOVERY,
        DecorationAnchor.GRID_READER,
        DecorationAnchor.GRID_APPEARANCE,
        DecorationAnchor.GRID_LOADING,
        DecorationAnchor.GRID_COVER,
        DecorationAnchor.GRID_BUBBLE
    )
}

/** 一条设置搜索项。资源 id 由 UI 层 `getString` 解析。 */
data class DecorationSearchEntry(
    val key: String,
    val titleRes: Int,
    val summaryRes: Int? = null,
    val target: DecorationTarget,
    val anchor: String = ""
)

/**
 * 搜索注册表：只登记真实存在、可跳转的设置项。
 *
 * 死键/投影键（`mainTransparentStatusBar` / `transparentStatusBar` /
 * `welcomeStyle` / `saveDayTheme` / `saveNightTheme`）**禁止登记**。
 */
object DecorationSearchRegistry {

    private val entries: List<DecorationSearchEntry> = listOf(
        // ---- Hub ----
        DecorationSearchEntry(
            key = PreferKey.themeMode,
            titleRes = R.string.theme_mode,
            summaryRes = R.string.theme_mode_desc,
            target = DecorationTarget.Hub,
            anchor = DecorationAnchor.PREVIEW
        ),
        DecorationSearchEntry(
            key = "appearanceKit",
            titleRes = R.string.appearance_kit_manage,
            summaryRes = R.string.appearance_kit_summary,
            target = DecorationTarget.Hub,
            anchor = DecorationAnchor.KITS
        ),
        DecorationSearchEntry(
            key = PreferKey.mainLayoutPreset,
            titleRes = R.string.decoration_section_layout,
            target = DecorationTarget.Hub,
            anchor = DecorationAnchor.LAYOUT
        ),
        // 用户裁定（2026-12-04）：发现与订阅回归装扮中心，与其余 8 类组成 3×3 九宫格
        DecorationSearchEntry(
            key = "discoverySubscription",
            titleRes = R.string.discovery_subscription_settings_title,
            summaryRes = R.string.discovery_subscription_settings_summary,
            target = DecorationTarget.Hub,
            anchor = DecorationAnchor.GRID_DISCOVERY
        ),

        // ---- 原子管理页 ----
        DecorationSearchEntry(
            key = "themePackage",
            titleRes = R.string.decoration_category_theme,
            summaryRes = R.string.decoration_summary_theme_colors,
            target = DecorationTarget.Activity(DecorationActivityTarget.THEME_MANAGE)
        ),
        DecorationSearchEntry(
            key = "topBarManage",
            titleRes = R.string.top_bar_manage,
            target = DecorationTarget.Activity(DecorationActivityTarget.TOP_BAR)
        ),
        DecorationSearchEntry(
            key = "navigationBarManage",
            titleRes = R.string.navigation_bar_manage,
            target = DecorationTarget.Activity(DecorationActivityTarget.NAV_BAR)
        ),
        DecorationSearchEntry(
            key = "coverCollectionManage",
            titleRes = R.string.cover_collection_manage,
            target = DecorationTarget.Activity(DecorationActivityTarget.COVER)
        ),
        DecorationSearchEntry(
            key = "bubbleManage",
            titleRes = R.string.bubble_manage,
            target = DecorationTarget.Activity(DecorationActivityTarget.BUBBLE)
        ),
        DecorationSearchEntry(
            key = "folderCoverManage",
            titleRes = R.string.folder_cover_manage_title,
            summaryRes = R.string.folder_cover_manage_summary,
            target = DecorationTarget.Activity(DecorationActivityTarget.FOLDER_COVER)
        ),
        DecorationSearchEntry(
            key = "readerTemplate",
            titleRes = R.string.decoration_category_reader,
            target = DecorationTarget.Activity(DecorationActivityTarget.READER_TEMPLATE)
        ),
        DecorationSearchEntry(
            key = "epubLoadingTemplate",
            titleRes = R.string.decoration_category_loading,
            target = DecorationTarget.Activity(DecorationActivityTarget.EPUB_LOADING)
        ),

        // ---- 外观细节：界面 ----
        DecorationSearchEntry(
            key = PreferKey.launcherIcon,
            titleRes = R.string.change_icon,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),
        DecorationSearchEntry(
            key = PreferKey.immersiveManageBar,
            titleRes = R.string.manage_bar_immersion,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),
        DecorationSearchEntry(
            key = PreferKey.immNavigationBar,
            titleRes = R.string.imm_navigation_bar,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),
        DecorationSearchEntry(
            key = PreferKey.manageBgAlpha,
            titleRes = R.string.manage_bg_alpha,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),
        DecorationSearchEntry(
            key = PreferKey.barElevation,
            titleRes = R.string.bar_elevation,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),
        DecorationSearchEntry(
            key = PreferKey.uiStyle,
            titleRes = R.string.ui_style,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),
        DecorationSearchEntry(
            key = PreferKey.mainTabSwitchAnimation,
            titleRes = R.string.main_tab_switch_animation,
            summaryRes = R.string.main_tab_switch_animation_summary,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_UI
        ),

        // ---- 外观细节：封面 ----
        DecorationSearchEntry(
            key = "coverRule",
            titleRes = R.string.cover_rule,
            summaryRes = R.string.cover_rule_summary,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.useDefaultCover,
            titleRes = R.string.use_default_cover,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.defaultCover,
            titleRes = R.string.default_cover,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.defaultCoverDark,
            titleRes = R.string.default_cover,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.coverShowName,
            titleRes = R.string.cover_show_name,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.coverShowAuthor,
            titleRes = R.string.cover_show_author,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.loadCoverOnlyWifi,
            titleRes = R.string.only_wifi,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.loadCoverHighQuality,
            titleRes = R.string.load_cover_high_quality,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),
        DecorationSearchEntry(
            key = PreferKey.bookCoverShadow,
            titleRes = R.string.book_cover_shadow,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_COVER
        ),

        // ---- 欢迎页（R39.2：迁入「首屏与欢迎」独立页，不再挂在「外观细节」） ----
        DecorationSearchEntry(
            key = PreferKey.welcomeShowTime,
            titleRes = R.string.welcome_show_time,
            target = DecorationTarget.Activity(DecorationActivityTarget.WELCOME)
        ),
        DecorationSearchEntry(
            key = PreferKey.customWelcome,
            titleRes = R.string.custom_welcome,
            target = DecorationTarget.Activity(DecorationActivityTarget.WELCOME)
        ),
        DecorationSearchEntry(
            key = PreferKey.welcomeImage,
            titleRes = R.string.background_image,
            target = DecorationTarget.Activity(DecorationActivityTarget.WELCOME)
        ),
        DecorationSearchEntry(
            key = PreferKey.welcomeImageDark,
            titleRes = R.string.background_image,
            target = DecorationTarget.Activity(DecorationActivityTarget.WELCOME)
        ),
        DecorationSearchEntry(
            key = PreferKey.welcomeShowText,
            titleRes = R.string.show_welcome_text,
            target = DecorationTarget.Activity(DecorationActivityTarget.WELCOME)
        ),
        DecorationSearchEntry(
            key = PreferKey.welcomeShowIcon,
            titleRes = R.string.show_icon,
            target = DecorationTarget.Activity(DecorationActivityTarget.WELCOME)
        ),

        // ---- 资源与更多（R39.3：迁入「外观细节」三级页） ----
        DecorationSearchEntry(
            key = DecorationAnchor.DECORATION_RESOURCE_REGISTRY_KEY,
            titleRes = R.string.decoration_resource_center,
            target = DecorationTarget.Appearance,
            anchor = DecorationAnchor.APPEARANCE_RESOURCES
        )
    )

    /** 仅登记真实存在的项；返回顺序即 UI 展示顺序。 */
    fun entries(): List<DecorationSearchEntry> = entries

    fun findByKey(key: String?): DecorationSearchEntry? =
        key?.takeIf { it.isNotBlank() }?.let { k -> entries.firstOrNull { it.key == k } }
}

/** 旧 `ConfigTag` → 新落点（含锚点）。未知返回 Hub/PREVIEW。 */
object DecorationRouting {

    fun legacyTagToRoute(tag: String?): Pair<DecorationTarget, String> = when (tag) {
        ConfigTag.THEME_CONFIG -> DecorationTarget.Hub to DecorationAnchor.PREVIEW
        ConfigTag.INTERFACE_COMPONENT -> DecorationTarget.Hub to DecorationAnchor.GRID
        ConfigTag.COVER_CONFIG -> DecorationTarget.Appearance to DecorationAnchor.APPEARANCE_COVER
        // R39.2：欢迎页已独立成页（不再属于外观细节）
        ConfigTag.WELCOME_CONFIG -> DecorationTarget.Activity(DecorationActivityTarget.WELCOME) to ""
        else -> DecorationTarget.Hub to DecorationAnchor.PREVIEW
    }
}

/** Hub 摘要格式化（纯函数）。 */
object DecorationSummaryFormatter {

    /** 空/空白 → "—"。 */
    fun orDash(value: String?): String = value?.takeIf { it.isNotBlank() } ?: "—"

    /** default→悬浮、regular→常规、sidebar→侧栏；未知→悬浮。 */
    fun layoutLabel(preset: String?): String = when (preset) {
        "regular" -> "常规"
        "sidebar" -> "侧栏"
        else -> "悬浮"
    }

    /** 套装来源文案；为空 → 自定义。 */
    fun currentFromLabel(kitName: String?): String =
        kitName?.takeIf { it.isNotBlank() } ?: "自定义"
}

/**
 * 布局切换确认判定：当前顶栏/导航不是默认目录 `"default"` ⇒ 需确认。
 *
 * 依据 `MainLayoutPresetConfig.apply`（第 60-72 行）会重置顶栏包/导航包，
 * 用户自定义过组件时必须二次确认。
 */
fun needsLayoutResetConfirm(currentTopBarDir: String?, currentNavDir: String?): Boolean {
    fun isCustom(dir: String?): Boolean =
        !dir.isNullOrBlank() && dir != "default"
    return isCustom(currentTopBarDir) || isCustom(currentNavDir)
}

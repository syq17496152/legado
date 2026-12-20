package io.legado.app.help.config

import android.content.Context
import androidx.annotation.Keep
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.model.BookCover
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.compress.SafeZipExtractor
import io.legado.app.utils.compress.SafeZipLimits
import io.legado.app.utils.compress.readTextLimited
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isSameOrSubFileOf
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString
import io.legado.app.utils.normalizeFileName
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

object AppearanceKitManager {

    const val KIT_FLOATING = "builtin_floating"

    /** 历史内置套件 id（"无搜索悬浮底栏"）：套件本体已移除，常量保留用于把旧 pref 重映射到 [KIT_FLOATING]。 */
    const val KIT_FLOATING_NO_SEARCH = "builtin_floating_no_search"
    const val KIT_REGULAR = "builtin_regular"
    const val KIT_SIDEBAR = "builtin_sidebar"

    /** R44：内置「默认」主题套装卡 id（与四套导入主题套装并列五张卡）。 */
    const val KIT_DEFAULT_THEME = "builtin_default_theme"
    const val DARK_PURPLE_KIT_ID = "kit_dark_purple"
    const val DARK_PURPLE_THEME_NAME = "暗夜紫"
    const val DARK_PURPLE_TOP_BAR_NAME = "暗夜紫顶栏"

    /** 暗夜紫日/夜主题内置底图（folder-glass-page-transparency-20261209）。
     * `builtin-image-theme-package-20261209`：暗夜紫**恢复为不带图**，该底图改为「流光幻境」图主题包的唯一底图来源。 */
    const val DARK_PURPLE_BG_ASSET = "theme_bg/dark_purple_bg.png"
    // theme-fontscale-daynight AD-04：磨砂玻璃晨昏套件预置（assets 内 ASCII 文件名，避免 aapt 中文限制）
    const val FROSTED_KIT_ID = "kit_frosted_glass_dawn_dusk"
    private const val FROSTED_KIT_ASSET_PATH = "appearance_kits/frosted_dawn_dusk_kit.zip"
    private const val FROSTED_KIT_SEEDED_KEY = "appearanceKitFrostedSeeded"
    /** R43：磨砂晨昏套件版本（v3 = 底图 9:20 延展 + 配套顶栏）；旧值缺失或不等即升级重导入。 */
    private const val FROSTED_KIT_VERSION = "3"
    private const val FROSTED_KIT_VERSION_KEY = "appearanceKitFrostedVersion"
    /** R41.3：磨砂晨昏套件主题名（日/夜）。 */
    private const val FROSTED_DAY_THEME_NAME = "晨雨磨砂玻璃"
    private const val FROSTED_NIGHT_THEME_NAME = "夜雨磨砂玻璃"
    /** R41.3：磨砂晨昏套件配色/底图组存量迁移标记（一次性、精确签名匹配）。 */
    private const val FROSTED_PALETTE_MIGRATION_KEY = "frostedThemePolishedMigrated"
    // R41.4：新春纳福主题套件（日/夜主题 + 4 栏图标 + 封面合集）
    const val NEW_YEAR_KIT_ID = "kit_new_year_nanfu"
    private const val NEW_YEAR_KIT_ASSET_PATH = "appearance_kits/new_year_nanfu_kit.zip"
    private const val NEW_YEAR_KIT_SEEDED_KEY = "appearanceKitNewYearSeeded"
    /** R42/R43/R45/R46/R47：新春纳福套件素材版本（v6 = 12生肖文件夹封面升公共只读内置合集 builtin_zodiac + 套件绑定；旧值不等即升级重导入）。 */
    private const val NEW_YEAR_KIT_VERSION = "6"
    private const val NEW_YEAR_KIT_VERSION_KEY = "appearanceKitNewYearVersion"
    // builtin-image-theme-package-20261209：专属图主题包（日/夜成对，主背景+详情页+卡片壁纸）
    const val FLOW_IMAGE_KIT_ID = "kit_flow_image_theme"
    private const val FLOW_IMAGE_KIT_ASSET_PATH = "appearance_kits/flow_image_theme_kit.zip"
    private const val FLOW_IMAGE_KIT_SEEDED_KEY = "appearanceKitFlowImageSeeded"
    /** R43：流光幻境套件版本（v3 = 新增配套紫蓝玻璃顶栏）；旧值缺失或不等即升级重导入。 */
    private const val FLOW_IMAGE_KIT_VERSION = "3"
    private const val FLOW_IMAGE_KIT_VERSION_KEY = "appearanceKitFlowImageVersion"
    /** 流光幻境主题包名（日/夜同名）。 */
    private const val FLOW_IMAGE_THEME_NAME = "流光幻境"
    /** 一次性迁移标记：旧版流光幻境包自带亮描边，升级后清空（ui-micro-defect-audit-202610）。 */
    private const val FLOW_BORDER_STRIP_KEY = "flowImageBorderStripDone"
    /** 旧版默认描边色（日/夜）；只清这两个值，用户自定义描边不覆盖。 */
    private const val FLOW_BORDER_LEGACY_DAY = "#D9CCEC"
    private const val FLOW_BORDER_LEGACY_NIGHT = "#33FFFFFF"
    /** R40：流光幻境套件默认悬浮底栏的存量迁移标记（一次性）。 */
    private const val FLOW_PRESET_MIGRATION_KEY = "flowImagePresetMigrated"
    /** R40：流光幻境日/夜配色按底图重配的存量迁移标记（一次性、精确签名匹配）。 */
    private const val FLOW_PALETTE_MIGRATION_KEY = "flowImagePaletteMigrated"
    /** R41.1：暗夜紫 `mutedColor` 语义修复的存量迁移标记（一次性、精确签名匹配）。 */
    private const val DARK_PURPLE_PALETTE_MIGRATION_KEY = "darkPurplePaletteMigrated"
    /** 暗夜紫去图迁移标记（一次性）：清除 AD-04 注入的内置底图后不再反复清理用户后续自选背景。 */
    private const val DARK_PURPLE_BG_STRIP_DAY_KEY = "darkPurpleBgStripDoneDay"
    private const val DARK_PURPLE_BG_STRIP_NIGHT_KEY = "darkPurpleBgStripDoneNight"
    private const val kitManifestName = "appearance_kit.json"
    private const val kitVersion = 1
    private const val maxKitManifestBytes = 1024L * 1024L
    private val kitZipLimits = SafeZipLimits(
        maxEntries = 2_048,
        maxEntryBytes = 128L * 1024L * 1024L,
        maxTotalBytes = 512L * 1024L * 1024L,
        maxCompressionRatio = 500L
    )
    private val currentModeThemeMutex = Mutex()
    private val currentModeThemeGeneration = AtomicLong()

    private val rootDir: File
        get() = appCtx.externalFiles.getFile("appThemeKits").apply { mkdirs() }

    private val indexFile: File
        get() = rootDir.getFile("kits.json")

    private val tempDir: File
        get() = appCtx.externalFiles.getFile("appearanceKitTemp").apply { mkdirs() }

    fun builtinKits(): List<AppearanceKit> {
        return listOf(
            AppearanceKit(
                id = KIT_FLOATING,
                name = "悬浮底栏",
                summary = "悬浮底栏 + 默认顶栏",
                type = AppearanceKitType.BUILTIN,
                binding = KitBinding(
                    preset = MainLayoutPresetConfig.PRESET_DEFAULT
                )
            ),
            // 🔴 已移除内置套件 `KIT_FLOATING_NO_SEARCH`（"无搜索悬浮底栏"）：
            // 底栏悬浮搜索按钮删除后（用户裁决 2026-09-27），它与 `KIT_FLOATING` 的绑定完全相同
            // ⇒ 保留会变成「两个名字不同、行为一致」的误导性重复项。旧 pref 里的该 id 由
            // `currentKitId()` 重映射到 `KIT_FLOATING`（常量本身保留以兼容历史数据）。
            AppearanceKit(
                id = KIT_REGULAR,
                name = "常规底栏",
                summary = "常规底栏 + 常规顶栏",
                type = AppearanceKitType.BUILTIN,
                binding = KitBinding(preset = MainLayoutPresetConfig.PRESET_REGULAR)
            ),
            AppearanceKit(
                id = KIT_SIDEBAR,
                name = "侧边栏",
                summary = "侧边栏 + 默认顶栏",
                type = AppearanceKitType.BUILTIN,
                binding = KitBinding(preset = MainLayoutPresetConfig.PRESET_SIDEBAR)
            )
        )
    }

    /**
     * R44：内置「默认」主题套装卡（与暗夜紫/磨砂晨昏/流光幻境/新春纳福并列，一键整套：
     * 内置默认日/夜主题 + 默认顶栏/图标 + 常规底栏带文字）。
     * 名称/摘要为代码内中文常量，沿用既有内置套件命名口径（不新增 strings 键）。
     */
    fun builtinThemeKits(): List<AppearanceKit> {
        return listOf(
            AppearanceKit(
                id = KIT_DEFAULT_THEME,
                name = "默认",
                summary = "日间主题 / 夜间主题 / 底栏（常规+文字）",
                type = AppearanceKitType.BUILTIN,
                binding = KitBinding(
                    preset = MainLayoutPresetConfig.PRESET_REGULAR,
                    dayTheme = ComponentRef(
                        ThemePackageManager.builtinDirNameForKit(false),
                        ThemePackageManager.builtinNameForKit(false)
                    ),
                    nightTheme = ComponentRef(
                        ThemePackageManager.builtinDirNameForKit(true),
                        ThemePackageManager.builtinNameForKit(true)
                    )
                )
            )
        )
    }

    /** R44：五套内置主题底栏规范启动一次性迁移（委托 [ThemeBottomBarSpecs.ensureMigratedOnce]）。 */
    suspend fun ensureThemeBottomBarSpecsMigrated() = withContext(IO) {
        ThemeBottomBarSpecs.ensureMigratedOnce()
    }

    suspend fun importedThemeKits(): List<AppearanceKit> {
        migrateLegacyThemeKits()
        val indexed = loadIndex().map { it.toAppearanceKit() }
        if (indexed.isNotEmpty()) return indexed.sortedBy { it.name }
        val day = ThemePackageManager.loadLocalOnly(false)
            .filter { it.source != ThemePackageManager.Source.BUILTIN }
        val night = ThemePackageManager.loadLocalOnly(true)
            .filter { it.source != ThemePackageManager.Source.BUILTIN }
        return (day + night)
            .groupBy { it.packageInfo.name }
            .map { (name, entries) ->
                val hasDay = entries.any { !it.packageInfo.isNightTheme }
                val hasNight = entries.any { it.packageInfo.isNightTheme }
                AppearanceKit(
                    id = "theme:${name}",
                    name = name,
                    summary = when {
                        hasDay && hasNight -> "已导入日间 / 夜间界面主题"
                        hasNight -> "已导入夜间界面主题"
                        else -> "已导入日间界面主题"
                    },
                    type = AppearanceKitType.IMPORTED_THEME,
                    binding = KitBinding().apply {
                        entries.forEach {
                            setTheme(it.packageInfo.isNightTheme, ComponentRef(it.dirName, it.packageInfo.name))
                        }
                    }
                )
            }
            .sortedBy { it.name }
    }

    /**
     * theme-fontscale-daynight AD-03：暗夜紫配色代码内置（原历史资产 themeConfig.json 已移除）。
     * 字段级设计见 docs/specs/theme-fontscale-daynight/design.md「暗夜紫日/夜主题字段级设计」。
     * 夜间 = legacy 原值系（首装预设视觉零变化）；日间 = 同色系浅紫推导。
     */
    fun darkPurpleNightConfig(): ThemeConfig.Config = ThemeConfig.Config(
        themeName = DARK_PURPLE_THEME_NAME,
        isNightTheme = true,
        primaryColor = "#8E24AA",
        accentColor = "#CE93D8",
        backgroundColor = "#201A2E",
        bottomBackground = "#1B1626",
        transparentNavBar = true,
        backgroundImgPath = null,
        backgroundImgBlur = 0,
        cardColor = "#2A2138",
        // R41.1：原 #8A85A0 中亮紫灰作输入底时浅字对比度 3.06/3.53 < 4.5；改为深紫中性面（11.45/13.22）
        mutedColor = "#352B47",
        searchFieldBackgroundColor = "#2E2540",
        tabBackgroundColor = "#3A2E4E",
        shelfColor = "#241C31",
        cardShadow = 6,
        cardBackgroundBlur = 0.3f,
        fontScale = 9,
        // folder-glass-panel-frost-fontcolor-20261209 AD-03：夜间显式浅色字体（新建包生效；
        // 存量包不补写，继续回落该模式 pref/默认值，避免覆盖用户自选全局字体色）
        uiFontColor = "#F3ECFA",
        titleFontColor = "#FFFFFF"
    )

    fun darkPurpleDayConfig(): ThemeConfig.Config = ThemeConfig.Config(
        themeName = DARK_PURPLE_THEME_NAME,
        isNightTheme = false,
        primaryColor = "#8E24AA",
        accentColor = "#6A1B9A",
        backgroundColor = "#F4EEFA",
        bottomBackground = "#ECE4F4",
        transparentNavBar = true,
        backgroundImgPath = null,
        backgroundImgBlur = 0,
        cardColor = "#FBF8FE",
        // R41.1：mutedColor 是弹框输入底（fieldSurface），改浅紫中性面（原 #DCCFEA 偏深，层级倒挂）
        mutedColor = "#EFE6F8",
        searchFieldBackgroundColor = "#E7DDF2",
        tabBackgroundColor = "#DFD2EE",
        shelfColor = "#F0E9F8",
        cardShadow = 2,
        cardBackgroundBlur = 0.25f,
        fontScale = 9,
        // folder-glass-panel-frost-fontcolor-20261209 AD-03：日间显式深色字体（仅新建包）
        uiFontColor = "#2A2138",
        titleFontColor = "#1F1730"
    )

    /**
     * F-暗夜紫外观套件：确保「暗夜紫日/夜主题包 + 专属紫调顶栏包 + 外观套件索引」整套就绪（幂等）。
     * AD-03：配置改读代码内置常量，不再依赖历史 ThemeConfig.configList。
     * - 老用户升级：仅补齐缺失组件（主题包/顶栏包/套件索引），不改变当前选择，完全无感；
     * - 首次安装：调用方把返回的 kit 交给 [apply] 即自动套用整套（暗夜紫主题 + 紫调顶栏 + 悬浮玻璃底栏；R44 起 preset=default）。
     */
    suspend fun ensureDarkPurpleKit(): StoredAppearanceKit? = withContext(IO) {
        // 1) 暗夜紫主题包（夜+日，进对应主题列表，切走后可回选）
        val nightDir = ensureDarkPurpleThemeDir(true)
        val dayDir = ensureDarkPurpleThemeDir(false)
        // 2) 专属紫调顶栏包（日/夜对称，幂等：已存在则按目标配置更新，保留原目录名）
        val nightTopBar = darkPurpleTopBarConfig(isNightMode = true)
        val dayTopBar = darkPurpleTopBarConfig(isNightMode = false)
        val nightTopBarDir = ensureDarkPurpleTopBarDir(nightTopBar, true)
        val dayTopBarDir = ensureDarkPurpleTopBarDir(dayTopBar, false)
        // 3) 外观套件索引（幂等：同 id 覆盖）
        val kit = StoredAppearanceKit(
            id = DARK_PURPLE_KIT_ID,
            name = DARK_PURPLE_THEME_NAME,
            binding = KitBinding(
                // R44：暗夜紫底栏规范 = 悬浮玻璃 + 文字（preset=default）；顶栏仍绑显式「暗夜紫顶栏」包。
                preset = MainLayoutPresetConfig.PRESET_DEFAULT,
                dayTheme = ComponentRef(dirName = dayDir, name = DARK_PURPLE_THEME_NAME),
                nightTheme = ComponentRef(dirName = nightDir, name = DARK_PURPLE_THEME_NAME),
                dayTopBar = ComponentRef(dirName = dayTopBarDir, name = DARK_PURPLE_TOP_BAR_NAME),
                nightTopBar = ComponentRef(dirName = nightTopBarDir, name = DARK_PURPLE_TOP_BAR_NAME)
            ),
            importedAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        saveOrReplaceKit(kit)
        kit
    }

    /**
     * 暗夜紫主题包就绪（幂等）：已存在取现有目录名；缺失则从代码内置配置注册。
     *
     * builtin-image-theme-package-20261209：**恢复暗夜紫为不带图**。
     * `folder-glass-page-transparency-20261209` AD-04 曾给存量包注入内置底图，这里做一次性清理：
     * 仅首次迁移时清空 `backgroundImgPath`（同时删除包内 background.*），之后用户再自选背景不再被覆盖。
     */
    private suspend fun ensureDarkPurpleThemeDir(isNight: Boolean): String {
        val baseConfig = if (isNight) darkPurpleNightConfig() else darkPurpleDayConfig()
        val existing = ThemePackageManager.loadLocalOnly(isNight)
            .firstOrNull { it.packageInfo.name == DARK_PURPLE_THEME_NAME }
        if (existing != null) {
            val current = ThemePackageManager.getConfig(existing)
            val stripKey = if (isNight) DARK_PURPLE_BG_STRIP_NIGHT_KEY else DARK_PURPLE_BG_STRIP_DAY_KEY
            if (!appCtx.getPrefBoolean(stripKey)) {
                appCtx.putPrefBoolean(stripKey, true)
                if (!current.backgroundImgPath.isNullOrBlank()) {
                    val updated = current.copy(backgroundImgPath = null, backgroundImgBlur = 0)
                    val entry = ThemePackageManager.updateConfigKeepingDir(existing, updated)
                    if (isDarkPurpleApplied(isNight)) {
                        ThemePackageManager.apply(appCtx, entry, switchNightMode = false)
                    }
                    return entry.dirName
                }
            }
            return existing.dirName
        }
        return ThemePackageManager.addFromConfig(baseConfig).dirName
    }

    /** 当前主题名是否为「暗夜紫」（按日/夜分别判定）。 */
    private fun isDarkPurpleApplied(isNight: Boolean): Boolean {
        val name = appCtx.getPrefString(
            if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName
        ).orEmpty()
        return name == DARK_PURPLE_THEME_NAME
    }

    /** 暗夜紫顶栏包就绪（幂等）：同目录按名查找，存在则按目标配置更新（保留目录名）。 */
    private suspend fun ensureDarkPurpleTopBarDir(target: TopBarConfig.Config, isNight: Boolean): String {
        val existing = TopBarConfig.loadLocalOnlyForKit(isNight)
            .firstOrNull { it.config.name == DARK_PURPLE_TOP_BAR_NAME }
        return if (existing != null) {
            TopBarConfig.addOrUpdate(target, existing).dirName
        } else {
            TopBarConfig.addOrUpdate(target).dirName
        }
    }

    /**
     * 暗夜紫顶栏包：**不钉死标签栏字面色**。
     *
     * 原实现把 `tagBarColor`/`tagSelectedColor` 写成字面色（注释写的是「贴主题色」，但字面色运行时会
     * 优先于主题面 token）⇒ 用户改主题色后标签栏颜色不变（2026-09-23 用户实证：书架 / 订阅源
     * 「标签」布局模式下标签颜色不随主题变化）。
     *
     * 现留空 ⇒ 栏底回落主题面 token `themeTabBackgroundColor`、选中底回落主题强调色；
     * 套件主题自身已声明 `tabBackgroundColor`（夜 #3A2E4E / 日 #DFD2EE）、强调色为紫调，
     * 故紫调观感延续，同时恢复「随主题变化」。
     */
    private fun darkPurpleTopBarConfig(isNightMode: Boolean): TopBarConfig.Config = TopBarConfig.Config(
        name = DARK_PURPLE_TOP_BAR_NAME,
        isNightMode = isNightMode,
        style = TopBarConfig.STYLE_REGULAR,          // 胶囊搜索框+标签条
        // R43：显式日/夜紫调设计（与暗夜紫主题 token 对齐：日 #DFD2EE / 夜 #3A2E4E 栏底，紫 #8E24AA 选中）
        tagBarColor = if (isNightMode) 0xFF3A2E4E.toInt() else 0xFFDFD2EE.toInt(),
        tagBarAlpha = 92,
        tagSelectedColor = 0xFF8E24AA.toInt(),
        tagSelectedAlpha = 100,
        cornerScale = 1f,                            // 贴卡片圆角
        updatedAt = System.currentTimeMillis()
    )

    /**
     * theme-fontscale-daynight AD-04 / R43：磨砂玻璃晨昏套件幂等预置与版本升级。
     * - pref 标记 once-ever：用户删除后不重复注入；
     * - kit 索引已存在（覆盖安装 prefs 保留）时仅补标记，不重复导入；
     * - R43：运行中再次调用时，若版本落后（存量 v2 底图 3:4）则重导入 v3（底图 9:20 + 顶栏），
     *   并在它正被应用时重应用 binding（用户已删除套件则只更新版本标记，不复活）。
     */
    internal fun shouldSeedFrostedKit(alreadySeeded: Boolean): Boolean = !alreadySeeded

    internal fun shouldUpgradeFrostedKit(alreadySeeded: Boolean, storedVersion: String?): Boolean =
        alreadySeeded && storedVersion != FROSTED_KIT_VERSION

    suspend fun ensureFrostedGlassKitSeeded(): StoredAppearanceKit? = withContext(IO) {
        val alreadySeeded = appCtx.getPrefString(FROSTED_KIT_SEEDED_KEY)?.isNotBlank() == true
        val storedVersion = appCtx.getPrefString(FROSTED_KIT_VERSION_KEY)
        val upgrading = shouldUpgradeFrostedKit(alreadySeeded, storedVersion)
        if (!shouldSeedFrostedKit(alreadySeeded) && !upgrading) {
            return@withContext null
        }
        if (!alreadySeeded) {
            appCtx.putPrefString(FROSTED_KIT_SEEDED_KEY, System.currentTimeMillis().toString())
        }
        val existing = loadIndex().firstOrNull { it.id == FROSTED_KIT_ID }
        if (!alreadySeeded && existing != null) {
            appCtx.putPrefString(FROSTED_KIT_VERSION_KEY, FROSTED_KIT_VERSION)
            AppLog.put("磨砂套件已存在索引，补种子标记跳过导入")
            return@withContext existing
        }
        if (upgrading && existing == null) {
            // 用户已删除该套件：只更新版本标记，不复活
            appCtx.putPrefString(FROSTED_KIT_VERSION_KEY, FROSTED_KIT_VERSION)
            return@withContext null
        }
        val assetFile = tempDir.getFile("seed_frosted_${System.currentTimeMillis()}.zip")
        try {
            runCatching {
                appCtx.assets.open(FROSTED_KIT_ASSET_PATH).use { input ->
                    assetFile.outputStream().use { output -> input.copyTo(output) }
                }
            }.getOrElse {
                AppLog.put("磨砂套件预置资产缺失：$FROSTED_KIT_ASSET_PATH\n${it.localizedMessage}", it)
                return@withContext null
            }
            val result = importPackage(assetFile)
            appCtx.putPrefString(FROSTED_KIT_VERSION_KEY, FROSTED_KIT_VERSION)
            AppLog.put(
                "磨砂套件预置完成: themes=${result.themeCount} topBars=${result.topBarCount} kits=${result.kitCount}"
            )
            val imported = loadIndex().firstOrNull { it.id == FROSTED_KIT_ID }
            if (upgrading && imported != null) {
                reapplyUpgradedKitIfCurrent(FROSTED_KIT_ID, imported.binding)
            }
            imported
        } finally {
            if (assetFile.exists()) assetFile.delete()
        }
    }

    /**
     * builtin-image-theme-package-20261209 / R43：专属「流光幻境」图主题套装幂等预置与版本升级。
     *
     * - 只注入列表（日/夜主题 + 配套顶栏 + 套件索引），**不自动套用**（默认仍是暗夜紫）；
     * - pref 标记 once-ever：用户删除后不重复注入；
     * - R43：版本落后（v2 无顶栏）自动重导入 v3，并在当前正使用该套件时重应用 binding。
     */
    /** 图主题套装预置判据（纯函数，可单测）：未预置过才注入。 */
    internal fun shouldSeedFlowImageKit(alreadySeeded: Boolean): Boolean = !alreadySeeded

    internal fun shouldUpgradeFlowImageKit(alreadySeeded: Boolean, storedVersion: String?): Boolean =
        alreadySeeded && storedVersion != FLOW_IMAGE_KIT_VERSION

    suspend fun ensureFlowImageThemeKitSeeded(): StoredAppearanceKit? = withContext(IO) {
        val alreadySeeded = appCtx.getPrefString(FLOW_IMAGE_KIT_SEEDED_KEY)?.isNotBlank() == true
        val storedVersion = appCtx.getPrefString(FLOW_IMAGE_KIT_VERSION_KEY)
        val upgrading = shouldUpgradeFlowImageKit(alreadySeeded, storedVersion)
        if (!shouldSeedFlowImageKit(alreadySeeded) && !upgrading) {
            return@withContext null
        }
        if (!alreadySeeded) {
            appCtx.putPrefString(FLOW_IMAGE_KIT_SEEDED_KEY, System.currentTimeMillis().toString())
        }
        val existing = loadIndex().firstOrNull { it.id == FLOW_IMAGE_KIT_ID }
        if (!alreadySeeded && existing != null) {
            appCtx.putPrefString(FLOW_IMAGE_KIT_VERSION_KEY, FLOW_IMAGE_KIT_VERSION)
            AppLog.put("流光幻境图主题套件已存在索引，补种子标记跳过导入")
            return@withContext existing
        }
        if (upgrading && existing == null) {
            appCtx.putPrefString(FLOW_IMAGE_KIT_VERSION_KEY, FLOW_IMAGE_KIT_VERSION)
            return@withContext null
        }
        val assetFile = tempDir.getFile("seed_flow_image_${System.currentTimeMillis()}.zip")
        try {
            runCatching {
                appCtx.assets.open(FLOW_IMAGE_KIT_ASSET_PATH).use { input ->
                    assetFile.outputStream().use { output -> input.copyTo(output) }
                }
            }.getOrElse {
                AppLog.put("流光幻境图主题套件资产缺失：$FLOW_IMAGE_KIT_ASSET_PATH\n${it.localizedMessage}", it)
                return@withContext null
            }
            val result = importPackage(assetFile)
            appCtx.putPrefString(FLOW_IMAGE_KIT_VERSION_KEY, FLOW_IMAGE_KIT_VERSION)
            AppLog.put(
                "流光幻境图主题套件预置完成: themes=${result.themeCount} topBars=${result.topBarCount} kits=${result.kitCount}"
            )
            val imported = loadIndex().firstOrNull { it.id == FLOW_IMAGE_KIT_ID }
            if (upgrading && imported != null) {
                reapplyUpgradedKitIfCurrent(FLOW_IMAGE_KIT_ID, imported.binding)
            }
            imported
        } finally {
            if (assetFile.exists()) assetFile.delete()
        }
    }

    /** 存量套件升级后的重应用（仅当前套件命中时才应用，避免影响其它套件用户）。 */
    private suspend fun reapplyUpgradedKitIfCurrent(kitId: String, binding: KitBinding?) {
        if (binding == null) return
        if (appCtx.getPrefString(PreferKey.currentAppearanceKitId) != kitId) return
        currentModeThemeMutex.lock()
        try {
            applyBinding(appCtx, binding, kitId)
            postEvent(EventBus.MAIN_APPEARANCE_KIT_CHANGED, true)
            postEvent(EventBus.RECREATE, "")
        } finally {
            currentModeThemeMutex.unlock()
        }
    }

    /**
     * 是否应清空主题包的描边（纯函数，可单测）。
     *
     * ui-micro-defect-audit-202610：旧版流光幻境给半透明卡片配了亮描边（日 `#D9CCEC` /
     * 夜 `#33FFFFFF`，alpha 100），在彩色底图上呈现刺眼白边。只清理这两个已知默认值，
     * alpha 非 100 或颜色已变（用户自定义）一律保留。
     */
    internal fun shouldStripFlowBorder(color: String?, alpha: Int?): Boolean {
        if (alpha != 100) return false
        return when (color?.trim()?.uppercase()) {
            FLOW_BORDER_LEGACY_DAY, FLOW_BORDER_LEGACY_NIGHT -> true
            else -> false
        }
    }

    /**
     * 清理存量流光幻境主题包的亮描边（一次性）。
     *
     * 主题包资产已去掉 `panelBorderColor`，但老用户目录里的 theme.json 仍是旧值；
     * 命中历史默认值时清空，若该包正被应用则立即重应用，界面无需重启即去除白边。
     * 失败仅记录日志，不阻断启动。
     */
    suspend fun migrateFlowImageBorderOnce() = withContext(IO) {
        if (appCtx.getPrefBoolean(FLOW_BORDER_STRIP_KEY)) return@withContext
        var allOk = true
        listOf(false, true).forEach { isNight ->
            runCatching {
                stripFlowBorderIfLegacy(isNight)
            }.onFailure {
                allOk = false
                AppLog.put("流光幻境描边迁移失败(isNight=$isNight)\n${it.localizedMessage}", it)
            }
        }
        // 仅在全部成功（或包不存在）时落标记；失败留给下次启动重试，避免一次性漏修
        if (allOk) appCtx.putPrefBoolean(FLOW_BORDER_STRIP_KEY, true)
    }

    private suspend fun stripFlowBorderIfLegacy(isNight: Boolean) {
        val entry = ThemePackageManager.loadLocalOnly(isNight)
            .firstOrNull { it.packageInfo.name == FLOW_IMAGE_THEME_NAME } ?: return
        val current = ThemePackageManager.getConfig(entry)
        if (!shouldStripFlowBorder(current.panelBorderColor, current.panelBorderAlpha)) return
        val updated = current.copy(panelBorderColor = null, panelBorderAlpha = null)
        val updatedEntry = ThemePackageManager.updateConfigKeepingDir(entry, updated)
        if (isFlowThemeApplied(isNight)) {
            ThemePackageManager.apply(appCtx, updatedEntry, switchNightMode = false)
            AppLog.put("流光幻境描边已清理并重应用(isNight=$isNight)")
        } else {
            AppLog.put("流光幻境描边已清理(isNight=$isNight)")
        }
    }

    /** 当前日/夜主题名是否为「流光幻境」。 */
    private fun isFlowThemeApplied(isNight: Boolean): Boolean {
        val name = appCtx.getPrefString(
            if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName
        ).orEmpty()
        return name == FLOW_IMAGE_THEME_NAME
    }

    /**
     * R40 套件 preset 语义（纯函数，可单测）：空白/null 表示「不强制改布局」，显式值才应用。
     *
     * 旧实现把 null 强制回落 `PRESET_REGULAR`，导致清单里 `preset=null` 的流光幻境套件
     * 永远落入常规底栏；现与 `build_kit.py`「不改用户布局」注释对齐，流光套件显式写 `default`。
     */
    internal fun kitPresetForApply(preset: String?): String? = preset?.takeIf { it.isNotBlank() }

    /** R40.1：流光幻境套件索引预置 `binding.preset` 空 → `default`（纯函数，幂等）。 */
    internal fun shouldMigrateFlowKitPreset(kit: StoredAppearanceKit): Boolean =
        kit.id == FLOW_IMAGE_KIT_ID && kit.binding.preset.isNullOrBlank()

    /** R40.2：对索引应用一次 preset 迁移（只改流光套件空 preset，其它套件原样保留）。 */
    internal fun applyFlowKitPresetMigration(kits: List<StoredAppearanceKit>): List<StoredAppearanceKit> =
        kits.map { kit ->
            if (shouldMigrateFlowKitPreset(kit)) {
                kit.copy(binding = kit.binding.copy(preset = MainLayoutPresetConfig.PRESET_DEFAULT))
            } else {
                kit
            }
        }

    /** R40.2：当前正在使用流光套件且布局被历史强转为 regular 时，一次性恢复悬浮（default）。 */
    internal fun shouldRestoreFlowFloatingPreset(currentKitId: String, currentPreset: String): Boolean =
        currentKitId == FLOW_IMAGE_KIT_ID && currentPreset == MainLayoutPresetConfig.PRESET_REGULAR

    /**
     * R40.1/R40.2 存量迁移：补写流光套件 `binding.preset=default`；若用户当前正用该套件且布局仍是
     * 历史强转的 `regular`，一次性恢复悬浮（之后用户仍可手动改回其它布局，不再重复覆盖）。
     */
    suspend fun migrateFlowImagePresetOnce() = withContext(IO) {
        if (appCtx.getPrefBoolean(FLOW_PRESET_MIGRATION_KEY)) return@withContext
        runCatching {
            val kits = loadIndex()
            val migrated = applyFlowKitPresetMigration(kits)
            if (migrated != kits) saveIndex(migrated)
            if (shouldRestoreFlowFloatingPreset(currentKitId(), MainLayoutPresetConfig.currentPreset())) {
                MainLayoutPresetConfig.apply(
                    appCtx,
                    MainLayoutPresetConfig.PRESET_DEFAULT,
                    notify = false
                )
                postEvent(EventBus.MAIN_APPEARANCE_KIT_CHANGED, true)
                postEvent(EventBus.RECREATE, "")
                AppLog.put("流光幻境套件布局已恢复悬浮底栏")
            }
        }.onSuccess {
            appCtx.putPrefBoolean(FLOW_PRESET_MIGRATION_KEY, true)
        }.onFailure {
            AppLog.put("流光幻境套件预设迁移失败\n${it.localizedMessage}", it)
        }
    }

    /** R40 流光幻境日/夜配色签名（精确匹配用；字段与 theme_{day,night}.json 对齐）。 */
    internal data class FlowPalette(
        val primaryColor: String,
        val accentColor: String,
        val backgroundColor: String,
        val bottomBackground: String,
        val cardColor: String,
        val mutedColor: String,
        val searchFieldBackgroundColor: String,
        val tabBackgroundColor: String,
        val shelfColor: String,
        val uiFontColor: String,
        val titleFontColor: String
    ) {
        fun matches(config: ThemeConfig.Config): Boolean =
            config.primaryColor.sameColor(primaryColor) &&
                config.accentColor.sameColor(accentColor) &&
                config.backgroundColor.sameColor(backgroundColor) &&
                config.bottomBackground.sameColor(bottomBackground) &&
                config.cardColor.sameColor(cardColor) &&
                config.mutedColor.sameColor(mutedColor) &&
                config.searchFieldBackgroundColor.sameColor(searchFieldBackgroundColor) &&
                config.tabBackgroundColor.sameColor(tabBackgroundColor) &&
                config.shelfColor.sameColor(shelfColor) &&
                config.uiFontColor.sameColor(uiFontColor) &&
                config.titleFontColor.sameColor(titleFontColor)

        fun applyTo(config: ThemeConfig.Config): ThemeConfig.Config = config.copy(
            primaryColor = primaryColor,
            accentColor = accentColor,
            backgroundColor = backgroundColor,
            bottomBackground = bottomBackground,
            cardColor = cardColor,
            mutedColor = mutedColor,
            searchFieldBackgroundColor = searchFieldBackgroundColor,
            tabBackgroundColor = tabBackgroundColor,
            shelfColor = shelfColor,
            uiFontColor = uiFontColor,
            titleFontColor = titleFontColor
        )

        private fun String?.sameColor(expected: String): Boolean =
            this?.trim()?.equals(expected, ignoreCase = true) == true
    }

    /** R40.3 旧版流光配色（暗夜紫同系；仅用于升级时精确签名匹配，命中才覆盖）。 */
    internal val FLOW_LEGACY_PALETTE_DAY = FlowPalette(
        primaryColor = "#6C4BD6",
        accentColor = "#FF6B6B",
        backgroundColor = "#F6F1FA",
        bottomBackground = "#EDE6F6",
        cardColor = "#FBF7FF",
        mutedColor = "#7C6F94",
        searchFieldBackgroundColor = "#EEE7F8",
        tabBackgroundColor = "#E3D8F4",
        shelfColor = "#F3EDFA",
        uiFontColor = "#241C33",
        titleFontColor = "#1B1429"
    )

    internal val FLOW_LEGACY_PALETTE_NIGHT = FlowPalette(
        primaryColor = "#B39DDB",
        accentColor = "#FF8A80",
        backgroundColor = "#151022",
        bottomBackground = "#1D1730",
        cardColor = "#241D38",
        mutedColor = "#A79FC0",
        searchFieldBackgroundColor = "#2C2444",
        tabBackgroundColor = "#352C50",
        shelfColor = "#1F1833",
        uiFontColor = "#F3ECFA",
        titleFontColor = "#FFFFFF"
    )

    /** R40.3 新配色：按底图（珊瑚/洋红/靛蓝）重配，与暗夜紫同系脱离。 */
    internal val FLOW_PALETTE_DAY = FlowPalette(
        primaryColor = "#4F5BD5",
        accentColor = "#F0656D",
        backgroundColor = "#F7F4FA",
        bottomBackground = "#EFEBF7",
        cardColor = "#FFFCFA",
        mutedColor = "#ECE7F4",
        searchFieldBackgroundColor = "#F1E9F8",
        tabBackgroundColor = "#EAE2F5",
        shelfColor = "#FBF5FA",
        uiFontColor = "#23203A",
        titleFontColor = "#1B1830"
    )

    internal val FLOW_PALETTE_NIGHT = FlowPalette(
        primaryColor = "#6C7BF5",
        accentColor = "#FF8A80",
        backgroundColor = "#12142A",
        bottomBackground = "#191C36",
        cardColor = "#1E2240",
        mutedColor = "#232847",
        searchFieldBackgroundColor = "#222746",
        tabBackgroundColor = "#2A3056",
        shelfColor = "#171B34",
        uiFontColor = "#EEF0FF",
        titleFontColor = "#FFFFFF"
    )

    /**
     * R40.4 存量配色迁移（纯函数）：仅当配置仍等于旧版流光完整签名时返回新配置；
     * 用户改过任一颜色字段即视为自定义，返回 null 不覆盖。
     */
    internal fun migrateFlowPaletteIfLegacy(config: ThemeConfig.Config, isNight: Boolean): ThemeConfig.Config? {
        val legacy = if (isNight) FLOW_LEGACY_PALETTE_NIGHT else FLOW_LEGACY_PALETTE_DAY
        if (!legacy.matches(config)) return null
        val target = if (isNight) FLOW_PALETTE_NIGHT else FLOW_PALETTE_DAY
        return target.applyTo(config)
    }

    /** R40.4 存量迁移入口：更新本地流光主题包配色，当前应用了该主题时立即重应用。 */
    suspend fun migrateFlowImagePaletteOnce() = withContext(IO) {
        if (appCtx.getPrefBoolean(FLOW_PALETTE_MIGRATION_KEY)) return@withContext
        var allOk = true
        listOf(false, true).forEach { isNight ->
            runCatching {
                migrateFlowPaletteEntryIfLegacy(isNight)
            }.onFailure {
                allOk = false
                AppLog.put("流光幻境配色迁移失败(isNight=$isNight)\n${it.localizedMessage}", it)
            }
        }
        if (allOk) appCtx.putPrefBoolean(FLOW_PALETTE_MIGRATION_KEY, true)
    }

    private suspend fun migrateFlowPaletteEntryIfLegacy(isNight: Boolean) {
        val entry = ThemePackageManager.loadLocalOnly(isNight)
            .firstOrNull { it.packageInfo.name == FLOW_IMAGE_THEME_NAME } ?: return
        val current = ThemePackageManager.getConfig(entry)
        val updated = migrateFlowPaletteIfLegacy(current, isNight) ?: return
        val updatedEntry = ThemePackageManager.updateConfigKeepingDir(entry, updated)
        if (isFlowThemeApplied(isNight)) {
            ThemePackageManager.apply(appCtx, updatedEntry, switchNightMode = false)
            AppLog.put("流光幻境配色已迁移并重应用(isNight=$isNight)")
        } else {
            AppLog.put("流光幻境配色已迁移(isNight=$isNight)")
        }
    }

    /** R41：把 `#RRGGBB` / `#AARRGGBB` / `#FFRRGGBB` 归一到 `#RRGGBB`（大写）；非法返回 null。 */
    internal fun normalizeRgbHex(value: String?): String? {
        val raw = value?.trim()?.removePrefix("#")?.removePrefix("0x")?.removePrefix("0X")?.uppercase()
            ?: return null
        val rgb = when (raw.length) {
            6 -> raw
            8 -> raw.substring(2)
            else -> return null
        }
        return if (rgb.all { it in '0'..'9' || it in 'A'..'F' }) "#$rgb" else null
    }

    /** R41.1 暗夜紫旧版配色（R40 前；仅用于升级时精确签名匹配，命中才覆盖）。 */
    internal val DARK_PURPLE_LEGACY_PALETTE_DAY = FlowPalette(
        primaryColor = "#8E24AA",
        accentColor = "#6A1B9A",
        backgroundColor = "#F4EEFA",
        bottomBackground = "#ECE4F4",
        cardColor = "#FBF8FE",
        mutedColor = "#DCCFEA",
        searchFieldBackgroundColor = "#E7DDF2",
        tabBackgroundColor = "#DFD2EE",
        shelfColor = "#F0E9F8",
        uiFontColor = "#2A2138",
        titleFontColor = "#1F1730"
    )

    internal val DARK_PURPLE_LEGACY_PALETTE_NIGHT = FlowPalette(
        primaryColor = "#8E24AA",
        accentColor = "#CE93D8",
        backgroundColor = "#201A2E",
        bottomBackground = "#1B1626",
        cardColor = "#2A2138",
        mutedColor = "#8A85A0",
        searchFieldBackgroundColor = "#2E2540",
        tabBackgroundColor = "#3A2E4E",
        shelfColor = "#241C31",
        uiFontColor = "#F3ECFA",
        titleFontColor = "#FFFFFF"
    )

    /** R41.1 暗夜紫新版配色（只修 mutedColor 语义/对比度，其余身份色不动）。 */
    internal val DARK_PURPLE_PALETTE_DAY = DARK_PURPLE_LEGACY_PALETTE_DAY.copy(mutedColor = "#EFE6F8")
    internal val DARK_PURPLE_PALETTE_NIGHT = DARK_PURPLE_LEGACY_PALETTE_NIGHT.copy(mutedColor = "#352B47")

    /** R41.1 存量配色迁移（纯函数）：仅当配置等于旧版暗夜紫完整签名时替换；用户改过任一色返回 null。 */
    internal fun migrateDarkPurplePaletteIfLegacy(
        config: ThemeConfig.Config,
        isNight: Boolean
    ): ThemeConfig.Config? {
        val legacy = if (isNight) DARK_PURPLE_LEGACY_PALETTE_NIGHT else DARK_PURPLE_LEGACY_PALETTE_DAY
        if (!legacy.matches(config)) return null
        val target = if (isNight) DARK_PURPLE_PALETTE_NIGHT else DARK_PURPLE_PALETTE_DAY
        return target.applyTo(config)
    }

    /** R41.1 存量迁移入口：更新本地暗夜紫主题包配色，当前应用了该主题时立即重应用。 */
    suspend fun migrateDarkPurplePaletteOnce() = withContext(IO) {
        if (appCtx.getPrefBoolean(DARK_PURPLE_PALETTE_MIGRATION_KEY)) return@withContext
        var allOk = true
        listOf(false, true).forEach { isNight ->
            runCatching {
                migrateDarkPurplePaletteEntryIfLegacy(isNight)
            }.onFailure {
                allOk = false
                AppLog.put("暗夜紫配色迁移失败(isNight=$isNight)\n${it.localizedMessage}", it)
            }
        }
        if (allOk) appCtx.putPrefBoolean(DARK_PURPLE_PALETTE_MIGRATION_KEY, true)
    }

    private suspend fun migrateDarkPurplePaletteEntryIfLegacy(isNight: Boolean) {
        val entry = ThemePackageManager.loadLocalOnly(isNight)
            .firstOrNull { it.packageInfo.name == DARK_PURPLE_THEME_NAME } ?: return
        val current = ThemePackageManager.getConfig(entry)
        val updated = migrateDarkPurplePaletteIfLegacy(current, isNight) ?: return
        val updatedEntry = ThemePackageManager.updateConfigKeepingDir(entry, updated)
        if (isDarkPurpleApplied(isNight)) {
            ThemePackageManager.apply(appCtx, updatedEntry, switchNightMode = false)
            AppLog.put("暗夜紫配色已迁移并重应用(isNight=$isNight)")
        } else {
            AppLog.put("暗夜紫配色已迁移(isNight=$isNight)")
        }
    }

    /** R41.3 磨砂晨昏套件日/夜配色（新版：6 位 `#RRGGBB` + 显式字体色）。 */
    internal val FROSTED_PALETTE_DAY = FlowPalette(
        primaryColor = "#597259",
        accentColor = "#7FA37E",
        backgroundColor = "#EAEEED",
        bottomBackground = "#EAEEED",
        cardColor = "#F3F8F7",
        mutedColor = "#E1E7E5",
        searchFieldBackgroundColor = "#E1E7E5",
        tabBackgroundColor = "#E1E7E5",
        shelfColor = "#EAEEED",
        uiFontColor = "#1E2A22",
        titleFontColor = "#16201A"
    )

    internal val FROSTED_PALETTE_NIGHT = FlowPalette(
        primaryColor = "#79AD79",
        accentColor = "#9DBE8C",
        backgroundColor = "#222522",
        bottomBackground = "#222522",
        cardColor = "#2D322D",
        mutedColor = "#191C19",
        searchFieldBackgroundColor = "#191C19",
        tabBackgroundColor = "#191C19",
        shelfColor = "#222522",
        uiFontColor = "#E6EEE8",
        titleFontColor = "#FFFFFF"
    )

    /**
     * R41.3 磨砂套件旧版签名判定（纯函数）：旧包是 8 位 `#FF` ARGB 且字体色为 null；
     * 9 个面色按 RGB 归一后全等 + 字体色均空 ⇒ 视为未自定义的旧包，可迁移到新配置。
     */
    internal fun isLegacyFrostedSignature(config: ThemeConfig.Config, isNight: Boolean): Boolean {
        if (!config.uiFontColor.isNullOrBlank() || !config.titleFontColor.isNullOrBlank()) return false
        val target = if (isNight) FROSTED_PALETTE_NIGHT else FROSTED_PALETTE_DAY
        fun eq(actual: String?, expected: String): Boolean =
            normalizeRgbHex(actual) == normalizeRgbHex(expected)
        return eq(config.primaryColor, target.primaryColor) &&
            eq(config.accentColor, target.accentColor) &&
            eq(config.backgroundColor, target.backgroundColor) &&
            eq(config.bottomBackground, target.bottomBackground) &&
            eq(config.cardColor, target.cardColor) &&
            eq(config.mutedColor, target.mutedColor) &&
            eq(config.searchFieldBackgroundColor, target.searchFieldBackgroundColor) &&
            eq(config.tabBackgroundColor, target.tabBackgroundColor) &&
            eq(config.shelfColor, target.shelfColor)
    }

    /** R41.3 存量迁移（纯函数）：旧版磨砂签名命中 ⇒ 返回新配色+显式字体色的配置；否则 null。 */
    internal fun migrateFrostedThemeIfLegacy(
        config: ThemeConfig.Config,
        isNight: Boolean
    ): ThemeConfig.Config? {
        if (!isLegacyFrostedSignature(config, isNight)) return null
        val target = if (isNight) FROSTED_PALETTE_NIGHT else FROSTED_PALETTE_DAY
        return target.applyTo(config)
    }

    private fun isFrostedThemeApplied(isNight: Boolean): Boolean {
        val name = appCtx.getPrefString(
            if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName
        ).orEmpty()
        return name == (if (isNight) FROSTED_NIGHT_THEME_NAME else FROSTED_DAY_THEME_NAME)
    }

    /**
     * R41.3 存量迁移入口（一次性标记 `frostedThemePolishedMigrated`）：
     * 仅本地旧版 `晨雨磨砂玻璃` / `夜雨磨砂玻璃` 命中旧签名才更新（新配色+显式字体色+panel/book_info
     * 底图路径），并从入库资产包解出派生图经 `updateConfigKeepingDir` 复制进既有主题目录；
     * 当前应用了该主题时立即重应用。用户改过任一色不覆盖。
     */
    suspend fun migrateFrostedThemeOnce() = withContext(IO) {
        if (appCtx.getPrefBoolean(FROSTED_PALETTE_MIGRATION_KEY)) return@withContext
        val assetZip = tempDir.getFile("frosted_migrate_${System.currentTimeMillis()}.zip")
        val unzipDir = tempDir.getFile("frosted_migrate_${System.currentTimeMillis()}_dir").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        var allOk = true
        try {
            appCtx.assets.open(FROSTED_KIT_ASSET_PATH).use { input ->
                assetZip.outputStream().use { output -> input.copyTo(output) }
            }
            SafeZipExtractor.extract(assetZip, unzipDir, kitZipLimits)
            listOf(false, true).forEach { isNight ->
                runCatching {
                    migrateFrostedThemeEntryIfLegacy(isNight, unzipDir)
                }.onFailure {
                    allOk = false
                    AppLog.put("磨砂主题配色迁移失败(isNight=$isNight)\n${it.localizedMessage}", it)
                }
            }
        } catch (e: Throwable) {
            allOk = false
            AppLog.put("磨砂主题迁移资产读取失败\n${e.localizedMessage}", e)
        } finally {
            if (assetZip.exists()) assetZip.delete()
            FileUtils.delete(unzipDir, deleteRootDir = true)
        }
        if (allOk) appCtx.putPrefBoolean(FROSTED_PALETTE_MIGRATION_KEY, true)
    }

    private suspend fun migrateFrostedThemeEntryIfLegacy(isNight: Boolean, unzipRoot: File) {
        val name = if (isNight) FROSTED_NIGHT_THEME_NAME else FROSTED_DAY_THEME_NAME
        val entry = ThemePackageManager.loadLocalOnly(isNight)
            .firstOrNull { it.packageInfo.name == name } ?: return
        val current = ThemePackageManager.getConfig(entry)
        val migrated = migrateFrostedThemeIfLegacy(current, isNight) ?: return
        val innerZip = File(unzipRoot, if (isNight) "theme_night.zip" else "theme_day.zip")
        if (!innerZip.isFile) {
            throw IllegalStateException("磨砂套件内主题包缺失: ${innerZip.name}")
        }
        val extracted = tempDir.getFile("frosted_assets_${if (isNight) "night" else "day"}_${System.currentTimeMillis()}")
            .apply { if (exists()) FileUtils.delete(this, deleteRootDir = true); mkdirs() }
        try {
            ZipUtils.unZipToPath(innerZip, extracted)
            val bg = File(extracted, "background.jpg")
            val book = File(extracted, "book_info_background.jpg")
            val panel = File(extracted, "panel_background.jpg")
            val updated = migrated.copy(
                backgroundImgPath = bg.takeIf { it.isFile }?.absolutePath ?: migrated.backgroundImgPath,
                bookInfoBackgroundImgPath = book.takeIf { it.isFile }?.absolutePath,
                panelBackgroundImgPath = panel.takeIf { it.isFile }?.absolutePath,
                panelBackgroundScaleType = ThemeConfig.PANEL_BG_CROP
            )
            val updatedEntry = ThemePackageManager.updateConfigKeepingDir(entry, updated)
            if (isFrostedThemeApplied(isNight)) {
                ThemePackageManager.apply(appCtx, updatedEntry, switchNightMode = false)
                AppLog.put("磨砂主题配色/底图已迁移并重应用(isNight=$isNight)")
            } else {
                AppLog.put("磨砂主题配色/底图已迁移(isNight=$isNight)")
            }
        } finally {
            FileUtils.delete(extracted, deleteRootDir = true)
        }
    }

    /** R41.4：新春纳福主题套件首启预置判据（纯函数，可单测）：未预置过才注入。 */
    internal fun shouldSeedNewYearKit(alreadySeeded: Boolean): Boolean = !alreadySeeded

    /** R42：新春纳福套件存量升级判据（纯函数，可单测）：已预置但素材版本不是当前版本才重导入。 */
    internal fun shouldUpgradeNewYearKit(alreadySeeded: Boolean, storedVersion: String?): Boolean =
        alreadySeeded && storedVersion != NEW_YEAR_KIT_VERSION

    /**
     * R41.4 / R42 / R43：新春纳福主题套件（日/夜主题 + 配套顶栏 + 4 栏图标 + 封面合集 + 文件夹封面）幂等预置：
     * 只注入列表（**不自动套用**，避免改变用户默认主题/布局）；once-ever 标记；
     * R43：版本落后（v2 无顶栏/旧底图）重导入 v3；用户已删除套件时只更新版本标记不复活；
     * 正在使用该套件时同步重应用 binding，让新底图/顶栏立即生效。
     */
    suspend fun ensureNewYearKitSeeded(): StoredAppearanceKit? = withContext(IO) {
        val alreadySeeded = appCtx.getPrefString(NEW_YEAR_KIT_SEEDED_KEY)?.isNotBlank() == true
        val storedVersion = appCtx.getPrefString(NEW_YEAR_KIT_VERSION_KEY)
        val upgrading = shouldUpgradeNewYearKit(alreadySeeded, storedVersion)
        if (!shouldSeedNewYearKit(alreadySeeded) && !upgrading) {
            return@withContext null
        }
        if (!alreadySeeded) {
            appCtx.putPrefString(NEW_YEAR_KIT_SEEDED_KEY, System.currentTimeMillis().toString())
        }
        val existing = loadIndex().firstOrNull { it.id == NEW_YEAR_KIT_ID }
        if (!alreadySeeded && existing != null) {
            appCtx.putPrefString(NEW_YEAR_KIT_VERSION_KEY, NEW_YEAR_KIT_VERSION)
            AppLog.put("新春纳福主题套件已存在索引，补种子标记跳过导入")
            return@withContext existing
        }
        if (upgrading && existing == null) {
            appCtx.putPrefString(NEW_YEAR_KIT_VERSION_KEY, NEW_YEAR_KIT_VERSION)
            return@withContext null
        }
        val assetFile = tempDir.getFile("seed_new_year_${System.currentTimeMillis()}.zip")
        try {
            runCatching {
                appCtx.assets.open(NEW_YEAR_KIT_ASSET_PATH).use { input ->
                    assetFile.outputStream().use { output -> input.copyTo(output) }
                }
            }.getOrElse {
                AppLog.put("新春纳福主题套件资产缺失：$NEW_YEAR_KIT_ASSET_PATH\n${it.localizedMessage}", it)
                return@withContext null
            }
            val result = importPackage(assetFile)
            appCtx.putPrefString(NEW_YEAR_KIT_VERSION_KEY, NEW_YEAR_KIT_VERSION)
            // R45/R47：升级后迁移旧全局新春文件夹封面偏好到新春套件配置，并清理旧版目录（保留内置与其它套件引用）
            if (upgrading) {
                runCatching {
                    migrateLegacyFolderCoverPrefsToNewYearKit()
                    cleanupOldNewYearFolderCovers(
                        newBinding = loadIndex().firstOrNull { it.id == NEW_YEAR_KIT_ID }?.binding
                    )
                }.onFailure {
                    AppLog.put("迁移/清理旧版新春文件夹封面失败\n${it.localizedMessage}", it)
                }
            }
            AppLog.put(
                "新春纳福主题套件预置完成: themes=${result.themeCount} topBars=${result.topBarCount} navBars=${result.navigationBarCount} covers=${result.coverCollectionCount} folderCovers=${result.folderCoverCount} kits=${result.kitCount}"
            )
            val imported = loadIndex().firstOrNull { it.id == NEW_YEAR_KIT_ID }
            if (upgrading && imported != null) {
                reapplyUpgradedKitIfCurrent(NEW_YEAR_KIT_ID, imported.binding)
            }
            imported
        } finally {
            if (assetFile.exists()) assetFile.delete()
        }
    }

    /**
     * R45：新春套件 v3→v4 升级后清理旧版文件夹封面目录（避免 folderCovers 列表残留 `_1/_2` 与孤儿目录）。
     * 仅保留新版 binding 引用与其它套件引用中的 `new_year_folder_cover_*` 目录；失败只记日志不阻断升级。
     */
    /**
     * R47：v5→v6 迁移——原全局 folderCoverDay/Night 指向旧 `new_year_folder_cover_*` 目录时，
     * 把选择（builtin_zodiac）/模式/统一指定/逐文件夹指定迁入新春套件日/夜配置，并清空全局旧值；
     * 未指向旧目录时保留其他全局配置不动（新春套件配置已在导入时按 binding 种子为内置合集）。
     */
    private fun migrateLegacyFolderCoverPrefsToNewYearKit() {
        listOf(false, true).forEach { isNight ->
            val selected = FolderCoverManager.selectedDirName(isNight)
            if (selected.startsWith("new_year_folder_cover_")) {
                val rawMode = appCtx.getPrefString(
                    if (isNight) PreferKey.folderCoverModeNight else PreferKey.folderCoverModeDay
                ).orEmpty()
                val mode = rawMode.takeIf {
                    it == FolderCoverManager.MODE_SEQUENCE ||
                        it == FolderCoverManager.MODE_RANDOM ||
                        it == FolderCoverManager.MODE_SPECIFIED
                }.orEmpty()
                FolderCoverManager.setKitConfig(
                    NEW_YEAR_KIT_ID,
                    isNight,
                    FolderCoverManager.KitFolderCoverConfig(
                        dirName = FolderCoverManager.DIR_BUILTIN_ZODIAC,
                        mode = mode,
                        specifiedGlobal = FolderCoverManager.specifiedGlobal(isNight),
                        specifiedMap = FolderCoverManager.specifiedMap(isNight)
                    )
                )
                FolderCoverManager.clearGlobalSelection(isNight)
            }
        }
    }

    private suspend fun cleanupOldNewYearFolderCovers(newBinding: KitBinding?) {
        if (newBinding == null) return
        val otherRefs = loadIndex()
            .filter { it.id != NEW_YEAR_KIT_ID }
            .flatMap { listOfNotNull(it.binding?.dayFolderCover?.dirName, it.binding?.nightFolderCover?.dirName) }
            .toSet()
        listOf(false to newBinding.dayFolderCover, true to newBinding.nightFolderCover).forEach { (isNight, newRef) ->
            val keep = buildSet {
                newRef?.dirName?.takeIf { it.isNotBlank() }?.let { add(it) }
                addAll(otherRefs)
            }
            FolderCoverManager.pruneUnreferencedLocalDirs(
                isNight = isNight,
                keepDirNames = keep,
                dirNamePrefix = "new_year_folder_cover_"
            )
        }
    }

    /**
     * R43：套装组件标签（纯函数，供装扮中心卡片展示包含组件）。
     * 顺序固定：theme → top_bar → bottom_bar → cover → folder；空/缺省 binding 返回空列表。
     */
    internal fun kitComponentTags(binding: KitBinding?): List<String> {
        if (binding == null) return emptyList()
        return buildList {
            if (binding.dayTheme != null || binding.nightTheme != null) add(TAG_THEME)
            if (binding.dayTopBar != null || binding.nightTopBar != null) add(TAG_TOP_BAR)
            // R44：导航栏组件或主题名命中内置底栏规范均视为含「底栏」身份
            if (binding.dayNavigationBar != null || binding.nightNavigationBar != null ||
                ThemeBottomBarSpecs.specOf(binding.dayTheme?.name ?: binding.nightTheme?.name) != null
            ) add(TAG_BOTTOM_BAR)
            if (binding.dayCoverCollection != null || binding.nightCoverCollection != null) add(TAG_COVER)
            if (binding.dayFolderCover != null || binding.nightFolderCover != null) add(TAG_FOLDER)
        }
    }

    internal const val TAG_THEME = "theme"
    internal const val TAG_TOP_BAR = "top_bar"
    internal const val TAG_BOTTOM_BAR = "bottom_bar"
    internal const val TAG_COVER = "cover"
    internal const val TAG_FOLDER = "folder"

    /**
     * R43：当前「使用中」的主题套装 id（纯函数，可单测）。
     * 仅凭当前模式已应用主题（dirName/name）命中某主题套件的绑定才视为使用中：
     * 命中多套时优先 prefId 对应的那套，否则取首个；未命中（用户手动切到非套件主题）返回 null。
     */
    internal fun resolveActiveThemeKitId(
        kits: List<AppearanceKit>,
        prefId: String?,
        appliedThemeDirName: String?,
        appliedThemeName: String?,
        isNight: Boolean
    ): String? {
        val themeKits = kits.filter {
            val b = it.binding ?: return@filter false
            b.dayTheme != null || b.nightTheme != null
        }
        if (themeKits.isEmpty()) return null
        val matched = themeKits.filter { kit ->
            val binding = kit.binding ?: return@filter false
            val ref = (if (isNight) binding.nightTheme else binding.dayTheme) ?: return@filter false
            (!appliedThemeDirName.isNullOrBlank() && ref.dirName.equals(appliedThemeDirName, ignoreCase = true)) ||
                (!appliedThemeName.isNullOrBlank() && (ref.name == appliedThemeName || ref.dirName == appliedThemeName))
        }
        if (matched.isEmpty()) return null
        return matched.firstOrNull { it.id == prefId }?.id ?: matched.first().id
    }

    fun currentKitId(): String {
        return appCtx.getPrefString(PreferKey.currentAppearanceKitId, "")
            ?.takeIf { it.isNotBlank() }
            // 旧数据兼容：已移除的 `KIT_FLOATING_NO_SEARCH` 重映射到 `KIT_FLOATING`
            ?.let { if (it == KIT_FLOATING_NO_SEARCH) KIT_FLOATING else it }
            ?: when (MainLayoutPresetConfig.currentPreset()) {
                MainLayoutPresetConfig.PRESET_REGULAR -> KIT_REGULAR
                MainLayoutPresetConfig.PRESET_SIDEBAR -> KIT_SIDEBAR
                else -> KIT_FLOATING
            }
    }

    /**
     * 是否应在本次启动自动套用「暗夜紫」整套外观（纯函数，可单测）。
     *
     * 必须**同时**满足：①本机是全新安装（`theme_first_install_done`，语义见其 KDoc）；
     * ②此前从未自动套用过（`appearanceKitAutoApplyDone`）。
     *
     * ⚠ 只用①作判据是原缺陷根因（该键长期为 true ⇒ 每次启动都套用 ⇒ 用户改过的主题/套件/布局被静默还原）。
     */
    internal fun shouldAutoApplyDarkPurpleKitOnce(
        isFreshInstall: Boolean,
        alreadyAutoApplied: Boolean
    ): Boolean = isFreshInstall && !alreadyAutoApplied

    /**
     * 全新安装首启是否应一次性自动套用「流光幻境」套件（纯函数，可单测）。
     *
     * 与暗夜紫共用 [PreferKey.appearanceKitAutoApplyDone] 一次性保护：
     * `isFreshInstallPending` 来自首装专用标记 [PreferKey.uiFreshFlowKitPending]（仅全新安装写入并在此后清除），
     * 已自动套用过则永不再套，防止重启还原用户后续选择的主题/套件。
     */
    internal fun shouldAutoApplyFlowImageKitOnce(
        isFreshInstallPending: Boolean,
        alreadyAutoApplied: Boolean
    ): Boolean = isFreshInstallPending && !alreadyAutoApplied

    /**
     * 存量用户默认外观判定信号（全部来自 SharedPreferences 原始值，null = 从未写过该键）。
     * 仅用于 [shouldMigrateLegacyDefaultsToFlowImage] 纯函数判定，便于单测覆盖各分支。
     */
    internal data class LegacyFlowDefaultSignals(
        val currentKitId: String?,
        val dayThemeName: String?,
        val nightThemeName: String?,
        val themeMode: String?,
        val mainLayoutPreset: String?,
        val bottomBarLayoutMode: String?,
        val bottomBarEffectMode: String?,
        val bottomBarShowLabels: Boolean?,
        val dayTopBarPackage: String?,
        val nightTopBarPackage: String?,
        val dayNavigationBarPackage: String?,
        val nightNavigationBarPackage: String?
    )

    /**
     * 存量安装（versionCode>0）是否应一次性迁移为「流光幻境 + 夜间」默认外观（纯函数，可单测）。
     *
     * 只在用户**从未自定义过主题/套件/外观结构**时返回 true，判定口径：
     * - 未迁移过（[PreferKey.uiLegacyFlowDefaultMigrated] 为 false）；
     * - 当前套件为空（未配置路径）或仍为旧默认 `kit_dark_purple`；
     * - 日/夜当前主题名为空或仍为旧默认「暗夜紫」；
     * - 主题模式为空/跟随系统/夜间（显式日间或墨水屏不动）；
     * - 顶栏/底栏/导航栏仍为旧默认（未写、default、暗夜紫顶栏、floating+glass+文字、default 导航包）。
     *
     * 任何一项已自定义 ⇒ 不迁移，保留用户配置。
     */
    internal fun shouldMigrateLegacyDefaultsToFlowImage(
        alreadyMigrated: Boolean,
        signals: LegacyFlowDefaultSignals
    ): Boolean {
        if (alreadyMigrated) return false
        val kitId = signals.currentKitId?.trim().orEmpty()
        if (kitId.isNotEmpty() && kitId != DARK_PURPLE_KIT_ID) return false
        fun themeNameAllowed(name: String?): Boolean {
            val n = name?.trim().orEmpty()
            return n.isEmpty() || n == DARK_PURPLE_THEME_NAME
        }
        if (!themeNameAllowed(signals.dayThemeName) || !themeNameAllowed(signals.nightThemeName)) return false
        val mode = signals.themeMode?.trim().orEmpty()
        if (mode.isNotEmpty() && mode != "0" && mode != "2") return false
        val preset = signals.mainLayoutPreset?.trim().orEmpty()
        if (preset.isNotEmpty() && preset != MainLayoutPresetConfig.PRESET_DEFAULT) return false
        val bottomLayout = signals.bottomBarLayoutMode?.trim().orEmpty()
        if (bottomLayout.isNotEmpty() && bottomLayout != "floating") return false
        val bottomEffect = signals.bottomBarEffectMode?.trim().orEmpty()
        if (bottomEffect.isNotEmpty() && bottomEffect != "glass") return false
        if (signals.bottomBarShowLabels == false) return false
        fun topBarAllowed(name: String?): Boolean {
            val n = name?.trim().orEmpty()
            return n.isEmpty() || n == "default" || n == DARK_PURPLE_TOP_BAR_NAME
        }
        if (!topBarAllowed(signals.dayTopBarPackage) || !topBarAllowed(signals.nightTopBarPackage)) return false
        fun navBarAllowed(name: String?): Boolean {
            val n = name?.trim().orEmpty()
            return n.isEmpty() || n == "default"
        }
        if (!navBarAllowed(signals.dayNavigationBarPackage) || !navBarAllowed(signals.nightNavigationBarPackage)) return false
        return true
    }

    /** 按 id 读取已预置套件（供已预置且无需重新导入时复用；IO 线程）。 */
    suspend fun findStoredKitById(kitId: String): StoredAppearanceKit? = withContext(IO) {
        loadIndex().firstOrNull { it.id == kitId }
    }

    suspend fun apply(context: Context, kit: AppearanceKit) {
        currentModeThemeMutex.lock()
        try {
            currentModeThemeGeneration.incrementAndGet()
            val binding = kit.binding ?: loadIndex().firstOrNull { it.id == kit.id }?.binding
            applyBinding(context, binding ?: KitBinding(preset = MainLayoutPresetConfig.PRESET_DEFAULT), kit.id)
            context.putPrefString(PreferKey.currentAppearanceKitId, kit.id)
            postEvent(EventBus.MAIN_APPEARANCE_KIT_CHANGED, true)
            postEvent(EventBus.RECREATE, "")
        } finally {
            currentModeThemeMutex.unlock()
        }
    }

    /** R47：套件 binding 中的文件夹封面引用目录（无则 null；供 FolderCoverManager 三级解析回落）。 */
    fun kitFolderCoverDir(kitId: String, isNight: Boolean): String? {
        if (kitId.isBlank() || kitId == KIT_DEFAULT_THEME) return null
        val binding = loadIndex().firstOrNull { it.id == kitId }?.binding ?: return null
        return (if (isNight) binding.nightFolderCover else binding.dayFolderCover)?.dirName?.takeIf { it.isNotBlank() }
    }

    /**
     * R47：从内置资产重新提取 12 生肖（覆盖式重建 builtin_zodiac 只读合集）并把新春套件绑定恢复为内置合集（顺序模式）。
     * 不影响用户自建合集与其他套件配置。
     */
    suspend fun restoreBuiltinFolderCovers(): Boolean = withContext(IO) {
        val stamp = System.currentTimeMillis()
        val assetFile = tempDir.getFile("restore_builtin_zodiac_$stamp.zip")
        val unzipDir = tempDir.getFile("restore_builtin_zodiac_dir_$stamp")
        try {
            runCatching {
                appCtx.assets.open(NEW_YEAR_KIT_ASSET_PATH).use { input ->
                    assetFile.outputStream().use { output -> input.copyTo(output) }
                }
                unzipSecure(assetFile, unzipDir)
            }.getOrElse {
                AppLog.put("恢复内置文件夹封面资产缺失：$NEW_YEAR_KIT_ASSET_PATH\n${it.localizedMessage}", it)
                return@withContext false
            }
            val manifestFile = findKitManifestFile(unzipDir) ?: return@withContext false
            val packageRoot = manifestFile.parentFile ?: unzipDir
            val manifest = GSON.fromJsonObject<AppearanceKitPackage>(
                manifestFile.readTextLimited(maxKitManifestBytes)
            ).getOrThrow()
            var restored = false
            manifest.components
                .filter { it.type == KitComponentType.FOLDER_COVER.name }
                .forEach { component ->
                    val file = resolveKitComponentFile(packageRoot, unzipDir, component.path) ?: return@forEach
                    val entry = FolderCoverManager.importZip(file, component.isNight, allowBuiltin = true)
                    if (entry.cover.builtin) restored = true
                }
            if (restored) {
                listOf(false, true).forEach { isNight ->
                    FolderCoverManager.setKitConfig(
                        NEW_YEAR_KIT_ID,
                        isNight,
                        FolderCoverManager.KitFolderCoverConfig(
                            dirName = FolderCoverManager.DIR_BUILTIN_ZODIAC,
                            mode = FolderCoverManager.MODE_SEQUENCE
                        )
                    )
                }
            }
            restored
        } finally {
            if (assetFile.exists()) assetFile.delete()
            if (unzipDir.exists()) FileUtils.delete(unzipDir, deleteRootDir = true)
        }
    }

    suspend fun applyCurrentModeTheme(
        context: Context,
        isNightTheme: Boolean = AppConfig.isNightTheme
    ): Boolean {        val generation = currentModeThemeGeneration.incrementAndGet()
        currentModeThemeMutex.lock()
        try {
            currentCoroutineContext().ensureActive()
            if (generation != currentModeThemeGeneration.get()) return false
            val binding = loadIndex().firstOrNull { it.id == currentKitId() }?.binding
            currentCoroutineContext().ensureActive()
            if (generation != currentModeThemeGeneration.get()) return false
            if (binding != null) {
                applyCurrentThemeRef(context, binding, isNightTheme)
            }
            currentCoroutineContext().ensureActive()
            if (generation != currentModeThemeGeneration.get()) return false
            ThemeConfig.applyTheme(context, isNightTheme)
            // R44：日/夜两套生效主题均为内置规范且规范不同（如日暗夜紫+夜磨砂）时随模式同步底栏；
            // 规范相同或自定义主题不写底栏（保留用户手动调整）。
            ThemeBottomBarSpecs.applyOnModeSwitchIfNeeded(isNightTheme)
            BookCover.upDefaultCover()
            return true
        } finally {
            currentModeThemeMutex.unlock()
        }
    }

    /**
     * 当前模式的「已应用主题记录」是否属于**其它套件**（纯函数，可单测）。
     *
     * 判据：当前模式记录的 dirName 命中其它套件的主题引用，且与本套件当前模式的期望不一致。
     * 只认「其它套件引用」这一种情况，避免把用户手动导入的主题误判为残留。
     */
    internal fun needsCurrentModeProjection(
        appliedDirName: String?,
        appliedName: String?,
        expectedDirName: String?,
        expectedName: String?,
        otherKitDirNames: Set<String>
    ): Boolean {
        if (appliedDirName.isNullOrBlank() && appliedName.isNullOrBlank()) return false
        val otherAppDir = !appliedDirName.isNullOrBlank() && appliedDirName in otherKitDirNames
        val otherAppName = !appliedName.isNullOrBlank() && appliedName in otherKitDirNames
        if (!otherAppDir && !otherAppName) return false
        if (!expectedDirName.isNullOrBlank() && appliedDirName == expectedDirName) return false
        if (!expectedName.isNullOrBlank() && appliedName == expectedName) return false
        return true
    }

    /**
     * 冷启动自愈入口：当前模式记录的是**其它套件**的主题（历史残留）时，补投影一次本套件。
     * 返回 true 表示发生了投影（调用方应发 RECREATE 让界面按新主题重建）。
     */
    suspend fun ensureCurrentModeTheme(context: Context): Boolean {
        val kits = loadIndex()
        val kitId = currentKitId()
        // 当前套件可能是「内置布局套件」（id 不在索引里，如 builtin_floating）⇒ 其 binding 视为空，
        // 期望主题即内置主题；此处不能直接 return，否则这类套件下的历史残留永远不会自愈。
        val kit = kits.firstOrNull { it.id == kitId }
        val binding = kit?.binding
        val isNight = AppConfig.isNightTheme
        val ref = if (isNight) binding?.nightTheme else binding?.dayTheme
        val appliedDirName = appCtx.getPrefString(
            if (isNight) PreferKey.dNThemeDirName else PreferKey.dThemeDirName
        )
        val appliedName = appCtx.getPrefString(
            if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName
        )
        val otherRefs = kits.filter { it.id != kitId }
            .flatMap { listOf(it.binding.dayTheme, it.binding.nightTheme) }
            .filterNotNull()
        val otherDirNames = otherRefs.map { it.dirName }.filter { it.isNotBlank() }.toSet() +
                otherRefs.map { it.name }.filter { it.isNotBlank() }.toSet()
        if (!needsCurrentModeProjection(
                appliedDirName, appliedName, ref?.dirName, ref?.name, otherDirNames
            )
        ) {
            return false
        }
        // 直接投影当前模式（ref 为空 ⇒ 该套件此模式沿用内置主题，同样会写空图底，
        // 从而清掉上一个图套件残留的 backgroundImage*/panelBackgroundImage*）
        currentModeThemeMutex.lock()
        try {
            applyThemeRef(context, isNight, ref)
            ThemeConfig.applyTheme(context, isNight)
        } finally {
            currentModeThemeMutex.unlock()
        }
        return true
    }

    suspend fun deleteImportedTheme(context: Context, kit: AppearanceKit): Boolean = withContext(IO) {
        if (kit.type != AppearanceKitType.IMPORTED_THEME) return@withContext false
        if (appCtx.getPrefString(PreferKey.currentAppearanceKitId, "") == kit.id) {
            throw IllegalArgumentException(context.getString(io.legado.app.R.string.theme_delete_applied_forbidden))
        }
        val kits = loadIndex()
        val target = kits.firstOrNull { it.id == kit.id } ?: return@withContext false
        deleteExclusiveComponents(target, kits.filterNot { it.id == target.id })
        saveIndex(kits.filterNot { it.id == target.id })
        true
    }

    suspend fun renameKit(kit: AppearanceKit, name: String): Boolean = withContext(IO) {
        if (kit.type != AppearanceKitType.IMPORTED_THEME) return@withContext false
        val nextName = name.trim().ifBlank { return@withContext false }
        val kits = loadIndex()
        val index = kits.indexOfFirst { it.id == kit.id }
        if (index < 0) return@withContext false
        if (kits.any { it.id != kit.id && it.name == nextName }) {
            throw IllegalArgumentException("应用主题名称已存在")
        }
        val next = kits.toMutableList()
        next[index] = next[index].copy(name = nextName, updatedAt = System.currentTimeMillis())
        saveIndex(next)
        if (appCtx.getPrefString(PreferKey.currentAppearanceKitId, "") == kit.id) {
            postEvent(EventBus.MAIN_APPEARANCE_KIT_CHANGED, true)
            postEvent(EventBus.RECREATE, "")
        }
        true
    }

    suspend fun importedKit(id: String): StoredAppearanceKit? = withContext(IO) {
        loadIndex().firstOrNull { it.id == id }
    }

    suspend fun createFromCurrent(context: Context, name: String): StoredAppearanceKit = withContext(IO) {
        val nextName = name.trim().ifBlank { appCtx.getString(io.legado.app.R.string.appearance_kit_manage) }
        val kits = loadIndex()
        if (kits.any { it.name == nextName }) {
            throw IllegalArgumentException(appCtx.getString(io.legado.app.R.string.theme_name_exists))
        }
        ThemePackageManager.ensureLocalAppliedTheme(context, false)
        ThemePackageManager.ensureLocalAppliedTheme(context, true)
        val now = System.currentTimeMillis()
        val kit = StoredAppearanceKit(
            id = "kit_${UUID.randomUUID()}",
            name = nextName,
            binding = currentBinding(context),
            importedAt = now,
            updatedAt = now
        )
        saveIndex(kits + kit)
        context.putPrefString(PreferKey.currentAppearanceKitId, kit.id)
        kit
    }

    suspend fun saveImportedKit(kit: StoredAppearanceKit, context: Context = appCtx): Boolean = withContext(IO) {
        val nextName = kit.name.trim().ifBlank { return@withContext false }
        val kits = loadIndex()
        if (kits.any { it.id != kit.id && it.name == nextName }) {
            throw IllegalArgumentException("应用主题名称已存在")
        }
        val target = kits.firstOrNull { it.id == kit.id } ?: return@withContext false
        val next = kit.copy(
            id = target.id,
            name = nextName,
            importedAt = target.importedAt,
            updatedAt = System.currentTimeMillis()
        )
        saveIndex(kits.map { if (it.id == target.id) next else it })
        if (appCtx.getPrefString(PreferKey.currentAppearanceKitId, "") == target.id) {
            applyBinding(context, next.binding)
            postEvent(EventBus.MAIN_APPEARANCE_KIT_CHANGED, true)
            postEvent(EventBus.RECREATE, "")
        }
        true
    }

    suspend fun syncCurrentThemeRef(isNight: Boolean, entry: ThemePackageManager.Entry?): Boolean {
        val ref = entry
            ?.takeIf { it.source != ThemePackageManager.Source.BUILTIN }
            ?.let { ComponentRef(it.dirName, it.packageInfo.name) }
        return updateCurrentBinding { binding ->
            binding.setTheme(isNight, ref)
        }
    }

    suspend fun syncCurrentTopBarRef(isNight: Boolean, entry: TopBarConfig.Entry?): Boolean {
        val ref = entry
            ?.takeIf { it.dirName != TopBarConfig.DEFAULT_DIR_NAME }
            ?.let { ComponentRef(it.dirName, it.config.name) }
        return updateCurrentBinding { binding ->
            binding.setTopBar(isNight, ref)
        }
    }

    suspend fun syncCurrentNavigationBarRef(isNight: Boolean, entry: NavigationBarIconConfig.Entry?): Boolean {
        val ref = entry
            ?.takeIf { it.dirName != NavigationBarIconConfig.DEFAULT_DIR_NAME }
            ?.let { ComponentRef(it.dirName, it.config.name) }
        return updateCurrentBinding { binding ->
            binding.setNavigationBar(isNight, ref)
        }
    }

    suspend fun syncCurrentCoverCollectionRef(isNight: Boolean, collection: CoverCollectionManager.Collection?): Boolean {
        val ref = collection?.let { ComponentRef(it.id, it.name) }
        return updateCurrentBinding { binding ->
            binding.setCoverCollection(isNight, ref)
        }
    }

    /** R45：外观细节选择文件夹封面集合后，同步当前套装绑定的文件夹封面引用（与封面合集对称）。 */
    suspend fun syncCurrentFolderCoverRef(isNight: Boolean, entry: FolderCoverManager.Entry?): Boolean {
        val ref = entry?.let { ComponentRef(it.cover.dirName, it.cover.name) }
        return updateCurrentBinding { binding ->
            binding.setFolderCover(isNight, ref)
        }
    }

    private suspend fun updateCurrentBinding(update: (KitBinding) -> Unit): Boolean = withContext(IO) {
        val currentId = appCtx.getPrefString(PreferKey.currentAppearanceKitId, "")
            ?.takeIf { it.isNotBlank() }
            ?: return@withContext false
        val kits = loadIndex()
        val index = kits.indexOfFirst { it.id == currentId }
        if (index < 0) return@withContext false
        val nextBinding = kits[index].binding.copy()
        update(nextBinding)
        val nextKits = kits.toMutableList()
        nextKits[index] = kits[index].copy(
            binding = nextBinding,
            updatedAt = System.currentTimeMillis()
        )
        saveIndex(nextKits)
        true
    }

    suspend fun editableOptions(isNight: Boolean): AppearanceKitEditOptions = withContext(IO) {
        AppearanceKitEditOptions(
            themes = ThemePackageManager.loadLocalOnly(isNight)
                .filter { it.source != ThemePackageManager.Source.BUILTIN }
                .map { ComponentRef(it.dirName, it.packageInfo.name) },
            topBars = listOf(ComponentRef(TopBarConfig.DEFAULT_DIR_NAME, "默认顶栏")) +
                TopBarConfig.loadLocalOnlyForKit(isNight)
                    .filter { it.dirName != TopBarConfig.DEFAULT_DIR_NAME }
                    .map { ComponentRef(it.dirName, it.config.name) },
            navigationBars = NavigationBarIconConfig.loadLocalOnlyForKit(isNight)
                .filter { it.dirName != NavigationBarIconConfig.DEFAULT_DIR_NAME }
                .map { ComponentRef(it.dirName, it.config.name) },
            coverCollections = CoverCollectionManager.loadEntries(isNight)
                .filter { it.source != CoverCollectionManager.Source.REMOTE }
                .map { ComponentRef(it.collection.id, it.collection.name) },
            folderCovers = FolderCoverManager.loadEntries(isNight)
                .map { ComponentRef(it.cover.dirName, it.cover.name) }
        )
    }

    suspend fun importPackage(file: File): ImportResult = withContext(IO) {
        val kitZip = appearanceKitZipPayload(file)
        if (kitZip != null) {
            try {
                importAppearanceKit(kitZip)
            } finally {
                if (kitZip != file) kitZip.delete()
            }
        } else {
            val result = ThemePackageManager.importPackageDetailed(file)
            val kit = createKitFromImportResult(result)
            ImportResult(
                themeCount = result.themes.size,
                navigationBarCount = result.navigationBars.size,
                coverCollectionCount = result.coverCollections.size,
                kitCount = if (kit != null) 1 else 0
            )
        }
    }

    suspend fun exportCurrent(context: Context): File = withContext(IO) {
        val packageDir = tempDir.getFile("export_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        val components = mutableListOf<KitComponent>()
        try {
            exportThemes(context, packageDir, components)
            exportTopBars(context, packageDir, components)
            exportNavigationBars(packageDir, components)
            exportCoverCollections(packageDir, components)
            exportFolderCovers(packageDir, components)
            val manifest = AppearanceKitPackage(
                id = UUID.randomUUID().toString(),
                name = "应用主题",
                version = kitVersion,
                exportedAt = System.currentTimeMillis(),
                binding = currentBinding(context),
                components = components
            )
            File(packageDir, kitManifestName).writeText(GSON.toJson(manifest))
            val zipFile = tempDir.getFile("appearance_kit_${System.currentTimeMillis()}.zip")
            if (zipFile.exists()) zipFile.delete()
            val packageFiles = packageDir.listFiles()?.toList().orEmpty()
            if (!ZipUtils.zipFiles(packageFiles, zipFile) || !zipFile.isFile || zipFile.length() <= 0L) {
                throw IllegalStateException("Export failed")
            }
            zipFile
        } finally {
            FileUtils.delete(packageDir, deleteRootDir = true)
        }
    }

    fun isAppearanceKitPackage(file: File): Boolean {
        val kitZip = appearanceKitZipPayload(file) ?: return false
        if (kitZip != file) kitZip.delete()
        return true
    }

    private suspend fun importAppearanceKit(file: File): ImportResult {
        val unzipDir = tempDir.getFile("import_${System.currentTimeMillis()}").apply {
            if (exists()) FileUtils.delete(this, deleteRootDir = true)
            mkdirs()
        }
        var result = ImportResult()
        try {
            unzipSecure(file, unzipDir)
            val manifestFile = findKitManifestFile(unzipDir)
                ?: throw IllegalArgumentException(appCtx.getString(io.legado.app.R.string.appearance_kit_manifest_missing))
            val packageRoot = manifestFile.parentFile ?: unzipDir
            val manifest = GSON.fromJsonObject<AppearanceKitPackage>(
                manifestFile.readTextLimited(maxKitManifestBytes)
            ).getOrThrow()
            val importedBinding = KitBinding()
            manifest.components.forEach { component ->
                val componentFile = resolveKitComponentFile(packageRoot, unzipDir, component.path) ?: return@forEach
                when (component.type) {
                    KitComponentType.THEME.name -> {
                        val entry = ThemePackageManager.importZip(componentFile)
                        importedBinding.setTheme(component.isNight, ComponentRef(entry.dirName, entry.packageInfo.name))
                        result = result.copy(themeCount = result.themeCount + 1)
                    }
                    KitComponentType.TOP_BAR.name -> {
                        val entry = TopBarConfig.importZip(componentFile)
                        importedBinding.setTopBar(component.isNight, ComponentRef(entry.dirName, entry.config.name))
                        result = result.copy(topBarCount = result.topBarCount + 1)
                    }
                    KitComponentType.NAVIGATION_BAR.name -> {
                        val entry = NavigationBarIconConfig.importZip(componentFile)
                        importedBinding.setNavigationBar(component.isNight, ComponentRef(entry.dirName, entry.config.name))
                        result = result.copy(navigationBarCount = result.navigationBarCount + 1)
                    }
                    KitComponentType.COVER_COLLECTION.name -> {
                        val collection = CoverCollectionManager.importZip(appCtx, componentFile, component.isNight)
                        importedBinding.setCoverCollection(component.isNight, ComponentRef(collection.id, collection.name))
                        result = result.copy(coverCollectionCount = result.coverCollectionCount + 1)
                    }
                    KitComponentType.FOLDER_COVER.name -> {
                        val entry = FolderCoverManager.importZip(componentFile, component.isNight, allowBuiltin = true)
                        importedBinding.setFolderCover(component.isNight, ComponentRef(entry.cover.dirName, entry.cover.name))
                        result = result.copy(folderCoverCount = result.folderCoverCount + 1)
                    }
                }
            }
            val finalBinding = manifest.binding.mergeImported(importedBinding)
            val kitId = manifest.id.ifBlank { "kit_${manifest.name.normalizeFileName()}_${System.currentTimeMillis()}" }
            saveOrReplaceKit(
                StoredAppearanceKit(
                    id = kitId,
                    name = manifest.name.ifBlank { "应用主题" },
                    previewPath = manifest.previewPath,
                    binding = finalBinding,
                    importedAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            // R47：套件导入/升级后把 binding 文件夹封面引用种子到该套件配置（仅当该套件尚无配置记录）
            FolderCoverManager.ensureKitConfigFromBinding(
                kitId = kitId,
                dayDir = finalBinding.dayFolderCover?.dirName,
                nightDir = finalBinding.nightFolderCover?.dirName
            )
            result = result.copy(kitCount = result.kitCount + 1)
            return result
        } finally {
            FileUtils.delete(unzipDir, deleteRootDir = true)
        }
    }

    private fun appearanceKitZipPayload(file: File): File? {
        if (hasKitManifest(file)) return file
        val payload = RedAssetPackage.zipPayload(file, tempDir) ?: return null
        if (hasKitManifest(payload)) return payload
        payload.delete()
        return null
    }

    private fun hasKitManifest(file: File): Boolean {
        return runCatching {
            ZipFile(file).use { zip -> zip.findKitManifestEntry() != null }
        }.getOrDefault(false)
    }

    private fun ZipFile.findKitManifestEntry(): ZipEntry? {
        return entries().asSequence().firstOrNull { entry ->
            !entry.isDirectory && entry.name.isKitManifestPath()
        }
    }

    private fun String.isKitManifestPath(): Boolean {
        val normalized = replace('\\', '/').trim('/')
        return normalized == kitManifestName || normalized.endsWith("/$kitManifestName")
    }

    private fun findKitManifestFile(root: File): File? {
        return root.walkTopDown().firstOrNull { it.isFile && it.name == kitManifestName }
    }

    private fun resolveKitComponentFile(packageRoot: File, unzipRoot: File, path: String): File? {
        val normalized = path.replace('\\', '/').trim('/').takeIf { it.isNotBlank() } ?: return null
        if (File(normalized).isAbsolute) return null
        return listOf(
            File(packageRoot, normalized),
            File(unzipRoot, normalized)
        ).firstOrNull { it.isFile && it.isSameOrSubFileOf(unzipRoot) }
    }

    private suspend fun applyBinding(
        context: Context,
        binding: KitBinding,
        kitId: String = appCtx.getPrefString(PreferKey.currentAppearanceKitId).orEmpty()
    ) {
        val currentNight = AppConfig.isNightTheme
        // R40.1：空白 preset 表示「不改用户布局」（与清单语义一致）；显式 preset 才应用布局预设
        kitPresetForApply(binding.preset)?.let {
            MainLayoutPresetConfig.apply(context, it, notify = false)
        }
        // Apply only the active mode. The other mode remains an independent
        // theme reference and is projected when day/night mode switches.
        applyCurrentThemeRef(context, binding, currentNight)
        // 另一模式的套件主题一并投影（`switchNightMode=false`，只写该模式偏好、不切换当前显示）：
        // 否则下次切日夜或冷启动会沿用上一套件的主题/图底——
        // 5.6 实测缺陷：日间切回「暗夜紫」后，夜间记录仍是「流光幻境」⇒ 夜间底图残留。
        applyThemeRef(context, !currentNight, if (currentNight) binding.dayTheme else binding.nightTheme)
        applyTopBarRef(false, binding.dayTopBar)
        applyTopBarRef(true, binding.nightTopBar)
        applyNavigationRef(false, binding.dayNavigationBar)
        applyNavigationRef(true, binding.nightNavigationBar)
        CoverCollectionManager.setSelected(false, binding.dayCoverCollection?.dirName)
        CoverCollectionManager.setSelected(true, binding.nightCoverCollection?.dirName)
        // R47：按套件绑定文件夹封面（不再覆盖全局 folderCoverDay/Night）；套件无配置时以 binding 引用一次性种子
        FolderCoverManager.ensureKitConfigFromBinding(
            kitId = kitId,
            dayDir = binding.dayFolderCover?.dirName,
            nightDir = binding.nightFolderCover?.dirName
        )
        if (AppConfig.isNightTheme != currentNight) {
            AppConfig.isNightTheme = currentNight
        }
        NavigationBarIconConfig.applyCurrentBottomConfig(currentNight)
        // R44：最后落盘五套内置主题底栏规范（覆盖 preset/导航包写入的 layout/effect/showLabels）
        val currentThemeName = context.getPrefString(
            if (currentNight) PreferKey.dNThemeName else PreferKey.dThemeName
        )
        ThemeBottomBarSpecs.apply(context, currentThemeName)
        ThemeConfig.applyTheme(context)
        BookCover.upDefaultCover()
    }

    private suspend fun applyThemeRef(context: Context, isNight: Boolean, ref: ComponentRef?) {
        val entry = ref?.let { findThemeEntry(isNight, it) } ?: ThemePackageManager.builtinEntryForKit(isNight)
        ThemePackageManager.apply(context, entry, switchNightMode = false, notify = false)
    }

    private suspend fun applyCurrentThemeRef(context: Context, binding: KitBinding, isNight: Boolean) {
        applyThemeRef(context, isNight, if (isNight) binding.nightTheme else binding.dayTheme)
    }

    private suspend fun applyTopBarRef(isNight: Boolean, ref: ComponentRef?) {
        val entry = when (ref?.dirName) {
            TopBarConfig.DEFAULT_DIR_NAME -> TopBarConfig.defaultEntryForKit(appCtx, isNight)
            else -> ref?.let { findTopBarEntry(isNight, it) }
        }
        // 缺省顶栏样式由 MainLayoutPresetConfig.apply 写入的 defaultTopBarStyle 决定，
        // apply() 仅持久化 dirName(=DEFAULT)，故无需按 preset 区分 fallback entry。
        TopBarConfig.apply(entry ?: TopBarConfig.defaultEntryForKit(appCtx, isNight))
    }

    private suspend fun applyNavigationRef(isNight: Boolean, ref: ComponentRef?) {
        val entry = ref?.let { findNavigationEntry(isNight, it) }
        if (entry != null) {
            NavigationBarIconConfig.select(entry)
        } else {
            NavigationBarIconConfig.select(NavigationBarIconConfig.standardEntryForKit(isNight))
        }
    }

    private suspend fun findThemeEntry(isNight: Boolean, ref: ComponentRef): ThemePackageManager.Entry? {
        val entries = ThemePackageManager.loadLocalOnly(isNight)
        if (ref.dirName.isNotBlank()) {
            entries.firstOrNull { it.dirName == ref.dirName }?.let { return it }
        }
        return entries.firstOrNull { it.packageInfo.name == ref.name }
    }

    private suspend fun findTopBarEntry(isNight: Boolean, ref: ComponentRef): TopBarConfig.Entry? {
        return TopBarConfig.loadLocalOnlyForKit(isNight).firstOrNull {
            it.dirName == ref.dirName || it.config.name == ref.name
        }
    }

    private suspend fun findNavigationEntry(isNight: Boolean, ref: ComponentRef): NavigationBarIconConfig.Entry? {
        return NavigationBarIconConfig.loadLocalOnlyForKit(isNight).firstOrNull {
            it.dirName == ref.dirName || it.config.name == ref.name
        }
    }

    private fun createKitFromImportResult(result: ThemePackageManager.ThemeImportResult): StoredAppearanceKit? {
        if (result.themes.isEmpty()) return null
        val name = result.sourceName.ifBlank {
            result.themes.first().packageInfo.name.ifBlank { "应用主题" }
        }
        val binding = KitBinding()
        result.themes.forEach {
            binding.setTheme(it.packageInfo.isNightTheme, ComponentRef(it.dirName, it.packageInfo.name))
        }
        result.navigationBars.forEach {
            binding.setNavigationBar(it.config.isNightMode, ComponentRef(it.dirName, it.config.name))
        }
        if (binding.dayNavigationBar == null) {
            result.navigationBars.firstOrNull { it.config.isNightMode }?.let { source ->
                NavigationBarIconConfig.copyEntryForMode(source, false)?.let {
                    binding.setNavigationBar(false, ComponentRef(it.dirName, it.config.name))
                }
            }
        }
        if (binding.nightNavigationBar == null) {
            result.navigationBars.firstOrNull { !it.config.isNightMode }?.let { source ->
                NavigationBarIconConfig.copyEntryForMode(source, true)?.let {
                    binding.setNavigationBar(true, ComponentRef(it.dirName, it.config.name))
                }
            }
        }
        result.coverCollections.forEach {
            binding.setCoverCollection(it.isNight, ComponentRef(it.id, it.name))
        }
        return saveOrReplaceKit(
            StoredAppearanceKit(
                id = "theme_${name.normalizeFileName()}",
                name = name,
                binding = binding,
                importedAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun migrateLegacyThemeKits() {
        if (loadIndex().isNotEmpty()) return
        val day = ThemePackageManager.loadLocalOnly(false)
            .filter { it.source != ThemePackageManager.Source.BUILTIN }
        val night = ThemePackageManager.loadLocalOnly(true)
            .filter { it.source != ThemePackageManager.Source.BUILTIN }
        val kits = (day + night).groupBy { it.packageInfo.name }.map { (name, entries) ->
            val binding = KitBinding()
            entries.forEach {
                binding.setTheme(it.packageInfo.isNightTheme, ComponentRef(it.dirName, it.packageInfo.name))
            }
            StoredAppearanceKit(
                id = "theme_${name.normalizeFileName()}",
                name = name,
                binding = binding,
                importedAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
        }
        if (kits.isNotEmpty()) saveIndex(kits)
    }

    private suspend fun currentBinding(context: Context): KitBinding {
        return KitBinding(
            preset = MainLayoutPresetConfig.currentPreset(),
            dayTheme = currentThemeRef(context, false),
            nightTheme = currentThemeRef(context, true),
            dayTopBar = currentTopBarRef(context, false),
            nightTopBar = currentTopBarRef(context, true),
            dayNavigationBar = currentNavigationRef(false),
            nightNavigationBar = currentNavigationRef(true),
            dayCoverCollection = currentCoverRef(false),
            nightCoverCollection = currentCoverRef(true),
            dayFolderCover = currentFolderCoverRef(false),
            nightFolderCover = currentFolderCoverRef(true)
        )
    }

    private fun currentThemeRef(context: Context, isNight: Boolean): ComponentRef? {
        val name = context.getPrefString(if (isNight) PreferKey.dNThemeName else PreferKey.dThemeName).orEmpty()
        if (name.isBlank() || ThemePackageManager.isBuiltinThemeForKit(isNight, name)) return null
        val dirName = context.getPrefString(
            if (isNight) PreferKey.dNThemeDirName else PreferKey.dThemeDirName
        ).orEmpty().ifBlank { name.normalizeFileName() }
        return ComponentRef(dirName, name)
    }

    private fun currentTopBarRef(context: Context, isNight: Boolean): ComponentRef? {
        val entry = TopBarConfig.currentEntry(context, isNight)
        if (entry.dirName == TopBarConfig.DEFAULT_DIR_NAME) return null
        return ComponentRef(entry.dirName, entry.config.name)
    }

    private fun currentNavigationRef(isNight: Boolean): ComponentRef? {
        val entry = NavigationBarIconConfig.currentEntry(isNight)
        if (entry.dirName == NavigationBarIconConfig.DEFAULT_DIR_NAME) return null
        return ComponentRef(entry.dirName, entry.config.name)
    }

    private suspend fun currentCoverRef(isNight: Boolean): ComponentRef? {
        val entry = CoverCollectionManager.selectedEntry(isNight) ?: return null
        return ComponentRef(entry.collection.id, entry.collection.name)
    }

    /** R42：当前模式主题文件夹封面引用（未选中返回 null，导出套件时据此携带 FOLDER_COVER 组件）。 */
    private suspend fun currentFolderCoverRef(isNight: Boolean): ComponentRef? {
        val entry = FolderCoverManager.selectedEntry(isNight) ?: return null
        return ComponentRef(entry.cover.dirName, entry.cover.name)
    }

    private suspend fun deleteExclusiveComponents(target: StoredAppearanceKit, others: List<StoredAppearanceKit>) {
        val usedThemeRefs = others.flatMap { listOfNotNull(it.binding.dayTheme, it.binding.nightTheme) }.map { it.key() }.toSet()
        val usedTopRefs = others.flatMap { listOfNotNull(it.binding.dayTopBar, it.binding.nightTopBar) }.map { it.key() }.toSet()
        val usedNavRefs = others.flatMap { listOfNotNull(it.binding.dayNavigationBar, it.binding.nightNavigationBar) }.map { it.key() }.toSet()
        val usedCoverRefs = others.flatMap { listOfNotNull(it.binding.dayCoverCollection, it.binding.nightCoverCollection) }.map { it.key() }.toSet()
        val usedFolderCoverRefs = others.flatMap { listOfNotNull(it.binding.dayFolderCover, it.binding.nightFolderCover) }.map { it.key() }.toSet()

        listOf(false to target.binding.dayTheme, true to target.binding.nightTheme).forEach { (isNight, ref) ->
            if (ref != null && ref.key() !in usedThemeRefs) {
                findThemeEntry(isNight, ref)?.let { ThemePackageManager.deleteLocal(it) }
            }
        }
        listOf(false to target.binding.dayTopBar, true to target.binding.nightTopBar).forEach { (isNight, ref) ->
            if (ref != null && ref.key() !in usedTopRefs) {
                findTopBarEntry(isNight, ref)?.let { TopBarConfig.deleteLocal(it) }
            }
        }
        listOf(false to target.binding.dayNavigationBar, true to target.binding.nightNavigationBar).forEach { (isNight, ref) ->
            if (ref != null && ref.key() !in usedNavRefs) {
                findNavigationEntry(isNight, ref)?.let { NavigationBarIconConfig.deleteLocal(it) }
            }
        }
        listOf(false to target.binding.dayCoverCollection, true to target.binding.nightCoverCollection).forEach { (isNight, ref) ->
            if (ref != null && ref.key() !in usedCoverRefs) {
                CoverCollectionManager.localEntryForKit(isNight, ref.dirName, ref.name)
                    ?.let { CoverCollectionManager.deleteLocal(it) }
            }
        }
        listOf(false to target.binding.dayFolderCover, true to target.binding.nightFolderCover).forEach { (isNight, ref) ->
            if (ref != null && ref.key() !in usedFolderCoverRefs) {
                FolderCoverManager.localEntryForKit(isNight, ref.dirName, ref.name)
                    ?.let { FolderCoverManager.deleteLocal(it) }
            }
        }
    }

    private fun loadIndex(): List<StoredAppearanceKit> {
        val text = indexFile.readTextAfterAtomicRecovery() ?: return emptyList()
        return GSON.fromJsonArray<StoredAppearanceKit>(text).getOrDefault(emptyList())
    }

    private fun saveIndex(kits: List<StoredAppearanceKit>) {
        indexFile.parentFile?.mkdirs()
        indexFile.writeTextAtomically(GSON.toJson(kits.sortedBy { it.name }))
    }

    private fun saveOrReplaceKit(kit: StoredAppearanceKit): StoredAppearanceKit {
        val list = loadIndex().filterNot { it.id == kit.id || it.name == kit.name } + kit
        saveIndex(list)
        return kit
    }

    private fun unzipSecure(zipFile: File, targetDir: File) {
        SafeZipExtractor.extract(zipFile, targetDir, kitZipLimits)
    }

    private suspend fun exportThemes(
        context: Context,
        packageDir: File,
        components: MutableList<KitComponent>
    ) {
        listOf(false, true).forEach { isNight ->
            val entry = ThemePackageManager.ensureLocalAppliedTheme(context, isNight)
            if (entry.source == ThemePackageManager.Source.BUILTIN) return@forEach
            val zip = ThemePackageManager.exportZip(entry)
            val targetName = "theme_${if (isNight) "night" else "day"}.zip"
            zip.copyTo(File(packageDir, targetName), overwrite = true)
            components += KitComponent(KitComponentType.THEME.name, isNight, targetName)
        }
    }

    private suspend fun exportTopBars(
        context: Context,
        packageDir: File,
        components: MutableList<KitComponent>
    ) {
        listOf(false, true).forEach { isNight ->
            val entry = TopBarConfig.currentEntry(context, isNight)
            if (entry.dirName == TopBarConfig.DEFAULT_DIR_NAME) return@forEach
            val targetName = "top_bar_${if (isNight) "night" else "day"}.zip"
            TopBarConfig.exportZip(entry).copyTo(File(packageDir, targetName), overwrite = true)
            components += KitComponent(KitComponentType.TOP_BAR.name, isNight, targetName)
        }
    }

    private suspend fun exportNavigationBars(
        packageDir: File,
        components: MutableList<KitComponent>
    ) {
        listOf(false, true).forEach { isNight ->
            val entry = NavigationBarIconConfig.currentEntry(isNight)
            if (entry.dirName == NavigationBarIconConfig.DEFAULT_DIR_NAME) return@forEach
            val targetName = "navigation_bar_${if (isNight) "night" else "day"}.zip"
            NavigationBarIconConfig.exportZip(entry).copyTo(File(packageDir, targetName), overwrite = true)
            components += KitComponent(KitComponentType.NAVIGATION_BAR.name, isNight, targetName)
        }
    }

    private suspend fun exportCoverCollections(
        packageDir: File,
        components: MutableList<KitComponent>
    ) {
        listOf(false, true).forEach { isNight ->
            val entry = CoverCollectionManager.selectedEntry(isNight) ?: return@forEach
            val targetName = "cover_collection_${if (isNight) "night" else "day"}.zip"
            CoverCollectionManager.exportZip(entry).copyTo(File(packageDir, targetName), overwrite = true)
            components += KitComponent(KitComponentType.COVER_COLLECTION.name, isNight, targetName)
        }
    }

    private suspend fun exportFolderCovers(
        packageDir: File,
        components: MutableList<KitComponent>
    ) {
        // R47：导出套件当前生效配置的文件夹封面引用；内置合集由应用自带不打包（引用 dirName 即可跨端命中）
        val kitId = currentKitId().ifBlank { KIT_DEFAULT_THEME }
        listOf(false, true).forEach { isNight ->
            val cover = FolderCoverManager.effectiveConfig(isNight, kitId).cover ?: return@forEach
            if (cover.builtin) return@forEach
            val entry = FolderCoverManager.entryFor(cover)
            val targetName = "folder_cover_${if (isNight) "night" else "day"}.zip"
            FolderCoverManager.exportZip(entry).copyTo(File(packageDir, targetName), overwrite = true)
            components += KitComponent(KitComponentType.FOLDER_COVER.name, isNight, targetName)
        }
    }
}

data class ImportResult(
    val themeCount: Int = 0,
    val topBarCount: Int = 0,
    val navigationBarCount: Int = 0,
    val coverCollectionCount: Int = 0,
    val folderCoverCount: Int = 0,
    val kitCount: Int = 0
) {
    val total: Int
        get() = themeCount + topBarCount + navigationBarCount + coverCollectionCount + folderCoverCount + kitCount
}

@Keep
private data class AppearanceKitPackage(
    val id: String = "",
    val name: String = "",
    val version: Int = 0,
    val exportedAt: Long = 0L,
    val previewPath: String? = null,
    val binding: KitBinding = KitBinding(),
    val components: List<KitComponent> = emptyList()
)

@Keep
private data class KitComponent(
    val type: String = "",
    val isNight: Boolean = false,
    val path: String = ""
)

private enum class KitComponentType {
    THEME,
    TOP_BAR,
    NAVIGATION_BAR,
    COVER_COLLECTION,
    /** R42：主题级文件夹封面（书架/发现/订阅文件夹卡片）。 */
    FOLDER_COVER
}

data class AppearanceKit(
    val id: String,
    val name: String,
    val summary: String,
    val type: AppearanceKitType,
    val binding: KitBinding? = null,
    val previewPath: String? = null
)

enum class AppearanceKitType {
    BUILTIN,
    IMPORTED_THEME
}

@Keep
data class StoredAppearanceKit(
    val id: String = "",
    val name: String = "",
    val previewPath: String? = null,
    val binding: KitBinding = KitBinding(),
    val importedAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    fun toAppearanceKit(): AppearanceKit {
        val parts = listOfNotNull(
            binding.dayTheme?.let { "日间主题" },
            binding.nightTheme?.let { "夜间主题" },
            if (binding.dayNavigationBar != null || binding.nightNavigationBar != null ||
                ThemeBottomBarSpecs.specOf(binding.dayTheme?.name ?: binding.nightTheme?.name) != null
            ) "底栏" else null,
            binding.dayTopBar?.let { "顶栏" } ?: binding.nightTopBar?.let { "顶栏" },
            binding.dayCoverCollection?.let { "封面" } ?: binding.nightCoverCollection?.let { "封面" },
            binding.dayFolderCover?.let { "文件夹" } ?: binding.nightFolderCover?.let { "文件夹" }
        ).distinct()
        return AppearanceKit(
            id = id,
            name = name,
            summary = if (parts.isEmpty()) "应用后缺失组件将恢复默认" else parts.joinToString(" / "),
            type = AppearanceKitType.IMPORTED_THEME,
            binding = binding,
            previewPath = previewPath
        )
    }
}

@Keep
data class KitBinding(
    var preset: String? = null,
    var dayTheme: ComponentRef? = null,
    var nightTheme: ComponentRef? = null,
    var dayTopBar: ComponentRef? = null,
    var nightTopBar: ComponentRef? = null,
    var dayNavigationBar: ComponentRef? = null,
    var nightNavigationBar: ComponentRef? = null,
    var dayCoverCollection: ComponentRef? = null,
    var nightCoverCollection: ComponentRef? = null,
    var dayFolderCover: ComponentRef? = null,
    var nightFolderCover: ComponentRef? = null
    // 🔴 已移除 `floatingBottomBarHideSearch`（底栏悬浮搜索按钮删除，2026-09-27）。
    // 旧主题包/旧索引中的该字段由 Gson 静默忽略（未知字段不报错）。
) {
    fun mergeImported(imported: KitBinding): KitBinding {
        return copy(
            dayTheme = imported.dayTheme ?: dayTheme,
            nightTheme = imported.nightTheme ?: nightTheme,
            dayTopBar = imported.dayTopBar ?: dayTopBar,
            nightTopBar = imported.nightTopBar ?: nightTopBar,
            dayNavigationBar = imported.dayNavigationBar ?: dayNavigationBar,
            nightNavigationBar = imported.nightNavigationBar ?: nightNavigationBar,
            dayCoverCollection = imported.dayCoverCollection ?: dayCoverCollection,
            nightCoverCollection = imported.nightCoverCollection ?: nightCoverCollection,
            dayFolderCover = imported.dayFolderCover ?: dayFolderCover,
            nightFolderCover = imported.nightFolderCover ?: nightFolderCover
        )
    }

    fun setTheme(isNight: Boolean, ref: ComponentRef?) {
        if (isNight) {
            nightTheme = ref
        } else {
            dayTheme = ref
        }
    }

    fun setTopBar(isNight: Boolean, ref: ComponentRef?) {
        if (isNight) {
            nightTopBar = ref
        } else {
            dayTopBar = ref
        }
    }

    fun setNavigationBar(isNight: Boolean, ref: ComponentRef?) {
        if (isNight) {
            nightNavigationBar = ref
        } else {
            dayNavigationBar = ref
        }
    }

    fun setCoverCollection(isNight: Boolean, ref: ComponentRef?) {
        if (isNight) {
            nightCoverCollection = ref
        } else {
            dayCoverCollection = ref
        }
    }

    fun setFolderCover(isNight: Boolean, ref: ComponentRef?) {
        if (isNight) {
            nightFolderCover = ref
        } else {
            dayFolderCover = ref
        }
    }
}

@Keep
data class AppearanceKitEditOptions(
    val themes: List<ComponentRef> = emptyList(),
    val topBars: List<ComponentRef> = emptyList(),
    val navigationBars: List<ComponentRef> = emptyList(),
    val coverCollections: List<ComponentRef> = emptyList(),
    val folderCovers: List<ComponentRef> = emptyList()
)

@Keep
data class ComponentRef(
    val dirName: String = "",
    val name: String = ""
) {
    fun key(): String = dirName.ifBlank { name }
}
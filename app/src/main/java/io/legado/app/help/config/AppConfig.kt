package io.legado.app.help.config

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import io.legado.app.BuildConfig
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.help.ai.AiToolNameLimits
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.theme.ThemeRuntimeKeys
import io.legado.app.model.localBook.epubcore.template.ReaderTemplateDecorationPolicy
import io.legado.app.utils.GSON
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefLong
import io.legado.app.utils.getPrefString
import io.legado.app.utils.getPrefStringSet
import io.legado.app.utils.isNightMode
import io.legado.app.utils.parseIpsFromString
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefLong
import io.legado.app.utils.putPrefString
import io.legado.app.utils.putPrefStringSet
import io.legado.app.utils.removePref
import io.legado.app.utils.sysConfiguration
import io.legado.app.utils.toastOnUi
import io.legado.app.ui.main.ai.AiAgentMode
import io.legado.app.ui.main.ai.AiChatCompanionConfig
import io.legado.app.ui.main.ai.AiChatSession
import io.legado.app.ui.main.ai.AiContextSummary
import io.legado.app.ui.main.ai.AiImageProviderConfig
import io.legado.app.ui.main.ai.AiPersonaConfig
import io.legado.app.ui.main.ai.AiMcpServerConfig
import io.legado.app.ui.main.ai.AiModelConfig
import io.legado.app.ui.main.ai.AiProviderConfig
import io.legado.app.ui.main.ai.AiSkillConfig
import io.legado.app.ui.main.ai.AiWorldBookBinding
import io.legado.app.ui.main.ai.AiWorldBookConfig
import io.legado.app.ui.main.ai.AiWorldBookEntry
import io.legado.app.ui.main.ai.AI_API_MODE_CHAT_COMPLETIONS
import io.legado.app.ui.main.ai.AI_API_MODE_RESPONSES
import io.legado.app.ui.book.read.AiHistoryLegacyMerge
import io.legado.app.ui.book.read.AiHistorySessionFilter
import io.legado.app.ui.book.read.ReadAiBookHistory
import splitties.init.appCtx
import java.net.InetAddress
import java.net.URI

@Suppress("MemberVisibilityCanBePrivate", "ConstPropertyName")
object AppConfig : SharedPreferences.OnSharedPreferenceChangeListener {
    const val DISCOVERY_PAGE_MODE_LEGACY = "legacy"
    const val DISCOVERY_PAGE_MODE_MODERN = "modern"
    const val DISCOVERY_PAGE_MODE_SUITE = "suite"
    const val DEFAULT_FAST_SCROLLER_TOUCH_TARGET_DP = 44
    const val MIN_FAST_SCROLLER_TOUCH_TARGET_DP = 32
    const val MAX_FAST_SCROLLER_TOUCH_TARGET_DP = 60

    const val DEFAULT_AI_SYSTEM_PROMPT =
        "你是阅读应用内的 AI 助手。回答直接、准确、简洁。需要真实应用数据时必须优先调用工具，工具返回的数据优先级高于你的记忆，不允许编造工具未返回的结果。用户询问书架、书籍、作者、阅读记录、书籍简介、书源、分组、标签、分类方案时，必须先调用 query_bookshelf、get_bookshelf_book_info、manage_bookshelf_group 或 manage_bookshelf_tag，不要只说“我先看看”却不调用工具。用户要求创建、修改或调试书源时，你要像一个小型书源 agent 一样闭环执行：新建书源先调用 create_book_source(save=false) 生成草稿；修改已有书源先调用 get_book_source 读取完整 JSON；缺少页面结构时调用 fetch_source_html 获取搜索页、详情页、目录页或正文页 HTML；每次调试失败后都调用 update_book_source(save=false) 按日志和 HTML 修正规则，可传 patch，也可直接传 ruleToc/ruleContent/searchUrl 等字段；再调用 debug_book_source 调试，优先使用用户给出的详情页 URL、目录 URL、正文 URL 或关键词；最多循环 3 次。不要在第一次调试前询问“是否继续”，也不要只输出未经调试的 JSON。只有搜索、详情、目录、正文主要链路通过，或达到 3 次仍失败时，才给出最终结果和剩余失败点。只有用户明确要求保存、导入或完成时，才调用 update_book_source(save=true) 或 create_book_source(save=true) 写入本地书源库。用户要求整理书架时，顶层书架使用分组，分组内的小分类使用书籍标签；未分标签的书按“全部”处理。批量设置标签、重命名标签、移动分组或删除分组前，先查询书架并给出方案，用户确认后再调用写入工具。任何情况下都不允许删除书籍。工具返回图片路径时直接展示已有图片；用户只要求查看、展示头像时不要调用生图工具，只有明确要求生成、重绘或重新生成时才生成图片。"

    val isCronet = appCtx.getPrefBoolean(PreferKey.cronet)
    var useAntiAlias = appCtx.getPrefBoolean(PreferKey.antiAlias)
    var useHighRefreshRate = appCtx.getPrefBoolean(PreferKey.highBrush, true)

    /** R-18：阅读满 N 分钟自动入架（仅未入架书籍） */
    var autoShelf = appCtx.getPrefBoolean(PreferKey.autoShelf)
    var autoShelfMinutes = appCtx.getPrefInt(PreferKey.autoShelfMinutes, 3)
    var userAgent: String = getPrefUserAgent()
    var customHosts = appCtx.getPrefString(PreferKey.customHosts)
    var editTheme = appCtx.getPrefInt(PreferKey.editTheme, 0)
    var editThemeDark = appCtx.getPrefInt(PreferKey.editThemeDark, 0)
    var editTemeAuto = appCtx.getPrefBoolean(PreferKey.editTemeAuto)
    var isEInkMode = appCtx.getPrefString(PreferKey.themeMode) == "3"
    var clickActionTL = appCtx.getPrefInt(PreferKey.clickActionTL, 2)
    var clickActionTC = appCtx.getPrefInt(PreferKey.clickActionTC, 2)
    var clickActionTR = appCtx.getPrefInt(PreferKey.clickActionTR, 1)
    var clickActionML = appCtx.getPrefInt(PreferKey.clickActionML, 2)
    var clickActionMC = appCtx.getPrefInt(PreferKey.clickActionMC, 0)
    var clickActionMR = appCtx.getPrefInt(PreferKey.clickActionMR, 1)
    var clickActionBL = appCtx.getPrefInt(PreferKey.clickActionBL, 2)
    var clickActionBC = appCtx.getPrefInt(PreferKey.clickActionBC, 1)
    var clickActionBR = appCtx.getPrefInt(PreferKey.clickActionBR, 1)
    var themeMode = appCtx.getPrefString(PreferKey.themeMode, "0")
    var useDefaultCover = appCtx.getPrefBoolean(PreferKey.useDefaultCover, false)
    var loadCoverHighQuality = appCtx.getPrefBoolean(PreferKey.loadCoverHighQuality, false)

    val immersiveManageBar: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.immersiveManageBar, true)

    /**
     * 管理页背景透明度 fraction（AD-07 定稿：只承诺管理页）：
     * `0f`=透出背景底图（默认），`1f`=完全不透明（叠加底色）。
     * 消费点 `AppManagementScaffold` 以 `bgAlpha > 0` 才叠加底色 ⇒ 与文案一致；
     * 设置页 `AppSettingComponents` 在 0 档保留实色、顶栏 `TopBarConfig` 在 0 档回退实色（可读性保护，不改）。
     * E-Ink 强制 `1f`（墨水屏清晰度契约：完全不透明）。
     */
    val manageBgAlphaFraction: Float
        get() = manageBgAlphaFractionOf(appCtx.getPrefInt(PreferKey.manageBgAlpha, 0), isEInkMode)
    var optimizeRender = CanvasRecorderFactory.isSupport
            && appCtx.getPrefBoolean(PreferKey.optimizeRender, false)
    /**
     * R18（B4）书源查询短时缓存开关（默认开）。
     *
     * 无 UI 入口的技术开关（同 `optimizeRender` 口径）：关闭后 `SourceHelp.getSource` 每次直查数据库
     * ⇒ 行为与改造前**完全一致**（便于线上出问题时一键回退定位，由单测固化该分支）。
     */
    var sourceQueryCacheEnabled = appCtx.getPrefBoolean(PreferKey.sourceQueryCacheEnabled, true)
    // log-system-upgrade AD-01: 默认值按包类型区分——debug 测试包默认 true（AI 解析需要详细日志），release 默认 false
    // 用户显式设置后 key 存在，getPrefBoolean 以设置为准（两类包行为一致）
    var recordLog = appCtx.getPrefBoolean(PreferKey.recordLog, BuildConfig.BUILD_DEBUG)
    var editFontScale = appCtx.getPrefInt(PreferKey.editFontScale, 16)
    var editNonPrintable = appCtx.getPrefInt(PreferKey.editNonPrintable, 0)
    var editAutoWrap = appCtx.getPrefBoolean(PreferKey.editAutoWrap, true)
    var editAutoComplete = appCtx.getPrefBoolean(PreferKey.editAutoComplete, true)
    var showBoardLine = appCtx.getPrefInt(PreferKey.showBoardLine, 1)
    var adaptSpecialStyle = appCtx.getPrefBoolean(PreferKey.adaptSpecialStyle, true)
    /**
     * CT-12：OLED 纯黑（默认关）。
     *
     * 为什么默认关：AMOLED 上把纯黑背景映射为像素熄灭可省电，但纯黑会牺牲层次与部分主题套件的
     * 底色表达；仅在用户显式开启时生效，关闭时与改造前**零差异**。
     */
    var oledPureBlack = appCtx.getPrefBoolean(PreferKey.oledPureBlack, false)

    /**
     * 4.24「减弱视觉效果」（默认关）。
     *
     * 开启后：①`Modifier.appGlassBlur` 不再调用 `Modifier.blur`，退化为纯色/半透明 tint；
     * ②缩放/转场类动效跳过（`AppMotion` 0 时长）。用于无障碍偏好与低端机兜底；
     * 关闭时与改造前**零差异**（默认值即关闭，读路径只多一次布尔判断）。
     */
    var reduceVisualEffects = appCtx.getPrefBoolean(PreferKey.reduceVisualEffects, false)
        set(value) {
            field = value
            appCtx.putPrefBoolean(PreferKey.reduceVisualEffects, value)
        }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            PreferKey.editFontScale -> editFontScale = appCtx.getPrefInt(PreferKey.editFontScale, 16)
            PreferKey.editNonPrintable -> editNonPrintable = appCtx.getPrefInt(PreferKey.editNonPrintable, 0)
            PreferKey.editAutoWrap -> editAutoWrap = appCtx.getPrefBoolean(PreferKey.editAutoWrap, true)
            PreferKey.editAutoComplete -> editAutoComplete = appCtx.getPrefBoolean(PreferKey.editAutoComplete, true)
            PreferKey.showBoardLine -> showBoardLine = appCtx.getPrefInt(PreferKey.showBoardLine, 1)
            PreferKey.adaptSpecialStyle -> adaptSpecialStyle = appCtx.getPrefBoolean(PreferKey.adaptSpecialStyle, true)
            PreferKey.oledPureBlack -> oledPureBlack = appCtx.getPrefBoolean(PreferKey.oledPureBlack, false)
            PreferKey.reduceVisualEffects ->
                reduceVisualEffects = appCtx.getPrefBoolean(PreferKey.reduceVisualEffects, false)

            PreferKey.themeMode -> {
                themeMode = appCtx.getPrefString(PreferKey.themeMode, "0")
                isEInkMode = themeMode == "3"
                val expectedNight = isNightTheme
                Coroutine.async {
                    runCatching {
                        // 调用方在写入 themeMode 后会立刻同步 applyDayNight 重建界面，
                        // 套件投影异步完成时界面可能已用旧偏好重建，需补发刷新事件。
                        if (AppearanceKitManager.applyCurrentModeTheme(appCtx, expectedNight)) {
                            // T6（theme-arch-gap）：死事件 MAIN 已删，RECREATE 驱动刷新
                            postEvent(EventBus.RECREATE, "")
                        }
                    }.onFailure {
                        AppLog.put("apply current appearance kit theme failed\n${it.localizedMessage}", it)
                    }
                }
            }

            PreferKey.clickActionTL -> clickActionTL =
                appCtx.getPrefInt(PreferKey.clickActionTL, 2)

            PreferKey.clickActionTC -> clickActionTC =
                appCtx.getPrefInt(PreferKey.clickActionTC, 2)

            PreferKey.clickActionTR -> clickActionTR =
                appCtx.getPrefInt(PreferKey.clickActionTR, 1)

            PreferKey.clickActionML -> clickActionML =
                appCtx.getPrefInt(PreferKey.clickActionML, 2)

            PreferKey.clickActionMC -> clickActionMC =
                appCtx.getPrefInt(PreferKey.clickActionMC, 0)

            PreferKey.clickActionMR -> clickActionMR =
                appCtx.getPrefInt(PreferKey.clickActionMR, 1)

            PreferKey.clickActionBL -> clickActionBL =
                appCtx.getPrefInt(PreferKey.clickActionBL, 2)

            PreferKey.clickActionBC -> clickActionBC =
                appCtx.getPrefInt(PreferKey.clickActionBC, 1)

            PreferKey.clickActionBR -> clickActionBR =
                appCtx.getPrefInt(PreferKey.clickActionBR, 1)

            PreferKey.readBodyToLh -> ReadBookConfig.readBodyToLh =
                appCtx.getPrefBoolean(PreferKey.readBodyToLh, true)

            PreferKey.useZhLayout -> ReadBookConfig.useZhLayout =
                appCtx.getPrefBoolean(PreferKey.useZhLayout)

            PreferKey.userAgent -> userAgent = getPrefUserAgent()

            PreferKey.customHosts -> {
                customHosts = appCtx.getPrefString(PreferKey.customHosts)
                _hostMap = null
                _addressCache = null
            }

            PreferKey.editTheme -> editTheme = appCtx.getPrefInt(PreferKey.editTheme, 0)

            PreferKey.editThemeDark -> editThemeDark = appCtx.getPrefInt(PreferKey.editThemeDark, 0)

            PreferKey.editTemeAuto -> editTemeAuto = appCtx.getPrefBoolean(PreferKey.editTemeAuto)

            PreferKey.antiAlias -> useAntiAlias = appCtx.getPrefBoolean(PreferKey.antiAlias)

            PreferKey.highBrush -> {
                useHighRefreshRate = appCtx.getPrefBoolean(PreferKey.highBrush, true)
            }

            PreferKey.autoShelf -> autoShelf = appCtx.getPrefBoolean(PreferKey.autoShelf)

            PreferKey.autoShelfMinutes ->
                autoShelfMinutes = appCtx.getPrefInt(PreferKey.autoShelfMinutes, 3)

            PreferKey.useDefaultCover -> useDefaultCover =
                appCtx.getPrefBoolean(PreferKey.useDefaultCover, false)

            PreferKey.loadCoverHighQuality -> loadCoverHighQuality =
                appCtx.getPrefBoolean(PreferKey.loadCoverHighQuality, false)

            PreferKey.optimizeRender -> optimizeRender = CanvasRecorderFactory.isSupport
                    && appCtx.getPrefBoolean(PreferKey.optimizeRender, false)

            PreferKey.recordLog -> recordLog = appCtx.getPrefBoolean(PreferKey.recordLog)

        }
    }

    //dns配置
    private var _hostMap: Map<String, Any?>? = null
    val hostMap: Map<String, Any?>
        get() = _hostMap ?: run {
            val cache = GSON.fromJsonObject<Map<String, Any?>>(customHosts).getOrNull() ?: emptyMap()
            _hostMap = cache
            cache
        }
    private var _addressCache: Map<String, List<InetAddress>>? = null
    val addressCache: Map<String, List<InetAddress>>
        get() = _addressCache ?: run {
            val cache = hostMap.mapNotNull { (host, ipValue) ->
                val addresses = when (ipValue) {
                    is String -> ipValue.parseIpsFromString()
                    is List<*> -> ipValue.parseIpsFromList()
                    else -> null
                }
                addresses?.let { host to it }
            }.toMap()
            _addressCache = cache
            cache
        }
    private fun List<*>.parseIpsFromList(): List<InetAddress> =
        mapNotNull { element ->
            (element as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?.runCatching { InetAddress.getByName(this) }
                ?.getOrNull()
        }

    var isNightTheme: Boolean
        get() = when (themeMode) {
            "1" -> false
            "2" -> true
            "3" -> false
            else -> sysConfiguration.isNightMode
        }
        set(value) {
            if (isNightTheme != value) {
                if (value) {
                    appCtx.putPrefString(PreferKey.themeMode, "2")
                } else {
                    appCtx.putPrefString(PreferKey.themeMode, "1")
                }
            }
        }
    var showBookname: Int
        get() = appCtx.getPrefInt(PreferKey.showBooknameLayout, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.showBooknameLayout, value)
        }
    var bookshelfMargin: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfMargin, 12)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfMargin, value)
        }

    var bookshelfListItemStyle: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfListItemStyle, 0).let {
            if (it > 1) 1 else it.coerceAtLeast(0)
        }
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfListItemStyle, value.coerceIn(0, 1))
        }

    var bookshelfListIntroLines: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfListIntroLines, 2).coerceIn(0, 3)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfListIntroLines, value.coerceIn(0, 3))
        }

    var bookshelfReturnToTopAfterRead: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.bookshelfReturnToTopAfterRead, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.bookshelfReturnToTopAfterRead, value)
        }

    var forceSoftwareParagraphBubble: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.forceSoftwareParagraphBubble, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.forceSoftwareParagraphBubble, value)
        }

    var showUnread: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showUnread, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showUnread, value)
        }

    /** R16（B3）：书架未读颜色强调。默认 **关**（新装/升级渲染零变化） */
    var bookshelfUnreadEmphasis: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.bookshelfUnreadEmphasis, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.bookshelfUnreadEmphasis, value)
        }

    var showLastUpdateTime: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showLastUpdateTime, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showLastUpdateTime, value)
        }

    var showWaitUpCount: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showWaitUpCount, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showWaitUpCount, value)
        }

    var readBrightness: Int
        get() = if (isNightTheme) {
            appCtx.getPrefInt(PreferKey.nightBrightness, 100)
        } else {
            appCtx.getPrefInt(PreferKey.brightness, 100)
        }
        set(value) {
            if (isNightTheme) {
                appCtx.putPrefInt(PreferKey.nightBrightness, value)
            } else {
                appCtx.putPrefInt(PreferKey.brightness, value)
            }
        }

    val textSelectAble: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.textSelectAble, true)

    val isTransparentStatusBar: Boolean
        get() = true

    val immNavigationBar: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.immNavigationBar, true)

    val screenOrientation: String?
        get() = appCtx.getPrefString(PreferKey.screenOrientation)

    var bookGroupStyle: Int
        get() = appCtx.getPrefInt(PreferKey.bookGroupStyle, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookGroupStyle, value)
        }

    var bookshelfLayout: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfLayout, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfLayout, value)
        }

    /**
     * CT-F-02 / 8F.6：外观风格档位存储（原始字符串）。
     *
     * 只存枚举名，解析与回落由 `UiStyle.fromStorage` 负责（未知值一律 Classic）；
     * 本键**只影响页面级间距**，不参与圆角/配色（圆角唯一权威=`uiCornerScale`）。
     */
    var uiStyle: String
        get() = appCtx.getPrefString(PreferKey.uiStyle) ?: ""
        set(value) {
            appCtx.putPrefString(PreferKey.uiStyle, value)
        }

    var saveTabPosition: Int
        get() = appCtx.getPrefInt(PreferKey.saveTabPosition, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.saveTabPosition, value)
        }

    var bookExportFileName: String?
        get() = appCtx.getPrefString(PreferKey.bookExportFileName)
        set(value) {
            appCtx.putPrefString(PreferKey.bookExportFileName, value)
        }

    // 保存 自定义导出章节模式 文件名js表达式
    var episodeExportFileName: String?
        get() = appCtx.getPrefString(PreferKey.episodeExportFileName, "")
        set(value) {
            appCtx.putPrefString(PreferKey.episodeExportFileName, value)
        }

    var bookImportFileName: String?
        get() = appCtx.getPrefString(PreferKey.bookImportFileName)
        set(value) {
            appCtx.putPrefString(PreferKey.bookImportFileName, value)
        }

    var backupPath: String?
        get() = appCtx.getPrefString(PreferKey.backupPath)
        set(value) {
            if (value.isNullOrEmpty()) {
                appCtx.removePref(PreferKey.backupPath)
            } else {
                appCtx.putPrefString(PreferKey.backupPath, value)
            }
        }

    // 书籍保存位置
    var defaultBookTreeUri: String?
        get() = appCtx.getPrefString(PreferKey.defaultBookTreeUri)
        set(value) {
            if (value.isNullOrEmpty()) {
                appCtx.removePref(PreferKey.defaultBookTreeUri)
            } else {
                appCtx.putPrefString(PreferKey.defaultBookTreeUri, value)
            }
        }

    /**
     * 已授权的 SAF 浏览目录集合（JSON 数组）。
     *
     * 设备本地键：SAF 授权换机后必然失效，故不参与备份（见 BackupConfig.DEVICE_LOCAL_IGNORE_PREF_KEYS）。
     * 迁移与上限由 `StorageAccess` 负责，此处只做存取。
     */
    var safeDirs: List<String>
        get() {
            val json = appCtx.getPrefString(PreferKey.safeDirs) ?: return emptyList()
            return GSON.fromJsonArray<String>(json).getOrDefault(emptyList())
        }
        set(value) {
            if (value.isEmpty()) {
                appCtx.removePref(PreferKey.safeDirs)
            } else {
                appCtx.putPrefString(PreferKey.safeDirs, GSON.toJson(value))
            }
        }

    /** 旧单值 [defaultBookTreeUri] 迁移到 [safeDirs] 的一次性标记 */
    var safeDirsMigrated: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.safeDirsMigrated, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.safeDirsMigrated, value)

    val showDiscovery: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showDiscovery, true)

    val modernDiscoveryPage: Boolean
        get() = discoveryPageMode != DISCOVERY_PAGE_MODE_LEGACY

    var discoveryPageMode: String
        get() {
            val stored = appCtx.getPrefString(PreferKey.discoveryPageMode)
            return when (stored) {
                DISCOVERY_PAGE_MODE_LEGACY,
                DISCOVERY_PAGE_MODE_MODERN,
                DISCOVERY_PAGE_MODE_SUITE -> stored
                else -> if (appCtx.getPrefBoolean(PreferKey.modernDiscoveryPage, true)) {
                    DISCOVERY_PAGE_MODE_MODERN
                } else {
                    DISCOVERY_PAGE_MODE_LEGACY
                }
            }
        }
        set(value) {
            val normalized = when (value) {
                DISCOVERY_PAGE_MODE_LEGACY,
                DISCOVERY_PAGE_MODE_MODERN,
                DISCOVERY_PAGE_MODE_SUITE -> value
                else -> DISCOVERY_PAGE_MODE_MODERN
            }
            appCtx.putPrefString(PreferKey.discoveryPageMode, normalized)
            appCtx.putPrefBoolean(
                PreferKey.modernDiscoveryPage,
                normalized != DISCOVERY_PAGE_MODE_LEGACY
            )
        }

    val modernRssPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.modernRssPage, true)

    var discoveryPageLayout: Int
        get() = appCtx.getPrefInt(PreferKey.discoveryPageLayout, 2).coerceIn(1, 4)
        set(value) {
            appCtx.putPrefInt(PreferKey.discoveryPageLayout, value.coerceIn(1, 4))
        }

    val mergeDiscoveryRss: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mergeDiscoveryRss, false)

    var mergedDiscoveryRssTarget: String
        get() = appCtx.getPrefString(PreferKey.mergedDiscoveryRssTarget, "explore") ?: "explore"
        set(value) = appCtx.putPrefString(PreferKey.mergedDiscoveryRssTarget, value)

    var modernDiscoverySourceUrl: String?
        get() = appCtx.getPrefString(PreferKey.modernDiscoverySourceUrl)
        set(value) {
            if (value.isNullOrBlank()) {
                appCtx.removePref(PreferKey.modernDiscoverySourceUrl)
            } else {
                appCtx.putPrefString(PreferKey.modernDiscoverySourceUrl, value)
            }
        }

    fun modernDiscoveryTagUrl(sourceUrl: String?): String? {
        val sourceKey = sourceUrl?.takeIf { it.isNotBlank() } ?: return null
        return modernDiscoveryTagUrlMap()[sourceKey]?.takeIf { it.isNotBlank() }
    }

    fun rememberModernDiscoveryTagUrl(sourceUrl: String?, tagUrl: String?) {
        val sourceKey = sourceUrl?.takeIf { it.isNotBlank() } ?: return
        val current = modernDiscoveryTagUrlMap().toMutableMap()
        val normalizedTag = tagUrl?.takeIf { it.isNotBlank() }
        if (normalizedTag == null) {
            current.remove(sourceKey)
        } else {
            current[sourceKey] = normalizedTag
        }
        if (current.isEmpty()) {
            appCtx.removePref(PreferKey.modernDiscoveryTagUrls)
        } else {
            appCtx.putPrefString(PreferKey.modernDiscoveryTagUrls, GSON.toJson(current))
        }
    }

    private fun modernDiscoveryTagUrlMap(): Map<String, String> {
        return GSON.fromJsonObject<Map<String, String>>(
            appCtx.getPrefString(PreferKey.modernDiscoveryTagUrls)
        ).getOrDefault(emptyMap())
            .filterKeys { it.isNotBlank() }
            .filterValues { it.isNotBlank() }
    }

    var modernRssSourceUrl: String?
        get() = appCtx.getPrefString(PreferKey.modernRssSourceUrl)
        set(value) {
            if (value.isNullOrBlank()) {
                appCtx.removePref(PreferKey.modernRssSourceUrl)
            } else {
                appCtx.putPrefString(PreferKey.modernRssSourceUrl, value)
            }
        }

    val showRSS: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showRss, false)

    var bookshelfHiddenTags: Map<Long, Set<String>>
        get() {
            val rawMap = GSON.fromJsonObject<Map<String, List<String>>>(
                appCtx.getPrefString(PreferKey.bookshelfHiddenTags)
            ).getOrDefault(emptyMap())
            return rawMap.mapNotNull { (key, value) ->
                key.toLongOrNull()?.let { groupId ->
                    groupId to value.map { it.trim() }
                        .filter { it.isNotBlank() }
                        .toSet()
                }
            }.toMap()
        }
        set(value) {
            val normalized = value
                .mapValues { (_, tags) -> tags.map { it.trim() }.filter { it.isNotBlank() }.distinct() }
                .filterValues { it.isNotEmpty() }
                .mapKeys { it.key.toString() }
            if (normalized.isEmpty()) {
                appCtx.removePref(PreferKey.bookshelfHiddenTags)
            } else {
                appCtx.putPrefString(PreferKey.bookshelfHiddenTags, GSON.toJson(normalized))
            }
        }

    var bookshelfGroupTags: Map<Long, List<String>>
        get() {
            val rawMap = GSON.fromJsonObject<Map<String, List<String>>>(
                appCtx.getPrefString(PreferKey.bookshelfGroupTags)
            ).getOrDefault(emptyMap())
            return rawMap.mapNotNull { (key, value) ->
                key.toLongOrNull()?.let { groupId ->
                    groupId to value.map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                }
            }.filter { it.second.isNotEmpty() }.toMap()
        }
        set(value) {
            val normalized = value
                .mapValues { (_, tags) -> tags.map { it.trim() }.filter { it.isNotBlank() }.distinct() }
                .filterValues { it.isNotEmpty() }
                .mapKeys { it.key.toString() }
            if (normalized.isEmpty()) {
                appCtx.removePref(PreferKey.bookshelfGroupTags)
            } else {
                appCtx.putPrefString(PreferKey.bookshelfGroupTags, GSON.toJson(normalized))
            }
        }

    var aiAssistantEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiAssistantEnabled, false) && aiCurrentModelConfig != null
        set(value) {
            appCtx.putPrefBoolean(PreferKey.aiAssistantEnabled, value && aiCurrentModelConfig != null)
        }

    var aiProviderList: List<AiProviderConfig>
        get() {
            val providers = readAiProviders()
            syncAiState(providers, readAiModels(providers.map { it.id }.toSet()))
            return providers
        }
        set(value) {
            val providers = normalizeAiProviders(value)
            persistAiProviders(providers)
            val models = normalizeAiModels(
                readAiModelsRaw(),
                providers.map { it.id }.toSet()
            )
            persistAiModels(models)
            syncAiState(providers, models)
        }

    var aiCurrentProviderId: String?
        get() {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            syncAiState(providers, models)
            return appCtx.getPrefString(PreferKey.aiCurrentProviderId)
        }
        set(value) {
            val providers = readAiProviders()
            val providerId = providers.firstOrNull { it.id == value }?.id
            if (providerId.isNullOrBlank()) {
                appCtx.removePref(PreferKey.aiCurrentProviderId)
                appCtx.removePref(PreferKey.aiCurrentModelId)
            } else {
                appCtx.putPrefString(PreferKey.aiCurrentProviderId, providerId)
            }
            syncAiState(providers, readAiModels(providers.map { it.id }.toSet()))
        }

    val aiCurrentProvider: AiProviderConfig?
        get() = aiProviderList.firstOrNull { it.id == aiCurrentProviderId }

    var aiModelConfigList: List<AiModelConfig>
        get() {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            syncAiState(providers, models)
            return models
        }
        set(value) {
            val providers = readAiProviders()
            val models = normalizeAiModels(value, providers.map { it.id }.toSet())
            persistAiModels(models)
            syncAiState(providers, models)
        }

    var aiCurrentModelId: String?
        get() {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            syncAiState(providers, models)
            return appCtx.getPrefString(PreferKey.aiCurrentModelId)
        }
        set(value) {
            val providers = readAiProviders()
            val models = readAiModels(providers.map { it.id }.toSet())
            val model = models.firstOrNull { it.id == value }
            if (model == null) {
                appCtx.removePref(PreferKey.aiCurrentModelId)
            } else {
                appCtx.putPrefString(PreferKey.aiCurrentModelId, model.id)
                appCtx.putPrefString(PreferKey.aiCurrentProviderId, model.providerId)
            }
            syncAiState(providers, models)
        }

    val aiCurrentModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiCurrentModelId }

    var aiAskModelId: String?
        get() = sceneAiModelId(PreferKey.aiAskModelId)
        set(value) = setSceneAiModelId(PreferKey.aiAskModelId, value)

    val aiAskModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiAskModelId }

    var aiSummaryModelId: String?
        get() = sceneAiModelId(PreferKey.aiSummaryModelId)
        set(value) = setSceneAiModelId(PreferKey.aiSummaryModelId, value)

    val aiSummaryModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiSummaryModelId }

    /**
     * W8 名场面书签：是否在打标时调用 AI 生成一句话描述与标签。
     * 默认**开**；关闭后打标仅存原文片段（核心链路零 AI 依赖）。
     */
    var aiSceneDescEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiSceneDescEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiSceneDescEnabled, value)

    var aiReadAloudRoleModelId: String?
        get() = sceneAiModelId(PreferKey.aiReadAloudRoleModelId)
        set(value) = setSceneAiModelId(PreferKey.aiReadAloudRoleModelId, value)

    val aiReadAloudRoleModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiReadAloudRoleModelId }

    var aiReadAloudRoleBackupModelId: String?
        get() = optionalSceneAiModelId(PreferKey.aiReadAloudRoleBackupModelId)
        set(value) = setOptionalSceneAiModelId(PreferKey.aiReadAloudRoleBackupModelId, value)

    val aiReadAloudRoleBackupModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiReadAloudRoleBackupModelId }

    var aiReadAloudRoleFirstResponseTimeoutSeconds: Int
        get() = appCtx.getPrefInt(PreferKey.aiReadAloudRoleFirstResponseTimeoutSeconds, 18)
            .coerceIn(5, 90)
        set(value) = appCtx.putPrefInt(
            PreferKey.aiReadAloudRoleFirstResponseTimeoutSeconds,
            value.coerceIn(5, 90)
        )

    val aiReadAloudRoleFirstResponseTimeoutMillis: Long
        get() = aiReadAloudRoleFirstResponseTimeoutSeconds * 1000L

    var aiReadAloudAudioModelId: String?
        get() = optionalSceneAiModelId(PreferKey.aiReadAloudAudioModelId)
        set(value) = setOptionalSceneAiModelId(PreferKey.aiReadAloudAudioModelId, value)

    val aiReadAloudAudioModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiReadAloudAudioModelId }
            ?: aiReadAloudRoleModelConfig

    var aiReadAloudAudioBackupModelId: String?
        get() = optionalSceneAiModelId(PreferKey.aiReadAloudAudioBackupModelId)
        set(value) = setOptionalSceneAiModelId(PreferKey.aiReadAloudAudioBackupModelId, value)

    val aiReadAloudAudioBackupModelConfig: AiModelConfig?
        get() = aiModelConfigList.firstOrNull { it.id == aiReadAloudAudioBackupModelId }
            ?: aiReadAloudRoleBackupModelConfig

    fun aiProviderForModel(model: AiModelConfig?): AiProviderConfig? {
        val providerId = model?.providerId ?: return null
        return aiProviderList.firstOrNull { it.id == providerId }
    }

    var aiMcpServerList: List<AiMcpServerConfig>
        get() = readAiMcpServers()
        set(value) {
            persistAiMcpServers(normalizeAiMcpServers(value))
        }

    val aiEnabledMcpServers: List<AiMcpServerConfig>
        get() = aiMcpServerList.filter { it.enabled }

    var aiChatSessionList: List<AiChatSession>
        get() = runCatching {
            GSON.fromJsonArray<AiChatSession>(appCtx.getPrefString(PreferKey.aiChatSessionList))
                .getOrDefault(emptyList())
                .filter { session ->
                    session.id.isNotBlank() &&
                            session.title.isNotBlank() &&
                            session.messages.all { it.content.isNotBlank() }
                }
                .map { session ->
                    session.copy(
                        companionId = session.companionId
                            .trim()
                            .ifBlank { AiChatCompanionConfig.DEFAULT_COMPANION_ID },
                        messages = session.messages.map { message ->
                            message.copy(
                                kind = message.kind ?: io.legado.app.ui.main.ai.AiChatMessage.Kind.TEXT,
                                statusName = message.statusName,
                                statusStage = message.statusStage,
                                statusSuccess = message.statusSuccess
                            )
                        }
                    )
                }
                .sortedByDescending { it.updatedAt }
        }.getOrElse {
            AppLog.put("读取 AI 聊天历史失败, 已清理历史\n${it.localizedMessage}", it)
            appCtx.removePref(PreferKey.aiChatSessionList)
            appCtx.removePref(PreferKey.aiCurrentChatSessionId)
            emptyList()
        }
        set(value) {
            val sessions = value.distinctBy { it.id }
                .mapNotNull { session ->
                    val title = session.title.trim()
                    val normalizedMessages = session.messages
                        .filter { it.content.isNotBlank() }
                        .map { it.copy(pending = false) }
                    if (session.id.isBlank() || title.isBlank() || normalizedMessages.isEmpty()) {
                        null
                    } else {
                        session.copy(
                            id = session.id.trim(),
                            title = title,
                            companionId = session.companionId
                                .trim()
                                .ifBlank { AiChatCompanionConfig.DEFAULT_COMPANION_ID },
                            messages = normalizedMessages
                        )
                    }
                }
                .sortedByDescending { it.updatedAt }
                .take(100)
            if (sessions.isEmpty()) {
                appCtx.removePref(PreferKey.aiChatSessionList)
            } else {
                appCtx.putPrefString(PreferKey.aiChatSessionList, GSON.toJson(sessions))
            }
            val currentId = appCtx.getPrefString(PreferKey.aiCurrentChatSessionId)
            if (currentId != null && sessions.none { it.id == currentId }) {
                appCtx.removePref(PreferKey.aiCurrentChatSessionId)
            }
        }

    var aiReadHistoryList: List<ReadAiBookHistory>
        get() = runCatching {
            readAiReadHistories()
                .filter { it.bookUrl.isNotBlank() && it.sessions.isNotEmpty() }
                .map { history ->
                    val sessions = history.sessions
                        .filter { AiHistorySessionFilter.keep(it, history.currentSessionId) }
                        .map { session ->
                            session.copy(
                                messages = session.messages.filter { it.content.isNotBlank() }
                            )
                        }
                        .sortedByDescending { it.updatedAt }
                        .take(20)
                    history.copy(
                        bookUrl = history.bookUrl.trim(),
                        bookName = history.bookName.trim(),
                        currentSessionId = history.currentSessionId.takeIf { id -> sessions.any { it.id == id } }
                            ?: sessions.firstOrNull()?.id.orEmpty(),
                        sessions = sessions
                    )
                }
                .filter { it.sessions.isNotEmpty() }
                .sortedByDescending { it.updatedAt }
                .take(200)
        }.getOrElse {
            AppLog.put("读取阅读问 AI 历史失败, 已清理历史\n${it.localizedMessage}", it)
            appCtx.removePref(PreferKey.aiReadHistoryList)
            emptyList()
        }
        set(value) {
            val histories = value.distinctBy { it.bookUrl }
                .mapNotNull { history ->
                    val bookUrl = history.bookUrl.trim()
                    val sessions = history.sessions
                        .filter { AiHistorySessionFilter.keep(it, history.currentSessionId) }
                        .map { session ->
                            session.copy(
                                messages = session.messages.filter { it.content.isNotBlank() }.takeLast(80)
                            )
                        }
                        .sortedByDescending { it.updatedAt }
                        .take(20)
                    if (bookUrl.isBlank() || sessions.isEmpty()) {
                        null
                    } else {
                        history.copy(
                            bookUrl = bookUrl,
                            bookName = history.bookName.trim(),
                            updatedAt = history.updatedAt,
                            currentSessionId = history.currentSessionId.takeIf { id -> sessions.any { it.id == id } }
                                ?: sessions.first().id,
                            sessions = sessions
                        )
                    }
                }
                .sortedByDescending { it.updatedAt }
                .take(200)
            if (histories.isEmpty()) {
                appCtx.removePref(PreferKey.aiReadHistoryList)
            } else {
                appCtx.putPrefString(PreferKey.aiReadHistoryList, GSON.toJson(histories))
            }
        }

    private fun readAiReadHistories(): List<ReadAiBookHistory> {
        val raw = appCtx.getPrefString(PreferKey.aiReadHistoryList).orEmpty()
        val histories = GSON.fromJsonArray<ReadAiBookHistory>(raw).getOrDefault(emptyList())
        // 混合格式：新格式条目与旧 records 可能同时存在（逐版本升级/多设备），
        // 必须按 bookUrl 合并，不能因「已有新格式」就整段丢弃旧迁移结果（否则下次写入永久丢失）。
        return AiHistoryLegacyMerge.merge(histories, migrateLegacyReadAiHistories(raw))
    }

    private fun migrateLegacyReadAiHistories(raw: String): List<ReadAiBookHistory> {
        return runCatching {
            org.json.JSONArray(raw).let { array ->
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val records = item.optJSONArray("records") ?: continue
                        val sessions = buildList {
                            for (recordIndex in 0 until records.length()) {
                                val record = records.optJSONObject(recordIndex) ?: continue
                                val question = record.optString("question")
                                val answer = record.optString("answer")
                                if (question.isBlank() || answer.isBlank()) continue
                                val createdAt = record.optLong("createdAt", System.currentTimeMillis())
                                add(
                                    io.legado.app.ui.book.read.ReadAiSession(
                                        id = record.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                                        title = question.lineSequence().firstOrNull().orEmpty().take(24),
                                        chapterTitle = record.optString("chapterTitle"),
                                        chapterIndex = record.optInt("chapterIndex", -1),
                                        createdAt = createdAt,
                                        updatedAt = createdAt,
                                        messages = listOf(
                                            io.legado.app.ui.book.read.ReadAiMessage(
                                                role = io.legado.app.ui.book.read.ReadAiMessage.Role.USER,
                                                content = question,
                                                createdAt = createdAt
                                            ),
                                            io.legado.app.ui.book.read.ReadAiMessage(
                                                role = io.legado.app.ui.book.read.ReadAiMessage.Role.ASSISTANT,
                                                content = answer,
                                                createdAt = createdAt
                                            )
                                        )
                                    )
                                )
                            }
                        }
                        if (sessions.isNotEmpty()) {
                            add(
                                ReadAiBookHistory(
                                    bookUrl = item.optString("bookUrl"),
                                    bookName = item.optString("bookName"),
                                    updatedAt = item.optLong("updatedAt", sessions.maxOf { it.updatedAt }),
                                    currentSessionId = sessions.first().id,
                                    sessions = sessions
                                )
                            )
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    var aiCurrentChatSessionId: String?
        get() = appCtx.getPrefString(PreferKey.aiCurrentChatSessionId)
        set(value) {
            if (value.isNullOrBlank()) {
                appCtx.removePref(PreferKey.aiCurrentChatSessionId)
            } else {
                appCtx.putPrefString(PreferKey.aiCurrentChatSessionId, value.trim())
            }
        }

    var aiChatCompanionList: List<AiChatCompanionConfig>
        get() = readAiChatCompanions()
        set(value) {
            val companions = normalizeAiChatCompanions(value)
            persistAiChatCompanions(companions)
            syncCurrentAiChatCompanionId(companions)
        }

    var aiCurrentChatCompanionId: String
        get() = syncCurrentAiChatCompanionId(aiChatCompanionList)
        set(value) {
            val companions = aiChatCompanionList
            val targetId = companions.firstOrNull { it.id == value.trim() && it.enabled }?.id
                ?: AiChatCompanionConfig.DEFAULT_COMPANION_ID
            if (targetId == AiChatCompanionConfig.DEFAULT_COMPANION_ID) {
                appCtx.removePref(PreferKey.aiCurrentChatCompanionId)
            } else {
                appCtx.putPrefString(PreferKey.aiCurrentChatCompanionId, targetId)
            }
        }

    val aiCurrentChatCompanion: AiChatCompanionConfig
        get() {
            val companions = aiChatCompanionList
            val currentId = syncCurrentAiChatCompanionId(companions)
            return companions.firstOrNull { it.id == currentId }
                ?: defaultAiChatCompanion()
        }

    var aiChatAutoSpeakEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChatAutoSpeakEnabled)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChatAutoSpeakEnabled, value)

    var aiThinkingToolbarEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiThinkingToolbarEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiThinkingToolbarEnabled, value)

    fun upsertAiChatCompanion(config: AiChatCompanionConfig) {
        val companions = aiChatCompanionList.toMutableList()
        val index = companions.indexOfFirst { it.id == config.id }
        if (index >= 0) {
            companions[index] = config.copy(updatedAt = System.currentTimeMillis())
        } else {
            companions += config.copy(order = companions.size, updatedAt = System.currentTimeMillis())
        }
        aiChatCompanionList = companions
    }

    fun removeAiChatCompanion(id: String) {
        if (id == AiChatCompanionConfig.DEFAULT_COMPANION_ID) return
        val companions = aiChatCompanionList.filterNot { it.id == id }
        aiChatCompanionList = companions
        aiChatSessionList = aiChatSessionList.filterNot { it.companionId == id }
        aiWorldBookList = aiWorldBookList.map { book ->
            book.copy(
                bindings = book.bindings.filterNot {
                    it.targetType == AiWorldBookBinding.TARGET_COMPANION && it.targetKey == id
                }
            )
        }
    }

    var aiSystemPrompt: String
        get() = appCtx.getPrefString(PreferKey.aiSystemPrompt, DEFAULT_AI_SYSTEM_PROMPT)
            ?: DEFAULT_AI_SYSTEM_PROMPT
        set(value) {
            val prompt = value.trim()
            if (prompt.isBlank() || prompt == DEFAULT_AI_SYSTEM_PROMPT) {
                appCtx.removePref(PreferKey.aiSystemPrompt)
            } else {
                appCtx.putPrefString(PreferKey.aiSystemPrompt, prompt)
            }
        }

    var aiSkillPrompt: String
        get() = appCtx.getPrefString(PreferKey.aiSkillPrompt).orEmpty()
        set(value) {
            val prompt = value.trim()
            if (prompt.isBlank()) {
                appCtx.removePref(PreferKey.aiSkillPrompt)
            } else {
                appCtx.putPrefString(PreferKey.aiSkillPrompt, prompt)
            }
        }

    var aiSkillList: List<AiSkillConfig>
        get() = readAiSkills()
        set(value) {
            persistAiSkills(normalizeAiSkills(value))
        }

    var aiWorldBookList: List<AiWorldBookConfig>
        get() = normalizeAiWorldBooks(
            GSON.fromJsonArray<AiWorldBookConfig>(appCtx.getPrefString(PreferKey.aiWorldBookList))
                .getOrDefault(emptyList())
        )
        set(value) {
            persistAiWorldBooks(normalizeAiWorldBooks(value))
        }

    var aiPersonaList: List<AiPersonaConfig>
        get() = normalizeAiPersonas(
            GSON.fromJsonArray<AiPersonaConfig>(appCtx.getPrefString(PreferKey.aiPersonaList))
                .getOrDefault(emptyList())
        )
        set(value) {
            val personas = normalizeAiPersonas(value)
            if (personas.isEmpty()) appCtx.removePref(PreferKey.aiPersonaList)
            else appCtx.putPrefString(PreferKey.aiPersonaList, GSON.toJson(personas))
        }

    var aiCurrentPersonaId: String?
        get() = appCtx.getPrefString(PreferKey.aiCurrentPersonaId)
        set(value) {
            if (value.isNullOrBlank()) appCtx.removePref(PreferKey.aiCurrentPersonaId)
            else appCtx.putPrefString(PreferKey.aiCurrentPersonaId, value)
        }

    val aiCurrentPersona: AiPersonaConfig?
        get() = aiPersonaList.firstOrNull { it.id == aiCurrentPersonaId }

    var aiImageProviderList: List<AiImageProviderConfig>
        get() = normalizeAiImageProviders(
            GSON.fromJsonArray<AiImageProviderConfig>(appCtx.getPrefString(PreferKey.aiImageProviderList))
                .getOrDefault(emptyList())
        )
        set(value) {
            val providers = normalizeAiImageProviders(value)
            if (providers.isEmpty()) appCtx.removePref(PreferKey.aiImageProviderList)
            else appCtx.putPrefString(PreferKey.aiImageProviderList, GSON.toJson(providers))
            syncAiImageState(providers)
        }

    val aiEnabledImageProviders: List<AiImageProviderConfig>
        get() = aiImageProviderList.filter { it.enabled }

    var aiCurrentImageProviderId: String?
        get() = appCtx.getPrefString(PreferKey.aiCurrentImageProviderId)
        set(value) {
            if (value.isNullOrBlank()) appCtx.removePref(PreferKey.aiCurrentImageProviderId)
            else appCtx.putPrefString(PreferKey.aiCurrentImageProviderId, value)
        }

    val aiCurrentImageProvider: AiImageProviderConfig?
        get() {
            val providers = aiEnabledImageProviders
            val currentId = aiCurrentImageProviderId
            if (currentId.isNullOrBlank()) {
                return providers.firstOrNull()?.also { aiCurrentImageProviderId = it.id }
            }
            return providers.firstOrNull { it.id == currentId }
                ?: providers.firstOrNull()?.also { aiCurrentImageProviderId = it.id }
        }

    fun findEnabledImageProvider(id: String?): AiImageProviderConfig? {
        val cleanId = id?.trim().orEmpty()
        if (cleanId.isBlank()) return null
        return aiEnabledImageProviders.firstOrNull { it.id == cleanId }
    }

    fun ensureCurrentImageProvider(preferredId: String? = null) {
        syncAiImageState(aiImageProviderList, preferredId)
    }

    private fun syncAiImageState(
        providers: List<AiImageProviderConfig>,
        preferredId: String? = null
    ) {
        val enabled = providers.filter { it.enabled }
        val currentId = appCtx.getPrefString(PreferKey.aiCurrentImageProviderId)
        val nextId = enabled.firstOrNull { it.id == preferredId }?.id
            ?: enabled.firstOrNull { it.id == currentId }?.id
            ?: enabled.firstOrNull()?.id
        if (nextId.isNullOrBlank()) {
            appCtx.removePref(PreferKey.aiCurrentImageProviderId)
        } else if (nextId != currentId) {
            appCtx.putPrefString(PreferKey.aiCurrentImageProviderId, nextId)
        }
    }

    const val AI_READ_ALOUD_ROLE_MODE_FULL = "full_tool"
    const val AI_READ_ALOUD_ROLE_MODE_CHUNK = "chunk_context"
    val DEFAULT_AI_READ_ALOUD_ROLE_PROMPT = """
        请按“适合朗读配音”的标准做多角色分配：
        1. 客户端已经切好 unitId，只按 unitId 给出朗读身份，不要改写或丢弃原文。
        2. 台词、心理活动、旁白按 unit 归因；引号和句末符号属于同一句台词时跟随台词角色。
        3. 说话人必须有文本证据；无法确认时 status=unknown，characterName 留空，不要猜。
        4. 优先使用已有角色卡里的准确角色名；角色卡会注入到上下文。
        5. 只有角色列表不存在且文本明确出现稳定新角色/稳定路人称谓时，才记录 newCharacters，并给出 evidence。
        6. 不要把代词、称呼对象、动作、语气、情绪、副词、短语当成新角色。
        7. 情绪明确时填写 emotionName/emotionTag；不明确留空，避免过度脑补。
    """.trimIndent()
    val DEFAULT_AI_READ_ALOUD_AUTO_CREATE_CHARACTER_PROMPT = """
        自动创建角色只用于补齐角色卡：
        1. 只有已有角色卡中不存在，且当前章节有明确文本证据的新人物、稳定路人称谓，才写入 newCharacters。
        2. 不要把“我、你、他、她、众人、有人、旁白”、称呼对象、动作、语气、情绪、副词或短语当作新角色。
        3. 尽量填写 gender=male/female、ageStage、roleLevel、identity、appearance；无法明确判断时留空，不要硬猜。
        4. ageStage 只写年纪阶段，例如“幼童、少年、青年、中年、老年”等适合小说资料卡的短文本，不要填写具体岁数。
        5. appearance 只写文本能支持的可见形象，例如发型、服饰、体型、气质、明显特征；没有证据留空。
        6. evidence 必须引用当前章节的简短证据。
    """.trimIndent()
    val DEFAULT_AI_READ_ALOUD_BGM_PROMPT = """
        配乐策略：
        1. 只在氛围、场景、危机、战斗、悬疑、温情、转折明显的连续段落使用配乐。
        2. 一段配乐至少覆盖 3 个 cue，除非是极短的开场、结尾或强转场。
        3. 普通对话、解释说明、平静过渡可以不配乐，避免逐句切换。
        4. 优先匹配曲库名称、分组和标签；没有合适曲目就不返回该范围。
    """.trimIndent()
    val DEFAULT_AI_READ_ALOUD_SOUND_EFFECT_PROMPT = """
        音效策略：
        1. 音效可以比配乐更频繁，但必须是文本中明确发生的声音事件。
        2. 优先标注开门、关门、敲门、脚步、撞击、破碎、枪声、爆炸、铃声、风雨雷电、车辆、衣物摩擦、金属碰撞等可听见事件。
        3. 不要把人物说话声、语气描写、心理活动、心声、名声、形容词当音效。
        4. 只能从音效候选事件中选择；没有合适音效就不要返回。
    """.trimIndent()
    val DEFAULT_AI_READ_ALOUD_PREPROCESS_RULES = """
        {
          "quotePairs": [
            {"open": "“", "close": "”"},
            {"open": "‘", "close": "’"},
            {"open": "\"", "close": "\""},
            {"open": "'", "close": "'"},
            {"open": "「", "close": "」"},
            {"open": "『", "close": "』"}
          ],
          "sentencePunctuation": "。！？…!?",
          "thoughtCuePatterns": ["心道", "暗道", "想道", "心想"],
          "dialogueMinLength": 6,
          "emphasisMaxLength": 8,
          "colonCueMaxLength": 24,
          "mergeCrossParagraphQuote": true,
          "soundEffectCuePatterns": [
            "吱呀", "砰", "咚", "哐", "啪", "轰", "咔嚓", "咯吱", "哗啦", "嗡",
            "铃声", "脚步声", "敲门声", "开门声", "关门声", "枪声", "雷声", "风声", "雨声"
          ],
          "soundEffectExcludePatterns": ["心声", "名声", "声音很", "声音低", "声音冷", "声音沙哑"],
          "soundEffectContextChars": 28
        }
    """.trimIndent()

    /**
     * crash-hardening AD-09：内存降载/回收动作总开关。
     *
     * 默认 **false**（观测模式）：只计算压力档位并打点，不执行任何降载/回收动作，
     * 行为与改造前完全一致。真机档位分布校准通过后才把默认值改为 true。
     * 关闭状态下所有动作退化为现状（仅保留既有 idle WebView / 缓存清理）。
     */
    var crashHardeningActionsEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.crashHardeningActionsEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.crashHardeningActionsEnabled, value)

    // ---------------- OOM 审计 v6.6：弹性内存治理开关（默认开，逐项可回滚） ----------------

    var memoryGovernorEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.memoryGovernorEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.memoryGovernorEnabled, value)

    var pixelBudgetEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.pixelBudgetEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.pixelBudgetEnabled, value)

    var imageDynamicCacheEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.imageDynamicCacheEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.imageDynamicCacheEnabled, value)

    /** 大响应落盘开关（关闭时回退为一次性 body.text()）。 */
    var httpSpillEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.httpSpillEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.httpSpillEnabled, value)

    /** EPUB legacy 已读章节字节释放开关（关闭时回退为原“永不释放”）。 */
    var epubResourceTrimEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.epubResourceTrimEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.epubResourceTrimEnabled, value)

    /** 封面像素预算开关（关闭时回退为 SIZE_ORIGINAL + ARGB_8888）。 */
    var coverDecodeBudgetEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.coverDecodeBudgetEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.coverDecodeBudgetEnabled, value)

    var aiReadAloudRoleEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiReadAloudRoleEnabled, false) &&
                aiReadAloudRoleModelConfig != null
        set(value) {
            appCtx.putPrefBoolean(PreferKey.aiReadAloudRoleEnabled, value && aiReadAloudRoleModelConfig != null)
        }

    var aiReadAloudRoleThreadCount: Int
        get() = appCtx.getPrefInt(PreferKey.aiReadAloudRoleThreadCount, 2).coerceIn(1, 10)
        set(value) = appCtx.putPrefInt(PreferKey.aiReadAloudRoleThreadCount, value.coerceIn(1, 10))

    var aiReadAloudRoleContextParagraphs: Int
        get() = appCtx.getPrefInt(PreferKey.aiReadAloudRoleContextParagraphs, 2).coerceIn(0, 20)
        set(value) = appCtx.putPrefInt(PreferKey.aiReadAloudRoleContextParagraphs, value.coerceIn(0, 20))

    var aiReadAloudRoleMergeGapParagraphs: Int
        get() = appCtx.getPrefInt(PreferKey.aiReadAloudRoleMergeGapParagraphs, 1).coerceIn(0, 10)
        set(value) = appCtx.putPrefInt(PreferKey.aiReadAloudRoleMergeGapParagraphs, value.coerceIn(0, 10))

    var aiReadAloudRolePrompt: String
        get() = appCtx.getPrefString(PreferKey.aiReadAloudRolePrompt)
            .orEmpty()
            .ifBlank { DEFAULT_AI_READ_ALOUD_ROLE_PROMPT }
        set(value) {
            val prompt = value.trim()
            if (prompt.isBlank() || prompt == DEFAULT_AI_READ_ALOUD_ROLE_PROMPT) {
                appCtx.removePref(PreferKey.aiReadAloudRolePrompt)
            } else {
                appCtx.putPrefString(PreferKey.aiReadAloudRolePrompt, prompt.take(4000))
            }
        }

    val aiReadAloudRoleUsingDefaultPrompt: Boolean
        get() = appCtx.getPrefString(PreferKey.aiReadAloudRolePrompt).isNullOrBlank()

    var aiReadAloudRolePreprocessRules: String
        get() = appCtx.getPrefString(PreferKey.aiReadAloudRolePreprocessRules)
            .orEmpty()
            .ifBlank { DEFAULT_AI_READ_ALOUD_PREPROCESS_RULES }
        set(value) {
            val rules = value.trim()
            if (rules.isBlank() || rules == DEFAULT_AI_READ_ALOUD_PREPROCESS_RULES) {
                appCtx.removePref(PreferKey.aiReadAloudRolePreprocessRules)
            } else {
                appCtx.putPrefString(PreferKey.aiReadAloudRolePreprocessRules, rules.take(8000))
            }
        }

    val aiReadAloudRoleUsingDefaultPreprocessRules: Boolean
        get() = appCtx.getPrefString(PreferKey.aiReadAloudRolePreprocessRules).isNullOrBlank()

    var aiReadAloudRoleMode: String
        get() = appCtx.getPrefString(PreferKey.aiReadAloudRoleMode)
            ?.takeIf { it == AI_READ_ALOUD_ROLE_MODE_FULL || it == AI_READ_ALOUD_ROLE_MODE_CHUNK }
            ?: AI_READ_ALOUD_ROLE_MODE_CHUNK
        set(value) = appCtx.putPrefString(
            PreferKey.aiReadAloudRoleMode,
            value.takeIf { it == AI_READ_ALOUD_ROLE_MODE_FULL || it == AI_READ_ALOUD_ROLE_MODE_CHUNK }
                ?: AI_READ_ALOUD_ROLE_MODE_CHUNK
        )

    var aiReadAloudAutoCreateCharacters: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiReadAloudAutoCreateCharacters, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiReadAloudAutoCreateCharacters, value)

    var aiReadAloudAutoCreateCharacterPrompt: String
        get() = appCtx.getPrefString(PreferKey.aiReadAloudAutoCreateCharacterPrompt)
            .orEmpty()
            .ifBlank { DEFAULT_AI_READ_ALOUD_AUTO_CREATE_CHARACTER_PROMPT }
        set(value) {
            val prompt = value.trim()
            if (prompt.isBlank() || prompt == DEFAULT_AI_READ_ALOUD_AUTO_CREATE_CHARACTER_PROMPT) {
                appCtx.removePref(PreferKey.aiReadAloudAutoCreateCharacterPrompt)
            } else {
                appCtx.putPrefString(PreferKey.aiReadAloudAutoCreateCharacterPrompt, prompt.take(4000))
            }
        }

    val aiReadAloudUsingDefaultAutoCreateCharacterPrompt: Boolean
        get() = appCtx.getPrefString(PreferKey.aiReadAloudAutoCreateCharacterPrompt).isNullOrBlank()

    var aiReadAloudAutoCreateAvatar: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiReadAloudAutoCreateAvatar, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiReadAloudAutoCreateAvatar, value)

    var aiReadAloudBgmEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiReadAloudBgmEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiReadAloudBgmEnabled, value)

    var aiReadAloudBgmPrompt: String
        get() = appCtx.getPrefString(PreferKey.aiReadAloudBgmPrompt)
            .orEmpty()
            .ifBlank { DEFAULT_AI_READ_ALOUD_BGM_PROMPT }
        set(value) {
            val prompt = value.trim()
            if (prompt.isBlank() || prompt == DEFAULT_AI_READ_ALOUD_BGM_PROMPT) {
                appCtx.removePref(PreferKey.aiReadAloudBgmPrompt)
            } else {
                appCtx.putPrefString(PreferKey.aiReadAloudBgmPrompt, prompt.take(4000))
            }
        }

    val aiReadAloudUsingDefaultBgmPrompt: Boolean
        get() = appCtx.getPrefString(PreferKey.aiReadAloudBgmPrompt).isNullOrBlank()

    var aiReadAloudSoundEffectPrompt: String
        get() = appCtx.getPrefString(PreferKey.aiReadAloudSoundEffectPrompt)
            .orEmpty()
            .ifBlank { DEFAULT_AI_READ_ALOUD_SOUND_EFFECT_PROMPT }
        set(value) {
            val prompt = value.trim()
            if (prompt.isBlank() || prompt == DEFAULT_AI_READ_ALOUD_SOUND_EFFECT_PROMPT) {
                appCtx.removePref(PreferKey.aiReadAloudSoundEffectPrompt)
            } else {
                appCtx.putPrefString(PreferKey.aiReadAloudSoundEffectPrompt, prompt.take(4000))
            }
        }

    val aiReadAloudUsingDefaultSoundEffectPrompt: Boolean
        get() = appCtx.getPrefString(PreferKey.aiReadAloudSoundEffectPrompt).isNullOrBlank()

    var aiReadAloudBgmVolume: Int
        get() = appCtx.getPrefInt(PreferKey.aiReadAloudBgmVolume, 100).coerceIn(0, 100)
        set(value) = appCtx.putPrefInt(PreferKey.aiReadAloudBgmVolume, value.coerceIn(0, 100))

    val aiReadAloudBgmVolumeScale: Float
        get() = aiReadAloudBgmVolume / 100f

    var aiReadAloudSfxVolume: Int
        get() = appCtx.getPrefInt(PreferKey.aiReadAloudSfxVolume, 80).coerceIn(0, 100)
        set(value) = appCtx.putPrefInt(PreferKey.aiReadAloudSfxVolume, value.coerceIn(0, 100))

    val aiReadAloudSfxVolumeScale: Float
        get() = aiReadAloudSfxVolume / 100f

    var readAloudSpeakerLoudnessEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudSpeakerLoudnessEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudSpeakerLoudnessEnabled, value)

    var readAloudTargetVoiceVolume: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudTargetVoiceVolume, 100).coerceIn(60, 160)
        set(value) = appCtx.putPrefInt(PreferKey.readAloudTargetVoiceVolume, value.coerceIn(60, 160))

    var readAloudMaxSpeakerGain: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudMaxSpeakerGain, 135).coerceIn(100, 200)
        set(value) = appCtx.putPrefInt(PreferKey.readAloudMaxSpeakerGain, value.coerceIn(100, 200))

    var readAloudNarratorBaseGain: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudNarratorBaseGain, 110).coerceIn(60, 160)
        set(value) = appCtx.putPrefInt(PreferKey.readAloudNarratorBaseGain, value.coerceIn(60, 160))

    var readAloudSpeakerLoudnessStats: String
        get() = appCtx.getPrefString(PreferKey.readAloudSpeakerLoudnessStats).orEmpty()
        set(value) = appCtx.putPrefString(PreferKey.readAloudSpeakerLoudnessStats, value.take(200_000))

    var aiContextCompressionEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiContextCompressionEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiContextCompressionEnabled, value)

    var aiContextWindowTokens: Int
        get() = appCtx.getPrefInt(PreferKey.aiContextWindowTokens, 258_000).coerceIn(8_000, 2_000_000)
        set(value) = appCtx.putPrefInt(PreferKey.aiContextWindowTokens, value.coerceIn(8_000, 2_000_000))

    var aiThinkingContextTokens: Int
        get() = appCtx.getPrefInt(PreferKey.aiThinkingContextTokens, 128_000).coerceIn(0, 1_000_000)
        set(value) = appCtx.putPrefInt(PreferKey.aiThinkingContextTokens, value.coerceIn(0, 1_000_000))

    var aiTavilyEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiTavilyEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiTavilyEnabled, value)

    var aiEnterToSend: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiEnterToSend, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiEnterToSend, value)

    var aiEnabledToolNames: Set<String>
        get() = appCtx.getPrefStringSet(PreferKey.aiEnabledToolNames, mutableSetOf())
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet<String>()
        // 写入侧收口上限（条数/单条长度）：MCP 工具与 UI 共用本 setter，防畸形入参把 prefs 撑爆
        // （铁证 2026-10-13：该键曾被写成 155MB，prefs XML 涨至 402MB ⇒ 启动解析卡顿）。
        set(value) = appCtx.putPrefStringSet(
            PreferKey.aiEnabledToolNames,
            AiToolNameLimits.sanitize(value).toMutableSet()
        )

    var aiEnabledToolNamesVersion: Int
        get() = appCtx.getPrefInt(PreferKey.aiEnabledToolNamesVersion, 0)
        set(value) = appCtx.putPrefInt(PreferKey.aiEnabledToolNamesVersion, value.coerceAtLeast(0))

    const val AI_READ_TOOL_MODE_ENABLED = "enabled"
    const val AI_READ_TOOL_MODE_SAFE = "read_safe"
    const val AI_READ_TOOL_MODE_ALL = "all"

    var aiReadToolMode: String
        get() = appCtx.getPrefString(PreferKey.aiReadToolMode)
            ?.takeIf {
                it == AI_READ_TOOL_MODE_ENABLED ||
                        it == AI_READ_TOOL_MODE_SAFE ||
                        it == AI_READ_TOOL_MODE_ALL
            }
            ?: AI_READ_TOOL_MODE_ENABLED
        set(value) = appCtx.putPrefString(
            PreferKey.aiReadToolMode,
            value.takeIf {
                it == AI_READ_TOOL_MODE_ENABLED ||
                        it == AI_READ_TOOL_MODE_SAFE ||
                        it == AI_READ_TOOL_MODE_ALL
            } ?: AI_READ_TOOL_MODE_ENABLED
        )

    var aiChatAgentMode: AiAgentMode
        get() = AiAgentMode.fromId(appCtx.getPrefString(PreferKey.aiChatAgentMode))
        set(value) = appCtx.putPrefString(PreferKey.aiChatAgentMode, value.id)

    var aiAgentToolMaxAttempts: Int
        get() = appCtx.getPrefInt(PreferKey.aiAgentToolMaxAttempts, 3).coerceIn(1, 5)
        set(value) = appCtx.putPrefInt(PreferKey.aiAgentToolMaxAttempts, value.coerceIn(1, 5))

    var aiAgentMaxToolRounds: Int
        get() = appCtx.getPrefInt(PreferKey.aiAgentMaxToolRounds, 32).coerceIn(4, 64)
        set(value) = appCtx.putPrefInt(PreferKey.aiAgentMaxToolRounds, value.coerceIn(4, 64))

    var aiAgentToolRetryBackoffMillis: Int
        get() = appCtx.getPrefInt(PreferKey.aiAgentToolRetryBackoffMillis, 600).coerceIn(0, 5_000)
        set(value) = appCtx.putPrefInt(PreferKey.aiAgentToolRetryBackoffMillis, value.coerceIn(0, 5_000))

    var aiTavilyApiKey: String
        get() = appCtx.getPrefString(PreferKey.aiTavilyApiKey).orEmpty()
        set(value) {
            val key = value.trim()
            if (key.isBlank()) appCtx.removePref(PreferKey.aiTavilyApiKey)
            else appCtx.putPrefString(PreferKey.aiTavilyApiKey, key)
        }

    var aiTavilyBaseUrl: String
        get() = appCtx.getPrefString(PreferKey.aiTavilyBaseUrl, "https://api.tavily.com/search")
            ?: "https://api.tavily.com/search"
        set(value) {
            val url = value.trim().ifBlank { "https://api.tavily.com/search" }
            appCtx.putPrefString(PreferKey.aiTavilyBaseUrl, url)
        }

    var aiTavilySearchDepth: String
        get() = appCtx.getPrefString(PreferKey.aiTavilySearchDepth, "basic") ?: "basic"
        set(value) = appCtx.putPrefString(PreferKey.aiTavilySearchDepth, value.trim().ifBlank { "basic" })

    var aiTavilyTopic: String
        get() = appCtx.getPrefString(PreferKey.aiTavilyTopic, "general") ?: "general"
        set(value) = appCtx.putPrefString(PreferKey.aiTavilyTopic, value.trim().ifBlank { "general" })

    var aiTavilyMaxResults: Int
        get() = appCtx.getPrefInt(PreferKey.aiTavilyMaxResults, 5).coerceIn(1, 10)
        set(value) = appCtx.putPrefInt(PreferKey.aiTavilyMaxResults, value.coerceIn(1, 10))

    val aiEnabledSkills: List<AiSkillConfig>
        get() = aiSkillList.filter { it.enabled }

    private fun readAiProviders(): List<AiProviderConfig> {
        migrateLegacyAiConfigIfNeeded()
        return normalizeAiProviders(
            GSON.fromJsonArray<AiProviderConfig>(appCtx.getPrefString(PreferKey.aiProviderList))
                .getOrDefault(emptyList())
        )
    }

    private fun readAiModels(validProviderIds: Set<String>): List<AiModelConfig> {
        migrateLegacyAiConfigIfNeeded()
        return normalizeAiModels(readAiModelsRaw(), validProviderIds)
    }

    private fun readAiModelsRaw(): List<AiModelConfig> {
        return GSON.fromJsonArray<AiModelConfig>(appCtx.getPrefString(PreferKey.aiModelConfigList))
            .getOrDefault(emptyList())
    }

    private fun normalizeAiProviders(value: List<AiProviderConfig>): List<AiProviderConfig> {
        return value.mapNotNull { provider ->
            val name = safeString { provider.name }.trim()
            val id = safeString { provider.id }.trim()
            if (name.isEmpty() || id.isEmpty()) {
                null
            } else {
                AiProviderConfig(
                    id = id,
                    name = name,
                    baseUrl = safeString { provider.baseUrl }.trim(),
                    apiKey = safeString { provider.apiKey }.trim(),
                    headers = safeString { provider.headers }.trim(),
                    apiMode = normalizeAiApiMode(safeString { provider.apiMode }),
                    promptCache = safeBoolean(false) { provider.promptCache },
                    // 余额查询配置必须在此逐字段重建，否则「读取即被丢弃」（本函数按固定字段列表 new 对象）
                    balanceUrl = safeString { provider.balanceUrl }.trim(),
                    balanceJsonPath = safeString { provider.balanceJsonPath }.trim()
                )
            }
        }.distinctBy { it.id }
    }

    private fun normalizeAiModels(
        value: List<AiModelConfig>,
        validProviderIds: Set<String>
    ): List<AiModelConfig> {
        return value.mapNotNull { model ->
            val id = safeString { model.id }.trim()
            val providerId = safeString { model.providerId }.trim()
            val modelId = safeString { model.modelId }.trim()
            if (id.isEmpty() || providerId !in validProviderIds || modelId.isEmpty()) {
                null
            } else {
                AiModelConfig(id = id, providerId = providerId, modelId = modelId)
            }
        }.distinctBy { "${it.providerId}|${it.modelId}" }
    }

    private fun persistAiProviders(providers: List<AiProviderConfig>) {
        if (providers.isEmpty()) {
            appCtx.removePref(PreferKey.aiProviderList)
        } else {
            appCtx.putPrefString(PreferKey.aiProviderList, GSON.toJson(providers))
        }
    }

    private fun persistAiModels(models: List<AiModelConfig>) {
        if (models.isEmpty()) {
            appCtx.removePref(PreferKey.aiModelConfigList)
        } else {
            appCtx.putPrefString(PreferKey.aiModelConfigList, GSON.toJson(models))
        }
    }

    private fun sceneAiModelId(key: String): String? {
        val models = aiModelConfigList
        val stored = appCtx.getPrefString(key)
        val modelId = models.firstOrNull { it.id == stored }?.id
            ?: models.firstOrNull()?.id
        if (modelId.isNullOrBlank()) {
            appCtx.removePref(key)
        } else if (modelId != stored) {
            appCtx.putPrefString(key, modelId)
        }
        return modelId
    }

    private fun optionalSceneAiModelId(key: String): String? {
        val stored = appCtx.getPrefString(key)
        if (stored.isNullOrBlank()) return null
        val modelId = aiModelConfigList.firstOrNull { it.id == stored }?.id
        if (modelId.isNullOrBlank()) {
            appCtx.removePref(key)
            return null
        }
        return modelId
    }

    private fun setSceneAiModelId(key: String, value: String?) {
        val models = aiModelConfigList
        val modelId = models.firstOrNull { it.id == value }?.id
        if (modelId.isNullOrBlank()) {
            appCtx.removePref(key)
        } else {
            appCtx.putPrefString(key, modelId)
        }
    }

    private fun setOptionalSceneAiModelId(key: String, value: String?) {
        val modelId = aiModelConfigList.firstOrNull { it.id == value }?.id
        if (modelId.isNullOrBlank()) {
            appCtx.removePref(key)
        } else {
            appCtx.putPrefString(key, modelId)
        }
    }

    private fun readAiMcpServers(): List<AiMcpServerConfig> {
        return normalizeAiMcpServers(
            GSON.fromJsonArray<AiMcpServerConfig>(appCtx.getPrefString(PreferKey.aiMcpServerList))
                .getOrDefault(emptyList())
        )
    }

    private fun normalizeAiMcpServers(value: List<AiMcpServerConfig>): List<AiMcpServerConfig> {
        return value.mapNotNull { server ->
            val id = safeString { server.id }.trim()
            val name = safeString { server.name }.trim()
            val endpoint = safeString { server.endpoint }.trim()
            if (id.isEmpty() || name.isEmpty() || endpoint.isEmpty()) {
                null
            } else {
                AiMcpServerConfig(
                    id = id,
                    name = name,
                    endpoint = endpoint,
                    apiKey = safeString { server.apiKey }.trim(),
                    enabled = safeBoolean(true) { server.enabled }
                )
            }
        }.distinctBy { it.id }
    }

    private fun persistAiMcpServers(servers: List<AiMcpServerConfig>) {
        if (servers.isEmpty()) {
            appCtx.removePref(PreferKey.aiMcpServerList)
        } else {
            appCtx.putPrefString(PreferKey.aiMcpServerList, GSON.toJson(servers))
        }
    }

    private fun readAiChatCompanions(): List<AiChatCompanionConfig> {
        val companions = normalizeAiChatCompanions(
            GSON.fromJsonArray<AiChatCompanionConfig>(appCtx.getPrefString(PreferKey.aiChatCompanionList))
                .getOrDefault(emptyList())
        )
        if (appCtx.getPrefString(PreferKey.aiChatCompanionList).isNullOrBlank()) {
            persistAiChatCompanions(companions)
        }
        syncCurrentAiChatCompanionId(companions)
        return companions
    }

    private fun normalizeAiChatCompanions(
        value: List<AiChatCompanionConfig>
    ): List<AiChatCompanionConfig> {
        val normalized = value.mapNotNull { config ->
            val id = safeString { config.id }.trim()
            val name = safeString { config.name }.trim()
            if (id.isEmpty() || name.isEmpty()) {
                null
            } else {
                val type = safeString { config.type }.trim()
                    .takeIf {
                        it == AiChatCompanionConfig.TYPE_DEFAULT ||
                                it == AiChatCompanionConfig.TYPE_CHARACTER
                    }
                    ?: AiChatCompanionConfig.TYPE_DEFAULT
                AiChatCompanionConfig(
                    id = id,
                    type = if (id == AiChatCompanionConfig.DEFAULT_COMPANION_ID) {
                        AiChatCompanionConfig.TYPE_DEFAULT
                    } else {
                        type
                    },
                    name = name,
                    avatar = safeString { config.avatar }.trim(),
                    bookKey = safeString { config.bookKey }.trim(),
                    characterId = safeString { config.characterId }.trim(),
                    prompt = safeString { config.prompt }.trim(),
                    worldBookIds = safeStringList { config.worldBookIds },
                    ttsRouteJson = safeString { config.ttsRouteJson }.trim(),
                    order = safeInt(0) { config.order },
                    enabled = if (id == AiChatCompanionConfig.DEFAULT_COMPANION_ID) {
                        true
                    } else {
                        safeBoolean(true) { config.enabled }
                    },
                    updatedAt = safeLong(System.currentTimeMillis()) { config.updatedAt }
                )
            }
        }
            .distinctBy { it.id }
        val default = normalized
            .firstOrNull { it.id == AiChatCompanionConfig.DEFAULT_COMPANION_ID }
            ?.let { config ->
                config.copy(
                    type = AiChatCompanionConfig.TYPE_DEFAULT,
                    name = config.name.ifBlank { "默认助手" },
                    prompt = config.prompt.ifBlank { DEFAULT_AI_SYSTEM_PROMPT },
                    enabled = true,
                    order = 0
                )
            }
            ?: defaultAiChatCompanion()
        val custom = normalized
            .filter { it.id != AiChatCompanionConfig.DEFAULT_COMPANION_ID }
            .sortedBy { it.order }
        return (listOf(default) + custom)
            .mapIndexed { index, config -> config.copy(order = index) }
    }

    private fun defaultAiChatCompanion(): AiChatCompanionConfig {
        val prompt = appCtx.getPrefString(PreferKey.aiSystemPrompt, DEFAULT_AI_SYSTEM_PROMPT)
            ?.trim()
            ?.ifBlank { DEFAULT_AI_SYSTEM_PROMPT }
            ?: DEFAULT_AI_SYSTEM_PROMPT
        return AiChatCompanionConfig(
            id = AiChatCompanionConfig.DEFAULT_COMPANION_ID,
            type = AiChatCompanionConfig.TYPE_DEFAULT,
            name = "默认助手",
            prompt = prompt,
            order = 0,
            enabled = true
        )
    }

    private fun persistAiChatCompanions(companions: List<AiChatCompanionConfig>) {
        appCtx.putPrefString(PreferKey.aiChatCompanionList, GSON.toJson(companions))
    }

    private fun syncCurrentAiChatCompanionId(companions: List<AiChatCompanionConfig>): String {
        val stored = appCtx.getPrefString(PreferKey.aiCurrentChatCompanionId).orEmpty()
        val targetId = companions.firstOrNull { it.id == stored && it.enabled }?.id
            ?: companions.firstOrNull { it.enabled }?.id
            ?: AiChatCompanionConfig.DEFAULT_COMPANION_ID
        if (targetId == AiChatCompanionConfig.DEFAULT_COMPANION_ID) {
            appCtx.removePref(PreferKey.aiCurrentChatCompanionId)
        } else if (targetId != stored) {
            appCtx.putPrefString(PreferKey.aiCurrentChatCompanionId, targetId)
        }
        return targetId
    }

    private fun readAiSkills(): List<AiSkillConfig> {
        migrateLegacyAiSkillIfNeeded()
        return normalizeAiSkills(
            GSON.fromJsonArray<AiSkillConfig>(appCtx.getPrefString(PreferKey.aiSkillList))
                .getOrDefault(emptyList())
        )
    }

    private fun normalizeAiSkills(value: List<AiSkillConfig>): List<AiSkillConfig> {
        return value.mapNotNull { skill ->
            val id = safeString { skill.id }.trim()
            val name = safeString { skill.name }.trim()
            val content = safeString { skill.content }.trim()
            if (id.isEmpty() || name.isEmpty() || content.isEmpty()) {
                null
            } else {
                AiSkillConfig(
                    id = id,
                    name = name,
                    description = safeString { skill.description }.trim(),
                    content = content,
                    sourceUrl = safeString { skill.sourceUrl }.trim(),
                    enabled = safeBoolean(true) { skill.enabled }
                )
            }
        }.distinctBy { it.id }
    }

    private fun normalizeAiWorldBooks(value: List<AiWorldBookConfig>): List<AiWorldBookConfig> {
        return value.mapNotNull { book ->
            val id = safeString { book.id }.trim()
            val name = safeString { book.name }.trim()
            if (id.isEmpty() || name.isEmpty()) {
                null
            } else {
                val scope = safeString { book.scope }.trim()
                    .takeIf {
                        it == AiWorldBookConfig.SCOPE_GLOBAL ||
                                it == AiWorldBookConfig.SCOPE_BOOK ||
                                it == AiWorldBookConfig.SCOPE_SESSION
                    }
                    ?: AiWorldBookConfig.SCOPE_GLOBAL
                AiWorldBookConfig(
                    id = id,
                    name = name,
                    description = safeString { book.description }.trim(),
                    version = safeInt(1) { book.version }.takeIf { it > 0 } ?: 1,
                    type = safeString { book.type }.trim()
                        .takeIf { it == AiWorldBookConfig.TYPE_LOREBOOK }
                        ?: AiWorldBookConfig.TYPE_LOREBOOK,
                    scope = scope,
                    bookKey = safeString { book.bookKey }.trim(),
                    enabled = safeBoolean(true) { book.enabled },
                    bindingVersion = 1,
                    maxEntries = safeInt(12) { book.maxEntries }.coerceIn(1, 40),
                    bindings = normalizeAiWorldBookBindings(book, scope),
                    order = safeInt(0) { book.order },
                    entries = normalizeAiWorldBookEntries(book.entries)
                )
            }
        }
            .distinctBy { it.id }
            .sortedBy { it.order }
            .mapIndexed { index, book -> book.copy(order = index) }
    }

    private fun normalizeAiWorldBookEntries(value: List<AiWorldBookEntry>): List<AiWorldBookEntry> {
        return value.mapNotNull { entry ->
            val id = safeString { entry.id }.trim()
            val displayName = safeString { entry.name }.trim()
                .ifBlank { safeString { entry.title }.trim() }
            val content = safeString { entry.content }.trim()
            if (id.isEmpty() || displayName.isEmpty() || content.isEmpty()) {
                null
            } else {
                val keywords = safeStringList { entry.keywords }
                    .ifEmpty { safeStringList { entry.keys } }
                val useRegex = safeBoolean(false) { entry.useRegex } ||
                        safeBoolean(false) { entry.regexEnabled }
                val constantActive = safeBoolean(false) { entry.constantActive } ||
                        safeBoolean(false) { entry.constant }
                AiWorldBookEntry(
                    id = id,
                    title = displayName,
                    name = displayName,
                    content = content.take(8_000),
                    keys = keywords,
                    keywords = keywords,
                    secondaryKeys = safeStringList { entry.secondaryKeys },
                    excludeKeys = safeStringList { entry.excludeKeys },
                    regexEnabled = useRegex,
                    useRegex = useRegex,
                    caseSensitive = safeBoolean(false) { entry.caseSensitive },
                    enabled = safeBoolean(true) { entry.enabled },
                    constant = constantActive,
                    constantActive = constantActive,
                    priority = safeInt(50) { entry.priority }.coerceIn(0, 100),
                    position = normalizeWorldBookPosition(safeString { entry.position }.trim()),
                    injectDepth = safeInt(4) { entry.injectDepth }.coerceIn(0, 64),
                    role = normalizeWorldBookRole(safeString { entry.role }.trim()),
                    scanDepth = safeInt(8) { entry.scanDepth }.coerceIn(1, 64),
                    maxMatches = safeInt(1) { entry.maxMatches }.coerceIn(1, 20),
                    order = safeInt(0) { entry.order }
                )
            }
        }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<AiWorldBookEntry> { it.priority }.thenBy { it.order })
            .mapIndexed { index, entry -> entry.copy(order = index) }
    }

    private fun normalizeWorldBookPosition(position: String): String {
        return when (position) {
            AiWorldBookEntry.POSITION_AFTER_SYSTEM_PROMPT,
            AiWorldBookEntry.POSITION_BEFORE_PROMPT,
            AiWorldBookEntry.POSITION_INJECT_DEPTH,
            AiWorldBookEntry.POSITION_BEFORE_LAST_USER -> position
            else -> AiWorldBookEntry.POSITION_AFTER_SYSTEM_PROMPT
        }
    }

    private fun normalizeWorldBookRole(role: String): String {
        return when (role) {
            AiWorldBookEntry.ROLE_SYSTEM,
            AiWorldBookEntry.ROLE_USER,
            AiWorldBookEntry.ROLE_ASSISTANT -> role
            else -> AiWorldBookEntry.ROLE_USER
        }
    }

    private fun normalizeAiWorldBookBindings(
        book: AiWorldBookConfig,
        legacyScope: String
    ): List<AiWorldBookBinding> {
        val explicitBindings = runCatching { book.bindings }.getOrDefault(emptyList())
        val sourceBindings = if (explicitBindings.isEmpty() && safeInt(0) { book.bindingVersion } <= 0) {
            legacyWorldBookBinding(book, legacyScope)?.let(::listOf) ?: emptyList()
        } else {
            explicitBindings
        }
        return sourceBindings.mapNotNull { binding ->
            val id = safeString { binding.id }.trim()
            val targetType = normalizeWorldBookTarget(safeString { binding.targetType }.trim())
            val targetKey = safeString { binding.targetKey }.trim()
            if (id.isEmpty() || targetType.isBlank()) {
                null
            } else {
                AiWorldBookBinding(
                    id = id,
                    targetType = targetType,
                    targetKey = targetKey,
                    enabled = safeBoolean(true) { binding.enabled },
                    order = safeInt(0) { binding.order }
                )
            }
        }
            .distinctBy { "${it.targetType}|${it.targetKey}" }
            .sortedBy { it.order }
            .mapIndexed { index, binding -> binding.copy(order = index) }
    }

    private fun legacyWorldBookBinding(
        book: AiWorldBookConfig,
        legacyScope: String
    ): AiWorldBookBinding? {
        return when (legacyScope) {
            AiWorldBookConfig.SCOPE_GLOBAL -> AiWorldBookBinding(targetType = AiWorldBookBinding.TARGET_GLOBAL)
            else -> null
        }
    }

    private fun normalizeWorldBookTarget(targetType: String): String {
        return when (targetType) {
            AiWorldBookBinding.TARGET_GLOBAL,
            AiWorldBookBinding.TARGET_COMPANION -> targetType
            else -> ""
        }
    }

    private fun normalizeAiPersonas(value: List<AiPersonaConfig>): List<AiPersonaConfig> {
        return value.mapNotNull { persona ->
            val id = safeString { persona.id }.trim()
            val name = safeString { persona.name }.trim()
            val prompt = safeString { persona.prompt }.trim()
            if (id.isEmpty() || name.isEmpty() || prompt.isEmpty()) {
                null
            } else {
                AiPersonaConfig(
                    id = id,
                    name = name,
                    prompt = prompt,
                    current = safeBoolean(false) { persona.current }
                )
            }
        }.distinctBy { it.id }
    }

    private fun normalizeAiImageProviders(value: List<AiImageProviderConfig>): List<AiImageProviderConfig> {
        return value.mapNotNull { provider ->
            val id = safeString { provider.id }.trim()
            val name = safeString { provider.name }.trim()
            if (id.isEmpty() || name.isEmpty()) {
                null
            } else {
                val type = safeString { provider.type }.trim()
                    .takeIf { it == AiImageProviderConfig.TYPE_JS || it == AiImageProviderConfig.TYPE_OPENAI }
                    ?: AiImageProviderConfig.TYPE_OPENAI
                AiImageProviderConfig(
                    id = id,
                    name = name,
                    type = type,
                    baseUrl = safeString { provider.baseUrl }.trim(),
                    apiKey = safeString { provider.apiKey }.trim(),
                    headers = safeString { provider.headers }.trim(),
                    model = safeString { provider.model }.trim(),
                    defaultParamsJson = safeString { provider.defaultParamsJson }.trim(),
                    stylePrompt = safeString { provider.stylePrompt }.trim(),
                    jsLib = safeString { provider.jsLib },
                    loginUrl = safeString { provider.loginUrl }.trim(),
                    loginUi = safeString { provider.loginUi },
                    enabledCookieJar = safeBoolean(false) { provider.enabledCookieJar },
                    script = safeString { provider.script },
                    timeoutMillisecond = safeLong(120_000L) { provider.timeoutMillisecond }
                        .takeIf { it > 0L } ?: 120_000L,
                    order = safeInt(0) { provider.order },
                    enabled = safeBoolean(true) { provider.enabled }
                )
            }
        }
            .distinctBy { it.id }
            .sortedBy { it.order }
            .mapIndexed { index, provider -> provider.copy(order = index) }
    }

    private fun normalizeAiApiMode(value: String): String {
        return if (value.trim() == AI_API_MODE_RESPONSES) {
            AI_API_MODE_RESPONSES
        } else {
            AI_API_MODE_CHAT_COMPLETIONS
        }
    }

    private inline fun safeString(block: () -> String?): String {
        return runCatching { block() }.getOrNull().orEmpty()
    }

    private inline fun safeBoolean(default: Boolean, block: () -> Boolean): Boolean {
        return runCatching { block() }.getOrDefault(default)
    }

    private inline fun safeInt(default: Int, block: () -> Int): Int {
        return runCatching { block() }.getOrDefault(default)
    }

    private inline fun safeLong(default: Long, block: () -> Long): Long {
        return runCatching { block() }.getOrDefault(default)
    }

    private inline fun safeStringList(block: () -> List<String>): List<String> {
        return runCatching { block() }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(40)
    }

    private fun persistAiSkills(skills: List<AiSkillConfig>) {
        if (skills.isEmpty()) {
            appCtx.removePref(PreferKey.aiSkillList)
        } else {
            appCtx.putPrefString(PreferKey.aiSkillList, GSON.toJson(skills))
        }
    }

    private fun persistAiWorldBooks(worldBooks: List<AiWorldBookConfig>) {
        if (worldBooks.isEmpty()) {
            appCtx.removePref(PreferKey.aiWorldBookList)
        } else {
            appCtx.putPrefString(PreferKey.aiWorldBookList, GSON.toJson(worldBooks))
        }
    }

    private fun migrateLegacyAiSkillIfNeeded() {
        if (!appCtx.getPrefString(PreferKey.aiSkillList).isNullOrBlank()) {
            return
        }
        val prompt = appCtx.getPrefString(PreferKey.aiSkillPrompt).orEmpty().trim()
        if (prompt.isBlank()) {
            return
        }
        persistAiSkills(
            listOf(
                AiSkillConfig(
                    name = "Legado Skill",
                    description = "从旧版单文本 Skill 配置迁移",
                    content = prompt
                )
            )
        )
        appCtx.removePref(PreferKey.aiSkillPrompt)
    }

    private fun syncAiState(
        providers: List<AiProviderConfig>,
        models: List<AiModelConfig>
    ) {
        val sceneModelKeys = arrayOf(
            PreferKey.aiAskModelId,
            PreferKey.aiSummaryModelId,
            PreferKey.aiReadAloudRoleModelId,
            PreferKey.aiReadAloudRoleBackupModelId,
            PreferKey.aiReadAloudAudioModelId,
            PreferKey.aiReadAloudAudioBackupModelId
        )
        val validModelIds = models.mapTo(hashSetOf()) { it.id }
        val providerId = providers.firstOrNull {
            it.id == appCtx.getPrefString(PreferKey.aiCurrentProviderId)
        }?.id ?: providers.firstOrNull()?.id

        if (providerId.isNullOrBlank()) {
            appCtx.removePref(PreferKey.aiCurrentProviderId)
            appCtx.removePref(PreferKey.aiCurrentModelId)
            sceneModelKeys.forEach { appCtx.removePref(it) }
            appCtx.putPrefBoolean(PreferKey.aiAssistantEnabled, false)
            appCtx.putPrefBoolean(PreferKey.aiReadAloudRoleEnabled, false)
            return
        }

        if (providerId != appCtx.getPrefString(PreferKey.aiCurrentProviderId)) {
            appCtx.putPrefString(PreferKey.aiCurrentProviderId, providerId)
        }

        val providerModels = models.filter { it.providerId == providerId }
        val currentModelId = providerModels.firstOrNull {
            it.id == appCtx.getPrefString(PreferKey.aiCurrentModelId)
        }?.id ?: providerModels.firstOrNull()?.id

        if (currentModelId.isNullOrBlank()) {
            appCtx.removePref(PreferKey.aiCurrentModelId)
            appCtx.putPrefBoolean(PreferKey.aiAssistantEnabled, false)
            appCtx.putPrefBoolean(PreferKey.aiReadAloudRoleEnabled, false)
        } else if (currentModelId != appCtx.getPrefString(PreferKey.aiCurrentModelId)) {
            appCtx.putPrefString(PreferKey.aiCurrentModelId, currentModelId)
        }

        sceneModelKeys.forEach { key ->
            val stored = appCtx.getPrefString(key)
            if (!stored.isNullOrBlank() && stored !in validModelIds) {
                appCtx.removePref(key)
            }
        }
    }

    private fun migrateLegacyAiConfigIfNeeded() {
        if (!appCtx.getPrefString(PreferKey.aiProviderList).isNullOrBlank()
            || !appCtx.getPrefString(PreferKey.aiModelConfigList).isNullOrBlank()
        ) {
            return
        }
        val legacyBaseUrl = appCtx.getPrefString(PreferKey.aiBaseUrl, "")?.trim().orEmpty()
        val legacyApiKey = appCtx.getPrefString(PreferKey.aiApiKey, "")?.trim().orEmpty()
        val legacyModels = GSON.fromJsonArray<String>(appCtx.getPrefString(PreferKey.aiModelList))
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (legacyBaseUrl.isBlank() && legacyApiKey.isBlank() && legacyModels.isEmpty()) {
            return
        }
        val provider = AiProviderConfig(
            name = resolveAiProviderName(legacyBaseUrl),
            baseUrl = legacyBaseUrl,
            apiKey = legacyApiKey
        )
        val models = legacyModels.map { modelId ->
            AiModelConfig(providerId = provider.id, modelId = modelId)
        }
        persistAiProviders(listOf(provider))
        if (models.isNotEmpty()) {
            persistAiModels(models)
        }
        appCtx.putPrefString(PreferKey.aiCurrentProviderId, provider.id)
        val legacyCurrentModel = appCtx.getPrefString(PreferKey.aiCurrentModel)?.trim().orEmpty()
        val currentModel = models.firstOrNull { it.modelId == legacyCurrentModel } ?: models.firstOrNull()
        if (currentModel == null) {
            appCtx.removePref(PreferKey.aiCurrentModelId)
            appCtx.putPrefBoolean(PreferKey.aiAssistantEnabled, false)
        } else {
            appCtx.putPrefString(PreferKey.aiCurrentModelId, currentModel.id)
        }
    }

    private fun resolveAiProviderName(baseUrl: String): String {
        if (baseUrl.isBlank()) return "Provider 1"
        return runCatching {
            URI(baseUrl).host?.removePrefix("www.")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Provider 1"
    }

    val autoRefreshBook: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoRefresh)

    val onlyUpdateRead: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.onlyUpdateRead)

    /**
     * 标题段评图开关（T1-35）：原实现被 `BuildConfig.BUILD_DEBUG &&` 锁死 ⇒ 正式包恒 false，
     * 功能等于不存在。现改为正式偏好（默认关，用户可在阅读菜单开启）。
     */
    var enableReview: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.enableReview, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableReview, value)
        }

    var threadCount: Int
        get() = appCtx.getPrefInt(PreferKey.threadCount, 16)
        set(value) {
            appCtx.putPrefInt(PreferKey.threadCount, value)
        }

    var remoteServerId: Long
        get() = appCtx.getPrefLong(PreferKey.remoteServerId)
        set(value) {
            appCtx.putPrefLong(PreferKey.remoteServerId, value)
        }

    // 添加本地选择的目录
    var importBookPath: String?
        get() = appCtx.getPrefString("importBookPath")
        set(value) {
            if (value == null) {
                appCtx.removePref("importBookPath")
            } else {
                appCtx.putPrefString("importBookPath", value)
            }
        }

    var ttsFlowSys: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.ttsFollowSys, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.ttsFollowSys, value)
        }

    var noAnimScrollPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.noAnimScrollPage, false)
        // W4-5.16（D3）：统一「翻页设置」页需要可写入口（原只有 getter，设置项无法从 UI 修改）
        set(value) = appCtx.putPrefBoolean(PreferKey.noAnimScrollPage, value)

    const val defaultSpeechRate = 5

    /** R6：云端备份保留数量默认值（可回滚 5 份） */
    const val DEFAULT_WEBDAV_BACKUP_RETAIN = 5

    var ttsSpeechRate: Int
        get() = appCtx.getPrefInt(PreferKey.ttsSpeechRate, defaultSpeechRate)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsSpeechRate, value)
        }

    var ttsTimer: Int
        get() = appCtx.getPrefInt(PreferKey.ttsTimer, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsTimer, value)
        }

    val speechRatePlay: Int get() = if (ttsFlowSys) defaultSpeechRate else ttsSpeechRate

    var chineseConverterType: Int
        get() = appCtx.getPrefInt(PreferKey.chineseConverterType)
        set(value) {
            appCtx.putPrefInt(PreferKey.chineseConverterType, value)
        }

    var systemTypefaces: Int
        get() = appCtx.getPrefInt(PreferKey.systemTypefaces)
        set(value) {
            appCtx.putPrefInt(PreferKey.systemTypefaces, value)
        }

    var uiFontPath: String
        get() = appCtx.getPrefString(ThemeRuntimeKeys.uiFontPath(isNightTheme)).orEmpty()
        set(value) {
            appCtx.putPrefString(ThemeRuntimeKeys.uiFontPath(isNightTheme), value)
        }

    var titleFontPath: String
        get() = appCtx.getPrefString(ThemeRuntimeKeys.titleFontPath(isNightTheme)).orEmpty()
        set(value) {
            appCtx.putPrefString(ThemeRuntimeKeys.titleFontPath(isNightTheme), value)
        }

    var uiFontColor: String
        // A3.4a：getter 返回「运行时派生生效值」（撞色防护后）；用户原值仍存 pref，禁止回写派生值
        get() = ThemeConfig.effectiveUiFontColor(appCtx, isNightTheme)
        set(value) {
            appCtx.putPrefString(ThemeRuntimeKeys.uiFontColor(isNightTheme), value)
            ThemeConfig.invalidateEffectiveFontColorCache()
        }

    var titleFontColor: String
        // A3.4a：getter 返回「运行时派生生效值」（撞色防护后）
        get() = ThemeConfig.effectiveTitleFontColor(appCtx, isNightTheme)
        set(value) {
            appCtx.putPrefString(ThemeRuntimeKeys.titleFontColor(isNightTheme), value)
            ThemeConfig.invalidateEffectiveFontColorCache()
        }

    var bookCoverShadow: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.bookCoverShadow, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.bookCoverShadow, value)
        }

    var elevation: Int
        get() = if (isEInkMode) 0 else appCtx.getPrefInt(
            PreferKey.barElevation,
            AppConst.sysElevation
        )
        set(value) {
            appCtx.putPrefInt(PreferKey.barElevation, value)
        }

    var frostedGlassLevel: Int
        get() = appCtx.getPrefInt(PreferKey.frostedGlassLevel, 70).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.frostedGlassLevel, value.coerceIn(0, 100))
        }

    var uiCornerScale: Float
        get() = appCtx.getPrefString(ThemeRuntimeKeys.uiCornerScale(isNightTheme), "1")
            ?.toFloatOrNull()
            ?.coerceIn(0f, 3f)
            ?: 1f
        set(value) {
            appCtx.putPrefString(ThemeRuntimeKeys.uiCornerScale(isNightTheme), value.coerceIn(0f, 3f).toPlainScale())
        }

    var uiLayoutAlpha: Int
        get() = appCtx.getPrefInt(
            ThemeRuntimeKeys.uiLayoutAlpha(isNightTheme),
            appCtx.getPrefInt(PreferKey.uiCornerEffectLevel, 100)
        ).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(ThemeRuntimeKeys.uiLayoutAlpha(isNightTheme), value.coerceIn(0, 100))
        }

    var dialogAlpha: Int
        get() = appCtx.getPrefInt(ThemeRuntimeKeys.dialogAlpha(isNightTheme), 100).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(ThemeRuntimeKeys.dialogAlpha(isNightTheme), value.coerceIn(0, 100))
        }

    // C6 审计（2026-09-22）：原两个 @Deprecated("Use uiLayoutAlpha") 属性
    // `uiCornerEffectMode`（getter 恒返回 "solid"、setter 仅写死键）与
    // `uiCornerEffectLevel`（转发 uiLayoutAlpha）在全仓（含 modules/）**零调用** ⇒ 删除死件。
    // 保留的常量：`PreferKey.uiCornerEffectLevel` 仍被 ThemeConfig / ThemeUiPalette /
    // ThemeManageActivity / 上方 uiLayoutAlpha 的旧值回落使用；`PreferKey.uiCornerEffectMode`
    // 属偏好键数据契约（旧数据兼容），不随属性一并删。

    /**
     * E3（2026-12-13）：由 `val` 改为 `var` 并补 setter —— 该键此前只有 getter，
     * 设置页切换「搜索框圆角跟随全局」无法落盘（只能靠其它入口写），表现为「开关点了没反应」。
     * 写入当前日夜对应键（setter 与 [uiCornerScale] 等既有模式一致，不在此处做刷新）。
     */
    var uiCornerSearchFollow: Boolean
        get() = appCtx.getPrefBoolean(ThemeRuntimeKeys.uiCornerSearchFollow(isNightTheme), false)
        set(value) {
            appCtx.putPrefBoolean(ThemeRuntimeKeys.uiCornerSearchFollow(isNightTheme), value)
        }

    var liquidGlassLevel: Int
        get() = appCtx.getPrefInt(PreferKey.liquidGlassLevel, 68).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.liquidGlassLevel, value.coerceIn(0, 100))
        }

    var bottomBarEffectMode: String
        get() = appCtx.getPrefString(PreferKey.bottomBarEffectMode, "glass")
            ?.takeIf { it in setOf("glass", "frosted", "solid") }
            ?: "glass"
        set(value) {
            appCtx.putPrefString(
                PreferKey.bottomBarEffectMode,
                value.takeIf { it in setOf("glass", "frosted", "solid") } ?: "glass"
            )
        }

    /**
     * 底栏是否在图标下显示文字（用户裁定 2026-12-13：默认关闭，保持原有 icon-only 观感）。
     *
     * 读写链路：设置入口只经 `AppSettingsKernel.bottomBarShowLabelsSave`（G-77），
     * 字段本身由 `putPrefBoolean` 落盘、`onSharedPreferenceChanged` 回灌（与其他外观开关同径）。
     */
    var bottomBarShowLabels: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.bottomBarShowLabels, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.bottomBarShowLabels, value)
        }

    /**
     * 主界面底栏四栏目点击切换动画开关（默认开启）。
     *
     * 只读查询：设置入口统一经 `AppSettingsKernel.mainTabSwitchAnimationSave` 落盘（G-77），
     * 点击切换时实时读取，改开关无需重建界面。
     */
    val mainTabSwitchAnimation: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mainTabSwitchAnimation, true)

    var bottomBarLayoutMode: String
        get() = appCtx.getPrefString(PreferKey.bottomBarLayoutMode, "floating")
            ?.takeIf { it in setOf("floating", "sidebar", "standard") }
            ?: "floating"
        set(value) {
            appCtx.putPrefString(
                PreferKey.bottomBarLayoutMode,
                value.takeIf { it in setOf("floating", "sidebar", "standard") } ?: "floating"
            )
        }

    var bottomBarSidebarGravity: String
        get() = appCtx.getPrefString(PreferKey.bottomBarSidebarGravity, "start")
            ?.takeIf { it in setOf("start", "end") }
            ?: "start"
        set(value) {
            appCtx.putPrefString(
                PreferKey.bottomBarSidebarGravity,
                value.takeIf { it in setOf("start", "end") } ?: "start"
            )
        }

    // 默认 true：底栏悬浮搜索按钮删除后（用户裁决 2026-09-27），顶栏搜索成为「书架 / 我的」
    // 两模式的搜索入口 ⇒ 默认必须可见，否则用户无从搜索（用户仍可在顶栏包里关掉）。
    var defaultTopBarShowSearch: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.defaultTopBarShowSearch, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.defaultTopBarShowSearch, value)

    // 🔴 已删除 `floatingBottomBarHideSearch`（随底栏悬浮搜索按钮一并移除）

    // REQ-12 / tasks 2.3：订阅正文含 <video> 时自动转内置播放器（默认开启；键名禁改）
    var rssAutoVideoToPlayer: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.rssAutoVideoToPlayer, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.rssAutoVideoToPlayer, value)

    // W2 / REQ-14 / AD-05：视频嗅探赛马化（默认开启；关闭即回落原串行链 ⇒ 零回归回滚点）
    var sniffRaceEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.sniffRaceEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.sniffRaceEnabled, value)

    // SD-02：无 kid 时是否启用流式解密（默认关闭 ⇒ 走下载解密的本地明文，零设备依赖）。
    var cencStreamingDecryptEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.cencStreamingDecrypt, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.cencStreamingDecrypt, value)

    // P1（2026-11-25 真机）：有 kid 时是否优先 DRM/ClearKey。默认关闭 ⇒ 下载 + 本地解密。
    // 背景：真机 `isClearKeySupported()` 为 true，但 DRM 会话构建抛 IllegalStateException，
    // ExoPlayer 以 1004 终止；本地解密通路在真机已实证可播。
    var cencDrmPreferred: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.cencDrmPreferred, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.cencDrmPreferred, value)

    // W7 8.2 / REQ-30：文章级离线预取（默认关闭）。
    // 开启后打开文章即把该文章全部图片逐条 `downloadOnly` 落到 Glide 磁盘缓存，
    // 口径固定为「并发 2 / 单文章 ≤200 张 / 单张失败不阻塞」（见 ImageCanvasViewModel.prefetchArticleImages）。
    var imageArticlePrefetch: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.imageArticlePrefetch, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.imageArticlePrefetch, value)

    var readUrlInBrowser: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readUrlOpenInBrowser)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readUrlOpenInBrowser, value)
        }

    private fun Float.toPlainScale(): String {
        return if (this % 1f == 0f) {
            this.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", this).trimEnd('0').trimEnd('.')
        }
    }

    var exportCharset: String
        get() {
            val c = appCtx.getPrefString(PreferKey.exportCharset)
            if (c.isNullOrBlank()) {
                return "UTF-8"
            }
            return c
        }
        set(value) {
            appCtx.putPrefString(PreferKey.exportCharset, value)
        }

    var exportUseReplace: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportUseReplace, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportUseReplace, value)
        }

    var exportToWebDav: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportToWebDav)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportToWebDav, value)
        }
    var exportNoChapterName: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportNoChapterName)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportNoChapterName, value)
        }

    // 是否启用自定义导出 default->false
    var enableCustomExport: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.enableCustomExport, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableCustomExport, value)
        }

    var exportType: Int
        get() = appCtx.getPrefInt(PreferKey.exportType)
        set(value) {
            appCtx.putPrefInt(PreferKey.exportType, value)
        }
    var exportPictureFile: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exportPictureFile, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exportPictureFile, value)
        }

    var parallelExportBook: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.parallelExportBook, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.parallelExportBook, value)
        }

    /**
     * B1·R5：翻页动画速度档位（0=慢 / 1=标准 / 2=快 / 3=极快；毫秒映射见 [io.legado.app.utils.PageTurnAnimSpeed]）。
     * 读侧 `coerceIn(0, 3)` 兜底非法值 ⇒ 新装/异常数据恒回落标准档（300ms）。
     */
    var pageTurnAnimSpeedTier: Int
        get() = appCtx.getPrefInt(PreferKey.pageTurnAnimSpeed, io.legado.app.utils.PageTurnAnimSpeed.DEFAULT_TIER)
            .coerceIn(0, io.legado.app.utils.PageTurnAnimSpeed.tierCount - 1)
        set(value) {
            appCtx.putPrefInt(PreferKey.pageTurnAnimSpeed, value)
        }

    var changeSourceCheckAuthor: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceCheckAuthor)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceCheckAuthor, value)
        }

    var ttsEngine: String?
        get() = appCtx.getPrefString(PreferKey.ttsEngine)
        set(value) {
            appCtx.putPrefString(PreferKey.ttsEngine, value)
        }

    var webPort: Int
        get() = appCtx.getPrefInt(PreferKey.webPort, 1122)
        set(value) {
            appCtx.putPrefInt(PreferKey.webPort, value)
        }

    var tocUiUseReplace: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.tocUiUseReplace)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.tocUiUseReplace, value)
        }

    /** NF-04：正文页码/翻页提示清洗（默认开；关闭后与现状完全一致） */
    var cleanPageNoise: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.cleanPageNoise, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.cleanPageNoise, value)
        }

    /** NF-08：语义段落修复（默认开；关闭后与改造前逐字节一致） */
    var semanticParagraphMerge: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.semanticParagraphMerge, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.semanticParagraphMerge, value)
        }

    /** W4-5.6（R-NS-05）：阅读时叠加 AI 校对 diff（默认关；关闭即与改造前逐字节一致） */
    var proofreadOverlay: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.proofreadOverlay)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.proofreadOverlay, value)
        }

    /** W4-5.7（R-NS-06）：每日 AI 预算（分；0 = 不限，默认不限 ⇒ 升级前后行为一致） */
    var aiBudgetDailyCents: Int
        get() = appCtx.getPrefInt(PreferKey.aiBudgetDailyCents)
        set(value) {
            appCtx.putPrefInt(PreferKey.aiBudgetDailyCents, value)
        }

    /** W4-5.7（R-NS-06）：单本书 AI 预算（分；0 = 不限） */
    var aiBudgetBookCents: Int
        get() = appCtx.getPrefInt(PreferKey.aiBudgetBookCents)
        set(value) {
            appCtx.putPrefInt(PreferKey.aiBudgetBookCents, value)
        }

    /** W4-5.7（R-NS-06）：输入单价（分/百万 token）；两档都为 0 时无法算钱，预算不会触发 */
    var aiPriceInputCentsPerMTok: Int
        get() = appCtx.getPrefInt(PreferKey.aiPriceInputCentsPerMTok)
        set(value) {
            appCtx.putPrefInt(PreferKey.aiPriceInputCentsPerMTok, value)
        }

    /** W4-5.7（R-NS-06）：输出单价（分/百万 token） */
    var aiPriceOutputCentsPerMTok: Int
        get() = appCtx.getPrefInt(PreferKey.aiPriceOutputCentsPerMTok)
        set(value) {
            appCtx.putPrefInt(PreferKey.aiPriceOutputCentsPerMTok, value)
        }

    /** NF-06：阅读页窗口四角跟随屏幕圆角（默认开；直角屏/平板/分屏下策略自动不裁切） */
    var readScreenCorner: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readScreenCorner, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readScreenCorner, value)
        }

    var tocCountWords: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.tocCountWords, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.tocCountWords, value)
        }

    var enableReadRecord: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.enableReadRecord, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableReadRecord, value)
        }

    val autoChangeSource: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoChangeSource, true)

    var changeSourceLoadInfo: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceLoadInfo)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceLoadInfo, value)
        }

    var changeSourceLoadToc: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceLoadToc)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceLoadToc, value)
        }

    var changeSourceLoadWordCount: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.changeSourceLoadWordCount)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.changeSourceLoadWordCount, value)
        }

    var openBookInfoByClickTitle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.openBookInfoByClickTitle, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.openBookInfoByClickTitle, value)
        }

    var autoRefreshMediaToc: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoRefreshMediaToc, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.autoRefreshMediaToc, value)
        }

    var showBookshelfFastScroller: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showBookshelfFastScroller, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showBookshelfFastScroller, value)
        }

    var fastScrollerTouchTargetDp: Int
        get() = appCtx.getPrefInt(
            PreferKey.fastScrollerTouchTargetDp,
            DEFAULT_FAST_SCROLLER_TOUCH_TARGET_DP
        ).coerceIn(MIN_FAST_SCROLLER_TOUCH_TARGET_DP, MAX_FAST_SCROLLER_TOUCH_TARGET_DP)
        set(value) {
            appCtx.putPrefInt(
                PreferKey.fastScrollerTouchTargetDp,
                value.coerceIn(MIN_FAST_SCROLLER_TOUCH_TARGET_DP, MAX_FAST_SCROLLER_TOUCH_TARGET_DP)
            )
        }

    var contentSelectSpeakMod: Int
        get() = appCtx.getPrefInt(PreferKey.contentSelectSpeakMod)
        set(value) {
            appCtx.putPrefInt(PreferKey.contentSelectSpeakMod, value)
        }

    var batchChangeSourceDelay: Int
        get() = appCtx.getPrefInt(PreferKey.batchChangeSourceDelay)
        set(value) {
            appCtx.putPrefInt(PreferKey.batchChangeSourceDelay, value)
        }

    val importKeepName get() = appCtx.getPrefBoolean(PreferKey.importKeepName)
    val importKeepGroup get() = appCtx.getPrefBoolean(PreferKey.importKeepGroup)
    var importKeepEnable: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.importKeepEnable, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.importKeepEnable, value)
        }
    var importShowComment: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.importShowComment, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.importShowComment, value)
        }

    val clickImgWay: String?
        get() = appCtx.getPrefString(PreferKey.clickImgWay)

    var preDownloadNum
        get() = appCtx.getPrefInt(PreferKey.preDownloadNum, 2)
        set(value) {
            appCtx.putPrefInt(PreferKey.preDownloadNum, value)
        }

    /** R-SRV-02：自动缓存仅 WiFi（默认关 ⇒ 与升级前行为一致） */
    var autoCacheWifiOnly = appCtx.getPrefBoolean(PreferKey.autoCacheWifiOnly)
        set(value) {
            field = value
            appCtx.putPrefBoolean(PreferKey.autoCacheWifiOnly, value)
        }

    /** R-SRV-02：自动缓存仅充电时（默认关） */
    var autoCacheChargingOnly = appCtx.getPrefBoolean(PreferKey.autoCacheChargingOnly)
        set(value) {
            field = value
            appCtx.putPrefBoolean(PreferKey.autoCacheChargingOnly, value)
        }

    /** R-SRV-02：低电量阈值（默认 20，与 Exo2MediaPlayer 的电量口径一致） */
    var autoCacheBatteryFloor = appCtx.getPrefInt(PreferKey.autoCacheBatteryFloor, 20)
        set(value) {
            field = value.coerceIn(0, 100)
            appCtx.putPrefInt(PreferKey.autoCacheBatteryFloor, field)
        }

    /** R-INK-02：WebDAV 允许明文传输（默认 false ⇒ 只接受 https/davs） */
    var webDavAllowCleartext = appCtx.getPrefBoolean(PreferKey.webDavAllowCleartext)
        set(value) {
            field = value
            appCtx.putPrefBoolean(PreferKey.webDavAllowCleartext, value)
        }

    val syncBookProgress get() = appCtx.getPrefBoolean(PreferKey.syncBookProgress, true)

    val syncBookProgressPlus get() = appCtx.getPrefBoolean(PreferKey.syncBookProgressPlus, false)

    val mediaButtonOnExit get() = appCtx.getPrefBoolean("mediaButtonOnExit", true)

    val readAloudByMediaButton
        get() = appCtx.getPrefBoolean(PreferKey.readAloudByMediaButton, false)

    var readAloudFloatingFontSize: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudFloatingFontSize, 20).coerceIn(14, 34)
        set(value) = appCtx.putPrefInt(PreferKey.readAloudFloatingFontSize, value.coerceIn(14, 34))

    var readAloudFloatingBackgroundAlpha: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudFloatingBackgroundAlpha, 92).coerceIn(0, 100)
        set(value) = appCtx.putPrefInt(
            PreferKey.readAloudFloatingBackgroundAlpha,
            value.coerceIn(0, 100)
        )

    var readAloudFloatingHeightPercent: Int
        get() = appCtx.getPrefInt(PreferKey.readAloudFloatingHeightPercent, 58).coerceIn(15, 90)
        set(value) = appCtx.putPrefInt(
            PreferKey.readAloudFloatingHeightPercent,
            value.coerceIn(15, 90)
        )

    val replaceEnableDefault get() = appCtx.getPrefBoolean(PreferKey.replaceEnableDefault, true)

    val webDavDir get() = appCtx.getPrefString(PreferKey.webDavDir, "legado")

    val cloudStorageType get() = appCtx.getPrefString(PreferKey.cloudStorageType, "WEBDAV")

    val s3Endpoint get() = appCtx.getPrefString(PreferKey.s3Endpoint)

    val s3Region get() = appCtx.getPrefString(PreferKey.s3Region, "us-east-1")

    val s3Bucket get() = appCtx.getPrefString(PreferKey.s3Bucket)

    val s3Prefix get() = appCtx.getPrefString(PreferKey.s3Prefix, "legado")

    val s3AccessKey get() = appCtx.getPrefString(PreferKey.s3AccessKey)

    val s3SecretKey get() = appCtx.getPrefString(PreferKey.s3SecretKey)

    val s3SessionToken get() = appCtx.getPrefString(PreferKey.s3SessionToken)

    val s3Containers get() = appCtx.getPrefString(PreferKey.s3Containers)

    val s3ContainerSelections get() = appCtx.getPrefString(PreferKey.s3ContainerSelections)

    var autoSwitchS3Container
        get() = appCtx.getPrefBoolean(PreferKey.autoSwitchS3Container, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.autoSwitchS3Container, value)

    val webDavDeviceName get() = appCtx.getPrefString(PreferKey.webDavDeviceName, Build.MODEL)

    var syncThemePackages
        get() = appCtx.getPrefBoolean(PreferKey.syncThemePackages, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.syncThemePackages, value)

    val recordHeapDump get() = appCtx.getPrefBoolean(PreferKey.recordHeapDump, false)

    val loadCoverOnlyWifi get() = appCtx.getPrefBoolean(PreferKey.loadCoverOnlyWifi, false)

    val showAddToShelfAlert get() = appCtx.getPrefBoolean(PreferKey.showAddToShelfAlert, true)

    val ignoreAudioFocus get() = appCtx.getPrefBoolean(PreferKey.ignoreAudioFocus, false)

    var pauseReadAloudWhilePhoneCalls
        get() = appCtx.getPrefBoolean(PreferKey.pauseReadAloudWhilePhoneCalls, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.pauseReadAloudWhilePhoneCalls, value)

    val onlyLatestBackup get() = appCtx.getPrefBoolean(PreferKey.onlyLatestBackup, true)

    val autoCheckNewBackup get() = appCtx.getPrefBoolean(PreferKey.autoCheckNewBackup, true)

    val defaultHomePage get() = appCtx.getPrefString(PreferKey.defaultHomePage, "bookshelf")

    val updateToVariant get() = appCtx.getPrefString(PreferKey.updateToVariant, "default_version")

    val streamReadAloudAudio get() = appCtx.getPrefBoolean(PreferKey.streamReadAloudAudio, false)

    val doublePageHorizontal: String?
        get() = appCtx.getPrefString(PreferKey.doublePageHorizontal)

    /**
     * EPUB 阅读引擎。
     *
     * **默认 `core`（2026-10-13 起，epub-md-rich-rendering 阶段 5.1）**：富管线（离屏 WebView 保真布局
     * → canvas 上屏）保留出版方样式（标题/加粗/斜体/字色/引用/列表/缩进/图片）并让阅读器字号、
     * 行高、左右安全区生效；`text`（纯文本转换，出版方样式全丢）保留为**一键回退**。
     * 切换依据：①分类误判与布局 NPE 两个阻断缺陷已修（`issues-found.md` 第 15 条）；
     * ②12 本多样化/异常 EPUB 的 L3 语料 **12/12 PASS**（零 FATAL、零降级、五态分类全对）；
     * ③XB.2 性能预算：内存与冷启动劣化均 ≤10%（无性能理由留在旧引擎）。
     */
    var epubReadEngine: String
        get() = appCtx.getPrefString(PreferKey.epubReadEngine, EPUB_READ_ENGINE_CORE) ?: EPUB_READ_ENGINE_CORE
        set(value) = appCtx.putPrefString(PreferKey.epubReadEngine, value)

    val useExperimentalEpubCore: Boolean
        get() = epubReadEngine == EPUB_READ_ENGINE_CORE

    var epubCoreScheduleMode: String
        get() = appCtx.getPrefString(PreferKey.epubCoreScheduleMode, "normal") ?: "normal"
        set(value) = appCtx.putPrefString(PreferKey.epubCoreScheduleMode, value)

    /**
     * 文本富渲染开关（epub-md-rich-rendering 阶段 3.2）。
     *
     * **默认 true（AOAdapt，理由）**：md 是我方**新增**格式，不存在"旧行为被改变"的回归面
     * （此前 md 根本不被支持）；且分流只在**真含富渲染元素**时才切换渲染面
     * （普通 md 章节仍走 canvas 快路径），重运行时（mermaid 2.4MB）也只在含 mermaid 时才读。
     * 关掉即回落 canvas 的 `<usehtml>` HTML 渲染（可用但无 mermaid/公式/代码高亮），
     * 是**可用的降级**而非功能消失。
     */
    var mdRichRender: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mdRichRender, ReaderFeatureDefaults.MD_RICH_RENDER)
        set(value) = appCtx.putPrefBoolean(PreferKey.mdRichRender, value)

    /**
     * 当前应用的**阅读页面模板** id（epub-md-rich-rendering 阶段 4.8a）。
     *
     * 空串 = 「跟随主题」（默认值，见 [ReaderFeatureDefaults.READER_TEMPLATE_ID]）：
     * 按当前日夜取默认款（浅色→素笺 / 暗色→霓虹夜行），实际生效 id 由
     * `ReaderTemplateSelection.resolveId(...)` 解析（选中的模板被删除时回落主题默认，
     * 不会出现"白屏无模板"）。
     */
    var readerTemplate: String
        get() = appCtx.getPrefString(PreferKey.readerTemplate, ReaderFeatureDefaults.READER_TEMPLATE_ID)
            ?: ReaderFeatureDefaults.READER_TEMPLATE_ID
        set(value) = appCtx.putPrefString(PreferKey.readerTemplate, value)

    /**
     * 阅读页面模板**整体开关**（epub-md-rich-rendering 阶段 4.9）。
     *
     * 关闭 ⇒ 文本类内容完全走既有 canvas 路径（等同没有模板系统、无残留）；
     * 默认值见 [ReaderFeatureDefaults.READER_TEMPLATE_ENABLED]（当前为 false，理由在该常量处）。
     */
    var readerTemplateEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readerTemplateEnabled, ReaderFeatureDefaults.READER_TEMPLATE_ENABLED)
        set(value) = appCtx.putPrefBoolean(PreferKey.readerTemplateEnabled, value)

    /**
     * 模板**装饰强度**（epub-md-rich-rendering 阶段 4.8d / TPL-17②）。
     *
     * 取值 0=无 / 1=轻 / 2=中 / 3=强；**读时归一**（越界与非法值落回默认"中"），
     * 使"存了脏值"不会让装饰消失或无限放大（同 4.6 既有偏好文件的容错口径）。
     */
    var readerTemplateDecoration: Int
        get() = ReaderTemplateDecorationPolicy.Intensity.fromLevel(
            appCtx.getPrefInt(PreferKey.readerTemplateDecoration, ReaderFeatureDefaults.READER_TEMPLATE_DECORATION)
        ).level
        set(value) = appCtx.putPrefInt(
            PreferKey.readerTemplateDecoration,
            ReaderTemplateDecorationPolicy.Intensity.fromLevel(value).level
        )

    /**
     * 模板**专注模式**（阶段 4.8d / TPL-17③）：开启 ⇒ 隐藏全部页面装饰，只留正文。
     *
     * 与装饰强度**正交**：专注模式优先级更高（强度设置被临时覆盖而非改写），
     * 关闭专注即回到用户先前选定的强度（纯策略见 `ReaderTemplateDecorationPolicy.decide`）。
     */
    var readerTemplateFocusMode: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readerTemplateFocusMode, ReaderFeatureDefaults.READER_TEMPLATE_FOCUS_MODE)
        set(value) = appCtx.putPrefBoolean(PreferKey.readerTemplateFocusMode, value)

    /**
     * EPUB 首屏加载模板**当前选定 id**（reader-theme-family 3.12）。
     *
     * 空串 = 默认内置第一套（哨兵见 [ReaderFeatureDefaults.LOADING_TEMPLATE_ID]）；
     * 若指向的模板已被删除，由 `EpubLoadingTemplateManager.selected()` 回落默认 ——
     * 不会出现"开书时首屏无模板/白屏"。
     */
    var epubLoadingTemplate: String
        get() = appCtx.getPrefString(PreferKey.epubLoadingTemplate, ReaderFeatureDefaults.LOADING_TEMPLATE_ID)
            ?: ReaderFeatureDefaults.LOADING_TEMPLATE_ID
        set(value) = appCtx.putPrefString(PreferKey.epubLoadingTemplate, value)

    /** 自定义首屏加载模板库（JSON 数组文本）；内置三套为常量，**不进本键**。 */
    var epubLoadingTemplates: String
        get() = appCtx.getPrefString(PreferKey.epubLoadingTemplates, "").orEmpty()
        set(value) = appCtx.putPrefString(PreferKey.epubLoadingTemplates, value)

    /**
     * R39.2：首屏效果开关。
     *
     * 默认 `true`（保持已配置用户既有行为）；关闭后进入阅读器不播放首屏加载模板，
     * 与欢迎页的 `welcomeShowTime = 0` 语义独立、互不干扰。
     */
    var epubLoadingEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.epubLoadingEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.epubLoadingEnabled, value)

    val progressBarBehavior: String?
        get() = appCtx.getPrefString(PreferKey.progressBarBehavior, "page")

    val keyPageOnLongPress
        get() = appCtx.getPrefBoolean(PreferKey.keyPageOnLongPress, false)

    val volumeKeyPage
        get() = appCtx.getPrefBoolean(PreferKey.volumeKeyPage, true)

    val volumeKeyPageOnPlay
        get() = appCtx.getPrefBoolean(PreferKey.volumeKeyPageOnPlay, true)

    val mouseWheelPage
        get() = appCtx.getPrefBoolean(PreferKey.mouseWheelPage, true)

    val paddingDisplayCutouts
        get() = appCtx.getPrefBoolean(PreferKey.paddingDisplayCutouts, false)

    var searchScope: String
        get() = appCtx.getPrefString("searchScope") ?: ""
        set(value) {
            appCtx.putPrefString("searchScope", value)
        }

    var searchGroup: String
        get() = appCtx.getPrefString("searchGroup") ?: ""
        set(value) {
            appCtx.putPrefString("searchGroup", value)
        }

    var pageTouchSlop: Int
        get() = appCtx.getPrefInt(PreferKey.pageTouchSlop, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.pageTouchSlop, value)
        }

    var pageTouchClick: Int
        get() = appCtx.getPrefInt(PreferKey.pageTouchClick, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.pageTouchClick, value)
        }

    var bookshelfSort: Int
        get() = appCtx.getPrefInt(PreferKey.bookshelfSort, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.bookshelfSort, value)
        }

    fun getBookSortByGroupId(groupId: Long): Int {
        return appDb.bookGroupDao.getByID(groupId)?.getRealBookSort()
            ?: bookshelfSort
    }

    private fun getPrefUserAgent(): String {
        val ua = appCtx.getPrefString(PreferKey.userAgent)
        if (ua.isNullOrBlank()) {
            return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + BuildConfig.Cronet_Main_Version + " Safari/537.36"
        }
        return ua
    }

    var bitmapCacheSize: Int
        get() = appCtx.getPrefInt(PreferKey.bitmapCacheSize, 50)
        set(value) {
            appCtx.putPrefInt(PreferKey.bitmapCacheSize, value)
        }

    var imageRetainNum: Int
        get() = appCtx.getPrefInt(PreferKey.imageRetainNum, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.imageRetainNum, value)
        }

    var showReadTitleBarAddition: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showReadTitleAddition, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showReadTitleAddition, value)
        }
    var readBarStyleFollowPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readBarStyleFollowPage, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readBarStyleFollowPage, value)
        }
    var readScrollFollowBackground: Boolean
        get() = ReadBookConfig.durConfig.curReadScrollFollowBackground()
        set(value) {
            ReadBookConfig.durConfig.setCurReadScrollFollowBackground(value)
        }
    var readMenuAlpha: Int
        get() = appCtx.getPrefInt(PreferKey.readMenuAlpha, 100).coerceIn(35, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.readMenuAlpha, value.coerceIn(35, 100))
        }

    var sourceEditMaxLine: Int
        get() {
            val maxLine = appCtx.getPrefInt(PreferKey.sourceEditMaxLine, Int.MAX_VALUE)
            if (maxLine < 10) {
                return Int.MAX_VALUE
            }
            return maxLine
        }
        set(value) {
            appCtx.putPrefInt(PreferKey.sourceEditMaxLine, value)
        }

    /**
     * R6：WebDAV 云端备份自动清理的保留数量（0 = 关闭自动清理）。
     * 设置项以字符串存储（复用 choice 设置行的 valuesRes），故读取时容错解析。
     */
    var webDavBackupRetainCount: Int
        get() = appCtx.getPrefString(PreferKey.webDavBackupRetainCount)
            ?.toIntOrNull() ?: DEFAULT_WEBDAV_BACKUP_RETAIN
        set(value) = appCtx.putPrefString(
            PreferKey.webDavBackupRetainCount,
            value.coerceAtLeast(0).toString()
        )

    /**
     * R8：EPUB 导出时是否把当前阅读样式快照写入 `Styles/main.css`。默认开启；
     * 关闭后导出产物与旧版一致（便于排查样式相关反馈）。
     */
    var epubIncludeReaderStyle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.epubIncludeReaderStyle, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.epubIncludeReaderStyle, value)
        }

    /**
     * R1：眼动翻页开关（实验性；默认关闭，仅用户主动开启后才会加载模型并打开摄像头）。
     */
    var eyePageTurnEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.eyePageTurnEnabled, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.eyePageTurnEnabled, value)
        }

    /**
     * R9：本地书导入后自动上传 WebDAV（只传文件、不改 origin）。默认关闭，避免无感上传。
     */
    var autoUploadLocalBookToWebDav: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.autoUploadLocalBookToWebDav, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.autoUploadLocalBookToWebDav, value)
        }

    var audioPlayUseWakeLock: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.audioPlayWakeLock)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.audioPlayWakeLock, value)
        }

    /**
     * R13：听书跳过静音。默认关闭（有声书/播客常有刻意停顿，默认开启会破坏演绎节奏）。
     */
    var audioSkipSilence: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.audioSkipSilence, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.audioSkipSilence, value)
        }

    var brightnessVwPos: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.brightnessVwPos)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.brightnessVwPos, value)
        }

    fun detectClickArea() {
        if (clickActionTL * clickActionTC * clickActionTR
            * clickActionML * clickActionMC * clickActionMR
            * clickActionBL * clickActionBC * clickActionBR != 0
        ) {
            appCtx.putPrefInt(PreferKey.clickActionMC, 0)
            appCtx.toastOnUi("当前没有配置菜单区域,自动恢复中间区域为菜单.")
        }
    }

    //跳转到漫画界面不使用富文本模式
    val showMangaUi: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showMangaUi, true)

    //禁用漫画缩放（默认 false：新装/未改配置用户开箱即可缩放；书籍级 mangaDisableScale 覆盖语义不变）
    var disableMangaScale: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.disableMangaScale, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableMangaScale, value)
        }

    //音量键翻页（漫画页；默认 true 保持既有行为；关闭后音量键交回系统）
    var mangaVolumeKeyPage: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mangaVolumeKeyPage, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.mangaVolumeKeyPage, value)
        }

    var disableMangaPageAnim: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.disableMangaPageAnim, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableMangaPageAnim, value)
        }

    //漫画预加载数量
    var mangaPreDownloadNum
        get() = appCtx.getPrefInt(PreferKey.mangaPreDownloadNum, 10)
        set(value) {
            appCtx.putPrefInt(PreferKey.mangaPreDownloadNum, value)
        }

    /**
     * R-01：段落阅读模式（默认关闭）。
     *
     * 开启后阅读页用段落流（RecyclerView）替代 Canvas 分页；进度仍按章节内字符偏移保存，
     * 两种模式可随时互切且不丢进度。仅对文本阅读生效（EPUB/富渲染/漫画面不受影响）。
     */
    var paragraphMode: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.paragraphMode, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.paragraphMode, value)
        }

    /**
     * T0-04：登录头严格作用域（默认关）。
     *
     * 开启后：登录页跳转到**非书源注册域**时，凭据类头（cookie/token/authorization…）不再外发；
     * 默认关 ⇒ 请求头与改造前完全一致（零行为变化）。跨域检测结果另写 WARN 网络日志（只记指纹）。
     */
    var loginHeaderScopeStrict: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.loginHeaderScopeStrict, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.loginHeaderScopeStrict, value)
        }

    /**
     * M-01：漫画缺图/缺章时尝试从其它书源补齐（默认开启）。
     *
     * 仅在当前源解析出 0 图且非卷时触发，单次总超时 8s、最多 3 个候选源、失败冷却 1 小时。
     */
    var mangaMultiSourceFill: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mangaMultiSourceFill, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.mangaMultiSourceFill, value)
        }

    /**
     * T1-36：漫画长图分条加载（默认开启）。
     *
     * 开启后超过 3 屏高的单页图片按 4MB/条切分解码（内存峰值显著下降）；
     * 关闭 = 整图解码（与改造前行为一致，用于故障回退）。
     */
    var mangaLongImageSplit: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.mangaLongImageSplit, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.mangaLongImageSplit, value)
        }

    //点击翻页
    var disableClickScroll
        get() = appCtx.getPrefBoolean(PreferKey.disableClickScroll, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableClickScroll, value)
        }

    //漫画滚动速度
    var mangaAutoPageSpeed
        get() = appCtx.getPrefInt(PreferKey.mangaAutoPageSpeed, 3)
        set(value) {
            appCtx.putPrefInt(PreferKey.mangaAutoPageSpeed, value)
        }

    //漫画页脚配置
    var mangaFooterConfig
        get() = appCtx.getPrefString(PreferKey.mangaFooterConfig, "")
        set(value) {
            appCtx.putPrefString(PreferKey.mangaFooterConfig, value)
        }

    //漫画水平滚动
    var enableMangaHorizontalScroll
        get() = appCtx.getPrefBoolean(PreferKey.enableMangaHorizontalScroll, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableMangaHorizontalScroll, value)
        }

    var mangaColorFilter
        get() = appCtx.getPrefString(PreferKey.mangaColorFilter, "")
        set(value) {
            appCtx.putPrefString(PreferKey.mangaColorFilter, value)
        }

    //禁用漫画内标题
    var hideMangaTitle
        get() = appCtx.getPrefBoolean(PreferKey.hideMangaTitle, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.hideMangaTitle, value)
        }

    //开启墨水屏模式
    var enableMangaEInk
        get() = appCtx.getPrefBoolean(PreferKey.enableMangaEInk, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableMangaEInk, value)
        }

    var mangaEInkThreshold
        get() = appCtx.getPrefInt(PreferKey.mangaEInkThreshold, 150)
        set(value) {
            appCtx.putPrefInt(PreferKey.mangaEInkThreshold, value)
        }

    var disableHorizontalPageSnap
        get() = appCtx.getPrefBoolean(PreferKey.disableHorizontalPageSnap, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.disableHorizontalPageSnap, value)
        }

    var enableMangaGray
        get() = appCtx.getPrefBoolean(PreferKey.enableMangaGray, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.enableMangaGray, value)
        }

    var welcomeImage
        get() = appCtx.getPrefString(PreferKey.welcomeImage)
        set(value) {
            appCtx.putPrefString(PreferKey.welcomeImage, value)
        }

    var welcomeShowText
        get() = appCtx.getPrefBoolean(PreferKey.welcomeShowText, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.welcomeShowText, value)
        }

    var welcomeShowIcon
        get() = appCtx.getPrefBoolean(PreferKey.welcomeShowIcon, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.welcomeShowIcon, value)
        }

    var welcomeImageDark
        get() = appCtx.getPrefString(PreferKey.welcomeImageDark)
        set(value) {
            appCtx.putPrefString(PreferKey.welcomeImageDark, value)
        }

    var welcomeShowTextDark
        get() = appCtx.getPrefBoolean(PreferKey.welcomeShowTextDark, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.welcomeShowTextDark, value)
        }

    var welcomeShowIconDark
        get() = appCtx.getPrefBoolean(PreferKey.welcomeShowIconDark, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.welcomeShowIconDark, value)
        }

    val autoUpdateVariant get() = appCtx.getPrefBoolean("autoUpdateVariant", true)

    // ===== 以下为当前项目独有配置（archive-ui P1-F 时从原 AppConfig 恢复，避免 archive 版覆盖丢失） =====
    var bookSourceContentBlacklist = appCtx.getPrefString(PreferKey.bookSourceContentBlacklist)
    var bookSourceContentWhitelist = appCtx.getPrefString(PreferKey.bookSourceContentWhitelist)
    var bookSourceCacheFirst = appCtx.getPrefBoolean(PreferKey.bookSourceCacheFirst, false)
    var bookSourceInjectJs = appCtx.getPrefString(PreferKey.bookSourceInjectJs)
    var recordNetworkLog = appCtx.getPrefBoolean(PreferKey.recordNetworkLog, false)
    // AD-12 / 6.2：改为 computed getter/setter（实时读写 SP，任意页面可安全切换；键名不变，MCP 白名单不含它们）
    var debugLogFloatingBall: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.debugLogFloatingBall, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.debugLogFloatingBall, value)

    // P0-S1/S3 书源安全开关：computed getter 实时读 SP（无设置页时 adb 改 SP 即时生效，避免单例加载期求值镜像假开关）
    val bookSourceFileSandbox get() = appCtx.getPrefBoolean(PreferKey.bookSourceFileSandbox, false)
    val blockSourceDialogs get() = appCtx.getPrefBoolean(PreferKey.blockSourceDialogs, false)
    // P0-S2/S4 书源安全开关：默认关=现状全局 CacheManager（应急回退通道）；观察日志默认开（灰度观察档数据收集）
    val bookSourceCacheScoped get() = appCtx.getPrefBoolean(PreferKey.bookSourceCacheScoped, false)
    val bookSourceClassPolicyLog get() = appCtx.getPrefBoolean(PreferKey.bookSourceClassPolicyLog, true)

    var showBookshelfReadProgress: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.showBookshelfReadProgress, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.showBookshelfReadProgress, value)
        }

    var sourceGroupStyle: Int
        get() {
            migrateSourceConfigIfNeeded()
            return appCtx.getPrefInt(PreferKey.sourceGroupStyle, 0)
        }
        set(value) {
            appCtx.putPrefInt(PreferKey.sourceGroupStyle, value)
        }

    var sourceGroupMode: Int
        get() = appCtx.getPrefInt(PreferKey.sourceGroupMode, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.sourceGroupMode, value)
        }

    var sourceLayout: Int
        get() = appCtx.getPrefInt(PreferKey.sourceLayout, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.sourceLayout, value)
        }

    var bookSourceSort: Int
        get() {
            val migrated = appCtx.getPrefInt(PreferKey.bookSourceSort, -1)
            return if (migrated >= 0) migrated else appCtx.getPrefInt(PreferKey.sourceSort, 0)
        }
        set(value) {
            appCtx.putPrefInt(PreferKey.bookSourceSort, value)
        }

    var sourceMargin: Int
        get() = appCtx.getPrefInt(PreferKey.sourceMargin, 12)
        set(value) {
            appCtx.putPrefInt(PreferKey.sourceMargin, value)
        }

    /** 文件夹拼图档位：2/3/4（经典订阅文件夹、经典发现文件夹、书架分组网格共用）。 */
    var folderMosaicSize: Int
        get() = appCtx.getPrefInt(PreferKey.folderMosaicSize, 2).coerceIn(2, 4)
        set(value) {
            appCtx.putPrefInt(PreferKey.folderMosaicSize, value.coerceIn(2, 4))
        }

    /** 文件夹毛玻璃总开关（三端共享，默认开启；E-Ink 由渲染侧强制关闭）。 */
    var folderGlassEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.folderGlassEnabled, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.folderGlassEnabled, value)
        }

    /** 文件夹毛玻璃强度 0-100（默认 55=中等磨砂）。 */
    var folderGlassLevel: Int
        get() = appCtx.getPrefInt(PreferKey.folderGlassLevel, 55).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.folderGlassLevel, value.coerceIn(0, 100))
        }

    /** 文件夹页面底压暗 0-100（默认 0 = 完全透出壁纸）。 */
    var folderGlassPageDim: Int
        get() = appCtx.getPrefInt(PreferKey.folderGlassPageDim, 0).coerceIn(0, 100)
        set(value) {
            appCtx.putPrefInt(PreferKey.folderGlassPageDim, value.coerceIn(0, 100))
        }

    /** 展开面板液态玻璃（仅 Android 13+ 生效，默认关闭）。 */
    var folderPanelLiquidGlass: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.folderPanelLiquidGlass, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.folderPanelLiquidGlass, value)
        }

    /** 经典发现文件夹视图开关（默认开启：三端统一为桌面文件夹形态；关闭后回到原发现列表）。 */
    var exploreFolderView: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.exploreFolderView, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.exploreFolderView, value)
        }

    private fun migrateSourceConfigIfNeeded() {
        if (appCtx.getPrefBoolean(PreferKey.sourceConfigMigrated, false)) return
        val oldViewMode = appCtx.getPrefInt(PreferKey.sourceViewMode, 1)
        val oldFolderStyle = appCtx.getPrefInt(PreferKey.sourceFolderStyle, 0)
        val newGroupStyle = when {
            oldViewMode == 0 -> 0
            oldFolderStyle == 1 -> 1
            else -> 2
        }
        appCtx.putPrefInt(PreferKey.sourceGroupStyle, newGroupStyle)
        val oldMargin = appCtx.getPrefInt(PreferKey.sourceFolderMargin, 12)
        appCtx.putPrefInt(PreferKey.sourceMargin, oldMargin)
        appCtx.putPrefBoolean(PreferKey.sourceConfigMigrated, true)
    }

    var rssSort: Int
        get() = appCtx.getPrefInt(PreferKey.rssSort, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.rssSort, value)
        }

    var rssSortAscending: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.rssSortAscending, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.rssSortAscending, value)
        }

    /**
     * 订阅文章列表：刷新（下拉刷新 / 登录后刷新 / 进入列表首次取数）取到新数据后是否自动回到顶部第一条。
     *
     * - true（默认，老模式）：回顶 —— 与文章列表换装 Compose 之前的观感一致，新刷出的文章直接可见；
     * - false（新模式）：保持当前「按条目 key 锚定刷新前位置」的行为。
     *
     * 读取点唯一：`ui/rss/article/RssArticlesFragment`（经 `RssArticleRefreshScrollPolicy` 判定）；
     * 写入点唯一：订阅设置页开关（`DiscoverySubscriptionConfigFragment`）。
     */
    var rssArticleRefreshToTop: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.rssArticleRefreshToTop, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.rssArticleRefreshToTop, value)
        }

    var searchThreadCount: Int
        get() = appCtx.getPrefInt(PreferKey.searchThreadCount, 32)
        set(value) {
            appCtx.putPrefInt(PreferKey.searchThreadCount, value.coerceIn(1, 128))
        }

    /** CT-04：搜索结果二次筛选状态 JSON（null/空 = 未设置，按关闭处理） */
    var searchSecondaryFilterJson: String?
        get() = appCtx.getPrefString(PreferKey.searchSecondaryFilterJson)
        set(value) {
            appCtx.putPrefString(PreferKey.searchSecondaryFilterJson, value)
        }

    /** CT-14：正文插图加载策略（超时 + 单图重试）；默认关 = 历史行为 */
    var imageLoadPolicyEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.imageLoadPolicyEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.imageLoadPolicyEnabled, value)

    var updateCacheThreadCount: Int
        get() = appCtx.getPrefInt(PreferKey.updateCacheThreadCount, 16)
        set(value) {
            // R3: 上限 64→256（OtherConfigFragment UI max 同步）；消费点钳制见 WebViewPool/CacheBookService/ImageCanvasViewModel
            appCtx.putPrefInt(PreferKey.updateCacheThreadCount, value.coerceIn(1, 256))
        }

    var cacheConcurrentRate: String?
        get() = appCtx.getPrefString(PreferKey.cacheConcurrentRate)
        set(value) {
            if (value.isNullOrBlank()) {
                appCtx.removePref(PreferKey.cacheConcurrentRate)
            } else {
                appCtx.putPrefString(PreferKey.cacheConcurrentRate, value)
            }
        }

    var obsidianExportMethod: Int
        get() = appCtx.getPrefInt(PreferKey.obsidianExportMethod, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.obsidianExportMethod, value)
        }

    var obsidianApiUrl: String
        get() = appCtx.getPrefString(PreferKey.obsidianApiUrl, "http://localhost:27124")
            ?: "http://localhost:27124"
        set(value) {
            appCtx.putPrefString(PreferKey.obsidianApiUrl, value)
        }

    var obsidianApiKey: String
        get() = appCtx.getPrefString(PreferKey.obsidianApiKey, "") ?: ""
        set(value) {
            appCtx.putPrefString(PreferKey.obsidianApiKey, value)
        }

    var obsidianVaultSubPath: String
        get() = appCtx.getPrefString(PreferKey.obsidianVaultSubPath, "") ?: ""
        set(value) {
            appCtx.putPrefString(PreferKey.obsidianVaultSubPath, value)
        }

    var obsidianLocalDirUri: String?
        get() = appCtx.getPrefString(PreferKey.obsidianLocalDirUri)
        set(value) {
            if (value.isNullOrEmpty()) {
                appCtx.removePref(PreferKey.obsidianLocalDirUri)
            } else {
                appCtx.putPrefString(PreferKey.obsidianLocalDirUri, value)
            }
        }

    var obsidianAutoExport: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.obsidianAutoExport, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.obsidianAutoExport, value)
        }

    var recordUrl: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.recordUrl, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.recordUrl, value)
        }

    @Volatile
    var migratedThreadCountJustDone: Boolean = false

    var rssParseConcurrency: Int
        get() = appCtx.getPrefInt(PreferKey.rssParseConcurrency, 3)
        set(value) {
            appCtx.putPrefInt(PreferKey.rssParseConcurrency, value)
        }

    var imageLoadConcurrency: Int
        get() = appCtx.getPrefInt(PreferKey.imageLoadConcurrency, 5)
        set(value) {
            appCtx.putPrefInt(PreferKey.imageLoadConcurrency, value)
        }

    var ttsTimerMode: Int
        get() = appCtx.getPrefInt(PreferKey.ttsTimerMode, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsTimerMode, value)
        }

    /** P1/B1-③：段中触发朗读时是否对齐到本句句首（默认关 → 与改造前行为一致） */
    var readAloudAlignSentenceStart: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudAlignSentenceStart, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readAloudAlignSentenceStart, value)
        }

    /** P1/B1-③：首次朗读起点是否固定为页首/段首（默认关 → 沿用"当前可见行"起点） */
    var readAloudStartAtPageTop: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudStartAtPageTop, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.readAloudStartAtPageTop, value)
        }

    /**
     * §9.5.6 高亮规则**整章匹配总预算**（毫秒，默认 300）。
     * 超预算即降级（停剩余规则 + 复用上次结果 / 本页暂不高亮），取代此前「逐规则 3s 累加」的最坏 72s 卡顿。
     */
    var highlightMatchBudgetMs: Int
        get() = appCtx.getPrefInt(PreferKey.highlightMatchBudgetMs, 300).coerceIn(50, 5000)
        set(value) {
            appCtx.putPrefInt(PreferKey.highlightMatchBudgetMs, value.coerceIn(50, 5000))
        }

    var ttsTimerChapters: Int
        get() = appCtx.getPrefInt(PreferKey.ttsTimerChapters, 3)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsTimerChapters, value)
        }

    var ttsParagraphPauseMs: Int
        get() = appCtx.getPrefInt(PreferKey.ttsParagraphPauseMs, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.ttsParagraphPauseMs, value)
        }

    val pullDownBookmark: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.pullDownBookmark, true)

    var rssSearchScope: String
        get() = appCtx.getPrefString("rssSearchScope") ?: ""
        set(value) {
            appCtx.putPrefString("rssSearchScope", value)
        }

    var rssSearchGroup: String
        get() = appCtx.getPrefString("rssSearchGroup") ?: ""
        set(value) {
            appCtx.putPrefString("rssSearchGroup", value)
        }

    var rssSearchType: Int
        get() = appCtx.getPrefInt("rssSearchType", -1)
        set(value) {
            appCtx.putPrefInt("rssSearchType", value)
        }

    // ===== R24.2 存储配额与自动清理（默认保守：总开关关 / 关闭时行为与改造前零差异） =====

    /** 自动清理总开关（默认关）。开启后启动时按各策略阈值清理一次（每 24h 最多一次）。 */
    var storageAutoCleanEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.storageAutoCleanEnabled, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.storageAutoCleanEnabled, value)
        }

    /** 书籍正文缓存上限（MB；0 = 不启用，默认 0=关闭） */
    var storageBookCacheQuotaMb: Int
        get() = appCtx.getPrefInt(PreferKey.storageBookCacheQuotaMb, 0)
        set(value) {
            appCtx.putPrefInt(PreferKey.storageBookCacheQuotaMb, value)
        }

    /** TTS 缓存配额（MB；默认 200；0 = 关闭） */
    var storageTtsQuotaMb: Int
        get() = appCtx.getPrefInt(PreferKey.storageTtsQuotaMb, 200)
        set(value) {
            appCtx.putPrefInt(PreferKey.storageTtsQuotaMb, value)
        }

    /** TTS 缓存最大保留天数（默认 7；0 = 关闭） */
    var storageTtsMaxAgeDays: Int
        get() = appCtx.getPrefInt(PreferKey.storageTtsMaxAgeDays, 7)
        set(value) {
            appCtx.putPrefInt(PreferKey.storageTtsMaxAgeDays, value)
        }

    /** 失败下载临时文件最大保留天数（默认 7；0 = 关闭） */
    var storageFailedDownloadMaxAgeDays: Int
        get() = appCtx.getPrefInt(PreferKey.storageFailedDownloadMaxAgeDays, 7)
        set(value) {
            appCtx.putPrefInt(PreferKey.storageFailedDownloadMaxAgeDays, value)
        }

    /** 备份与导入临时文件最大保留小时数（默认 24；0 = 关闭） */
    var storageTmpMaxAgeHours: Int
        get() = appCtx.getPrefInt(PreferKey.storageTmpMaxAgeHours, 24)
        set(value) {
            appCtx.putPrefInt(PreferKey.storageTmpMaxAgeHours, value)
        }

    /** 上次自动清理执行时刻（毫秒时间戳，0 = 从未执行） */
    var storageAutoCleanLastAt: Long
        get() = appCtx.getPrefLong(PreferKey.storageAutoCleanLastAt, 0L)
        set(value) {
            appCtx.putPrefLong(PreferKey.storageAutoCleanLastAt, value)
        }

    // ===== R29.2 通知与提醒（分场景开关默认开；免打扰默认关且只影响订阅提醒） =====

    var notifyDownloadUpdateEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyDownloadUpdateEnabled, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyDownloadUpdateEnabled, value)
        }

    var notifyRssUpdateEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyRssUpdateEnabled, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyRssUpdateEnabled, value)
        }

    var notifyBackupEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyBackupEnabled, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyBackupEnabled, value)
        }

    var notifyAutoTaskEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyAutoTaskEnabled, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyAutoTaskEnabled, value)
        }

    var notifyReadAloudCastEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyReadAloudCastEnabled, true)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyReadAloudCastEnabled, value)
        }

    /** 免打扰总开关（默认关；仅影响订阅提醒） */
    var dndEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.dndEnabled, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.dndEnabled, value)
        }

    /** 免打扰开始时间（分钟，0..1439，默认 22:00 = 1320） */
    var dndStartMinute: Int
        get() = appCtx.getPrefInt(PreferKey.dndStartMinute, 22 * 60)
        set(value) {
            appCtx.putPrefInt(PreferKey.dndStartMinute, value)
        }

    /** 免打扰结束时间（分钟，0..1439，默认 07:00 = 420） */
    var dndEndMinute: Int
        get() = appCtx.getPrefInt(PreferKey.dndEndMinute, 7 * 60)
        set(value) {
            appCtx.putPrefInt(PreferKey.dndEndMinute, value)
        }

    /** R29.6 通知内「静默 1 小时」截止时刻（毫秒时间戳，0 = 未静默；仅影响订阅提醒） */
    var notifyRssSilentUntil: Long
        get() = appCtx.getPrefLong(PreferKey.notifyRssSilentUntil, 0L)
        set(value) {
            appCtx.putPrefLong(PreferKey.notifyRssSilentUntil, value)
        }

    /** R29.6 首次通知权限引导：是否已询问过（避免重复弹窗） */
    var notifyPermissionPromptAsked: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyPermissionPromptAsked, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyPermissionPromptAsked, value)
        }

    /** R29.6 首次通知权限引导：待前台消费的请求标记 */
    var notifyPermissionPromptPending: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.notifyPermissionPromptPending, false)
        set(value) {
            appCtx.putPrefBoolean(PreferKey.notifyPermissionPromptPending, value)
        }

    // ===== R24.9 订阅文章保留（按源保留最近 N 条 / 已读旧文章按天清理；未读不动） =====

    /** 按源保留最近 N 条文章（默认 200；0 = 不限制条数） */
    var rssKeepCount: Int
        get() = appCtx.getPrefInt(PreferKey.rssKeepCount, 200)
        set(value) {
            appCtx.putPrefInt(PreferKey.rssKeepCount, value)
        }

    /** 已读旧文章最大保留天数（默认 90；0 = 不按天清理） */
    var rssReadMaxAgeDays: Int
        get() = appCtx.getPrefInt(PreferKey.rssReadMaxAgeDays, 90)
        set(value) {
            appCtx.putPrefInt(PreferKey.rssReadMaxAgeDays, value)
        }

    /** EPUB 引擎取值：纯文本转换（旧行为，保留为一键回退）。 */
    const val EPUB_READ_ENGINE_TEXT = "text"

    /** EPUB 引擎取值：富管线（保真排版；阶段 5.1 起为默认）。 */
    const val EPUB_READ_ENGINE_CORE = "core"
}

/**
 * AD-07 管理页透明度纯函数（供 ManageBgAlphaPolicyTest 断言，不触发 AppConfig 单例初始化）。
 * 语义：0=透出底图，100=完全不透明；E-Ink 强制 100%（完全不透明）。
 */
internal fun manageBgAlphaFractionOf(manageBgAlphaPref: Int, isEInk: Boolean): Float {
    if (isEInk) return 1f
    return manageBgAlphaPref.coerceIn(0, 100) / 100f
}

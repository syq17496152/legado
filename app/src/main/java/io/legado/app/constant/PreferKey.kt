package io.legado.app.constant

@Suppress("ConstPropertyName")
object PreferKey {
    const val language = "language"
    const val fontScale = "fontScale"
    const val themeMode = "themeMode"
    const val userAgent = "userAgent"
    const val customHosts = "customHosts"
    const val videoSetting = "videoSetting"
    const val editTheme = "editTheme"
    const val publicWebRelayEnabled = "publicWebRelayEnabled"
    const val publicWebRelayWorkerUrl = "publicWebRelayWorkerUrl"
    const val publicWebRelayDeviceName = "publicWebRelayDeviceName"
    const val publicWebRelayDeviceId = "publicWebRelayDeviceId"
    const val publicWebRelayDeviceHandle = "publicWebRelayDeviceHandle"
    const val publicWebRelayPairedWorkerUrl = "publicWebRelayPairedWorkerUrl"
    const val publicWebRelayPermanentShare = "publicWebRelayPermanentShare"
    const val publicWebRelayShareProgressSync = "publicWebRelayShareProgressSync"

    /** 四期 S7「一键断电」待补标记：断电时中继在线吊销未完成则置 true，下次中继连接成功后补吊销并清位。 */
    const val publicWebRelayRevokePending = "publicWebRelayRevokePending"

    /** R28.5：本机持久化的中继分享清单（JSON 数组；由 `RelayShareStore` 单源读写） */
    const val publicWebRelayShareList = "publicWebRelayShareList"
    const val editThemeDark = "editThemeDark"
    const val editTemeAuto = "editTemeAuto"
    const val showUnread = "showUnread"

    /** R16（B3）：书架未读颜色强调（默认关 ⇒ 渲染与现状一致） */
    const val bookshelfUnreadEmphasis = "bookshelfUnreadEmphasis"
    const val showBookshelfReadProgress = "showBookshelfReadProgress"
    const val showBooknameLayout = "showBooknameLayout"
    const val bookshelfMargin = "bookshelfMargin"
    const val bookGroupStyle = "bookGroupStyle"
    const val useDefaultCover = "useDefaultCover"
    const val loadCoverOnlyWifi = "loadCoverOnlyWifi"
    const val coverShowName = "coverShowName"
    const val coverShowAuthor = "coverShowAuthor"
    const val coverShowNameN = "coverShowNameN"
    const val coverShowAuthorN = "coverShowAuthorN"
    const val remoteServerId = "remoteServerId"
    const val hideStatusBar = "hideStatusBar"
    const val clickActionTL = "clickActionTopLeft"
    const val clickActionTC = "clickActionTopCenter"
    const val clickActionTR = "clickActionTopRight"
    const val clickActionML = "clickActionMiddleLeft"
    const val clickActionMC = "clickActionMiddleCenter"
    const val clickActionMR = "clickActionMiddleRight"
    const val clickActionBL = "clickActionBottomLeft"
    const val clickActionBC = "clickActionBottomCenter"
    const val clickActionBR = "clickActionBottomRight"
    const val hideNavigationBar = "hideNavigationBar"
    const val precisionSearch = "precisionSearch"
    // F75：搜书页结果卡紧凑密度（**本页私有**，不写全局 bookshelfListItemStyle，避免影响书架）
    const val searchResultCompact = "searchResultCompact"
    // CT-04：搜索结果二次筛选状态 JSON（enabled/字数五档/分类词）；空 = 关闭
    const val searchSecondaryFilterJson = "searchSecondaryFilterJson"
    // CT-14：正文插图加载策略（超时 + 单图重试 + 失败保占位）；默认关 = 历史行为
    const val imageLoadPolicyEnabled = "imageLoadPolicyEnabled"
    const val readAloudByPage = "readAloudByPage"
    // P1/B1-③：段中触发朗读时对齐到句首（默认关，保持既有行为）
    const val readAloudAlignSentenceStart = "readAloudAlignSentenceStart"
    // P1/B1-③：首次朗读起点偏好 = 页首/段首（默认关 → 沿用"当前可见行"起点）
    const val readAloudStartAtPageTop = "readAloudStartAtPageTop"
    const val ttsEngine = "appTtsEngine"
    const val ttsFollowSys = "ttsFollowSys"
    const val ttsSpeechRate = "ttsSpeechRate"
    const val ttsEngineParamsJson = "ttsEngineParamsJson"
    const val ttsCastingActiveId = "ttsCastingActiveId"
    const val ttsCastingBookOverridePrefix = "ttsCastingBookOverride_"
    const val prevKeys = "prevKeyCodes"
    const val nextKeys = "nextKeyCodes"
    const val showDiscovery = "showDiscovery"
    const val enableReview = "enableReview"
    const val mergeDiscoveryRss = "mergeDiscoveryRss"
    const val mainBottomNavItems = "mainBottomNavItems"
    const val showRss = "showRss"
    const val bookshelfLayout = "bookshelfLayout"
    const val bookshelfSort = "bookshelfSort"
    const val bookshelfShowBooknameMigrated = "bookshelfShowBooknameMigrated"
    const val bookExportFileName = "bookExportFileName"
    const val bookImportFileName = "bookImportFileName"
    const val episodeExportFileName = "episodeExportFileName"
    const val recordLog = "recordLog"
    const val recordNetworkLog = "recordNetworkLog"
    const val bookSourceFileSandbox = "bookSourceFileSandbox"   // P0-S1 书源文件沙箱开关
    const val blockSourceDialogs = "blockSourceDialogs"         // P0-S3 书源弹窗拦截开关
    const val bookSourceCacheScoped = "bookSourceCacheScoped"       // P0-S2 脚本缓存按源隔离开关
    const val bookSourceClassPolicyLog = "bookSourceClassPolicyLog" // P0-S4 类导入观察日志开关
    // 2026-12-18：回收站开关退役（回收站恒启用）⇒ 删声明 + 旧键入 BackupConfig.ignorePrefKeys
    const val processText = "process_text"
    // NEW-52（2026-10-16）：cleanCache 已退役（功能并入「精准管理 → 缓存管理」；旧处理逻辑与 XML 条目
    // 均已删）⇒ 删声明 + 键名入 `BackupConfig.ignorePrefKeys` 防旧备份写回（「删键三处」约定）。
    const val saveTabPosition = "saveTabPosition"
    const val fontFolder = "fontFolder"
    const val backupPath = "backupUri"
    const val restoreIgnore = "restoreIgnore"
    const val threadCount = "threadCount"
    // 线程池拆分：搜索类独立线程池 + 更新+缓存类独立线程池
    const val searchThreadCount = "searchThreadCount"
    const val updateCacheThreadCount = "updateCacheThreadCount"
    // B12 缓存并发率（格式同书源：纯数字=间隔毫秒 / 次数/毫秒）
    const val cacheConcurrentRate = "cacheConcurrentRate"
    // B16 批注导出 Obsidian（0=API/1=本地文件）
    const val obsidianExportMethod = "obsidianExportMethod"
    const val obsidianApiUrl = "obsidianApiUrl"
    const val obsidianApiKey = "obsidianApiKey"
    const val obsidianVaultSubPath = "obsidianVaultSubPath"
    const val obsidianLocalDirUri = "obsidianLocalDirUri"
    const val obsidianAutoExport = "obsidianAutoExport"
    // precise-manage: 网址记录开关（默认开启）
    const val recordUrl = "recordUrl"
    const val migratedThreadCount = "migratedThreadCount" // 老用户迁移标志位（boolean）
    const val rssParseConcurrency = "rssParseConcurrency"
    const val imageLoadConcurrency = "imageLoadConcurrency"
    const val webPort = "webPort"
    const val keepLight = "keep_light"
    const val webService = "webService"
    const val webDavUrl = "web_dav_url"
    const val webDavAccount = "web_dav_account"
    const val webDavPassword = "web_dav_password"
    const val webDavDir = "webDavDir"
    const val cloudStorageType = "cloudStorageType"
    const val s3Endpoint = "s3Endpoint"
    const val s3Region = "s3Region"
    const val s3Bucket = "s3Bucket"
    const val s3Prefix = "s3Prefix"
    const val s3AccessKey = "s3AccessKey"
    const val s3SecretKey = "s3SecretKey"
    const val s3SessionToken = "s3SessionToken"
    const val s3PathStyle = "s3PathStyle"
    const val s3Containers = "s3Containers"
    const val s3ContainerSelections = "s3ContainerSelections"
    const val autoSwitchS3Container = "autoSwitchS3Container"
    const val s3FullWebDavFallbackNeverRemind = "s3FullWebDavFallbackNeverRemind"
    const val paragraphBubblePackage = "paragraphBubblePackage"
    const val autoRefreshMediaToc = "autoRefreshMediaToc"
    const val enableCustomExport = "enableCustomExport"
    const val exportToWebDav = "webDavCacheBackup"
    const val exportNoChapterName = "exportNoChapterName"
    const val exportType = "exportType"
    const val exportPictureFile = "exportPictureFile"
    const val changeSourceCheckAuthor = "changeSourceCheckAuthor"
    const val changeSourceLoadToc = "changeSourceLoadToc"
    const val changeSourceLoadInfo = "changeSourceLoadInfo"
    const val changeSourceLoadWordCount = "changeSourceLoadWordCount"
    const val chineseConverterType = "chineseConverterType"
    const val textSelectAble = "selectText"
    const val shareLayout = "shareLayout"
    const val comicStyleSelect = "comicStyleSelect"
    const val readStyleSelect = "readStyleSelect"
    const val systemTypefaces = "system_typefaces"
    const val readBodyToLh = "readBodyToLh"
    const val textFullJustify = "textFullJustify"
    const val textBottomJustify = "textBottomJustify"
    const val adaptSpecialStyle = "adaptSpecialStyle"

    // CT-12：OLED 纯黑（视频/阅读深色底映射为纯黑，默认关）
    const val oledPureBlack = "oledPureBlack"
    // NF-04：正文页码/翻页提示清洗（默认开，可在阅读「其他」设置关闭）
    const val cleanPageNoise = "cleanPageNoise"
    // NF-08：语义段落修复（默认开，关闭后与改造前逐字节一致）
    const val semanticParagraphMerge = "semanticParagraphMerge"
    // W4-5.6（R-NS-05）：阅读时叠加 AI 校对 diff（默认关，开启才查询校对正式层）
    const val proofreadOverlay = "proofreadOverlay"
    // W4-5.7（R-NS-06）：AI 预算（分；0=不限）+ 单价（分/百万 token）
    const val aiBudgetDailyCents = "aiBudgetDailyCents"
    const val aiBudgetBookCents = "aiBudgetBookCents"
    const val aiPriceInputCentsPerMTok = "aiPriceInputCentsPerMTok"
    const val aiPriceOutputCentsPerMTok = "aiPriceOutputCentsPerMTok"
    const val autoReadSpeed = "autoReadSpeed"
    const val autoReadMode = "autoReadMode"
    const val libraryS3Containers = "libraryS3Containers"
    const val libraryS3ContainerSelections = "libraryS3ContainerSelections"
    const val contentSelectActions = "contentSelectActions"
    /** T1-53：选区菜单动作的**显示顺序**（`|` 连接的 actionId 序列，保序；与 contentSelectActions 的显隐解耦） */
    const val contentSelectActionOrder = "contentSelectActionOrder"
    /** NF-06：阅读页窗口四角跟随屏幕圆角（默认开） */
    const val readScreenCorner = "readScreenCorner"
    const val contentSelectMenuConfig = "contentSelectMenuConfig"
    const val contentSelectDefaultOpen = "contentSelectDefaultOpen"
    const val contentSelectSearchEngines = "contentSelectSearchEngines"
    const val contentSelectSearchEngineId = "contentSelectSearchEngineId"
    const val readMenuButtonLayout = "readMenuButtonLayout"
    const val barElevation = "barElevation"
    const val launcherIcon = "launcherIcon"
    const val transparentStatusBar = "transparentStatusBar"
    const val immNavigationBar = "immNavigationBar"
    const val defaultCover = "defaultCover"
    const val defaultCoverDark = "defaultCoverDark"
    const val replaceEnableDefault = "replaceEnableDefault"
    const val showBrightnessView = "showBrightnessView"
    const val autoClearExpired = "autoClearExpired"
    const val autoChangeSource = "autoChangeSource"
    const val importKeepName = "importKeepName"
    const val importKeepGroup = "importKeepGroup"
    const val screenOrientation = "screenOrientation"
    const val syncBookProgress = "syncBookProgress"
    const val syncBookProgressPlus = "syncBookProgressPlus"
    const val cronet = "Cronet"
    const val antiAlias = "antiAlias"
    const val bitmapCacheSize = "bitmapCacheSize"
    const val imageRetainNum = "imageRetainNum"
    const val preDownloadNum = "preDownloadNum"
    const val mangaPreDownloadNum = "mangaPreDownloadNum"

    /** R-SRV-02：自动缓存仅 WiFi（默认 false，保持升级前行为；用户可显式开启） */
    const val autoCacheWifiOnly = "autoCacheWifiOnly"

    /** R-SRV-02：自动缓存仅充电时（默认 false） */
    const val autoCacheChargingOnly = "autoCacheChargingOnly"

    /** R-SRV-02：低电量阈值（未充电且电量≤该值时暂停文本/漫画预下载；默认 20） */
    const val autoCacheBatteryFloor = "autoCacheBatteryFloor"

    /** R-INK-02：WebDAV 是否允许明文传输（默认 false；开启需用户二次确认） */
    const val webDavAllowCleartext = "webDavAllowCleartext"

    /** M-01：漫画缺图/缺章时尝试从其它书源补齐（默认开启） */
    const val mangaMultiSourceFill = "mangaMultiSourceFill"

    /** T1-36：漫画长图分条加载（默认开启；关闭=整图解码，行为与改造前一致） */
    const val mangaLongImageSplit = "mangaLongImageSplit"

    /** R-01：段落阅读模式（段落流渲染；默认关闭，与分页 Canvas 双模式并存） */
    const val paragraphMode = "paragraphMode"

    /** T0-04：登录头严格作用域（默认关；开启后跨注册域请求剥离凭据类头） */
    const val loginHeaderScopeStrict = "loginHeaderScopeStrict"
    const val mangaAutoPageSpeed = "mangaAutoPageSpeed"
    const val mangaFooterConfig = "mangaFooterConfig"
    const val disableClickScroll = "disableClickScroll"
    const val enableMangaHorizontalScroll = "enableMangaHorizontalScroll"
    const val hideMangaTitle = "hideMangaTitle"
    const val mangaColorFilter = "mangaColorFilter"
    const val enableMangaEInk = "enableMangaEInk"
    const val mangaEInkThreshold = "mangaEInkThreshold"
    const val disableHorizontalPageSnap = "disableHorizontalPageSnap"
    const val enableMangaGray = "enableMangaGray"
    const val autoRefresh = "auto_refresh"
    // F-P1-1 自动任务服务开关
    const val autoTaskService = "autoTaskService"
    // F-P1-3 调试日志悬浮球开关
    const val debugLogFloatingBall = "debugLogFloatingBall"
    const val onlyUpdateRead = "onlyUpdateRead"
    const val defaultToRead = "defaultToRead"
    const val exportCharset = "exportCharset"
    const val exportUseReplace = "exportUseReplace"
    const val useZhLayout = "useZhLayout"
    const val brightness = "brightness"
    const val nightBrightness = "nightBrightness"
    const val expandTextMenu = "expandTextMenu"
    const val doublePageHorizontal = "doubleHorizontalPage"
    const val readUrlOpenInBrowser = "readUrlInBrowser"
    const val defaultBookTreeUri = "defaultBookTreeUri"
    // 多目录 SAF 授权：已授权目录集合（JSON 数组）与一次性迁移标记（设备本地键，不参与备份）
    const val safeDirs = "safeDirs"
    const val safeDirsMigrated = "safeDirsMigrated"
    const val checkSource = "checkSource"

    // NEW-33：订阅源校验设置（书源侧 checkSource 的同构入口）——设置页摘要由
    // CheckRssSourceConfig 写入，键值独立于 checkSource，避免两个校验设置互相覆盖
    const val checkRssSource = "checkRssSource"
    const val uploadRule = "uploadRule"
    const val tocUiUseReplace = "tocUiUseReplace"
    const val tocCountWords = "tocCountWords"
    const val enableReadRecord = "enableReadRecord"
    // R-18：按真实阅读时长自动入架（仅对未入架书籍生效）
    const val autoShelf = "autoShelf"
    const val autoShelfMinutes = "autoShelfMinutes"
    const val localBookImportSort = "localBookImportSort"
    const val customWelcome = "customWelcome"
    const val welcomeShowTime = "welcomeShowTime"
    const val welcomeImage = "welcomeImagePath"
    const val welcomeImageDark = "welcomeImagePathDark"
    const val welcomeShowText = "welcomeShowText"
    const val welcomeShowTextDark = "welcomeShowTextDark"
    const val welcomeShowIcon = "welcomeShowIcon"
    const val welcomeShowIconDark = "welcomeShowIconDark"
    const val pageTouchSlop = "pageTouchSlop"
    const val pageTouchClick = "pageTouchClick"
    const val showAddToShelfAlert = "showAddToShelfAlert"
    const val ignoreAudioFocus = "ignoreAudioFocus"
    const val parallelExportBook = "parallelExportBook"

    /**
     * B1·R5：翻页动画速度档位（0=慢 / 1=标准(默认) / 2=快 / 3=极快）。
     * 档位→毫秒映射单源见 [io.legado.app.utils.PageTurnAnimSpeed]；供 B3/B4 复用同一键。
     */
    const val pageTurnAnimSpeed = "pageTurnAnimSpeed"
    const val progressBarBehavior = "progressBarBehavior"
    const val sourceEditMaxLine = "sourceEditMaxLine"
    const val ttsTimer = "ttsTimer"
    const val ttsTimerMode = "ttsTimerMode"
    const val ttsTimerChapters = "ttsTimerChapters"
    const val ttsParagraphPauseMs = "ttsParagraphPauseMs"
    const val pullDownBookmark = "pullDownBookmark"
    const val noAnimScrollPage = "noAnimScrollPage"
    const val webDavDeviceName = "webDavDeviceName"
    // R6：云端备份自动清理保留数量（字符串存储以复用 choice 设置项；0 = 关闭）
    const val webDavBackupRetainCount = "webDavBackupRetainCount"
    // R8：EPUB 导出是否套用当前阅读样式（默认开）
    const val epubIncludeReaderStyle = "epubIncludeReaderStyle"
    // R9：本地导入书籍后自动上传 WebDAV（默认关）
    const val autoUploadLocalBookToWebDav = "autoUploadLocalBookToWebDav"
    // R1：眼动翻页（默认关，实验性）
    const val eyePageTurnEnabled = "eyePageTurnEnabled"
    const val eyePageTurnHelpShown = "eyePageTurnHelpShown"
    const val eyePageCalibration = "eyePageCalibration"
    const val webServiceWakeLock = "webServiceWakeLock"
    const val audioPlayWakeLock = "audioPlayWakeLock"
    // R13：听书跳过静音（默认关，用户主动开启）
    const val audioSkipSilence = "audioSkipSilence"
    const val readAloudWakeLock = "readAloudWakeLock"
    const val showLastUpdateTime = "showLastUpdateTime"
    const val showWaitUpCount = "showWaitUpCount"
    // NEW-52（2026-10-16）：clearWebViewData 已退役（WebView 清理为「缓存管理」第 4 分项，F6/4.8）
    // ⇒ 删声明 + 键名入 `BackupConfig.ignorePrefKeys` 防旧备份写回（「删键三处」约定）。
    const val onlyLatestBackup = "onlyLatestBackup"
    const val brightnessVwPos = "brightnessVwPos"
    const val shrinkDatabase = "shrinkDatabase"
    const val batchChangeSourceDelay = "batchChangeSourceDelay"
    const val openBookInfoByClickTitle = "openBookInfoByClickTitle"
    const val defaultHomePage = "defaultHomePage"
    const val showBookshelfFastScroller = "showBookshelfFastScroller"
    const val importKeepEnable = "importKeepEnable"
    const val qualityReportFirstHint = "qualityReportFirstHint"

    /** R30.5：书源列表行尾评分徽标（默认关，避免视觉噪音） */
    const val sourceQualityBadge = "sourceQualityBadge"

    /** R30.3：定时体检（每周一次，默认关） */
    const val qualityAutoCheck = "qualityAutoCheck"

    /** R30.3：定时体检后自动禁用低分 FAILED 源（默认关） */
    const val qualityAutoCheckAutoDisable = "qualityAutoCheckAutoDisable"

    /** R30.3：上次定时体检开始时刻（毫秒时间戳，0 = 从未执行） */
    const val qualityAutoCheckLastAt = "qualityAutoCheckLastAt"

    /** R25.3：点击区域改动后的一次性提示是否已确认（复用 videoGestureGuideShown 同款机制） */
    const val readerGestureGuideShown = "readerGestureGuideShown"

    /** R25.5：读屏开启时是否显示「上一页/下一页」悬浮翻页按钮（默认开，可在手势配置页关闭） */
    const val readerA11yFloatingNavEnabled = "readerA11yFloatingNavEnabled"

    /** R24.2：存储配额与自动清理总开关（默认关 ⇒ 与改造前零差异） */
    const val storageAutoCleanEnabled = "storageAutoCleanEnabled"

    /** R24.2：书籍正文缓存上限（MB；0 = 不启用，默认关） */
    const val storageBookCacheQuotaMb = "storageBookCacheQuotaMb"

    /** R24.2：TTS 缓存配额（MB；默认 200；0 = 关闭） */
    const val storageTtsQuotaMb = "storageTtsQuotaMb"

    /** R24.2：TTS 缓存最大保留天数（默认 7；0 = 关闭） */
    const val storageTtsMaxAgeDays = "storageTtsMaxAgeDays"

    /** R24.2：失败下载临时文件最大保留天数（默认 7；0 = 关闭） */
    const val storageFailedDownloadMaxAgeDays = "storageFailedDownloadMaxAgeDays"

    /** R24.2：备份与导入临时文件最大保留小时数（默认 24；0 = 关闭） */
    const val storageTmpMaxAgeHours = "storageTmpMaxAgeHours"

    /** R24.2：上次自动清理执行时刻（毫秒时间戳，0 = 从未执行） */
    const val storageAutoCleanLastAt = "storageAutoCleanLastAt"

    /** R29.2：通知与提醒 —— 分场景开关（默认开；关闭只停通知，不影响任务执行） */
    const val notifyDownloadUpdateEnabled = "notifyDownloadUpdateEnabled"
    const val notifyRssUpdateEnabled = "notifyRssUpdateEnabled"
    const val notifyBackupEnabled = "notifyBackupEnabled"
    const val notifyAutoTaskEnabled = "notifyAutoTaskEnabled"
    const val notifyReadAloudCastEnabled = "notifyReadAloudCastEnabled"

    /** R29.3：免打扰时段（仅订阅提醒；默认关，起止 22:00–07:00） */
    const val dndEnabled = "dndEnabled"
    const val dndStartMinute = "dndStartMinute"
    const val dndEndMinute = "dndEndMinute"

    /** R29.6：通知内「静默 1 小时」截止时刻（毫秒时间戳，仅订阅提醒） */
    const val notifyRssSilentUntil = "notifyRssSilentUntil"

    /** R29.6：首次通知权限引导（已询问过 / 待前台请求） */
    const val notifyPermissionPromptAsked = "notifyPermissionPromptAsked"
    const val notifyPermissionPromptPending = "notifyPermissionPromptPending"

    /** R24.9：按源保留最近 N 条订阅文章（默认 200；0 = 不限制条数） */
    const val rssKeepCount = "rssKeepCount"

    /** R24.9：已读旧文章最大保留天数（默认 90；0 = 不按天清理；未读不动） */
    const val rssReadMaxAgeDays = "rssReadMaxAgeDays"
    const val importShowComment = "importShowComment"
    const val clickImgWay = "clickImgWay"
    const val keyPageOnLongPress = "keyPageOnLongPress"
    const val volumeKeyPage = "volumeKeyPage"
    const val volumeKeyPageOnPlay = "volumeKeyPageOnPlay"
    const val mouseWheelPage = "mouseWheelPage"
    const val recordHeapDump = "recordHeapDump"
    const val optimizeRender = "optimizeRender"

    /**
     * crash-hardening AD-09：内存降载/回收动作总开关。
     * 首版默认 false（观测模式：只算档位与打点，行为与改造前一致）；
     * 阈值经真机校准后再把默认值改为 true；用户手动关闭等价当前版本行为。
     */
    const val crashHardeningActionsEnabled = "crashHardeningActionsEnabled"

    // OOM 审计 v6.6：弹性内存治理开关（默认开，置 false 逐项回滚到改造前行为）
    const val memoryGovernorEnabled = "memoryGovernorEnabled"
    const val pixelBudgetEnabled = "pixelBudgetEnabled"
    const val imageDynamicCacheEnabled = "imageDynamicCacheEnabled"
    const val httpSpillEnabled = "httpSpillEnabled"
    const val epubResourceTrimEnabled = "epubResourceTrimEnabled"
    const val coverDecodeBudgetEnabled = "coverDecodeBudgetEnabled"

    /**
     * R18（B4）书源查询短时缓存开关（默认开）。
     *
     * 无 UI 入口的技术开关（同 `optimizeRender`）：关闭 ⇒ 每次直查数据库（回退到改造前行为）。
     */
    const val sourceQueryCacheEnabled = "sourceQueryCacheEnabled"
    const val updateToVariant = "updateToVariant"

    /** 更新加速：GitHub 代理模板列表（JSON 数组字符串；未配置=内置默认，`[]`=用户已清空） */
    const val updateGithubProxyTemplates = "updateGithubProxyTemplates"

    /** 更新加速：当前选中的代理模板索引（-1=不使用代理） */
    const val updateGithubProxyIndex = "updateGithubProxyIndex"
    const val streamReadAloudAudio = "streamReadAloudAudio"
    const val pauseReadAloudWhilePhoneCalls = "pauseReadAloudWhilePhoneCalls"
    const val readAloudByMediaButton = "readAloudByMediaButton"
    const val showMangaUi = "showMangaUi"
    const val disableMangaScale = "disableMangaScale"
    const val mangaVolumeKeyPage = "mangaVolumeKeyPage"
    const val disableMangaPageAnim = "disableMangaPageAnim"
    const val paddingDisplayCutouts = "paddingDisplayCutouts"
    const val autoCheckNewBackup = "autoCheckNewBackup"

    const val dThemeName = "durThemeName"
    const val dNThemeName = "durThemeNameNight"

    /**
     * A3.5b 首启标志位：`true` = 真首装（用于暗夜紫默认主题预设），`false` = 存量用户。
     *
     * 由 `ThemeRuntimeKeys.migrateThemeFirstInstallFlag` 在 `attachBaseContext` 幂等迁移；
     * 取代原「`dNThemeName` 是否为空」判据（该判据会把只用过日间主题的存量用户误判为首装）。
     */
    const val themeFirstInstallDone = "theme_first_install_done"

    /**
     * 首装「自动套用暗夜紫外观套件」的**一次性**标记（2026-09-24 修复主题设置体系失守）。
     *
     * 原实现用 [themeFirstInstallDone] 作判据，而该键的语义是「**本机是全新安装**」（迁移后长期为 true，
     * 并非「已首装完成」）⇒ `App.kt` 每次启动都重新 `apply(kit)`，把用户此后选择的主题、外观套件、
     * 主页布局 preset 与顶栏包**全部静默还原**（实测：注入的 `themeTabBackgroundColorNight` 重启后
     * 变回套件值、`mainLayoutPreset`/`defaultTopBarStyle` 被改回 regular）。
     */
    const val appearanceKitAutoApplyDone = "appearanceKitAutoApplyDone"

    const val cPrimary = "colorPrimary"
    const val cAccent = "colorAccent"
    const val cBackground = "colorBackground"
    const val cBBackground = "colorBottomBackground"
    const val bgImage = "backgroundImage"
    const val bgImageBlurring = "backgroundImageBlurring"
    const val tNavBar = "transparentNavBar"

    const val cNPrimary = "colorPrimaryNight"
    const val cNAccent = "colorAccentNight"
    const val cNBackground = "colorBackgroundNight"
    const val cNBBackground = "colorBottomBackgroundNight"
    const val bgImageN = "backgroundImageNight"
    const val bgImageNBlurring = "backgroundImageNightBlurring"
    const val tNavBarN = "transparentNavBarNight"

    const val showReadTitleAddition = "showReadTitleAddition"
    const val readBarStyleFollowPage = "readBarStyleFollowPage"
    const val contentSelectSpeakMod = "contentReadAloudMod"
    const val editFontScale = "editFontScale"
    const val editNonPrintable = "editNonPrintable"
    const val editAutoWrap = "editAutoWrap"
    const val editAutoComplete = "editAutoComplete"
    const val showBoardLine = "showBoardLine"

    // F-P0-2 备份选择器（借鉴蛋蛋Max）高亮规则相关 keys
    const val highlightRuleDialog = "highlightRuleDialog"
    const val highlightRuleBookTitle = "highlightRuleBookTitle"
    const val highlightRuleBracketNote = "highlightRuleBracketNote"
    const val highlightRuleItems = "highlightRuleItems"
    const val highlightRuleGroups = "highlightRuleGroups"
    const val highlightRuleCurrentGroup = "highlightRuleCurrentGroup"
    // §9.5.6 高亮匹配性能治理：整章匹配总预算（毫秒，默认 300，可在「其他设置」调整）
    const val highlightMatchBudgetMs = "highlightMatchBudgetMs"

    // F-P1-8 书源/订阅源文件夹视图模式（0=列表视图, 1=文件夹视图）—— 已废弃，保留兼容
    // （theme-rss-header-layout-sync F4: 原 rssViewMode 0 引用已删除；sourceViewMode 仍被
    //   AppConfig.migrateSourceConfigIfNeeded 迁移链引用，删除会破坏老用户数据迁移，保留）
    const val sourceViewMode = "sourceViewMode"
    // F-P6 文件夹视图配置（分组样式/间距）—— 已废弃，保留兼容
    const val sourceFolderStyle = "sourceFolderStyle"
    const val sourceFolderMargin = "sourceFolderMargin"

    // 书源/订阅源布局深度重构配置（学习书架两维度独立架构）
    const val sourceGroupStyle = "sourceGroupStyle"       // 0=列表, 1=按类型, 2=按分组
    const val sourceGroupMode = "sourceGroupMode"         // D1: 0=标签(Tab平铺), 1=分组(文件夹) —— 样式维度
    const val sourceLayout = "sourceLayout"               // 0=列表, 1=紧凑, 2-6=网格2-6列
    // C-01 修复：拆分为 bookSourceSort（书源专用）+ rssSort（订阅源专用），原 sourceSort 保留兼容读取
    const val bookSourceSort = "bookSourceSort"           // 书源排序：0=手动, 1=名称, 2=启用, 3=类型, 4=分组, 5=URL, 6=更新时间
    @Deprecated("C-01 修复：改用 bookSourceSort（书源）或 rssSort（订阅源），此 key 仅保留迁移兼容读取")
    const val sourceSort = "sourceSort"                   // 旧共享排序 key（迁移兼容）
    const val sourceMargin = "sourceMargin"               // 卡片间距 0-60
    const val folderMosaicSize = "folderMosaicSize"       // 文件夹拼图档位 2/3/4（经典订阅/发现/书架共用）
    // 文件夹毛玻璃（三端共享；默认开启·中等强度 55）。设计：docs/specs/folder-glass-style-20261208
    const val folderGlassEnabled = "folderGlassEnabled"   // 毛玻璃总开关（默认 true）
    const val folderGlassLevel = "folderGlassLevel"       // 毛玻璃强度 0-100（默认 55）
    const val folderGlassPageDim = "folderGlassPageDim"   // 页面底压暗 0-100（默认 0 = 完全透出壁纸）
    const val folderPanelLiquidGlass = "folderPanelLiquidGlass" // 展开面板液态玻璃（Android 13+，默认 false）
    const val exploreFolderView = "exploreFolderView"     // 经典发现「文件夹视图」开关（默认关）
    const val exploreFolderOrder = "exploreFolderOrder"   // 发现文件夹自身顺序（groupKey 逗号串）
    const val rssFolderOrder = "rssFolderOrder"           // 订阅文件夹自身顺序（groupKey 逗号串）
    const val sourceConfigMigrated = "sourceConfigMigrated"  // 迁移标志（布尔）
    // 订阅源排序（C-01 启用，原为死代码 C-05）：0=手动/1=名称/2=启用/3=类型/4=分组/5=URL/6=更新时间（与 bookSourceSort 语义统一）
    const val rssSort = "rssSort"
    const val rssSortAscending = "rssSortAscending"
    // 订阅文章列表：用户刷新（下拉/登录后/首次取数）并取到新数据后是否自动回到顶部第一条
    // true（默认，老模式）= 回顶；false（新模式）= 按条目 key 锚定刷新前位置
    const val rssArticleRefreshToTop = "rssArticleRefreshToTop"
    // M2 SourceContentFilter：BookSource 视频源 WebView 资源过滤（借鉴 RssSource contentWhitelist/contentBlacklist 机制）
    const val bookSourceContentBlacklist = "bookSourceContentBlacklist"
    const val bookSourceContentWhitelist = "bookSourceContentWhitelist"
    // M3 SourceCacheManager：BookSource 视频源 WebView 缓存策略（借鉴 RssSource cacheFirst 机制）
    const val bookSourceCacheFirst = "bookSourceCacheFirst"
    // M5 SourceWebViewController：BookSource 视频源 WebView JS 注入（借鉴 RssSource injectJs 机制）
    const val bookSourceInjectJs = "bookSourceInjectJs"
    // 阅读记录小组件（archive ReadRecordWidgetStore 依赖）
    const val readRecordRecentSnapshots = "readRecordRecentSnapshots"
    const val readRecordGoalConfig = "readRecordGoalConfig"
    const val readRecordComponents = "readRecordComponents"

    // ===== ui-redesign-m3 主题扩展（P1E：主题架构 v2 相关常量，增量合并不覆盖已有）=====
    // 字体（日夜拆分）
    const val fontScaleN = "fontScaleNight"
    const val uiFontPath = "ui_font_path"
    const val uiFontPathN = "ui_font_path_night"
    const val titleFontPath = "title_font_path"
    const val titleFontPathN = "title_font_path_night"
    const val uiFontColor = "ui_font_color"
    const val uiFontColorN = "ui_font_color_night"
    const val titleFontColor = "title_font_color"
    const val titleFontColorN = "title_font_color_night"
    const val bookCoverShadow = "bookCoverShadow"
    // 圆角/透明度/底色扩展（日夜拆分）
    const val uiCornerScale = "uiCornerScale"
    const val uiCornerScaleN = "uiCornerScaleNight"
    /** 4.24 减弱视觉效果（无障碍/低端机）：开启后模糊降级为纯色、缩放与转场跳过 */
    const val reduceVisualEffects = "reduceVisualEffects"
    /** CT-F-02 / 8F.6：外观风格档位（classic/archive），仅影响页面级间距 */
    const val uiStyle = "uiStyle"
    const val uiCornerEffectMode = "uiCornerEffectMode"
    const val uiCornerEffectLevel = "uiCornerEffectLevel"
    const val uiLayoutAlpha = "uiLayoutAlpha"
    const val uiLayoutAlphaN = "uiLayoutAlphaNight"
    const val dialogAlpha = "dialogAlpha"
    const val dialogAlphaN = "dialogAlphaNight"
    const val uiCornerSearchFollow = "uiCornerSearchFollow"
    const val uiCornerSearchFollowN = "uiCornerSearchFollowNight"
    // 🔴 已删除 `uiCornerReplyFollow` / `uiCornerReplyFollowNight`（2026-10-16 NEW-87 第二部分）：
    // 「回复栏跟随圆角」无可感效果（消费点 `UiCorner.replyRadius` 零调用、仓内不存在任何「回复栏」视图，
    // 上游 Archive 亦零消费）⇒ 退役整条存储链；旧备份中的该键由 `BackupConfig.ignorePrefKeys` 忽略，不再写回。
    const val themeCardColor = "themeCardColor"
    const val themeCardColorN = "themeCardColorNight"
    const val themeMutedColor = "themeMutedColor"
    const val themeMutedColorN = "themeMutedColorNight"
    const val themeSearchFieldBackgroundColor = "themeSearchFieldBackgroundColor"
    const val themeSearchFieldBackgroundColorN = "themeSearchFieldBackgroundColorNight"
    const val themeTabBackgroundColor = "themeTabBackgroundColor"
    const val themeTabBackgroundColorN = "themeTabBackgroundColorNight"
    const val themeShelfColor = "themeShelfColor"
    const val themeShelfColorN = "themeShelfColorNight"
    const val themeCardShadow = "themeCardShadow"
    const val themeCardShadowN = "themeCardShadowNight"
    const val themeCardBackgroundBlur = "themeCardBackgroundBlur"
    const val themeCardBackgroundBlurN = "themeCardBackgroundBlurNight"
    // 主题背景图扩展
    const val bgImageCrop = "backgroundImageCrop"
    const val bgImageNCrop = "backgroundImageNightCrop"
    const val bookInfoBgImage = "bookInfoBackgroundImage"
    const val bookInfoBgImageN = "bookInfoBackgroundImageNight"
    const val panelBgImage = "panelBackgroundImage"
    const val panelBgImageN = "panelBackgroundImageNight"
    const val panelBgScaleType = "panelBackgroundScaleType"
    const val panelBgScaleTypeN = "panelBackgroundScaleTypeNight"
    const val panelBorderColor = "panelBorderColor"
    const val panelBorderColorN = "panelBorderColorNight"
    const val panelBorderAlpha = "panelBorderAlpha"
    const val panelBorderAlphaN = "panelBorderAlphaNight"
    // 高级标题（AdvancedTitle）
    const val advancedTitleConfig = "advancedTitleConfig"
    const val advancedTitleLottieJson = "advancedTitleLottieJson"
    const val advancedTitleLottiePath = "advancedTitleLottiePath"
    const val advancedTitleHeightFactor = "advancedTitleHeightFactor"
    const val advancedTitlePackage = "advancedTitlePackage"
    // ===== ui-redesign-m3 布局/外观套件（P1E：config 新类依赖，对齐 archive）=====
    const val mainLayoutPreset = "mainLayoutPreset"
    const val currentAppearanceKitId = "currentAppearanceKitId"
    const val defaultTopBarStyle = "defaultTopBarStyle"
    const val defaultTopBarShowSearch = "defaultTopBarShowSearch"
    // 🔴 已删除 `floatingBottomBarHideSearch`（2026-09-27 用户裁决：删除底栏悬浮搜索按钮）。
    // 该键在非 floating 模式会被底栏套装静默回退，且其存在意义已随按钮删除而消失；
    // 旧备份中的该键由 `BackupConfig.ignorePrefKeys` 忽略，不再写回。
    const val navigationBarPackageDay = "navigationBarPackageDay"
    const val navigationBarPackageNight = "navigationBarPackageNight"
    const val topBarPackageDay = "topBarPackageDay"
    const val topBarPackageNight = "topBarPackageNight"
    const val bottomBarLayoutMode = "bottomBarLayoutMode"
    const val bottomBarSidebarGravity = "bottomBarSidebarGravity"
    const val bottomBarEffectMode = "bottomBarEffectMode"

    /**
     * 底栏图标下是否显示文字（2026-12-13 用户裁定：「设置一个开关，默认关闭文字，跟原来效果一样」）。
     *
     * 默认 false = 保持 icon-only 原有观感（浮动底栏 48dp / 图标 23dp）；
     * true 才切 labeled（62dp / 22dp 图标 + 11sp 标签）。
     */
    const val bottomBarShowLabels = "bottomBarShowLabels"

    /**
     * 主界面底栏四栏目点击切换是否播放滑动过渡动画。
     *
     * 默认 true：四栏统一走 `ViewPager` 平滑切换；false 时四栏均瞬时切换。
     */
    const val mainTabSwitchAnimation = "mainTabSwitchAnimation"
    const val liquidGlassLevel = "liquidGlassLevel"
    const val frostedGlassLevel = "frostedGlassLevel"
    const val themePackageSyncTasks = "themePackageSyncTasks"
    // 封面收藏（CoverCollection）
    const val coverCollectionDay = "coverCollectionDay"
    const val coverCollectionNight = "coverCollectionNight"
    const val coverCollectionModeDay = "coverCollectionModeDay"
    const val coverCollectionModeNight = "coverCollectionModeNight"
    // R48：封面统一页上次停留的顶层 Tab（book/folder，缺省 book）
    const val coverManageLastTab = "coverManageLastTab"
    // 主题级文件夹封面（R42 / KitComponentType.FOLDER_COVER，值为 folderCovers 目录名）
    const val folderCoverDay = "folderCoverDay"
    const val folderCoverNight = "folderCoverNight"
    // R45：文件夹封面集合模式（空=跟随包默认；值 sequence/random/specified）与指定封面（统一/逐文件夹）
    const val folderCoverModeDay = "folderCoverModeDay"
    const val folderCoverModeNight = "folderCoverModeNight"
    const val folderCoverSpecifiedDay = "folderCoverSpecifiedDay"
    const val folderCoverSpecifiedNight = "folderCoverSpecifiedNight"
    const val folderCoverSpecifiedMapDay = "folderCoverSpecifiedMapDay"
    const val folderCoverSpecifiedMapNight = "folderCoverSpecifiedMapNight"

    // R47：按主题套件的文件夹封面配置（JSON: kitId -> {day,night: KitFolderCoverConfig}）
    const val folderCoverKitConfigs = "folderCoverKitConfigs"
    // 书籍详情页组件/样式
    const val bookInfoComponents = "bookInfoComponents"
    const val bookInfoPageStyle = "bookInfoPageStyle"
    // 主题资源目录名
    const val dThemeDirName = "durThemeDirName"
    const val dNThemeDirName = "durThemeDirNameNight"

    // ===== archive-ui P1-F：AI 助手 + discovery 发现页配置常量（增量合并不覆盖已有）=====
    // discovery 发现页（AiSettingsTool / modernDiscovery 依赖）
    const val discoverySuiteConfig = "discoverySuiteConfig"
    const val selectedDiscoverySuiteId = "selectedDiscoverySuiteId"
    const val modernRssPage = "modernRssPage"
    // REQ-12 / tasks 2.3：订阅正文含 <video> 时自动转内置播放器（键名由设计固定，禁改）
    const val rssAutoVideoToPlayer = "rssAutoVideoToPlayer"
    // W7 8.2 / REQ-30：文章级离线预取开关（打开文章即把该文章全部图片预下到磁盘缓存；默认关）
    const val imageArticlePrefetch = "imageArticlePrefetch"
    // W2 / REQ-14 / AD-05：视频嗅探赛马化开关（默认开；关闭即回落原串行链，见 ExoPlayerHelper.sniffVideoType）
    const val sniffRaceEnabled = "sniffRaceEnabled"
    const val discoveryPageLayout = "discoveryPageLayout"
    const val mergedDiscoveryRssTarget = "mergedDiscoveryRssTarget"
    const val modernDiscoverySourceUrl = "modernDiscoverySourceUrl"
    const val modernDiscoveryTagUrls = "modernDiscoveryTagUrls"
    const val modernRssSourceUrl = "modernRssSourceUrl"
    const val discoveryPageMode = "discoveryPageMode"
    const val modernDiscoveryPage = "modernDiscoveryPage"
    // AI 助手
    const val aiAssistantEnabled = "aiAssistantEnabled"
    const val aiProviderList = "aiProviderList"
    const val aiCurrentProviderId = "aiCurrentProviderId"
    const val aiModelConfigList = "aiModelConfigList"
    const val aiCurrentModelId = "aiCurrentModelId"
    const val aiAskModelId = "aiAskModelId"
    const val aiSummaryModelId = "aiSummaryModelId"
    /** W8 名场面书签：打标时是否调用 AI 生成一句话描述与标签（默认开；关闭或未配置 AI 时降级为原文片段） */
    const val aiSceneDescEnabled = "aiSceneDescEnabled"
    const val aiReadAloudRoleModelId = "aiReadAloudRoleModelId"
    const val aiReadAloudRoleBackupModelId = "aiReadAloudRoleBackupModelId"
    const val aiReadAloudRoleFirstResponseTimeoutSeconds = "aiReadAloudRoleFirstResponseTimeoutSeconds"
    const val aiReadAloudAudioModelId = "aiReadAloudAudioModelId"
    const val aiReadAloudAudioBackupModelId = "aiReadAloudAudioBackupModelId"
    const val aiMcpServerList = "aiMcpServerList"
    const val aiChatSessionList = "aiChatSessionList"
    const val aiReadHistoryList = "aiReadHistoryList"
    const val aiCurrentChatSessionId = "aiCurrentChatSessionId"
    const val aiChatCompanionList = "aiChatCompanionList"
    const val aiCurrentChatCompanionId = "aiCurrentChatCompanionId"
    const val aiChatAutoSpeakEnabled = "aiChatAutoSpeakEnabled"
    const val aiThinkingToolbarEnabled = "aiThinkingToolbarEnabled"
    const val aiSystemPrompt = "aiSystemPrompt"
    const val aiSkillPrompt = "aiSkillPrompt"
    const val aiSkillList = "aiSkillList"
    const val aiWorldBookList = "aiWorldBookList"
    const val aiPersonaList = "aiPersonaList"
    const val aiCurrentPersonaId = "aiCurrentPersonaId"
    const val aiImageProviderList = "aiImageProviderList"
    const val aiCurrentImageProviderId = "aiCurrentImageProviderId"
    const val aiReadAloudRoleEnabled = "aiReadAloudRoleEnabled"
    const val aiReadAloudRoleThreadCount = "aiReadAloudRoleThreadCount"
    const val aiReadAloudRoleContextParagraphs = "aiReadAloudRoleContextParagraphs"
    const val aiReadAloudRoleMergeGapParagraphs = "aiReadAloudRoleMergeGapParagraphs"
    const val aiReadAloudRolePrompt = "aiReadAloudRolePrompt"
    const val aiReadAloudRoleMode = "aiReadAloudRoleMode"
    const val aiReadAloudRolePreprocess = "aiReadAloudRolePreprocess"
    const val aiReadAloudRolePreprocessRules = "aiReadAloudRolePreprocessRules"
    const val aiReadAloudBgmEnabled = "aiReadAloudBgmEnabled"
    const val aiReadAloudBgmPrompt = "aiReadAloudBgmPrompt"
    const val aiReadAloudSoundEffectPrompt = "aiReadAloudSoundEffectPrompt"
    const val aiReadAloudBgmVolume = "aiReadAloudBgmVolume"
    const val aiReadAloudSfxVolume = "aiReadAloudSfxVolume"
    const val readAloudSpeakerLoudnessEnabled = "readAloudSpeakerLoudnessEnabled"
    const val readAloudTargetVoiceVolume = "readAloudTargetVoiceVolume"
    const val readAloudMaxSpeakerGain = "readAloudMaxSpeakerGain"
    const val readAloudNarratorBaseGain = "readAloudNarratorBaseGain"
    const val readAloudSpeakerLoudnessStats = "readAloudSpeakerLoudnessStats"
    const val aiReadAloudAutoCreateCharacters = "aiReadAloudAutoCreateCharacters"
    const val aiReadAloudAutoCreateCharacterPrompt = "aiReadAloudAutoCreateCharacterPrompt"
    const val aiReadAloudAutoCreateAvatar = "aiReadAloudAutoCreateAvatar"
    const val aiContextCompressionEnabled = "aiContextCompressionEnabled"
    const val aiContextWindowTokens = "aiContextWindowTokens"
    const val aiThinkingContextTokens = "aiThinkingContextTokens"
    const val aiEnterToSend = "aiEnterToSend"
    const val aiChatAgentMode = "aiChatAgentMode"
    const val aiEnabledToolNames = "aiEnabledToolNames"
    const val aiEnabledToolNamesVersion = "aiEnabledToolNamesVersion"
    const val aiReadToolMode = "aiReadToolMode"
    const val aiAgentMaxToolRounds = "aiAgentMaxToolRounds"
    const val aiAgentToolMaxAttempts = "aiAgentToolMaxAttempts"
    const val aiAgentToolRetryBackoffMillis = "aiAgentToolRetryBackoffMillis"
    const val aiTavilyEnabled = "aiTavilyEnabled"
    const val aiTavilyApiKey = "aiTavilyApiKey"
    const val aiTavilyBaseUrl = "aiTavilyBaseUrl"
    const val aiTavilySearchDepth = "aiTavilySearchDepth"
    const val aiTavilyTopic = "aiTavilyTopic"
    const val aiTavilyMaxResults = "aiTavilyMaxResults"
    const val aiFloatingBallSide = "aiFloatingBallSide"
    const val aiFloatingBallYPercent = "aiFloatingBallYPercent"
    // ===== archive-ui P1-F：archive AppConfig 依赖的 PreferKey 常量（合并时补入本文件） =====
    const val aiBaseUrl = "aiBaseUrl"
    const val aiApiKey = "aiApiKey"
    const val aiCurrentModel = "aiCurrentModel"
    const val aiModelList = "aiModelList"
    const val bookshelfListItemStyle = "bookshelfListItemStyle"
    const val bookshelfListIntroLines = "bookshelfListIntroLines"
    const val bookshelfHiddenTags = "bookshelfHiddenTags"
    const val bookshelfGroupTags = "bookshelfGroupTags"
    const val bookshelfReturnToTopAfterRead = "bookshelfReturnToTopAfterRead"
    const val loadCoverHighQuality = "loadCoverHighQuality"
    const val readAloudFloatingFontSize = "readAloudFloatingFontSize"
    const val readAloudFloatingBackgroundAlpha = "readAloudFloatingBackgroundAlpha"
    const val readAloudFloatingHeightPercent = "readAloudFloatingHeightPercent"
    const val forceSoftwareParagraphBubble = "forceSoftwareParagraphBubble"
    const val syncThemePackages = "syncThemePackages"
    const val mainTransparentStatusBar = "mainTransparentStatusBar"
    const val immersiveManageBar = "immersiveManageBar"
    const val highBrush = "highBrush"
    const val epubReadEngine = "epubReadEngine"
    const val epubCoreScheduleMode = "epubCoreScheduleMode"
    // 文本富渲染（epub-md-rich-rendering 阶段 3.2）：md 内容走 WebView 富渲染面（mermaid/公式/代码高亮）。
    // 关闭 ⇒ 回落 canvas 的 <usehtml> HTML 渲染（可用但无 mermaid/公式）。
    const val mdRichRender = "mdRichRender"
    // 阅读页面模板（epub-md-rich-rendering 阶段 4.8a）：当前应用的模板 id；
    // 空串 = 「跟随主题」（按日夜取默认款，哨兵值单源 ReaderTemplateSelection.FollowTheme）。
    const val readerTemplate = "readerTemplate"
    // 阅读页面模板**整体开关**（epub-md-rich-rendering 阶段 4.9）：关闭 ⇒ 文本类内容完全走既有
    // canvas 路径（等同没有模板系统，无残留）；开启 ⇒ 按当前选定模板渲染。
    const val readerTemplateEnabled = "readerTemplateEnabled"
    // 装饰强度（epub-md-rich-rendering 阶段 4.8d / TPL-17②）：0=无 1=轻 2=中 3=强，默认 2（AD-33 默认克制）。
    const val readerTemplateDecoration = "readerTemplateDecoration"
    // 专注模式（阶段 4.8d / TPL-17③）：开启 ⇒ 隐藏全部页面装饰，仅留正文（与原型旗舰套件同语义）。
    const val readerTemplateFocusMode = "readerTemplateFocusMode"
    const val fastScrollerTouchTargetDp = "fastScrollerTouchTargetDp"
    const val readMenuAlpha = "readMenuAlpha"
    // 管理页背景透明度（ui-theme-governance-polish P6）：单 key 不分日夜（管理页日夜同源背景，
    // 显式决策非静默偏离 dialogAlpha 的分 key 范式），get/set 双向 coerceIn(0,100)
    const val manageBgAlpha = "manageBgAlpha"
    // AD-06 / 3.3：全新安装首启默认值幂等标记（写入首装默认键后置 true，防重复执行）
    const val uiFreshDefaultsApplied = "uiFreshDefaultsApplied"
    // 全新安装首启待自动套用「流光幻境」主题套件的一次性标记：
    // 仅 FreshInstallDefaults 在全新安装时写 true；IO 阶段流光套件预置并成功套用后清 false。
    // 独立于 uiFreshDefaultsApplied，避免历史上已首装过但尚未自动套用套件的用户被误覆盖。
    const val uiFreshFlowKitPending = "uiFreshFlowKitPending"
    // 存量默认外观用户一次性迁移至「流光幻境 + 夜间」的标记：
    // 仅对仍处于未自定义默认外观（暗夜紫/未配置主题与布局）的存量安装写 true，避免每次启动重复迁移，
    // 也避免覆盖已自选主题/套件/顶栏/底栏/导航栏的用户配置。
    const val uiLegacyFlowDefaultMigrated = "uiLegacyFlowDefaultMigrated"
    // 证书策略（2026-09-21 用户裁决）：全项目 WebView/网络层一律静默放行，开关已删除
    // （原 sslCertPassThrough 键废弃：关闭态会引入拦截+确认弹窗，与「禁止拦截默认拒绝」冲突）
    // F180：沉浸式播放器首次手势引导卡是否已展示（一次性；展示并点「知道了」后置 true）
    const val videoGestureGuideShown = "videoGestureGuideShown"
    // F48：发现分类页「长按书籍可预览」一次性提示是否已展示（展示后关闭或首次成功长按即置 true）
    const val exploreShowPreviewHintShown = "exploreShowPreviewHintShown"
    // EPUB 首屏加载模板（reader-theme-family 3.12）：当前选定的首屏模板 id；
    // 空串 = 默认内置第一套（哨兵值单源 ReaderFeatureDefaults.LOADING_TEMPLATE_ID）。
    const val epubLoadingTemplate = "epubLoadingTemplate"
    // 自定义首屏加载模板库（JSON 数组文本）。内置三套是常量、**不进本键**（不可被用户改写）。
    const val epubLoadingTemplates = "epubLoadingTemplates"
    // R39.2：首屏效果总开关（默认 true，不影响已配置用户）；false 时进入阅读器不播放首屏加载模板。
    const val epubLoadingEnabled = "epubLoadingEnabled"

    // SD-02：无 kid 时的流式解密开关。默认 false——优先走「下载解密到本地明文」（对设备零依赖）；
    // 打开后才用 CencStreamingDataSource（边读边解，拖立即降级）。
    const val cencStreamingDecrypt = "cencStreamingDecrypt"

    // P1（2026-11-25 真机）：有 kid 时是否优先 DRM/ClearKey。默认 false——
    // 真机虽声明支持 ClearKey，但 DefaultDrmSessionMgr 会话构建失败导致 1004 播放失败；
    // 默认改走「下载 + 本地解密」，仅在用户显式需要 DRM 时打开。
    const val cencDrmPreferred = "cencDrmPreferred"

    // ===== web-mcp-productization 一期：Web 鉴权（三级令牌 + 过渡开关 + 首启引导）=====
    // 令牌在 Preferences 中只存 SHA-256 摘要（十六进制），永不落明文（REQ-1-102）
    const val webTokenReadonly = "webTokenReadonly"
    const val webTokenManage = "webTokenManage"
    const val webTokenAdmin = "webTokenAdmin"
    // 最近一次生成时间（毫秒时间戳），供设置页展示（REQ-1-602）
    const val webTokenGeneratedAt = "webTokenGeneratedAt"
    // 过渡开关：false（默认）= 写操作强制令牌 / 读放行；true = 全端点强制（REQ-1-108）
    const val webAuthStrict = "webAuthStrict"
    // 免鉴权直连开关：true = MCP/REST/WS 全部按 ADMIN 直连且跳过危险工具端侧确认（默认 false）
    const val webAuthDisabled = "webAuthDisabled"
    // S2 首启引导卡一次性标志（REQ-1-605）
    const val webServiceFirstLaunchDone = "webServiceFirstLaunchDone"
    // ===== ai-source-debug-loop：调试卷支路开关（默认 true；关闭后即使三条件满足也回落三级令牌校验）=====
    // 仅 debug 变体读取（release 的 WebAuthDebugBranch 恒 false，不读该键）
    const val webAuthDebugBranch = "webAuthDebugBranch"
}

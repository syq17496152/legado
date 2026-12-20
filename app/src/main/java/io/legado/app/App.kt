package io.legado.app

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.toColorInt
import androidx.work.Configuration as WorkConfiguration
import com.bumptech.glide.Glide
import com.github.liuyueyi.quick.transfer.constants.TransType
import com.jeremyliao.liveeventbus.LiveEventBus
import com.jeremyliao.liveeventbus.logger.DefaultLogger
import com.script.rhino.ReadOnlyJavaObject
import com.script.rhino.RhinoClassShutter
import com.script.rhino.RhinoScriptEngine
import com.script.rhino.RhinoWrapFactory
import io.legado.app.base.AppContextWrapper
import io.legado.app.constant.AppConst.channelIdDownload
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppConst.channelIdReadAloud
import io.legado.app.constant.AppConst.channelIdWeb
import io.legado.app.constant.AppConst.channelIdAiTask
import io.legado.app.constant.AppConst.channelIdCast
import io.legado.app.constant.AppConst.channelIdRssUpdate
import io.legado.app.constant.AppConst.channelIdBackup
import io.legado.app.constant.AppConst.channelIdAutoTask
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.ExploreRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.help.AppFreezeMonitor
import io.legado.app.help.AppWebDav
import io.legado.app.help.CacheManager
import io.legado.app.help.CrashHandler
import io.legado.app.help.cache.ExploreResultCache
import io.legado.app.help.cache.RssResultCache
import io.legado.app.help.crash.ExitInfoRecorder
import io.legado.app.help.DefaultData
import io.legado.app.help.DispatchersMonitor
import io.legado.app.help.ForegroundState
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.MemoryPressure
import io.legado.app.help.RuleBigDataHelp
import io.legado.app.help.http.HttpTempFileStore
import io.legado.app.help.memory.MemoryGovernor
import io.legado.app.help.memory.PixelBudget
import io.legado.app.help.perf.StartupTrace
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.ThemeConfig.applyDayNight
import io.legado.app.help.config.ThemeConfig.applyDayNightInit
import io.legado.app.help.config.ThemePackageManager
import io.legado.app.help.config.TopBarConfig
import io.legado.app.lib.theme.ThemeRuntimeKeys
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.webView.WebViewPool
import io.legado.app.model.ImageProvider
import io.legado.app.model.localBook.epubcore.facade.EpubCoreProvider
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.utils.buildMainHandler
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers.IO
import io.legado.app.help.http.Cronet
import io.legado.app.help.http.ObsoleteUrlFactory
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.rhino.BookScriptObject
import io.legado.app.help.readaloud.TtsCacheSweep
import io.legado.app.help.readaloud.prebuild.TtsPrebuildManager
import io.legado.app.help.rhino.BookSourceGuardLog
import io.legado.app.help.rhino.NativeBaseSource
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.storage.Backup
import io.legado.app.model.AutoTask
import io.legado.app.model.BookCover
import io.legado.app.service.AutoTaskWorkManagerConfig
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.LogUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isDebuggable
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.io.File
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.logging.Level

class App : Application(), WorkConfiguration.Provider {

    private lateinit var oldConfig: Configuration

    /** W2-3.2.4：WorkManager 按需初始化（Manifest 已移除自动初始化；只有主进程会走到）。 */
    override val workManagerConfiguration: WorkConfiguration
        get() = AutoTaskWorkManagerConfig.build(isDebuggable)

    /** W2-3.8：短路子进程标记——`onCreate` 短路挡不住系统回调，回调读 `AppConfig` 会永久类初始化失败。 */
    @Volatile
    private var isChildProcess = false

    // B13 内存压力监控：定时轮询，小堆 3s / 大堆 10s
    private val memoryTrimHandler by lazy { buildMainHandler() }
    /** crash-hardening：观测模式打点用（只在档位变化时输出一条，避免日志洪水） */
    private var lastLoggedPressureLevel = MemoryPressure.PressureLevel.NORMAL
    /** OOM v6.6：上一轮 Governor 档位（只在跃迁时触发回收/回弹，避免每 3s 抖动）。 */
    private var lastGovernorLevel = MemoryPressure.PressureLevel.NORMAL
    private var governorRegistered = false
    private val memoryTrimRunnable = object : Runnable {
        override fun run() {
            // 既有行为（保持不变）：低内存时按原口径清理
            MemoryPressure.throttleTrim(::trimAppMemory)
            // crash-hardening AD-01/AD-09：四档前馈。默认观测模式（总开关关闭）⇒ 只算档位 + 打点
            val level = MemoryPressure.refreshLevel()
            // OOM v6.6：Governor 档位跃迁时收缩/回弹（独立于 crashHardeningActionsEnabled）。
            PixelBudget.enabled = AppConfig.pixelBudgetEnabled
            MemoryGovernor.enabled = AppConfig.memoryGovernorEnabled
            if (level != lastGovernorLevel) {
                lastGovernorLevel = level
                Coroutine.async(executeContext = IO) {
                    kotlin.runCatching {
                        if (level == MemoryPressure.PressureLevel.NORMAL) {
                            MemoryGovernor.onRecover()
                        } else {
                            MemoryGovernor.onPressure(level)
                        }
                    }
                }
            }
            if (level != lastLoggedPressureLevel) {
                lastLoggedPressureLevel = level
                kotlin.runCatching {
                    AppLog.putDebugWithTag(
                        AppLog.TAG_MEMORY_PRESSURE,
                        "压力档位=${level.name} avail=${MemoryPressure.availableMemory() / (1024 * 1024)}MB" +
                            " used=${MemoryPressure.usedMemory() / (1024 * 1024)}MB" +
                            " max=${MemoryPressure.maxMemory / (1024 * 1024)}MB" +
                            " actions=${MemoryPressure.actionsEnabled()}",
                        level = if (level == MemoryPressure.PressureLevel.NORMAL) AppLog.Level.INFO
                        else AppLog.Level.WARN
                    )
                }
                // 回到 NORMAL：解除 WebView 池的缓存上限覆盖（否则 maxCached 会一直停在 0）。
                // 与总开关无关：即便用户在 CRITICAL 期间关掉开关，也必须恢复缓存策略。
                if (level == MemoryPressure.PressureLevel.NORMAL) {
                    Coroutine.async(executeContext = IO) {
                        kotlin.runCatching { WebViewPool.trim(level) }
                    }
                }
            }
            if (level != MemoryPressure.PressureLevel.NORMAL &&
                MemoryPressure.actionsEnabled() &&
                MemoryPressure.allowActions()
            ) {
                applyPressureActions(level)
            }
            memoryTrimHandler.postDelayed(
                this,
                if (MemoryPressure.isSmallHeap) 3_000L else 10_000L
            )
        }
    }

    /**
     * crash-hardening：按压力档位执行降载动作（AD-01/AD-02/AD-03）。
     *
     * 安全约束（design §8.2）：
     * - 只动缓存/展示参数，不动任何数据写盘路径；
     * - 后台线程执行（WebView 的 destroy 由 WebViewPool 内部切主线程）；
     * - 每步 runCatching，任何失败都不影响主流程。
     */
    private fun applyPressureActions(level: MemoryPressure.PressureLevel) {
        val trimLevel = when (level) {
            MemoryPressure.PressureLevel.MODERATE ->
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE

            MemoryPressure.PressureLevel.LOW ->
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW

            MemoryPressure.PressureLevel.CRITICAL, MemoryPressure.PressureLevel.NORMAL ->
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        }
        Coroutine.async(executeContext = IO) {
            kotlin.runCatching { WebViewPool.trim(level) }
            kotlin.runCatching { CacheManager.trimMemory(trimLevel) }
            kotlin.runCatching { ImageProvider.trimMemory(trimLevel) }
            kotlin.runCatching { CoverImageView.trimMemory(trimLevel) }
            kotlin.runCatching { Glide.get(this@App).trimMemory(trimLevel) }
            if (level == MemoryPressure.PressureLevel.CRITICAL) {
                kotlin.runCatching { EpubCoreProvider.onMemoryPressure(trimLevel) }
            }
            kotlin.runCatching {
                AppLog.putDebugWithTag(
                    AppLog.TAG_MEMORY_PRESSURE,
                    "降载动作已执行 level=${level.name} trim=$trimLevel",
                    level = AppLog.Level.WARN
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val processName = currentProcessName()
        if (isShortCircuitProcess(processName)) {
            // 子进程（quickjs 沙箱 / 网页登录）只承载单一职责：不初始化 DB/通知/网络/CrashHandler
            return
        }
        // R20.1 冷启动打点（debug 变体输出 logcat/Trace，release 空实现）
        StartupTrace.mark("app.onCreate.enter")
        StartupTrace.begin("app.onCreate")
        // 预取闸门（review P0-1）：维护进程前后台状态，后台/锁屏时停止分片预取
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                ForegroundState.onActivityStarted()
            }

            override fun onActivityStopped(activity: Activity) {
                ForegroundState.onActivityStopped()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        CrashHandler(this)
        // MCP 内腿服务（8765）· debug 变体专属（release 为空实现）：web-mcp-productization 二期 tasks 5.1
        DebugAppHook.onAppCreate()
        // Cronet 500（cronet-bundled）不再暴露 org.chromium.base.ThreadUtils 的线程断言测试钩子
        // hasSubtleSideEffectsSetThreadAssertsDisabledForTesting（150 时代用于禁用线程断言），此处移除调用
        oldConfig = Configuration(resources.configuration)
        // F-暗夜紫默认主题：首次安装时将暗夜紫设为夜间主题配置
        // 语义：夜间主题名（dNThemeName）未设置时预设暗夜紫配色；themeMode 亦未设置时才强制夜间模式（themeMode="2"）；
        // 已设置过夜间主题名的用户不受影响，保留原配色。
        // A3.5b：改用独立首启标志位判定——原「dNThemeName 为空」会把**只用过日间主题、从不设夜间主题
        // 的存量用户**误判为首装，进而强制切夜间 + 改顶栏样式（灾难性覆盖用户主题）。
        // 标志位由 ThemeRuntimeKeys.migrateThemeFirstInstallFlag 在 attachBaseContext 幂等迁移。
        val firstInstallDarkPurple = getPrefBoolean(PreferKey.themeFirstInstallDone, false)
        // set-fresh-install-defaults-20261220：全新安装（versionCode==0 且未写首装默认）默认主题改为
        // 「流光幻境」夜间模式，由 IO 阶段套件预置后一次性自动套用；此处跳过暗夜紫同步配色预设，
        // 避免首帧闪暗夜紫与脏写入。存量未自定义默认外观用户由下方 R2 一次性迁移接管；
        // 已自选主题/套件/外观结构的存量用户原样保留（仍走原暗夜紫/自定义路径）。
        val freshInstallNow = LocalConfig.versionCode == 0L &&
            !getPrefBoolean(PreferKey.uiFreshDefaultsApplied, false)
        // set-fresh-install-defaults-20261220 R2：存量安装（versionCode>0）若仍处于未自定义的默认外观
        // （旧默认暗夜紫或从未配置主题/套件/顶栏/底栏/导航栏），本次升级一次性迁移为「流光幻境 + 夜间」：
        // 写夜间模式 + 待套用流光套件标记并清掉一次性自动套用保护，由 IO 阶段执行一次套用；记迁移标记防重入。
        // 已自选主题/套件/外观结构的用户不满足判据，原样保留其配置。
        val legacyFlowMigrate = !freshInstallNow &&
            LocalConfig.versionCode != 0L &&
            AppearanceKitManager.shouldMigrateLegacyDefaultsToFlowImage(
                alreadyMigrated = getPrefBoolean(PreferKey.uiLegacyFlowDefaultMigrated, false),
                signals = AppearanceKitManager.LegacyFlowDefaultSignals(
                    currentKitId = getPrefString(PreferKey.currentAppearanceKitId),
                    dayThemeName = getPrefString(PreferKey.dThemeName),
                    nightThemeName = getPrefString(PreferKey.dNThemeName),
                    themeMode = getPrefString(PreferKey.themeMode),
                    mainLayoutPreset = getPrefString(PreferKey.mainLayoutPreset),
                    bottomBarLayoutMode = getPrefString(PreferKey.bottomBarLayoutMode),
                    bottomBarEffectMode = getPrefString(PreferKey.bottomBarEffectMode),
                    bottomBarShowLabels = if (appCtx.defaultSharedPreferences.contains(PreferKey.bottomBarShowLabels)) {
                        getPrefBoolean(PreferKey.bottomBarShowLabels, true)
                    } else {
                        null
                    },
                    dayTopBarPackage = getPrefString(PreferKey.topBarPackageDay),
                    nightTopBarPackage = getPrefString(PreferKey.topBarPackageNight),
                    dayNavigationBarPackage = getPrefString(PreferKey.navigationBarPackageDay),
                    nightNavigationBarPackage = getPrefString(PreferKey.navigationBarPackageNight)
                )
            )
        if (legacyFlowMigrate) {
            // 注意：必须显式 .apply() 提交 Editor；`.edit().apply { ... }` 会命中 Kotlin 作用域函数而不落盘。
            appCtx.defaultSharedPreferences.edit()
                .putString(PreferKey.themeMode, "2")
                .putBoolean(PreferKey.uiFreshFlowKitPending, true)
                .putBoolean(PreferKey.appearanceKitAutoApplyDone, false)
                .putBoolean(PreferKey.uiLegacyFlowDefaultMigrated, true)
                .apply()
        }
        if (firstInstallDarkPurple && !freshInstallNow && !legacyFlowMigrate) {
            // T12（theme-arch-gap）：字面量换 DARK_PURPLE_THEME_NAME 常量
            // theme-fontscale-daynight AD-03：改读代码内置配置（历史 themeConfig.json 资产已移除）
            val purple = AppearanceKitManager.darkPurpleNightConfig()
            val presetMode = getPrefString(PreferKey.themeMode).isNullOrBlank()
            if (presetMode) {
                // T11（theme-arch-gap）：首装预设合并单 editor 批量提交（原逐键多次 apply 非原子）
                appCtx.defaultSharedPreferences.edit().apply {
                    purple?.let { c ->
                        putString(PreferKey.dNThemeName, c.themeName)
                        putInt(PreferKey.cNPrimary, c.primaryColor.toColorInt())
                        putInt(PreferKey.cNAccent, c.accentColor.toColorInt())
                        putInt(PreferKey.cNBackground, c.backgroundColor.toColorInt())
                        putInt(PreferKey.cNBBackground, c.bottomBackground.toColorInt())
                    }
                    if (presetMode) {
                        putString(PreferKey.themeMode, "2")
                        // 暗夜紫默认外观：顶栏用 regular（胶囊搜索框+标签条）；底栏保持 preset=default 的 floating+glass 形态
                        putString(PreferKey.defaultTopBarStyle, TopBarConfig.STYLE_REGULAR)
                    }
                }
            }
        }
        io.legado.app.help.config.FreshInstallDefaults.ensureApplied(this) // AD-06/3.3+4.1 首装默认（须在 applyDayNightInit 前）
        applyDayNightInit(this)
        StartupTrace.mark("app.afterDayNight")
        registerActivityLifecycleCallbacks(LifecycleHelp)
        defaultSharedPreferences.registerOnSharedPreferenceChangeListener(AppConfig)
        // P0-S4 类导入策略灰度：注册类访问观察者（modules 层回调解耦 AppLog，D13）
        RhinoClassShutter.classAccessObserver = object : RhinoClassShutter.ClassAccessObserver {
            override fun onObserveClass(className: String, sourceLabel: String?) {
                BookSourceGuardLog.observeClass(sourceLabel, className)
            }

            override fun onBlockClass(className: String, sourceLabel: String?) {
                BookSourceGuardLog.blockedClass(sourceLabel, className)
            }
        }
        // 线程池拆分配置迁移：必须在业务使用 threadCount 前执行
        migrateThreadCountConfig()
        // B13 内存压力监控：注册降级回调 + 启动定时轮询
        MemoryPressure.setTrimCallback(::trimAppMemory)
        startMemoryPressureMonitor()
        StartupTrace.end("app.onCreate")
        Coroutine.async(executeContext = IO) {
            StartupTrace.mark("app.io.enter")
            LogUtils.init(this@App)
            LogUtils.d("App", "onCreate")
            LogUtils.logDeviceInfo()
            //预下载Cronet so
            Cronet.preDownload()
            StartupTrace.mark("app.io.cronetPreDownload")
            // P0-ANR-fix(2026-07-31): 后台预初始化 cronetEngine，避免主线程 lazy 触发导致 ANR
            // 铁证: cronetEngine lazy 在主线程触发 syncEnsureSoFile+manualLoad+build 耗时>5s 导致 ANR
            // 修复: App启动时在IO线程预触发 cronetEngine lazy，后续主线程访问直接返回已初始化实例
            io.legado.app.lib.cronet.preInitCronetEngine()
            StartupTrace.mark("app.io.cronetInit")
            // FR-2: 启动时预热 DoH 服务器（探测延迟+选择更优为主），提前初始化 dohClients
            io.legado.app.help.http.DohDns.preheatDohServers()
            createNotificationChannels()
            LiveEventBus.config()
                .lifecycleObserverAlwaysActive(true)
                .autoClear(false)
                // F9/2.18：enableLogger 开关收编 AppLog.syncEventBusLogger 单源（与其它设置回调同源防覆盖）
                .setLogger(EventLogger())
            AppLog.syncEventBusLogger()
            DefaultData.upVersion()
            // crash-hardening AD-06/AD-07：冷启动转存 native 崩溃 / ANR 记录
            val recorded = ExitInfoRecorder.recordOnStartup(this@App)
            if (recorded > 0) {
                AppLog.put("已转存 $recorded 条异常退出记录（崩溃/ANR 取证）")
            }
            AppFreezeMonitor.init(this@App)
            DispatchersMonitor.init()
            URL.setURLStreamHandlerFactory(ObsoleteUrlFactory(okHttpClient))
            launch { installGmsTlsProvider(appCtx) }
            initRhino()
            StartupTrace.mark("app.io.rhino")
            //初始化封面
            BookCover.toString()
            //清除过期数据
            appDb.cacheDao.clearDeadline(System.currentTimeMillis())
            if (getPrefBoolean(PreferKey.autoClearExpired, true)) {
                val clearTime = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                appDb.searchBookDao.clearExpired(clearTime)
            }
            // R20.2⑥：清理类任务与首帧争抢 CPU/IO —— 延后 STARTUP_CLEANUP_DEFER_MS 再执行（仍在 IO 协程内）。
            // 护栏：Cronet/Rhino/DoH 等首屏前置项保留在原位（禁止移回主线程，见上方 ANR 铁证注释），
            // 此处只后置「启动清理」与「书架搜索索引回填」。
            launch {
                kotlinx.coroutines.delay(STARTUP_CLEANUP_DEFER_MS)
                // W4-5.10：启动清理各步独立降级 —— 单步失败（如本地文件/偏好损坏）不得拖垮整个启动
                StartupTrace.mark("app.io.cleanups.begin")
                runStartupCleanups(
                    ruleBigData = { RuleBigDataHelp.clearInvalid() },
                    bookCache = { BookHelp.clearInvalidCache() },
                    ttsSweep = { sweepTtsCacheOnStartup() },
                    backupCache = { Backup.clearCache() },
                    readConfigBg = { ReadBookConfig.clearBgAndCache() }
                )
                StartupTrace.mark("app.io.cleanups.end")
                // N-09：书架搜索索引回填（升级/首次安装后，按字切分重建 book_search_fts）
                kotlin.runCatching {
                    io.legado.app.help.book.BookSearchIndexer.ensureIndexed()
                }
            }
//            ThemeConfig.clearBg() //每次手动切换主题时清理多余图片
            //初始化简繁转换引擎
            when (AppConfig.chineseConverterType) {
                1 -> {
                    ChineseUtils.fixT2sDict()
                    ChineseUtils.preLoad(true, TransType.TRADITIONAL_TO_SIMPLE)
                }

                2 -> ChineseUtils.preLoad(true, TransType.SIMPLE_TO_TRADITIONAL)
            }
            //调整排序序号
            SourceHelp.adjustSortNumber()
            //同步阅读记录
            if (AppConfig.syncBookProgress) {
                AppWebDav.downloadAllBookProgress()
            }
            //F-P1-1 自动任务调度恢复
            AutoTask.refreshSchedule()
            // F-暗夜紫可回切：把内置暗夜紫主题注册进「主题包」体系，使其在主题列表(夜间)可见可选，避免切走后回不去
            // theme-fontscale-daynight AD-03：改读代码内置配置（历史 themeConfig.json 资产已移除）
            runCatching {
                val darkPurple = AppearanceKitManager.darkPurpleNightConfig()
                if (!ThemePackageManager.localThemeExists(true, AppearanceKitManager.DARK_PURPLE_THEME_NAME)) {
                    ThemePackageManager.addFromConfig(darkPurple)
                }
            }.onFailure {
                AppLog.put("注册暗夜紫主题包失败\n${it.localizedMessage}", it)
            }
            // builtin-image-theme-package-20261209 / set-fresh-install-defaults-20261220：
            // 专属「流光幻境」图主题套装首启幂等预置；全新安装由首装待套用标记驱动一次性自动套用。
            // 必须先于暗夜紫自动套用块执行，避免全新安装被暗夜紫抢占。
            runCatching {
                val flowKit = AppearanceKitManager.ensureFlowImageThemeKitSeeded()
                    ?: AppearanceKitManager.findStoredKitById(AppearanceKitManager.FLOW_IMAGE_KIT_ID)
                val autoApplied = getPrefBoolean(PreferKey.appearanceKitAutoApplyDone, false)
                val pending = getPrefBoolean(PreferKey.uiFreshFlowKitPending, false)
                if (flowKit != null &&
                    AppearanceKitManager.shouldAutoApplyFlowImageKitOnce(pending, autoApplied)
                ) {
                    AppearanceKitManager.apply(appCtx, flowKit.toAppearanceKit())
                    appCtx.putPrefBoolean(PreferKey.uiFreshFlowKitPending, false)
                    appCtx.putPrefBoolean(PreferKey.appearanceKitAutoApplyDone, true)
                } else if (flowKit == null && pending &&
                    getPrefBoolean(PreferKey.uiLegacyFlowDefaultMigrated, false)
                ) {
                    // 存量默认外观迁移但流光套件不可用：清待套用；未配置主题的存量用户回退暗夜紫首装路径，
                    // 其余已套用旧默认套件的用户保持现状（置一次性标记避免暗夜紫重复处理）。
                    appCtx.putPrefBoolean(PreferKey.uiFreshFlowKitPending, false)
                    if (!firstInstallDarkPurple) {
                        appCtx.putPrefBoolean(PreferKey.appearanceKitAutoApplyDone, true)
                    }
                }
            }.onFailure {
                AppLog.put("预置/套用流光幻境图主题套件失败\n${it.localizedMessage}", it)
            }
            // F-暗夜紫外观套件：确保「主题包+专属紫调顶栏包+外观套件索引」就绪；首装**一次性**自动套用整套。
            // 2026-09-24 主题设置体系失守修复：原判据仅 `firstInstallDarkPurple`，而该值语义是
            // 「本机为全新安装」（迁移后**长期为 true**，并非「已完成首装」）⇒ 每次启动都重复
            // `apply(kit)`，把用户此后选择的主题 / 外观套件 / 主页布局 preset / 顶栏包**静默还原**
            // （实测：注入的面 token 重启后被改回套件值、`mainLayoutPreset` 与 `defaultTopBarStyle`
            // 被改回 regular）。故追加一次性标记 `appearanceKitAutoApplyDone`。
            // set-fresh-install-defaults-20261220：全新安装待套用流光幻境期间不触发暗夜紫自动套用。
            runCatching {
                val flowPending = getPrefBoolean(PreferKey.uiFreshFlowKitPending, false)
                AppearanceKitManager.ensureDarkPurpleKit()?.let { kit ->
                    val autoApplied = getPrefBoolean(PreferKey.appearanceKitAutoApplyDone, false)
                    val shouldApply = AppearanceKitManager.shouldAutoApplyDarkPurpleKitOnce(
                        isFreshInstall = firstInstallDarkPurple && !flowPending,
                        alreadyAutoApplied = autoApplied
                    )
                    if (shouldApply) {
                        AppearanceKitManager.apply(appCtx, kit.toAppearanceKit())
                        appCtx.putPrefBoolean(PreferKey.appearanceKitAutoApplyDone, true)
                    }
                }
            }.onFailure {
                AppLog.put("注册暗夜紫外观套件失败\n${it.localizedMessage}", it)
            }
            // theme-fontscale-daynight AD-04：磨砂玻璃晨昏套件首启幂等预置（仅注入列表，不自动套用）
            runCatching {
                AppearanceKitManager.ensureFrostedGlassKitSeeded()
            }.onFailure {
                AppLog.put("预置磨砂玻璃晨昏套件失败\n${it.localizedMessage}", it)
            }
            // R41.4：「新春纳福」新年主题套件（日/夜主题+底图+4栏图标+封面合集）首启幂等预置（仅注入列表，不自动套用）
            runCatching {
                AppearanceKitManager.ensureNewYearKitSeeded()
            }.onFailure {
                AppLog.put("预置新春纳福主题套件失败\n${it.localizedMessage}", it)
            }
            // ui-micro-defect-audit-202610：存量流光幻境包清理亮描边（一次性；必须在上面的预置之后）
            runCatching {
                AppearanceKitManager.migrateFlowImageBorderOnce()
            }.onFailure {
                AppLog.put("迁移流光幻境描边失败\n${it.localizedMessage}", it)
            }
            // R40：存量流光幻境套件补写默认悬浮底栏预设（一次性；必须在上面的预置之后）
            runCatching {
                AppearanceKitManager.migrateFlowImagePresetOnce()
            }.onFailure {
                AppLog.put("迁移流光幻境套件预设失败\n${it.localizedMessage}", it)
            }
            // R40：存量流光幻境配色按底图重配（一次性、精确签名匹配）
            runCatching {
                AppearanceKitManager.migrateFlowImagePaletteOnce()
            }.onFailure {
                AppLog.put("迁移流光幻境配色失败\n${it.localizedMessage}", it)
            }
            // R41.1：存量暗夜紫 mutedColor 语义/对比度修复（一次性、精确签名匹配）
            runCatching {
                AppearanceKitManager.migrateDarkPurplePaletteOnce()
            }.onFailure {
                AppLog.put("迁移暗夜紫配色失败\n${it.localizedMessage}", it)
            }
            // R41.3：存量磨砂晨昏套件配色/底图组精修（一次性、旧签名匹配）
            runCatching {
                AppearanceKitManager.migrateFrostedThemeOnce()
            }.onFailure {
                AppLog.put("迁移磨砂主题配色失败\n${it.localizedMessage}", it)
            }
            // R44：五套内置主题底栏身份一次性迁移（按当前生效主题同步底栏规范，幂等）
            runCatching {
                AppearanceKitManager.ensureThemeBottomBarSpecsMigrated()
            }.onFailure {
                AppLog.put("迁移内置主题底栏规范失败\n${it.localizedMessage}", it)
            }
            StartupTrace.mark("app.io.done")
        }
    }

    override fun attachBaseContext(base: Context) {
        val processName = currentProcessName()
        if (isShortCircuitProcess(processName)) {
            isChildProcess = true
            // W2-3.8.1：子进程必须在任何 WebView 创建前切到独立数据目录；否则与主进程共用 profile，
            // Chromium 抛 "Using WebView from more than one process ..." 并杀掉主进程（真机实测）。
            if (isWebLoginProcess(processName)) {
                applyWebLoginDataDirectory()
            }
            // 子进程（quickjs 沙箱 / 网页登录）不做语言包装与主题迁移：
            // 沙箱进程的 ContextImpl 拿不到 UserManager ⇒ defaultSharedPreferences 直接 NPE
            // （2026-10-22 真机实测：进程启动即 FATAL，绑定超时 → BIND_TIMEOUT）。
            super.attachBaseContext(base)
            return
        }
        StartupTrace.mark("app.attachBase.enter")
        runCatching {
            ThemeRuntimeKeys.migrateLegacyNightValues(base)
            ThemeRuntimeKeys.migrateThemeFirstInstallFlag(base)
            // 2026-09-24：为「已配置过的存量用户」回填套件自动套用的一次性标记，
            // 避免升级后首启被套件再覆盖一次主题/布局（详见该函数 KDoc）
            ThemeRuntimeKeys.migrateAppearanceKitAutoApplyFlag(base)
        }
        super.attachBaseContext(AppContextWrapper.wrap(base))
        StartupTrace.mark("app.attachBase.exit")
    }

    /**
     * W2-3.8.1：把**本进程**的 WebView 数据目录切到独立 profile。
     *
     * 平台约束：`WebView.setDataDirectorySuffix` 必须在**任何 WebView 创建前**调用，且进程内只能设一次；
     * 因此只在 `:web_login` 子进程的 [attachBaseContext] 里调用，主进程保持默认目录。
     * API < 28 无此 API：调用方（3.8.3）会在低版本回退主进程登录，子进程不会创建 WebView。
     */
    private fun applyWebLoginDataDirectory() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        runCatching {
            android.webkit.WebView.setDataDirectorySuffix(WEB_LOGIN_DATA_DIR_SUFFIX)
        }.onFailure {
            runCatching { AppLog.put("网页登录子进程 WebView 数据目录切换失败", it) }
        }
    }

    /** 当前进程名（API 28+ 直接取；更低版本读 /proc/self/cmdline，与沙箱模块同一口径）。 */
    private fun currentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName()
        }
        return runCatching {
            java.io.FileInputStream("/proc/self/cmdline").use { input ->
                val bytes = ByteArray(256)
                val length = input.read(bytes)
                if (length <= 0) return@use null
                val end = bytes.indexOf(0).let { if (it in 0 until length) it else length }
                String(bytes, 0, end, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 子进程不持有 AppConfig/主题状态：读 SharedPreferences 会触发类初始化失败
        if (isChildProcess) return
        val diff = newConfig.diff(oldConfig)
        // T1（theme-arch-gap）跟随系统链路四件套：
        // ①夜间位掩码收窄——修 CONFIG_UI_MODE 宽掩码（UI_MODE_TYPE 车载/底座/异形屏
        //   等 uiMode 变化误触发全量重建），仅 UI_MODE_NIGHT 位变化才响应
        // ②themeMode=="0"（跟随系统）前置——固定日/夜模式的用户不受系统深浅切换影响
        // ③幂等防抖——目标夜间模式已生效（getDefaultNightMode==target）则跳过，
        //   多屏/多窗口同帧多次回调不再重复全链 applyTheme+RECREATE
        // ④AppearanceKit 先行——套件接管时由 Kit 投影主题（generation 防抖内建），
        //   未接管才走 applyDayNight 全链；目标夜间态以新 config 为准显式传参
        if ((diff and Configuration.UI_MODE_NIGHT_MASK) != 0 && AppConfig.themeMode == "0") {
            val newNight = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            val targetMode =
                if (newNight) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            if (AppCompatDelegate.getDefaultNightMode() != targetMode) {
                Coroutine.async {
                    runCatching {
                        if (AppearanceKitManager.applyCurrentModeTheme(appCtx, newNight)) {
                            postEvent(EventBus.RECREATE, "")
                        } else {
                            applyDayNight(appCtx, newNight)
                        }
                    }.onFailure {
                        AppLog.put("applyDayNight onConfigChange failed\n${it.localizedMessage}", it)
                    }
                }
            }
        }
        oldConfig = Configuration(newConfig)
    }

    /**
     * R17：启动期 TTS 缓存兜底清扫（在 IO 线程执行，失败静默并记日志）。
     *
     * 保留集必须来自**持久化进度**（`Book.durChapterIndex` 对应章节标题的 md5），
     * 禁止用 `ReadBook` 内存态（启动时它是空的，会把当前章产物一起删掉）。
     * 预合成保留名单（用户主动生成的资产）任何情况不删。
     */
    private suspend fun sweepTtsCacheOnStartup() {
        kotlin.runCatching {
            val keepStems = appDb.bookDao.flowAll().first().mapNotNull { book ->
                val index = book.durChapterIndex
                if (index < 0) return@mapNotNull null
                appDb.bookChapterDao.getChapter(book.bookUrl, index)?.title
                    ?.let { MD5Utils.md5Encode16(it) }
            }.toSet()
            val deleted = TtsCacheSweep.sweep(
                File(cacheDir.absolutePath + File.separator + "httpTTS"),
                keepStems = keepStems,
                reserved = TtsPrebuildManager.reservedKeys.keys
            )
            if (deleted > 0) {
                AppLog.putDebug("TtsCacheSweep 启动清扫: keep=${keepStems.size}, deleted=$deleted")
            }
        }.onFailure {
            AppLog.put("TtsCacheSweep 启动清扫失败: ${it.localizedMessage}")
        }
    }

    // B13 内存压力监控：启动定时轮询（小堆 3s / 大堆 10s）
    private fun startMemoryPressureMonitor() {
        registerMemoryGovernors()
        PixelBudget.enabled = AppConfig.pixelBudgetEnabled
        MemoryGovernor.enabled = AppConfig.memoryGovernorEnabled
        memoryTrimHandler.removeCallbacks(memoryTrimRunnable)
        memoryTrimHandler.postDelayed(memoryTrimRunnable, 3_000L)
    }

    /**
     * OOM v6.6：登记内存 owner。Governor 只调 trim/expand，不搬运业务数据。
     * 优先级：20 HTTP 临时文件 → 40 图片 LRU（数值越小越先回收）。
     */
    private fun registerMemoryGovernors() {
        if (governorRegistered) return
        governorRegistered = true
        kotlin.runCatching {
            MemoryGovernor.register(
                id = "http-temp",
                priority = 20,
                softCapBytes = { HttpTempFileStore.capBytes() },
                currentBytes = { HttpTempFileStore.currentBytes() },
                trimTo = { HttpTempFileStore.trim(it) },
                expandTo = { HttpTempFileStore.trim(HttpTempFileStore.capBytes()) }
            )
        }
        kotlin.runCatching {
            MemoryGovernor.register(
                id = "image-lru",
                priority = 40,
                softCapBytes = { ImageProvider.cacheSize.toLong() },
                currentBytes = { ImageProvider.currentCacheBytes() },
                trimTo = { ImageProvider.onPressure(MemoryPressure.currentLevel) },
                expandTo = { ImageProvider.onRecover() }
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 子进程不走内存治理（缓存池/Glide 均未初始化；AppLog 的 recordLog 守卫会读 AppConfig）
        if (isChildProcess) return
        kotlin.runCatching {
            val used = MemoryPressure.usedMemory() / (1024 * 1024)
            val max = MemoryPressure.maxMemory / (1024 * 1024)
            val avail = MemoryPressure.availableMemory() / (1024 * 1024)
            AppLog.putDebugWithTag(
                AppLog.TAG_MEMORY_PRESSURE,
                "onTrimMemory level=$level avail=${avail}MB used=${used}MB max=${max}MB smallHeap=${MemoryPressure.isSmallHeap}",
                level = AppLog.Level.INFO
            )
        }
        // W3-4.3（R-NS-02）：系统 TRIM 作为外部权威压力信号，参与后台任务退避档位（30s 覆盖）
        MemoryPressure.onTrimEvent(level)
        trimAppMemory(level)
    }

    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        if (isChildProcess) return
        trimAppMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        kotlin.runCatching { Glide.get(this).clearMemory() }
    }

    // B13 内存压力降级：联动清空/缩小各内存缓存
    private fun trimAppMemory(level: Int) {
        kotlin.runCatching {
            WebViewPool.trimMemory()
            // S10：阅读面（EPUB core 离屏布局会话的 WebView 是最大内存头）纳入同一压力治理
            EpubCoreProvider.onMemoryPressure(level)
            CacheManager.trimMemory(level)
            ImageProvider.trimMemory(level)
            CoverImageView.trimMemory(level)
            io.legado.app.help.dlna.CastMemoryRegistry.trim(MemoryPressure.currentLevel)
            Glide.get(this).trimMemory(level)
            // NF-07 O2：退后台或内存告急时清空列表结果缓存（设计 §1.3 生命周期）
            if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            ) {
                ExploreResultCache.clear()
                RssResultCache.clear()
            }
        }
        kotlin.runCatching {
            AppLog.putDebugWithTag(
                AppLog.TAG_MEMORY_PRESSURE,
                "trim executed level=$level",
                level = AppLog.Level.WARN
            )
        }
    }

    /**
     * 尝试在安装了GMS的设备上(GMS或者MicroG)使用GMS内置的Conscrypt
     * 作为首选JCE提供程序，而使Okhttp在低版本Android上
     * 能够启用TLSv1.3
     * https://f-droid.org/zh_Hans/2020/05/29/android-updates-and-tls-connections.html
     * https://developer.android.google.cn/reference/javax/net/ssl/SSLSocket
     *
     * @param context
     * @return
     */
    private fun installGmsTlsProvider(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return
        }
        try {
            val gmsPackageName = "com.google.android.gms"
            val appInfo = packageManager.getApplicationInfo(gmsPackageName, 0)
            if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) == 0) {
                return
            }
            val gms = context.createPackageContext(
                gmsPackageName,
                CONTEXT_INCLUDE_CODE or CONTEXT_IGNORE_SECURITY
            )
            gms.classLoader
                .loadClass("com.google.android.gms.common.security.ProviderInstallerImpl")
                .getMethod("insertProvider", Context::class.java)
                .invoke(null, gms)
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            // GMS 缺失属预期分支：降级 debug，避免每次冷启动产生伪崩溃记录
            AppLog.putDebug("App: GMS 未安装，跳过 ProviderInstaller 注入")
        } catch (e: java.lang.Exception) {
            AppLog.put("App: init", e)
        }
    }

    /**
     * 创建通知渠道（下载/朗读/Web 服务/AI 任务，API 26+）
     */
    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val downloadChannel = NotificationChannel(
            channelIdDownload,
            getString(R.string.action_download),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val readAloudChannel = NotificationChannel(
            channelIdReadAloud,
            getString(R.string.read_aloud),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val webChannel = NotificationChannel(
            channelIdWeb,
            getString(R.string.web_service),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val aiTaskChannel = NotificationChannel(
            channelIdAiTask,
            "AI任务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // add-dlna-cast：投屏会话渠道（低打扰，前台服务保活）
        val castChannel = NotificationChannel(
            channelIdCast,
            getString(R.string.dlna_cast_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // R29.1：订阅更新（默认重要度，用户可关）/ 备份恢复（低打扰）/ 自动任务（默认重要度）
        val rssUpdateChannel = NotificationChannel(
            channelIdRssUpdate,
            getString(R.string.notification_channel_rss_update),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val backupChannel = NotificationChannel(
            channelIdBackup,
            getString(R.string.notification_channel_backup),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val autoTaskChannel = NotificationChannel(
            channelIdAutoTask,
            getString(R.string.notification_channel_auto_task),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        //向notification manager 提交channel
        notificationManager.createNotificationChannels(
            listOf(
                downloadChannel,
                readAloudChannel,
                webChannel,
                aiTaskChannel,
                castChannel,
                rssUpdateChannel,
                backupChannel,
                autoTaskChannel
            )
        )
    }

    /**
     * 线程池拆分配置迁移：老用户首次升级到新版本时，将旧 threadCount 迁移为 searchThreadCount + updateCacheThreadCount
     *
     * 触发条件：migratedThreadCount 标志位不存在（首次升级或备份恢复后重新迁移）
     * 迁移规则：
     * - 旧 threadCount != 32（用户修改过）→ 仅当新配置为默认值时才覆盖（避免覆盖备份恢复的值）
     * - 旧 threadCount == 32（默认值）→ 保持新配置默认值（32/16）
     * - 异常容错：SharedPreferences 读取失败不崩溃
     */
    private fun migrateThreadCountConfig() {
        try {
            if (getPrefBoolean(PreferKey.migratedThreadCount, false)) {
                return // 已迁移过
            }
            @Suppress("DEPRECATION")
            val legacyThreadCount = AppConfig.threadCount
            var migrated = false
            if (legacyThreadCount != 32) {
                // 用户修改过旧配置，仅当新配置为默认值时才迁移（避免覆盖备份恢复的值）
                if (AppConfig.searchThreadCount == 32) {
                    AppConfig.searchThreadCount = legacyThreadCount
                    migrated = true
                }
                if (AppConfig.updateCacheThreadCount == 16) {
                    AppConfig.updateCacheThreadCount = legacyThreadCount
                    migrated = true
                }
            }
            appCtx.putPrefBoolean(PreferKey.migratedThreadCount, true)
            if (migrated) {
                AppConfig.migratedThreadCountJustDone = true
            }
            LogUtils.d("App", "线程池配置迁移完成: legacy=$legacyThreadCount, search=${AppConfig.searchThreadCount}, updateCache=${AppConfig.updateCacheThreadCount}, migrated=$migrated")
        } catch (ex: Exception) {
            AppLog.put("App: 线程池配置迁移失败\n${ex.localizedMessage}", ex)
            // 即使失败也标记已迁移，避免每次启动都尝试
            try {
                appCtx.putPrefBoolean(PreferKey.migratedThreadCount, true)
            } catch (_: Exception) {
            }
        }
    }

    private fun initRhino() {
        RhinoScriptEngine
        RhinoWrapFactory.register(BookSource::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(RssSource::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(HttpTTS::class.java, NativeBaseSource.factory)
        RhinoWrapFactory.register(ExploreRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(SearchRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(BookInfoRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(ContentRule::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(BookChapter::class.java, ReadOnlyJavaObject.factory)
        RhinoWrapFactory.register(Book::class.java, BookScriptObject.factory)
        RhinoWrapFactory.register(Book.ReadConfig::class.java, ReadOnlyJavaObject.factory)
    }

    class EventLogger : DefaultLogger() {

        override fun log(level: Level, msg: String) {
            super.log(level, msg)
            // F9/2.19：事件总线日志降为 DEBUG 构建专属（真机日志 3039 条/8% 噪音源，事件流非诊断对象）
            if (BuildConfig.BUILD_DEBUG) {
                LogUtils.d(TAG, msg)
            }
        }

        override fun log(level: Level, msg: String, th: Throwable?) {
            super.log(level, msg, th)
            if (BuildConfig.BUILD_DEBUG) {
                LogUtils.d(TAG, "$msg\n${th?.stackTraceToString()}")
            }
        }

        companion object {
            private const val TAG = "[LiveEventBus]"
        }
    }

    companion object {
        /** R20.2⑥：启动清理类任务延后时长（等首屏绘制完成，避免与首帧争抢 CPU/IO）。 */
        private const val STARTUP_CLEANUP_DEFER_MS = 2_000L

        init {
            if (BuildConfig.BUILD_DEBUG) {
                System.setProperty("kotlinx.coroutines.debug", "on")
            }
        }
    }

}

/**
 * 是否为隔离沙箱进程（`quickjs-sandbox` 的 `android:isolatedProcess` 服务进程）。
 *
 * 隔离进程没有 UserManager / SharedPreferences（读配置直接 NPE），且只应承载 quickjs-kt，
 * 因此 [App.attachBaseContext]（语言包装）与 [App.onCreate]（DB/通知/网络）都必须短路。
 * 2026-10-22 真机实测：未短路时沙箱进程启动即 FATAL → 宿主绑定等待 5s 超时（BIND_TIMEOUT）。
 */
internal fun isIsolatedSandboxProcess(processName: String?): Boolean =
    processName != null && processName.contains(SANDBOX_PROCESS_SUFFIX)

/** 与 `quickjs-sandbox` 模块的 `QuickJsSandboxProtocol.PROCESS_SUFFIX` 保持一致（模块内为 internal）。 */
internal const val SANDBOX_PROCESS_SUFFIX = ":quickjs_sandbox"

/**
 * W2-3.8.1：是否为**网页登录子进程**（`SourceLoginProxyActivity` 的 `android:process=":web_login"`）。
 *
 * 为什么单独进程：`WebView.setDataDirectorySuffix` 是**进程级一次性**设置（见 tasks 3.7 复核），
 * 只有让登录 WebView 跑在独立进程，才有独立的 Cookie/存储空间 —— 任务之间、任务与主进程之间
 * 才谈得上隔离。
 */
internal fun isWebLoginProcess(processName: String?): Boolean =
    processName != null && processName.contains(WEB_LOGIN_PROCESS_SUFFIX)

/** 网页登录子进程后缀（Manifest 与断言同源）。 */
internal const val WEB_LOGIN_PROCESS_SUFFIX = ":web_login"

/**
 * 网页登录子进程的 WebView 数据目录后缀（W2-3.8.1）。
 *
 * 与进程后缀分开命名：进程名决定调度，数据目录决定 profile 隔离；两者独立演进。
 */
internal const val WEB_LOGIN_DATA_DIR_SUFFIX = "web_login"

/**
 * 需要**短路** App 初始化的子进程（沙箱 / 网页登录）。
 *
 * 两者都不需要 DB、通知、网络预热与 CrashHandler：子进程只承载各自的单一职责，
 * 初始化只会拖慢首帧并引入跨进程副作用。
 */
internal fun isShortCircuitProcess(processName: String?): Boolean =
    isIsolatedSandboxProcess(processName) || isWebLoginProcess(processName)

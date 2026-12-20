package io.legado.app.base

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.AttributeSet
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.addCallback
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.Theme
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.AppearanceKitManager
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.perf.StartupTrace
import io.legado.app.utils.postEvent
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.primaryColor
import io.legado.app.ui.theme.RefreshRatePolicy
import io.legado.app.ui.widget.TitleBar
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyBackgroundTint
import io.legado.app.utils.applyOpenTint
import io.legado.app.utils.applyTint
import io.legado.app.utils.disableAutoFill
import io.legado.app.utils.fullScreen
import androidx.core.view.ViewCompat
import io.legado.app.utils.hideSoftInput
import io.legado.app.utils.observeEvent
import io.legado.app.utils.setLightStatusBar
import io.legado.app.utils.setNavigationBarColorAuto
import io.legado.app.utils.setStatusBarColorAuto
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.windowSize

abstract class BaseActivity<VB : ViewBinding>(
    val fullScreen: Boolean = true,
    private val theme: Theme = Theme.Auto,
    private val toolBarTheme: Theme = Theme.Auto,
    private val transparent: Boolean = false,
    private val imageBg: Boolean = true,
    private val showOpenMenuIcon: Boolean = true
) : AppCompatActivity() {

    protected abstract val binding: VB

    /**
     * 收到 EventBus.RECREATE（主题切换/书架布局变更等）时是否重建本 Activity。
     * 沉浸页（阅读器/视频/音频播放）覆写为 false，避免打断播放；其 Compose
     * 内容经 ThemeSync 版本信号即时换肤，View 侧系统栏由 onConfigurationChanged 兜底。
     */
    open val recreateOnThemeChange: Boolean
        get() = true

    val isInMultiWindow: Boolean
        @SuppressLint("ObsoleteSdkInt")
        get() {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                isInMultiWindowMode
            } else {
                false
            }
        }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppContextWrapper.wrap(newBase))
    }

    override fun onCreateView(
        parent: View?,
        name: String,
        context: Context,
        attrs: AttributeSet
    ): View? {
        if (AppConst.menuViewNames.contains(name) && parent?.parent is FrameLayout) {
            (parent.parent as View).setBackgroundColor(backgroundColor)
        }
        return super.onCreateView(parent, name, context, attrs)
    }

    @SuppressLint("ObsoleteSdkInt")
    override fun onCreate(savedInstanceState: Bundle?) {
        StartupTrace.mark("act.${javaClass.simpleName}.enter")
        window.decorView.disableAutoFill()
        initTheme()
        super.onCreate(savedInstanceState)
        setupSystemBar()
        setContentView(binding.root)
        StartupTrace.mark("act.${javaClass.simpleName}.contentSet")
        upBackgroundImage()
        StartupTrace.mark("act.${javaClass.simpleName}.bgDone")
        lastThemeToken = ThemeStore.valuesChanged(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            (findViewById<View>(R.id.title_bar) as? TitleBar)
                ?.onMultiWindowModeChanged(isInMultiWindowMode, fullScreen)
        }
        onBackPressedDispatcher.addCallback(this) {
            finish()
        }
        observeLiveBus()
        // 主题架构 v2：主题/书架布局等 RECREATE 事件统一由基类订阅——
        // 普通页面重建（View+Compose 全刷新）；沉浸页/活预览设置页按
        // recreateOnThemeChange 豁免，改刷系统栏与背景图（Compose 侧经 ThemeSync 即时换肤）
        observeEvent<String>(EventBus.RECREATE) {
            if (recreateOnThemeChange) {
                scheduleRecreate()
            } else {
                // T2（theme-arch-gap）：豁免页不重建，重刷窗口底色（initTheme 只在
                // onCreate 走）+ 系统栏 + 背景图；Compose 侧经 ThemeSync 即时换肤
                applyWindowBackgroundColor()
                setupSystemBar()
                upBackgroundImage()
            }
        }
        onActivityCreated(savedInstanceState)
        // 套件日夜投影自愈（5.6 实测缺陷）：套件应用只投影当前模式，另一模式留待切换时投影；
        // 冷启动不走切换回调 ⇒ 若上次在「非图套件 + 夜间」组合下退出，夜间主题记录仍是旧图套件
        // ⇒ 页面底图残留。此处比对「当前模式已应用主题」与「套件绑定」不一致时补投影一次。
        Coroutine.async {
            runCatching {
                if (AppearanceKitManager.ensureCurrentModeTheme(this@BaseActivity)) {
                    postEvent(EventBus.RECREATE, "")
                }
            }.onFailure {
                AppLog.put("ensureCurrentModeTheme failed\n${it.localizedMessage}", it)
            }
        }
        // R-32：高刷新率开关此前无生效点，窗口统一在此按显示模式申请最高刷新率
        applyRefreshRate()
    }

    /**
     * 重建调度器（合并 + 延后一帧，逻辑见 [RecreateDeferrer]）。
     *
     * 真机崩溃铁证（Android 17 / Compose 1.10.5 / 打开详情页、阅读页）：
     * `ManagedValuesStore tried to enter composition twice` —— 栈内无任何业务帧。
     * 本页若在首帧前/同一帧内被 `recreate()`，旧 Compose 根的销毁→新根重建会与
     * retain 生命周期存储的帧末回调交错 ⇒ 二次进入直接抛异常。
     * `postOnAnimation` 落在下一帧动画阶段，此时本帧组合与帧末回调均已执行完毕。
     */
    private val recreateDeferrer by lazy {
        RecreateDeferrer(
            postNextFrame = { action -> window.decorView.postOnAnimation(action) },
            canRecreate = { !isFinishing && !isDestroyed },
            recreate = { recreateNow() }
        )
    }

    private fun scheduleRecreate() = recreateDeferrer.schedule()

    /**
     * 重建入口统一收敛（2026-12-15 同类风险排查）。
     *
     * 除 `EventBus.RECREATE` 外，多处会直接调 `recreate()`：
     * 日夜模式 `AppCompatDelegate.setDefaultNightMode`（API 28+ 经 `ActivityCompat.recreate` 调到本方法）、
     * 字号/行距等设置页、`ExploreShowActivity` / 视频页的重建分支等——它们同样可能与
     * Compose retain 的帧末回调交错。故在基类统一改走延后调度，禁止绕过。
     *
     * 注意：真正执行系统重建只走 [recreateNow]（`super.recreate()`），避免自递归。
     */
    override fun recreate() {
        scheduleRecreate()
    }

    /** 仅由 [RecreateDeferrer] 在下一帧调用：直连系统实现，绕过上面的收敛入口。 */
    private fun recreateNow() {
        super.recreate()
    }

    /**
     * R-32：按「同分辨率最高刷新率」设置窗口显示模式。
     *
     * 开关关闭或墨水屏模式不申请；解析/设置失败静默回落系统默认（部分 ROM 不支持会闪黑）。
     */
    private fun applyRefreshRate() {
        if (!AppConfig.useHighRefreshRate || AppConfig.isEInkMode) return
        kotlin.runCatching {
            @Suppress("DEPRECATION")
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                windowManager.defaultDisplay
            } ?: return
            val current = display.mode ?: return
            val modes = display.supportedModes.orEmpty().map {
                RefreshRatePolicy.Mode(
                    id = it.modeId,
                    width = it.physicalWidth,
                    height = it.physicalHeight,
                    refreshRate = it.refreshRate
                )
            }
            val modeId = RefreshRatePolicy.bestModeId(
                modes = modes,
                currentWidth = current.physicalWidth,
                currentHeight = current.physicalHeight,
                useHighRefresh = true
            ) ?: return
            window.attributes = window.attributes.apply {
                preferredDisplayModeId = modeId
            }
        }.onFailure {
            AppLog.put("applyRefreshRate 失败：${it.localizedMessage}")
        }
    }

    /** 上次见到的主题令牌（onCreate 初始化，onResume 比对懒刷新） */
    private var lastThemeToken = 0L

    override fun onResume() {
        super.onResume()
        refreshThemeAppearanceIfChanged()
    }

    /**
     * 主题外观懒同步（from legado-archive refreshThemeBackgroundIfChanged 模式）：
     * 本页处于后台期间主题变更（未收到/未处理重建事件）时，onResume 对比
     * ThemeStore VALUES_CHANGED 令牌，确定性刷新系统栏与背景图。
     */
    private fun refreshThemeAppearanceIfChanged() {
        val token = ThemeStore.valuesChanged(this)
        if (token != lastThemeToken) {
            lastThemeToken = token
            setupSystemBar()
            upBackgroundImage()
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        (findViewById<View>(R.id.title_bar) as? TitleBar)
            ?.onMultiWindowModeChanged(isInMultiWindowMode, fullScreen)
        setupSystemBar()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        (findViewById<View>(R.id.title_bar) as? TitleBar)
            ?.onMultiWindowModeChanged(isInMultiWindow, fullScreen)
        setupSystemBar()
    }

    /**
     * 管理页背景透明度钩子（ui-theme-governance-polish P6/AD-06）：管理族宿主 override true。
     * 单点覆盖三条刷新链路（onCreate initTheme / RECREATE 豁免分支 / onResume token 比对外的
     * 全部 applyBackgroundTint 调用），豁免页宿主主题切换不丢 alpha（红队 N2-P1-4）。
     */
    protected open fun manageBackgroundAlphaEnabled(): Boolean = false

    /** 宿主 tint 底色（followup F4 v3）：backgroundColor 原色（背景图模式下为透明，仅管理族
     * tint 分支可达，此时 decorView 由 upBackgroundImage 铺底图，透明 tint 等效原样透出）；
     * 透明度由内容层根（AppManagementScaffold/AppSettingPalette page）半透明叠加实现 */
    protected fun manageHostTintColor(): Int {
        return backgroundColor
    }

    abstract fun onActivityCreated(savedInstanceState: Bundle?)

    final override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val bool = onCompatCreateOptionsMenu(menu)
        menu.applyTint(this, toolBarTheme)
        return bool
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        menu.applyOpenTint(this, showOpenMenuIcon)
        return super.onMenuOpened(featureId, menu)
    }

    open fun onCompatCreateOptionsMenu(menu: Menu) = super.onCreateOptionsMenu(menu)

    final override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            supportFinishAfterTransition()
            return true
        }
        return onCompatOptionsItemSelected(item)
    }

    open fun onCompatOptionsItemSelected(item: MenuItem) = super.onOptionsItemSelected(item)

    /**
     * 窗口底色策略（对齐 Archive applyWindowBackgroundColor）：清 decorView tint + fallback 实色。
     * 管理族宿主（manageBackgroundAlphaEnabled）保留 tint 钩子——管理页背景透明度消费链
     * （ui-theme-governance-polish P6/AD-06）依赖 backgroundColor 常驻 tint，不回退。
     */
    private fun applyWindowBackgroundColor() {
        if (manageBackgroundAlphaEnabled()) {
            window.decorView.applyBackgroundTint(manageHostTintColor())
            return
        }
        ViewCompat.setBackgroundTintList(window.decorView, null)
        window.decorView.setBackgroundColor(ThemeConfig.getFallbackBackgroundColor(this))
    }

    open fun initTheme() {
        when (theme) {
            Theme.Transparent -> setTheme(R.style.AppTheme_Transparent)
            Theme.Dark -> {
                setTheme(R.style.AppTheme_Dark)
               applyWindowBackgroundColor()
            }

            Theme.Light -> {
                setTheme(R.style.AppTheme_Light)
               applyWindowBackgroundColor()
            }

            else -> {
                // T4（theme-arch-gap）：Auto 分支基础样式跟随主题模式判定，
                // 修上游 isColorLight(primaryColor) 旧写法——深主色+日间场景误用 Dark 样式
                if (AppConfig.isNightTheme) {
                    setTheme(R.style.AppTheme_Dark)
                } else {
                    setTheme(R.style.AppTheme_Light)
                }
               applyWindowBackgroundColor()
            }
        }
        if (!recreateOnThemeChange) {
            // T7 补丁（theme-arch-gap）：豁免页锁定 localNightMode 为当前生效值，
            // 阻断 AppCompatDelegate.setDefaultNightMode 变化时对所有 Activity 的
            // 自动 recreate 穿透（真机铁证：阅读菜单开启态切系统深浅被强制关闭）。
            // 豁免页改由 RECREATE 豁免分支原位刷新；锁定值随新实例 onCreate 重读
            // （super.onCreate 前 setLocalNightMode 只存值不触发 recreate，安全）
            delegate.setLocalNightMode(
                if (AppConfig.isNightTheme) {
                    AppCompatDelegate.MODE_NIGHT_YES
                } else {
                    AppCompatDelegate.MODE_NIGHT_NO
                }
            )
        }
    }

    /** R43.5：背景图异步加载代际，丢弃过期回填（如加载中主题已切换/页面重建）。 */
    private val bgLoadGeneration = AtomicInteger(0)

    open fun upBackgroundImage() {
        // 对齐 Archive 三分支：无图（或 E-Ink）→ 恢复清 tint+实色底，避免旧图/tint 残留；
        // 有图 → 清 tint 后铺底图；加载失败 → 回落实色底不留半态。
        // 管理族宿主无图时保持现状（tint 钩子由 applyWindowBackgroundColor 内部分支处理）
        if (!imageBg) {
            bgLoadGeneration.incrementAndGet()
            if (!manageBackgroundAlphaEnabled()) {
                applyWindowBackgroundColor()
            }
            return
        }
        if (AppConfig.isEInkMode) {
            bgLoadGeneration.incrementAndGet()
            applyWindowBackgroundColor()
            return
        }
        // R43.5：缓存快路径（命中直接铺，不重复解码/模糊）；未命中先铺底色/tint，IO 解码+模糊后主线程回填
        val metrics = windowManager.windowSize
        val cached: Drawable? = try {
            ThemeConfig.getBgImageCachedOnly(this, metrics)
        } catch (_: OutOfMemoryError) {
            toastOnUi("背景图片太大,内存溢出")
            null
        } catch (e: Exception) {
            AppLog.put("加载背景出错\n${e.localizedMessage}", e)
            null
        }
        if (cached != null) {
            bgLoadGeneration.incrementAndGet()
            ViewCompat.setBackgroundTintList(window.decorView, null)
            window.decorView.background = cached
            return
        }
        // 冷路径：先铺 fallback/tint，避免整屏解码+模糊（如磨砂 blur 12/18）阻塞首帧
        window.decorView.background = null
        applyWindowBackgroundColor()
        val generation = bgLoadGeneration.incrementAndGet()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ThemeConfig.preloadBgImage(applicationContext, metrics) }.getOrDefault(false)
            }
            if (generation != bgLoadGeneration.get() || isFinishing || isDestroyed) return@launch
            if (!ok) {
                window.decorView.background = null
                applyWindowBackgroundColor()
                return@launch
            }
            val loaded = runCatching {
                ThemeConfig.getBgImageCachedOnly(this@BaseActivity, metrics)
            }.getOrNull() ?: return@launch
            ViewCompat.setBackgroundTintList(window.decorView, null)
            window.decorView.background = loaded
        }
    }

    open fun setupSystemBar() {
        if (fullScreen && !isInMultiWindow) {
            fullScreen()
        }
        val isTransparentStatusBar = AppConfig.isTransparentStatusBar
        val statusBarColor = ThemeStore.statusBarColor(this, isTransparentStatusBar)
        setStatusBarColorAuto(statusBarColor, isTransparentStatusBar, fullScreen)
        if (toolBarTheme == Theme.Dark) {
            setLightStatusBar(false)
        } else if (toolBarTheme == Theme.Light) {
            setLightStatusBar(true)
        }
        upNavigationBarColor()
    }

    open fun upNavigationBarColor() {
        if (AppConfig.immNavigationBar) {
            setNavigationBarColorAuto(ThemeStore.navigationBarColor(this))
        } else {
            val nbColor = ColorUtils.darkenColor(ThemeStore.navigationBarColor(this))
            setNavigationBarColorAuto(nbColor)
        }
    }

    open fun observeLiveBus() {
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        return try {
            super.dispatchTouchEvent(ev)
        } catch (e: IllegalArgumentException) {
            AppLog.put("BaseActivity: finish", e)
            false
        }
    }

    override fun finish() {
        currentFocus?.hideSoftInput()
        super.finish()
    }
}
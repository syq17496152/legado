@file:Suppress("DEPRECATION")

package io.legado.app.ui.main

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.get
import androidx.core.view.isVisible
import androidx.core.view.doOnLayout
import androidx.core.view.postDelayed
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentStatePagerAdapter
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.viewpager.widget.ViewPager
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigation.NavigationBarView
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppConst.appInfo
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookGroup
import io.legado.app.databinding.ActivityMainBinding
import io.legado.app.constant.AppLog
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.book.BookHelp
import io.legado.app.help.CrashHandler
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.MainBottomNavConfig
import io.legado.app.help.config.NavigationBarIconConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.notification.NotificationPermissionPrompt
import io.legado.app.help.share.ClipboardPromptState
import io.legado.app.help.share.ClipboardShareGate
import io.legado.app.help.share.ShareImportParser
import io.legado.app.help.share.SharedImport
import io.legado.app.help.perf.StartupTrace
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.Backup
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.applyUiTitleTypeface
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.primaryColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.themeTabBackgroundColorOrDefault
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.lib.theme.secondaryTextColor
import io.legado.app.lib.theme.uiTypeface
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.about.CrashLogsDialog
import io.legado.app.ui.about.ReadRecordWidgetStore
import io.legado.app.ui.about.loadReadRecordAvatar
import io.legado.app.ui.about.loadReadRecordCover
import io.legado.app.ui.association.AddToBookshelfDialog
import io.legado.app.ui.association.ImportBookSourceDialog
import io.legado.app.ui.association.ImportDictRuleDialog
import io.legado.app.ui.association.ImportHttpTtsDialog
import io.legado.app.ui.association.ImportReplaceRuleDialog
import io.legado.app.ui.association.ImportRssSourceDialog
import io.legado.app.ui.association.ImportTxtTocRuleDialog
import io.legado.app.ui.main.bookshelf.BaseBookshelfFragment
import io.legado.app.ui.main.bookshelf.style1.BookshelfFragment1
import io.legado.app.ui.main.bookshelf.style2.BookshelfFragment2
import io.legado.app.ui.main.ai.AiChatActivity
import io.legado.app.ui.main.explore.ExploreFragment
import io.legado.app.ui.main.my.MyFragment
import io.legado.app.ui.main.rss.RssFragment
import io.legado.app.ui.widget.TopBarRefreshable
import io.legado.app.ui.widget.StableLiquidGlassView
import io.legado.app.ui.widget.LiquidGlassSampleRegistry
import io.legado.app.ui.widget.compose.ComposeThemeImageLayer
import io.legado.app.ui.widget.compose.ComposeThemeImageState
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.ui.widget.text.BadgeView
import io.legado.app.utils.isCreated
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.ShibbolethCodec
import io.legado.app.utils.clearClip
import io.legado.app.utils.getClipText
import io.legado.app.utils.navigationBarHeight
import io.legado.app.utils.observeEvent
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.setHuaweiDisplayCutoutShortEdgesCompat
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.setStatusBarColorAuto
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.applyThemedPressBackground
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.windowSize
import io.legado.app.utils.ColorUtils as AppColorUtils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import splitties.views.bottomPadding
import java.io.File
import kotlin.coroutines.resume
import io.legado.app.help.update.AppUpdate
import io.legado.app.help.update.UpdateLogDigest
import io.legado.app.ui.about.UpdateDialog
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.utils.dpToPx
import kotlin.math.abs
import kotlin.math.min
import kotlin.time.Duration.Companion.hours

/**
 * 主界面
 */
@Suppress("PrivatePropertyName")
class MainActivity : VMBaseActivity<ActivityMainBinding, MainViewModel>(),
    BottomNavigationView.OnNavigationItemSelectedListener,
    BottomNavigationView.OnNavigationItemReselectedListener,
    MainViewModel.CallBack {

    override val binding by viewBinding(ActivityMainBinding::inflate)
    override val viewModel by viewModels<MainViewModel>()
    private val idBookshelf = 0
    private val idBookshelf1 = 11
    private val idBookshelf2 = 12
    private val idExplore = 1
    private val idRss = 2
    private val idMy = 3
    private var exitTime: Long = 0
    private var clipboardImportEnabled = false
    private var rejectedShibbolethHash: Int? = null
    /** R28.7：剪贴板分享载荷提示门控状态（进程内，不写偏好） */
    private var clipboardShareState = ClipboardPromptState()
    private val shibbolethImportRunnable = Runnable { readShibbolethFromClipboard() }
    private var bookshelfReselected: Long = 0
    private var exploreReselected: Long = 0
    private var pagePosition = 0
    private var sidebarDownX = 0f
    private var sidebarDownY = 0f
    private var sidebarGestureHandled = false
    private var sidebarGestureAllowed = false
    private var sideNavigationGravity = AppConfig.bottomBarSidebarGravity
    private var sideNavigationLockedGravity: String? = null
    private var sideBookshelfGroupsExpanded = false
    private var sideBookGroups: List<BookGroup> = emptyList()
    private var sideNavigationBackgroundJob: Job? = null
    private var sideNavigationBackgroundLoadingKey: String? = null
    private var sideNavigationBackgroundKey: String? = null
    private var sideNavigationBackgroundBitmap: Bitmap? = null
    private var aiFloatingBall: FrameLayout? = null
    private var aiFloatingBallDragged = false
    private val aiFloatingBallAttachRunnable = Runnable {
        aiFloatingBall?.let { placeAiFloatingBall(it, animate = true, attached = true) }
    }
    private var bottomNavigationConfigSignature: String? = null
    private var bottomNavigationInset = 0
    private val sidebarTouchSlop by lazy {
        ViewConfiguration.get(this).scaledTouchSlop
    }
    private val fragmentMap = hashMapOf<Int, Fragment>()
    private var bottomMenuCount = MainBottomNavConfig.visibleItems().size
    private val EXIT_INTERVAL = 2000L
    private val realPositions = arrayOf(idBookshelf, idExplore, idRss, idMy)
    private val adapter by lazy {
        TabFragmentPageAdapter(supportFragmentManager)
    }

    companion object {
        private const val EXTRA_TARGET_PAGE = "targetPage"
        private const val TARGET_BOOKSHELF = "bookshelf"
        private const val TARGET_RSS = "rss"
        private const val TARGET_DISCOVERY = "discovery"

        fun openBookshelf(context: Context) {
            context.startActivity(Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_TARGET_PAGE, TARGET_BOOKSHELF)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }

        /** 订阅页 Intent（R24.7 通知点击落地与 openRss 共用同一目标页参数）。 */
        fun rssIntent(context: Context): Intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_TARGET_PAGE, TARGET_RSS)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        /** 收藏夹空态出口（F1 空态操作化）：直达主界面订阅流，便于用户从文章里点星标收藏 */
        fun openRss(context: Context) {
            context.startActivity(rssIntent(context))
        }

        /**
         * 书架空态出口（F1 空态操作化）：直达主界面发现页。
         * 空书架是必然首态，原为空态零操作 ⇒ 把「去发现看看」作为跨 Tab 引流，避免首启死胡同。
         */
        fun openDiscovery(context: Context) {
            context.startActivity(Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_TARGET_PAGE, TARGET_DISCOVERY)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }
    private var onUpBooksBadgeView: BadgeView? = null
    private val appearanceRefreshRunnable = Runnable {
        refreshAppearanceKitNow()
    }
    private var mainBackgroundVersion by mutableIntStateOf(0)
    private var mainBackgroundSignature: MainThemeBackgroundSignature? = null
    private val bottomBarCornerRadius by lazy {
        resources.getDimension(R.dimen.main_bottom_bar_corner_radius)
    }
    private val bottomIndicatorCornerRadius by lazy {
        resources.getDimension(R.dimen.main_bottom_indicator_corner_radius)
    }
    private val bottomIndicatorWidth by lazy {
        resources.getDimensionPixelSize(R.dimen.main_bottom_indicator_width)
    }
    private val bottomIndicatorAnimator by lazy {
        ValueAnimator().apply {
            duration = 320L
            interpolator = OvershootInterpolator(0.55f)
        }
    }
    private val bottomGlassPulseInterpolator by lazy { AccelerateDecelerateInterpolator() }
    private var liquidGlassReady = false
    private val liquidGlassWarmupRunnables = arrayListOf<Runnable>()
    private val liquidGlassWarmupDelays = longArrayOf(48L, 180L, 420L, 900L)
    private val liquidGlassSetupRunnable = Runnable {
        if (!isFinishing && !isDestroyed && !isSidebarMode()) {
            setupLiquidGlass()
        }
    }
    private var mergedDiscoveryLongClickView: View? = null
    private var sideNavigationOpen = false
    private val hideBottomIndicatorRunnable = Runnable {
        binding.bottomNavigationIndicatorContainer.animate()
            .alpha(0f)
            .scaleX(0.88f)
            .scaleY(0.88f)
            .setDuration(220L)
            .setInterpolator(bottomGlassPulseInterpolator)
            .start()
    }

    /** R29.6：首次通知权限引导要求（仅由待请求标记触发，启动不主动弹） */
    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun setupSystemBar() {
        super.setupSystemBar()
        // decoration-center-20261204：死开关「主页状态栏沉浸」已删除（无 UI 入口、无实际效果），
        // 主界面统一显示系统状态栏。
        showMainStatusBar()
    }

    private fun showMainStatusBar() {
        setHuaweiDisplayCutoutShortEdgesCompat(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(WindowInsets.Type.statusBars())
        } else {
            @Suppress("DEPRECATION")
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        setStatusBarColorAuto(
            ThemeStore.statusBarColor(this, AppConfig.isTransparentStatusBar),
            AppConfig.isTransparentStatusBar,
            fullScreen
        )
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        StartupTrace.mark("main.created.enter")
        setupMainBackgroundLayer()
        upBottomMenu()
        initView()
        StartupTrace.mark("main.initView.done")
        handleTargetIntent(intent)
        StartupTrace.mark("main.created.done")
        onBackPressedDispatcher.addCallback(this) {
            if (isSidebarMode() && sideNavigationOpen) {
                closeSideNavigation()
                return@addCallback
            }
            if (pagePosition != bookshelfPosition()) {
                binding.viewPagerMain.currentItem = bookshelfPosition()
                return@addCallback
            }
            (fragmentMap[getFragmentId(bookshelfPosition())] as? BookshelfFragment2)?.let {
                if (it.back()) {
                    return@addCallback
                }
            }
            if (System.currentTimeMillis() - exitTime > EXIT_INTERVAL) {
                toastOnUi(R.string.double_click_exit)
                exitTime = System.currentTimeMillis()
            } else {
                if (BaseReadAloudService.pause) {
                    finish()
                } else {
                    moveTaskToBack(true)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTargetIntent(intent)
    }

    /**
     * R29.6 首次通知权限引导：服务/Worker 产生首个通知时只置位待请求标记，
     * 回到前台后在此消费并弹一次系统权限框（Android 13+ 且未授权）。
     */
    private fun maybePromptNotificationPermissionOnce() {
        if (!NotificationPermissionPrompt.consumePending()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        StartupTrace.mark("main.postCreate")
        lifecycleScope.launch {
            //隐私协议
            if (!privacyPolicy()) return@launch
            clipboardImportEnabled = true
            scheduleShibbolethImport(500L)
            //版本更新
            upVersion()
            //设置本地密码
            setLocalPassword()
            notifyAppCrash()
            //备份同步
            backupSync()
            //设置回调
            viewModel.setActivityCallback(this@MainActivity)
            //自动更新书源
            binding.viewPagerMain.postDelayed(1000) {
                viewModel.ruleSubsUp()
            }
            //自动更新书籍
            val isAutoRefreshedBook = savedInstanceState?.getBoolean("isAutoRefreshedBook") ?: false
            if (AppConfig.autoRefreshBook && !isAutoRefreshedBook) {
                binding.viewPagerMain.postDelayed(2000) {
                    viewModel.upAllBookToc()
                }
            }
            binding.viewPagerMain.postDelayed(3000) {
                viewModel.postLoad()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        maybePromptNotificationPermissionOnce()
        if (clipboardImportEnabled) {
            scheduleShibbolethImport(500L)
        }
        refreshMainThemeBackground()
        refreshBottomNavigationConfig()
        binding.root.post {
            scheduleLiquidGlassWarmup()
        }
        if (isSidebarMode()) {
            updateSideGoalHeader()
        }
    }

    override fun onPause() {
        binding.root.removeCallbacks(shibbolethImportRunnable)
        super.onPause()
    }

    private fun scheduleShibbolethImport(delayMillis: Long) {
        binding.root.removeCallbacks(shibbolethImportRunnable)
        binding.root.postDelayed(shibbolethImportRunnable, delayMillis)
    }

    private fun readShibbolethFromClipboard() {
        if (!clipboardImportEnabled ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            supportFragmentManager.isStateSaved
        ) {
            return
        }
        val text = getClipText()
        // R28.7：先识别书源/订阅源/书籍分享串（可导入载荷才提示，普通链接/文本不打扰）
        if (maybePromptClipboardShare(ShareImportParser.parse(text))) return
        if (!ShibbolethCodec.looksLikeCode(text)) {
            rejectedShibbolethHash = null
            return
        }
        val codeText = requireNotNull(text)
        val payload = ShibbolethCodec.decode(codeText).getOrElse {
            notifyRejectedShibboleth(codeText)
            return
        }
        if (payload.isExpired()) {
            rejectedShibbolethHash = null
            clearClip()
            toastOnUi(R.string.shibboleth_expired)
            return
        }
        val dialog = when (payload.type) {
            ShibbolethCodec.BOOK_SOURCE -> ImportBookSourceDialog(payload.url)
            ShibbolethCodec.RSS_SOURCE -> ImportRssSourceDialog(payload.url)
            ShibbolethCodec.DICT_RULE -> ImportDictRuleDialog(payload.url)
            ShibbolethCodec.REPLACE_RULE -> ImportReplaceRuleDialog(payload.url)
            ShibbolethCodec.TOC_RULE -> ImportTxtTocRuleDialog(payload.url)
            ShibbolethCodec.TTS_RULE -> ImportHttpTtsDialog(payload.url)
            else -> {
                notifyRejectedShibboleth(codeText)
                return
            }
        }
        rejectedShibbolethHash = null
        clearClip()
        showComposeConfirmDialog(
            title = getString(R.string.shibboleth),
            message = getString(R.string.shibboleth_import_confirm),
            positiveText = getString(R.string.sure),
            negativeText = getString(R.string.cancel),
            onPositive = { showDialogFragment(dialog) }
        )
    }

    /**
     * R28.7：剪贴板检测到可导入分享载荷时弹确认（检测到分享→是否导入）；
     * 同一内容 5 分钟内不重复提示（[ClipboardShareGate]），仅前台 RESUMED 才会走到这里。
     * @return true = 已提示（调用方不再走暗语识别与普通文本回退）
     */
    private fun maybePromptClipboardShare(shared: SharedImport): Boolean {
        val decision = ClipboardShareGate.decide(
            shared,
            clipboardShareState,
            android.os.SystemClock.elapsedRealtime()
        )
        clipboardShareState = decision.state
        if (!decision.shouldPrompt) return false
        val dialog = when (shared) {
            is SharedImport.BookSources -> ImportBookSourceDialog(shared.json)
            is SharedImport.RssSources -> ImportRssSourceDialog(shared.json)
            is SharedImport.Book -> AddToBookshelfDialog(shared.bookUrl)
            else -> return false
        }
        showComposeConfirmDialog(
            title = getString(R.string.share_import_confirm_title),
            message = getString(R.string.share_import_confirm_message),
            positiveText = getString(R.string.sure),
            negativeText = getString(R.string.cancel),
            onPositive = { showDialogFragment(dialog) }
        )
        return true
    }

    private fun notifyRejectedShibboleth(text: String) {
        val hash = text.hashCode()
        if (rejectedShibbolethHash == hash) return
        rejectedShibbolethHash = hash
        toastOnUi(R.string.shibboleth_invalid)
    }

    override fun upBackgroundImage() {
        refreshMainThemeBackground(force = true)
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        return handleNavigationItemSelected(item, closeSidebar = true)
    }

    private fun handleNavigationItemSelected(item: MenuItem, closeSidebar: Boolean): Boolean = binding.run {
        // 四栏目共用同一动画开关：默认开启时全部平滑切换，关闭后全部瞬时切换（不再仅发现页有动画）
        val switchAnimated = AppConfig.mainTabSwitchAnimation
        when (item.itemId) {
            R.id.menu_bookshelf ->
                selectFragmentId(idBookshelf, switchAnimated)

            R.id.menu_discovery ->
                selectFragmentId(resolveDiscoveryNavTarget(), switchAnimated)

            R.id.menu_rss ->
                selectFragmentId(idRss, switchAnimated)

            R.id.menu_my_config ->
                selectFragmentId(idMy, switchAnimated)
        }
        if (closeSidebar && isSidebarMode()) {
            closeSideNavigation()
        }
        return false
    }

    private fun selectFragmentId(fragmentId: Int, smoothScroll: Boolean) {
        realPositions.take(bottomMenuCount).indexOf(fragmentId)
            .takeIf { it >= 0 }
            ?.let { binding.viewPagerMain.setCurrentItem(it, smoothScroll) }
    }

    private fun bookshelfPosition(): Int {
        return realPositions.take(bottomMenuCount).indexOf(idBookshelf)
            .takeIf { it >= 0 }
            ?: 0
    }

    override fun onNavigationItemReselected(item: MenuItem) {
        when (item.itemId) {
            R.id.menu_bookshelf -> {
                if (System.currentTimeMillis() - bookshelfReselected > 300) {
                    bookshelfReselected = System.currentTimeMillis()
                } else {
                    (fragmentMap[getFragmentId(bookshelfPosition())] as? BaseBookshelfFragment)?.gotoTop()
                }
            }

            R.id.menu_discovery -> {
                if (System.currentTimeMillis() - exploreReselected > 300) {
                    exploreReselected = System.currentTimeMillis()
                } else {
                    when (resolveDiscoveryNavTarget()) {
                        idExplore -> (fragmentMap[idExplore] as? ExploreFragment)?.compressExplore()
                        idRss -> (fragmentMap[idRss] as? RssFragment)?.gotoTop()
                    }
                }
            }
        }
    }

    private fun initView() = binding.run {
        val initialPage = resolveHomePagePosition()
        pagePosition = initialPage
        viewPagerMain.setEdgeEffectColor(primaryColor)
        viewPagerMain.offscreenPageLimit = (bottomMenuCount - 1).coerceAtLeast(1)
        viewPagerMain.adapter = adapter
        viewPagerMain.setCurrentItem(initialPage, false)
        viewPagerMain.addOnPageChangeListener(PageChangeCallback())
        bottomNavigationView.setOnNavigationItemSelectedListener(this@MainActivity)
        bottomNavigationView.setOnNavigationItemReselectedListener(this@MainActivity)
        bindSideNavigationButtons()
        bottomNavigationView.menu.findItem(getBottomNavigationItemId(initialPage))?.isChecked = true
        applyBottomNavigationIcons()
        // 底栏悬浮搜索按钮已按用户裁决删除（2026-09-27）：搜索入口保留在主 Tab 顶栏
        // （`MainTopBarView.searchButton`）与侧边导航（`sideSearchButton`），底栏不再有搜索按钮。
        sideSearchButton.setOnClickListener {
            closeSideNavigation()
            startActivity(Intent(this@MainActivity, SearchActivity::class.java))
        }
        sideSearchButton.setOnLongClickListener {
            closeSideNavigation()
            if (AppConfig.aiAssistantEnabled) {
                startActivity(Intent(this@MainActivity, AiChatActivity::class.java))
            } else {
                toastOnUi(R.string.ai_enable_summary)
            }
            true
        }
        syncLiquidGlassSampleBackground()
        scheduleLiquidGlassWarmup()
        contentContainer.doOnLayout {
            StartupTrace.mark("main.contentLayout")
        }
        contentContainer.doOnPreDraw {
            StartupTrace.mark("main.firstPreDraw")
            liquidGlassReady = true
            scheduleLiquidGlassWarmup()
        }
        bottomNavigationView.doOnLayout {
            updateBottomNavigationIndicator(animate = false)
        }
        sideNavigationPanel.doOnLayout {
            placeSideNavigation(animate = false)
        }
        appDb.bookGroupDao.show.observe(this@MainActivity) {
            sideBookGroups = it
            renderSideBookshelfGroups()
        }
        bottomControls.setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
            val height = windowInsets.navigationBarHeight
            bottomNavigationInset = height
            view.bottomPadding = if (isStandardBottomMode()) 0 else floatingBottomControlsBottomPadding()
            applyBottomNavigationShape(standardMode = isStandardBottomMode())
            windowInsets.inset(0, 0, 0, height)
        }
        sideNavigationPanel.setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
            view.bottomPadding = 0
            val statusTop = windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val navigationBottom = windowInsets.navigationBarHeight
            sideNavigationContent.setPadding(
                resources.getDimensionPixelSize(R.dimen.main_sidebar_panel_padding_horizontal),
                resources.getDimensionPixelSize(R.dimen.main_sidebar_header_padding_top) +
                        statusTop + 8.dpToPx(),
                resources.getDimensionPixelSize(R.dimen.main_sidebar_panel_padding_horizontal),
                resources.getDimensionPixelSize(R.dimen.main_sidebar_panel_padding_vertical) +
                        navigationBottom + 8.dpToPx()
            )
            windowInsets
        }
        bindMergedDiscoveryLongClick()
        applyBottomLayoutMode()
    }

    private fun handleTargetIntent(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_TARGET_PAGE)) {
            TARGET_BOOKSHELF -> {
                intent.removeExtra(EXTRA_TARGET_PAGE)
                binding.viewPagerMain.post {
                    openBookshelfPage()
                }
            }

            TARGET_RSS -> {
                intent.removeExtra(EXTRA_TARGET_PAGE)
                binding.viewPagerMain.post {
                    openRssPage()
                }
            }

            TARGET_DISCOVERY -> {
                intent.removeExtra(EXTRA_TARGET_PAGE)
                binding.viewPagerMain.post {
                    openDiscoveryPage()
                }
            }
        }
    }

    /**
     * 切到发现页（F1 空态出口用）：与 [openRssPage] 同构——底栏勾选按**槽位归属**判定
     * （发现槽位可能承载 RSS，见 `resolveDiscoveryNavTarget()`），直接勾 `menu_discovery` 会与槽位不符。
     * 发现槽位未承载发现页（`indexOf == -1`）时静默返回，不做任何跳转。
     */
    private fun openDiscoveryPage() = binding.run {
        val position = realPositions.take(bottomMenuCount).indexOf(idExplore).takeIf { it >= 0 }
            ?: return@run
        pagePosition = position
        viewPagerMain.setCurrentItem(position, false)
        val menuId = if (resolveDiscoveryNavTarget() == idExplore) R.id.menu_discovery else R.id.menu_rss
        bottomNavigationView.menu.findItem(menuId)?.isChecked = true
        updateSideNavigationItems()
        if (isSidebarMode() && sideNavigationOpen) {
            closeSideNavigation()
        }
    }

    /**
     * 切到订阅页（F1 空态出口用）：底栏勾选按**槽位归属**判定——
     * RSS 可能承载在「发现」槽位（`resolveDiscoveryNavTarget()`），直接勾 `menu_rss` 会与槽位不符。
     */
    private fun openRssPage() = binding.run {
        val position = realPositions.take(bottomMenuCount).indexOf(idRss).takeIf { it >= 0 }
            ?: return@run
        pagePosition = position
        viewPagerMain.setCurrentItem(position, false)
        val menuId = if (resolveDiscoveryNavTarget() == idRss) R.id.menu_discovery else R.id.menu_rss
        bottomNavigationView.menu.findItem(menuId)?.isChecked = true
        updateSideNavigationItems()
        if (isSidebarMode() && sideNavigationOpen) {
            closeSideNavigation()
        }
    }

    private fun openBookshelfPage() = binding.run {
        val position = bookshelfPosition()
        pagePosition = position
        viewPagerMain.setCurrentItem(position, false)
        bottomNavigationView.menu.findItem(R.id.menu_bookshelf)?.isChecked = true
        updateSideNavigationItems()
        if (isSidebarMode() && sideNavigationOpen) {
            closeSideNavigation()
        }
    }

    private fun scheduleLiquidGlassSetup(delayMillis: Long = 0L) {
        if (isFinishing || isDestroyed || isSidebarMode()) return
        binding.bottomControls.removeCallbacks(liquidGlassSetupRunnable)
        if (delayMillis > 0L) {
            binding.bottomControls.postDelayed(liquidGlassSetupRunnable, delayMillis)
        } else {
            binding.bottomControls.post(liquidGlassSetupRunnable)
        }
    }

    private fun scheduleLiquidGlassWarmup() {
        if (isFinishing || isDestroyed || isSidebarMode()) return
        clearLiquidGlassCallbacks()
        scheduleLiquidGlassSetup()
        liquidGlassWarmupDelays.forEach { delay ->
            val runnable = Runnable {
                if (!isFinishing && !isDestroyed && !isSidebarMode()) {
                    invalidateLiquidGlassSampleTarget()
                    setupLiquidGlass()
                }
            }
            liquidGlassWarmupRunnables.add(runnable)
            binding.bottomControls.postDelayed(runnable, delay)
        }
    }

    private fun clearLiquidGlassCallbacks() = binding.run {
        bottomControls.removeCallbacks(liquidGlassSetupRunnable)
        liquidGlassWarmupRunnables.forEach { bottomControls.removeCallbacks(it) }
        liquidGlassWarmupRunnables.clear()
    }

    private fun resetLiquidGlassBindingState() {
        liquidGlassReady = false
    }

    private fun setupMainBackgroundLayer() {
        binding.contentContainer.setBackgroundColor(MainThemeBackgroundState.signature(this).fallbackColor)
        binding.liquidGlassSampleBackground.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        // 文件夹展开面板（Android 13+ 可选液态）跨层采样源：壁纸层
        LiquidGlassSampleRegistry.attach(binding.liquidGlassSampleBackground)
        binding.liquidGlassSampleBackground.setContent {
            // G-37：宿主入口顶层须带应用主题作用域（背景层不消费色板，此处为口径统一，零观感变化）
            LegadoTheme {
                MainThemeBackgroundLayer(version = mainBackgroundVersion)
            }
        }
        binding.bottomNavigationWallpaper.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
    }

    private fun invalidateLiquidGlassSampleTarget() = binding.run {
        liquidGlassSampleBackground.invalidate()
        viewPagerMain.invalidate()
        contentContainer.invalidate()
        bottomNavigationGlassView.invalidate()
        bottomNavigationIndicatorGlassView.invalidate()
    }

    private fun syncLiquidGlassSampleBackground() = binding.run {
        mainBackgroundVersion += 1
        invalidateLiquidGlassSampleTarget()
    }

    private fun refreshMainThemeBackground(
        force: Boolean = false,
        scheduleWarmup: Boolean = true
    ) {
        val signature = MainThemeBackgroundState.signature(this)
        if (!force && signature == mainBackgroundSignature) {
            return
        }
        mainBackgroundSignature = signature
        binding.contentContainer.setBackgroundColor(signature.fallbackColor)
        super.upBackgroundImage()
        syncLiquidGlassSampleBackground()
        if (scheduleWarmup) {
            binding.root.post {
                scheduleLiquidGlassWarmup()
            }
        }
    }

    private fun refreshBottomNavigationConfig() {
        val signature = NavigationBarIconConfig.currentSignature(AppConfig.isNightTheme)
        if (bottomNavigationConfigSignature == signature) {
            return
        }
        bottomNavigationConfigSignature = signature
        NavigationBarIconConfig.applyCurrentBottomConfig(AppConfig.isNightTheme)
        applyBottomNavigationIcons()
        applyBottomLayoutMode()
        scheduleLiquidGlassWarmup()
        binding.bottomNavigationView.doOnLayout {
            updateBottomNavigationIndicator(animate = false)
        }
    }

    /**
     * 顶栏包 §2.1：View 侧顶栏**统一刷新入口**——不再按类型分叉（原 `MainTopBarView.refreshStyle()`
     * 与 `TitleBar.refreshTopBarAppearance()` 两分支）⇒ 所有顶栏实现同一接口 [TopBarRefreshable]，
     * 宿主只按接口遍历调用；签名早退（§1.3/§2.2）由各实现内部完成、判据同为
     * `TopBarConfig.currentSignature`（含 `themeUiSignature()`）。
     */
    private fun refreshMainTopBars(view: View) {
        (view as? TopBarRefreshable)?.refreshTopBarStyle()
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                refreshMainTopBars(view.getChildAt(index))
            }
        }
    }

    private fun isSidebarMode(): Boolean {
        return AppConfig.bottomBarLayoutMode == "sidebar"
    }

    private fun isStandardBottomMode(): Boolean {
        return AppConfig.bottomBarLayoutMode == "standard"
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (handleSidebarSwipe(ev)) {
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun handleSidebarSwipe(ev: MotionEvent): Boolean {
        if (!isSidebarMode()) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sidebarDownX = ev.rawX
                sidebarDownY = ev.rawY
                sidebarGestureHandled = false
                val edgeGuard = 28.dpToPx()
                sidebarGestureAllowed = ev.rawX > edgeGuard && ev.rawX < binding.root.width - edgeGuard
            }

            MotionEvent.ACTION_MOVE -> {
                if (!sidebarGestureAllowed) return false
                if (sidebarGestureHandled) return true
                val dx = ev.rawX - sidebarDownX
                val dy = ev.rawY - sidebarDownY
                val absDx = abs(dx)
                val absDy = abs(dy)
                if (absDx < sidebarTouchSlop * 3 || absDx < absDy * 1.35f) return false
                val handled = if (sideNavigationOpen) {
                    if (isSidebarCloseGesture(dx)) {
                        closeSideNavigation()
                        true
                    } else {
                        false
                    }
                } else if (dx != 0f) {
                    openSideNavigation(if (dx < 0f) "end" else "start")
                    true
                } else {
                    false
                }
                if (handled) {
                    cancelChildTouch(ev)
                    sidebarGestureHandled = true
                    return true
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                sidebarGestureAllowed = false
                if (sidebarGestureHandled) {
                    sidebarGestureHandled = false
                    return true
                }
            }
        }
        return false
    }

    private fun isSidebarCloseGesture(dx: Float): Boolean {
        val gravity = sideNavigationLockedGravity ?: sideNavigationGravity
        return if (gravity == "end") {
            dx > 0f
        } else {
            dx < 0f
        }
    }

    private fun cancelChildTouch(ev: MotionEvent) {
        val cancelEvent = MotionEvent.obtain(ev).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        runCatching {
            binding.contentContainer.dispatchTouchEvent(cancelEvent)
        }
        cancelEvent.recycle()
    }

    private fun applyBottomLayoutMode() = binding.run {
        val sidebarMode = isSidebarMode()
        val standardMode = isStandardBottomMode()
        viewPagerMain.swipeEnabled = !sidebarMode
        bottomControls.isVisible = !sidebarMode
        sideNavigationPanel.isVisible = sidebarMode
        applyBottomNavigationShape(standardMode)
        updateAiFloatingBall()
        if (sidebarMode) {
            if (!sideNavigationOpen) {
                sideNavigationGravity = AppConfig.bottomBarSidebarGravity
                sideNavigationLockedGravity = null
            }
            bottomIndicatorAnimator.cancel()
            bottomNavigationIndicatorContainer.isVisible = false
            sideNavigationScrim.background = createSideNavigationScrimDrawable()
            sideNavigationPanel.background = createSideNavigationPanelDrawable()
            sideNavigationHeader.background = createSideNavigationHeaderDrawable()
            sideSearchRow.background = createSideNavigationSearchDrawable()
            sideNavAiRow.background = createSideNavigationRowDrawable(false)
            applySideNavigationBackground()
            updateSideGoalHeader()
            updateSideNavigationItems()
            placeSideNavigation(animate = false)
        } else {
            sideNavigationOpen = false
            sideNavigationLockedGravity = null
            sideNavigationPanel.animate().cancel()
            sideNavigationScrim.animate().cancel()
            sideNavigationScrim.visibility = View.GONE
            sideNavigationPanel.visibility = View.GONE
            bottomNavigationView.menu.findItem(getBottomNavigationItemId(pagePosition))?.isChecked = true
        }
    }

    private fun applyBottomNavigationShape(standardMode: Boolean) = binding.run {
        val horizontalPadding = resources.getDimensionPixelSize(R.dimen.main_bottom_nav_horizontal_padding)
        val standardContentHeight = resources.getDimensionPixelSize(R.dimen.main_bottom_standard_height)
        // 2026-12-13 用户裁定：图标下文字改为**开关**，默认关闭 = 保持改造前 icon-only 观感
        // （浮动底栏 48dp / 图标 23dp）；开启后才切 labeled（62dp / 22dp + 11sp 标签）。
        val showLabels = AppConfig.bottomBarShowLabels
        val floatingContentHeight = resources.getDimensionPixelSize(
            if (showLabels) R.dimen.main_bottom_bar_height_labeled else R.dimen.main_bottom_bar_height
        )
        bottomControls.setPadding(
            if (standardMode) 0 else resources.getDimensionPixelSize(R.dimen.main_bottom_controls_horizontal_padding),
            bottomControls.paddingTop,
            if (standardMode) 0 else resources.getDimensionPixelSize(R.dimen.main_bottom_controls_horizontal_padding),
            if (standardMode) 0 else floatingBottomControlsBottomPadding()
        )
        bottomControls.requestLayout()
        bottomNavigationView.labelVisibilityMode = if (showLabels) {
            NavigationBarView.LABEL_VISIBILITY_LABELED
        } else {
            NavigationBarView.LABEL_VISIBILITY_UNLABELED
        }
        bottomNavigationView.itemIconSize = if (standardMode) {
            resources.getDimensionPixelSize(R.dimen.main_bottom_standard_icon_size)
        } else {
            resources.getDimensionPixelSize(
                if (showLabels) {
                    R.dimen.main_bottom_nav_icon_size_labeled
                } else {
                    R.dimen.main_bottom_nav_icon_size
                }
            )
        }
        bottomNavigationView.setPadding(
            horizontalPadding,
            0,
            horizontalPadding,
            if (standardMode) bottomNavigationInset else 0
        )
        bottomNavigationView.minimumHeight = if (standardMode) {
            standardContentHeight + bottomNavigationInset
        } else {
            floatingContentHeight
        }
        bottomNavigationGlass.layoutParams = bottomNavigationGlass.layoutParams.apply {
            height = if (standardMode) standardContentHeight + bottomNavigationInset else floatingContentHeight
        }
        ConstraintSet().apply {
            clone(bottomControls)
            clear(R.id.bottom_navigation_glass, ConstraintSet.END)
            clear(R.id.bottom_navigation_glass, ConstraintSet.BOTTOM)
            clear(R.id.bottom_navigation_glass, ConstraintSet.TOP)
            // 底栏搜索按钮删除后，标准/浮动两模式的玻璃底栏均铺满父容器宽度
            // （原先浮动模式为给搜索按钮让位而止于其 START 处，该分支已随按钮一并移除）
            connect(R.id.bottom_navigation_glass, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            setMargin(R.id.bottom_navigation_glass, ConstraintSet.END, 0)
            connect(R.id.bottom_navigation_glass, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM)
            connect(R.id.bottom_navigation_glass, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP)
            applyTo(bottomControls)
        }
    }

    private fun updateAiFloatingBall(): Unit = binding.run {
        if (!shouldShowAiFloatingBall()) {
            aiFloatingBall?.removeCallbacks(aiFloatingBallAttachRunnable)
            aiFloatingBall?.isVisible = false
            return
        }
        val ball = aiFloatingBall ?: createAiFloatingBall().also {
            aiFloatingBall = it
            it.visibility = View.INVISIBLE
            root.addView(it)
        }
        syncAiFloatingBallIcon(ball)
        showAiFloatingBallWhenReady(ball)
    }

    private fun shouldShowAiFloatingBall(): Boolean {
        // 底栏搜索按钮删除（用户裁决 2026-09-27）⇒ 底栏在**任何模式**下都不再有搜索入口；
        // 原判据 `standardMode || floatingSearchHidden` 的补偿语义（「底栏无搜索入口即显示
        // AI 悬浮球」）因此对标准/浮动两模式均成立（侧边栏模式仍排除，其自带搜索行）。
        return AppConfig.aiAssistantEnabled && !isSidebarMode()
    }

    private fun createAiFloatingBall(): FrameLayout {
        val size = resources.getDimensionPixelSize(R.dimen.main_ai_floating_ball_size)
        val iconPadding = resources.getDimensionPixelSize(R.dimen.main_ai_floating_ball_icon_padding)
        return FrameLayout(this).apply {
            elevation = resources.getDimension(R.dimen.main_search_button_elevation)
            background = createSolidBottomShellDrawable(bottomBarCornerRadius, oval = true)
            layoutParams = ConstraintLayout.LayoutParams(size, size)
            addView(ImageView(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
            syncAiFloatingBallIcon(this)
            setOnClickListener {
                if (!aiFloatingBallDragged) {
                    startActivity(Intent(this@MainActivity, AiChatActivity::class.java))
                }
            }
            setOnTouchListener(AiFloatingBallTouchListener(this))
        }
    }

    private fun scheduleAiFloatingBallAttach() {
        aiFloatingBall?.removeCallbacks(aiFloatingBallAttachRunnable)
        aiFloatingBall?.postDelayed(aiFloatingBallAttachRunnable, 3000L)
    }

    private fun showAiFloatingBallWhenReady(ball: View) {
        ball.bringToFront()
        if (placeAiFloatingBall(ball, animate = false, attached = true)) {
            ball.isVisible = true
            scheduleAiFloatingBallAttach()
            return
        }
        ball.visibility = View.INVISIBLE
        binding.root.doOnLayout {
            ball.doOnLayout {
                if (aiFloatingBall === ball && shouldShowAiFloatingBall()) {
                    showAiFloatingBallWhenReady(ball)
                }
            }
        }
    }

    private fun floatingBottomControlsBottomPadding(): Int {
        return bottomNavigationInset +
                resources.getDimensionPixelSize(R.dimen.main_bottom_controls_bottom_padding)
    }

    private fun placeAiFloatingBall(ball: View, animate: Boolean, attached: Boolean): Boolean = binding.run {
        val parentWidth = root.width
        val parentHeight = root.height
        if (parentWidth <= 0 || parentHeight <= 0 || ball.width <= 0 || ball.height <= 0) return@run false
        val side = getPrefInt(PreferKey.aiFloatingBallSide, 1).coerceIn(0, 1)
        val yPercent = getPrefInt(PreferKey.aiFloatingBallYPercent, 50).coerceIn(8, 92)
        val hiddenOffset = 0f
        val targetX = if (side == 0) -hiddenOffset else parentWidth - ball.width + hiddenOffset
        val safeMargin = resources.getDimensionPixelSize(R.dimen.main_ai_floating_ball_safe_margin)
        val availableHeight = (parentHeight - bottomNavigationInset - ball.height).coerceAtLeast(1)
        val maxY = (parentHeight - bottomNavigationInset - ball.height - safeMargin)
            .coerceAtLeast(safeMargin)
        val targetY = (availableHeight * yPercent / 100f)
            .coerceIn(safeMargin.toFloat(), maxY.toFloat())
        if (animate) {
            ball.animate()
                .x(targetX)
                .y(targetY)
                .setDuration(180L)
                .setInterpolator(bottomGlassPulseInterpolator)
                .start()
        } else {
            ball.x = targetX
            ball.y = targetY
        }
        true
    }

    private inner class AiFloatingBallTouchListener(private val target: View) : View.OnTouchListener {
        private var downRawX = 0f
        private var downRawY = 0f
        private var downX = 0f
        private var downY = 0f

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    target.removeCallbacks(aiFloatingBallAttachRunnable)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downX = target.x
                    downY = target.y
                    aiFloatingBallDragged = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!aiFloatingBallDragged && (abs(dx) > sidebarTouchSlop || abs(dy) > sidebarTouchSlop)) {
                        aiFloatingBallDragged = true
                    }
                    if (aiFloatingBallDragged) {
                        val parent = binding.root
                        target.x = (downX + dx).coerceIn(0f, (parent.width - target.width).toFloat())
                        val topLimit = 12.dpToPx().toFloat()
                        val bottomLimit = (parent.height - bottomNavigationInset - target.height - 12.dpToPx())
                            .coerceAtLeast(12.dpToPx())
                            .toFloat()
                        target.y = (downY + dy).coerceIn(topLimit, bottomLimit)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (aiFloatingBallDragged) {
                        val side = if (target.x + target.width / 2f < binding.root.width / 2f) 0 else 1
                        val availableHeight = (binding.root.height - bottomNavigationInset - target.height).coerceAtLeast(1)
                        val yPercent = ((target.y / availableHeight) * 100).toInt()
                            .coerceIn(8, 92)
                        putPrefInt(PreferKey.aiFloatingBallSide, side)
                        putPrefInt(PreferKey.aiFloatingBallYPercent, yPercent)
                        placeAiFloatingBall(target, animate = true, attached = false)
                        scheduleAiFloatingBallAttach()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        target.performClick()
                    }
                    return true
                }
            }
            return false
        }
    }

    private fun bindSideNavigationButtons() = binding.run {
        sideNavigationScrim.setOnClickListener {
            closeSideNavigation()
        }
        sideSearchRow.setOnClickListener {
            closeSideNavigation()
            startActivity(Intent(this@MainActivity, SearchActivity::class.java))
        }
        sideNavAiRow.setOnClickListener {
            closeSideNavigation()
            startActivity(Intent(this@MainActivity, AiChatActivity::class.java))
        }
        sideNavAi.setOnClickListener {
            sideNavAiRow.performClick()
        }
        sideNavigationRowMap().forEach { (itemId, row) ->
            row.setOnClickListener {
                if (itemId == R.id.menu_bookshelf) {
                    sideBookshelfGroupsExpanded = !sideBookshelfGroupsExpanded
                    renderSideBookshelfGroups()
                    return@setOnClickListener
                }
                val menuItem = bottomNavigationView.menu.findItem(itemId) ?: return@setOnClickListener
                if (menuItem.itemId == getBottomNavigationItemId(pagePosition)) {
                    onNavigationItemReselected(menuItem)
                    closeSideNavigation()
                } else {
                    handleNavigationItemSelected(menuItem, closeSidebar = true)
                }
            }
        }
        sideNavigationButtonMap().forEach { (itemId, button) ->
            button.setOnClickListener {
                sideNavigationRowMap()[itemId]?.performClick()
            }
            // AD-07：侧栏图标按下态底改运行时主题色（XML 静态 @color/background_menu 不随装扮主题）
            button.applyThemedPressBackground(themeTabBackgroundColorOrDefault())
        }
    }

    private fun sideNavigationButtonMap(): Map<Int, AppCompatImageButton> = binding.run {
        linkedMapOf(
            R.id.menu_bookshelf to sideNavBookshelf,
            R.id.menu_discovery to sideNavDiscovery,
            R.id.menu_rss to sideNavRss,
            R.id.menu_my_config to sideNavMyConfig
        )
    }

    private fun sideNavigationRowMap(): Map<Int, View> = binding.run {
        linkedMapOf(
            R.id.menu_bookshelf to sideNavBookshelfRow,
            R.id.menu_discovery to sideNavDiscoveryRow,
            R.id.menu_rss to sideNavRssRow,
            R.id.menu_my_config to sideNavMyConfigRow
        )
    }

    private fun sideNavigationTextMap(): Map<Int, TextView> = binding.run {
        linkedMapOf(
            R.id.menu_bookshelf to sideNavBookshelfText,
            R.id.menu_discovery to sideNavDiscoveryText,
            R.id.menu_rss to sideNavRssText,
            R.id.menu_my_config to sideNavMyConfigText
        )
    }

    private fun updateSideNavigationItems() = binding.run {
        val selectedItemId = getBottomNavigationItemId(pagePosition)
        val mergedDiscovery = isDiscoveryRssMerged()
        sideNavigationButtonMap().forEach { (itemId, button) ->
            val menuItem = bottomNavigationView.menu.findItem(itemId)
            val visible = menuItem?.isVisible == true && !(mergedDiscovery && itemId == R.id.menu_rss)
            sideNavigationRowMap()[itemId]?.isVisible = visible
            button.isVisible = visible
            button.isSelected = itemId == selectedItemId
            val title = sideNavigationTitle(itemId, menuItem?.title)
            button.contentDescription = title
            button.setImageDrawable(menuItem?.icon?.constantState?.newDrawable()?.mutate() ?: menuItem?.icon)
            button.imageTintList = null
            sideNavigationTextMap()[itemId]?.let {
                it.text = title
                it.applyUiTitleTypeface(this@MainActivity)
            }
            sideNavigationRowMap()[itemId]?.background = createSideNavigationRowDrawable(itemId == selectedItemId)
        }
        sideNavBookshelfGroups.isVisible = sideBookshelfGroupsExpanded &&
                bottomNavigationView.menu.findItem(R.id.menu_bookshelf)?.isVisible == true
        sideNavAiRow.isVisible = AppConfig.aiAssistantEnabled
        sideNavAi.setImageDrawable(NavigationBarIconConfig.currentDrawable(this@MainActivity, "ai", false))
        sideNavAi.imageTintList = bottomNavigationView.createThemeColorStateList()
        sideNavAi.contentDescription = getString(R.string.side_nav_assistant)
        sideNavAiText.text = getString(R.string.side_nav_assistant)
        sideNavAiText.applyUiTitleTypeface(this@MainActivity)
    }

    private fun sideNavigationTitle(itemId: Int, fallback: CharSequence?): CharSequence {
        return fallback ?: ""
    }

    private fun renderSideBookshelfGroups() {
        binding.run {
        sideNavBookshelfGroups.removeAllViews()
        val visible = sideBookshelfGroupsExpanded &&
                isSidebarMode() &&
                bottomNavigationView.menu.findItem(R.id.menu_bookshelf)?.isVisible == true &&
                sideBookGroups.isNotEmpty()
        sideNavBookshelfGroups.isVisible = visible
        if (!visible) return@run
        val savedIndex = AppConfig.saveTabPosition.coerceAtLeast(0)
        sideBookGroups.forEachIndexed { index, group ->
            sideNavBookshelfGroups.addView(createSideBookshelfGroupRow(group, index == savedIndex))
        }
        }
    }

    private fun createSideBookshelfGroupRow(group: BookGroup, selected: Boolean): View {
        return TextView(this).apply {
            text = group.groupName
            textSize = 15f
            applyUiTitleTypeface(this@MainActivity)
            setTextColor(
                if (selected) {
                    this@MainActivity.primaryTextColor
                } else {
                    this@MainActivity.secondaryTextColor
                }
            )
            maxLines = 1
            includeFontPadding = false
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = android.view.Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(14.dpToPx(), 0, 14.dpToPx(), 0)
            background = createSideNavigationGroupDrawable(selected)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                44.dpToPx()
            ).apply {
                bottomMargin = 6.dpToPx()
            }
            setOnClickListener {
                switchToBookshelfGroup(group)
                closeSideNavigation()
            }
        }
    }

    private fun switchToBookshelfGroup(group: BookGroup) {
        val index = sideBookGroups.indexOfFirst { it.groupId == group.groupId }
        if (index >= 0) {
            AppConfig.saveTabPosition = index
        }
        val position = bookshelfPosition()
        binding.viewPagerMain.setCurrentItem(position, false)
        binding.root.post {
            when (val fragment = fragmentMap[getFragmentId(position)]) {
                is BookshelfFragment1 -> fragment.switchToGroupId(group.groupId)
                is BookshelfFragment2 -> fragment.switchToGroupId(group.groupId)
            }
        }
    }

    private fun placeSideNavigation(animate: Boolean) {
        if (!isSidebarMode()) return
        binding.run {
            sideNavigationPanel.animate().cancel()
            updateSideNavigationPanelWidth()
            if (sideNavigationPanel.width == 0) {
                sideNavigationPanel.doOnLayout { placeSideNavigation(animate) }
                return@run
            }
            applySideNavigationEdge(sideNavigationGravity)
            val closedOffset = sideNavigationClosedOffset()
            val target = if (sideNavigationOpen) 0f else closedOffset.toFloat()
            if (animate) {
                animateSideNavigationScrim(sideNavigationOpen)
                sideNavigationPanel.animate()
                    .translationX(target)
                    .setDuration(220L)
                    .setInterpolator(bottomGlassPulseInterpolator)
                    .start()
            } else {
                sideNavigationPanel.translationX = target
                sideNavigationScrim.alpha = if (sideNavigationOpen) 1f else 0f
                sideNavigationScrim.isVisible = sideNavigationOpen
            }
        }
    }

    private fun applySideNavigationEdge(gravity: String) = binding.run {
        val fromEnd = gravity == "end"
        (sideNavigationPanel.layoutParams as? ConstraintLayout.LayoutParams)?.let {
            it.startToStart = ConstraintSet.PARENT_ID
            it.endToEnd = ConstraintSet.PARENT_ID
            it.startToEnd = ConstraintLayout.LayoutParams.UNSET
            it.endToStart = ConstraintLayout.LayoutParams.UNSET
            it.horizontalBias = if (fromEnd) 1f else 0f
            sideNavigationPanel.layoutParams = it
        }
    }

    private fun sideNavigationClosedOffset(): Int = binding.run {
        if (sideNavigationGravity == "end") {
            sideNavigationPanel.width + 14.dpToPx()
        } else {
            -sideNavigationPanel.width - 14.dpToPx()
        }
    }

    private fun updateSideNavigationPanelWidth() = binding.run {
        val rootWidth = root.width
        val rootHeight = root.height
        if (rootWidth <= 0 || rootHeight <= 0) return@run
        val percent = if (rootWidth > rootHeight) 0.33f else 0.66f
        (sideNavigationPanel.layoutParams as? ConstraintLayout.LayoutParams)?.let {
            if (it.matchConstraintPercentWidth != percent) {
                it.matchConstraintPercentWidth = percent
                sideNavigationPanel.layoutParams = it
            }
        }
        applySideNavigationBackground()
    }

    private fun applySideNavigationSurface() = binding.run {
        sideNavigationPanel.background = createSideNavigationPanelDrawable()
        sideNavigationHeader.background = createSideNavigationHeaderDrawable()
        sideSearchRow.background = createSideNavigationSearchDrawable()
        updateSideNavigationItems()
    }

    private fun clearSideNavigationBackground(cancelLoading: Boolean = true) = binding.run {
        if (cancelLoading) {
            sideNavigationBackgroundJob?.cancel()
            sideNavigationBackgroundJob = null
            sideNavigationBackgroundLoadingKey = null
        }
        sideNavigationBackgroundKey = null
        sideNavigationBackground.setImageDrawable(null)
        sideNavigationBackground.isVisible = false
        sideNavigationBackgroundBitmap?.takeIf { !it.isRecycled }?.recycle()
        sideNavigationBackgroundBitmap = null
        applySideNavigationSurface()
    }

    private fun applySideNavigationBackground() = binding.run {
        val path = NavigationBarIconConfig.currentSidebarBackgroundPath(AppConfig.isNightTheme)
        if (path.isNullOrBlank()) {
            clearSideNavigationBackground()
            return@run
        }
        val targetWidth = sideNavigationPanel.width.takeIf { it > 0 } ?: root.width
        val targetHeight = sideNavigationPanel.height.takeIf { it > 0 } ?: root.height
        if (targetWidth <= 0 || targetHeight <= 0) {
            applySideNavigationSurface()
            return@run
        }
        val cacheKey = "$path@$targetWidth@$targetHeight"
        sideNavigationBackgroundBitmap?.takeIf {
            sideNavigationBackgroundKey == cacheKey && !it.isRecycled
        }?.let { bitmap ->
            sideNavigationBackground.setImageBitmap(bitmap)
            sideNavigationBackground.isVisible = true
            applySideNavigationSurface()
            return@run
        }
        if (sideNavigationBackgroundLoadingKey == cacheKey) {
            applySideNavigationSurface()
            return@run
        }
        sideNavigationBackgroundJob?.cancel()
        sideNavigationBackgroundLoadingKey = cacheKey
        if (sideNavigationBackgroundKey != cacheKey) {
            sideNavigationBackground.setImageDrawable(null)
            sideNavigationBackground.isVisible = false
        }
        applySideNavigationSurface()
        sideNavigationBackgroundJob = lifecycleScope.launch {
            val bitmap = withContext(IO) {
                kotlin.runCatching {
                    BitmapUtils.decodeBitmap(path, targetWidth.coerceAtLeast(1), targetHeight.coerceAtLeast(1))
                }.getOrNull()
            }
            if (sideNavigationBackgroundLoadingKey != cacheKey ||
                NavigationBarIconConfig.currentSidebarBackgroundPath(AppConfig.isNightTheme) != path ||
                isFinishing ||
                isDestroyed
            ) {
                bitmap?.takeIf { !it.isRecycled }?.recycle()
                return@launch
            }
            sideNavigationBackgroundLoadingKey = null
            sideNavigationBackgroundKey = cacheKey
            sideNavigationBackgroundBitmap?.takeIf { it !== bitmap && !it.isRecycled }?.recycle()
            sideNavigationBackgroundBitmap = bitmap
            if (bitmap == null) {
                sideNavigationBackground.setImageDrawable(null)
                sideNavigationBackground.isVisible = false
            } else {
                sideNavigationBackground.setImageBitmap(bitmap)
                sideNavigationBackground.isVisible = true
            }
            applySideNavigationSurface()
        }
    }

    private fun updateSideGoalHeader() {
        lifecycleScope.launch {
            val goalConfig = ReadRecordWidgetStore.loadGoalConfig()
            val todayTime = withContext(IO) {
                appDb.readRecordDailyDao.get(java.time.LocalDate.now().toString())?.readTime ?: 0L
            }
            val todayText = formatSideReadDuration(todayTime)
            binding.sideGoalAvatar.loadReadRecordAvatar(goalConfig.avatar)
            binding.sideGoalUserName.text = goalConfig.userName?.takeIf { it.isNotBlank() }
                ?: getString(R.string.read_record_goal_card)
            binding.sideGoalToday.text = getString(R.string.read_record_goal_today, todayText)
            binding.sideGoalUserName.applyUiTitleTypeface(this@MainActivity)
            binding.sideGoalToday.typeface = this@MainActivity.uiTypeface()
        }
    }

    private fun formatSideReadDuration(duration: Long): String {
        val totalMinutes = (duration / DateUtils.MINUTE_IN_MILLIS).toInt()
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> {
                "${getString(R.string.duration_hour, hours)} ${getString(R.string.duration_minute, minutes)}"
            }

            hours > 0 -> getString(R.string.duration_hour, hours)
            else -> getString(R.string.duration_minute, minutes)
        }
    }

    private fun animateSideNavigationScrim(show: Boolean) = binding.run {
        sideNavigationScrim.animate().cancel()
        if (show) {
            sideNavigationScrim.alpha = 0f
            sideNavigationScrim.isVisible = true
            sideNavigationScrim.animate()
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(bottomGlassPulseInterpolator)
                .start()
        } else {
            sideNavigationScrim.animate()
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(bottomGlassPulseInterpolator)
                .withEndAction {
                    if (!sideNavigationOpen) {
                        sideNavigationScrim.isVisible = false
                    }
                }
                .start()
        }
    }

    private fun openSideNavigation(gravity: String) {
        if (!isSidebarMode()) return
        if (sideNavigationOpen) return
        sideNavigationGravity = gravity.takeIf { it == "end" } ?: "start"
        sideNavigationLockedGravity = sideNavigationGravity
        binding.sideNavigationPanel.background = createSideNavigationPanelDrawable()
        binding.sideNavigationPanel.animate().cancel()
        updateSideNavigationPanelWidth()
        applySideNavigationEdge(sideNavigationGravity)
        sideNavigationOpen = false
        binding.sideNavigationPanel.isVisible = true
        binding.sideNavigationPanel.doOnLayout {
            applySideNavigationEdge(sideNavigationGravity)
            binding.sideNavigationPanel.translationX = sideNavigationClosedOffset().toFloat()
            sideNavigationOpen = true
            placeSideNavigation(animate = true)
        }
    }

    private fun closeSideNavigation() {
        if (!sideNavigationOpen) return
        sideNavigationOpen = false
        placeSideNavigation(animate = true)
        sideNavigationLockedGravity = null
    }

    private fun setupLiquidGlass() {
        binding.run {
            val standardMode = isStandardBottomMode()
            val bottomPillRadius = measuredPillRadius(bottomNavigationGlass, bottomBarCornerRadius)
            val indicatorPillRadius = measuredPillRadius(
                bottomNavigationIndicatorContainer,
                bottomIndicatorCornerRadius
            )
            if (AppConfig.isEInkMode) {
                bottomNavigationGlassView.visibility = android.view.View.GONE
                bottomNavigationIndicatorContainer.visibility = android.view.View.GONE
                bottomNavigationIndicatorGlassView.visibility = android.view.View.GONE
                bottomNavigationShellOverlay.visibility = android.view.View.VISIBLE
                bottomNavigationShellOverlay.background = if (standardMode) {
                    createStandardBottomShellDrawable()
                } else {
                    createEInkBottomShellDrawable(
                        cornerRadius = bottomPillRadius,
                        oval = false
                    )
                }
                bottomNavigationView.setBackgroundColor(Color.TRANSPARENT)
                syncSearchButtonTint()
                return
            }
            // 4.24「减弱视觉效果」：底栏玻璃一并退化为实色（与 AppGlassBlurSpec 同一降级口径，
            // 否则开关只影响 Compose chrome、底栏仍晃眼，用户会认为开关没生效）
            val effectMode = if (AppConfig.reduceVisualEffects) "solid" else AppConfig.bottomBarEffectMode
            if (standardMode) {
                bottomNavigationGlassView.visibility = android.view.View.GONE
                bottomNavigationIndicatorGlassView.visibility = android.view.View.GONE
                bottomNavigationShellOverlay.isVisible = true
                bottomNavigationIndicatorContainer.isVisible = true
                bottomNavigationIndicatorContainer.alpha = 1f
                bottomNavigationIndicatorContainer.scaleX = 1f
                bottomNavigationIndicatorContainer.scaleY = 1f
                bottomNavigationShellOverlay.background = createStandardBottomShellDrawable()
                renderStandardBottomWallpaper()
                bottomNavigationView.setBackgroundColor(Color.TRANSPARENT)
                syncSearchButtonTint()
                bottomNavigationIndicatorOverlay.background =
                    createSolidBottomIndicatorDrawable(indicatorPillRadius)
                updateBottomNavigationIndicator(animate = false)
                return
            }
            bottomNavigationWallpaper.isVisible = false
            if (effectMode == "solid") {
                bottomNavigationGlassView.visibility = android.view.View.GONE
                bottomNavigationIndicatorGlassView.visibility = android.view.View.GONE
                bottomNavigationShellOverlay.isVisible = true
                bottomNavigationIndicatorContainer.isVisible = true
                bottomNavigationIndicatorContainer.alpha = 1f
                bottomNavigationIndicatorContainer.scaleX = 1f
                bottomNavigationIndicatorContainer.scaleY = 1f
                bottomNavigationShellOverlay.background = createSolidBottomShellDrawable(
                    cornerRadius = bottomPillRadius,
                    oval = false
                )
                bottomNavigationView.setBackgroundColor(Color.TRANSPARENT)
                syncSearchButtonTint()
                bottomNavigationIndicatorOverlay.background =
                    createSolidBottomIndicatorDrawable(indicatorPillRadius)
                updateBottomNavigationIndicator(animate = false)
                return
            }
            bottomNavigationIndicatorContainer.isVisible = true
            bottomNavigationIndicatorContainer.alpha = 0f
            bottomNavigationIndicatorContainer.scaleX = 0.82f
            bottomNavigationIndicatorContainer.scaleY = 0.82f
            bottomNavigationShellOverlay.isVisible = true
            bottomNavigationView.setBackgroundColor(Color.TRANSPARENT)
            syncSearchButtonTint()
            bottomNavigationGlassView.visibility = android.view.View.VISIBLE
            bottomNavigationIndicatorGlassView.visibility = android.view.View.VISIBLE
            val glassLevel = when (effectMode) {
                "frosted" -> bottomBarOpacityLevel(AppConfig.frostedGlassLevel)
                else -> bottomBarOpacityLevel(AppConfig.liquidGlassLevel)
            }
            val frostedMode = effectMode == "frosted"
            val blurRadius = if (frostedMode) {
                (12f + glassLevel * 18f).dpToPx()
            } else {
                (8f + glassLevel * 10f).dpToPx()
            }
            val tintAlpha = if (frostedMode) {
                0.05f + glassLevel * 0.10f
            } else {
                0.02f + glassLevel * 0.05f
            }
            val dispersion = if (frostedMode) {
                (0.10f + glassLevel * 0.12f).coerceAtMost(0.28f)
            } else {
                (0.20f + glassLevel * 0.24f).coerceAtMost(0.48f)
            }
            val refractionHeight = if (frostedMode) {
                (14f + glassLevel * 8f).dpToPx()
            } else {
                (22f + glassLevel * 12f).dpToPx()
            }
            val refractionOffset = if (frostedMode) {
                (26f + glassLevel * 16f).dpToPx()
            } else {
                (42f + glassLevel * 24f).dpToPx()
            }
            bottomNavigationShellOverlay.background = createLiquidGlassShellDrawable(
                glassLevel = glassLevel,
                cornerRadius = bottomPillRadius,
                oval = false,
                selected = false
            )
            bottomNavigationIndicatorOverlay.background = createLiquidGlassShellDrawable(
                glassLevel = glassLevel,
                cornerRadius = indicatorPillRadius,
                oval = false,
                selected = true
            )
            if (!liquidGlassReady || !contentContainer.isLaidOut || !bottomControls.isLaidOut) {
                contentContainer.doOnPreDraw {
                    liquidGlassReady = true
                    scheduleLiquidGlassSetup(delayMillis = 32L)
                }
                return
            }
            setupLiquidGlassView(
                liquidGlassView = bottomNavigationGlassView,
                cornerRadius = bottomPillRadius,
                refractionHeight = refractionHeight,
                refractionOffset = refractionOffset,
                blurRadius = blurRadius,
                dispersion = dispersion,
                tintAlpha = tintAlpha,
                elasticEnabled = true,
                touchEffectEnabled = true,
                pixelSafePill = true
            )
            setupLiquidGlassView(
                liquidGlassView = bottomNavigationIndicatorGlassView,
                cornerRadius = indicatorPillRadius,
                refractionHeight = (refractionHeight * 0.9f).coerceAtLeast(16f.dpToPx()),
                refractionOffset = (refractionOffset * 0.72f).coerceAtLeast(46f.dpToPx()),
                blurRadius = (blurRadius * 0.78f).coerceAtLeast(5f.dpToPx()),
                dispersion = (dispersion + 0.08f).coerceAtMost(1f),
                tintAlpha = (tintAlpha + 0.05f).coerceAtMost(0.28f),
                elasticEnabled = true,
                touchEffectEnabled = true,
                pixelSafePill = false
            )
        }
    }

    private fun refreshAppearanceKit() = binding.root.run {
        removeCallbacks(appearanceRefreshRunnable)
        post(appearanceRefreshRunnable)
    }

    private fun refreshAppearanceKitNow() = binding.run {
        bottomNavigationConfigSignature = ""
        NavigationBarIconConfig.applyCurrentBottomConfig(AppConfig.isNightTheme)
        bottomNavigationView.menu.clear()
        bottomNavigationView.inflateMenu(R.menu.main_bnv)
        applyBottomNavigationIcons()
        onUpBooksBadgeView = null
        upBottomMenu()
        refreshMainThemeBackground(force = true, scheduleWarmup = false)
        applyBottomLayoutMode()
        refreshMainTopBars(root)
        updateAiFloatingBall()
        scheduleLiquidGlassWarmup()
        bottomNavigationView.doOnLayout {
            updateBottomNavigationIndicator(animate = false)
        }
    }

    private fun syncAiFloatingBallIcon(ball: View) {
        val imageView = (ball as? ViewGroup)?.getChildAt(0) as? ImageView ?: return
        val hasCustomSearchIcon = NavigationBarIconConfig.hasCurrentSingleIcon(NavigationBarIconConfig.EXTRA_SEARCH)
        imageView.setImageDrawable(searchSingleDrawable())
        imageView.imageTintList = if (hasCustomSearchIcon) {
            null
        } else {
            binding.bottomNavigationView.createThemeColorStateList()
        }
    }

    private fun measuredPillRadius(view: View, fallback: Float): Float {
        val width = view.width.takeIf { it > 0 } ?: return fallback
        val height = view.height.takeIf { it > 0 } ?: return fallback
        return min(width, height) / 2f
    }

    private fun applyBottomNavigationIcons() = binding.run {
        val hasCustom = NavigationBarIconConfig.applyTo(
            bottomNavigationView.menu,
            this@MainActivity,
            AppConfig.isNightTheme
        )
        if (hasCustom) {
            bottomNavigationView.itemIconTintList = null
        } else {
            bottomNavigationView.restoreThemeIconTint()
        }
        // 菜单重建后重放指示器策略：M3 指示器必须保持关闭（选中胶囊只由主壳那一套绘制，
        // 否则「M3 常驻胶囊 + 主壳闪现胶囊」两套时序叠在一起 —— 用户实拍反馈"特别丑"）
        bottomNavigationView.applyIndicatorPolicy()
        updateSideNavigationItems()
        syncSearchButtonTint()
    }

    private fun syncSearchButtonTint() = binding.run {
        val hasCustomSearchIcon = NavigationBarIconConfig.hasCurrentSingleIcon(NavigationBarIconConfig.EXTRA_SEARCH)
        val drawable = searchSingleDrawable()
        // 底栏悬浮搜索按钮已删除 ⇒ 只同步侧边导航搜索行与 AI 悬浮球图标
        sideSearchButton.setImageDrawable(drawable.copyForImageView())
        val tint = if (hasCustomSearchIcon) null else bottomNavigationView.createThemeColorStateList()
        sideSearchButton.imageTintList = tint
        aiFloatingBall?.let(::syncAiFloatingBallIcon)
    }

    private fun searchSingleDrawable(): Drawable? {
        return NavigationBarIconConfig.currentSingleDrawable(this, NavigationBarIconConfig.EXTRA_SEARCH)
            ?: ContextCompat.getDrawable(this, R.drawable.ic_search)
    }

    private fun Drawable?.copyForImageView(): Drawable? {
        return this?.constantState?.newDrawable()?.mutate() ?: this?.mutate()
    }

    private fun createSolidBottomShellDrawable(cornerRadius: Float, oval: Boolean): GradientDrawable {
        val config = NavigationBarIconConfig.currentEntry(AppConfig.isNightTheme).config
        val baseColor = bottomBackground
        val alpha = standardBottomBarOpacityLevel(config.opacity)
        return GradientDrawable().apply {
            shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!oval) {
                this.cornerRadius = cornerRadius
            }
            setColor(AppColorUtils.withAlpha(baseColor, alpha))
            bottomBarBorderColor(config)?.let { setStroke(1.dpToPx(), it) }
        }
    }

    private fun createStandardBottomShellDrawable(): Drawable {
        val config = NavigationBarIconConfig.currentEntry(AppConfig.isNightTheme).config
        val baseColor = bottomBackground
        val alpha = standardBottomBarOpacityLevel(config.opacity)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 0f
            setColor(AppColorUtils.withAlpha(baseColor, alpha))
            bottomBarBorderColor(config)?.let { setStroke(1.dpToPx(), it) }
        }
    }

    private fun renderStandardBottomWallpaper() = binding.run {
        val config = NavigationBarIconConfig.currentEntry(AppConfig.isNightTheme).config
        val alpha = standardBottomBarOpacityLevel(config.opacity)
        val wallpaper = NavigationBarIconConfig.currentBottomWallpaperPath(AppConfig.isNightTheme)
            ?.let(::File)
            ?.takeIf { it.isFile && it.canRead() }
        bottomNavigationWallpaper.isVisible = wallpaper != null
        bottomNavigationWallpaper.setContent {
            // G-37：宿主入口顶层须带应用主题作用域（壁纸层不消费色板，此处为口径统一，零观感变化）
            LegadoTheme {
                ComposeThemeImageLayer(
                    state = ComposeThemeImageState(
                        file = wallpaper,
                        animated = wallpaper?.extension.equals("gif", ignoreCase = true),
                        alpha = alpha,
                        fallbackColor = Color.TRANSPARENT
                    )
                )
            }
        }
    }

    private fun bottomBarOpacityLevel(value: Int): Float {
        return (value.coerceIn(0, 100) / 200f).coerceIn(0f, 0.5f)
    }

    private fun standardBottomBarOpacityLevel(value: Int): Float {
        return (value.coerceIn(0, 100) / 100f).coerceIn(0f, 1f)
    }

    private fun createEInkBottomShellDrawable(cornerRadius: Float, oval: Boolean): GradientDrawable {
        val baseColor = bottomBackground
        return GradientDrawable().apply {
            shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!oval) {
                this.cornerRadius = cornerRadius
            }
            setColor(baseColor)
            setStroke(1.dpToPx(), AppColorUtils.withAlpha(Color.BLACK, 0.42f))
        }
    }

    private fun createSolidBottomIndicatorDrawable(cornerRadius: Float = bottomIndicatorCornerRadius): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            this.cornerRadius = cornerRadius
            setColor(primaryColor)
        }
    }

    private fun createSideNavigationScrimDrawable(): GradientDrawable {
        return GradientDrawable().apply {
            setColor(AppColorUtils.withAlpha(Color.BLACK, 0.42f))
        }
    }

    private fun createSideNavigationHeaderDrawable(): GradientDrawable {
        val baseColor = bottomBackground
        val isLight = AppColorUtils.isColorLight(baseColor)
        val surface = if (binding.sideNavigationBackground.isVisible) {
            AppColorUtils.withAlpha(
                if (AppConfig.isNightTheme) Color.BLACK else Color.WHITE,
                if (AppConfig.isNightTheme) 0.20f else 0.42f
            )
        } else {
            AppColorUtils.blendColors(
                baseColor,
                if (isLight) Color.WHITE else Color.BLACK,
                if (isLight) 0.34f else 0.16f
            )
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiCorner.panelRadius(this@MainActivity)
            setColor(surface)
            setStroke(
                1.dpToPx(),
                AppColorUtils.withAlpha(
                    if (isLight) Color.BLACK else Color.WHITE,
                    if (binding.sideNavigationBackground.isVisible) 0.06f else 0.10f
                )
            )
        }
    }

    private fun createSideNavigationSearchDrawable(): GradientDrawable {
        val searchSurfaceColor = if (AppConfig.isNightTheme) {
            AppColorUtils.withAlpha(Color.rgb(52, 52, 56), 0.42f)
        } else {
            AppColorUtils.withAlpha(Color.rgb(120, 120, 128), 0.22f)
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = UiCorner.searchRadius(18f)
            setColor(searchSurfaceColor)
            setStroke(0, Color.TRANSPARENT)
        }
    }

    private fun createSideNavigationPanelDrawable(): GradientDrawable {
        val baseColor = bottomBackground
        val hasWallpaper = binding.sideNavigationBackground.isVisible
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 0f
            setColor(if (hasWallpaper) Color.TRANSPARENT else baseColor)
            if (hasWallpaper) {
                setStroke(0, Color.TRANSPARENT)
            } else {
                setStroke(
                    1.dpToPx(),
                    AppColorUtils.withAlpha(
                        if (AppColorUtils.isColorLight(baseColor)) Color.BLACK else Color.WHITE,
                        0.12f
                    )
                )
            }
        }
    }

    private fun createSideNavigationRowDrawable(selected: Boolean): Drawable {
        val baseColor = bottomBackground
        val isLight = AppColorUtils.isColorLight(baseColor)
        val fill = if (selected) {
            if (binding.sideNavigationBackground.isVisible) {
                AppColorUtils.withAlpha(
                    if (AppConfig.isNightTheme) Color.BLACK else Color.WHITE,
                    if (AppConfig.isNightTheme) 0.18f else 0.34f
                )
            } else {
                if (AppConfig.isNightTheme) {
                    AppColorUtils.withAlpha(Color.rgb(52, 52, 56), 0.46f)
                } else {
                    AppColorUtils.withAlpha(Color.rgb(120, 120, 128), 0.20f)
                }
            }
        } else {
            Color.TRANSPARENT
        }
        return InsetDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiCorner.actionRadius(this@MainActivity)
                setColor(fill)
                setStroke(0, Color.TRANSPARENT)
            },
            4.dpToPx(),
            5.dpToPx(),
            4.dpToPx(),
            5.dpToPx()
        )
    }

    private fun createSideNavigationGroupDrawable(selected: Boolean): Drawable {
        val fill = if (selected) {
            if (AppConfig.isNightTheme) {
                AppColorUtils.withAlpha(Color.rgb(52, 52, 56), 0.42f)
            } else {
                AppColorUtils.withAlpha(Color.rgb(120, 120, 128), 0.18f)
            }
        } else {
            Color.TRANSPARENT
        }
        return InsetDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiCorner.actionRadius(this@MainActivity)
                setColor(fill)
                setStroke(0, Color.TRANSPARENT)
            },
            12.dpToPx(),
            0,
            12.dpToPx(),
            0
        )
    }

    private fun createLiquidGlassShellDrawable(
        glassLevel: Float,
        cornerRadius: Float,
        oval: Boolean,
        selected: Boolean
    ): GradientDrawable {
        val baseColor = bottomBackground
        val isLight = AppColorUtils.isColorLight(baseColor)
        val surfaceColor = if (isLight) Color.WHITE else Color.rgb(22, 24, 28)
        val fallbackBoost = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) 0.08f else 0f
        val startAlpha = (0.18f + glassLevel * 0.16f + fallbackBoost).coerceIn(0f, 0.44f)
        val centerAlpha = (0.10f + glassLevel * 0.12f + fallbackBoost * 0.65f).coerceIn(0f, 0.32f)
        val endAlpha = (0.08f + glassLevel * 0.10f + fallbackBoost * 0.45f).coerceIn(0f, 0.26f)
        val selectedBoost = if (selected) 0.05f else 0f
        val strokeAlpha = (0.18f + glassLevel * 0.16f + selectedBoost).coerceIn(0f, 0.42f)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                AppColorUtils.withAlpha(surfaceColor, startAlpha + selectedBoost),
                AppColorUtils.withAlpha(surfaceColor, centerAlpha + selectedBoost),
                AppColorUtils.withAlpha(surfaceColor, endAlpha + selectedBoost)
            )
        ).apply {
            shape = if (oval) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!oval) {
                setCornerRadius(cornerRadius)
            }
            setStroke(
                1.dpToPx(),
                bottomBarBorderColor() ?: AppColorUtils.withAlpha(surfaceColor, strokeAlpha)
            )
        }
    }

    private fun bottomBarBorderColor(
        config: NavigationBarIconConfig.Config = NavigationBarIconConfig.currentEntry(AppConfig.isNightTheme).config
    ): Int? {
        val color = config.borderColor ?: return null
        return AppColorUtils.withAlpha(color, config.borderAlpha.coerceIn(0, 100) / 100f)
    }

    private fun setupLiquidGlassView(
        liquidGlassView: StableLiquidGlassView,
        cornerRadius: Float,
        refractionHeight: Float,
        refractionOffset: Float,
        blurRadius: Float,
        dispersion: Float,
        tintAlpha: Float,
        elasticEnabled: Boolean,
        touchEffectEnabled: Boolean,
        pixelSafePill: Boolean = false,
    ) {
        liquidGlassView.bind(binding.contentContainer)
        liquidGlassView.setCornerRadius(cornerRadius)
        liquidGlassView.setRefractionHeight(refractionHeight)
        liquidGlassView.setRefractionOffset(refractionOffset)
        liquidGlassView.setDispersion(dispersion)
        liquidGlassView.setBlurRadius(blurRadius)
        liquidGlassView.setTintAlpha(tintAlpha)
        liquidGlassView.setTintColorRed(1f)
        liquidGlassView.setTintColorGreen(1f)
        liquidGlassView.setTintColorBlue(1f)
        liquidGlassView.setDraggableEnabled(false)
        liquidGlassView.setElasticEnabled(elasticEnabled)
        liquidGlassView.setTouchEffectEnabled(touchEffectEnabled)
        liquidGlassView.setPixelSafePillEnabled(pixelSafePill)
        liquidGlassView.isClickable = false
        liquidGlassView.isFocusable = false
        liquidGlassView.invalidate()
    }

    private fun updateBottomNavigationIndicator(animate: Boolean) {
        if (isSidebarMode()) return
        if (AppConfig.isEInkMode) return
        val menuView = binding.bottomNavigationView.getChildAt(0) as? ViewGroup ?: return
        val itemView = findBottomNavigationItemView(menuView, getBottomNavigationItemId(pagePosition))
            ?: return
        val indicator = binding.bottomNavigationIndicatorContainer
        val standardMode = isStandardBottomMode()
        val targetWidth = if (standardMode) {
            bottomIndicatorWidth
        } else {
            minOf(
                bottomIndicatorWidth,
                (itemView.width - 16.dpToPx()).coerceAtLeast(42.dpToPx())
            )
        }
        val targetHeight = if (standardMode) {
            resources.getDimensionPixelSize(R.dimen.main_bottom_indicator_height)
        } else {
            resources.getDimensionPixelSize(R.dimen.main_bottom_indicator_height)
        }
        indicator.layoutParams = indicator.layoutParams.apply {
            width = targetWidth
            height = targetHeight
        }
        val baseX = binding.bottomNavigationView.x + menuView.x + itemView.x
        val targetX = baseX + (itemView.width - targetWidth) / 2f
        val targetY = if (standardMode) {
            binding.bottomNavigationView.y + menuView.y + itemView.y + (itemView.height - targetHeight) / 2f
        } else {
            (binding.bottomNavigationGlass.height - targetHeight).coerceAtLeast(0) / 2f
        }
        indicator.y = targetY
        if (!animate || !indicator.isLaidOut) {
            indicator.x = targetX
            playBottomNavigationIndicatorAnimation(animate = false)
            return
        }
        val startX = indicator.x
        bottomIndicatorAnimator.cancel()
        bottomIndicatorAnimator.removeAllUpdateListeners()
        bottomIndicatorAnimator.setFloatValues(startX, targetX)
        bottomIndicatorAnimator.addUpdateListener { animator ->
            indicator.x = animator.animatedValue as Float
        }
        bottomIndicatorAnimator.start()
        playBottomNavigationIndicatorAnimation(animate = true)
    }

    private fun playBottomNavigationIndicatorAnimation(animate: Boolean) {
        if (isSidebarMode()) return
        if (AppConfig.isEInkMode) return
        val indicator = binding.bottomNavigationIndicatorContainer
        indicator.removeCallbacks(hideBottomIndicatorRunnable)
        indicator.animate().cancel()
        indicator.isVisible = true
        if (!animate) {
            indicator.alpha = 1f
            indicator.scaleX = 1f
            indicator.scaleY = 1f
        } else {
            indicator.alpha = 0.94f
            indicator.scaleX = 0.90f
            indicator.scaleY = 1.08f
            indicator.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(280L)
                .setInterpolator(OvershootInterpolator(0.78f))
                .start()
            binding.bottomNavigationGlass.animate()
                .scaleX(1.01f)
                .scaleY(1.02f)
                .setDuration(120L)
                .withEndAction {
                    binding.bottomNavigationGlass.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(bottomGlassPulseInterpolator)
                        .start()
                }
                .start()
        }
        indicator.postDelayed(hideBottomIndicatorRunnable, 780L)
    }

    private fun findBottomNavigationItemView(menuView: ViewGroup, itemId: Int): View? {
        for (index in 0 until menuView.childCount) {
            val child = menuView.getChildAt(index)
            if (child.id == itemId && child.visibility == View.VISIBLE) {
                return child
            }
        }
        var visibleIndex = 0
        for (index in 0 until menuView.childCount) {
            val child = menuView.getChildAt(index)
            if (child.visibility == View.VISIBLE) {
                if (visibleIndex == pagePosition) return child
                visibleIndex++
            }
        }
        return null
    }

    private fun getBottomNavigationItemId(position: Int): Int {
        return when (realPositions[position]) {
            idBookshelf -> R.id.menu_bookshelf
            idExplore -> R.id.menu_discovery
            idRss -> if (isDiscoveryRssMerged()) {
                R.id.menu_discovery
            } else {
                R.id.menu_rss
            }
            else -> R.id.menu_my_config
        }
    }

    private fun resolveDiscoveryNavTarget(): Int {
        val showDiscovery = MainBottomNavConfig.isVisible(MainBottomNavConfig.KEY_DISCOVERY)
        val showRss = MainBottomNavConfig.isVisible(MainBottomNavConfig.KEY_RSS)
        if (!isDiscoveryRssMerged()) {
            return when {
                showDiscovery -> idExplore
                showRss -> idRss
                else -> idExplore
            }
        }
        return if (AppConfig.mergedDiscoveryRssTarget == "rss") idRss else idExplore
    }

    private fun toggleMergedDiscoveryNavTarget() {
        if (!isDiscoveryRssMerged()) return
        AppConfig.mergedDiscoveryRssTarget =
            if (resolveDiscoveryNavTarget() == idRss) "explore" else "rss"
        upBottomMenu()
        val targetPosition = realPositions.take(bottomMenuCount).indexOf(resolveDiscoveryNavTarget())
        if (targetPosition >= 0) {
            binding.viewPagerMain.setCurrentItem(targetPosition, true)
        }
    }

    private fun bindMergedDiscoveryLongClick() {
        val menuView = binding.bottomNavigationView.getChildAt(0) as? ViewGroup ?: return
        val itemView = findBottomNavigationItemView(menuView, R.id.menu_discovery) ?: return
        if (mergedDiscoveryLongClickView === itemView) return
        mergedDiscoveryLongClickView?.setOnLongClickListener(null)
        itemView.setOnLongClickListener {
            if (isDiscoveryRssMerged()) {
                toggleMergedDiscoveryNavTarget()
                true
            } else {
                false
            }
        }
        mergedDiscoveryLongClickView = itemView
    }

    private fun isDiscoveryRssMerged(): Boolean {
        return false
    }

    /**
     * 用户隐私与协议
     */
    private suspend fun privacyPolicy(): Boolean = suspendCancellableCoroutine sc@{ block ->
        if (LocalConfig.privacyPolicyOk) {
            block.resume(true)
            return@sc
        }
        val privacyPolicy = String(assets.open("privacyPolicy.md").readBytes())
        showComposeConfirmDialog(
            title = getString(R.string.privacy_policy),
            message = privacyPolicy,
            positiveText = getString(R.string.agree),
            negativeText = getString(R.string.refuse),
            onPositive = {
                LocalConfig.privacyPolicyOk = true
                block.resume(true)
            },
            onNegative = {
                finish()
                block.resume(false)
            }
        )
    }

    /**
     * 版本更新日志
     */
    private suspend fun upVersion() = suspendCancellableCoroutine sc@{ block ->
        if (LocalConfig.versionCode == appInfo.versionCode) {
            if (AppConfig.autoUpdateVariant) {
                if (LocalConfig.lastCheckUpdate + 24.hours.inWholeMilliseconds < System.currentTimeMillis()) {
                    AppUpdate.preferredUpdate.check(lifecycleScope)
                        .onSuccess {
                            showDialogFragment(
                                UpdateDialog(it)
                            )
                        }.onError {
                            if (!AppUpdate.isLatestVersionError(it)) {
                                showDialogFragment(
                                    TextDialog(
                                        getString(R.string.check_update),
                                        it.localizedMessage ?: getString(R.string.check_update),
                                        TextDialog.Mode.TEXT
                                    )
                                )
                            }
                        }
                    LocalConfig.lastCheckUpdate = System.currentTimeMillis()
                }
            }
            block.resume(null)
            return@sc
        }
        // unify-changelog-and-release：先取「上一版本名」（此刻 LocalConfig.versionCode 仍是旧值），
        // 再写回当前版本号与版本名，供下次升级时确定区间起点。
        val preVersionName = LocalConfig.appVersionName
        LocalConfig.versionCode = appInfo.versionCode
        LocalConfig.appVersionName = appInfo.versionName
        if (LocalConfig.isFirstOpenApp) {
            val help = String(assets.open("web/help/md/appHelp.md").readBytes())
            val dialog = TextDialog(getString(R.string.help), help, TextDialog.Mode.MD)
            dialog.setOnDismissListener {
                block.resume(null)
            }
            showDialogFragment(dialog)
        } else if (!BuildConfig.BUILD_DEBUG) {
            // 按「上一版本 → 当前版本」区间展示（去日期 + 按分节合并），
            // 不再整份展示 updateLog.md 全量历史；无可展示内容则不弹窗。
            val log = String(assets.open("updateLog.md").readBytes())
            val digest = UpdateLogDigest.digest(log, preVersionName, appInfo.versionName)
            if (digest == null) {
                block.resume(null)
            } else {
                val dialog = TextDialog(getString(R.string.update_log), digest, TextDialog.Mode.MD)
                dialog.setOnDismissListener {
                    block.resume(null)
                }
                showDialogFragment(dialog)
            }
        } else {
            block.resume(null)
        }
    }

    /**
     * 设置本地密码（ui-theme-governance-polish P7）：旧 View alert 输入弹框
     * 迁移至托管 Compose 弹框（AppDialogFrame 体系），行为语义等价：
     * 确定→密码落盘；取消→password 置空；任意关闭→协程恢复继续备份流程
     */
    private suspend fun setLocalPassword() = suspendCancellableCoroutine sc@{ block ->
        if (LocalConfig.password != null) {
            block.resume(null)
            return@sc
        }
        showComposeTextInputDialog(
            title = getString(R.string.set_local_password),
            hint = "password",
            message = getString(R.string.set_local_password_summary),
            onPositive = { LocalConfig.password = it },
            onNegative = { LocalConfig.password = "" },
            onDismissed = { block.resume(null) }
        )
    }

    private fun notifyAppCrash() {
        // crash-hardening AD-06：Java 崩溃（LocalConfig.appCrash）之外，native 崩溃/ANR 由
        // ExitInfoRecorder 冷启动转存后置位；两者任一成立都要回灌并提示，否则"上次怎么死的"用户无从得知。
        val nativeCrash = io.legado.app.help.crash.ExitInfoRecorder.consumeRecentCrashOnStartup()
        if (LocalConfig.appCrash || nativeCrash) {
            LocalConfig.appCrash = false
            // sniff-regression-rss-image-crash: 崩溃栈取证回灌——崩溃文件（cache/crash/crash-*.log）
            // 常不在用户导出的日志包内（logs.zip 只有 logcat + logs/appLog），启动时把最近崩溃栈
            // 回灌进本次 appLog，保证任意日志导出流程都能携带完整崩溃栈（分块绕开 AppLog 2000 字符截断）
            kotlin.runCatching {
                CrashHandler.readLatestCrashLog()?.let { crashLog ->
                    val chunkSize = 1800
                    var index = 1
                    var start = 0
                    while (start < crashLog.length) {
                        val end = minOf(start + chunkSize, crashLog.length)
                        AppLog.putDebugWithTag(
                            AppLog.TAG_CRASH_REPORT,
                            "上次会话崩溃栈回灌($index)：\n${crashLog.substring(start, end)}"
                        )
                        start = end
                        index++
                    }
                }
            }
            // ui-batch-fix-0905: 崩溃确认弹框必须仅在真实崩溃后出现（修复回归：弹框曾被移出
            // appCrash 块导致 release 包每次主页创建/重建都误弹"检测到崩溃"）
            if (BuildConfig.BUILD_DEBUG) {
                return
            }
            showComposeConfirmDialog(
                title = getString(R.string.draw),
                message = "检测到阅读发生了崩溃，是否打开崩溃日志以便报告问题？",
                positiveText = getString(R.string.yes),
                negativeText = getString(R.string.no),
                onPositive = {
                    showDialogFragment<CrashLogsDialog>()
                }
            )
        }
    }

    /**
     * 备份同步
     */
    private fun backupSync() {
        if (!AppConfig.autoCheckNewBackup) {
            return
        }
        lifecycleScope.launch {
            val lastBackupFile =
                withContext(IO) { AppCloudStorage.lastBackup().getOrNull() } ?: return@launch
            if (lastBackupFile.lastModify - LocalConfig.lastBackup > DateUtils.MINUTE_IN_MILLIS) {
                LocalConfig.lastBackup = lastBackupFile.lastModify
                showComposeConfirmDialog(
                    title = getString(R.string.restore),
                    message = getString(R.string.webdav_after_local_restore_confirm),
                    positiveText = getString(R.string.ok),
                    negativeText = getString(R.string.cancel),
                    onPositive = { viewModel.restoreWebDav(lastBackupFile.displayName) }
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (AppConfig.autoRefreshBook) {
            outState.putBoolean("isAutoRefreshedBook", true)
        }
    }

    override fun onDestroy() {
        LiquidGlassSampleRegistry.clear()
        aiFloatingBall?.removeCallbacks(aiFloatingBallAttachRunnable)
        binding.root.removeCallbacks(appearanceRefreshRunnable)
        clearLiquidGlassCallbacks()
        resetLiquidGlassBindingState()
        clearSideNavigationBackground()
        super.onDestroy()
        Coroutine.async {
            BookHelp.clearInvalidCache()
        }
        Backup.autoBack(this)
    }

    /**
     * 如果重启太快fragment不会重建,这里更新一下书架的排序
     */
    override fun recreate() {
        (fragmentMap[getFragmentId(bookshelfPosition())] as? BaseBookshelfFragment)?.run {
            upSort()
        }
        super.recreate()
    }

    override fun observeLiveBus() {
        viewModel.onUpBooksLiveData.observe(this) {
            if (onUpBooksBadgeView == null) {
                onUpBooksBadgeView = binding.bottomNavigationView.addBadgeView(bookshelfPosition())
            }
            onUpBooksBadgeView!!.setBadgeCount(it)
        }
        // T8①（theme-arch-gap）：RECREATE 统一由基类订阅驱动 recreate，
        // 删自订阅消除双 observer 双 recreate；背景刷新由 recreate 后
        // onCreate/onResume 链内 refreshMainThemeBackground 覆盖，行为等价
        observeEvent<Boolean>(EventBus.NAVIGATION_BAR_CHANGED) {
            if (it == AppConfig.isNightTheme) {
                refreshAppearanceKit()
            }
        }
        observeEvent<Boolean>(EventBus.TOP_BAR_CHANGED) {
            if (it == AppConfig.isNightTheme) {
                refreshAppearanceKit()
            }
        }
        observeEvent<Boolean>(EventBus.MAIN_APPEARANCE_KIT_CHANGED) {
            refreshAppearanceKit()
        }
        observeEvent<Boolean>(EventBus.NOTIFY_MAIN) {
            refreshAppearanceKit()
            if (it) {
                binding.root.post {
                    pagePosition = resolveHomePagePosition().coerceIn(0, bottomMenuCount - 1)
                    binding.viewPagerMain.setCurrentItem(pagePosition, false)
                }
            }
        }
        observeEvent<String>(PreferKey.threadCount) {
            viewModel.upPool()
        }
    }

    private fun upBottomMenu() {
        val visibleItems = MainBottomNavConfig.visibleItems()
        val mergedDiscovery = isDiscoveryRssMerged()
        rebuildBottomNavigationMenu(binding.bottomNavigationView.menu, visibleItems, mergedDiscovery)
        visibleItems.forEachIndexed { index, item ->
            MainBottomNavConfig.spec(item.key)?.let { spec ->
                realPositions[index] = spec.fragmentId
            }
        }
        bottomMenuCount = visibleItems.size
        pagePosition = pagePosition.coerceIn(0, bottomMenuCount - 1)
        adapter.notifyDataSetChanged()
        applyBottomNavigationIcons()
        applyMergedDiscoveryIcon()
        binding.bottomNavigationView.post {
            bindMergedDiscoveryLongClick()
            updateSideNavigationItems()
            updateBottomNavigationIndicator(animate = false)
        }
    }

    private fun rebuildBottomNavigationMenu(
        menu: Menu,
        visibleItems: List<MainBottomNavConfig.ItemState>,
        mergedDiscovery: Boolean
    ) {
        menu.clear()
        val addedKeys = hashSetOf<String>()
        visibleItems.forEachIndexed { index, item ->
            val itemKey = if (mergedDiscovery &&
                (item.key == MainBottomNavConfig.KEY_DISCOVERY || item.key == MainBottomNavConfig.KEY_RSS)
            ) {
                MainBottomNavConfig.KEY_DISCOVERY
            } else {
                item.key
            }
            if (!addedKeys.add(itemKey)) return@forEachIndexed
            val spec = MainBottomNavConfig.spec(itemKey) ?: return@forEachIndexed
            menu.add(0, spec.menuId, index, spec.titleRes).setIcon(spec.iconRes)
        }
        if (mergedDiscovery) {
            val item = menu.findItem(R.id.menu_discovery) ?: return
            if (resolveDiscoveryNavTarget() == idRss) {
                item.setIcon(R.drawable.ic_bottom_rss_feed)
                item.setTitle(R.string.rss)
            } else {
                item.setIcon(R.drawable.ic_bottom_explore)
                item.setTitle(R.string.discovery)
            }
        }
    }

    private fun applyMergedDiscoveryIcon() {
        binding.run {
        if (!isDiscoveryRssMerged()) return@run
        val key = if (resolveDiscoveryNavTarget() == idRss) "rss" else "discovery"
        NavigationBarIconConfig.currentMenuDrawable(this@MainActivity, key)?.let { icon ->
            bottomNavigationView.menu.findItem(R.id.menu_discovery)?.icon = icon
        }
        }
    }

    fun selectAdjacentMainPage(direction: Int): Boolean {
        val target = (binding.viewPagerMain.currentItem + direction)
            .coerceIn(0, bottomMenuCount - 1)
        if (target == binding.viewPagerMain.currentItem) return false
        binding.viewPagerMain.setCurrentItem(target, true)
        return true
    }

    private fun resolveHomePagePosition(): Int {
        val visiblePositions = realPositions.take(bottomMenuCount)
        val fallback = bookshelfPosition()
        val target = when (AppConfig.defaultHomePage) {
            "explore" -> visiblePositions.indexOf(idExplore).takeIf { it >= 0 }
                ?: visiblePositions.indexOf(resolveDiscoveryNavTarget()).takeIf { it >= 0 }
            "rss" -> visiblePositions.indexOf(idRss).takeIf { it >= 0 }
                ?: visiblePositions.indexOf(resolveDiscoveryNavTarget()).takeIf { it >= 0 }
            "my" -> visiblePositions.indexOf(idMy).takeIf { it >= 0 }
            else -> fallback
        }
        return target ?: fallback
    }

    private fun getFragmentId(position: Int): Int {
        val id = realPositions[position]
        if (id == idBookshelf) {
            return if (AppConfig.bookGroupStyle == 1) idBookshelf2 else idBookshelf1
        }
        return id
    }

    private inner class PageChangeCallback : ViewPager.SimpleOnPageChangeListener() {

        override fun onPageSelected(position: Int) {
            pagePosition = position
            binding.bottomNavigationView.menu.findItem(getBottomNavigationItemId(position))?.isChecked = true
            updateSideNavigationItems()
            updateBottomNavigationIndicator(animate = true)
            scheduleLiquidGlassWarmup()
            // 订阅 tab 被选中时强制幂等同步双形态（config-needs-restart-fix 真机兜底：
            // 全屏设置覆盖期非粘性事件丢失的多锚点防御，消费幂等）
            val fragmentId = realPositions.getOrNull(position) ?: getFragmentId(position)
            if (fragmentId == idRss) {
                (fragmentMap[idRss] as? RssFragment)?.syncRssModeIfChanged()
            }
        }

    }

    @Suppress("DEPRECATION")
    private inner class TabFragmentPageAdapter(fm: FragmentManager) :
        FragmentStatePagerAdapter(fm, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT) {

        private fun getId(position: Int): Int {
            return getFragmentId(position)
        }

        override fun getItemPosition(any: Any): Int {
            val position = (any as MainFragmentInterface).position
                ?: return POSITION_NONE
            val fragmentId = getId(position)
            if ((fragmentId == idBookshelf1 && any is BookshelfFragment1)
                || (fragmentId == idBookshelf2 && any is BookshelfFragment2)
                || (fragmentId == idExplore && any is ExploreFragment)
                || (fragmentId == idRss && any is RssFragment)
                || (fragmentId == idMy && any is MyFragment)
            ) {
                return POSITION_UNCHANGED
            }
            return POSITION_NONE
        }

        override fun getItem(position: Int): Fragment {
            return when (getId(position)) {
                idBookshelf1 -> BookshelfFragment1(position)
                idBookshelf2 -> BookshelfFragment2(position)
                idExplore -> ExploreFragment(position)
                idRss -> RssFragment(position)
                else -> MyFragment(position)
            }
        }

        override fun getCount(): Int {
            return bottomMenuCount
        }

        override fun instantiateItem(container: ViewGroup, position: Int): Any {
            StartupTrace.mark("main.frag.instantiate.pos$position.begin")
            var fragment = super.instantiateItem(container, position) as Fragment
            if (fragment.isCreated && getItemPosition(fragment) == POSITION_NONE) {
                destroyItem(container, position, fragment)
                fragment = super.instantiateItem(container, position) as Fragment
            }
            fragmentMap[getId(position)] = fragment
            StartupTrace.mark("main.frag.instantiate.pos$position.end")
            return fragment
        }

    }

    override fun openImportUi(type:Int, source: String) {
        when (type) {
            0 -> showDialogFragment(
                ImportBookSourceDialog(source)
            )
            1 -> showDialogFragment(
                ImportRssSourceDialog(source)
            )
            2 -> showDialogFragment(
                ImportReplaceRuleDialog(source)
            )
        }
    }

}

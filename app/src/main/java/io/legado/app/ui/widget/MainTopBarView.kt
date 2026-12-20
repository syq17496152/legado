package io.legado.app.ui.widget

import android.animation.LayoutTransition
import kotlin.math.abs
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.TextUtils
import android.text.InputType
import android.util.AttributeSet
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Observer
import io.legado.app.base.AppContextWrapper
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.TopBarConfig
import io.legado.app.lib.theme.TopBarSearchStyle
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.applyUiTitleTypeface
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.titleTextColor
import io.legado.app.lib.theme.uiTypeface
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppSearchBarSpec
import io.legado.app.ui.widget.components.AppTopBarCollapseSpec
import io.legado.app.ui.widget.compose.ComposeThemeImageLayer
import io.legado.app.ui.widget.compose.ComposeThemeImageCrop
import io.legado.app.ui.widget.compose.ComposeThemeImageState
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.ImageTypeUtils
import io.legado.app.utils.StatusBarInsetAware
import io.legado.app.utils.eventObservable

class MainTopBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), StatusBarInsetAware, TopBarRefreshable {

    enum class Mode { BOOKSHELF, DISCOVERY, RSS, READ_RECORD, MY }

    val titleSelect = LinearLayout(context)
    val titleText = TextView(context)
    val titleArrow = AppCompatImageView(context)
    val searchEntry = LinearLayout(context)
    private val searchEntryText = TextView(context)
    private val searchEntryIcon = AppCompatImageView(context)
    /**
     * R18.2：入口胶囊展开后的真实输入框（三态：收起 / 展开·空 / 展开·有词）。
     * 收起态仍显示 [searchEntryText] 的占位文案（零回归），展开后换成可编辑输入框。
     */
    private val searchInput = EditText(context)
    /** 展开态的「取消」按钮（收起胶囊并清空查询）。 */
    private val searchCancel = TextView(context)
    /** 入口是否支持就地输入（未开启时行为 = 原「点击回调 / 打开搜索页」）。 */
    private var searchExpandable = false
    private var searchExpanded = false
    /** 就地过滤回调（输入即回调，宿主自己决定防抖与过滤范围）。 */
    var onSearchQueryChanged: ((String) -> Unit)? = null
    /** 回车/键盘搜索键回调（宿主通常打开全量搜索页）。 */
    var onSearchSubmit: ((String) -> Unit)? = null
    /** 收起回调（取消 / 返回键），参数为收起前的查询词。 */
    var onSearchCollapsed: ((String) -> Unit)? = null
    val moreButton = actionButton(TopBarConfig.Icons.more, R.string.menu)
    /** subpage-topbar-unify: 子页动态图标菜单插槽（S3容器切换/排序/同步史等），宿主经 addActionButton 添加，样式统一走 TopBarConfig+主题 token。 */
    val actionsBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val searchButton = actionButton(TopBarConfig.Icons.search, R.string.search)
    val filterButton = actionButton(TopBarConfig.Icons.sort, R.string.sort)
    val starButton = actionButton(TopBarConfig.Icons.star, R.string.favorite)
    val refreshButton = actionButton(TopBarConfig.Icons.refresh, R.string.refresh)
    val loginButton = actionButton(TopBarConfig.Icons.login, R.string.login)
    val primaryBar = RoundedTagBarView(context)
    val selectsBar = RoundedTagBarView(context)
    val tagsBar = RoundedTagBarView(context)
    private val primaryFilterRow = LinearLayout(context)
    private val filterToggleButton = actionButton(TopBarConfig.Icons.filterToggle, R.string.screen)
    private val titleSpacer = Space(context)
    private val titleRow = buildTitleRow()
    private val surfaceLayout = ContentMeasuredFrameLayout(context)
    private val contentLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = true
        clipToPadding = false
    }
    private val backgroundLayer = ComposeView(context).apply {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
    }
    /** 覆盖式宿主在 API>=33 时用于背景毛玻璃的采样层,默认隐藏。 */
    private val backdropGlass = StableLiquidGlassView(context).apply {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var backdropGlassActive = false
    private var mode = Mode.BOOKSHELF
    // subpage-topbar-unify AD-01：SUB 子页非壁纸态顶栏内容色（决策链基色的对比色）；
    // null = 非该形态，内容色回归主题文字色（titleTextColor/primaryTextColor 原逻辑）
    private var subBarContentColor: Int? = null
    private var styleSignature: String? = null
    private var primaryBarRequested = false
    private var selectsBarRequested = false
    private var tagsBarRequested = false
    private var filtersExpanded = false
    // 默认不显示搜索胶囊：由宿主显式 setSearchEntryVisible(true) 请求（发现页 folder/classic 形态的 pageTopBar
    // 是唯一请求方；书架/订阅/我的/main topBar 都显式关掉）。此前默认 true 会让未显式关闭的宿主意外显示胶囊。
    private var searchEntryRequested = false
    /** R6.4（T5）：大标题收起进度 0（展开 20sp）～1（收起 18sp），宿主按列表滚动传入。 */
    private var titleCollapseFraction = 0f
    private var onHeightChanged: (() -> Unit)? = null
    private var onFilterExpandedChanged: ((Boolean) -> Unit)? = null
    private var statusBarInsetTop: Int = 0
    private val topBarEaseOut = PathInterpolator(0.22f, 0.61f, 0.36f, 1.00f)
    private val topBarEaseInOut = PathInterpolator(0.45f, 0.00f, 0.20f, 1.00f)
    /** 覆盖式宿主(顶栏浮在列表之上)置 true，使顶栏不透明（default/regular 风格均生效；regular 下同时抑制顶栏包配置背景与壁纸），避免列表透出。 */
    var overlayOpaqueBackground = false
        set(value) {
            if (field == value) return
            field = value
            applyTopBarStyle(force = true, resetFilters = false)
        }

    init {
        orientation = VERTICAL
        clipChildren = true
        clipToPadding = false
        val horizontal = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_bar_margin_horizontal)
        contentLayout.setPadding(horizontal, paddingTop, horizontal, 0)
        addView(surfaceLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        surfaceLayout.addView(
            backgroundLayer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        surfaceLayout.addView(
            contentLayout,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        // 玻璃层放在背景层之上、内容层之下:激活时作为半透明顶栏的实底,内容仍清晰。
        surfaceLayout.addView(
            backdropGlass,
            1,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        contentLayout.addView(titleRow)
        searchEntryText.typeface = context.uiTypeface()
        contentLayout.addView(primaryFilterRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(primaryBar, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            addView(filterToggleButton)
        }, tagLayoutParams().apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_bar_margin_top)
        })
        contentLayout.addView(selectsBar, tagLayoutParams().apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_bar_margin_top)
        })
        contentLayout.addView(tagsBar, tagLayoutParams().apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_bar_margin_top)
        })
        primaryBar.isVisible = false
        primaryFilterRow.isVisible = false
        filterToggleButton.isVisible = false
        selectsBar.isVisible = false
        tagsBar.isVisible = false
        // F3（优化 2，2026-09-21）：主 Tab 横向标签行开启溢出渐隐——分组/源/类目标签超宽时可滚动性
        // 由右缘渐隐暗示（仅在确有溢出方向时绘制，无溢出零视觉变化）
        listOf(primaryBar, selectsBar, tagsBar).forEach { it.setOverflowFadeEnabled(true) }
        filterToggleButton.setOnClickListener {
            filtersExpanded = !filtersExpanded
            updateFilterBarsVisibility()
            onFilterExpandedChanged?.invoke(filtersExpanded)
        }
        setMode(Mode.BOOKSHELF)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerTopBarChangeListener()
        applyTopBarStyle(force = true)
    }

    override fun onDetachedFromWindow() {
        unregisterTopBarChangeListener()
        super.onDetachedFromWindow()
    }

    // theme-rss-header-layout-sync F3: 第二刷新通道——自订阅 TOP_BAR_CHANGED（原全靠宿主 refreshMainTopBars/recreate 驱动，
    // 宿主覆盖不到的场景无兜底）。View 无 LifecycleOwner，observeForever 手工配对取消防泄漏；
    // refreshStyle 幂等可重入（清签名+force+requestLayout），与 MainActivity.refreshMainTopBars 双路径无冲突。
    private var topBarChangeObserver: Observer<Boolean>? = null

    private fun registerTopBarChangeListener() {
        if (topBarChangeObserver != null) return
        val observer = Observer<Boolean> { isNight ->
            // 对齐 MainActivity 过滤口径：过期日夜标志事件不处理
            if (isNight == AppConfig.isNightTheme) refreshTopBarStyle(force = true)
        }
        topBarChangeObserver = observer
        eventObservable<Boolean>(EventBus.TOP_BAR_CHANGED).observeForever(observer)
    }

    private fun unregisterTopBarChangeListener() {
        topBarChangeObserver?.let {
            eventObservable<Boolean>(EventBus.TOP_BAR_CHANGED).removeObserver(it)
        }
        topBarChangeObserver = null
    }

    fun setMode(mode: Mode) {
        this.mode = mode
        // W7.2（Delta 3→1 终态）：Mode.SUB 枚举删除，本组件仅剩主 Tab 消费
        // 顶栏包 §1.7（design AD-TB-08 / spec REQ-TB-10）：`Mode.READ_RECORD` 为**历史遗留死分支**——
        // 全仓 `setMode(` 仅 4 类宿主（书架/发现/订阅/我的），无任何宿主传该值；
        // 因其参与「更多按钮可见性」的既有取值快照，**保留不删**，禁止新宿主依赖该 Mode。
        moreButton.isVisible =
            mode == Mode.BOOKSHELF || mode == Mode.READ_RECORD || mode == Mode.MY
        searchButton.isVisible = mode == Mode.DISCOVERY || mode == Mode.RSS || mode == Mode.MY
        filterButton.isVisible = mode == Mode.DISCOVERY
        starButton.isVisible = mode == Mode.RSS
        refreshButton.isVisible = mode == Mode.RSS
        loginButton.isVisible = mode == Mode.DISCOVERY || mode == Mode.RSS
        // 2.1（bookshelf-refresh-and-title-fix）：去除书架 24sp 特判，全主 Tab 统一 20sp
        // （基线 = titleLarge 20sp/Medium，对齐 View ToolbarTitle，主题统一 AD-19）
        titleText.textSize = 20f
        // R6.4（T5）：setMode 会重置字号 ⇒ 已处于收起态时必须按当前进度重放，否则滚动后再切模式字号跳回 20sp
        applyTitleCollapse()
        titleArrow.setImageResource(TopBarConfig.Icons.titleArrow)
        titleText.applyUiTitleTypeface(context)
        applyTopBarStyle(force = true)
    }

    /**
     * R6.4（T5 大标题滚动收起）：0 = 完全展开（20sp），1 = 完全收起（18sp）。
     *
     * 判据与 Compose 顶栏**同一份**（[AppTopBarCollapseSpec]），View 侧只改字号、不动返回位/动作位——
     * 动作位是真实入口，滚动中淡出会变成「滚一下就没入口」。宿主按列表滚动进度算好后传入。
     */
    fun setTitleCollapseFraction(fraction: Float) {
        val f = fraction.coerceIn(0f, 1f)
        if (f == titleCollapseFraction) return
        titleCollapseFraction = f
        applyTitleCollapse()
    }

    private fun applyTitleCollapse() {
        val size = AppTopBarCollapseSpec.titleSp(titleCollapseFraction)
        if (titleText.textSize != size) titleText.textSize = size
    }

    fun setTitle(text: CharSequence) {
        titleText.text = text
    }

    fun setSearchHint(text: CharSequence) {
        searchEntryText.text = text
    }

    fun setSearchEntryVisible(visible: Boolean) {
        if (searchEntryRequested == visible) return
        searchEntryRequested = visible
        applyTopBarStyle(force = true)
    }

    /** R18.2：开启入口胶囊的就地输入能力（关闭时保持原「点击即跳搜索页」行为）。 */
    fun setSearchEntryExpandable(expandable: Boolean) {
        if (searchExpandable == expandable) return
        searchExpandable = expandable
        if (!expandable) setSearchExpanded(false)
    }

    /** 入口胶囊是否处于展开输入态。 */
    val isSearchExpanded: Boolean
        get() = searchExpanded

    /**
     * R18.2：展开 / 收起入口胶囊（三态：收起=占位文案 / 展开·空=空输入框 / 展开·有词=显示取消）。
     *
     * 展开时清空旧词并请求焦点弹出输入法；收起时清空并回调 [onSearchCollapsed]（宿主据此恢复全量）。
     */
    fun setSearchExpanded(expanded: Boolean) {
        if (searchExpanded == expanded) return
        searchExpanded = expanded
        searchEntryText.isVisible = !expanded
        searchInput.isVisible = expanded
        searchCancel.isVisible = expanded && !searchInput.text.isNullOrBlank()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (expanded) {
            searchInput.hint = searchEntryText.text
            searchInput.setText("")
            searchInput.requestFocus()
            imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
            onSearchQueryChanged?.invoke("")
        } else {
            val last = searchInput.text?.toString().orEmpty()
            searchInput.setText("")
            searchInput.clearFocus()
            imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
            onSearchCollapsed?.invoke(last)
        }
    }

    /** R18.2：返回键先收搜索；返回 true 表示已消费（宿主不要再退出页面）。 */
    fun consumeSearchBack(): Boolean {
        if (!searchExpanded) return false
        setSearchExpanded(false)
        return true
    }

    fun setPrimaryItems(items: List<RoundedTagBarView.Item>, selectedIndex: Int) {
        primaryBarRequested = items.isNotEmpty()
        primaryBar.submitItems(items, selectedIndex)
        updatePrimaryBarVisibility()
    }

    fun isRegularStyle(): Boolean {
        return TopBarConfig.currentConfig(context, AppConfig.isNightTheme).style == TopBarConfig.STYLE_REGULAR
    }

    fun isOverlayMode(): Boolean {
        return isRegularStyle()
    }

    /** 设备是否支持背景毛玻璃(液态玻璃着色器需 API 33+);宿主据此决定覆盖式 or 非覆盖兜底。 */
    fun supportsBackdropBlur(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    }

    /**
     * 覆盖式宿主(列表滚到顶栏下方)在 API>=33 时,用背景毛玻璃做实底,避免透明顶栏透出滚动的列表。
     * @param source 列表容器(玻璃采样源);传 null 或低版本时关闭玻璃,改由宿主使用非覆盖布局兜底。
     */
    fun setBackdropBlur(source: ViewGroup?) {
        val active = source != null && supportsBackdropBlur()
        backdropGlassActive = active
        if (active) {
            val config = TopBarConfig.currentConfig(context, AppConfig.isNightTheme)
            val radius = if (isRegularStyle()) TopBarConfig.cornerRadius(context, config) else 0f
            backdropGlass.visibility = View.VISIBLE
            backdropGlass.setCornerRadius(radius)
            backdropGlass.setBlurRadius(18.dp.toFloat())
            backdropGlass.setTintAlpha(0.10f)
            backdropGlass.setDispersion(0.10f)
            backdropGlass.setRefractionHeight(14.dp.toFloat())
            backdropGlass.setRefractionOffset(26.dp.toFloat())
            backdropGlass.bind(source)
        } else {
            backdropGlass.visibility = View.GONE
            backdropGlass.bind(null)
        }
        applyTopBarStyle(force = true, resetFilters = false)
    }

    /**
     * 顶栏包 §2.1/§2.2：View 侧顶栏统一刷新入口（原 `refreshStyle()`）。
     *
     * · **签名早退（§2.2）**：非 force 且样式签名未变（主题色 / 顶栏包 / 样式 / 搜索态均未变）
     *   ⇒ 直接返回，避免无变化时的重复全量刷新；判据与 [applyTopBarStyle] **同一函数**
     *   （`TopBarConfig.currentSignature`，含 `themeUiSignature()`）。
     * · **force = true** 时行为与旧 `refreshStyle()` 完全一致（清签名 + 三标签栏 + 顶栏全量 + 请求布局）。
     */
    override fun refreshTopBarStyle(force: Boolean) {
        val signature = "${TopBarConfig.currentSignature(AppConfig.isNightTheme)}|$mode"
        if (!force && styleSignature == signature) return
        styleSignature = null
        listOf(primaryBar, selectsBar, tagsBar).forEach { it.applyTopBarStyle(force = true) }
        applyTopBarStyle(force = true)
        requestLayout()
        invalidate()
    }

    fun setOnHeightChangedListener(listener: (() -> Unit)?) {
        onHeightChanged = listener
        notifyHeightChangedAfterLayout()
    }

    fun setOnFilterExpandedChangedListener(listener: ((Boolean) -> Unit)?) {
        onFilterExpandedChanged = listener
    }

    fun setFiltersExpanded(expanded: Boolean) {
        if (filtersExpanded == expanded) {
            updateFilterBarsVisibility()
            return
        }
        filtersExpanded = expanded
        updateFilterBarsVisibility()
    }

    fun showSelects(show: Boolean) {
        selectsBarRequested = show
        if (!show) {
            filtersExpanded = tagsBarRequested && filtersExpanded
        }
        updateFilterBarsVisibility()
    }

    fun showTags(show: Boolean) {
        tagsBarRequested = show
        if (!show) {
            filtersExpanded = selectsBarRequested && filtersExpanded
        }
        updateFilterBarsVisibility()
    }

    fun setActionsVisible(
        search: Boolean? = null,
        filter: Boolean? = null,
        star: Boolean? = null,
        refresh: Boolean? = null,
        login: Boolean? = null
    ) {
        search?.let { searchButton.isVisible = it }
        filter?.let { filterButton.isVisible = it }
        star?.let { starButton.isVisible = it }
        refresh?.let { refreshButton.isVisible = it }
        login?.let { loginButton.isVisible = it }
    }

    /**
     * subpage-topbar-unify: 子页动态图标菜单插槽入口（S3容器切换/排序/同步历史等高频图标操作）。
     * 返回按钮引用供宿主更新可见性/状态；图标样式走 TopBarConfig + 主题 token（与内置动作按钮一致，
     * 随顶栏/主题统一管理与刷新）。
     */
    fun addActionButton(
        iconRes: Int,
        contentDescRes: Int = 0,
        onClick: (() -> Unit)? = null
    ): AppCompatImageButton {
        val button = actionButton(iconRes, if (contentDescRes != 0) contentDescRes else R.string.menu)
        button.setOnClickListener { onClick?.invoke() }
        actionsBar.addView(
            button,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                marginStart = 8.dp
            }
        )
        return button
    }

    private fun applyTopBarStyle(force: Boolean = false, resetFilters: Boolean = force) {
        val signature = "${TopBarConfig.currentSignature(AppConfig.isNightTheme)}|$mode"
        if (!force && styleSignature == signature) return
        val signatureChanged = styleSignature != signature
        styleSignature = signature
        val config = TopBarConfig.currentConfig(context, AppConfig.isNightTheme)
        if (resetFilters && (force || signatureChanged)) {
            filtersExpanded = config.style == TopBarConfig.STYLE_REGULAR && config.expandFiltersByDefault
        }
        if (config.style == TopBarConfig.STYLE_REGULAR) {
            applyRegularStyle(config)
        } else {
            applyDefaultStyle()
        }
        updatePrimaryBarVisibility()
        updateFilterBarsVisibility()
        updateIconColors()
    }

    override fun onStatusBarInsetChanged(insetTop: Int, initialPaddingTop: Int) {
        if (statusBarInsetTop == insetTop) return
        statusBarInsetTop = insetTop
        applyTopBarStyle(force = true, resetFilters = false)
        notifyHeightChangedAfterLayout()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h != oldh) {
            notifyHeightChangedAfterLayout()
        }
    }

    private fun notifyHeightChangedAfterLayout() {
        post { onHeightChanged?.invoke() }
    }
    private fun updateTitleRowControlHeight(height: Int) {
        searchEntry.layoutParams = (searchEntry.layoutParams as? LayoutParams ?: LayoutParams(0, height, 1f)).apply {
            this.height = height
        }
        titleSelect.layoutParams = (titleSelect.layoutParams as? LayoutParams ?: LayoutParams(LayoutParams.WRAP_CONTENT, height)).apply {
            this.height = height
        }
    }

    private fun applyDefaultStyle() {
        contentLayout.layoutTransition = null
        val horizontal = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_bar_margin_horizontal)
        contentLayout.setPadding(horizontal, statusBarInsetTop, horizontal, 0)
        // 覆盖式场景(如发现页顶栏浮在列表之上)需要不透明底，否则滚动的书籍会从透明顶栏后透出。
        background = if (overlayOpaqueBackground && !backdropGlassActive) {
            ColorDrawable(context.backgroundColor)
        } else {
            null
        }
        renderBackgroundLayer(null, 0f)
        titleRow.background = null
        titleRow.setPadding(0, resources.getDimensionPixelSize(R.dimen.bookshelf_title_row_margin_top), 0, 0)
        updateTitleRowControlHeight(resources.getDimensionPixelSize(R.dimen.bookshelf_title_select_height))
        val config = TopBarConfig.currentConfig(context, AppConfig.isNightTheme)
        // 顶栏搜索按钮：由**顶栏包自身**配置决定（原「悬浮底栏隐藏搜索时自动顶上来」的补偿联动
        // 已随底栏悬浮搜索按钮的删除而失效 —— 用户裁决 2026-09-27）。为保证「书架 / 我的」两模式
        // 的搜索始终可达，`defaultTopBarShowSearch` 的默认值已同步改为 true（用户仍可在顶栏包里关掉）。
        // R18.5/B10：与 applyRegularStyle 同口径 —— 按宿主请求切换「搜索胶囊 / 标题选择器」。
        // 此前写死 searchEntry GONE / titleSelect 可见，导致发现页 folder/classic 形态
        // 调 setSearchEntryVisible(true) 后搜索胶囊永远不出现，还残留一行「发现 ▾」。
        searchEntry.isVisible = searchEntryRequested
        titleSelect.isVisible = !searchEntryRequested
        titleSpacer.isVisible = !searchEntryRequested
        if (searchEntryRequested) {
            searchEntry.background = TopBarSearchStyle.actionBackground(context)
            searchEntry.setPadding(14.dp, 0, 14.dp, 0)
        }
        if (mode == Mode.BOOKSHELF || mode == Mode.MY) {
            // 搜索胶囊（searchEntryRequested）已提供搜索入口时，右侧独立搜索按钮属重复入口必须隐藏
            // （2026-12-16 用户反馈：书架胶囊后仍残留搜索图标）
            searchButton.isVisible = !searchEntryRequested && config.showSearchInDefaultStyle
        }
        titleSelect.background = ContextCompat.getDrawable(context, R.drawable.bg_discover_embedded_action)
        listOf(moreButton, searchButton, filterButton, starButton, refreshButton, loginButton, filterToggleButton).forEach {
            it.background = ContextCompat.getDrawable(context, R.drawable.bg_discover_embedded_action)
            // bugfix-0908f 尺寸单源：容器/内边距×fontScale，与子页 Compose 顶栏（TopBarConfig 单源）同联动
            val fs = AppContextWrapper.getFontScaleForContext(context)
            it.layoutParams = (it.layoutParams as LayoutParams).apply {
                width = (resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_size) * fs).toInt()
                height = (resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_size) * fs).toInt()
                marginStart = (8 * fs).toInt().dp
            }
            val padding = (resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_padding) * fs).toInt()
            it.setPadding(padding, padding, padding, padding)
        }
        titleText.gravity = Gravity.CENTER_VERTICAL
        titleText.setTextColor(context.titleTextColor)
        searchEntryText.setTextColor(context.primaryTextColor)
        primaryBar.setDisplayMode(RoundedTagBarView.DisplayMode.CHIP)
        selectsBar.setDisplayMode(RoundedTagBarView.DisplayMode.CHIP)
        tagsBar.setDisplayMode(RoundedTagBarView.DisplayMode.CHIP)
        primaryBar.setBackgroundOverrideColor(null)
        selectsBar.setBackgroundOverrideColor(null)
        tagsBar.setBackgroundOverrideColor(null)
        primaryBar.setSelectedBackgroundVisible(true)
        selectsBar.setSelectedBackgroundVisible(true)
        tagsBar.setSelectedBackgroundVisible(true)
        styleActionSlotButtons(false)
    }

    private fun applyRegularStyle(config: TopBarConfig.Config) {
        if (contentLayout.layoutTransition == null) {
            contentLayout.layoutTransition = createTopBarLayoutTransition()
        }
        val horizontal = resources.getDimensionPixelSize(R.dimen.bookshelf_tag_bar_margin_horizontal)
        val vertical = 5.dp
        contentLayout.setPadding(horizontal, statusBarInsetTop + vertical, horizontal, vertical)
        background = if (overlayOpaqueBackground && !backdropGlassActive) {
            ColorDrawable(context.backgroundColor)
        } else {
            null
        }
        val hideConfigBg = overlayOpaqueBackground || backdropGlassActive
        renderBackgroundLayer(
            config.takeUnless { hideConfigBg },
            if (hideConfigBg) 0f else TopBarConfig.cornerRadius(context, config)
        )
        titleRow.background = null
        titleRow.setPadding(0, 0, 0, 0)
        updateTitleRowControlHeight(resources.getDimensionPixelSize(R.dimen.top_bar_regular_action_size))
        titleSelect.isVisible = !searchEntryRequested
        searchEntry.isVisible = searchEntryRequested
        titleSpacer.isVisible = !searchEntryRequested
        // 胶囊已提供搜索入口时隐藏独立搜索按钮，避免重复入口（与默认样式同口径）
        if (searchEntryRequested) searchButton.isVisible = false
        titleSelect.background = null
        searchEntry.background = TopBarSearchStyle.actionBackground(context)
        searchEntry.setPadding(14.dp, 0, 14.dp, 0)
        titleSelect.setPadding(12.dp, 0, 8.dp, 0)
        listOf(moreButton, searchButton, filterButton, starButton, refreshButton, loginButton, filterToggleButton).forEach {
            it.background = null
            // bugfix-0908f 尺寸单源：容器/内边距×fontScale，与子页 Compose 顶栏（TopBarConfig 单源）同联动
            val fs = AppContextWrapper.getFontScaleForContext(context)
            it.layoutParams = (it.layoutParams as LayoutParams).apply {
                width = (resources.getDimensionPixelSize(R.dimen.top_bar_regular_action_size) * fs).toInt()
                height = (resources.getDimensionPixelSize(R.dimen.top_bar_regular_action_size) * fs).toInt()
                marginStart = (6 * fs).toInt().dp
            }
            val padding = (8 * fs).toInt()
            it.setPadding(padding, padding, padding, padding)
        }
        titleText.gravity = Gravity.CENTER_VERTICAL
        titleText.setTextColor(context.titleTextColor)
        searchEntryText.setTextColor(context.primaryTextColor)
        primaryBar.setDisplayMode(RoundedTagBarView.DisplayMode.CHIP)
        selectsBar.setDisplayMode(RoundedTagBarView.DisplayMode.CHIP)
        tagsBar.setDisplayMode(RoundedTagBarView.DisplayMode.CHIP)
        primaryBar.setBackgroundOverrideColor(null)
        selectsBar.setBackgroundOverrideColor(null)
        tagsBar.setBackgroundOverrideColor(null)
        primaryBar.setSelectedBackgroundVisible(true)
        selectsBar.setSelectedBackgroundVisible(true)
        // theme-rss-header-layout-sync F1: RSS 模式源标签(tagsBar)选中背景对齐 DISCOVERY/default（原仅 DISCOVERY 显示，选中态不可见）
        tagsBar.setSelectedBackgroundVisible(mode == Mode.DISCOVERY || mode == Mode.RSS)
        styleActionSlotButtons(true)
    }

    /** subpage-topbar-unify: 统一配置 action 插槽按钮在 default/regular 两种顶栏风格下的尺寸/背景/间距。 */
    private fun styleActionSlotButtons(regular: Boolean) {
        if (actionsBar.childCount == 0) return
        // bugfix-0908f：按钮容器/内边距跟随主题"字体大小"（fontScale），与标题 sp 缩放联动
        val fs = AppContextWrapper.getFontScaleForContext(context)
        val size = (resources.getDimensionPixelSize(
            if (regular) R.dimen.top_bar_regular_action_size else R.dimen.bookshelf_action_button_size
        ) * fs).toInt()
        val bg = if (regular) {
            null
        } else {
            ContextCompat.getDrawable(context, R.drawable.bg_discover_embedded_action)
        }
        val padding = ((if (regular) 8 else 8) * fs).toInt().dp
        val margin = ((if (regular) 6 else 8) * fs).toInt().dp
        for (i in 0 until actionsBar.childCount) {
            val btn = actionsBar.getChildAt(i)
            btn.background = bg
            btn.layoutParams = (btn.layoutParams as? LayoutParams ?: LayoutParams(size, size)).apply {
                width = size
                height = size
                marginStart = margin
            }
            btn.setPadding(padding, padding, padding, padding)
        }
    }

    private fun buildTitleRow(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, resources.getDimensionPixelSize(R.dimen.bookshelf_title_row_margin_top), 0, 0)
            addView(searchEntry.apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                visibility = View.GONE
                // R18.2：入口胶囊高度走 AppSearchBarSpec.EntryHeight（36dp），与 Tab 胶囊同档
                layoutParams = LayoutParams(0, AppTagNavSpec.dpPx(context, AppSearchBarSpec.EntryHeight.value), 1f)
                setPadding(14.dp, 0, 14.dp, 0)
                addView(searchEntryIcon.apply {
                    setImageResource(TopBarConfig.Icons.search)
                    // R18.2：搜索图标统一 20dp 档（AppSearchBarSpec.IconSize）
                    val iconPx = AppTagNavSpec.dpPx(context, AppSearchBarSpec.IconSize.value)
                    layoutParams = LayoutParams(iconPx, iconPx)
                })
                addView(searchEntryText.apply {
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    textSize = 14f
                    alpha = 0.78f
                    applyUiTitleTypeface(context)
                    layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = 8.dp
                    }
                })
                // R18.2：展开态输入框（默认隐藏；规格来自 AppSearchBarSpec）
                addView(searchInput.apply {
                    includeFontPadding = false
                    maxLines = 1
                    isSingleLine = true
                    background = null
                    textSize = AppSearchBarSpec.TextSize.value
                    imeOptions = EditorInfo.IME_ACTION_SEARCH
                    inputType = InputType.TYPE_CLASS_TEXT
                    visibility = View.GONE
                    layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = 8.dp
                    }
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
                        override fun afterTextChanged(s: android.text.Editable?) {
                            if (!searchExpanded) return
                            searchCancel.isVisible = !s.isNullOrBlank()
                            onSearchQueryChanged?.invoke(s?.toString().orEmpty())
                        }
                    })
                    setOnEditorActionListener { _, actionId, event ->
                        if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                            (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                        ) {
                            onSearchSubmit?.invoke(text?.toString().orEmpty())
                            true
                        } else {
                            false
                        }
                    }
                })
                // R18.2：取消（收起 + 清空）
                addView(searchCancel.apply {
                    text = context.getString(R.string.cancel)
                    textSize = 13f
                    includeFontPadding = false
                    isClickable = true
                    visibility = View.GONE
                    setPadding(8.dp, 4.dp, 0, 4.dp)
                    layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    setOnClickListener { setSearchExpanded(false) }
                })
            })
            addView(titleSelect.apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = ContextCompat.getDrawable(context, R.drawable.bg_discover_embedded_action)
                layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, resources.getDimensionPixelSize(R.dimen.bookshelf_title_select_height))
                addView(titleText.apply {
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(context.titleTextColor)
                    applyUiTitleTypeface(context)
                })
                addView(titleArrow.apply {
                    setImageResource(TopBarConfig.Icons.titleArrow)
                    layoutParams = LayoutParams(
                        resources.getDimensionPixelSize(R.dimen.bookshelf_title_arrow_size),
                        resources.getDimensionPixelSize(R.dimen.bookshelf_title_arrow_size)
                    )
                })
            })
            addView(titleSpacer, LayoutParams(0, 1, 1f))
            addAction(searchButton)
            addAction(filterButton)
            addAction(starButton)
            addAction(refreshButton)
            addAction(loginButton)
            addView(actionsBar)
            addAction(moreButton)
        }
    }

    private fun LinearLayout.addAction(view: View) {
        addView(view.apply {
            layoutParams = (layoutParams as? LayoutParams ?: LayoutParams(
                resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_size),
                resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_size)
            )).apply {
                marginStart = 8.dp
            }
        })
    }

    private fun actionButton(drawableRes: Int, contentDescRes: Int): AppCompatImageButton {
        return AppCompatImageButton(context).apply {
            setImageResource(drawableRes)
            contentDescription = context.getString(contentDescRes)
            background = ContextCompat.getDrawable(context, R.drawable.bg_discover_embedded_action)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val padding = resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_padding)
            setPadding(padding, padding, padding, padding)
            layoutParams = LayoutParams(
                resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_size),
                resources.getDimensionPixelSize(R.dimen.bookshelf_action_button_size)
            )
        }
    }

    private fun tagLayoutParams(): LayoutParams {
        return LayoutParams(
            LayoutParams.MATCH_PARENT,
            // R16 单源：标签栏高度走小药丸轨规格（38dp），不再读已删除的 bookshelf_tag_bar_height
            AppTagNavSpec.barHeightPx(context)
        )
    }

    private fun updateIconColors() {
        // subpage-topbar-unify AD-01：SUB 子页非壁纸态顶栏为决策链实色底，图标色对比适配；
        // 主 Tab/壁纸态/玻璃透明态保持 primaryTextColor 原逻辑
        val color = subBarContentColor ?: context.primaryTextColor
        titleArrow.setColorFilter(color)
        searchEntryIcon.setColorFilter(color)
        listOf(moreButton, searchButton, filterButton, starButton, refreshButton, loginButton, filterToggleButton).forEach {
            it.setColorFilter(color)
        }
        for (i in 0 until actionsBar.childCount) {
            (actionsBar.getChildAt(i) as? ImageView)?.setColorFilter(color)
        }
    }

    private fun renderBackgroundLayer(config: TopBarConfig.Config?, radius: Float) {
        val state = if (config == null) {
            // 默认样式/玻璃覆盖态：背景层透明（露出宿主底色），内容色回归主题文字色
            subBarContentColor = null
            ComposeThemeImageState(
                file = null,
                fallbackColor = Color.TRANSPARENT
            )
        } else {
            val file = TopBarConfig.currentWallpaperFile(context, AppConfig.isNightTheme)
            val alpha = config.wallpaperAlpha.coerceIn(0, 100) / 100f
            // subpage-topbar-unify AD-01 v1.5：最终色唯一取色入口 resolvePageBarColorWithAlpha
            // （色相+透明度合一，与 GlassTopAppBar/AppManagementTopBar 同源）；wallpaperAlpha
            // 只作用于壁纸图
            val fallbackBase = TopBarConfig.resolvePageBarColorWithAlpha(context, config)
            // W7.2：Mode.SUB 删除，SUB 无壁纸态内容色特判随之消灭
            subBarContentColor = null
            ComposeThemeImageState(
                file = file,
                animated = ImageTypeUtils.isAnimatedImage(file),
                alpha = alpha,
                crop = topBarWallpaperCrop(config),
                fallbackColor = fallbackBase
            )
        }
        backgroundLayer.setContent {
            // 宿主主题作用域前置（G-37 / 铁律 S1）：内容根必须包 `LegadoTheme`
            LegadoTheme {
                ComposeThemeImageLayer(
                    state = state,
                    cornerRadius = (radius / resources.displayMetrics.density).dp,
                    stableWidthScale = true
                )
            }
        }
    }

    private fun topBarWallpaperCrop(config: TopBarConfig.Config): ComposeThemeImageCrop? {
        val left = config.wallpaperCropLeft ?: return null
        val top = config.wallpaperCropTop ?: return null
        val right = config.wallpaperCropRight ?: return null
        val bottom = config.wallpaperCropBottom ?: return null
        if (right <= left || bottom <= top) return null
        return ComposeThemeImageCrop(left, top, right, bottom)
    }

    private fun updatePrimaryBarVisibility() {
        primaryBar.isVisible = isRegularStyle() && primaryBarRequested
        primaryFilterRow.isVisible = primaryBar.isVisible || filterToggleButton.isVisible
    }

    private fun updateFilterBarsVisibility() {
        val hasFilters = selectsBarRequested || tagsBarRequested
        val oldRowVisible = primaryFilterRow.isVisible
        val oldToggleVisible = filterToggleButton.isVisible
        val oldSelectsVisible = selectsBar.isVisible
        val oldTagsVisible = tagsBar.isVisible
        if (isRegularStyle()) {
            val config = TopBarConfig.currentConfig(context, AppConfig.isNightTheme)
            filterToggleButton.isVisible = hasFilters &&
                !(filtersExpanded && config.hideFilterToggleWhenExpanded)
            animateFilterToggle(filtersExpanded)
            setFilterBarVisible(selectsBar, filtersExpanded && selectsBarRequested)
            setFilterBarVisible(tagsBar, filtersExpanded && tagsBarRequested)
        } else {
            filterToggleButton.isVisible = false
            selectsBar.isVisible = selectsBarRequested
            tagsBar.isVisible = tagsBarRequested
        }
        primaryFilterRow.isVisible = (isRegularStyle() && primaryBarRequested) || filterToggleButton.isVisible
        if (
            oldRowVisible != primaryFilterRow.isVisible ||
            oldToggleVisible != filterToggleButton.isVisible ||
            oldSelectsVisible != selectsBar.isVisible ||
            oldTagsVisible != tagsBar.isVisible
        ) {
            requestLayout()
            invalidate()
            notifyHeightChangedAfterLayout()
        }
    }

    private fun animateFilterToggle(expanded: Boolean) {
        filterToggleButton.setImageResource(TopBarConfig.Icons.filterToggle)
        val targetRotation = if (expanded) 180f else 0f
        // 幂等守卫（ui-theme-governance-followup F3）：目标角与当前一致时不重启动画，
        // 防渲染链路高频调用导致旋转动画反复重置
        if (abs(filterToggleButton.rotation - targetRotation) < 0.5f) return
        filterToggleButton.animate().cancel()
        if (!isAttachedToWindow) {
            filterToggleButton.rotation = targetRotation
            return
        }
        filterToggleButton.animate()
            .rotation(targetRotation)
            .setDuration(260L)
            .setInterpolator(topBarEaseOut)
            .start()
    }

    private fun setFilterBarVisible(view: View, visible: Boolean) {
        // topbar-filter-flash-fix: 透明度动画存在 cancel 竞态（收起动画 withEndAction 与展开动画互斥，
        // MEmu 实测展开后停留 alpha=0 导致 tagsBar 占位但不可见），改为无动画直接切换可见性
        view.animate().cancel()
        view.isVisible = visible
        view.alpha = 1f
        view.translationY = 0f
        view.scaleY = 1f
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).toInt()

    private fun createTopBarLayoutTransition(): LayoutTransition {
        return LayoutTransition().apply {
            setAnimateParentHierarchy(false)
            enableTransitionType(LayoutTransition.CHANGING)
            // ui-theme-governance-followup F3：禁用 APPEARING/DISAPPEARING 的系统默认 alpha
            // 动画（淡入淡出波及整行与 filterToggleButton，浅色主题下"透明一下再复原"闪烁根因）
            disableTransitionType(LayoutTransition.APPEARING)
            disableTransitionType(LayoutTransition.DISAPPEARING)
            setDuration(LayoutTransition.APPEARING, 220L)
            setDuration(LayoutTransition.DISAPPEARING, 160L)
            setDuration(LayoutTransition.CHANGE_APPEARING, 300L)
            setDuration(LayoutTransition.CHANGE_DISAPPEARING, 240L)
            setDuration(LayoutTransition.CHANGING, 300L)
            setStartDelay(LayoutTransition.APPEARING, 0L)
            setStartDelay(LayoutTransition.DISAPPEARING, 0L)
            setStartDelay(LayoutTransition.CHANGE_APPEARING, 0L)
            setStartDelay(LayoutTransition.CHANGE_DISAPPEARING, 0L)
            setStartDelay(LayoutTransition.CHANGING, 0L)
            setInterpolator(LayoutTransition.CHANGE_APPEARING, topBarEaseOut)
            setInterpolator(LayoutTransition.CHANGE_DISAPPEARING, topBarEaseInOut)
            setInterpolator(LayoutTransition.CHANGING, topBarEaseOut)
        }
    }

    private class ContentMeasuredFrameLayout(context: Context) : FrameLayout(context) {

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // 最后一个子 view 为内容层(决定高度),其余(背景层/毛玻璃层)按内容测得尺寸铺满。
            val content = getChildAt(childCount - 1)
            if (content == null) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                return
            }
            measureChildWithMargins(content, widthMeasureSpec, 0, heightMeasureSpec, 0)
            val contentLp = content.layoutParams as MarginLayoutParams
            val measuredWidth = resolveSize(
                paddingLeft + paddingRight + content.measuredWidth +
                    contentLp.leftMargin + contentLp.rightMargin,
                widthMeasureSpec
            )
            val contentHeight = paddingTop + paddingBottom + content.measuredHeight +
                contentLp.topMargin + contentLp.bottomMargin
            val measuredHeight = resolveSize(contentHeight, heightMeasureSpec)
            setMeasuredDimension(measuredWidth, measuredHeight)
            for (i in 0 until childCount - 1) {
                getChildAt(i).measure(
                    View.MeasureSpec.makeMeasureSpec(measuredWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(measuredHeight, View.MeasureSpec.EXACTLY)
                )
            }
        }
    }
}


package io.legado.app.ui.book.explore

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.video.VideoPlaylistHolder
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.webView.WebViewPool
import io.legado.app.ui.book.SearchBookOpenHelper
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppMenuSheet
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.TopBarActionRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Preview
import io.legado.app.ui.widget.compose.LegadoComposeTheme
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.number.NumberPickerDialog
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.stableSearchBookKey
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ExploreShowActivity : VMBaseActivity<ViewBinding, ExploreShowViewModel>() {

    // 原 activity_explore_show.xml 已退役（CE-b）：改 composeShell 工厂创建合成壳，Compose 全权接管页面骨架
    override val binding: ViewBinding by lazy { composeShell(this) }
    override val viewModel by viewModels<ExploreShowViewModel>()

    private val composeBooks = mutableStateListOf<SearchBook>()
    private val composeBottomLoading = mutableStateOf(false)
    private val composeTopLoading = mutableStateOf(false)
    private val composeHasMore = mutableStateOf(true)
    private val composeHasPrevious = mutableStateOf(false)
    private val composeBottomError = mutableStateOf<String?>(null)
    private val composeTopError = mutableStateOf<String?>(null)
    private val composeScrollToTopSignal = mutableIntStateOf(0)
    private val composeKeepPositionAfterPrependSignal = mutableIntStateOf(0)
    private val composePrependedItemCount = mutableIntStateOf(0)
    private val bookshelfTick = mutableIntStateOf(0)
    private var oldPage = -1
    private var isClearAll = false
    // F46：行尾 ⋮ 的上下文菜单（放入书架 / 预览 / 打开详情）
    private val moreSheetBook = mutableStateOf<SearchBook?>(null)
    /** F46：⋮ 菜单选「预览」的一次性请求（消费后由列表屏复位） */
    private val previewRequestBook = mutableStateOf<SearchBook?>(null)
    // F48：一次性预览提示（首次进入分类时展示，关闭或长按成功后不再出现）
    private val previewHintVisible = mutableStateOf(false)

    // W7.2：原 moreMenuPopup 随 ModernActionPopup 链删除（跳页入口迁 GlassTopAppBar 溢出菜单）

    /**
     * video-cache-and-multiep R11 / V7：全局布局切换（列表/瀑布/双列/三列）。
     *
     * 写入 `AppConfig.discoveryPageLayout` 后重建本页；该值为全局配置，
     * 其它书源发现页与新/旧发现页下次进入同样生效。
     */
    private fun showLayoutPicker() {
        val labels = listOf(
            getString(R.string.discovery_layout_list),
            getString(R.string.discovery_layout_waterfall),
            getString(R.string.discovery_layout_dual),
            getString(R.string.discovery_layout_triple),
        )
        showComposeChoiceListDialog(
            title = getString(R.string.discovery_page_layout),
            labels = labels,
        ) { index ->
            val mode = when (index) {
                0 -> ExploreShowLayout.LIST
                1 -> ExploreShowLayout.WATERFALL
                2 -> ExploreShowLayout.DUAL
                else -> ExploreShowLayout.TRIPLE
            }
            if (AppConfig.discoveryPageLayout != mode) {
                AppConfig.discoveryPageLayout = mode
                recreate()
            }
        }
    }

    /** video-regression-fix-0906 AD-05：页码跳页（原三横线 pageButton 逻辑收口到三点菜单） */
    private fun showPagePicker() {
        val page = viewModel.pageLiveData.value ?: 1
        NumberPickerDialog(this@ExploreShowActivity)
            .setTitle(getString(R.string.change_page))
            .setMaxValue(999)
            .setMinValue(1)
            .setValue(page)
            .show { targetPage ->
                if (page != targetPage) {
                    oldPage = targetPage
                    viewModel.skipPage(targetPage)
                    isClearAll = true
                    composeBooks.clear()
                    composeHasMore.value = true
                    composeHasPrevious.value = targetPage > 1
                    composeBottomError.value = null
                    composeTopError.value = null
                    composeTopLoading.value = false
                    scrollToBottom(forceLoad = true)
                }
            }
    }

    /**
     * CE-b：Compose 承载页面骨架（顶栏 + 列表区）。
     *
     * 与原 XML（`activity_explore_show.xml`）的**逐一对应关系**：
     *  · 根 `ConstraintLayout` → `composeShell` 合成壳（`binding.root`）
     *  · `compose_top_bar`(ComposeView) → 页内直接渲染 `GlassTopAppBar`（内容逐行不变）
     *  · 原 `content_view`（纯容器，`0dp` + 上下约束）内嵌 `compose_list`(ComposeView)
     *    → `Box(weight(1f))` 单点承载列表 Composition
     *    （本页从未使用任何内容状态切换能力 ⇒ 原 XML 该处只是普通容器，行为等价）
     */
    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    private fun initComposeContent() {
        composeBottomLoading.value = true
        binding.root.attachComposeContent {
            // 宿主主题作用域（fix-compose-theme-scope-and-cache-icon AD-01）：必须包住**全部内容**。
            // `LegadoComposeTheme` 只透传外层 `MaterialTheme.colorScheme` 并覆盖字体族、**不提供色板**；
            // `attachComposeContent` 也不注入主题 ⇒ 若作用域只覆盖顶栏，内容区（列表 + ⋮ 弹层）的
            // `MaterialTheme.colorScheme` 会回落 M3 默认亮色基线（onSurface≈近黑），导致夜间主题下
            // `AppMenuSheet` 弹层出现黑字黑图标（用户报障现象）。
            LegadoTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    // ---- 顶栏（原 compose_top_bar，内容逐行不变）----
                    GlassTopAppBar(
                        title = intent.getStringExtra("exploreName").orEmpty(),
                        navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                        onNavClick = { finish() },
                        actions = {
                            TopBarActionRow(
                                listOf(
                                    // video-cache-and-multiep R11 / V7：全局布局切换（列表/瀑布/双列/三列）
                                    // alwaysShow ⇒ 顶栏一级图标直出（需求原文「右上角加按钮」，
                                    // 收进 ⋮ 溢出菜单需要二次点击，不符合「一键切布局」的用法）
                                    MenuAction(
                                        icon = Icons.Filled.GridView,
                                        title = getString(R.string.discovery_page_layout),
                                        alwaysShow = ExploreShowLayout.TOP_BAR_ACTION_ALWAYS_SHOW,
                                    ) {
                                        showLayoutPicker()
                                    },
                                    MenuAction(title = getString(R.string.menu_page, viewModel.pageLiveData.value ?: 1)) {
                                        showPagePicker()
                                    }
                                )
                            )
                        }
                    )
                    // ---- 列表区（原 content_view + compose_list）----
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        // 字体层：色板由外层 LegadoTheme 提供，本组件仅覆盖 UI 字体族
                        LegadoComposeTheme {
                            ExploreShowComposeScreen(
                                books = composeBooks,
                                isLoading = composeBottomLoading.value,
                                isLoadingPrevious = composeTopLoading.value,
                                hasMore = composeHasMore.value,
                                hasPrevious = composeHasPrevious.value,
                                errorMessage = composeBottomError.value,
                                previousErrorMessage = composeTopError.value,
                                scrollToTopSignal = composeScrollToTopSignal.intValue,
                                keepPositionAfterPrependSignal = composeKeepPositionAfterPrependSignal.intValue,
                                prependedItemCount = composePrependedItemCount.intValue,
                                bookshelfTick = bookshelfTick.intValue,
                                isInBookshelf = { book -> isInBookshelf(book) },
                                lifecycle = lifecycle,
                                onBookClick = { book -> showBookInfo(book) },
                                onBookMore = { book -> moreSheetBook.value = book },
                                showPreviewHint = previewHintVisible.value,
                                onPreviewHintDismiss = { dismissPreviewHint() },
                                previewRequest = previewRequestBook.value,
                                onPreviewRequestHandled = { previewRequestBook.value = null },
                                onLoadMore = { scrollToBottom(forceLoad = composeBottomError.value != null) },
                                onLoadPrevious = { scrollToTop(forceLoad = composeTopError.value != null) }
                            )
                            moreSheetBook.value?.let { book ->
                                AppMenuSheet(
                                    title = book.name,
                                    actions = buildBookActions(book),
                                    onDismiss = { moreSheetBook.value = null }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        // F48：仅首次（或从未关闭过提示）展示「长按可预览」——存量用户升级后看一次，关闭即永久置位
        previewHintVisible.value = !getPrefBoolean(PreferKey.exploreShowPreviewHintShown)
        initComposeContent()
        viewModel.booksData.observe(this) { upData(it) }
        viewModel.addBooksData.observe(this) { upDataTop(it) }
        viewModel.errorLiveData.observe(this) {
            composeBottomLoading.value = false
            composeBottomError.value = it
        }
        viewModel.errorTopLiveData.observe(this) {
            composeTopLoading.value = false
            composeTopError.value = it
            composeHasPrevious.value = oldPage > 1
        }
        viewModel.upAdapterLiveData.observe(this) {
            bookshelfTick.intValue++
        }
        viewModel.initData(intent)
        // NF-07 O3-C3：首帧后异步预热 1 个 WebView 实例（低内存/小堆/已有闲置实例时自动跳过）
        binding.root.post { WebViewPool.preheat(WebViewPool.Scope.DISCOVERY) }
    }

    /**
     * F46：列表项「更多动作」菜单。
     *
     * 「放入书架」置于首位（发现页最高价值路径是「看到中意的书 → 加入书架」，原本要进详情页才有的动作）；
     * 已在书架时不再显示该项（避免无意义点击），保留预览与打开详情。
     */
    private fun buildBookActions(book: SearchBook): List<MenuAction> = buildList {
        if (!isInBookshelf(book)) {
            add(MenuAction(Icons.Default.Add, getString(R.string.add_to_bookshelf)) {
                moreSheetBook.value = null
                addToBookshelf(book)
            })
        }
        add(MenuAction(Icons.Default.Preview, getString(R.string.preview)) {
            moreSheetBook.value = null
            previewRequestBook.value = book
        })
        add(MenuAction(Icons.Default.Info, getString(R.string.book_info)) {
            moreSheetBook.value = null
            showBookInfo(book)
        })
    }

    /** F46：就地放入书架（口径与 BookInfoViewModel.addToBookshelf 一致，进度不归零） */
    private fun addToBookshelf(book: SearchBook) {
        viewModel.addToBookshelf(book) {
            toastOnUi(getString(R.string.add_to_bookshelf_success, book.name))
        }
    }

    /** F48：关闭一次性提示并落位（本页内不再展示） */
    private fun dismissPreviewHint() {
        previewHintVisible.value = false
        putPrefBoolean(PreferKey.exploreShowPreviewHintShown, true)
    }

    private fun scrollToBottom(forceLoad: Boolean = false) {
        val canLoad = composeHasMore.value && !composeBottomLoading.value && !composeTopLoading.value
        if (!canLoad && !forceLoad) return
        composeHasMore.value = true
        composeBottomLoading.value = true
        composeBottomError.value = null
        viewModel.explore()
    }

    private fun scrollToTop(forceLoad: Boolean = false) {
        if (composeBottomLoading.value || composeTopLoading.value) return
        val targetPage = if (forceLoad) oldPage else oldPage - 1
        if (targetPage < 1) return
        oldPage = targetPage
        composeTopLoading.value = true
        composeTopError.value = null
        composeHasPrevious.value = targetPage > 1
        viewModel.explore(targetPage)
    }

    private fun upData(books: List<SearchBook>) {
        val oldSize = composeBooks.size
        composeBottomLoading.value = false
        composeBottomError.value = null
        if (books.isEmpty() && oldSize == 0) {
            composeHasMore.value = false
            replaceComposeBooks(emptyList())
            isClearAll = false
            return
        }
        composeHasMore.value = isClearAll || books.size > oldSize
        replaceComposeBooks(books)
        if (isClearAll) {
            composeScrollToTopSignal.intValue++
            isClearAll = false
        }
    }

    private fun upDataTop(books: List<SearchBook>) {
        val oldSize = composeBooks.size
        val oldFirstKey = composeBooks.firstOrNull()?.stableSearchBookKey()
        composeTopLoading.value = false
        composeTopError.value = null
        replaceComposeBooks(books, resetPrepend = false)
        val prependedCount = oldFirstKey?.let { key ->
            books.indexOfFirst { it.stableSearchBookKey() == key }
        }?.takeIf { it > 0 } ?: (books.size - oldSize).coerceAtLeast(0)
        if (prependedCount > 0) {
            composePrependedItemCount.intValue = prependedCount
            composeKeepPositionAfterPrependSignal.intValue++
        } else {
            composePrependedItemCount.intValue = 0
        }
        composeHasPrevious.value = oldPage > 1
    }

    private fun replaceComposeBooks(books: List<SearchBook>, resetPrepend: Boolean = true) {
        composeBooks.clear()
        composeBooks.addAll(books)
        if (resetPrepend) {
            composePrependedItemCount.intValue = 0
        }
    }

    private fun isInBookshelf(book: SearchBook): Boolean {
        return viewModel.isInBookShelf(book)
    }

    private fun showBookInfo(book: SearchBook) {
        lifecycleScope.launch {
            val isVideo = withContext(IO) {
                SearchBookOpenHelper.isVideoResult(book, viewModel.sourceTypeHint())
            }
            if (isVideo) {
                // video-playlist-continuity：发现分类列表整表注入（跨影片续播；followup F1 恢复被 revert 移除的注入）
                // 统一 isVideo 过滤（红队 R2-2：防混排分类上滑落入文本书）
                val videoList = composeBooks.filter { SearchBookOpenHelper.isVideoResult(it, viewModel.sourceTypeHint()) }
                val idx = videoList.indexOfFirst { it.bookUrl == book.bookUrl }
                if (idx >= 0) {
                    VideoPlaylistHolder.set(videoList, idx)
                }
            }
            SearchBookOpenHelper.open(this@ExploreShowActivity, book, isVideo)
        }
    }

    override fun onPause() {
        // NF-07 O3-C1：onPause 不再计划销毁（交给空闲超时 + 内存闸门），避免返回即冷建
        super.onPause()
    }

    override fun onDestroy() {
        // NF-07 O3-C1：销毁延后 3 分钟回收，保留热实例；立即销毁由压力闸门/进程退出负责
        WebViewPool.scheduleDestroyScope(
            WebViewPool.Scope.DISCOVERY,
            WebViewPool.SCOPED_DESTROY_DELAY_MS
        )
        super.onDestroy()
    }
}
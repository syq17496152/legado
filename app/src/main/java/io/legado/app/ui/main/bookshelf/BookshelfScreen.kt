package io.legado.app.ui.main.bookshelf

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.AppTopBarCollapseSpec
import io.legado.app.ui.theme.UiStyleSpacing
import io.legado.app.ui.theme.UiStyleStore
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.widget.ImageView
import io.legado.app.R
import io.legado.app.base.mainBottomBarActualHeight
import io.legado.app.base.mainBottomBarContentPadding
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.book.isUpError
import io.legado.app.help.book.isVideo
import io.legado.app.ui.feature.folderdesktop.FolderBubbleAction
import io.legado.app.ui.feature.folderdesktop.FolderDesktopGrid
import io.legado.app.ui.feature.folderdesktop.FolderDesktopItem
import io.legado.app.ui.feature.folderdesktop.FolderDropOperation
import io.legado.app.ui.feature.folderdesktop.FolderMosaicItem
import io.legado.app.ui.feature.folderdesktop.FolderReorderRequest
import io.legado.app.ui.feature.folderdesktop.folderGroupAccepts
import io.legado.app.help.book.readProgress
import androidx.compose.runtime.remember
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.FolderCoverManager
import io.legado.app.help.config.NavigationBarIconConfig
import io.legado.app.ui.main.bookshelf.compose.BookshelfUnreadEmphasis
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.onAccentFor
import io.legado.app.lib.theme.rememberThemeUiPalette
import io.legado.app.lib.theme.titleTypeface
import io.legado.app.model.BookCover
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.components.EmptyStateAction
import io.legado.app.ui.widget.components.EmptyStatePlaceholder
import io.legado.app.ui.widget.components.InlineTaskBar
import io.legado.app.ui.widget.components.InlineTaskState
import io.legado.app.ui.widget.components.ShelfGridSkeleton
import io.legado.app.ui.widget.components.ShelfListSkeleton
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.refresh.applyAppRefreshStyle
import io.legado.app.utils.toTimeAgo
import kotlin.math.roundToInt

/**
 * 书架 Compose 渲染（Phase 3 + config-needs-restart-fix 参数化改造）。
 * 受控组件：books/loading 与布局配置（layout/showBookname/listItemStyle/introLines/margin/数据类开关）
 * 均由调用方（BookshelfFragment1/2）提供——Fragment 在 BOOKSHELF_REFRESH/STRUCTURE_CHANGED
 * 事件回调重读 AppConfig 后写入 mutableStateOf 传入，替代原 remember{AppConfig.x} 一次性快照
 * （修复"布局配置需重启才生效"根因，AD-04）。
 * style1: 分组 Tab + 所选组书列表；style2(Folder): 平铺分组头 + 书。
 * 取色：AD-07 归位（UiCorner/ThemeUiPalette/AppSettingPalette 直色，M3 派生色禁令）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    bookGroups: List<BookGroup>,
    books: List<Book>,
    /** R18.3/R18.11：本地过滤中（查询词非空）⇒ 空列表按「没有匹配结果」而非「还没有内容」展示 */
    filtering: Boolean = false,
    loading: Boolean,
    error: Boolean = false,
    groupId: Long,
    isFolder: Boolean,
    topScrollTrigger: Long = 0L,
    layout: Int,
    showBookname: Int,
    listItemStyle: Int,
    introLines: Int,
    margin: Int,
    /** U77：文件夹拼图档位（宿主以 State 传入，设置变更即时重组；默认值保既有调用点零改动） */
    gridSize: Int = AppConfig.folderMosaicSize,
    showUnread: Boolean,
    /** 未读标题强调开关（宿主按 AppConfig 快照传入；事件后重传以即时生效）。 */
    unreadEmphasis: Boolean = AppConfig.bookshelfUnreadEmphasis,
    showReadProgress: Boolean,
    showLastUpdateTime: Boolean,
    /** F1（2026-09-21 空态操作化）：空书架时的引导动作；默认不传 ⇒ 既有调用点零改动（仍为空态无操作） */
    emptyPrimaryAction: EmptyStateAction? = null,
    emptySecondaryActions: List<EmptyStateAction> = emptyList(),
    /**
     * F5（2026-09-21 优化 5）：更新目录页内任务条（进行中可取消 / 完成与取消有结果回执）。
     * 默认 Idle ⇒ `InlineTaskBar` 零高度输出，既有调用点零改动。
     */
    taskState: InlineTaskState = InlineTaskState.Idle,
    taskText: String = "",
    onTaskCancel: (() -> Unit)? = null,
    onRefresh: () -> Unit = {},
    onRetry: () -> Unit = {},
    onGroupSelected: (Long) -> Unit = {},
    onGroupLongClick: (BookGroup) -> Unit = {},
    onBookClick: (Book) -> Unit,
    onBookLongClick: (Book) -> Unit,
    /** 落点操作：宿主写库成功后通过回调交回「撤销」动作（null=不可撤销/失败）。 */
    onBookDrop: (FolderDropOperation, (undo: (() -> Unit)?) -> Unit) -> Unit = { _, onUndo -> onUndo(null) },
    /** 拖拽排序（边缘落点）：文件夹自身用 `BookGroup.order`，成员/散落书用 `Book.order`；写库成功回传撤销。 */
    onBookReorder: ((FolderReorderRequest, (undo: (() -> Unit)?) -> Unit) -> Unit)? = null,
    /**
     * R6.4（T5 大标题收起）：主列表滚动进度（0=展开 1=收起）回传宿主顶栏。
     * 默认空实现 ⇒ 既有调用点（含测试）零改动；根文件夹桌面（style2 根页）由宿主的网格自行处理，
     * 不在本回调覆盖范围（见 tasks R6.4 差异）。
     */
    onCollapseFractionChange: (Float) -> Unit = {},
    /** v1.1：文件夹展开面板可见性变化（宿主据此隐藏/恢复顶栏）。 */
    onFolderPanelExpanded: ((Boolean) -> Unit)? = null,
    /** v1.1：面板搜索条回车回调（宿主启动搜书页）。 */
    onFolderSearchSubmit: ((FolderDesktopItem.Folder, String) -> Unit)? = null,
    /** v1.1：面板成员搜索匹配谓词（书架按书名/作者匹配）。 */
    folderMemberSearch: ((FolderMosaicItem, String) -> Boolean)? = null,
    /** v1.1：面板搜索条提示文案（宿主传入既有 string）。 */
    folderSearchHint: String? = null,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // F5：更新目录任务条置顶栏下（Idle 零占位；原 upToc 直发后台无页内反馈）
        InlineTaskBar(state = taskState, text = taskText, onCancel = onTaskCancel)
        // 书架文件夹根页搜索平铺化：仅非过滤态展示文件夹根页；过滤态直接落入下方平铺书籍分支
        // （复用 BookGrid/BookList/RESULT 空态并按当前 layout/showBookname/listItemStyle/introLines 等配置渲染）
        if (shouldShowBookshelfFolderRoot(isFolder, groupId, filtering)) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (loading && books.isEmpty()) {
                    // Rev3：根文件夹首次加载补齐骨架，避免在 loading 判断前提前返回导致空白/卡顿观感
                    if (layout >= 2) {
                        ShelfGridSkeleton(
                            columns = layout.coerceIn(2, 6),
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        ShelfListSkeleton(
                            compact = layout == 1,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else {
                    FolderGroupList(
                        bookGroups = bookGroups,
                        books = books,
                        layout = layout,
                        showBookname = showBookname,
                        listItemStyle = listItemStyle,
                        margin = margin,
                        gridSize = gridSize,
                        onGroupSelected = onGroupSelected,
                        onGroupLongClick = onGroupLongClick,
                        onBookClick = onBookClick,
                        onBookLongClick = onBookLongClick,
                        onBookDrop = onBookDrop,
                        onBookReorder = onBookReorder,
                        // R6.4（T5）：根文件夹页同样上报滚动进度（本机默认形态即根文件夹页）
                        onCollapseFractionChange = onCollapseFractionChange,
                        onFolderPanelExpanded = onFolderPanelExpanded,
                        onFolderSearchSubmit = onFolderSearchSubmit,
                        folderMemberSearch = folderMemberSearch,
                        folderSearchHint = folderSearchHint,
                    )
                }
            }
            return
        }
        // 非文件夹（style1）不再在 Compose 侧渲染分组 Tab——分组切换由调用方 MainTopBarView 顶栏驱动
        // ui-theme-governance-followup F2：state hoist 至分支外（loading 时不组合会导致滚动位置归零）
        // + rememberSaveable（无 key=跨分组保持滚动位置，有意决策，越界由 LazyGrid clamp 兜底）
        val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
        val gridState = rememberSaveable(saver = LazyGridState.Saver) { LazyGridState() }
        LaunchedEffect(topScrollTrigger) {
            if (topScrollTrigger > 0) {
                if (layout >= 2) {
                    gridState.scrollToItem(0)
                } else {
                    listState.scrollToItem(0)
                }
            }
        }
        // R6.4（T5 大标题收起）：把主列表滚动进度交给宿主顶栏（与设置页同一份 AppTopBarCollapseSpec 判据）。
        // 列表/网格两态各用自己的 firstVisible 项算，切换布局（layout 变更）后自动重算，避免沿用另一态进度。
        val collapseDensity = LocalDensity.current.density
        LaunchedEffect(listState, gridState, layout) {
            snapshotFlow {
                if (layout >= 2) {
                    AppTopBarCollapseSpec.fraction(
                        firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffsetPx = gridState.firstVisibleItemScrollOffset,
                        density = collapseDensity,
                    )
                } else {
                    AppTopBarCollapseSpec.fraction(
                        firstVisibleItemIndex = listState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffsetPx = listState.firstVisibleItemScrollOffset,
                        density = collapseDensity,
                    )
                }
            }.collect(onCollapseFractionChange)
        }
        if (loading && books.isEmpty()) {
            // 骨架屏仅首次加载（无数据）全屏展示；已有数据时静默刷新保持列表（滚动位置不丢）
            if (layout >= 2) {
                ShelfGridSkeleton(columns = layout, modifier = Modifier.fillMaxSize())
            } else {
                ShelfListSkeleton(compact = layout == 1, modifier = Modifier.fillMaxSize())
            }
        } else if (error) {
            EmptyStatePlaceholder(
                icon = Icons.Filled.Error,
                title = stringResource(R.string.load_error_retry),
                primaryAction = EmptyStateAction(stringResource(R.string.retry), onRetry),
                modifier = Modifier.fillMaxSize(),
            )
        } else if (books.isEmpty()) {
            if (filtering) {
                // R18.3/R18.11：过滤中无命中 ≠ 书架空（不显示「去添加本地」引导，避免误判数据丢失）
                AppEmptyState(
                    kind = EmptyKind.RESULT,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                EmptyStatePlaceholder(
                    icon = Icons.AutoMirrored.Filled.MenuBook,
                    title = stringResource(R.string.bookshelf_empty_title),
                    subtitle = stringResource(R.string.bookshelf_empty),
                    primaryAction = emptyPrimaryAction,
                    secondaryActions = emptySecondaryActions,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            // F4（优化 4）续读候选 + 2026-10-02 二改（用户反馈「不能放在父容器里，要按高度紧贴底栏上部」）：
            // 续读条**脱离流式布局**改为 Box overlay（见下方），故候选与「列表预留高度」在此先行计算。
            // Rev3：O(N) 候选计算移出组合期主线程，保留上一帧结果避免闪烁
            var continueBook by remember { mutableStateOf<Book?>(null) }
            LaunchedEffect(books, layout) {
                continueBook = if (layout >= 2) {
                    withContext(Dispatchers.Default) { books.continueReadingBook() }
                } else {
                    null
                }
            }
            // 列表侧为悬浮条预留条高（否则与底栏贴合的半透明条会盖住最后一行）
            val continueBarReserve = if (continueBook != null) ContinueBarReservedHeight else 0.dp
            val content: @Composable () -> Unit = {
                if (layout >= 2) {
                    BookGrid(
                        gridState = gridState,
                        books = books,
                        spanCount = layout,
                        margin = margin,
                        showBookname = showBookname,
                        showUnread = showUnread,
                        unreadEmphasis = unreadEmphasis,
                        showReadProgress = showReadProgress,
                        onBookClick = onBookClick,
                        onBookLongClick = onBookLongClick,
                        extraBottomReserve = continueBarReserve,
                    )
                } else {
                    BookList(
                        listState = listState,
                        books = books,
                        compact = layout == 1,
                        listItemStyle = listItemStyle,
                        introLines = introLines,
                        margin = margin,
                        showUnread = showUnread,
                        unreadEmphasis = unreadEmphasis,
                        showReadProgress = showReadProgress,
                        showLastUpdateTime = showLastUpdateTime,
                        onBookClick = onBookClick,
                        onBookLongClick = onBookLongClick,
                        extraBottomReserve = continueBarReserve,
                    )
                }
            }
            // 使用 SwipeRefreshLayout (View) + ComposeView 实现下拉刷新，
            // 对齐 archive BooksFragment.setOnChildScrollUpCallback 行为：
            // 仅当列表/网格处于顶部 (canScrollBackward == false) 时允许下拉刷新，
            // 避免非顶部下拉误触发刷新，且刷新指示器正确显示/隐藏。
            // 2026-10-02 二改：续读条脱离流式布局 ⇒ Box overlay——SwipeRefresh 占满全屏，
            // 续读条 align(BottomCenter) 浮于内容之上、按避让单源算出的高度紧贴底栏上沿，不再挤占内容高度。
            Box(modifier = Modifier.fillMaxSize()) {
                SwipeRefreshContainer(
                    onRefresh = onRefresh,
                    canScrollBackward = if (layout >= 2) gridState.canScrollBackward else listState.canScrollBackward,
                    content = content
                )
                val continueBookItem = continueBook
                if (continueBookItem != null) {
                    ContinueReadingBar(
                        book = continueBookItem,
                        onClick = { onBookClick(continueBookItem) },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}

/** F4（优化 4）续读候选：已开始阅读（readProgress 非空）且最近阅读的书籍；无则 null */
internal fun List<Book>.continueReadingBook(): Book? =
    filter { it.readProgress() != null }.maxByOrNull { it.durChapterTime }

/**
 * 悬浮续读条在列表底部需额外预留的高度（≈条自身高度：图标 14dp / 文字 12sp + 竖向内边距 6dp×2）。
 * 仅用于列表底部留白（避免透明条盖住最后一行），不参与底栏避让——后者一律走单源 [mainBottomBarContentPadding]。
 */
private val ContinueBarReservedHeight = 30.dp

/**
 * F4（优化 4）：续读条——书架最高频路径（回到上次阅读）由 2-3 次点击缩到 1 次。
 * 数据全部现成（bookName/durChapterIndex），纯展示层。
 *
 * 迭代轨迹（2026-10-02 用户四轮反馈）：整宽不透明大块 →（否决·仍丑）悬空半透明胶囊 →
 * （否决·离底栏过远）「脱离内容流 + 按底栏**实际高度**紧贴底栏上沿」（调用方 `Box` overlay
 * `align(BottomCenter)` 定位，底部留白走 `mainBottomBarActualHeight()` 单源）→
 * **本轮：配色/造型全面跟随底栏（磨砂玻璃同款）**。
 *
 * 「跟底栏一样的配色样式方案」全部走既有单源、零硬编码色：底色 `palette.bottomBar`、
 * 文字/图标 `palette.bottomBarText`、透明度取底栏图标配置 `opacity`、边框取 `borderColor`+`borderAlpha`、
 * 圆角 `main_bottom_bar_corner_radius`、左右内缩 `main_bottom_controls_horizontal_padding`
 * —— 与 `MainActivity.createSolidBottomShellDrawable` / `createStandardBottomShellDrawable` 同口径。
 */
@Composable
private fun ContinueReadingBar(
    book: Book,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberAppSettingPalette()
    // CT-F-02：页面级留白走风格档位（Classic 与改前逐像素一致）
    val uiStyle = remember { UiStyleStore.read() }
    // 「跟底栏一样的配色样式方案」（2026-10-02 用户第四轮要求）：底色/文字色/透明度/边框/圆角/左右内缩
    // 全部取底栏既有单源，与 MainActivity.createSolidBottomShellDrawable 同口径，零硬编码色。
    val bottomBarConfig = remember(AppConfig.isNightTheme) {
        NavigationBarIconConfig.currentEntry(AppConfig.isNightTheme).config
    }
    val barAlpha = bottomBarConfig.opacity.coerceIn(0, 100) / 100f
    val barBorderColor = bottomBarConfig.borderColor?.let {
        Color(it).copy(alpha = bottomBarConfig.borderAlpha.coerceIn(0, 100) / 100f)
    }
    val barShape = RoundedCornerShape(dimensionResource(R.dimen.main_bottom_bar_corner_radius))
    val barSideInset = dimensionResource(R.dimen.main_bottom_controls_horizontal_padding)
    // 紧贴底栏上沿：底部留白 = 底栏**实际高度**（main_bottom_bar_height + bottom_padding + 导航栏 inset），
    // **不是**内容留白口径（后者含 ~32dp 视觉余量，会导致悬浮条离底栏过远——用户 2026-10-02 报障）。
    val bottomBarInset = mainBottomBarActualHeight()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = bottomBarInset)
            .padding(horizontal = barSideInset)
            .clip(barShape)
            .background(Color(palette.bottomBar).copy(alpha = barAlpha))
            .then(barBorderColor?.let { Modifier.border(1.dp, it, barShape) } ?: Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = UiStyleSpacing.page(uiStyle), vertical = 6.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.History,
            contentDescription = null,
            // 跟随底栏配色方案（底栏文字/图标色单源）
            tint = palette.bottomBarText,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            // 章节号按用户可见口径（索引 0 基 ⇒ +1）
            text = stringResource(R.string.bookshelf_continue_reading, book.name, book.durChapterIndex + 1),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 12.sp,
            color = palette.bottomBarText,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * SwipeRefreshLayout 容器（对齐 archive BooksFragment.setOnChildScrollUpCallback）：
 * 使用 AndroidView 承载 SwipeRefreshLayout + ComposeView，
 * 通过 setOnChildScrollUpCallback 根据 Compose 滚动状态动态启用/禁用下拉刷新，
 * 避免非顶部下拉误触发刷新且指示器残留。
 */
@Composable
private fun SwipeRefreshContainer(
    onRefresh: () -> Unit,
    canScrollBackward: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // 修复①（滚动/刷新重叠）：canScrollBackward 参数捕获的是重组时的布尔拷贝，
    // 滚动惯性期间可能过时 → SwipeRefreshLayout 用过时值劫持手势误触发刷新。
    // rememberUpdatedState 保证回调每次读到最近重组的最新值。
    val currentCanScrollBackward by rememberUpdatedState(canScrollBackward)
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    // 修复②（内容冻结）：factory 捕获首次 content 后 update 从不重设，
    // 刷新/换组/排序变化后内层 ComposeView 仍显示旧列表 → rememberUpdatedState 转发
    val currentContent by rememberUpdatedState(content)
    // 对齐 archive BooksFragment L168-171 语义：触发瞬间收圈，转圈与数据层解耦。
    // （旧修复③"等数据经重组链写回 isRefreshing=false"已删除——嵌套 ComposeView 场景
    // 重组链断裂导致转圈永久残留，铁证 090418 包仍复现；数据更新由 DB flow 静默刷列表）
    AndroidView(
        factory = { ctx ->
            val swipeRefresh = SwipeRefreshLayout(ctx).apply {
                // 刷新指示器颜色跟随主题主色：
                // 注意用 setColorSchemeColors（颜色值）而非 setColorSchemeResources（资源 ID），
                // 铁证：theme 属性解析出的 0xff546e7a 是颜色值，误传 Resources API 导致
                // NotFoundException 书架闪退（2026-09-04 崩溃日志）
                val tv = android.util.TypedValue()
                val resolved = ctx.theme.resolveAttribute(androidx.appcompat.R.attr.colorPrimary, tv, true)
                val colorInt = when {
                    resolved && tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                        tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT -> tv.data
                    resolved && tv.resourceId != 0 -> androidx.core.content.ContextCompat.getColor(ctx, tv.resourceId)
                    // 主题未定义 colorPrimary 时的兜底色（取应用默认蓝灰主色），避免 resourceId=0 再炸
                    else -> 0xFF546E7A.toInt()
                }
                setColorSchemeColors(colorInt)
                // R11.5：抬升偏移统一走 AppRefreshIndicatorSpec（书架/订阅同一档，禁止页内写 -28/56）
                applyAppRefreshStyle(colorInt)
            }
            val composeView = androidx.compose.ui.platform.ComposeView(ctx).apply {
                setViewCompositionStrategy(androidx.compose.ui.platform.ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    io.legado.app.ui.theme.LegadoTheme {
                        currentContent()
                    }
                }
            }
            // 将 ComposeView 作为 SwipeRefreshLayout 的子视图。
            // ⚠️ 必须插到 **index 0**：`SwipeRefreshLayout` 在构造期就把转圈（`mCircleView`）加为 0 号子视图，
            // 之后追加的子视图会**画在转圈之上**。XML 时代列表背景透明，所以看不出来；Compose 列表会铺不透明
            // 页底色 ⇒ 若继续追加，转圈被整块盖住（R11.5 实测：3s 长按拖拽画面零变化，即指示器不可见）。
            swipeRefresh.addView(composeView, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            swipeRefresh
        },
        update = { swipeRefresh ->
            // 核心修复：根据 canScrollBackward 动态控制是否允许下拉刷新
            // canScrollBackward = true 表示可向上滚动(不在顶部)，此时禁用下拉刷新
            swipeRefresh.setOnChildScrollUpCallback { _, _ -> currentCanScrollBackward }
            // 对齐 archive BooksFragment L168-169：触发瞬间立即收圈，
            // 数据更新走 currentOnRefresh 后台静默执行，转圈不跟随数据完成
            swipeRefresh.setOnRefreshListener {
                swipeRefresh.isRefreshing = false
                currentOnRefresh()
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

internal fun List<Book>.sortedByBook(sortType: Int): List<Book> {
    return when (sortType) {
        1 -> sortedByDescending { it.latestChapterTime }
        2 -> sortedBy { it.name }
        3 -> sortedBy { it.order }
        4 -> sortedByDescending { maxOf(it.latestChapterTime, it.durChapterTime) }
        5 -> sortedBy { it.author }
        else -> sortedByDescending { it.durChapterTime }
    }
}

/** 全部用户分组 id 的位或（与 `BookGroupDao.idsSum` 同口径）。 */
internal fun userGroupMask(bookGroups: List<BookGroup>): Long =
    bookGroups.fold(0L) { acc, group -> if (group.groupId > 0) acc or group.groupId else acc }

/**
 * 文件夹自身的展示顺序：内置分组固定置前（保持 DB 原序、不可拖拽），用户分组按 `BookGroup.order`。
 */
internal fun orderedBookGroups(bookGroups: List<BookGroup>): List<BookGroup> =
    bookGroups.filter { it.groupId <= 0 } + bookGroups.filter { it.groupId > 0 }.sortedBy { it.order }

/**
 * 根页散落书：不属于任何用户分组的在线 TXT 书（网络未分组文件夹可见时不散落，与原版一致）。
 * 保持调用方传入顺序（`currentBooks` 已按书架排序策略排序，默认最近阅读在前）。
 */
internal fun rootScatteredBooks(books: List<Book>, bookGroups: List<BookGroup>): List<Book> {
    if (bookGroups.any { it.groupId == BookGroup.IdNetNone }) return emptyList()
    val userMask = userGroupMask(bookGroups)
    return books.filter { it.group and userMask == 0L && it.isOnLineTxt }
        .distinctBy { it.bookUrl }
}

/**
 * 某文件夹成员书（判定口径同 `folderGroupAccepts`），保持调用方传入顺序。
 * 书架书籍沿用书架排序策略（默认最近阅读在前），不做文件夹内手动排序。
 */
internal fun folderMemberBooks(
    books: List<Book>,
    group: BookGroup,
    userMask: Long,
): List<Book> = books.filter { book ->
    folderGroupAccepts(
        groupId = group.groupId,
        bookGroupMask = book.group,
        userMask = userMask,
        isLocal = book.isLocal,
        isAudio = book.isAudio,
        isVideo = book.isVideo,
        isUpdateError = book.isUpError,
    )
}.distinctBy { it.bookUrl }

/**
 * 书架文件夹根页搜索平铺化判定：仅在「文件夹根页 且 非过滤态」展示文件夹卡/目录；
 * 过滤态（filtering=true）跳文件夹分支，复用下方平铺书籍分支（BookGrid/BookList/RESULT 空态），
 * 与发现/订阅文件夹搜索的「成员命中平铺」语义一致。纯函数便于 JVM 行为测试。
 */
internal fun shouldShowBookshelfFolderRoot(
    isFolder: Boolean,
    groupId: Long,
    filtering: Boolean,
): Boolean = isFolder && groupId == BookGroup.IdRoot && !filtering

/**
 * 书架根文件夹条目单趟聚合（ADR-04/Rev3）：
 * 语义与原 `orderedBookGroups.map { folderMemberBooks(...) } + rootScatteredBooks(...)` 完全一致，
 * 但每本书只遍历一次分组并就地按 `bookUrl` 去重，复杂度由 O(G×B) 降为 O(B×匹配分组)。
 * 可在 Default 线程调用；返回顺序：内置分组在前、用户分组按 order，散落书按传入顺序。
 */
internal fun buildBookshelfFolderItems(
    bookGroups: List<BookGroup>,
    books: List<Book>,
): List<FolderDesktopItem> {
    val userMask = userGroupMask(bookGroups)
    val orderedGroups = orderedBookGroups(bookGroups)
    val includeScattered = bookGroups.none { it.groupId == BookGroup.IdNetNone }
    val membersByGroup = HashMap<Long, ArrayList<FolderMosaicItem>>()
    val seenByGroup = HashMap<Long, HashSet<String>>()
    val scattered = ArrayList<FolderDesktopItem.Source>()
    val seenScattered = HashSet<String>()
    for (book in books) {
        val key = book.bookUrl
        if (includeScattered && (book.group and userMask) == 0L && book.isOnLineTxt) {
            if (seenScattered.add(key)) {
                scattered.add(
                    FolderDesktopItem.Source(
                        id = key,
                        label = book.name,
                        cover = book.coverUrl,
                        tileText = book.name,
                    )
                )
            }
        }
        for (group in orderedGroups) {
            if (folderGroupAccepts(
                    groupId = group.groupId,
                    bookGroupMask = book.group,
                    userMask = userMask,
                    isLocal = book.isLocal,
                    isAudio = book.isAudio,
                    isVideo = book.isVideo,
                    isUpdateError = book.isUpError,
                )
            ) {
                val seen = seenByGroup.getOrPut(group.groupId) { HashSet() }
                if (seen.add(key)) {
                    membersByGroup.getOrPut(group.groupId) { ArrayList() }.add(
                        FolderMosaicItem(
                            key = key,
                            cover = book.coverUrl,
                            tileText = book.name,
                        )
                    )
                }
            }
        }
    }
    val folders = orderedGroups.map { group ->
        FolderDesktopItem.Folder(
            // 桌面文件夹 key 必须用 groupId：分组名允许重名（空分组不在顶栏 LiveData 里，
            // 自动命名可能撞名），用名字做 key 会让 LazyGrid 丢弃重复项、拖拽落点错组。
            groupKey = group.groupId.toString(),
            label = group.groupName,
            members = membersByGroup[group.groupId].orEmpty(),
            customCover = group.cover,
        )
    }
    return folders + scattered
}

// ===== 卡片样式分档（对齐 archive listItemStyle Classic/RoundedCard，AD-05/K1）=====

/** 列表行最小高度（compact/normal），archive：Classic 82/112、RoundedCard 112/154 */
private fun shelfRowMinHeight(compact: Boolean, rounded: Boolean): Int = when {
    rounded && !compact -> 154
    rounded -> 112
    compact -> 82
    else -> 112
}

/** 列表封面宽度 dp（compact/normal），archive：Classic 58/78、RoundedCard 68/94 */
private fun shelfCoverWidth(compact: Boolean, rounded: Boolean): Int = when {
    rounded && !compact -> 94
    rounded -> 68
    compact -> 58
    else -> 78
}

@Composable
private fun FolderGroupList(
    bookGroups: List<BookGroup>,
    books: List<Book>,
    layout: Int,
    showBookname: Int,
    listItemStyle: Int,
    margin: Int,
    gridSize: Int = AppConfig.folderMosaicSize,
    onGroupSelected: (Long) -> Unit,
    onGroupLongClick: (BookGroup) -> Unit,
    onBookClick: (Book) -> Unit,
    onBookLongClick: (Book) -> Unit,
    onBookDrop: (FolderDropOperation, (undo: (() -> Unit)?) -> Unit) -> Unit,
    onBookReorder: ((FolderReorderRequest, (undo: (() -> Unit)?) -> Unit) -> Unit)? = null,
    /** R6.4（T5）：根文件夹**列表**形态的滚动进度上报（网格形态由 `FolderDesktopGrid` 自管，见 tasks 差异）。 */
    onCollapseFractionChange: (Float) -> Unit = {},
    onFolderPanelExpanded: ((Boolean) -> Unit)? = null,
    onFolderSearchSubmit: ((FolderDesktopItem.Folder, String) -> Unit)? = null,
    folderMemberSearch: ((FolderMosaicItem, String) -> Boolean)? = null,
    folderSearchHint: String? = null,
) {
    if (layout >= 2) {
        FolderGroupGridContent(
            bookGroups = bookGroups,
            books = books,
            showBookname = showBookname,
            margin = margin,
            gridSize = gridSize,
            onGroupSelected = onGroupSelected,
            onGroupLongClick = onGroupLongClick,
            onBookClick = onBookClick,
            onBookLongClick = onBookLongClick,
            onBookDrop = onBookDrop,
            onBookReorder = onBookReorder,
            spanCount = layout,
            onFolderPanelExpanded = onFolderPanelExpanded,
            onFolderSearchSubmit = onFolderSearchSubmit,
            folderMemberSearch = folderMemberSearch,
            folderSearchHint = folderSearchHint,
        )
    } else {
        FolderGroupListContent(
            bookGroups,
            listItemStyle,
            margin,
            onGroupSelected,
            onGroupLongClick,
            onCollapseFractionChange
        )
    }
}

/**
 * 网格布局分组封面：大封面卡片 + 分组名在下（对齐原版 item_bookshelf_grid_group.xml）。
 * margin 驱动间距（config-needs-restart-fix K9）；分组名 minLines=2 + titleFontFamily（A3）。
 */
@Composable
private fun FolderGroupGridContent(
    bookGroups: List<BookGroup>,
    books: List<Book>,
    showBookname: Int,
    margin: Int,
    gridSize: Int,
    onGroupSelected: (Long) -> Unit,
    onGroupLongClick: (BookGroup) -> Unit,
    onBookClick: (Book) -> Unit,
    onBookLongClick: (Book) -> Unit,
    onBookDrop: (FolderDropOperation, (undo: (() -> Unit)?) -> Unit) -> Unit,
    onBookReorder: ((FolderReorderRequest, (undo: (() -> Unit)?) -> Unit) -> Unit)? = null,
    spanCount: Int,
    onFolderPanelExpanded: ((Boolean) -> Unit)? = null,
    onFolderSearchSubmit: ((FolderDesktopItem.Folder, String) -> Unit)? = null,
    folderMemberSearch: ((FolderMosaicItem, String) -> Boolean)? = null,
    folderSearchHint: String? = null,
) {
    // 长按气泡文案（非组合上下文里的回调需要先取好）
    val context = LocalContext.current
    val groupEditLabel = stringResource(R.string.group_edit)
    val bookInfoLabel = stringResource(R.string.book_info)
    // Rev3：聚合由 O(G×B) 改为单趟并在 Default 线程执行；保留上一帧 items 避免更新时闪烁
    var items by remember { mutableStateOf<List<FolderDesktopItem>?>(null) }
    LaunchedEffect(bookGroups, books) {
        items = withContext(Dispatchers.Default) {
            buildBookshelfFolderItems(bookGroups, books)
        }
    }
    val resolvedItems = items
    if (resolvedItems == null) {
        ShelfGridSkeleton(columns = spanCount.coerceIn(2, 6), modifier = Modifier.fillMaxSize())
        return
    }
    FolderDesktopGrid(
        items = resolvedItems,
        gridSize = gridSize,
        columns = spanCount,
        spacing = margin.coerceAtLeast(2).dp,
        folderKeyPrefix = "shelf",
        dragEnabled = true,
        // 边缘插入排序：仅文件夹自身可换位；书籍保持书架排序（最近阅读在前），
        // 但拖入文件夹/新建/合并的落点能力保留（reorderScattered=false 只关“排序”）。
        reorderEnabled = onBookReorder != null,
        reorderMembers = false,
        reorderScattered = false,
        onReorder = onBookReorder,
        onOpenSource = { source ->
            books.firstOrNull { it.bookUrl == source.id }?.let(onBookClick)
        },
        // 长按书籍（网格条目与文件夹面板成员）恢复原「书籍信息」功能
        onLongPressSource = { source ->
            books.firstOrNull { it.bookUrl == source.id }?.let(onBookLongClick)
        },
        onEditFolder = { folder ->
            // key 是 groupId 字符串（不是分组名）；内置分组不可编辑
            bookGroups.firstOrNull { it.groupId.toString() == folder.groupKey && it.groupId > 0 }
                ?.let(onGroupLongClick)
        },
        // 长按即时气泡：长按立刻出现操作项，移动超过 slop 自动收起转拖拽（对齐桌面）
        longPressActions = { item ->
            when (item) {
                is FolderDesktopItem.Folder -> {
                    val group = bookGroups.firstOrNull {
                        it.groupId.toString() == item.groupKey && it.groupId > 0
                    }
                    buildList {
                        if (group != null) {
                            add(FolderBubbleAction(groupEditLabel) { onGroupLongClick(group) })
                        }
                        if (io.legado.app.ui.widget.compose.FolderCoverSpecifiedPicker.canSpecify(AppConfig.isNightTheme)) {
                            add(
                                FolderBubbleAction(context.getString(R.string.folder_cover_specified_for_folder)) {
                                    io.legado.app.ui.widget.compose.FolderCoverSpecifiedPicker.show(
                                        context = context,
                                        isNight = AppConfig.isNightTheme,
                                        folderKey = "shelf:${item.groupKey}"
                                    ) {
                                        io.legado.app.utils.postEvent(
                                            io.legado.app.constant.EventBus.BOOKSHELF_REFRESH,
                                            ""
                                        )
                                    }
                                }
                            )
                        }
                    }
                }

                is FolderDesktopItem.Source -> {
                    val book = books.firstOrNull { it.bookUrl == item.id }
                    if (book == null) {
                        emptyList()
                    } else {
                        listOf(FolderBubbleAction(bookInfoLabel) { onBookLongClick(book) })
                    }
                }
            }
        },
        onDrop = onBookDrop,
        // v1.1：文件夹展开面板覆盖顶栏 + 面板内搜索（成员匹配/回车回调由宿主提供）
        onPanelExpandedChange = onFolderPanelExpanded,
        onFolderSearchSubmit = onFolderSearchSubmit,
        memberSearch = folderMemberSearch,
        folderSearchHint = folderSearchHint,
    )
}

/**
 * 列表布局分组封面：大封面 + 分组名在右（对齐原版 item_bookshelf_list_group.xml）。
 * 封面尺寸随 listItemStyle 档位（A3）；margin 驱动纵向间距（K9）。
 */
@Composable
private fun FolderGroupListContent(
    bookGroups: List<BookGroup>,
    listItemStyle: Int,
    margin: Int,
    onGroupSelected: (Long) -> Unit,
    onGroupLongClick: (BookGroup) -> Unit,
    onCollapseFractionChange: (Float) -> Unit = {},
) {
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val palette = rememberAppSettingPalette()
    val uiStyle = remember { UiStyleStore.read() }
    val coverBg = Color(UiCorner.surfaceColor(themeUiPalette.cardColor))
    val rounded = listItemStyle == 1
    val coverWidth = shelfCoverWidth(compact = false, rounded = rounded).dp
    val rowMinHeight = shelfRowMinHeight(compact = false, rounded = rounded).dp
    // R6.4（T5）：根文件夹列表滚动进度 → 宿主顶栏大标题收起（与书籍列表同一判据）
    val listState = rememberLazyListState()
    val collapseDensity = LocalDensity.current.density
    LaunchedEffect(listState, collapseDensity) {
        snapshotFlow {
            AppTopBarCollapseSpec.fraction(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffsetPx = listState.firstVisibleItemScrollOffset,
                density = collapseDensity,
            )
        }.collect(onCollapseFractionChange)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = mainBottomBarContentPadding(
            top = margin.coerceAtLeast(2).dp,
            extraBottom = margin.coerceAtLeast(2).dp
        ),
    ) {
        itemsIndexed(bookGroups, key = { _, group -> group.groupId }) { groupIndex, group ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = rowMinHeight)
                    .combinedClickable(
                        onClick = { onGroupSelected(group.groupId) },
                        // 内置分组（负 id）不可编辑，只有用户分组能进编辑弹框
                        onLongClick = { if (group.groupId > 0) onGroupLongClick(group) },
                    )
                    .padding(horizontal = UiStyleSpacing.page(uiStyle), vertical = UiStyleSpacing.entry(uiStyle)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GroupCover(
                    group = group,
                    folderKey = "shelf:${group.groupId}",
                    folderIndex = groupIndex,
                    coverBg = coverBg,
                    secondaryText = palette.secondaryText,
                    modifier = Modifier
                        .width(coverWidth)
                        .aspectRatio(0.75f)
                        .clip(AppShapes.Chip),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.groupName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 16.sp,
                        fontFamily = FontFamily(context.titleTypeface()),
                        color = palette.primaryText,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.bookshelf),
                        maxLines = 1,
                        fontSize = 13.sp,
                        color = palette.secondaryText,
                    )
                }
            }
        }
    }
}

/**
 * 分组封面：优先加载 [BookGroup.cover]（长按分组在 GroupEditDialog 中可本地导入替换）；
 * 为空时回落主题文件夹封面（R42 / FolderCoverManager），再回落主题卡片色背景 + 文件夹图标。
 */
@Composable
private fun GroupCover(
    group: BookGroup,
    coverBg: Color,
    secondaryText: Color,
    modifier: Modifier = Modifier,
    folderKey: String? = null,
    folderIndex: Int = -1,
) {
    val context = LocalContext.current
    // R45：读取 ThemeSync.version 建立 Compose 失效依赖，设置/指定变更后即时重算
    val coverSyncVersion = io.legado.app.ui.theme.ThemeSync.version
    val themeFolderCover = if (coverSyncVersion >= 0L) {
        FolderCoverManager.currentCoverPath(AppConfig.isNightTheme, folderKey, folderIndex)
    } else {
        null
    }
    val effectiveCover = FolderCoverManager.resolveFolderCoverPath(group.cover, themeFolderCover)
    Box(
        modifier = modifier.background(coverBg),
    ) {
        if (effectiveCover.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Filled.FolderOpen,
                contentDescription = null,
                tint = secondaryText,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(28.dp),
            )
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { view ->
                    BookCover.load(context, effectiveCover).into(view)
                },
            )
        }
    }
}

@Composable
private fun BookGrid(
    gridState: LazyGridState,
    books: List<Book>,
    spanCount: Int,
    margin: Int,
    showBookname: Int,
    showUnread: Boolean,
    unreadEmphasis: Boolean,
    showReadProgress: Boolean,
    onBookClick: (Book) -> Unit,
    onBookLongClick: (Book) -> Unit,
    /** 为悬浮续读条预留的底部额外留白（0 = 无悬浮条） */
    extraBottomReserve: Dp = 0.dp,
) {
    val m = margin.coerceAtLeast(2).dp
    LazyVerticalGrid(
        columns = GridCells.Fixed(spanCount),
        modifier = Modifier.fillMaxSize(),
        state = gridState,
        contentPadding = mainBottomBarContentPadding(
            start = m, top = m, end = m, extraBottom = m + extraBottomReserve
        ),
        horizontalArrangement = Arrangement.spacedBy(m),
        verticalArrangement = Arrangement.spacedBy(m),
    ) {
        items(books, key = { it.bookUrl }) { book ->
            BookGridItem(
                book = book,
                showBookname = showBookname,
                showUnread = showUnread,
                unreadEmphasis = unreadEmphasis,
                showReadProgress = showReadProgress,
                onClick = { onBookClick(book) },
                onLongClick = { onBookLongClick(book) },
            )
        }
    }
}

@Composable
private fun BookGridItem(
    book: Book,
    showBookname: Int,
    showUnread: Boolean,
    unreadEmphasis: Boolean,
    showReadProgress: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val palette = rememberAppSettingPalette()
    val coverBg = Color(UiCorner.surfaceColor(themeUiPalette.cardColor))
    val accent = palette.accent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // K8 修复：对齐 archive 标准书封比例 0.75（原 0.7）
                .aspectRatio(0.75f)
                .clip(AppShapes.Chip)
                .background(coverBg),
        ) {
            if (book.getDisplayCover().isNullOrBlank()) {
                GeneratedCover(book, modifier = Modifier.fillMaxSize())
            } else {
                BookCoverImage(book, modifier = Modifier.fillMaxSize())
            }
            if (showUnread) {
                val unread = book.getUnreadChapterNum()
                if (unread > 0) {
                    val hasNew = book.latestChapterTime > book.durChapterTime
                    ShelfStatusBadge(
                        count = unread,
                        hasNew = hasNew,
                        accent = accent,
                        scrim = Color(themeUiPalette.mutedColor),
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
            if (showBookname == 2) {
                // 遮罩模式：对齐 archive——无底色，白字叠印左下；浅色封面上加轻阴影保证可读（light-theme-contrast-fix 2.11）
                Text(
                    text = book.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp,
                    fontFamily = FontFamily(context.titleTypeface()),
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.6f),
                            blurRadius = 6f,
                        )
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp),
                )
            }
            if (showReadProgress) {
                val progress = book.readProgress()
                if (progress != null && progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.dp),
                        color = accent,
                        trackColor = Color(themeUiPalette.cardColor),
                    )
                }
            }
        }
        if (showBookname == 1) {
            // R16（B3）：未读强调 —— 与列表行/其余布局共用统一决策函数（防口径分裂）
            val titleColor = Color(
                BookshelfUnreadEmphasis.titleColor(
                    enabled = unreadEmphasis,
                    unreadCount = book.getUnreadChapterNum(),
                    accent = accent.toArgb(),
                    primaryText = palette.primaryText.toArgb(),
                )
            )
            Text(
                text = book.name,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontSize = 12.sp,
                fontFamily = FontFamily(context.titleTypeface()),
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                color = titleColor,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            val progress = book.readProgress()
            if (showReadProgress && progress != null && progress > 0f) {
                // F4（优化 4）：卡下第二行改「62% · 第812章」——章节位置是书架场景下最高频的定位信息；
                // 未开始阅读的书保留作者行（信息不因新增行而丢失，卡片仍以两行为限）
                Text(
                    text = stringResource(
                        R.string.bookshelf_card_progress_chapter,
                        (progress * 100).roundToInt(),
                        book.durChapterIndex + 1,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp,
                    color = palette.secondaryText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (book.author.isNotBlank()) {
                Text(
                    text = book.author,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                    color = palette.secondaryText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun BookList(
    listState: androidx.compose.foundation.lazy.LazyListState,
    books: List<Book>,
    compact: Boolean,
    listItemStyle: Int,
    introLines: Int,
    margin: Int,
    showUnread: Boolean,
    unreadEmphasis: Boolean,
    showReadProgress: Boolean,
    showLastUpdateTime: Boolean,
    onBookClick: (Book) -> Unit,
    onBookLongClick: (Book) -> Unit,
    /** 为悬浮续读条预留的底部额外留白（0 = 无悬浮条） */
    extraBottomReserve: Dp = 0.dp,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = mainBottomBarContentPadding(
            top = margin.coerceAtLeast(2).dp,
            extraBottom = margin.coerceAtLeast(2).dp + extraBottomReserve
        ),
    ) {
        items(books, key = { it.bookUrl }) { book ->
            BookListItem(
                book = book,
                compact = compact,
                rounded = listItemStyle == 1,
                introMaxLines = introLines.coerceIn(0, 3),
                showUnread = showUnread,
                unreadEmphasis = unreadEmphasis,
                showReadProgress = showReadProgress,
                showLastUpdateTime = showLastUpdateTime,
                onClick = { onBookClick(book) },
                onLongClick = { onBookLongClick(book) },
            )
        }
    }
}

/**
 * 列表条目（对齐 archive BookshelfListItem 双样式，A3 全量）：
 * Classic = 无背景 clip 2dp；RoundedCard = palette.settings.row 填充 + 可选阴影 + actionRadius 圆角（基线 B）。
 * 简介行受 introLines 控制（0=隐藏）；compact 模式 author/进度合并单行；状态右列（角标/更新时间）。
 */
@Composable
private fun BookListItem(
    book: Book,
    compact: Boolean,
    rounded: Boolean,
    introMaxLines: Int,
    showUnread: Boolean,
    unreadEmphasis: Boolean,
    showReadProgress: Boolean,
    showLastUpdateTime: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val palette = rememberAppSettingPalette()
    val coverBg = Color(UiCorner.surfaceColor(themeUiPalette.cardColor))
    val accent = palette.accent
    val uiStyle = remember { UiStyleStore.read() }
    val coverWidth = shelfCoverWidth(compact = compact, rounded = rounded).dp
    val rowMinHeight = shelfRowMinHeight(compact = compact, rounded = rounded).dp
    val innerHorizontal = if (rounded) {
        if (compact) 10.dp else 12.dp
    } else {
        8.dp
    }
    val innerVertical = when {
        rounded && compact -> 8.dp
        rounded -> 10.dp
        compact -> 4.dp
        else -> 5.dp
    }
    val rowModifier = if (rounded) {
        Modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .shadow(if (AppConfig.bookCoverShadow) 2.dp else 0.dp, RoundedCornerShape(UiCorner.actionRadius(context)), clip = false)
            .clip(RoundedCornerShape(UiCorner.actionRadius(context)))
            .background(Color(palette.row))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = innerHorizontal, vertical = innerVertical)
    } else {
        Modifier
            .fillMaxWidth()
            .heightIn(min = rowMinHeight)
            .clip(AppShapes.rounded(2))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = UiStyleSpacing.page(uiStyle), vertical = innerVertical)
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(coverWidth)
                // K8 修复：width + aspectRatio（原 size 前置致比例失效渲染正方形）
                .aspectRatio(0.75f)
                .clip(AppShapes.Chip)
                .background(coverBg),
        ) {
            if (book.getDisplayCover().isNullOrBlank()) {
                GeneratedCover(book, modifier = Modifier.fillMaxSize(), iconSize = 24)
            } else {
                BookCoverImage(book, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // R16（B3）：未读强调 —— 与网格卡共用统一决策函数
                val listTitleColor = Color(
                    BookshelfUnreadEmphasis.titleColor(
                        enabled = unreadEmphasis,
                        unreadCount = book.getUnreadChapterNum(),
                        accent = palette.accent.toArgb(),
                        primaryText = palette.primaryText.toArgb(),
                    )
                )
                Text(
                    text = book.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 16.sp,
                    fontFamily = FontFamily(context.titleTypeface()),
                    fontWeight = FontWeight.Medium,
                    color = listTitleColor,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (compact) {
                // compact：author + 当前章节 合并单行（对齐 archive " • " 拼接）
                val joined = listOf(book.author, book.durChapterTitle.orEmpty())
                    .filter { it.isNotBlank() }
                    .joinToString(" • ")
                if (joined.isNotBlank()) {
                    Text(
                        text = joined,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontSize = 13.sp,
                        color = palette.secondaryText,
                    )
                }
            } else {
                // 普通模式：author / 当前章节 / 最新章节 三行 meta（对齐 archive，A3）
                if (book.author.isNotBlank()) {
                    ShelfMetaRow(icon = { Icons.Outlined.Person }, text = book.author, tint = palette.secondaryText)
                }
                if (!book.durChapterTitle.isNullOrBlank()) {
                    ShelfMetaRow(
                        icon = { Icons.Filled.History },
                        text = book.durChapterTitle.orEmpty(),
                        tint = palette.secondaryText
                    )
                }
                if (!book.latestChapterTitle.isNullOrBlank()) {
                    ShelfMetaRow(
                        icon = { Icons.Outlined.Schedule },
                        text = book.latestChapterTitle.orEmpty(),
                        tint = palette.secondaryText
                    )
                }
            }
            if (introMaxLines > 0 && !book.getDisplayIntro().isNullOrBlank()) {
                Text(
                    text = book.getDisplayIntro().orEmpty(),
                    maxLines = introMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = palette.secondaryText,
                )
            }
            if (showReadProgress) {
                val progress = book.readProgress()
                if (progress != null && progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .height(2.dp),
                        color = accent,
                        trackColor = Color(themeUiPalette.cardColor),
                    )
                }
            }
        }
        // 状态右列（对齐 archive）：角标 + 更新时间
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier.padding(start = 8.dp),
        ) {
            if (showUnread) {
                val unread = book.getUnreadChapterNum()
                if (unread > 0) {
                    val hasNew = book.latestChapterTime > book.durChapterTime
                    ShelfStatusBadge(
                        count = unread,
                        hasNew = hasNew,
                        accent = accent,
                        scrim = Color(themeUiPalette.mutedColor),
                    )
                }
            }
            if (showLastUpdateTime && !book.isLocal) {
                Text(
                    text = book.latestChapterTime.toTimeAgo(),
                    maxLines = 1,
                    fontSize = 11.sp,
                    color = palette.secondaryText,
                )
            }
        }
    }
}

/** meta 行：14dp 图标 + 13sp 文本（对齐 archive meta 图标行） */
@Composable
private fun ShelfMetaRow(
    icon: () -> androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    tint: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 3.dp),
    ) {
        Icon(
            imageVector = icon(),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 13.sp,
            color = tint,
        )
    }
}

/** 未读角标（对齐 archive BookshelfStatusBadge）：新章 accent 底 / 普通 muted 底，字色按底色亮度自适应（light-theme-contrast-fix 2.10） */
@Composable
private fun ShelfStatusBadge(
    count: Int,
    hasNew: Boolean,
    accent: Color,
    scrim: Color,
    modifier: Modifier = Modifier,
) {
    val badgeBg = if (hasNew) accent else scrim
    // F4（优化 4）：有新章时角标文案升级为「更新 N 章」（danger/accent 底），无新章沿用裸计数（原状）；
    // 计数超上限统一折叠为 99+，避免四/五列网格上角标被封面裁切
    val countText = if (count > BADGE_COUNT_CAP) "$BADGE_COUNT_CAP+" else count.toString()
    val label = if (hasNew) {
        stringResource(R.string.bookshelf_badge_update_chapters, countText)
    } else {
        countText
    }
    Box(
        modifier = modifier
            .padding(5.dp)
            .background(badgeBg, CircleShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = Color(LocalContext.current.onAccentFor(badgeBg.toArgb())),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** F4：角标计数折叠上限（超过则显示 99+） */
private const val BADGE_COUNT_CAP = 99

package io.legado.app.ui.main.explore

import io.legado.app.ui.widget.components.AppDropdownMenu
import io.legado.app.ui.widget.components.AppSearchBarSpec
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.EmptyStateAction
import io.legado.app.ui.widget.components.EmptyStatePlaceholder
import io.legado.app.ui.widget.components.MenuAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import android.content.Context
import io.legado.app.R
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.UiCorner
import io.legado.app.ui.main.bookshelf.compose.BookshelfListRenderConfig
import io.legado.app.ui.main.bookshelf.compose.rememberBookshelfListRenderConfig
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementMoreActionButton
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.SearchBookPreviewOverlay
import io.legado.app.ui.widget.compose.SearchBookPreviewState
import io.legado.app.ui.widget.compose.appSettingPanelBackground
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.AppUiTokens
import io.legado.app.ui.widget.image.CoverImageView
import kotlin.math.roundToInt
import androidx.compose.material3.MaterialTheme
import io.legado.app.ui.theme.bodyTertiary
import io.legado.app.ui.theme.bodySecondary
import io.legado.app.ui.theme.bodyLargeX
import io.legado.app.ui.theme.headlineSmallX

private const val BOOK_COVER_ASPECT_RATIO = 0.75f
private val DiscoverySuiteEmphasizedEasing = CubicBezierEasing(0.20f, 0.00f, 0.00f, 1.00f)

@Composable
fun DiscoverySuiteHomeScreen(
    selectedSuite: DiscoverySuite?,
    suites: List<DiscoverySuite>,
    selectedSuiteId: String,
    widgetBooks: Map<String, List<SearchBook>>,
    rankedWidgetBooks: Map<String, Map<String, List<SearchBook>>>,
    loadingWidgetIds: Set<String>,
    scrollToTopSignal: Int,
    onSearchClick: () -> Unit,
    onSuiteClick: () -> Unit,
    onSuiteSelect: (DiscoverySuite) -> Unit,
    onAddWidget: () -> Unit,
    onWidgetLongPress: (DiscoverySuiteWidget) -> Unit,
    onGenerateStarterSuite: () -> Unit,
    onCancelStarterSuite: () -> Unit,
    starterRunning: Boolean,
    starterProgress: StarterSuiteProgress?,
    onBookClick: (SearchBook) -> Unit,
    onBookPreviewOpen: (SearchBook) -> Unit,
    onTagClick: (DiscoverySuiteWidgetTarget) -> Unit,
    onRefreshWidget: (DiscoverySuiteWidget) -> Unit,
    onHorizontalLoadMore: (DiscoverySuiteWidget) -> Unit,
    onRankedLoadMore: (DiscoverySuiteWidget, DiscoverySuiteWidgetTarget) -> Unit,
    onCanScrollBackwardChanged: (Boolean) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val baseRenderConfig = rememberBookshelfListRenderConfig()
    val opacityMultiplier = selectedSuite?.opacityMultiplier ?: 1f
    val renderConfig = remember(context, baseRenderConfig, opacityMultiplier) {
        baseRenderConfig.withSuiteOpacityMultiplier(context, opacityMultiplier)
    }
    val bottomBarPadding = with(LocalDensity.current) {
        context.resources.getDimensionPixelSize(R.dimen.main_content_bottom_bar_padding).toDp()
    }
    val palette = renderConfig.palette
    val canScrollBackward by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
        }
    }
    LaunchedEffect(canScrollBackward) {
        onCanScrollBackwardChanged(canScrollBackward)
    }
    LaunchedEffect(scrollToTopSignal) {
        if (scrollToTopSignal > 0) {
            if (AppConfig.isEInkMode) {
                listState.scrollToItem(0)
            } else {
                listState.animateScrollToItem(0)
            }
        }
    }
    var previewState by remember { mutableStateOf<SearchBookPreviewState?>(null) }
    val onBookPreview: (SearchBook, Rect?) -> Unit = { book, bounds ->
        previewState = SearchBookPreviewState(book, bounds)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            DiscoverySuiteSearchBar(
                selectedSuiteId = selectedSuiteId,
                suites = suites,
                hasSuite = selectedSuite != null,
                renderConfig = renderConfig,
                onSearchClick = onSearchClick,
                onSuiteClick = onSuiteClick,
                onSuiteSelect = onSuiteSelect,
                onAddWidget = onAddWidget
            )
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = bottomBarPadding + 12.dp),
                content = {
                    // 空态与生成态合并为同一分支：套件缺失 或 当前套件无控件 ⇒ 给「一键生成 + 手动创建」
                    // （F34：原两个分支都是一句文案 + 一个按钮，用户不知道如何起步）
                    if (selectedSuite == null || selectedSuite.widgets.isEmpty()) {
                        item(key = "suite_empty") {
                            Box(modifier = Modifier.fillParentMaxSize()) {
                                if (starterRunning) {
                                    StarterSuiteProgressPanel(
                                        progress = starterProgress,
                                        onCancel = onCancelStarterSuite
                                    )
                                } else {
                                    DiscoverySuiteEmptyState(
                                        title = if (selectedSuite == null) {
                                            context.getString(R.string.discovery_suite_empty_title)
                                        } else {
                                            context.getString(R.string.discovery_suite_no_widgets_title)
                                        },
                                        summary = if (selectedSuite == null) {
                                            context.getString(R.string.discovery_suite_empty_summary)
                                        } else {
                                            context.getString(R.string.discovery_suite_no_widgets_summary)
                                        },
                                        primaryLabel = context.getString(R.string.discovery_suite_generate_once),
                                        onPrimary = onGenerateStarterSuite,
                                        secondaryLabel = context.getString(R.string.discovery_suite_manage),
                                        onSecondary = onSuiteClick
                                    )
                                }
                            }
                        }
                    } else {
                        selectedSuite.widgets.forEach { widget ->
                            item(key = widget.id) {
                                DiscoverySuiteAnimatedWidgetContainer(widgetKey = widget.id) {
                                    DiscoverySuiteWidgetSection(
                                        widget = widget,
                                        books = widgetBooks[widget.id].orEmpty(),
                                        rankedBooks = rankedWidgetBooks[widget.id].orEmpty(),
                                        isLoading = widget.id in loadingWidgetIds,
                                        renderConfig = renderConfig,
                                        onBookClick = onBookClick,
                                        onBookPreview = onBookPreview,
                                        onTagClick = onTagClick,
                                        onRefreshWidget = onRefreshWidget,
                                        onHorizontalLoadMore = onHorizontalLoadMore,
                                        onRankedLoadMore = onRankedLoadMore,
                                        onLongPress = { onWidgetLongPress(widget) },
                                        fragment = fragment,
                                        lifecycle = lifecycle
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }
        SearchBookPreviewOverlay(
            state = previewState,
            renderConfig = baseRenderConfig,
            fragment = fragment,
            lifecycle = lifecycle,
            onDismissed = { previewState = null },
            onOpen = { book ->
                previewState = null
                onBookPreviewOpen(book)
            }
        )
    }
}

@Composable
private fun DiscoverySuiteAnimatedWidgetContainer(
    widgetKey: String,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val progress = remember(widgetKey) { Animatable(if (AppConfig.isEInkMode) 1f else 0f) }
    LaunchedEffect(widgetKey) {
        if (AppConfig.isEInkMode) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 260, easing = DiscoverySuiteEmphasizedEasing)
            )
        }
    }
    Box(
        modifier = Modifier.graphicsLayer {
            alpha = 0.88f + 0.12f * progress.value
            translationY = with(density) { 10.dp.toPx() } * (1f - progress.value)
        }
    ) {
        content()
    }
}

@Composable
private fun DiscoverySuiteSearchBar(
    selectedSuiteId: String,
    suites: List<DiscoverySuite>,
    hasSuite: Boolean,
    renderConfig: BookshelfListRenderConfig,
    onSearchClick: () -> Unit,
    onSuiteClick: () -> Unit,
    onSuiteSelect: (DiscoverySuite) -> Unit,
    onAddWidget: () -> Unit
) {
    val context = LocalContext.current
    val palette = renderConfig.palette
    // R18.8：统一 Entry 规格（36dp/18dp/14sp），与顶栏胶囊同档；不再自绘 44dp/22dp/16sp
    val radiusPx = with(LocalDensity.current) { AppSearchBarSpec.EntryCornerRadius.toPx() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .height(AppSearchBarSpec.EntryHeight)
            .appSettingPanelBackground(
                normalColor = palette.rowColor,
                panelImage = renderConfig.panelImage,
                borderColor = palette.borderColor,
                radiusPx = radiusPx
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable(onClick = onSearchClick)
                .padding(start = AppSearchBarSpec.EntryHorizontalPadding, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SearchGlyph(color = palette.secondaryText)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = context.getString(R.string.search),
                color = palette.secondaryText,
                fontSize = AppSearchBarSpec.TextSize,
                fontFamily = palette.bodyFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(28.dp)
                .background(
                    palette.borderColor?.let { Color(it) }?.copy(alpha = 0.50f)
                        ?: palette.secondaryText.copy(alpha = 0.18f)
                )
        )
        // F22（2026-09-21）：⋮ 图标 →「套件名 ▾」胶囊。
        // 当前套件是「这是我配的发现页」的心智锚点，原先首页常态不显示套件名、切换能力只藏在
        // 无语义图标里 ⇒ 用户不知道能切。此处只把入口从图标提升为常驻文本胶囊，
        // **菜单项文案与行为完全不变**（「编辑套件」+ 套件列表 + 当前项前缀/选中标记）。
        val currentSuiteName = suites.firstOrNull { it.id == selectedSuiteId }?.displayName.orEmpty()
        var suiteMenuExpanded by remember { mutableStateOf(false) }
        Box(contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable { suiteMenuExpanded = true }
                    .padding(start = 10.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = currentSuiteName.ifBlank {
                        context.getString(R.string.discovery_suite_manage)
                    },
                    modifier = Modifier.widthIn(max = 120.dp),
                    color = palette.primaryText,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = palette.bodyFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = context.getString(R.string.discovery_suite_chip_arrow),
                    color = palette.secondaryText,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    fontFamily = palette.bodyFontFamily
                )
            }
            AppDropdownMenu(
                expanded = suiteMenuExpanded,
                onDismiss = { suiteMenuExpanded = false },
                actions = buildList {
                    add(
                        MenuAction(
                            title = context.getString(R.string.discovery_suite_manage),
                            onClick = onSuiteClick
                        )
                    )
                    // C1（2026-10-09）：胶囊菜单补「添加控件」——直达编辑器（deep-link），把
                    // 「发现页→管理列表→详情→＋→编辑器」4 跳压到 2 跳。无套件时不展示（无宿主可加）。
                    if (hasSuite) {
                        add(
                            MenuAction(
                                title = context.getString(R.string.discovery_suite_add_widget),
                                onClick = onAddWidget
                            )
                        )
                    }
                    suites.forEach { suite ->
                        val isCurrent = suite.id == selectedSuiteId
                        add(
                            MenuAction(
                                title = if (isCurrent) "当前 ${suite.displayName}" else suite.displayName,
                                checked = if (isCurrent) true else null,
                                onClick = { onSuiteSelect(suite) }
                            )
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun SearchGlyph(color: Color) {
    androidx.compose.foundation.Canvas(modifier = Modifier.size(21.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.4.dp.toPx())
        drawCircle(
            color = color,
            radius = 6.2.dp.toPx(),
            center = androidx.compose.ui.geometry.Offset(9.dp.toPx(), 9.dp.toPx()),
            style = stroke
        )
        drawLine(
            color = color,
            start = androidx.compose.ui.geometry.Offset(14.2.dp.toPx(), 14.2.dp.toPx()),
            end = androidx.compose.ui.geometry.Offset(19.dp.toPx(), 19.dp.toPx()),
            strokeWidth = 2.4.dp.toPx()
        )
    }
}

/**
 * 套件空态（统一走共享 [EmptyStatePlaceholder]，ui-standards/components.md §六 归口）。
 * 主操作为「一键生成套件」，次操作为「手动创建 / 编辑套件」——直接回答"怎么开始"。
 */
@Composable
private fun DiscoverySuiteEmptyState(
    title: String,
    summary: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit
) {
    EmptyStatePlaceholder(
        icon = Icons.Filled.Widgets,
        title = title,
        subtitle = summary,
        primaryAction = EmptyStateAction(primaryLabel, onPrimary),
        secondaryActions = listOf(EmptyStateAction(secondaryLabel, onSecondary)),
        modifier = Modifier.fillMaxSize()
    )
}

/**
 * 一键生成的进度面板（生成中替换空态显示）。
 * 取色走 [AppUiTokens] 设置族直色（非 M3 派生色），与空态同族。
 */
@Composable
internal fun StarterSuiteProgressPanel(
    progress: StarterSuiteProgress?,
    onCancel: () -> Unit
) {
    val palette = AppUiTokens.settingPalette()
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(36.dp),
            color = palette.accent,
            strokeWidth = 3.dp
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (progress == null) {
                LocalContext.current.getString(R.string.discovery_suite_generate_running, 0, 0)
            } else {
                LocalContext.current.getString(
                    R.string.discovery_suite_generate_running,
                    progress.done,
                    progress.total
                )
            },
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            color = palette.secondaryText
        )
        Spacer(modifier = Modifier.height(20.dp))
        EmptyStatePlaceholderSecondaryButton(
            label = LocalContext.current.getString(R.string.cancel),
            onClick = onCancel
        )
    }
}

@Composable
private fun EmptyStatePlaceholderSecondaryButton(label: String, onClick: () -> Unit) {
    val palette = AppUiTokens.settingPalette()
    Surface(
        onClick = onClick,
        shape = AppShapes.Button,
        color = Color(palette.row),
        contentColor = palette.primaryText,
        tonalElevation = 0.dp
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverySuiteWidgetSection(
    widget: DiscoverySuiteWidget,
    books: List<SearchBook>,
    rankedBooks: Map<String, List<SearchBook>>,
    isLoading: Boolean,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    onTagClick: (DiscoverySuiteWidgetTarget) -> Unit,
    onRefreshWidget: (DiscoverySuiteWidget) -> Unit,
    onHorizontalLoadMore: (DiscoverySuiteWidget) -> Unit,
    onRankedLoadMore: (DiscoverySuiteWidget, DiscoverySuiteWidgetTarget) -> Unit,
    onLongPress: () -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val context = LocalContext.current
    val palette = renderConfig.palette
    val showTitle = widget.type == DiscoverySuiteWidgetType.RandomBooks.value
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // C3（2026-10-09）：控件区块长按 → 编辑/上移/下移/删除（不改控件内部手势，
            // 仅承接落在区块空白处的长按）
            .combinedClickable(onClick = {}, onLongClick = onLongPress)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        if (showTitle) {
            Text(
                text = widget.displayTitle(context),
                fontSize = MaterialTheme.typography.headlineSmallX.fontSize,
                fontWeight = FontWeight.SemiBold,
                fontFamily = palette.titleFontFamily,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        when {
            widget.type == DiscoverySuiteWidgetType.TagBar.value -> {
                if (widget.targets.isEmpty()) {
                    Text(
                        text = LocalContext.current.getString(R.string.discovery_suite_widget_pending),
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        fontFamily = palette.bodyFontFamily,
                        color = palette.secondaryText
                    )
                } else {
                    DiscoverySuiteTagBarWidget(
                        widget = widget,
                        renderConfig = renderConfig,
                        onTagClick = onTagClick
                    )
                }
            }
            widget.type == DiscoverySuiteWidgetType.RankButtons.value -> {
                if (widget.targets.isEmpty()) {
                    Text(
                        text = LocalContext.current.getString(R.string.discovery_suite_widget_pending),
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        fontFamily = palette.bodyFontFamily,
                        color = palette.secondaryText
                    )
                } else {
                    DiscoverySuiteRankButtonsWidget(
                        widget = widget,
                        renderConfig = renderConfig,
                        onTagClick = onTagClick
                    )
                }
            }
            widget.type == DiscoverySuiteWidgetType.RankedList.value -> {
                if (widget.targets.isEmpty()) {
                    Text(
                        text = LocalContext.current.getString(R.string.discovery_suite_widget_pending),
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        fontFamily = palette.bodyFontFamily,
                        color = palette.secondaryText
                    )
                } else if (isLoading && rankedBooks.isEmpty()) {
                    Text(
                        text = LocalContext.current.getString(R.string.discovery_suite_widget_loading),
                        fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                        fontFamily = palette.bodyFontFamily,
                        color = palette.secondaryText
                    )
                } else {
                    DiscoverySuiteRankedListWidget(
                        widget = widget,
                        rankedBooks = rankedBooks,
                        isLoading = isLoading,
                        renderConfig = renderConfig,
                        onBookClick = onBookClick,
                        onBookPreview = onBookPreview,
                        onLoadMore = { target -> onRankedLoadMore(widget, target) },
                        fragment = fragment,
                        lifecycle = lifecycle
                    )
                }
            }
            // P5（2026-10-09 真机实测铁证）：原实现把「已配好书源与标签、但源站没加载出书」与
            // 「压根没配置」共用同一句 pending 文案 ⇒ 用户以为配置丢了（实测 targets 明明有值）。
            // 现三支合一，文案归类交给纯函数 suiteWidgetEmptyText（Loading/NotConfigured/NoContent），
            // 语义单源且被 JVM 单测锁定。
            books.isEmpty() -> Text(
                text = LocalContext.current.getString(
                    when (suiteWidgetEmptyText(isLoading, widget.targets.isNotEmpty())) {
                        SuiteWidgetEmptyText.Loading -> R.string.discovery_suite_widget_loading
                        SuiteWidgetEmptyText.NotConfigured -> R.string.discovery_suite_widget_pending
                        SuiteWidgetEmptyText.NoContent -> R.string.discovery_suite_widget_no_content
                    }
                ),
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                fontFamily = palette.bodyFontFamily,
                color = palette.secondaryText
            )
            widget.type == DiscoverySuiteWidgetType.HorizontalBooks.value -> DiscoverySuiteHorizontalBooksWidget(
                widget = widget,
                books = books,
                renderConfig = renderConfig,
                onBookClick = onBookClick,
                onBookPreview = onBookPreview,
                onLoadMore = { onHorizontalLoadMore(widget) },
                onRefreshClick = { onRefreshWidget(widget) },
                fragment = fragment,
                lifecycle = lifecycle
            )
            widget.type == DiscoverySuiteWidgetType.WaterfallBooks.value -> DiscoverySuiteWaterfallBooksWidget(
                widget = widget,
                books = books,
                renderConfig = renderConfig,
                onBookClick = onBookClick,
                onBookPreview = onBookPreview,
                onRefreshClick = { onRefreshWidget(widget) },
                fragment = fragment,
                lifecycle = lifecycle
            )
            else -> DiscoverySuiteRandomBooksWidget(
                widget = widget,
                books = books,
                renderConfig = renderConfig,
                onBookClick = onBookClick,
                onBookPreview = onBookPreview,
                onRefreshClick = { onRefreshWidget(widget) },
                fragment = fragment,
                lifecycle = lifecycle
            )
        }
    }
}

@Composable
private fun DiscoverySuiteWaterfallBooksWidget(
    widget: DiscoverySuiteWidget,
    books: List<SearchBook>,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    onRefreshClick: () -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val displayBooks = remember(widget.id, books) {
        books.take(WATERFALL_WIDGET_DISPLAY_COUNT)
    }
    val columns = remember(displayBooks) {
        displayBooks.withIndex().partition { it.index % 2 == 0 }.let { (left, right) ->
            listOf(left.map { it.value }, right.map { it.value })
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            columns.forEach { columnBooks ->
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    columnBooks.forEach { book ->
                        DiscoverySuiteWaterfallBookCard(
                            book = book,
                            renderConfig = renderConfig,
                            onBookClick = onBookClick,
                            onBookPreview = onBookPreview,
                            fragment = fragment,
                            lifecycle = lifecycle
                        )
                    }
                }
            }
        }
        // F23（2026-09-21）：瀑布流补「换一批」——与横排/随机推荐同款（原该控件无任何手动刷新）
        DiscoverySuiteRefreshButton(
            renderConfig = renderConfig,
            onClick = onRefreshClick
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverySuiteWaterfallBookCard(
    book: SearchBook,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val palette = renderConfig.palette
    var coverBounds by remember(book.displayKey()) { mutableStateOf<Rect?>(null) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(palette.actionRadius))
            .combinedClickable(
                onClick = { onBookClick(book) },
                onLongClick = { onBookPreview(book, coverBounds) }
            )
            .padding(bottom = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(BOOK_COVER_ASPECT_RATIO)
        ) {
            BookCoverImage(
                book = book,
                modifier = Modifier.fillMaxSize(),
                style = CoverImageView.CoverStyle.GRID,
                loadOnlyWifi = AppConfig.loadCoverOnlyWifi,
                fragment = fragment,
                lifecycle = lifecycle,
                preferThumb = true,
                fillBounds = true,
                onBoundsChanged = { coverBounds = it }
            )
        }
        Text(
            text = book.name,
            modifier = Modifier.padding(top = 8.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = palette.titleFontFamily,
            color = palette.primaryText
        )
        val meta = listOf(book.author, book.originName)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                modifier = Modifier.padding(top = 3.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                fontFamily = palette.bodyFontFamily,
                color = palette.secondaryText
            )
        }
    }
}

@Composable
private fun DiscoverySuiteHorizontalBooksWidget(
    widget: DiscoverySuiteWidget,
    books: List<SearchBook>,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    onLoadMore: () -> Unit,
    onRefreshClick: () -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val rowState = rememberLazyListState()
    val displayBooks = remember(widget.id, books) {
        books.take(HORIZONTAL_WIDGET_MAX_RENDER_COUNT)
    }
    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisibleIndex = rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            displayBooks.isNotEmpty() && lastVisibleIndex >= displayBooks.lastIndex - 4
        }
    }
    LaunchedEffect(shouldLoadMore, displayBooks.size) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        LazyRow(
            state = rowState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 0.dp, end = 8.dp)
        ) {
            itemsIndexed(
                items = displayBooks,
                key = { _, book -> "${widget.id}|${book.suiteStableKey()}" }
            ) { _, book ->
                DiscoverySuiteCoverBookItem(
                    book = book,
                    rank = null,
                    modifier = Modifier.width(74.dp),
                    renderConfig = renderConfig,
                    onBookClick = onBookClick,
                    onBookPreview = onBookPreview,
                    fragment = fragment,
                    lifecycle = lifecycle
                )
            }
        }
        // F23（2026-09-21）：横排补「换一批」——复用随机推荐同款按钮/链路/文案（原仅随机推荐有，
        // 同页同动词能力不一致：用户想换掉这批只能整页下拉全刷，或滑动只能追加不能替换）
        DiscoverySuiteRefreshButton(
            renderConfig = renderConfig,
            onClick = onRefreshClick
        )
    }
}

@Composable
private fun DiscoverySuiteRandomBooksWidget(
    widget: DiscoverySuiteWidget,
    books: List<SearchBook>,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    onRefreshClick: () -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val displayBooks = remember(widget.id, books) {
        books.take(RANDOM_WIDGET_DISPLAY_COUNT)
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        DiscoverySuiteCoverGrid(
            books = displayBooks,
            maxCount = RANDOM_WIDGET_DISPLAY_COUNT,
            rankStart = null,
            renderConfig = renderConfig,
            onBookClick = onBookClick,
            onBookPreview = onBookPreview,
            fragment = fragment,
            lifecycle = lifecycle
        )
        DiscoverySuiteRefreshButton(
            renderConfig = renderConfig,
            onClick = onRefreshClick
        )
    }
}

@Composable
private fun DiscoverySuiteTagBarWidget(
    widget: DiscoverySuiteWidget,
    renderConfig: BookshelfListRenderConfig,
    onTagClick: (DiscoverySuiteWidgetTarget) -> Unit
) {
    val palette = renderConfig.palette
    val radiusPx = with(LocalDensity.current) { palette.actionRadius.toPx() }
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(end = 8.dp)
    ) {
        items(
            items = widget.targets,
            key = { "${it.sourceUrl}|${it.tagUrl}" }
        ) { target ->
            Box(
                modifier = Modifier
                    .height(36.dp)
                    .appSettingPanelBackground(
                        normalColor = palette.rowColor,
                        panelImage = renderConfig.panelImage,
                        borderColor = palette.borderColor,
                        radiusPx = radiusPx
                    )
                    .clickable { onTagClick(target) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = target.title.compactTagTitle(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = MaterialTheme.typography.bodyTertiary.fontSize,
                    fontWeight = FontWeight.Medium,
                    fontFamily = palette.bodyFontFamily,
                    color = palette.primaryText
                )
            }
        }
    }
}

@Composable
private fun DiscoverySuiteRankButtonsWidget(
    widget: DiscoverySuiteWidget,
    renderConfig: BookshelfListRenderConfig,
    onTagClick: (DiscoverySuiteWidgetTarget) -> Unit
) {
    val palette = renderConfig.palette
    val radiusPx = with(LocalDensity.current) { palette.actionRadius.toPx() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        widget.targets.take(RANK_BUTTON_MAX_COUNT).chunked(3).forEach { rowTargets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowTargets.forEach { target ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .appSettingPanelBackground(
                                normalColor = palette.rowColor,
                                panelImage = renderConfig.panelImage,
                                borderColor = palette.borderColor,
                                radiusPx = radiusPx
                            )
                            .clickable { onTagClick(target) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = target.title.compactTagTitle(),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = MaterialTheme.typography.bodySecondary.fontSize,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = palette.bodyFontFamily,
                            color = palette.primaryText
                        )
                    }
                }
                repeat(3 - rowTargets.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverySuiteRankedListWidget(
    widget: DiscoverySuiteWidget,
    rankedBooks: Map<String, List<SearchBook>>,
    isLoading: Boolean,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    onLoadMore: (DiscoverySuiteWidgetTarget) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val palette = renderConfig.palette
    val targets = remember(widget.targets) {
        widget.targets
            .filter { it.sourceUrl.isNotBlank() && it.tagUrl.isNotBlank() }
            .take(RANKED_LIST_MAX_TARGET_COUNT)
    }
    if (targets.isEmpty()) return
    var selectedTargetIndex by remember(widget.id, targets) { mutableStateOf(0) }
    val selectedTarget = targets[selectedTargetIndex.coerceIn(0, targets.lastIndex)]
    val selectedBooks = rankedBooks[selectedTarget.deckKey()].orEmpty()
    val pages = remember(selectedTarget.deckKey(), selectedBooks) {
        selectedBooks
            .chunked(RANKED_LIST_PAGE_BOOK_COUNT)
            .ifEmpty { listOf(emptyList()) }
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    LaunchedEffect(selectedTarget.deckKey()) {
        if (pagerState.currentPage != 0) {
            pagerState.scrollToPage(0)
        }
    }
    val shouldLoadMore by remember(selectedTarget.deckKey(), pages.size, selectedBooks.size) {
        derivedStateOf {
            selectedBooks.isNotEmpty() &&
                pagerState.currentPage >= pages.lastIndex - 2
        }
    }
    LaunchedEffect(selectedTarget.deckKey(), shouldLoadMore, pages.size, selectedBooks.size) {
        if (shouldLoadMore) {
            onLoadMore(selectedTarget)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(palette.panelRadius))
            .appSettingPanelBackground(
                normalColor = palette.rowColor,
                panelImage = renderConfig.panelImage,
                borderColor = palette.borderColor,
                radiusPx = palette.panelRadiusPx
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                contentPadding = PaddingValues(end = 10.dp)
            ) {
                itemsIndexed(
                    items = targets,
                    key = { _, target -> target.deckKey() }
                ) { index, target ->
                    val selected = index == selectedTargetIndex
                    Column(
                        modifier = Modifier
                            .clip(AppShapes.rounded(8))
                            .clickable {
                                selectedTargetIndex = index
                            }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = target.title.compactTagTitle(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = if (selected) 16.sp else 15.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            fontFamily = palette.bodyFontFamily,
                            color = if (selected) palette.primaryText else palette.secondaryText
                        )
                        Box(
                            modifier = Modifier
                                .width(if (selected) 42.dp else 0.dp)
                                .height(3.dp)
                                .clip(AppShapes.rounded(2))
                                .background(if (selected) palette.accent else Color.Transparent)
                        )
                    }
                }
            }
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .height(RANKED_LIST_ROW_HEIGHT * RANKED_LIST_PAGE_BOOK_COUNT)
        ) { page ->
            val books = pages.getOrNull(page).orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (books.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(RANKED_LIST_ROW_HEIGHT),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = LocalContext.current.getString(
                                if (isLoading) R.string.discovery_suite_widget_loading
                                else R.string.discovery_suite_widget_pending
                            ),
                            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                            fontFamily = palette.bodyFontFamily,
                            color = palette.secondaryText
                        )
                    }
                } else {
                    books.forEachIndexed { index, book ->
                        DiscoverySuiteRankedListBookRow(
                            rank = page * RANKED_LIST_PAGE_BOOK_COUNT + index + 1,
                            book = book,
                            renderConfig = renderConfig,
                            onBookClick = onBookClick,
                            onBookPreview = onBookPreview,
                            fragment = fragment,
                            lifecycle = lifecycle
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverySuiteRankedListBookRow(
    rank: Int,
    book: SearchBook,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val palette = renderConfig.palette
    var coverBounds by remember(book.displayKey()) { mutableStateOf<Rect?>(null) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RANKED_LIST_ROW_HEIGHT)
            .clip(RoundedCornerShape(palette.actionRadius))
            .combinedClickable(
                onClick = { onBookClick(book) },
                onLongClick = { onBookPreview(book, coverBounds) }
            )
            .padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = rank.toString(),
            modifier = Modifier.width(32.dp),
            fontSize = if (rank <= 3) 25.sp else 23.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = palette.titleFontFamily,
            color = if (rank <= 3) palette.accent else palette.primaryText.copy(alpha = 0.88f)
        )
        Box(
                modifier = Modifier
                    .width(40.dp)
                    .aspectRatio(BOOK_COVER_ASPECT_RATIO)
                    .onGloballyPositioned { coordinates ->
                        coverBounds = coordinates.boundsInRoot()
                    }
        ) {
            BookCoverImage(
                book = book,
                modifier = Modifier.fillMaxSize(),
                style = CoverImageView.CoverStyle.COMPACT,
                loadOnlyWifi = AppConfig.loadCoverOnlyWifi,
                fragment = fragment,
                lifecycle = lifecycle,
                preferThumb = true,
                fillBounds = true
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = book.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = MaterialTheme.typography.bodySecondary.fontSize,
                fontWeight = FontWeight.SemiBold,
                fontFamily = palette.titleFontFamily,
                color = palette.primaryText
            )
            val meta = listOf(book.author, book.originName, book.latestChapterTitle.orEmpty())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    modifier = Modifier.padding(top = 3.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    fontFamily = palette.bodyFontFamily,
                    color = palette.secondaryText
                )
            }
        }
    }
}

@Composable
private fun DiscoverySuiteCoverGrid(
    books: List<SearchBook>,
    maxCount: Int,
    rankStart: Int?,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val displayBooks = books.take(maxCount)
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        displayBooks.chunked(3).forEachIndexed { rowIndex, rowBooks ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                rowBooks.forEachIndexed { columnIndex, book ->
                    val rank = rankStart?.plus(rowIndex * 3 + columnIndex)
                    DiscoverySuiteFlippingCoverBookItem(
                        book = book,
                        rank = rank,
                        modifier = Modifier.weight(1f),
                        renderConfig = renderConfig,
                        onBookClick = onBookClick,
                        onBookPreview = onBookPreview,
                        fragment = fragment,
                        lifecycle = lifecycle
                    )
                }
                repeat(3 - rowBooks.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DiscoverySuiteFlippingCoverBookItem(
    book: SearchBook,
    rank: Int?,
    modifier: Modifier = Modifier,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    var frontBook by remember { mutableStateOf(book) }
    var backBook by remember { mutableStateOf<SearchBook?>(null) }
    val rotation = remember { Animatable(0f) }
    val cameraDistance = LocalDensity.current.density * 18f
    LaunchedEffect(book.displayKey()) {
        if (frontBook.displayKey() == book.displayKey()) {
            return@LaunchedEffect
        }
        if (AppConfig.isEInkMode) {
            frontBook = book
            backBook = null
            rotation.snapTo(0f)
            return@LaunchedEffect
        }
        backBook = book
        rotation.snapTo(0f)
        rotation.animateTo(
            targetValue = 180f,
            animationSpec = tween(durationMillis = 560, easing = DiscoverySuiteEmphasizedEasing)
        )
        frontBook = book
        backBook = null
        rotation.snapTo(0f)
    }
    val currentRotation = rotation.value
    val shownBook = if (currentRotation > 90f && backBook != null) backBook ?: frontBook else frontBook
    val visualRotation = if (currentRotation > 90f) currentRotation - 180f else currentRotation
    DiscoverySuiteCoverBookItem(
        book = shownBook,
        rank = rank,
        modifier = modifier.graphicsLayer {
            rotationY = visualRotation
            this.cameraDistance = cameraDistance
        },
        renderConfig = renderConfig,
        onBookClick = onBookClick,
        onBookPreview = onBookPreview,
        fragment = fragment,
        lifecycle = lifecycle
    )
}

@Composable
private fun DiscoverySuiteRefreshButton(
    renderConfig: BookshelfListRenderConfig,
    onClick: () -> Unit
) {
    val palette = renderConfig.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .appSettingPanelBackground(
                normalColor = palette.rowColor,
                panelImage = renderConfig.panelImage,
                borderColor = palette.borderColor,
                radiusPx = palette.panelRadiusPx
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = LocalContext.current.getString(R.string.discovery_suite_refresh_batch),
            fontSize = MaterialTheme.typography.bodySecondary.fontSize,
            fontWeight = FontWeight.SemiBold,
            fontFamily = palette.bodyFontFamily,
            color = palette.secondaryText
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverySuiteCoverBookItem(
    book: SearchBook,
    rank: Int?,
    modifier: Modifier = Modifier,
    renderConfig: BookshelfListRenderConfig,
    onBookClick: (SearchBook) -> Unit,
    onBookPreview: (SearchBook, Rect?) -> Unit,
    fragment: Fragment,
    lifecycle: Lifecycle
) {
    val palette = renderConfig.palette
    var coverBounds by remember(book.displayKey()) { mutableStateOf<Rect?>(null) }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .aspectRatio(BOOK_COVER_ASPECT_RATIO)
                .onGloballyPositioned { coordinates ->
                    coverBounds = coordinates.boundsInRoot()
                }
                .combinedClickable(
                    onClick = { onBookClick(book) },
                    onLongClick = { onBookPreview(book, coverBounds) }
                )
        ) {
            BookCoverImage(
                book = book,
                modifier = Modifier.fillMaxSize(),
                style = CoverImageView.CoverStyle.GRID,
                loadOnlyWifi = AppConfig.loadCoverOnlyWifi,
                fragment = fragment,
                lifecycle = lifecycle,
                preferThumb = true,
                fillBounds = true
            )
            rank?.let {
                Box(
                    modifier = Modifier
                        .padding(7.dp)
                        .size(22.dp)
                        .align(Alignment.TopStart)
                        .clip(AppShapes.rounded(8))
                        .background(Color(palette.rowColor).copy(alpha = 0.88f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = it.toString(),
                        fontSize = MaterialTheme.typography.labelSmall.fontSize,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = palette.bodyFontFamily,
                        color = palette.accent
                    )
                }
            }
        }
    }
}

private fun String.compactTagTitle(): String {
    val value = trim()
    val index = value.lastIndexOf(" - ")
    return if (index >= 0 && index + 3 < value.length) {
        value.substring(index + 3)
    } else {
        value
    }.take(12)
}

private fun SearchBook.displayKey(): String {
    return "$origin|$bookUrl|${coverUrl.orEmpty()}"
}

/**
 * 稳定的列表 item key，口径与加载侧 distinctBy { suiteDeckKey() } 完全一致：
 * bookUrl 非空用 origin|bookUrl，否则退回 origin|name|author，避免空 bookUrl 撞 key。
 * 不含 index / 可变展示字段，合并回填或去重移位时不会被 Compose 误判为新 item。
 */
private fun SearchBook.suiteStableKey(): String {
    return when {
        bookUrl.isNotBlank() -> "$origin|$bookUrl"
        author.isNotBlank() -> "$origin|$name|$author"
        else -> "$origin|$name"
    }
}

private fun BookshelfListRenderConfig.withSuiteOpacityMultiplier(
    context: Context,
    multiplier: Float
): BookshelfListRenderConfig {
    val safeMultiplier = multiplier.coerceIn(1f, 4f)
    if (safeMultiplier <= 1.001f) return this
    return copy(
        palette = palette.copy(
            rowColor = palette.rowColor.withAlphaMultiplier(safeMultiplier),
            rowPressedColor = palette.rowPressedColor.withAlphaMultiplier(safeMultiplier),
            borderColor = palette.borderColor?.withAlphaMultiplier(safeMultiplier)
        ),
        panelImage = UiCorner.panelImageDrawable(
            context = context,
            radius = palette.panelRadiusPx,
            alphaMultiplier = safeMultiplier
        )
    )
}

/** 面板透明度倍率语义（单源）：仅对已有透明度的面板生效（alpha>=255 原样返回）。
 *  F20 起被发现套件管理页复用（倍率即时预览样例），故去 private 保持单一判据。 */
internal fun Int.withAlphaMultiplier(multiplier: Float): Int {
    val alpha = android.graphics.Color.alpha(this)
    if (alpha >= 255) return this
    val nextAlpha = (alpha * multiplier).roundToInt().coerceIn(alpha, 255)
    return (this and 0x00ffffff) or (nextAlpha shl 24)
}

/**
 * 控件"空内容"时的文案归类（P5，纯函数，可 JVM 单测）。
 *
 * 背景（2026-10-09 真实源真机实测铁证）：原实现把「已配好书源与标签、但源站没加载出书」与
 * 「压根没配置」共用同一句 pending 文案 ⇒ 用户看到「将在套件编辑中配置」会以为配置丢了。
 */
internal enum class SuiteWidgetEmptyText { Loading, NotConfigured, NoContent }

internal fun suiteWidgetEmptyText(isLoading: Boolean, hasTargets: Boolean): SuiteWidgetEmptyText =
    when {
        isLoading -> SuiteWidgetEmptyText.Loading
        !hasTargets -> SuiteWidgetEmptyText.NotConfigured
        else -> SuiteWidgetEmptyText.NoContent
    }

private const val RANDOM_WIDGET_DISPLAY_COUNT = 6
private const val WATERFALL_WIDGET_DISPLAY_COUNT = 24
private const val HORIZONTAL_WIDGET_MAX_RENDER_COUNT = 72
private const val RANK_BUTTON_MAX_COUNT = 9
private const val RANKED_LIST_MAX_TARGET_COUNT = 9
private const val RANKED_LIST_PAGE_BOOK_COUNT = 4
private val RANKED_LIST_ROW_HEIGHT = 68.dp

private fun DiscoverySuiteWidget.displayTitle(context: Context): String {
    val title = title.trim()
    val addWidgetTitle = context.getString(R.string.discovery_suite_add_widget)
    if (title.isBlank() || title == addWidgetTitle) {
        return when (type) {
            DiscoverySuiteWidgetType.TagBar.value -> context.getString(R.string.discovery_suite_default_tag_bar_title)
            DiscoverySuiteWidgetType.HorizontalBooks.value -> context.getString(R.string.discovery_suite_widget_type_horizontal_books)
            DiscoverySuiteWidgetType.RankedList.value -> context.getString(R.string.discovery_suite_widget_type_ranked_list)
            DiscoverySuiteWidgetType.WaterfallBooks.value -> context.getString(R.string.discovery_suite_widget_type_waterfall_books)
            else -> context.getString(R.string.discovery_suite_default_random_title)
        }
    }
    if (type == DiscoverySuiteWidgetType.RankedList.value &&
        title == context.getString(R.string.discovery_suite_default_random_title)
    ) {
        return context.getString(R.string.discovery_suite_widget_type_ranked_list)
    }
    if (type == DiscoverySuiteWidgetType.WaterfallBooks.value &&
        title == context.getString(R.string.discovery_suite_default_random_title)
    ) {
        return context.getString(R.string.discovery_suite_widget_type_waterfall_books)
    }
    return title
}

private fun DiscoverySuiteWidgetTarget.deckKey(): String {
    return "$sourceUrl\n$tagUrl"
}

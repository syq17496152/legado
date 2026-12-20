package io.legado.app.ui.feature.folderdesktop

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.base.mainBottomBarActualHeight
import io.legado.app.base.mainBottomBarContentPadding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.rememberThemeUiPalette
import io.legado.app.lib.theme.titleTypeface
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.FolderGridSkeleton
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 文件夹页背衬色（R-10 / spec 8.3）：
 * 玻璃/半透明主题或背景图模式下 `page` 自带 alpha（背景图模式下 `Context.backgroundColor`
 * 甚至是透明），直接绘制会透出壁纸/下层网格。此时回退为 `ThemeStore` 的有效背景色
 * （不透明基色），确保文件夹卡片与展开面板不漏底。
 */
internal fun folderPageBackdrop(context: Context, page: Color): Color {
    if (page.alpha >= 1f) return page
    val opaque = Color(ThemeStore.backgroundColor(context))
    return if (opaque.alpha >= 1f) opaque else Color(context.backgroundColor)
}

/**
 * 卡片可读性下限：玻璃主题布局透明度很低时，卡片背衬不低于 60% 不透明度，
 * 避免拼图/文字与背景对比不足（spec 8.3「卡片可读性下限」）。
 */
internal fun readableSurface(themeCardColor: Int): Color {
    val color = Color(UiCorner.surfaceColor(themeCardColor))
    return if (color.alpha >= 0.6f) color else color.copy(alpha = 0.6f)
}

/**
 * 桌面文件夹网格：文件夹 + 未分组条目混排，支持长按浮起与拖拽合并。
 *
 * 手势：`clickable`（点击）+ `detectDragGesturesAfterLongPress`（长按/拖拽）；
 * 未移动松手走 `onEditFolder`/`onOpenSource`，位移超阈值走落点操作。
 * 点击文件夹不再弹小窗，而是在网格区域内展开 [FolderExpandPanel]（贴页面的大面板）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderDesktopGrid(
    items: List<FolderDesktopItem>,
    gridSize: Int,
    columns: Int,
    spacing: Dp,
    dragEnabled: Boolean,
    onOpenSource: (FolderDesktopItem.Source) -> Unit,
    onEditFolder: (FolderDesktopItem.Folder) -> Unit,
    /**
     * 条目长按（网格中未分组条目 + 展开面板成员）：交回宿主原有的长按功能
     * （书架=书籍信息、发现=书源菜单、订阅=订阅源菜单）。为空时回落到点击行为。
     */
    onLongPressSource: ((FolderDesktopItem.Source) -> Unit)? = null,
    /**
     * 长按即时气泡动作（对齐 Launcher/MIUI）：非空时在**长按时刻**立刻弹气泡，
     * 移动超过 touchSlop 气泡自动收起进入拖拽；为空时回落到松手触发 [onLongPressSource]/[onEditFolder]。
     */
    longPressActions: ((FolderDesktopItem) -> List<FolderBubbleAction>)? = null,
    /**
     * 展开面板成员长按气泡（携带父文件夹 groupKey）：为空时回落 [longPressActions]。
     * 宿主据此在成员气泡追加「移出」等文件夹上下文动作；散落源仍走 [longPressActions]。
     */
    folderMemberLongPressActions: ((String, FolderDesktopItem.Source) -> List<FolderBubbleAction>)? = null,
    /** 落点操作：宿主写库成功后通过回调交回「撤销」动作（null=不可撤销/失败）。 */
    onDrop: (FolderDropOperation, (undo: (() -> Unit)?) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    /** true=点击文件夹在当前内容区展开整页面板；false=交给 [onOpenFolder]（旧列表入口兜底）。 */
    expandInPlace: Boolean = true,
    onOpenFolder: ((FolderDesktopItem.Folder) -> Unit)? = null,
    /** 展开面板成员样式：书架/发现用大封面，订阅源用原列表小图标。 */
    expandMemberStyle: FolderMemberStyle = FolderMemberStyle.Cover,
    /**
     * 文件夹面板成员点击（携带父文件夹 key）：宿主据此记录来源文件夹，
     * 便于从详情返回时按 key 重新展开。为空时回落到 [onOpenSource]。
     */
    onOpenSourceFromFolder: ((String, FolderDesktopItem.Source) -> Unit)? = null,
    /** 折叠信号：宿主进入详情时递增，收起已展开面板。 */
    collapseSignal: Int = 0,
    /** 按 key 重新展开信号：宿主从详情返回时递增。 */
    expandKey: String? = null,
    expandSignal: Int = 0,
    /** 是否启用「边缘插入排序」（宿主按端接入；未接入保持原合并/进入行为）。 */
    reorderEnabled: Boolean = false,
    /** 文件夹自身换位开关（订阅「按类型分组」为虚拟分组，需关闭）。 */
    reorderFolders: Boolean = true,
    /** 展开面板成员排序开关（书架书籍保持原排序，关闭）。 */
    reorderMembers: Boolean = true,
    /** 顶层散落条目排序开关（书架书籍保持原排序，关闭；不影响拖入文件夹）。 */
    reorderScattered: Boolean = true,
    /** 边缘落点排序回调（仅 [reorderEnabled]=true 时触发）；宿主写库成功后经 undo 回调交回撤销动作。 */
    onReorder: ((FolderReorderRequest, (undo: (() -> Unit)?) -> Unit) -> Unit)? = null,
    /** 首次加载且无数据/无快照时为 true：渲染骨架占位，避免空态/空白误闪（已有 items 时忽略）。 */
    loading: Boolean = false,
    /** R45：文件夹封面集合 per-folder key 页面前缀（shelf/explore/rss），避免跨页同名分组串图。 */
    folderKeyPrefix: String = "folder",
    /**
     * v1.1：面板展开状态变化回调（仅在变化时上报：展开 true / 收起 false）。
     * Compose 销毁时兜底上报 false，供宿主恢复顶栏。
     */
    onPanelExpandedChange: ((Boolean) -> Unit)? = null,
    /** v1.1：面板搜索条回车回调（关键词已 trim 且非空；宿主据此带作用域启动搜索页）。 */
    onFolderSearchSubmit: ((FolderDesktopItem.Folder, String) -> Unit)? = null,
    /** v1.1：面板成员搜索匹配谓词（默认 tileText 忽略大小写包含；书架可传书名/作者）。 */
    memberSearch: ((FolderMosaicItem, String) -> Boolean)? = null,
    /** v1.1：面板搜索条提示文案（宿主传入页面既有 string）。 */
    folderSearchHint: String? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    // 防御：LazyGrid key 必须唯一（宿主数据可能有重复项），否则抛出 "Key was already used"
    val uniqueItems = remember(items) { items.distinctBy { it.key } }
    val itemsByKey = remember(uniqueItems) { uniqueItems.associateBy { it.key } }
    // R45：文件夹展示序号（仅 Folder 项占号，用于文件夹封面集合顺序模式）
    val folderOrdinalByKey = remember(uniqueItems) { folderOrdinals(uniqueItems) }
    val settingPalette = rememberAppSettingPalette()
    val themeUiPalette = rememberThemeUiPalette()
    var expandedFolder by remember { mutableStateOf<FolderDesktopItem.Folder?>(null) }
    // 退出动画期间沿用最后一次文件夹内容（AnimatedVisibility 退出帧 expanded 已为 null）
    var lastExpandedFolder by remember { mutableStateOf<FolderDesktopItem.Folder?>(null) }
    // 宿主进入详情时收起面板（避免依赖 Compose 状态/BackHandler 顺序）
    LaunchedEffect(collapseSignal) {
        if (collapseSignal > 0) expandedFolder = null
    }
    // 宿主从详情返回时按来源文件夹 key 重新展开
    LaunchedEffect(expandSignal) {
        if (expandSignal > 0) {
            expandKey?.let { key ->
                (itemsByKey[key] as? FolderDesktopItem.Folder)?.let { expandedFolder = it }
            }
        }
    }
    // 展开中的文件夹若已从最新数据消失（删除/移入回收站最后一个成员等），自动收起回到看板
    LaunchedEffect(expandedFolder?.key, itemsByKey) {
        if (FolderGrouping.shouldCollapseExpanded(expandedFolder?.key, itemsByKey.values)) {
            expandedFolder = null
        }
    }
    // v1.1：展开状态变化去重上报宿主（宿主据此隐藏/恢复顶栏）；Compose 销毁兜底恢复
    val onPanelExpandedChangeState by rememberUpdatedState(onPanelExpandedChange)
    var reportedPanelExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(expandedFolder != null) {
        val expandedNow = expandedFolder != null
        if (expandedNow != reportedPanelExpanded) {
            reportedPanelExpanded = expandedNow
            onPanelExpandedChangeState?.invoke(expandedNow)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (reportedPanelExpanded) {
                reportedPanelExpanded = false
                onPanelExpandedChangeState?.invoke(false)
            }
        }
    }
    // AC-33~36：落点写库成功后 5 秒内可撤销
    var pendingUndo by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(pendingUndo) {
        if (pendingUndo != null) {
            delay(5_000)
            pendingUndo = null
        }
    }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var dragItemSize by remember { mutableStateOf(IntSize.Zero) }
    var dragTotal by remember { mutableStateOf(Offset.Zero) }
    // 拖拽代次：归位动画只作用于本次拖拽，防止动画期间重新起拖被旧动画回写
    var dragGeneration by remember { mutableIntStateOf(0) }
    var hoverKey by remember { mutableStateOf<String?>(null) }
    // 落点区位：中心=合并/进入，边缘=插入排序
    var hoverZone by remember { mutableStateOf(FolderDropZone.Center) }
    // 长按气泡：长按时刻即出现；拖动超过 touchSlop 立即收起
    var bubbleActions by remember { mutableStateOf<List<FolderBubbleAction>>(emptyList()) }
    var bubbleAnchor by remember { mutableStateOf(IntOffset.Zero) }
    var bubbleItemSize by remember { mutableStateOf(IntSize.Zero) }
    val openLabel = stringResource(R.string.open)
    // 文件夹气泡始终以「打开」为首项（对齐桌面长按文件夹：打开 + 编辑等）
    val buildBubbleActions: (FolderDesktopItem, () -> Unit) -> List<FolderBubbleAction> =
        { target, open ->
            buildList {
                if (target is FolderDesktopItem.Folder) {
                    add(FolderBubbleAction(openLabel, onClick = open))
                }
                addAll(longPressActions?.invoke(target).orEmpty())
            }
        }
    // 网格滚动时收起长按气泡（对齐桌面：滚动即退出长按态）
    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) bubbleActions = emptyList()
    }
    val m = spacing.coerceAtLeast(2.dp)

    fun targetRects(): List<FolderDragTargetRect> = gridState.layoutInfo.visibleItemsInfo.map {
        FolderDragTargetRect(
            key = it.key.toString(),
            rect = Rect(
                left = it.offset.x.toFloat(),
                top = it.offset.y.toFloat(),
                right = (it.offset.x + it.size.width).toFloat(),
                bottom = (it.offset.y + it.size.height).toFloat(),
            ),
        )
    }

    fun resetDrag() {
        draggingKey = null
        dragOrigin = IntOffset.Zero
        dragItemSize = IntSize.Zero
        dragTotal = Offset.Zero
        hoverKey = null
        hoverZone = FolderDropZone.Center
    }

    // 主题页背衬：玻璃/半透明主题下 page 自带 alpha，直接画仍会透壁纸；
    // 半透明时回退不透明页底色（spec 8.3），确保文件夹卡片不漏底。
    val backdrop = remember(settingPalette.page) {
        folderPageBackdrop(context, settingPalette.page)
    }
    // 文件夹毛玻璃（三端共享配置）：模式在此解析一次，卡片与展开面板复用
    val glassSpec = rememberFolderGlassSpec()
    val glassMode = rememberFolderGlassMode(glassSpec)
    val glassState = remember(glassSpec, glassMode) {
        FolderGlassUiState(
            spec = glassSpec,
            mode = glassMode,
            isNight = AppConfig.isNightTheme,
        )
    }
    // A+C：Glass 模式页面根透明，直接透出主界面壁纸；无壁纸/关闭时保持不透明页底
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (glassMode == FolderGlassMode.Glass) Modifier
                else Modifier.background(backdrop)
            )
    ) {
        FolderPageGlassBackdrop(state = glassState, pageColor = settingPalette.page)
        // v1.1（AD-06）：展开期间不再组合底层网格（gridState 保留在 Grid 层），
        // 避免全屏切换时网格上移闪现/残影；收起时顶栏已即时恢复，网格按正确位置与滚动位置恢复。
        if (expandedFolder == null) {
        if (loading && uniqueItems.isEmpty()) {
            FolderGridSkeleton(
                columns = columns,
                spacing = m,
                contentPadding = mainBottomBarContentPadding(start = m, top = m, end = m, extraBottom = m),
                cardShape = RoundedCornerShape(FOLDER_CARD_CORNER_DP.dp),
                modifier = Modifier.fillMaxSize(),
            )
        } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns.coerceAtLeast(2)),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = mainBottomBarContentPadding(start = m, top = m, end = m, extraBottom = m),
            horizontalArrangement = Arrangement.spacedBy(m),
            verticalArrangement = Arrangement.spacedBy(m),
        ) {
            itemsIndexed(
                uniqueItems,
                key = { _, it -> it.key },
                // 稳定 contentType：文件夹/散落项分开复用，减少滚动时重组（性能）
                contentType = { _, it -> if (it is FolderDesktopItem.Folder) "folder" else "source" },
            ) { _, item ->
                val onItemClick: () -> Unit = {
                    // 点击条目时收起长按气泡，避免气泡残留在新页面之上
                    bubbleActions = emptyList()
                    when (item) {
                        // 文件夹：默认在当前内容区展开整页面板（不再是居中弹框）；
                        // 虚拟类型分组走宿主列表语义。
                        is FolderDesktopItem.Folder -> {
                            if (expandInPlace) {
                                expandedFolder = item
                            } else {
                                onOpenFolder?.invoke(item)
                            }
                        }

                        is FolderDesktopItem.Source -> onOpenSource(item)
                    }
                }
                val onItemLongPress: () -> Unit = {
                    when (item) {
                        is FolderDesktopItem.Folder -> onEditFolder(item)
                        is FolderDesktopItem.Source -> {
                            (onLongPressSource ?: onOpenSource).invoke(item)
                        }
                    }
                }
                FolderDesktopCard(
                    item = item,
                    gridSize = gridSize,
                    glassState = glassState,
                    folderKey = if (item is FolderDesktopItem.Folder) "$folderKeyPrefix:${item.groupKey}" else null,
                    folderIndex = folderOrdinalByKey[item.key] ?: -1,
                    dimmed = draggingKey == item.key,
                    highlighted = hoverKey == item.key && draggingKey != null,
                    // 边缘落点画插入指示条（仅当该组合真的会触发排序）
                    insertion = if (draggingKey != null && hoverKey == item.key) {
                        val dragged = draggingKey?.let { itemsByKey[it] }
                        val allowReorderHere = when {
                            dragged is FolderDesktopItem.Folder ->
                                item is FolderDesktopItem.Folder && reorderFolders
                            dragged is FolderDesktopItem.Source ->
                                item is FolderDesktopItem.Source && reorderScattered
                            else -> false
                        }
                        if (allowReorderHere) {
                            hoverZone.takeIf { it != FolderDropZone.Center }
                        } else {
                            null
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            // 禁止拖拽的宿主（如订阅按类型分组）也要保留长按原功能：
                            // 用 combinedClickable 承接点击+长按；可拖拽时由下方拖拽手势判定。
                            if (dragEnabled) Modifier.clickable(onClick = onItemClick)
                            else Modifier.combinedClickable(
                                onClick = onItemClick,
                                onLongClick = {
                                    // 不可拖拽宿主（如订阅按类型分组）同样走长按气泡
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val acts = buildBubbleActions(item) { onItemClick() }
                                    if (acts.isNotEmpty()) {
                                        val info = gridState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == item.key }
                                        bubbleAnchor = info?.offset ?: IntOffset.Zero
                                        bubbleItemSize = info?.size ?: IntSize.Zero
                                        bubbleActions = acts
                                    } else {
                                        onItemLongPress()
                                    }
                                },
                            )
                        )
                        .pointerInput(item.key, dragEnabled) {
                            if (!dragEnabled) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    val info = gridState.layoutInfo.visibleItemsInfo
                                        .firstOrNull { it.key == item.key }
                                    dragGeneration++
                                    draggingKey = item.key
                                    dragOrigin = info?.offset ?: IntOffset.Zero
                                    // 记录被拖项真实尺寸：浮起副本必须与格位同宽，
                                    // 否则 fillMaxWidth 会铺满整屏（用户反馈「拖拽阴影特别大」根因）
                                    dragItemSize = info?.size ?: IntSize.Zero
                                    dragTotal = Offset.Zero
                                    hoverKey = null
                                    hoverZone = FolderDropZone.Center
                                    // 长按已识别：先给触感，再**立即**弹出操作气泡（非模态，不抢手指）
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val acts = buildBubbleActions(item) { onItemClick() }
                                    bubbleActions = acts
                                    if (acts.isNotEmpty()) {
                                        bubbleAnchor = info?.offset ?: IntOffset.Zero
                                        bubbleItemSize = info?.size ?: IntSize.Zero
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragTotal += dragAmount
                                    // 手指真正拖动后气泡立即收起，让位给拖拽排序
                                    if (bubbleActions.isNotEmpty() &&
                                        dragTotal.getDistance() > viewConfiguration.touchSlop
                                    ) {
                                        bubbleActions = emptyList()
                                    }
                                    val finger = Offset(
                                        x = dragOrigin.x + change.position.x,
                                        y = dragOrigin.y + change.position.y,
                                    )
                                    val targets = targetRects()
                                    val hit = hitTestFolderDragTarget(finger, targets, item.key)
                                    val zone = hit?.let { key ->
                                        targets.firstOrNull { it.key == key }
                                            ?.let { resolveDropZone(finger, it.rect) }
                                    } ?: FolderDropZone.Center
                                    // HyperOS 式触感：进入新的边缘插入位时轻震一次
                                    if (hit != null && hit != hoverKey && zone != FolderDropZone.Center) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } else if (hit == hoverKey && zone != hoverZone &&
                                        zone != FolderDropZone.Center
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    hoverKey = hit
                                    hoverZone = zone
                                    // 边缘自动滚动：手指进入上下 72dp 热区时按深浅加速滚动，便于跨屏拖拽排序
                                    val viewportHeight = gridState.layoutInfo.viewportSize.height
                                    if (viewportHeight > 0) {
                                        val edge = with(density) { 72.dp.toPx() }
                                        val y = finger.y
                                        val scrollDelta = when {
                                            y < edge ->
                                                -((edge - y) / edge * 20f).coerceIn(3f, 20f)
                                            y > viewportHeight - edge ->
                                                ((y - (viewportHeight - edge)) / edge * 20f)
                                                    .coerceIn(3f, 20f)
                                            else -> 0f
                                        }
                                        if (scrollDelta != 0f) {
                                            scope.launch { gridState.scrollBy(scrollDelta) }
                                        }
                                    }
                                },
                                onDragEnd = {
                                    // 松手判定见 FolderDragState.shouldTreatAsLongPress：
                                    // 净位移取 dragTotal（按压点→松手点的累计向量，抖动往返相互抵消）；
                                    // 12dp 内直接算长按；未命中任何落点且漂移 <48dp 也算长按——
                                    // 真机长按/松手必然漂移 1~2mm，只卡 12dp 会误判成拖拽，
                                    // 表现为「卡片浮起+震动，但松手没有任何面板」。
                                    val menuSlop = with(density) { 12.dp.toPx() }
                                    val blankSlop = with(density) { 48.dp.toPx() }
                                    val treatAsLongPress = shouldTreatAsLongPress(
                                        netDistance = dragTotal.getDistance(),
                                        menuSlop = menuSlop,
                                        hasDropTarget = hoverKey != null,
                                        blankSlop = blankSlop,
                                    )
                                    if (bubbleActions.isNotEmpty()) {
                                        // 长按气泡已弹出且未拖动：保留气泡，等待用户点操作
                                        resetDrag()
                                    } else if (treatAsLongPress) {
                                        // 未接气泡的宿主保持原松手弹菜单（兜底）；已接气泡的宿主
                                        // （如内置分组无动作）不再弹任何菜单
                                        if (longPressActions == null) {
                                            when (item) {
                                                is FolderDesktopItem.Folder -> onEditFolder(item)
                                                is FolderDesktopItem.Source -> {
                                                    (onLongPressSource ?: onOpenSource).invoke(item)
                                                }
                                            }
                                        }
                                        resetDrag()
                                    } else {
                                        // 排序请求：边缘落点=相对排序；拖到空白=同类末尾。
                                        // 按拖动项类型经过宿主开关（书架书籍不排序，但仍走落点归组）
                                        val allowReorder = reorderEnabled && (when (item) {
                                            is FolderDesktopItem.Folder -> reorderFolders
                                            is FolderDesktopItem.Source -> reorderScattered
                                        })
                                        val reorder = if (allowReorder) {
                                            resolveFolderReorder(
                                                dragging = itemsByKey[item.key] ?: item,
                                                targetKey = hoverKey,
                                                itemsByKey = itemsByKey,
                                                zone = hoverZone,
                                            ) ?: if (hoverKey == null) {
                                                resolveBlankDropToEnd(itemsByKey[item.key] ?: item, uniqueItems)
                                            } else {
                                                null
                                            }
                                        } else null
                                        // spring 归位目标先取布局：回调写库会触发重建，布局信息随后可能变化
                                        val settleKey = reorder?.toKey ?: hoverKey
                                        val settleTarget = settleKey?.let { key ->
                                            gridState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key.toString() == key }
                                                ?.let {
                                                    Offset(
                                                        x = (it.offset.x - dragOrigin.x).toFloat(),
                                                        y = (it.offset.y - dragOrigin.y).toFloat(),
                                                    )
                                                }
                                        }
                                        var acted = false
                                        if (reorder != null && onReorder != null) {
                                            // 排序同样进入 5 秒撤销条：宿主写库成功后回传全量还原动作
                                            onReorder.invoke(reorder) { undo ->
                                                if (undo != null) pendingUndo = undo
                                            }
                                            acted = true
                                        } else {
                                            val operation = resolveFolderDrop(
                                                dragging = itemsByKey[item.key] ?: item,
                                                targetKey = hoverKey,
                                                itemsByKey = itemsByKey,
                                            )
                                            if (operation != null) {
                                                onDrop(operation) { undo ->
                                                    if (undo != null) pendingUndo = undo
                                                }
                                                acted = true
                                            }
                                        }
                                        if (!acted) {
                                            // 位移够但没有任何有效落点（如书架散落书不参与排序）：
                                            // 有气泡宿主重新弹回气泡，否则回落原长按菜单
                                            val acts = buildBubbleActions(item) { onItemClick() }
                                            if (acts.isNotEmpty()) {
                                                bubbleActions = acts
                                                bubbleAnchor = dragOrigin
                                                bubbleItemSize = dragItemSize
                                            } else if (longPressActions == null) {
                                                when (item) {
                                                    is FolderDesktopItem.Folder -> onEditFolder(item)
                                                    is FolderDesktopItem.Source -> {
                                                        (onLongPressSource ?: onOpenSource).invoke(item)
                                                    }
                                                }
                                            }
                                            resetDrag()
                                        } else {
                                            // HyperOS 式 spring 归位：浮起副本弹性落向目标格位（未命中则回原位）后消失
                                            val start = dragTotal
                                            val end = settleTarget ?: Offset.Zero
                                            val generation = dragGeneration
                                            scope.launch {
                                                animate(
                                                    initialValue = 0f,
                                                    targetValue = 1f,
                                                    animationSpec = spring(
                                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                                        stiffness = Spring.StiffnessMediumLow,
                                                    ),
                                                ) { fraction, _ ->
                                                    if (dragGeneration == generation) {
                                                        dragTotal = Offset(
                                                            x = start.x + (end.x - start.x) * fraction,
                                                            y = start.y + (end.y - start.y) * fraction,
                                                        )
                                                    }
                                                }
                                                if (dragGeneration == generation) resetDrag()
                                            }
                                        }
                                    }
                                },
                                onDragCancel = { resetDrag() },
                            )
                        },
                )
            }
        }
        }
        }

        val dragging = draggingKey?.let { itemsByKey[it] }
        if (dragging != null) {
            // 浮起副本按被拖项实测宽度渲染（不再 fillMaxWidth 铺满整屏）
            val floatingWidth = with(density) {
                if (dragItemSize.width > 0) dragItemSize.width.toDp() else 96.dp
            }
            // AC-38：墨水屏不使用浮起缩放，避免残影
            val floatingScale = if (AppConfig.isEInkMode) 1f else 1.03f
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = dragOrigin.x + dragTotal.x.toInt(),
                            y = dragOrigin.y + dragTotal.y.toInt(),
                        )
                    }
                    .width(floatingWidth)
                    .graphicsLayer {
                        scaleX = floatingScale
                        scaleY = floatingScale
                        alpha = 0.95f
                    },
            ) {
                FolderDesktopCard(
                    item = dragging,
                    gridSize = gridSize,
                    glassState = glassState,
                    folderKey = if (dragging is FolderDesktopItem.Folder) "$folderKeyPrefix:${dragging.groupKey}" else null,
                    folderIndex = folderOrdinalByKey[dragging.key] ?: -1,
                    floating = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 长按操作气泡：长按时刻立即出现，拖动超过 touchSlop 已在上方收起
        if (bubbleActions.isNotEmpty()) {
            FolderActionBubble(
                actions = bubbleActions,
                anchor = bubbleAnchor,
                itemSize = bubbleItemSize,
                onDismiss = { bubbleActions = emptyList() },
                // 底栏会盖在网格之上：气泡禁止进入底栏区域
                bottomInsetPx = with(density) { mainBottomBarActualHeight().toPx() }.roundToInt(),
            )
        }

        // 文件夹展开面板：贴住内容区的整页视图；成员数据按 key 从最新 items 解析，避免陈旧快照
        BackHandler(enabled = expandedFolder != null) { expandedFolder = null }
        val expanded = expandedFolder
        LaunchedEffect(expanded?.key) {
            if (expanded != null) lastExpandedFolder = expanded
        }
        // v1.1（AD-06）：全屏面板仅淡入淡出（移除缩放，避免露出边缘/状态栏空带）；
        // 退出沿用最后一次内容，避免瞬间空白
        AnimatedVisibility(
            visible = expanded != null,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
        ) {
            val fallback = expanded ?: lastExpandedFolder
            val current = fallback?.let {
                (itemsByKey[it.key] as? FolderDesktopItem.Folder) ?: it
            }
            if (current != null) {
                FolderExpandPanel(
                    folder = current,
                    columns = columns,
                    spacing = spacing,
                    glassState = glassState,
                    onItemClick = { member ->
                        val source = FolderDesktopItem.Source(
                            id = member.key,
                            label = member.tileText.orEmpty(),
                            icon = member.icon,
                            cover = member.cover,
                            tileText = member.tileText,
                        )
                        // 携带来源文件夹 key：宿主据此在详情返回时重新展开该文件夹
                        if (onOpenSourceFromFolder != null) {
                            onOpenSourceFromFolder.invoke(current.key, source)
                        } else {
                            onOpenSource(source)
                        }
                    },
                    onItemLongClick = { member ->
                        val source = FolderDesktopItem.Source(
                            id = member.key,
                            label = member.tileText.orEmpty(),
                            icon = member.icon,
                            cover = member.cover,
                            tileText = member.tileText,
                        )
                        (onLongPressSource ?: onOpenSource).invoke(source)
                    },
                    onClose = { expandedFolder = null },
                    modifier = Modifier.fillMaxSize(),
                    memberStyle = expandMemberStyle,
                    // v1.1：面板内搜索条（提示文案/成员匹配/回车搜索回调）
                    searchHint = folderSearchHint,
                    searchMatches = memberSearch,
                    onSearchSubmit = onFolderSearchSubmit?.let { submit ->
                        { query -> submit(current, query) }
                    },
                    // 面板成员优先走携带父文件夹 key 的回调（宿主可追加「移出」）；否则回落网格同源气泡
                    memberLongPressActions = if (folderMemberLongPressActions != null || longPressActions != null) {
                        { member ->
                            val source = FolderDesktopItem.Source(
                                id = member.key,
                                label = member.tileText.orEmpty(),
                                icon = member.icon,
                                cover = member.cover,
                                tileText = member.tileText,
                            )
                            folderMemberLongPressActions?.invoke(current.groupKey, source)
                                ?: longPressActions?.invoke(source)
                                ?: emptyList()
                        }
                    } else {
                        null
                    },
                    // 面板成员排序：宿主开关关闭（如书架书籍）时回落到原点击+长按菜单；
                    // 撤销条复用网格 pendingUndo（渲染在面板之上）
                    onReorderMember = onReorder?.takeIf { reorderMembers }?.let { cb ->
                        { req: FolderReorderRequest ->
                            cb(req) { undo -> if (undo != null) pendingUndo = undo }
                        }
                    },
                )
            }
        }

        // 撤销条：5 秒内可回滚本次落点/排序写库（AC-33~36）。放在面板之后渲染，
        // 保证文件夹内成员排序时撤销条不被整页面板遮住（spec 9.3 全量还原）。
        val undoAction = pendingUndo
        if (undoAction != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 24.dp,
                        end = 24.dp,
                        bottom = mainBottomBarActualHeight() + 12.dp,
                    )
                    .clip(AppShapes.Card)
                    .background(readableSurface(themeUiPalette.cardColor))
                    .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.folder_drop_done),
                    modifier = Modifier.weight(1f),
                    color = settingPalette.primaryText,
                    fontSize = 13.sp,
                )
                Text(
                    text = stringResource(R.string.folder_undo),
                    color = settingPalette.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(AppShapes.rounded(16))
                        .clickable {
                            pendingUndo = null
                            undoAction()
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderDesktopCard(
    item: FolderDesktopItem,
    gridSize: Int,
    modifier: Modifier = Modifier,
    floating: Boolean = false,
    dimmed: Boolean = false,
    highlighted: Boolean = false,
    /** 玻璃运行态：只有文件夹卡片套玻璃，散落条目保持原封面样式。 */
    glassState: FolderGlassUiState = FolderGlassUiState(),
    /** 插入排序指示：Before/After 时在对应边缘画插入条（null/中心不画）。 */
    insertion: FolderDropZone? = null,
    /** R45：文件夹封面集合 per-folder key 与展示序号。 */
    folderKey: String? = null,
    folderIndex: Int = -1,
) {
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val settingPalette = rememberAppSettingPalette()
    val coverBg = readableSurface(themeUiPalette.cardColor)
    val glassActive = glassState.mode != FolderGlassMode.Off && item is FolderDesktopItem.Folder
    // 玻璃染色取不透明页色：背景图模式下 settingPalette.page 是透明色，直接使用会混成黑色
    val glassTintColor = remember(settingPalette.page) {
        folderPageBackdrop(context, settingPalette.page)
    }
    // AD-11：文件夹卡片专用 16dp 圆角；clip/border/shadow 必须同 shape，否则浮起阴影圆角错位
    val cardShape = remember { RoundedCornerShape(FOLDER_CARD_CORNER_DP.dp) }
    // AD-10：玻璃描边/高光用白色系（按底色分档），不再复用 primaryTextColor
    val glassStroke = remember(glassTintColor) {
        Color(folderGlassStrokeColor(glassTintColor.toArgb()))
    }
    val glassHighlight = remember(glassTintColor, glassState) {
        // 取色走纯函数单源（G-02：UI 层不写 Color.White 字面量）
        Color(folderGlassHighlightColor(glassState.spec.safeLevel, glassTintColor.toArgb()))
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // 桌面图标格位统一正方形（用户反馈：文件夹必须是「四四方方」，不能是竖长方形）
                .aspectRatio(1f)
                .then(
                    // AC-38：墨水屏不画投影，避免残影
                    if (floating && !AppConfig.isEInkMode) Modifier.shadow(4.dp, cardShape)
                    else Modifier
                )
                .clip(cardShape)
                .then(
                    if (glassActive) {
                        folderGlassCardModifier(
                            state = glassState,
                            pageColor = glassTintColor,
                            glassStroke = glassStroke,
                            glassHighlight = glassHighlight,
                            shape = cardShape,
                        )
                    } else {
                        Modifier.background(coverBg)
                    }
                )
                // AC-18：拖拽中目标高亮 / 原位半透明占位
                .then(
                    if (highlighted) Modifier.border(2.dp, settingPalette.accent, cardShape)
                    else Modifier
                )
                .alpha(if (dimmed) 0.35f else 1f),
        ) {
            when (item) {
                is FolderDesktopItem.Folder -> FolderMosaic(
                    label = item.label,
                    items = item.members,
                    gridSize = gridSize,
                    customCover = item.customCover,
                    glassActive = glassActive,
                    folderKey = folderKey,
                    folderIndex = folderIndex,
                    modifier = Modifier.fillMaxSize(),
                )

                is FolderDesktopItem.Source -> {
                    val imagePath = item.cover ?: item.icon
                    if (!imagePath.isNullOrBlank()) {
                        BookCoverImage(
                            path = imagePath,
                            name = item.tileText ?: item.label,
                            author = null,
                            sourceOrigin = null,
                            modifier = Modifier.fillMaxSize(),
                            style = CoverImageView.CoverStyle.DETAIL,
                            loadOnlyWifi = false,
                            // 桌面格位为小尺寸封面：走缩略图缓存，避免大量封面全尺寸解码（9.4 性能）
                            preferThumb = true,
                            allowNameOverlay = true,
                            fillBounds = true,
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = item.tileText?.trim()?.firstOrNull()?.uppercase()
                                    ?: item.label.trim().firstOrNull()?.uppercase()
                                    ?: androidx.compose.ui.res.stringResource(io.legado.app.R.string.folder_tile_fallback),
                                color = settingPalette.secondaryText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            // 插入占位：边缘插入时在目标侧画主题色竖条，明确「将落在此处」
            if (insertion != null) {
                Box(
                    modifier = Modifier
                        .align(
                            if (insertion == FolderDropZone.Before) Alignment.CenterStart
                            else Alignment.CenterEnd
                        )
                        .padding(vertical = 10.dp, horizontal = 2.dp)
                        .width(3.dp)
                        .fillMaxHeight(0.62f)
                        .clip(AppShapes.rounded(2))
                        .background(settingPalette.accent)
                )
            }
        }
        Text(
            text = item.displayLabel(),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            color = settingPalette.primaryText,
            fontSize = 12.sp,
            fontFamily = FontFamily(context.titleTypeface()),
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            // 玻璃模式：模糊壁纸上的文字加页面色光晕，保证深浅主题都可读
            style = if (glassActive) {
                TextStyle(shadow = folderGlassLabelShadow(glassTintColor))
            } else {
                TextStyle.Default
            },
        )
    }
}

private fun FolderDesktopItem.displayLabel(): String = when (this) {
    is FolderDesktopItem.Folder -> label
    is FolderDesktopItem.Source -> label
}

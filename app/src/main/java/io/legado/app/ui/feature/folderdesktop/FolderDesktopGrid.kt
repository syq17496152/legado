package io.legado.app.ui.feature.folderdesktop

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.image.CoverImageView
import kotlinx.coroutines.delay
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
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    // 防御：LazyGrid key 必须唯一（宿主数据可能有重复项），否则抛出 "Key was already used"
    val uniqueItems = remember(items) { items.distinctBy { it.key } }
    val itemsByKey = remember(uniqueItems) { uniqueItems.associateBy { it.key } }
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
    var totalDistance by remember { mutableFloatStateOf(0f) }
    var hoverKey by remember { mutableStateOf<String?>(null) }
    // 落点区位：中心=合并/进入，边缘=插入排序
    var hoverZone by remember { mutableStateOf(FolderDropZone.Center) }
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
        totalDistance = 0f
        hoverKey = null
        hoverZone = FolderDropZone.Center
    }

    // 主题页背衬：玻璃/半透明主题下 page 自带 alpha，直接画仍会透壁纸；
    // 半透明时回退不透明页底色（spec 8.3），确保文件夹卡片不漏底。
    val backdrop = remember(settingPalette.page) {
        folderPageBackdrop(context, settingPalette.page)
    }
    Box(modifier = modifier.fillMaxSize().background(backdrop)) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns.coerceAtLeast(2)),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = mainBottomBarContentPadding(start = m, top = m, end = m, extraBottom = m),
            horizontalArrangement = Arrangement.spacedBy(m),
            verticalArrangement = Arrangement.spacedBy(m),
        ) {
            items(
                uniqueItems,
                key = { it.key },
                // 稳定 contentType：文件夹/散落项分开复用，减少滚动时重组（性能）
                contentType = { if (it is FolderDesktopItem.Folder) "folder" else "source" },
            ) { item ->
                val onItemClick: () -> Unit = {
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
                                onLongClick = onItemLongPress,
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
                                    totalDistance = 0f
                                    hoverKey = null
                                    hoverZone = FolderDropZone.Center
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    dragTotal += dragAmount
                                    totalDistance += dragAmount.getDistance()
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
                                    // 长按判定用 12dp 容差（原 touchSlop≈8px 过严，手指微动就被当成拖拽，
                                    // 导致「长按只剩拖动、原长按菜单消失」）；超过容差才算落点操作。
                                    val longPressSlop = with(density) { 12.dp.toPx() }
                                    if (totalDistance >= longPressSlop) {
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
                                        if (reorder != null && onReorder != null) {
                                            // 排序同样进入 5 秒撤销条：宿主写库成功后回传全量还原动作
                                            onReorder.invoke(reorder) { undo ->
                                                if (undo != null) pendingUndo = undo
                                            }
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
                                            }
                                        }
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
                                    } else {
                                        when (item) {
                                            is FolderDesktopItem.Folder -> onEditFolder(item)
                                            is FolderDesktopItem.Source -> {
                                                (onLongPressSource ?: onOpenSource).invoke(item)
                                            }
                                        }
                                        resetDrag()
                                    }
                                },
                                onDragCancel = { resetDrag() },
                            )
                        },
                )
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
                    floating = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 文件夹展开面板：贴住内容区的整页视图；成员数据按 key 从最新 items 解析，避免陈旧快照
        BackHandler(enabled = expandedFolder != null) { expandedFolder = null }
        val expanded = expandedFolder
        LaunchedEffect(expanded?.key) {
            if (expanded != null) lastExpandedFolder = expanded
        }
        // HyperOS 式开合连续：淡入 + 轻微缩放；退出沿用最后一次内容，避免瞬间空白
        AnimatedVisibility(
            visible = expanded != null,
            enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.94f),
            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.94f),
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
                    .clip(RoundedCornerShape(20.dp))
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
                        .clip(RoundedCornerShape(16.dp))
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
    /** 插入排序指示：Before/After 时在对应边缘画插入条（null/中心不画）。 */
    insertion: FolderDropZone? = null,
) {
    val context = LocalContext.current
    val themeUiPalette = rememberThemeUiPalette()
    val settingPalette = rememberAppSettingPalette()
    val coverBg = readableSurface(themeUiPalette.cardColor)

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
                    if (floating && !AppConfig.isEInkMode) Modifier.shadow(4.dp, AppShapes.Chip)
                    else Modifier
                )
                .clip(AppShapes.Chip)
                .background(coverBg)
                // AC-18：拖拽中目标高亮 / 原位半透明占位
                .then(
                    if (highlighted) Modifier.border(2.dp, settingPalette.accent, AppShapes.Chip)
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
                        .clip(RoundedCornerShape(2.dp))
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
        )
    }
}

private fun FolderDesktopItem.displayLabel(): String = when (this) {
    is FolderDesktopItem.Folder -> label
    is FolderDesktopItem.Source -> label
}

package io.legado.app.ui.feature.folderdesktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.base.mainBottomBarContentPadding
import io.legado.app.lib.theme.rememberThemeUiPalette
import io.legado.app.lib.theme.titleTypeface
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.image.CoverImageView
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 文件夹展开面板（三端共用）：**贴住页面内容区**的整页视图，而非居中弹框。
 *
 * 结构：顶部标题栏（左＝文件夹名，右＝关闭按钮）＋ 全量成员网格（撑满剩余高度，可滚动）。
 *
 * 主色/背景全部取既有 `AppSettingPalette` 单源（page/primaryText/secondaryText），
 * 封面容器取 `UiCorner.surfaceColor`，不引入 M3 派生色（R-10 / AD-07）。
 */
@Composable
fun FolderExpandPanel(
    folder: FolderDesktopItem.Folder,
    columns: Int,
    spacing: Dp,
    onItemClick: (FolderMosaicItem) -> Unit,
    onClose: () -> Unit,
    /** 成员长按：交回宿主原有的条目长按功能（书籍信息 / 书源菜单 / 订阅源菜单）。 */
    onItemLongClick: ((FolderMosaicItem) -> Unit)? = null,
    /** 成员拖拽排序（边缘落点触发）；为空时不启用拖拽，保持原长按行为。 */
    onReorderMember: ((FolderReorderRequest) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 成员样式：书架/发现沿用 1:1 大封面；订阅源用原列表 50dp 小图标。 */
    memberStyle: FolderMemberStyle = FolderMemberStyle.Cover,
) {
    val settingPalette = rememberAppSettingPalette()
    val themeUiPalette = rememberThemeUiPalette()
    val context = LocalContext.current
    // 面板与卡片背衬沿用网格同源策略：玻璃主题回退不透明页底色 + 卡片可读性下限（spec 8.3/8.5）
    val coverBg = readableSurface(themeUiPalette.cardColor)
    val backdrop = remember(settingPalette.page) { folderPageBackdrop(context, settingPalette.page) }
    val m = spacing.coerceAtLeast(2.dp)
    val panelGridState = rememberLazyGridState()
    // 防御：宿主数据可能含重复成员（如历史重复组标签），LazyGrid 的 key 必须唯一，否则直接崩溃
    val members = remember(folder.members) { folder.members.distinctBy { it.key } }
    val membersByKey = remember(members) { members.associateBy { it.key } }
    // 面板只产出“成员换位”请求；成员顺序写库由宿主按自身口径处理
    val reorderMember = onReorderMember

    val density = LocalDensity.current
    // 拖拽视觉状态提升到面板级：浮层、暗化、插入线需跨条目共享
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var dragSize by remember { mutableStateOf(IntSize.Zero) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var hoverKey by remember { mutableStateOf<String?>(null) }
    var hoverAfter by remember { mutableStateOf<Boolean?>(null) }
    // 成员面板内任意落点都排序：中心区按左右半区折算为插入前/后
    val insertionOf: (FolderMosaicItem) -> FolderDropZone? = { item ->
        if (hoverKey == item.key && hoverAfter != null) {
            if (hoverAfter == true) FolderDropZone.After else FolderDropZone.Before
        } else {
            null
        }
    }
    val dragStartVisual: (String, IntOffset, IntSize) -> Unit = { key, origin, size ->
        draggingKey = key
        dragOrigin = origin
        dragSize = size
        dragOffset = Offset.Zero
    }
    val hoverVisual: (String?, Boolean?) -> Unit = { key, after ->
        hoverKey = key
        hoverAfter = after
    }
    val dragEndVisual: () -> Unit = {
        draggingKey = null
        hoverKey = null
        hoverAfter = null
        dragOffset = Offset.Zero
    }

    Column(modifier = modifier.fillMaxSize().background(backdrop)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = folder.label,
                modifier = Modifier.weight(1f),
                color = settingPalette.primaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily(context.titleTypeface()),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cancel),
                    tint = settingPalette.primaryText,
                )
            }
        }
        // 网格与拖拽浮层同处一个 Box：浮层坐标直接复用网格视口坐标
        Box(modifier = Modifier.fillMaxSize()) {
            if (members.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.folder_empty),
                        color = settingPalette.secondaryText,
                        fontSize = 14.sp,
                    )
                }
            } else if (memberStyle == FolderMemberStyle.Icon) {
                // 订阅源等「源图标」宿主：沿用原列表 50dp 图标尺寸（item_rss.xml iv_icon），
                // 进入文件夹后不再把图标放大成整格封面（用户 2026-12-02 反馈）。
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(84.dp),
                    state = panelGridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = mainBottomBarContentPadding(
                        start = m,
                        top = m,
                        end = m,
                        extraBottom = m,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(m),
                    verticalArrangement = Arrangement.spacedBy(m),
                ) {
                    items(members, key = { it.key }, contentType = { "member" }) { item ->
                        FolderIconTile(
                            item = item,
                            coverBg = coverBg,
                            insertion = insertionOf(item),
                            modifier = memberDragModifier(
                                item = item,
                                members = members,
                                membersByKey = membersByKey,
                                gridState = panelGridState,
                                onReorder = reorderMember,
                                draggingKey = draggingKey,
                                onDragStartVisual = dragStartVisual,
                                onDragVisual = { dragOffset = it },
                                onHoverVisual = hoverVisual,
                                onDragEndVisual = dragEndVisual,
                                onClick = { onItemClick(item) },
                                onLongClick = onItemLongClick?.let { longClick -> { longClick(item) } },
                            ),
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns.coerceAtLeast(2)),
                    state = panelGridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = mainBottomBarContentPadding(
                        start = m,
                        top = m,
                        end = m,
                        extraBottom = m,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(m),
                    verticalArrangement = Arrangement.spacedBy(m),
                ) {
                    items(members, key = { it.key }, contentType = { "member" }) { item ->
                        FolderMemberTile(
                            item = item,
                            coverBg = coverBg,
                            insertion = insertionOf(item),
                            modifier = memberDragModifier(
                                item = item,
                                members = members,
                                membersByKey = membersByKey,
                                gridState = panelGridState,
                                onReorder = reorderMember,
                                draggingKey = draggingKey,
                                onDragStartVisual = dragStartVisual,
                                onDragVisual = { dragOffset = it },
                                onHoverVisual = hoverVisual,
                                onDragEndVisual = dragEndVisual,
                                onClick = { onItemClick(item) },
                                onLongClick = onItemLongClick?.let { longClick -> { longClick(item) } },
                            ),
                        )
                    }
                }
            }
            // HyperOS 式浮层：跟随手指的放大副本，与目标插入线配合显示落点
            val preview = draggingKey?.let { membersByKey[it] }
            if (preview != null && dragSize != IntSize.Zero) {
                val widthDp = with(density) { dragSize.width.toDp() }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (dragOrigin.x + dragOffset.x).roundToInt(),
                                (dragOrigin.y + dragOffset.y).roundToInt(),
                            )
                        }
                        .width(widthDp)
                        .shadow(10.dp, RoundedCornerShape(10.dp))
                ) {
                    if (memberStyle == FolderMemberStyle.Icon) {
                        FolderIconTile(item = preview, coverBg = coverBg)
                    } else {
                        FolderMemberTile(item = preview, coverBg = coverBg)
                    }
                }
            }
        }
    }
}

/**
 * 成员条目手势：启用排序时=点击 + 长按拖动；未启用时=原点击+长按组合，保持三端既有行为。
 *
 * 面板内任意落点都产生排序（成员之间只有排序语义）：边缘区=插入前/后，中心区按松手点
 * 相对目标中心的左右半区判定；拖到空白=移到末尾。视觉状态（浮层/暗化/插入线）提升到面板级。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun memberDragModifier(
    item: FolderMosaicItem,
    members: List<FolderMosaicItem>,
    membersByKey: Map<String, FolderMosaicItem>,
    gridState: LazyGridState,
    onReorder: ((FolderReorderRequest) -> Unit)?,
    draggingKey: String?,
    onDragStartVisual: (String, IntOffset, IntSize) -> Unit,
    onDragVisual: (Offset) -> Unit,
    onHoverVisual: (String?, Boolean?) -> Unit,
    onDragEndVisual: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
): Modifier {
    if (onReorder == null) {
        return Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
    }
    // 面板 hover 状态会触发重组；用 rememberUpdatedState 固定回调与成员快照，避免拖拽协程被重启/读到旧列表
    val reorder = onReorder
    val currentReorder by rememberUpdatedState(reorder)
    val currentMembers by rememberUpdatedState(members)
    val currentMembersByKey by rememberUpdatedState(membersByKey)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var total by remember(item.key) { mutableFloatStateOf(0f) }
    var dragAccum by remember(item.key) { mutableStateOf(Offset.Zero) }
    var hoverKey by remember(item.key) { mutableStateOf<String?>(null) }
    var hoverAfter by remember(item.key) { mutableStateOf<Boolean?>(null) }
    return Modifier
        .clickable(onClick = onClick)
        // 被拖项暗化，浮层副本跟随手指（HyperOS 式）
        .graphicsLayer { alpha = if (draggingKey == item.key) 0.35f else 1f }
        .pointerInput(item.key) {
            val slop = with(density) { 12.dp.toPx() }
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    total = 0f
                    dragAccum = Offset.Zero
                    hoverKey = null
                    hoverAfter = null
                    val info = gridState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == item.key }
                    onDragStartVisual(
                        item.key,
                        info?.offset ?: IntOffset.Zero,
                        info?.size ?: IntSize.Zero,
                    )
                    onHoverVisual(null, null)
                },
                onDrag = { change, amount ->
                    change.consume()
                    total += amount.getDistance()
                    dragAccum += amount
                    onDragVisual(dragAccum)
                    val info = gridState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == item.key }
                    val origin = info?.offset ?: IntOffset.Zero
                    val finger = Offset(origin.x + change.position.x, origin.y + change.position.y)
                    val rects = gridState.layoutInfo.visibleItemsInfo.map {
                        FolderDragTargetRect(
                            key = it.key.toString(),
                            rect = Rect(
                                it.offset.x.toFloat(),
                                it.offset.y.toFloat(),
                                (it.offset.x + it.size.width).toFloat(),
                                (it.offset.y + it.size.height).toFloat(),
                            ),
                        )
                    }
                    val hit = hitTestFolderDragTarget(finger, rects, item.key)
                    val targetRect = hit?.let { key -> rects.firstOrNull { it.key == key }?.rect }
                    val zone = targetRect?.let { resolveDropZone(finger, it) }
                        ?: FolderDropZone.Center
                    val after = targetRect?.let { resolveMemberDropAfter(zone, finger, it) }
                    if (hit != hoverKey || after != hoverAfter) {
                        hoverKey = hit
                        hoverAfter = after
                        onHoverVisual(hit, after)
                        if (hit != null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    // 上下边缘自动滚动：长文件夹可跨屏拖拽排序
                    val viewportHeight = gridState.layoutInfo.viewportSize.height
                    if (viewportHeight > 0) {
                        val edge = with(density) { 72.dp.toPx() }
                        val y = finger.y
                        val delta = when {
                            y < edge -> -((edge - y) / edge * 20f).coerceIn(3f, 20f)
                            y > viewportHeight - edge ->
                                ((y - (viewportHeight - edge)) / edge * 20f).coerceIn(3f, 20f)
                            else -> 0f
                        }
                        if (delta != 0f) scope.launch { gridState.scrollBy(delta) }
                    }
                },
                onDragEnd = {
                    val target = hoverKey
                    if (total < slop) {
                        onLongClick?.invoke()
                    } else if (target != null) {
                        val to = currentMembersByKey[target]
                        if (to != null) {
                            currentReorder(
                                FolderReorderRequest(
                                    fromKey = item.key,
                                    toKey = to.key,
                                    after = hoverAfter ?: false,
                                    isFolder = false,
                                )
                            )
                        }
                    } else {
                        // 拖到空白：移动到最后一位成员之后
                        val last = currentMembers.lastOrNull { it.key != item.key }
                        if (last != null) {
                            currentReorder(
                                FolderReorderRequest(
                                    fromKey = item.key,
                                    toKey = last.key,
                                    after = true,
                                    isFolder = false,
                                )
                            )
                        }
                    }
                    total = 0f
                    hoverKey = null
                    hoverAfter = null
                    onHoverVisual(null, null)
                    onDragEndVisual()
                },
                onDragCancel = {
                    total = 0f
                    hoverKey = null
                    hoverAfter = null
                    onHoverVisual(null, null)
                    onDragEndVisual()
                },
            )
        }
}

/** 小图标成员（订阅源）：图标固定 50dp + 名称在下方，保持与源列表一致的视觉尺寸。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderIconTile(
    item: FolderMosaicItem,
    coverBg: Color,
    insertion: FolderDropZone? = null,
    modifier: Modifier = Modifier,
) {
    val settingPalette = rememberAppSettingPalette()
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(coverBg),
        ) {
            val imagePath = item.cover ?: item.icon
            if (!imagePath.isNullOrBlank()) {
                BookCoverImage(
                    path = imagePath,
                    name = item.tileText,
                    author = null,
                    sourceOrigin = null,
                    modifier = Modifier.fillMaxSize(),
                    style = CoverImageView.CoverStyle.DETAIL,
                    loadOnlyWifi = false,
                    // 面板成员同为小尺寸：走缩略图缓存（9.4 性能）
                    preferThumb = true,
                    allowNameOverlay = true,
                    fillBounds = true,
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = item.tileText?.trim()?.firstOrNull()?.uppercase()
                            ?: stringResource(R.string.folder_tile_fallback),
                        color = settingPalette.secondaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            // 插入指示：提示成员将落在目标前/后
            if (insertion != null) {
                Box(
                    modifier = Modifier
                        .align(
                            if (insertion == FolderDropZone.Before) Alignment.CenterStart
                            else Alignment.CenterEnd
                        )
                        .padding(vertical = 4.dp, horizontal = 1.dp)
                        .width(3.dp)
                        .fillMaxHeight(0.72f)
                        .clip(RoundedCornerShape(2.dp))
                        .background(settingPalette.accent),
                )
            }
        }
        Text(
            text = item.tileText.orEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            color = settingPalette.primaryText,
            fontSize = 12.sp,
            fontFamily = FontFamily(context.titleTypeface()),
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderMemberTile(
    item: FolderMosaicItem,
    coverBg: Color,
    insertion: FolderDropZone? = null,
    modifier: Modifier = Modifier,
) {
    val settingPalette = rememberAppSettingPalette()
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().then(modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(coverBg),
        ) {
            val imagePath = item.cover ?: item.icon
            if (!imagePath.isNullOrBlank()) {
                BookCoverImage(
                    path = imagePath,
                    name = item.tileText,
                    author = null,
                    sourceOrigin = null,
                    modifier = Modifier.fillMaxSize(),
                    style = CoverImageView.CoverStyle.DETAIL,
                    loadOnlyWifi = false,
                    // 面板成员同为小尺寸：走缩略图缓存（9.4 性能）
                    preferThumb = true,
                    allowNameOverlay = true,
                    fillBounds = true,
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = item.tileText?.trim()?.firstOrNull()?.uppercase()
                            ?: stringResource(R.string.folder_tile_fallback),
                        color = settingPalette.secondaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            // 插入指示：提示成员将落在目标前/后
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
                        .background(settingPalette.accent),
                )
            }
        }
        Text(
            text = item.tileText.orEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            color = settingPalette.primaryText,
            fontSize = 12.sp,
            fontFamily = FontFamily(context.titleTypeface()),
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

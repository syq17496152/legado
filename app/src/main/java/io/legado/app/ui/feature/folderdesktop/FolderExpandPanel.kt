package io.legado.app.ui.feature.folderdesktop

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.base.mainBottomBarActualHeight
import io.legado.app.base.mainBottomBarContentPadding
import io.legado.app.lib.theme.rememberThemeUiPalette
import io.legado.app.lib.theme.titleTypeface
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppSettingPalette
import io.legado.app.ui.widget.image.CoverImageView
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.AppSearchBarSpec
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.components.SettingsSearchBar
import kotlinx.coroutines.delay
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
    /** 成员长按即时气泡动作（非空时优先于 [onItemLongClick]，移动超 touchSlop 收起并转拖拽）。 */
    memberLongPressActions: ((FolderMosaicItem) -> List<FolderBubbleAction>)? = null,
    /** 成员拖拽排序（边缘落点触发）；为空时不启用拖拽，保持原长按行为。 */
    onReorderMember: ((FolderReorderRequest) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** 成员样式：书架/发现沿用 1:1 大封面；订阅源用原列表 50dp 小图标。 */
    memberStyle: FolderMemberStyle = FolderMemberStyle.Cover,
    /** 玻璃运行态（由宿主 FolderDesktopGrid 解析并下发）。 */
    glassState: FolderGlassUiState = FolderGlassUiState(),
    /** v1.1：面板搜索条提示文案（宿主传入页面既有 string；空时回退通用「搜索」）。 */
    searchHint: String? = null,
    /** v1.1：成员匹配谓词（默认 tileText 忽略大小写包含；书架可传书名/作者匹配）。 */
    searchMatches: ((FolderMosaicItem, String) -> Boolean)? = null,
    /** v1.1：面板搜索条回车回调（关键词已 trim 且非空；null 时不渲染搜索条）。 */
    onSearchSubmit: ((String) -> Unit)? = null,
) {
    val settingPalette = rememberAppSettingPalette()
    val themeUiPalette = rememberThemeUiPalette()
    val context = LocalContext.current
    // 面板与卡片背衬沿用网格同源策略：玻璃主题回退不透明页底色 + 卡片可读性下限（spec 8.3/8.5）
    val coverBg = readableSurface(themeUiPalette.cardColor)
    val backdrop = remember(settingPalette.page) { folderPageBackdrop(context, settingPalette.page) }
    // 面板磨砂纹理：只在面板组合时加载，网格页保持透明、不触发解码
    val frostedTexture = rememberFolderGlassTexture(glassState.spec, glassState.mode)
    val m = spacing.coerceAtLeast(2.dp)
    val panelGridState = rememberLazyGridState()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val composeView = LocalView.current
    val hostActivity = remember(composeView) {
        var ctx: Context? = composeView.context
        while (ctx is ContextWrapper && ctx !is Activity) {
            ctx = ctx.baseContext
        }
        ctx as? Activity
    }
    // v1.1：清焦点并显式收输入法（仅 clearFocus 在部分输入法下键盘不收起，如空词回车/点成员/收起面板）
    val dismissKeyboard: () -> Unit = {
        focusManager.clearFocus()
        val imm = composeView.context
            .getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(composeView.windowToken, 0)
        hostActivity?.window?.let { window ->
            WindowInsetsControllerCompat(window, window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
    }
    // IME 可见高度（>0 表示键盘展开）：用于底部留白避让与返回键先收键盘（口径同 SearchActivity）
    val imeInset = WindowInsets.ime.getBottom(density)
    // 防御：宿主数据可能含重复成员（如历史重复组标签），LazyGrid 的 key 必须唯一，否则直接崩溃
    val allMembers = remember(folder.members) { folder.members.distinctBy { it.key } }
    val membersByKey = remember(allMembers) { allMembers.associateBy { it.key } }
    // v1.1：面板内搜索状态按文件夹 key 记忆；输入实时、过滤防抖（空串立即同步），不自动聚焦
    var searchQuery by remember(folder.key) { mutableStateOf("") }
    var debouncedSearchQuery by remember(folder.key) { mutableStateOf("") }
    LaunchedEffect(searchQuery) {
        if (searchQuery.isBlank()) {
            debouncedSearchQuery = searchQuery
        } else if (searchQuery != debouncedSearchQuery) {
            delay(AppSearchBarSpec.DEBOUNCE_MS)
            debouncedSearchQuery = searchQuery
        }
    }
    val searchKeyword = debouncedSearchQuery.trim()
    val searching = searchKeyword.isNotEmpty()
    // 过滤结果保持成员原顺序；空查询原样返回 allMembers（零额外开销）
    val members = remember(allMembers, searchKeyword, searchMatches) {
        FolderDesktopSearch.filterMembers(allMembers, searchKeyword) { item, keyword ->
            searchMatches?.invoke(item, keyword)
                ?: FolderDesktopSearch.defaultMemberMatches(item, keyword)
        }
    }
    // 面板只产出“成员换位”请求；成员顺序写库由宿主按自身口径处理
    val reorderMember = onReorderMember
    // v1.1：过滤态禁用成员拖拽排序（结果非稳定全集，换位语义错误）；保留点击与长按气泡
    val activeReorder = reorderMember?.takeIf { !searching }
    // 成员网格底部留白：IME 可见时改用常规小留白，避免与底栏留白叠加成大块空白
    val gridContentPadding = if (imeInset > 0) {
        PaddingValues(start = m, top = m, end = m, bottom = m)
    } else {
        mainBottomBarContentPadding(start = m, top = m, end = m, extraBottom = m)
    }
    // v1.1：收起面板/点击成员前清焦点收键盘，避免键盘残留覆盖看板或详情
    val closePanel: () -> Unit = {
        dismissKeyboard()
        onClose()
    }
    val handleItemClick: (FolderMosaicItem) -> Unit = { item ->
        dismissKeyboard()
        onItemClick(item)
    }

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
    // 长按气泡：长按时刻立即出现；拖动超过 touchSlop 收起
    var bubbleActions by remember { mutableStateOf<List<FolderBubbleAction>>(emptyList()) }
    var bubbleAnchor by remember { mutableStateOf(IntOffset.Zero) }
    var bubbleItemSize by remember { mutableStateOf(IntSize.Zero) }
    val dismissBubble: () -> Unit = { bubbleActions = emptyList() }
    val longPressStart: (FolderMosaicItem, IntOffset, IntSize) -> Unit = { target, origin, size ->
        val acts = memberLongPressActions?.invoke(target).orEmpty()
        bubbleActions = acts
        if (acts.isNotEmpty()) {
            bubbleAnchor = origin
            bubbleItemSize = size
        }
    }
    // 面板滚动时收起气泡（对齐桌面：滚动即退出长按态）；同时收键盘腾出可视区
    LaunchedEffect(panelGridState.isScrollInProgress) {
        if (panelGridState.isScrollInProgress) {
            bubbleActions = emptyList()
            dismissKeyboard()
        }
    }
    // v1.1：过滤词变化时网格回到顶部并收起气泡（过滤结果不是稳定全集，旧滚动位置/气泡无意义）
    LaunchedEffect(searchKeyword) {
        if (searchKeyword.isNotEmpty()) {
            panelGridState.scrollToItem(0)
        }
        bubbleActions = emptyList()
    }
    // v1.1：键盘展开时系统返回先收键盘（面板收起交给 Grid 的 BackHandler），与 SearchActivity 同口径
    BackHandler(enabled = imeInset > 0) { dismissKeyboard() }

    Box(
        modifier = modifier
            .fillMaxSize()
            // 不透明页色兜底：纹理加载中/失败时面板也不会全透明
            .background(backdrop)
    ) {
        // 面板静态磨砂（纹理 + 页色 scrim）；未就绪时保留原页面底衬
        if (frostedTexture != null) {
            FolderGlassPanelFrost(
                state = glassState,
                pageColor = backdrop,
                texture = frostedTexture,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            FolderPageGlassBackdrop(state = glassState, pageColor = settingPalette.page)
        }
        FolderGlassPanelLiquid(
            state = glassState,
            tintColor = settingPalette.page,
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                // v1.1：全屏覆盖顶栏后避让状态栏；键盘弹出时收缩内容区（标题与搜索条始终可见）
                .statusBarsPadding()
                .imePadding()
        ) {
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
                style = if (glassState.mode != FolderGlassMode.Off) {
                    TextStyle(shadow = folderGlassLabelShadow(backdrop))
                } else {
                    TextStyle.Default
                },
            )
            // v1.1：成员数量（未过滤 N / 过滤中 命中/总数；纯数字不新增 i18n 键）
            Text(
                text = if (searching) "${members.size}/${allMembers.size}" else "${allMembers.size}",
                modifier = Modifier.padding(start = 8.dp),
                color = settingPalette.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
            )
            IconButton(onClick = closePanel) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cancel),
                    tint = settingPalette.primaryText,
                )
            }
        }
        // v1.1：面板内搜索条（全站统一规格 SettingsSearchBar；不自动聚焦；回车触发内容搜索）
        val submitSearch = onSearchSubmit
        if (submitSearch != null) {
            SettingsSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = searchHint ?: stringResource(R.string.search),
                onSearch = {
                    val keyword = searchQuery.trim()
                    // 空词回车只收键盘不跳转（避免误触整页搜索）；非空先收键盘再交回宿主带作用域搜索
                    dismissKeyboard()
                    if (keyword.isNotEmpty()) {
                        submitSearch(keyword)
                    }
                },
            )
        }
        // 网格与拖拽浮层同处一个 Box：浮层坐标直接复用网格视口坐标
        Box(modifier = Modifier.fillMaxSize()) {
            if (allMembers.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.folder_empty),
                        color = settingPalette.secondaryText,
                        fontSize = 14.sp,
                    )
                }
            } else if (members.isEmpty()) {
                // v1.1：过滤无命中（区别于「文件夹为空」），复用共享 RESULT 空态
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AppEmptyState(
                        kind = EmptyKind.RESULT,
                        fillMaxSize = false,
                        modifier = Modifier.padding(
                            bottom = if (imeInset > 0) 0.dp else mainBottomBarActualHeight()
                        ),
                    )
                }
            } else if (memberStyle == FolderMemberStyle.Icon) {
                // 订阅源等「源图标」宿主：沿用原列表 50dp 图标尺寸（item_rss.xml iv_icon），
                // 进入文件夹后不再把图标放大成整格封面（用户 2026-12-02 反馈）。
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(84.dp),
                    state = panelGridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = gridContentPadding,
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
                                onReorder = activeReorder,
                                draggingKey = draggingKey,
                                onDragStartVisual = dragStartVisual,
                                onDragVisual = { dragOffset = it },
                                onHoverVisual = hoverVisual,
                                onDragEndVisual = dragEndVisual,
                                onClick = { handleItemClick(item) },
                                onLongClick = onItemLongClick?.let { longClick -> { longClick(item) } },
                                memberLongPressActions = memberLongPressActions,
                                onLongPressStart = longPressStart,
                                onDismissBubble = dismissBubble,
                                isBubbleVisible = { bubbleActions.isNotEmpty() },
                            ),
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns.coerceAtLeast(2)),
                    state = panelGridState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = gridContentPadding,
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
                                onReorder = activeReorder,
                                draggingKey = draggingKey,
                                onDragStartVisual = dragStartVisual,
                                onDragVisual = { dragOffset = it },
                                onHoverVisual = hoverVisual,
                                onDragEndVisual = dragEndVisual,
                                onClick = { handleItemClick(item) },
                                onLongClick = onItemLongClick?.let { longClick -> { longClick(item) } },
                                memberLongPressActions = memberLongPressActions,
                                onLongPressStart = longPressStart,
                                onDismissBubble = dismissBubble,
                                isBubbleVisible = { bubbleActions.isNotEmpty() },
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
                        .shadow(10.dp, AppShapes.rounded(10))
                ) {
                    if (memberStyle == FolderMemberStyle.Icon) {
                        FolderIconTile(item = preview, coverBg = coverBg)
                    } else {
                        FolderMemberTile(item = preview, coverBg = coverBg)
                    }
                }
            }
            // 长按操作气泡：长按时刻立即出现，非模态；拖动/滚动时自动收起。
            // 放在网格 Box 内，坐标与 LazyGrid 的 layoutInfo 偏移同源。
            if (bubbleActions.isNotEmpty()) {
                FolderActionBubble(
                    actions = bubbleActions,
                    anchor = bubbleAnchor,
                    itemSize = bubbleItemSize,
                    onDismiss = dismissBubble,
                    // 底栏后绘制：气泡禁止进入底栏区域
                    bottomInsetPx = with(density) {
                        mainBottomBarActualHeight().toPx()
                    }.roundToInt(),
                )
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
    memberLongPressActions: ((FolderMosaicItem) -> List<FolderBubbleAction>)?,
    onLongPressStart: (FolderMosaicItem, IntOffset, IntSize) -> Unit,
    onDismissBubble: () -> Unit,
    isBubbleVisible: () -> Boolean,
): Modifier {
    val haptic = LocalHapticFeedback.current
    if (onReorder == null) {
        // 不参与排序的宿主（如书架文件夹）：长按同样立即弹气泡，松手后保留
        return Modifier.combinedClickable(
            onClick = onClick,
            onLongClick = {
                if (memberLongPressActions != null) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val info = gridState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == item.key }
                    onLongPressStart(
                        item,
                        info?.offset ?: IntOffset.Zero,
                        info?.size ?: IntSize.Zero,
                    )
                } else {
                    onLongClick?.invoke()
                }
            },
        )
    }
    // 面板 hover 状态会触发重组；用 rememberUpdatedState 固定回调与成员快照，避免拖拽协程被重启/读到旧列表
    val reorder = onReorder
    val currentReorder by rememberUpdatedState(reorder)
    val currentMembers by rememberUpdatedState(members)
    val currentMembersByKey by rememberUpdatedState(membersByKey)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var dragAccum by remember(item.key) { mutableStateOf(Offset.Zero) }
    var hoverKey by remember(item.key) { mutableStateOf<String?>(null) }
    var hoverAfter by remember(item.key) { mutableStateOf<Boolean?>(null) }
    return Modifier
        .clickable(onClick = onClick)
        // 被拖项暗化，浮层副本跟随手指（HyperOS 式）
        .graphicsLayer { alpha = if (draggingKey == item.key) 0.35f else 1f }
        .pointerInput(item.key) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    dragAccum = Offset.Zero
                    hoverKey = null
                    hoverAfter = null
                    // 长按已识别：立即浮起 + 触感 + 弹出操作气泡（非模态，不抢手指）
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val info = gridState.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == item.key }
                    onLongPressStart(
                        item,
                        info?.offset ?: IntOffset.Zero,
                        info?.size ?: IntSize.Zero,
                    )
                    onDragStartVisual(
                        item.key,
                        info?.offset ?: IntOffset.Zero,
                        info?.size ?: IntSize.Zero,
                    )
                    onHoverVisual(null, null)
                },
                onDrag = { change, amount ->
                    change.consume()
                    dragAccum += amount
                    // 真正拖动后气泡立即收起，让位给拖拽排序
                    if (isBubbleVisible() && dragAccum.getDistance() > viewConfiguration.touchSlop) {
                        onDismissBubble()
                    }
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
                    // 松手判定见 FolderDragState.shouldTreatAsLongPress：净位移用 dragAccum；
                    val net = dragAccum.getDistance()
                    // 重新弹出气泡（拖动后无有效落点时兜底；或未接气泡宿主的旧长按）
                    val showBubbleAgain = {
                        val info = gridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.key == item.key }
                        onLongPressStart(
                            item,
                            info?.offset ?: IntOffset.Zero,
                            info?.size ?: IntSize.Zero,
                        )
                    }
                    if (isBubbleVisible()) {
                        // 气泡已弹出且未拖动：保留气泡，等待用户点操作
                    } else if (net <= viewConfiguration.touchSlop) {
                        // 没有实际移动：未接气泡的宿主保持旧「松手弹菜单」
                        if (memberLongPressActions == null) onLongClick?.invoke()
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
                        } else if (memberLongPressActions != null) {
                            showBubbleAgain()
                        } else {
                            onLongClick?.invoke()
                        }
                    } else {
                        // 拖到空白：移动到最后一位成员之后；没有可落位成员则回落气泡/旧菜单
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
                        } else if (memberLongPressActions != null) {
                            showBubbleAgain()
                        } else {
                            onLongClick?.invoke()
                        }
                    }
                    dragAccum = Offset.Zero
                    hoverKey = null
                    hoverAfter = null
                    onHoverVisual(null, null)
                    onDragEndVisual()
                },
                onDragCancel = {
                    // 松手/手势取消时**保留**气泡（用户要点操作）；气泡只由拖动、点空白或滚动收起
                    dragAccum = Offset.Zero
                    hoverKey = null
                    hoverAfter = null
                    onHoverVisual(null, null)
                    onDragEndVisual()
                },
            )
        }
}

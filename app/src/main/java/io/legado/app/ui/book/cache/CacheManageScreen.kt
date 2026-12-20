package io.legado.app.ui.book.cache

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.service.kernel.VideoCacheKernel
import io.legado.app.ui.theme.bodySecondary
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.AppTabRow
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.components.ShelfListSkeleton
import io.legado.app.ui.widget.compose.AppManagementAction
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppManagementScaffold
import io.legado.app.ui.widget.compose.BookCoverImage
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.components.AppShapes
import androidx.compose.ui.draw.alpha

/**
 * 缓存管理页 Compose 实现（my-compose-full W4.1，替代 CacheManageAdapter View 列表）。
 *
 * 保真原则（红队 R2 源码穿透修正）：原页无拖拽/无多选，排序为对话框比较器方案——本 Screen 不新增拖拽，
 * 排序/过滤在宿主 applyFilters 完成后传入 [items]。任务态经 SnapshotStateMap 定向写入实现
 * 等效 PAYLOAD_TASK_STATE 局部刷新（仅读取对应 key 的 item 重组）。
 * 数据安全边界（L3）：删除/上传/恢复全部经宿主回调链（确认弹框前置），Screen 不直接触达 VM/文件。
 *
 * W2-3.6（U-P0-10）新增两件事，仍守「Screen 不触达 VM/文件」：
 * - **多选清理**：本地选择态（不跨进程/不持久化），确认后把选中条目交给宿主；宿主复用既有
 *   `deleteBookCaches`（批量删除早就在 VM 里，缺的只是入口）；
 * - **重算字数**：顶栏入口，只回调宿主（离线口径见 `OfflineWordCount`）。
 * 配色只用 `AppManagementPalette`（K1 复用既有主题色，不新增色值）。
 */
enum class CacheItemAction {
    OPEN_CHAPTERS, UPLOAD, DOWNLOAD, SELECT_SYNC, RESTORE_BOOKSHELF, DELETE, STOP_AUDIO, SELECT_SOURCE,
    /** 书源视频：开始缓存未缓存集（video-cache-and-multiep V1） */
    START_CACHE
}

@Composable
fun CacheManageScreen(
    mode: CacheManageMode,
    items: List<CacheBookItem>,
    summaryText: String,
    loading: Boolean,
    audioTaskStates: Map<String, AudioCacheTaskState>,
    webDavTaskStates: Map<String, WebDavTaskState>,
    videoTaskStates: Map<String, VideoCacheKernel.Progress> = emptyMap(),
    containerVisible: Boolean,
    onModeSwitch: (CacheManageMode) -> Unit,
    onSearch: () -> Unit,
    onSortSelect: () -> Unit,
    onContainerSelect: () -> Unit,
    onUploadAll: () -> Unit,
    onDeleteAll: () -> Unit,
    onCleanOrphan: () -> Unit,
    onRecomputeWords: () -> Unit,
    onDeleteSelected: (List<CacheBookItem>) -> Unit,
    onItemAction: (CacheBookItem, CacheItemAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette()
    val hostActivity = LocalContext.current as? androidx.activity.ComponentActivity
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf(emptySet<String>()) }
    val selectedItems = items.filter { it.groupKey in selectedKeys }
    // 删除/刷新后条目可能消失：清掉失效选择，避免底部栏显示「已选 N 本」却已无可删对象
    LaunchedEffect(items, selectionMode) {
        if (selectionMode) {
            val valid = items.mapTo(hashSetOf()) { it.groupKey }
            selectedKeys = selectedKeys.intersect(valid)
        }
    }
    AppManagementScaffold(
        title = stringResource(R.string.cache_manage_title),
        selectedCount = if (selectionMode) selectedKeys.size else 0,
        totalCount = items.size,
        palette = palette,
        onBack = { hostActivity?.finish() },
        topActions = buildList {
            add(AppManagementAction(text = stringResource(R.string.cache_manage_search_book), iconRes = R.drawable.ic_search, onClick = onSearch))
            add(AppManagementAction(text = stringResource(R.string.cache_manage_sort_title), iconRes = R.drawable.ic_baseline_sort_24, onClick = onSortSelect))
            // R7：孤立章节缓存清理（先 dry-run 预估，确认后执行）
            add(AppManagementAction(text = "清理孤立缓存", iconRes = R.drawable.ic_outline_delete, onClick = onCleanOrphan))
            // W2-3.6：按书多选清理（选择态只在页内，退出即清空）
            add(
                AppManagementAction(
                    text = stringResource(
                        if (selectionMode) R.string.cache_manage_multi_select_exit
                        else R.string.cache_manage_multi_select
                    ),
                    iconRes = R.drawable.ic_check,
                    onClick = {
                        selectionMode = !selectionMode
                        if (!selectionMode) selectedKeys = emptySet()
                    }
                )
            )
            // W2-3.6：离线字数重算（不联网；口径见 OfflineWordCount）
            add(AppManagementAction(text = stringResource(R.string.cache_manage_recompute_words), iconRes = R.drawable.ic_refresh_black_24dp, onClick = onRecomputeWords))
            if (containerVisible) {
                add(AppManagementAction(text = stringResource(R.string.s3_bucket), iconRes = R.drawable.ic_outline_cloud_24, onClick = onContainerSelect))
            }
        }
    ) { _ ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(palette.settings.page)
        ) {
            CacheModeTabs(mode = mode, onModeSwitch = onModeSwitch)
            Text(
                text = summaryText,
                color = palette.settings.secondaryText,
                fontSize = 12.sp,
                fontFamily = palette.settings.bodyFontFamily,
                // ADR-06：固定最小高度，加载完成填充摘要时不导致下方列表跳动
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 28.dp)
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )
            Box(modifier = Modifier.weight(1f)) {
                if (loading && items.isEmpty()) {
                    // ADR-06：冷启首次进入无快照时展示骨架，不再空白等待
                    ShelfListSkeleton(
                        compact = true,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (items.isEmpty() && !loading) {
                    // R22.4：缓存页空态统一走 AppEmptyState(SOURCE)
                    AppEmptyState(
                        kind = EmptyKind.SOURCE,
                        title = stringResource(R.string.cache_manage_empty, stringResource(mode.titleRes)),
                        description = null,
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 8.dp, end = 8.dp, top = 4.dp, bottom = 8.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(items, key = { it.groupKey }) { item ->
                            CacheManageListItem(
                                item = item,
                                palette = palette,
                                audioTaskStates = audioTaskStates,
                                webDavTaskStates = webDavTaskStates,
                                videoTaskStates = videoTaskStates,
                                selectionMode = selectionMode,
                                selected = item.groupKey in selectedKeys,
                                onToggleSelected = {
                                    selectedKeys = if (item.groupKey in selectedKeys) {
                                        selectedKeys - item.groupKey
                                    } else {
                                        selectedKeys + item.groupKey
                                    }
                                },
                                onAction = onItemAction
                            )
                        }
                    }
                }
            }
            if (selectionMode) {
                CacheSelectionBar(
                    selectedCount = selectedKeys.size,
                    palette = palette,
                    onExit = {
                        selectionMode = false
                        selectedKeys = emptySet()
                    },
                    onDelete = { onDeleteSelected(selectedItems) }
                )
            } else {
                CacheBatchBar(onUploadAll = onUploadAll, onDeleteAll = onDeleteAll, palette = palette)
            }
        }
    }
}

/**
 * R14（2026-12-14）Tab 归一：原自绘「10dp 轨道 + 14sp 段」已删除，
 * 改用唯一 Tab 实现 [AppTabRow]（36dp 胶囊 / 13sp / 选中实心强调色 + 反色文字）。
 */
@Composable
private fun CacheModeTabs(
    mode: CacheManageMode,
    onModeSwitch: (CacheManageMode) -> Unit
) {
    val tabs = remember {
        listOf(
            CacheManageMode.BOOK to R.string.cache_manage_books,
            CacheManageMode.AUDIO to R.string.cache_manage_audio,
            CacheManageMode.MANGA to R.string.cache_manage_manga,
            CacheManageMode.VIDEO to R.string.cache_manage_video
        )
    }
    AppTabRow(
        items = tabs.map { stringResource(it.second) },
        selectedIndex = tabs.indexOfFirst { it.first == mode },
        onSelected = { index -> onModeSwitch(tabs[index].first) },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
private fun CacheSelectionBar(
    selectedCount: Int,
    palette: AppManagementPalette,
    onExit: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(palette.settings.row))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.cache_manage_multi_selected_count, selectedCount),
            color = palette.settings.secondaryText,
            fontSize = 13.sp,
            fontFamily = palette.settings.bodyFontFamily,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = stringResource(R.string.cache_manage_multi_select_exit),
            color = palette.settings.primaryText,
            fontSize = 14.sp,
            fontFamily = palette.settings.bodyFontFamily,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .clip(AppShapes.rounded(10))
                .background(Color(palette.settings.rowPressed))
                .clickable(onClick = onExit)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.cache_manage_delete_selected),
            color = if (selectedCount > 0) palette.settings.accent else palette.settings.secondaryText.copy(alpha = 0.45f),
            fontSize = 14.sp,
            fontFamily = palette.settings.bodyFontFamily,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .clip(AppShapes.rounded(10))
                .background(Color(palette.settings.rowPressed))
                .clickable(enabled = selectedCount > 0, onClick = onDelete)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun CacheBatchBar(
    onUploadAll: () -> Unit,
    onDeleteAll: () -> Unit,
    palette: AppManagementPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(palette.settings.row))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        // W4.1：批量按钮用 Chip 风格保持与 item 动作一致（LegadoMiuixActionButton 需 Miuix 色板，管理页色板无转换）
        Text(
            text = stringResource(R.string.cache_manage_upload_all),
            color = palette.settings.accent,
            fontSize = 14.sp,
            fontFamily = palette.settings.bodyFontFamily,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .clip(AppShapes.rounded(10))
                .background(Color(palette.settings.rowPressed))
                .clickable(onClick = onUploadAll)
                .padding(vertical = 10.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.cache_manage_delete_all),
            color = palette.settings.primaryText,
            fontSize = 14.sp,
            fontFamily = palette.settings.bodyFontFamily,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .weight(1f)
                .clip(AppShapes.rounded(10))
                .background(Color(palette.settings.rowPressed))
                .clickable(onClick = onDeleteAll)
                .padding(vertical = 10.dp)
        )
    }
}

@Composable
private fun CacheManageListItem(
    item: CacheBookItem,
    palette: AppManagementPalette,
    audioTaskStates: Map<String, AudioCacheTaskState>,
    webDavTaskStates: Map<String, WebDavTaskState>,
    videoTaskStates: Map<String, VideoCacheKernel.Progress>,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelected: () -> Unit,
    onAction: (CacheBookItem, CacheItemAction) -> Unit
) {
    val context = LocalContext.current
    val audioState = item.taskStateFor(audioTaskStates)
    val webDavState = item.webDavTaskStateFor(webDavTaskStates)
    val videoProgress = videoTaskStates[item.book.bookUrl] ?: item.videoProgress
    val videoRunning = videoProgress?.running == true
    val isCaching = audioState?.active == true
    val isPaused = audioState?.status == CacheTaskStatus.PAUSED
    val webDavActive = webDavState?.active == true
    val taskLocked = isCaching || isPaused || webDavActive || videoRunning
    val hasCache = item.hasLocalCache()
    val canSync = hasCache || item.hasRemoteCache()
    val canDelete = canSync && !taskLocked

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(palette.settings.panelRadiusPx.let { (it / LocalContext.current.resources.displayMetrics.density).toInt().coerceAtLeast(1) }))
            .background(Color(palette.settings.row))
            .clickable {
                if (selectionMode) onToggleSelected() else onAction(item, CacheItemAction.OPEN_CHAPTERS)
            }
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (selectionMode) {
                // 选择指示：复用 accent/secondaryText，不新增色值（K1）
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(if (selected) palette.settings.accent else Color.Transparent)
                        .border(1.dp, palette.settings.secondaryText, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        Text(
                            text = "✓",
                            color = palette.settings.page,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
            }
            BookCoverImage(
                book = item.book,
                modifier = Modifier.size(width = 60.dp, height = 82.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.book.name,
                    color = palette.settings.primaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = palette.settings.titleFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // 源 chip（多源可点击切换）
                val multiSource = item.sourceVariants.size > 1
                Text(
                    text = if (item.sourceAvailable) item.sourceName
                    else stringResource(R.string.cache_manage_source_deleted_chip, item.sourceName),
                    color = palette.settings.secondaryText,
                    fontSize = 12.sp,
                    fontFamily = palette.settings.bodyFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .clip(AppShapes.rounded(6))
                        .background(Color(palette.settings.rowPressed))
                        .clickable(enabled = multiSource) { onAction(item, CacheItemAction.SELECT_SOURCE) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .let { if (multiSource) it else it.alpha(0.72f) }
                )
                Text(
                    text = item.cacheCountText(context),
                    color = palette.settings.primaryText,
                    fontSize = 12.sp,
                    fontFamily = palette.settings.bodyFontFamily,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    text = stringResource(item.cacheStateLabelRes()),
                    color = palette.settings.secondaryText,
                    fontSize = 11.sp,
                    fontFamily = palette.settings.bodyFontFamily
                )
            }
        }
        // 任务态行（视频/音频/WebDav 进度消息 + 暂停/继续）
        val taskMessage = when {
            videoRunning && videoProgress != null -> {
                val base = stringResource(
                    R.string.cache_manage_video_caching,
                    videoProgress.cached,
                    videoProgress.total
                )
                if (videoProgress.failed > 0) {
                    base + stringResource(R.string.cache_manage_video_failed_suffix, videoProgress.failed)
                } else {
                    base
                }
            }

            isCaching || isPaused -> audioState?.message
            webDavActive -> webDavState?.message
            else -> webDavState?.takeIf { it.status != WebDavTaskStatus.COMPLETED }?.message
                ?: audioState?.takeIf { it.status != CacheTaskStatus.COMPLETED }?.message
        }
        if (!taskMessage.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Text(
                    text = taskMessage,
                    color = palette.settings.secondaryText,
                    fontSize = 11.sp,
                    fontFamily = palette.settings.bodyFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isCaching || isPaused || videoRunning) {
                    Text(
                        text = stringResource(if (isPaused) R.string.resume else R.string.pause),
                        color = palette.settings.accent,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { onAction(item, CacheItemAction.STOP_AUDIO) }
                    )
                }
            }
        }
        // 动作按钮行（章节/缓存/同步/书架/删除）；多选态隐藏，避免与选择操作抢点击
        if (!selectionMode) {
        Row(
            modifier = Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (item.mode == CacheManageMode.VIDEO) {
                // 视频：本地缓存入口（已全部缓存则禁用）
                CacheActionChip(
                    text = stringResource(R.string.cache_manage_video_start),
                    enabled = !taskLocked && item.cachedCount < item.totalChapterCount,
                    palette = palette,
                    accent = true,
                    onClick = { onAction(item, CacheItemAction.START_CACHE) }
                )
            } else {
                CacheActionChip(
                    text = stringResource(R.string.cache_manage_chapters),
                    enabled = hasCache,
                    palette = palette,
                    accent = true,
                    onClick = { onAction(item, CacheItemAction.OPEN_CHAPTERS) }
                )
            }
            if (item.mode != CacheManageMode.VIDEO) {
                val uploadLabel = when {
                    hasCache && item.hasRemoteCache() -> stringResource(R.string.cache_manage_sync_action)
                    item.hasRemoteCache() && !hasCache -> stringResource(R.string.action_download)
                    else -> stringResource(R.string.cache_manage_upload)
                }
                CacheActionChip(
                    text = uploadLabel,
                    enabled = canSync && !taskLocked,
                    palette = palette,
                    onClick = {
                        when {
                            hasCache && item.hasRemoteCache() -> onAction(item, CacheItemAction.SELECT_SYNC)
                            item.hasRemoteCache() && !hasCache -> onAction(item, CacheItemAction.DOWNLOAD)
                            else -> onAction(item, CacheItemAction.UPLOAD)
                        }
                    }
                )
            }
            if (item.manifest != null && hasCache) {
                CacheActionChip(
                    text = stringResource(if (item.inBookshelf) R.string.cache_manage_use_cache else R.string.cache_manage_add_bookshelf),
                    enabled = true,
                    palette = palette,
                    onClick = { onAction(item, CacheItemAction.RESTORE_BOOKSHELF) }
                )
            }
            CacheActionChip(
                text = stringResource(R.string.delete),
                enabled = canDelete,
                palette = palette,
                onClick = { onAction(item, CacheItemAction.DELETE) }
            )
        }
        }
    }
}

@Composable
private fun CacheActionChip(
    text: String,
    enabled: Boolean,
    palette: AppManagementPalette,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    Text(
        text = text,
        color = when {
            !enabled -> palette.settings.secondaryText.copy(alpha = 0.45f)
            accent -> palette.settings.accent
            else -> palette.settings.primaryText
        },
        fontSize = 12.sp,
        fontFamily = palette.settings.bodyFontFamily,
        modifier = Modifier
            .clip(AppShapes.Chip)
            .background(Color(palette.settings.rowPressed))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}

// —— 状态解析（自 CacheManageAdapter 平移，保持判定语义一致） ——

private fun CacheBookItem.taskStateFor(states: Map<String, AudioCacheTaskState>): AudioCacheTaskState? {
    states[book.bookUrl]?.let { return it }
    sourceVariants.forEach { variant ->
        states[variant.book.bookUrl]?.let { return it }
        variant.taskState?.let { return it }
    }
    return taskState
}

private fun CacheBookItem.webDavTaskStateFor(states: Map<String, WebDavTaskState>): WebDavTaskState? {
    states[cacheKey]?.let { return it }
    sourceVariants.forEach { variant ->
        states[variant.cacheKey]?.let { return it }
    }
    return null
}

private fun CacheBookItem.hasLocalCache(): Boolean = localCachedCount > 0

private fun CacheBookItem.cacheStateLabelRes(): Int {
    val local = hasLocalCache()
    val remote = hasRemoteCache()
    return when {
        local && remote -> R.string.cache_manage_state_both
        local -> R.string.cache_manage_state_local
        remote -> R.string.cache_manage_state_remote
        else -> R.string.cache_manage_state_none
    }
}

private fun CacheBookItem.cacheCountText(context: android.content.Context): String {
    return buildCacheCountText(context, localCachedCount, remoteCachedCount, totalChapterCount, remoteAvailable)
}

fun CacheBookSourceVariant.cacheCountText(context: android.content.Context): String {
    return buildCacheCountText(context, localCachedCount, remoteCachedCount, totalChapterCount, remoteAvailable)
}

fun buildCacheCountText(
    context: android.content.Context,
    localCount: Int,
    remoteCount: Int,
    totalCount: Int,
    remoteAvailable: Boolean
): String {
    val parts = arrayListOf<String>()
    if (localCount > 0) {
        parts += context.getString(R.string.cache_manage_local_cached_count, localCount)
    }
    if (remoteAvailable && remoteCount > 0) {
        parts += context.getString(R.string.cache_manage_remote_cached_count, remoteCount)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        ?: context.getString(R.string.cache_manage_cached_count, localCount)
}

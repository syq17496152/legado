package io.legado.app.ui.log

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.help.log.LogRedactor
import io.legado.app.lib.theme.UiCorner
import io.legado.app.ui.theme.rowSubtitle
import io.legado.app.ui.theme.rowTitle
import io.legado.app.ui.widget.components.AppConfirmDialog
import io.legado.app.ui.widget.components.AppDropdownMenu
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.AppShapes
import io.legado.app.ui.widget.components.AppTabRow
import io.legado.app.ui.widget.components.AppTagNavRow
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.SettingsSearchBar
import io.legado.app.ui.widget.components.ShelfListSkeleton
import io.legado.app.ui.widget.compose.AppManagementCard
import io.legado.app.ui.widget.compose.AppManagementLazyColumn
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.utils.FileDoc
import java.io.File

/**
 * 日志管理中心（log-system-upgrade AD-04）：4 Tab 全屏 Compose 功能页。
 * redesign-log-manage-ui：保留 GlassTopAppBar + AppTabRow 壳；内容收口管理族单源组件
 * （SettingsSearchBar / AppTagNavRow / AppManagementLazyColumn + AppManagementCard / LegadoMiuixActionButton）。
 * 状态 owner = LogManageState（Activity 持有），Screen 纯展示 + 回调。
 */

enum class LogTab(val titleRes: Int) {
    APP(R.string.log_tab_app),
    CRASH(R.string.crash_log),
    FILES(R.string.log_tab_files),
    HEAP(R.string.log_tab_heap)
}

data class LogFileItem(
    val name: String,
    val size: Long = 0L,
    val file: File? = null,
    val doc: FileDoc? = null
)

class LogManageState {
    var tab by mutableStateOf(LogTab.APP)
    /** Rev3：首次扫描完成前为 true → 文件/日志 Tab 显示骨架，空态后置。 */
    var loading by mutableStateOf(true)
    var appLogs by mutableStateOf<List<AppLog.LogEntry>>(emptyList())
    var crashFiles by mutableStateOf<List<LogFileItem>>(emptyList())
    var logFiles by mutableStateOf<List<LogFileItem>>(emptyList())
    var heapFiles by mutableStateOf<List<LogFileItem>>(emptyList())
    var selecting by mutableStateOf(false)
    // 多选集合：应用日志按对象引用（data class equals 会误删重复内容日志），文件按 name key（目录内唯一）
    var selectedAppLogs by mutableStateOf<List<AppLog.LogEntry>>(emptyList())
    var selectedFileKeys by mutableStateOf<Set<String>>(emptySet())
    var searchKey by mutableStateOf("")
    var levelFilter by mutableStateOf<AppLog.Level?>(null)

    /** W4-5.15（R-NS-04）：模块 Tag 过滤（null = 全部） */
    var tagFilter by mutableStateOf<String?>(null)
    var showClearConfirm by mutableStateOf(false)

    /** 当前日志里出现过的 Tag（去重排序；纯 UI 过滤用，不含正文） */
    fun availableTags(): List<String> =
        appLogs.mapNotNull { it.tag?.takeIf { tag -> tag.isNotBlank() } }.distinct().sorted()

    /**
     * F190：应用日志过滤结果（关键词 + 级别 + Tag，**单一口径**）。
     * Screen 用 remember 缓存渲染，Activity 的详情翻阅用同一函数定位相邻条目——禁止两处各写一份条件。
     */
    fun filteredAppLogs(): List<AppLog.LogEntry> {
        val key = searchKey
        val level = levelFilter
        val tag = tagFilter
        return appLogs.filter { entry ->
            (level == null || entry.level == level) &&
                (tag == null || entry.tag == tag) &&
                (key.isBlank() ||
                    entry.message.contains(key, ignoreCase = true) ||
                    entry.throwable?.stackTraceToString()
                        ?.contains(key, ignoreCase = true) == true)
        }
    }
}

@Composable
fun LogManageScreen(
    state: LogManageState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onDeleteAppLogs: (List<AppLog.LogEntry>) -> Unit,
    onDeleteFiles: (List<LogFileItem>) -> Unit,
    onClearAll: () -> Unit,
    onCreateHeapDump: () -> Unit,
    onExport: () -> Unit,
    onShareFile: (LogFileItem) -> Unit,
    onViewFile: (LogFileItem) -> Unit,
    onViewAppLog: (AppLog.LogEntry) -> Unit,
    onCopyAppLog: (AppLog.LogEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette()
    val settings = palette.settings
    val rowColor = Color(settings.row)
    val context = LocalContext.current
    val panelRadiusPx = settings.panelRadiusPx
    // 面板壁纸态判定：用于 logRowBackground 单一口径（有壁纸未选中透明，无壁纸回退行色）
    val panelImage = remember(context, panelRadiusPx, settings.themeSignature) {
        UiCorner.panelImageDrawable(context, panelRadiusPx)
    }
    val panelHasWallpaper = panelImage != null

    // F190：过滤结果单源（与详情翻阅共用 LogManageState.filteredAppLogs）
    val filteredLogs = remember(state.appLogs, state.searchKey, state.levelFilter, state.tagFilter) {
        state.filteredAppLogs()
    }
    val fileItems = currentFileItems(state)

    // 切 Tab：刷新数据 + 重置选择模式（避免跨 Tab 选中集合串扰）
    LaunchedEffect(state.tab) {
        onRefresh()
        state.selecting = false
        state.selectedAppLogs = emptyList()
        state.selectedFileKeys = emptySet()
    }

    fun exitSelection() {
        state.selecting = false
        state.selectedAppLogs = emptyList()
        state.selectedFileKeys = emptySet()
    }

    val selectedCount = if (state.tab == LogTab.APP) state.selectedAppLogs.size
    else state.selectedFileKeys.size
    val totalVisible = if (state.tab == LogTab.APP) filteredLogs.size else fileItems.size

    // 全选 / 反选 / 删除所选（均按当前 Tab 语义；过滤结果与文件列表即当前可见集）
    val selectAll: () -> Unit = {
        if (state.tab == LogTab.APP) {
            state.selectedAppLogs = toggleSelectAll(
                visible = filteredLogs,
                selected = state.selectedAppLogs
            ) { a, b -> a === b }
        } else {
            state.selectedFileKeys = toggleSelectAll(
                visible = fileItems.map { it.name },
                selected = state.selectedFileKeys.toList()
            ).toSet()
        }
    }
    val invertSelection: () -> Unit = {
        if (state.tab == LogTab.APP) {
            state.selectedAppLogs = invertVisibleSelection(
                visible = filteredLogs,
                selected = state.selectedAppLogs
            ) { a, b -> a === b }
        } else {
            state.selectedFileKeys = invertVisibleSelection(
                visible = fileItems.map { it.name },
                selected = state.selectedFileKeys.toList()
            ).toSet()
        }
    }
    val deleteSelected: () -> Unit = {
        when (state.tab) {
            LogTab.APP -> onDeleteAppLogs(state.selectedAppLogs)
            else -> onDeleteFiles(fileItems.filter { it.name in state.selectedFileKeys })
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(settings.page)
    ) {
        GlassTopAppBar(
            title = if (state.selecting) stringResource(R.string.log_selected_count, selectedCount)
            else stringResource(R.string.log_manage),
            navIcon = if (state.selecting) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
            onNavClick = {
                if (state.selecting) {
                    exitSelection()
                } else {
                    onBack()
                }
            },
            actions = {
                if (!state.selecting) {
                    // 右上角规范收口（用户反馈+topbar-icon-semantics-fix）：三个竖点溢出菜单承载操作项
                    var menuExpanded by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.log_manage)
                            )
                        }
                        AppDropdownMenu(
                            expanded = menuExpanded,
                            onDismiss = { menuExpanded = false },
                            actions = listOf(
                                MenuAction(
                                    Icons.Default.Done,
                                    stringResource(R.string.log_select)
                                ) { state.selecting = true },
                                MenuAction(
                                    Icons.Default.Memory,
                                    stringResource(R.string.create_heap_dump)
                                ) { onCreateHeapDump() },
                                MenuAction(
                                    Icons.Default.SaveAlt,
                                    stringResource(R.string.log_export_logs)
                                ) { onExport() },
                                MenuAction(
                                    Icons.Default.DeleteSweep,
                                    stringResource(R.string.log_clear_all),
                                    tint = settings.danger
                                ) { state.showClearConfirm = true }
                            )
                        )
                    }
                }
            }
        )
        // R14：Tab 归一 —— 唯一 Tab 实现 AppTabRow（36dp 胶囊 / 13sp / 选中实心强调色）
        AppTabRow(
            items = LogTab.entries.map { stringResource(it.titleRes) },
            selectedIndex = state.tab.ordinal,
            onSelected = { state.tab = LogTab.entries[it] },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )
        when (state.tab) {
            LogTab.APP -> AppLogsContent(
                state = state,
                filtered = filteredLogs,
                palette = palette,
                rowColor = rowColor,
                panelHasWallpaper = panelHasWallpaper,
                onViewAppLog = onViewAppLog,
                onCopyAppLog = onCopyAppLog,
                modifier = Modifier.weight(1f)
            )
            else -> FilesContent(
                state = state,
                items = fileItems,
                palette = palette,
                rowColor = rowColor,
                panelHasWallpaper = panelHasWallpaper,
                emptyText = stringResource(R.string.log_empty_files),
                onViewFile = onViewFile,
                onShareFile = onShareFile,
                shareEnabled = state.tab == LogTab.CRASH,
                modifier = Modifier.weight(1f)
            )
        }
        // 选择模式底部操作栏（管理族底栏视觉：bottomBar 色 + 全选计数 / 反选 / 危险删除 + 导航栏 inset）
        if (state.selecting) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(settings.bottomBar))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 16.dp, top = 6.dp, end = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.select_all_count, selectedCount, totalVisible),
                    color = settings.bottomBarText,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    fontWeight = FontWeight.Medium,
                    fontFamily = settings.bodyFontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { selectAll() }.padding(vertical = 9.dp)
                )
                LegadoMiuixActionButton(
                    text = stringResource(R.string.revert_selection), palette = palette.miuix,
                    onClick = { invertSelection() }, minWidth = 72.dp, minHeight = 34.dp,
                    insidePadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
                )
                Spacer(Modifier.width(6.dp))
                LegadoMiuixActionButton(
                    text = stringResource(R.string.delete), palette = palette.miuix,
                    onClick = { deleteSelected() }, danger = true, minWidth = 72.dp, minHeight = 34.dp,
                    insidePadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
                )
            }
        }
    }

    if (state.showClearConfirm) {
        val body = stringResource(R.string.log_confirm_clear) + "\n\n" +
            stringResource(R.string.log_tab_app) + " ${state.appLogs.size} · " +
            stringResource(R.string.log_tab_files) + " ${state.logFiles.size} · " +
            stringResource(R.string.crash_log) + " ${state.crashFiles.size} · " +
            stringResource(R.string.log_tab_heap) + " ${state.heapFiles.size}"
        AppConfirmDialog(
            title = stringResource(R.string.log_clear_all),
            body = body,
            confirmText = stringResource(R.string.clear),
            destructive = true,
            onConfirm = {
                state.showClearConfirm = false
                onClearAll()
            },
            onDismiss = { state.showClearConfirm = false }
        )
    }
}

private fun currentFileItems(state: LogManageState): List<LogFileItem> = when (state.tab) {
    LogTab.CRASH -> state.crashFiles
    LogTab.FILES -> state.logFiles
    LogTab.HEAP -> state.heapFiles
    else -> emptyList()
}

// ===================== 应用日志 Tab =====================
@Composable
private fun AppLogsContent(
    state: LogManageState,
    filtered: List<AppLog.LogEntry>,
    palette: AppManagementPalette,
    rowColor: Color,
    panelHasWallpaper: Boolean,
    onViewAppLog: (AppLog.LogEntry) -> Unit,
    onCopyAppLog: (AppLog.LogEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val settings = palette.settings
    val tags = remember(state.appLogs) { state.availableTags() }
    val filterActive = state.searchKey.isNotBlank() || state.levelFilter != null || state.tagFilter != null
    // 实时刷新日志时，已选 Tag 若掉出前 8 也要保留选项，避免筛选态无回显
    val tagOptions = remember(tags, state.tagFilter) {
        val current = state.tagFilter
        val base = tags.take(8).toMutableList()
        if (!current.isNullOrBlank() && current !in base) {
            if (base.size >= 8) base.removeAt(base.lastIndex)
            base.add(0, current)
        }
        base
    }
    val levelOptions: List<AppLog.Level?> = remember { listOf(null) + AppLog.Level.entries }

    Column(modifier = modifier.fillMaxSize()) {
        // 筛选区：管理族卡片承载，搜索框 + 小药丸筛选 + 命中条
        AppManagementCard(
            palette = palette,
            insidePadding = PaddingValues(vertical = 4.dp),
            drawPanelImage = true
        ) {
            SettingsSearchBar(
                query = state.searchKey,
                onQueryChange = { state.searchKey = it },
                placeholder = stringResource(R.string.log_search_hint)
            )
            AppTagNavRow(
                items = levelOptions.map { it?.name ?: stringResource(R.string.all) },
                selectedIndices = setOf(levelOptions.indexOf(state.levelFilter).coerceAtLeast(0)),
                onSelected = { index -> state.levelFilter = levelOptions.getOrNull(index) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
            )
            if (tagOptions.isNotEmpty()) {
                val selectedTagIndex = state.tagFilter
                    ?.let { tag -> tagOptions.indexOf(tag) }
                    ?.takeIf { it >= 0 }
                AppTagNavRow(
                    items = tagOptions,
                    selectedIndices = selectedTagIndex?.let { setOf(it) } ?: emptySet(),
                    onSelected = { index ->
                        val tag = tagOptions.getOrNull(index)
                        // Tag 行不再放重复的「全部」：再点已选 Tag 即取消过滤
                        if (tag != null) {
                            state.tagFilter = if (state.tagFilter == tag) null else tag
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }
            if (filterActive) {
                // F190：命中计数 + 一键清除筛选（关键词/级别/Tag 一并复位）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 2.dp, end = 16.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            R.string.log_filter_count, filtered.size, state.appLogs.size
                        ),
                        color = settings.secondaryText,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.log_filter_clear),
                        color = settings.accent,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .clickable {
                                state.searchKey = ""
                                state.levelFilter = null
                                state.tagFilter = null
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }
        if (state.loading && state.appLogs.isEmpty()) {
            ShelfListSkeleton(
                compact = true,
                modifier = Modifier.weight(1f)
            )
        } else if (filtered.isEmpty()) {
            // R22.4：无日志 → SOURCE；有日志但被搜索/级别/Tag 过滤到空 → RESULT（不得混用文案）
            if (filterActive) {
                AppEmptyState(
                    kind = EmptyKind.RESULT,
                    modifier = Modifier.weight(1f)
                )
            } else {
                AppEmptyState(
                    kind = EmptyKind.SOURCE,
                    title = stringResource(R.string.log_empty),
                    description = null,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            AppManagementLazyColumn(
                palette = palette,
                modifier = Modifier.weight(1f)
            ) {
                items(filtered) { entry ->
                    val selected = state.selectedAppLogs.any { it === entry }
                    AppLogRow(
                        entry = entry,
                        selected = selected,
                        selecting = state.selecting,
                        rowColor = rowColor,
                        palette = palette,
                        panelHasWallpaper = panelHasWallpaper,
                        highlight = state.searchKey,
                        onClick = {
                            if (state.selecting) {
                                state.selectedAppLogs =
                                    if (selected) state.selectedAppLogs.filter { it !== entry }
                                    else state.selectedAppLogs + entry
                            } else {
                                onViewAppLog(entry)
                            }
                        },
                        onLongClick = {
                            if (!state.selecting) state.selecting = true
                            if (!selected) state.selectedAppLogs = state.selectedAppLogs + entry
                        },
                        onCopy = { onCopyAppLog(entry) }
                    )
                }
            }
        }
    }
}

@Composable
private fun AppLogRow(
    entry: AppLog.LogEntry,
    selected: Boolean,
    selecting: Boolean,
    rowColor: Color,
    palette: AppManagementPalette,
    panelHasWallpaper: Boolean,
    highlight: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopy: () -> Unit
) {
    val settings = palette.settings
    val levelColor = when (entry.level) {
        AppLog.Level.ERROR -> settings.danger
        AppLog.Level.WARN -> settings.accent
        else -> settings.secondaryText
    }
    val selectedTint = logRowBackground(
        selected = selected,
        accent = settings.accent,
        rowColor = rowColor,
        panelHasWallpaper = panelHasWallpaper
    )
    AppManagementCard(
        palette = palette, insidePadding = PaddingValues(1.dp),
        onClick = onClick, onLongClick = onLongClick
    ) {
        // 选中态在卡片壁纸之上叠加浅 accent 底（未选中不覆盖壁纸/按压态）；1dp 内缩保留卡片描边
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (selected) Modifier.background(selectedTint, AppShapes.Card)
                    else Modifier
                )
                .padding(horizontal = 15.dp, vertical = 11.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 多选模式显式勾选框（与文件类 Tab 一致：仅背景色选中态不可见）
                if (selecting) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onClick() },
                        colors = CheckboxDefaults.colors(
                            checkedColor = settings.accent,
                            uncheckedColor = settings.secondaryText
                        )
                    )
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = entry.level.name,
                            color = levelColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .background(levelColor.copy(alpha = 0.12f), AppShapes.Chip)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                        val tag = entry.tag
                        if (!tag.isNullOrBlank()) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = tag,
                                color = settings.secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatLogTime(entry.time),
                            color = settings.secondaryText,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = remember(entry.message, highlight, settings.accent) {
                            // W4-5.15：展示默认脱敏（Cookie/Token/口令值替换为 ***，原文仍保留在内存）
                            buildHighlightedMessage(
                                LogRedactor.redact(entry.message), highlight, settings.accent
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = settings.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!selecting) {
                    IconButton(onClick = onCopy) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = stringResource(R.string.log_copy_done),
                            tint = settings.secondaryText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

// ===================== 文件类 Tab =====================
@Composable
private fun FilesContent(
    state: LogManageState,
    items: List<LogFileItem>,
    palette: AppManagementPalette,
    rowColor: Color,
    panelHasWallpaper: Boolean,
    emptyText: String,
    onViewFile: (LogFileItem) -> Unit,
    onShareFile: (LogFileItem) -> Unit,
    shareEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val settings = palette.settings
    val fileIcon = when (state.tab) {
        LogTab.CRASH -> Icons.Default.BugReport
        LogTab.HEAP -> Icons.Default.Memory
        else -> Icons.Default.Description
    }
    Column(modifier = modifier.fillMaxSize()) {
        if (state.tab == LogTab.HEAP) {
            // 堆转储说明：统一卡片提示（不再裸文本压列表）
            AppManagementCard(
                palette = palette,
                insidePadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        tint = settings.secondaryText,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.log_heap_hint),
                        color = settings.secondaryText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }
        if (state.loading && items.isEmpty()) {
            ShelfListSkeleton(
                compact = true,
                modifier = Modifier.weight(1f)
            )
        } else if (items.isEmpty()) {
            // R22.4：文件类 Tab 无内容统一走 SOURCE 空态
            AppEmptyState(
                kind = EmptyKind.SOURCE,
                title = emptyText,
                description = null,
                modifier = Modifier.weight(1f)
            )
        } else {
            AppManagementLazyColumn(
                palette = palette,
                modifier = Modifier.weight(1f)
            ) {
                items(items) { item ->
                    val selected = item.name in state.selectedFileKeys
                    val cardSelected = state.selecting && selected
                    val selectedTint = logRowBackground(
                        selected = cardSelected,
                        accent = settings.accent,
                        rowColor = rowColor,
                        panelHasWallpaper = panelHasWallpaper
                    )
                    val toggleSelection = {
                        state.selectedFileKeys =
                            if (selected) state.selectedFileKeys - item.name
                            else state.selectedFileKeys + item.name
                    }
                    AppManagementCard(
                        palette = palette, insidePadding = PaddingValues(1.dp),
                        onClick = { if (state.selecting) toggleSelection() else onViewFile(item) },
                        onLongClick = {
                            state.selecting = true
                            state.selectedFileKeys = state.selectedFileKeys + item.name
                        }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (cardSelected) Modifier.background(selectedTint, AppShapes.Card)
                                    else Modifier
                                )
                                .padding(horizontal = 15.dp, vertical = 11.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // 多选模式显式勾选框（用户反馈：仅背景色选中态不可见，无法确认多选已生效）
                                if (state.selecting) {
                                    Checkbox(
                                        checked = selected,
                                        onCheckedChange = { toggleSelection() },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = settings.accent,
                                            uncheckedColor = settings.secondaryText
                                        )
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(
                                            settings.accent.copy(alpha = 0.10f),
                                            AppShapes.IconContainer
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = fileIcon,
                                        contentDescription = null,
                                        tint = settings.accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        color = settings.primaryText,
                                        fontSize = MaterialTheme.typography.rowTitle.fontSize,
                                        lineHeight = MaterialTheme.typography.rowTitle.lineHeight,
                                        fontWeight = MaterialTheme.typography.rowTitle.fontWeight,
                                        fontFamily = settings.bodyFontFamily,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = formatSize(item.size),
                                        color = settings.secondaryText,
                                        fontSize = MaterialTheme.typography.rowSubtitle.fontSize,
                                        lineHeight = MaterialTheme.typography.rowSubtitle.lineHeight,
                                        fontFamily = settings.bodyFontFamily,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                if (!state.selecting && shareEnabled && item.file != null) {
                                    IconButton(onClick = { onShareFile(item) }) {
                                        Icon(
                                            Icons.Default.Share,
                                            contentDescription = stringResource(R.string.share),
                                            tint = settings.secondaryText,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/* 纯展示逻辑已拆至 LogManageFormat.kt（G-38 单文件行数上限） */

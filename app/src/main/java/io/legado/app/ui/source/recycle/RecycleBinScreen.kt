package io.legado.app.ui.source.recycle

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.ui.widget.RoundedTagBarView
import io.legado.app.ui.widget.components.ConfirmDialog
import io.legado.app.ui.widget.components.EmptyStateAction
import io.legado.app.ui.widget.components.EmptyStatePlaceholder
import io.legado.app.ui.widget.components.ShelfListSkeleton
import io.legado.app.ui.widget.compose.AppManagementAction
import io.legado.app.ui.widget.compose.AppManagementLazyColumn
import io.legado.app.ui.widget.compose.AppManagementListRow
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementScaffold
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class RecycleBinDisplayItem(
    val id: Long,
    val key: String,
    val name: String,
    val type: String,
    val groupName: String?,
    val deletedAt: Long,
    val isSelected: Boolean
)

/**
 * 回收站页（产品化二期）。
 *
 * - 顶部分类 Tab：复用下载页 `RoundedTagBarView`，固定 8 项（全部 + 7 类，含计数）
 * - 全局搜索：由 `AppManagementScaffold` 内置 search 承载，输入即跨分类
 * - 行：类型图标 + 分组名 + 详情；还原冲突三态（覆盖/跳过/保留两者）
 * - 右上角溢出菜单：回收站设置（开关）、排序、清空、帮助
 * - 空态：操作引导 + 去书源管理快捷入口
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RecycleBinScreen(
    items: List<RecycleBinDisplayItem>,
    typeFilter: String?,
    typeCounts: Map<String, Int>,
    query: String,
    sortAsc: Boolean,
    recycleBinEnabled: Boolean,
    isLoading: Boolean,
    pendingRestoreItems: List<RecycleBinDisplayItem>,
    selectionCount: Int,
    onBack: () -> Unit,
    onTypeFilterChange: (String?) -> Unit,
    onQueryChange: (String) -> Unit,
    onSortToggle: () -> Unit,
    onRecycleBinEnabledChange: (Boolean) -> Unit,
    onOpenSourceManage: () -> Unit,
    onToggleSelect: (Int, Boolean) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onRevertSelection: () -> Unit,
    onRestoreSelection: () -> Unit,
    onDeleteSelection: () -> Unit,
    onEdit: (RecycleBinDisplayItem) -> Unit,
    onRestore: (RecycleBinDisplayItem) -> Unit,
    onDelete: (RecycleBinDisplayItem) -> Unit,
    onRestoreConflict: (SourceRecycleBinHelp.RestoreMode) -> Unit,
    onDismissRestoreConflict: () -> Unit,
    onEmptyRecycleBin: () -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = rememberAppManagementPalette()
    val listState = rememberLazyListState()
    var deleteItem by remember { mutableStateOf<RecycleBinDisplayItem?>(null) }
    var deleteSelectionVisible by remember { mutableStateOf(false) }
    var emptyConfirmVisible by remember { mutableStateOf(false) }
    var settingsVisible by remember { mutableStateOf(false) }
    var detailItem by remember { mutableStateOf<RecycleBinDisplayItem?>(null) }

    val allSelected = items.isNotEmpty() && items.all { it.isSelected }
    val moreMenuLabel = stringResource(R.string.more_menu)
    val emptyBinLabel = stringResource(
        if (typeFilter == null) R.string.recycle_bin_empty else R.string.recycle_bin_empty_type
    )
    val emptyBinMsg = stringResource(
        if (typeFilter == null) R.string.recycle_bin_empty_msg else R.string.recycle_bin_empty_type_msg
    )
    val helpLabel = stringResource(R.string.help)
    val settingsLabel = stringResource(R.string.recycle_bin_settings)
    val sortLabel = stringResource(
        if (sortAsc) R.string.recycle_bin_sort_old_first else R.string.recycle_bin_sort_new_first
    )
    val detailLabel = stringResource(R.string.recycle_bin_detail)
    val editLabel = stringResource(R.string.recycle_bin_edit)
    val totalCount = typeCounts.values.sum()

    AppManagementScaffold(
        title = stringResource(R.string.recycle_bin),
        selectedCount = selectionCount,
        totalCount = items.size,
        modifier = modifier,
        palette = palette,
        searchQuery = query,
        searchHint = stringResource(R.string.recycle_bin_search_hint),
        onSearchChange = onQueryChange,
        onBack = onBack,
        topActions = listOf(
            AppManagementAction(
                text = moreMenuLabel,
                menuActions = {
                    listOf(
                        AppManagementMenuAction(
                            text = settingsLabel,
                            icon = Icons.Default.Settings,
                            onClick = { settingsVisible = true }
                        ),
                        AppManagementMenuAction(
                            text = sortLabel,
                            icon = Icons.Default.Sort,
                            onClick = onSortToggle
                        ),
                        AppManagementMenuAction(
                            text = emptyBinLabel,
                            icon = Icons.Default.DeleteSweep,
                            danger = true,
                            onClick = { emptyConfirmVisible = true }
                        ),
                        AppManagementMenuAction(
                            text = helpLabel,
                            icon = Icons.Default.HelpOutline,
                            onClick = onHelp
                        )
                    )
                }
            )
        ),
        bottomActions = listOf(
            AppManagementAction(
                text = stringResource(R.string.recycle_bin_restore),
                onClick = onRestoreSelection
            ),
            AppManagementAction(
                text = stringResource(R.string.recycle_bin_delete_selection),
                danger = true,
                onClick = { deleteSelectionVisible = true }
            )
        ),
        onSelectAll = { onSelectAll(!allSelected) },
        onInvertSelection = onRevertSelection
    ) { _ ->
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            // 顶部分类 Tab（与下载页同源组件）；回收站整体为空时不展示
            if (!isLoading && totalCount > 0) {
                AndroidView(
                    factory = { ctx ->
                        RoundedTagBarView(ctx).apply {
                            setOnTagClickListener { index ->
                                RecycleBinFilters.typeOrder.getOrNull(index)?.let(onTypeFilterChange)
                            }
                        }
                    },
                    update = { view ->
                        view.applyTopBarStyle()
                        val labels = RecycleBinFilters.typeOrder.map { type ->
                            val count = if (type == null) totalCount else typeCounts[type] ?: 0
                            val name = if (type == null) {
                                view.context.getString(R.string.recycle_bin_filter_all)
                            } else {
                                view.context.getString(typeLabelRes(type))
                            }
                            RoundedTagBarView.Item("$name($count)")
                        }
                        val index = RecycleBinFilters.typeOrder.indexOf(typeFilter).coerceAtLeast(0)
                        view.submitItems(labels, index)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = dimensionResource(R.dimen.bookshelf_tag_bar_margin_horizontal))
                        .height(38.dp)
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    isLoading -> ShelfListSkeleton(compact = true)
                    items.isEmpty() -> EmptyStatePlaceholder(
                        icon = Icons.Default.Restore,
                        title = stringResource(
                            if (totalCount == 0) R.string.recycle_bin_is_empty else R.string.recycle_bin_is_empty_type
                        ),
                        subtitle = stringResource(
                            if (totalCount == 0) R.string.recycle_bin_empty_guide else R.string.recycle_bin_empty_type_guide
                        ),
                        primaryAction = if (totalCount == 0) {
                            EmptyStateAction(
                                label = stringResource(R.string.recycle_bin_go_source_manage),
                                onClick = onOpenSourceManage
                            )
                        } else null,
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                var slideStart: Int? = null
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { offset ->
                                        val idx = listState.indexOfPoint(offset.y)
                                        slideStart = idx
                                        idx?.let { onToggleSelect(it, true) }
                                    },
                                    onDrag = { change, _ ->
                                        val idx = listState.indexOfPoint(change.position.y)
                                        val start = slideStart
                                        if (start != null && idx != null && idx != start) {
                                            val lo = min(start, idx)
                                            val hi = max(start, idx)
                                            for (i in lo..hi) {
                                                items.getOrNull(i)?.let { item ->
                                                    if (!item.isSelected) onToggleSelect(i, true)
                                                }
                                            }
                                        }
                                    },
                                    onDragEnd = { slideStart = null },
                                    onDragCancel = { slideStart = null }
                                )
                            }
                    ) {
                        AppManagementLazyColumn(
                            palette = palette,
                            state = listState
                        ) {
                            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                                AppManagementListRow(
                                    title = item.name,
                                    subtitle = buildString {
                                        append(typeText(item.type))
                                        append(" · ")
                                        append(timeText(item.deletedAt))
                                        item.groupName?.takeIf { it.isNotBlank() }?.let {
                                            append(" · ")
                                            append(it)
                                        }
                                    },
                                    palette = palette,
                                    selected = item.isSelected,
                                    onToggleSelection = { onToggleSelect(index, !item.isSelected) },
                                    minHeight = 56.dp,
                                    drawPanelImage = false,
                                    leadingContent = {
                                        androidx.compose.material3.Icon(
                                            imageVector = typeIcon(item.type),
                                            contentDescription = null,
                                            tint = palette.settings.secondaryText
                                        )
                                    },
                                    onClick = { onToggleSelect(index, !item.isSelected) },
                                    onLongClick = { onToggleSelect(index, true) },
                                    moreActions = buildList {
                                        // 仅书源/订阅源有编辑与调试页；其余类型不渲染死入口
                                        if (item.type == SourceRecycleBinHelp.TYPE_BOOK_SOURCE ||
                                            item.type == SourceRecycleBinHelp.TYPE_RSS_SOURCE
                                        ) {
                                            add(
                                                AppManagementMenuAction(
                                                    text = editLabel,
                                                    icon = Icons.Default.Edit,
                                                    onClick = { onEdit(item) }
                                                )
                                            )
                                        }
                                        add(
                                            AppManagementMenuAction(
                                                text = detailLabel,
                                                icon = Icons.Default.Info,
                                                onClick = { detailItem = item }
                                            )
                                        )
                                        add(
                                            AppManagementMenuAction(
                                                text = stringResource(R.string.recycle_bin_restore),
                                                icon = Icons.Default.Restore,
                                                onClick = { onRestore(item) }
                                            )
                                        )
                                        add(
                                            AppManagementMenuAction(
                                                text = stringResource(R.string.recycle_bin_delete_selection),
                                                icon = Icons.Default.Delete,
                                                danger = true,
                                                onClick = { deleteItem = item }
                                            )
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 回收站设置（开关）
    if (settingsVisible) {
        AlertDialog(
            onDismissRequest = { settingsVisible = false },
            title = { Text(stringResource(R.string.recycle_bin_settings)) },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.source_recycle_bin_enabled),
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = recycleBinEnabled, onCheckedChange = onRecycleBinEnabledChange)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(stringResource(R.string.source_recycle_bin_enabled_s))
                }
            },
            confirmButton = {
                TextButton(onClick = { settingsVisible = false }) {
                    Text(stringResource(R.string.ok))
                }
            }
        )
    }

    // 条目详情
    detailItem?.let { item ->
        AlertDialog(
            onDismissRequest = { detailItem = null },
            title = { Text(item.name) },
            text = {
                Column {
                    Text("${stringResource(R.string.recycle_bin_type_label)}: ${typeText(item.type)}")
                    item.groupName?.takeIf { it.isNotBlank() }?.let {
                        Text("${stringResource(R.string.recycle_bin_group_label)}: $it")
                    }
                    Text("${stringResource(R.string.recycle_bin_key_label)}: ${item.key}")
                    Text("${stringResource(R.string.recycle_bin_deleted_at_label)}: ${timeText(item.deletedAt)}")
                }
            },
            confirmButton = {
                TextButton(onClick = { detailItem = null }) {
                    Text(stringResource(R.string.ok))
                }
            }
        )
    }

    // 单个删除确认
    deleteItem?.let { item ->
        ConfirmDialog(
            title = stringResource(R.string.draw),
            text = stringResource(R.string.recycle_bin_delete_msg),
            confirmText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = {
                deleteItem = null
                onDelete(item)
            },
            onDismiss = { deleteItem = null }
        )
    }

    // 批量删除确认
    if (deleteSelectionVisible) {
        ConfirmDialog(
            title = stringResource(R.string.draw),
            text = stringResource(R.string.recycle_bin_delete_selection_msg),
            confirmText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = {
                deleteSelectionVisible = false
                onDeleteSelection()
            },
            onDismiss = { deleteSelectionVisible = false }
        )
    }

    // 清空确认
    if (emptyConfirmVisible) {
        ConfirmDialog(
            title = stringResource(R.string.draw),
            text = emptyBinMsg,
            confirmText = stringResource(R.string.ok),
            cancelText = stringResource(R.string.cancel),
            destructive = true,
            onConfirm = {
                emptyConfirmVisible = false
                onEmptyRecycleBin()
            },
            onDismiss = { emptyConfirmVisible = false }
        )
    }

    // 还原冲突三态：覆盖 / 跳过 / 保留两者
    if (pendingRestoreItems.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onDismissRestoreConflict,
            title = { Text(stringResource(R.string.draw)) },
            text = {
                Text(
                    stringResource(R.string.recycle_bin_restore_conflict) + "\n" +
                        pendingRestoreItems.joinToString("\n") { it.name }
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { onRestoreConflict(SourceRecycleBinHelp.RestoreMode.SKIP) }) {
                        Text(stringResource(R.string.recycle_bin_restore_skip))
                    }
                    TextButton(onClick = { onRestoreConflict(SourceRecycleBinHelp.RestoreMode.KEEP_BOTH) }) {
                        Text(stringResource(R.string.recycle_bin_restore_keep_both))
                    }
                    TextButton(onClick = { onRestoreConflict(SourceRecycleBinHelp.RestoreMode.OVERWRITE) }) {
                        Text(stringResource(R.string.recycle_bin_restore_overwrite))
                    }
                }
            }
        )
    }
}

/** 类型 → 图标。 */
private fun typeIcon(type: String): ImageVector = when (type) {
    SourceRecycleBinHelp.TYPE_BOOK_SOURCE -> Icons.Default.MenuBook
    SourceRecycleBinHelp.TYPE_RSS_SOURCE -> Icons.Default.RssFeed
    SourceRecycleBinHelp.TYPE_REPLACE_RULE -> Icons.Default.FindReplace
    SourceRecycleBinHelp.TYPE_TXT_TOC_RULE -> Icons.Default.FormatListBulleted
    SourceRecycleBinHelp.TYPE_DICT_RULE -> Icons.Default.Translate
    SourceRecycleBinHelp.TYPE_HIGHLIGHT_RULE -> Icons.Default.Highlight
    SourceRecycleBinHelp.TYPE_HTTP_TTS -> Icons.Default.RecordVoiceOver
    else -> Icons.Default.Info
}

private fun typeLabelRes(type: String): Int = when (type) {
    SourceRecycleBinHelp.TYPE_BOOK_SOURCE -> R.string.recycle_bin_type_book_source
    SourceRecycleBinHelp.TYPE_RSS_SOURCE -> R.string.recycle_bin_type_rss_source
    SourceRecycleBinHelp.TYPE_REPLACE_RULE -> R.string.recycle_bin_type_replace_rule
    SourceRecycleBinHelp.TYPE_TXT_TOC_RULE -> R.string.recycle_bin_type_txt_toc_rule
    SourceRecycleBinHelp.TYPE_HTTP_TTS -> R.string.recycle_bin_type_http_tts
    SourceRecycleBinHelp.TYPE_DICT_RULE -> R.string.recycle_bin_type_dict_rule
    SourceRecycleBinHelp.TYPE_HIGHLIGHT_RULE -> R.string.recycle_bin_type_highlight_rule
    else -> R.string.recycle_bin_filter_all
}

@Composable
private fun typeText(type: String): String = stringResource(typeLabelRes(type))

@Composable
private fun timeText(time: Long): String {
    val str = remember(time) {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time))
    }
    return str
}

private fun LazyListState.indexOfPoint(y: Float): Int? {
    return layoutInfo.visibleItemsInfo.firstOrNull {
        y >= it.offset && y <= it.offset + it.size
    }?.index
}

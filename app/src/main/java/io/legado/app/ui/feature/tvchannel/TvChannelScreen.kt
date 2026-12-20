package io.legado.app.ui.feature.tvchannel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.ui.widget.components.AppTagNavRow

/**
 * 手机端「TV 频道管理」（Phase 4.2 / 4.3 / 3.5）。
 *
 * 交互：频道列表（启停/排序/删除/编辑）+ 推送面板（TV 地址 + 配对码）+ 频道编辑器
 * （多次源选择、每源分类/limit/weight、合并策略与卡片样式）。
 */
@Composable
fun TvChannelScreen(vm: TvChannelViewModel) {
    val state by vm.state.collectAsState()
    val draft = state.draft
    if (draft != null) {
        ChannelEditor(vm, state, draft)
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { PushPanel(vm, state) }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "频道（${state.channels.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = vm::startCreate) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Text("新建")
                }
            }
        }
        if (state.loading) {
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else if (state.channels.isEmpty()) {
            item {
                Text(
                    "还没有频道。新建频道后选择书源/订阅源，再推送到 TV。",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            }
        } else {
            items(state.channels, key = { it.id }) { channel ->
                ChannelRow(
                    channel = channel,
                    onEdit = { vm.startEdit(channel) },
                    onToggle = { vm.setEnabled(channel, it) },
                    onMoveUp = { vm.move(channel, -1) },
                    onMoveDown = { vm.move(channel, 1) },
                    onDelete = { vm.delete(channel) }
                )
            }
        }
        item {
            if (state.message.isNotBlank()) {
                Text(state.message, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun PushPanel(vm: TvChannelViewModel, state: TvChannelViewModel.UiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("推送到 TV", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = state.tvAddress,
                onValueChange = vm::setTvAddress,
                label = { Text("TV 地址（局域网 IP:端口，如 192.168.1.10:1122）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = state.pairCode,
                onValueChange = vm::setPairCode,
                label = { Text("配对码（TV 设置页显示）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = vm::push, enabled = !state.pushing) {
                    Text(if (state.pushing) "推送中…" else "推送全部频道")
                }
                if (state.pushMessage.isNotBlank()) {
                    Text(state.pushMessage, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(
                "推送内容：所有频道引用的书源/订阅源（自动去重）+ 频道配置；载荷 AES-GCM 加密，仅支持局域网地址。",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun ChannelRow(
    channel: io.legado.app.model.tv.TvChannel,
    onEdit: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(channel.title, fontWeight = FontWeight.Medium)
                Text(
                    "${if (channel.type == TvChannelDraft.TYPE_RSS) "订阅源" else "书源"} · " +
                        "${channel.sources.size} 个源 · ${mergeLabel(channel.merge)} · ${styleLabel(channel.style)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            IconButton(onClick = onMoveUp) { Icon(Icons.Filled.KeyboardArrowUp, "上移") }
            IconButton(onClick = onMoveDown) { Icon(Icons.Filled.KeyboardArrowDown, "下移") }
            Switch(checked = channel.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "删除") }
            TextButton(onClick = onEdit) { Text("编辑") }
        }
    }
}

@Composable
private fun ChannelEditor(
    vm: TvChannelViewModel,
    state: TvChannelViewModel.UiState,
    draft: TvChannelDraft
) {
    var showSourcePicker by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::closeDraft) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                }
                Text(
                    if (state.channels.any { it.id == draft.id }) "编辑频道" else "新建频道",
                    style = MaterialTheme.typography.titleLarge
                )
            }
        }
        item {
            OutlinedTextField(
                value = draft.title,
                onValueChange = { v -> vm.updateDraft { it.copy(title = v) } },
                label = { Text("频道名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            // R16 / tasks 16.6：频道类型 = 筛选用途，走小药丸轨（AppTagNavRow）
            AppTagNavRow(
                items = listOf("书源频道", "订阅源频道"),
                selectedIndices = setOf(
                    if (draft.type == TvChannelDraft.TYPE_BOOK) 0 else 1
                ),
                onSelected = { index ->
                    vm.updateDraft {
                        it.copy(
                            type = if (index == 0) TvChannelDraft.TYPE_BOOK else TvChannelDraft.TYPE_RSS
                        )
                    }
                }
            )
        }
        item {
            Text("合并策略", style = MaterialTheme.typography.titleSmall)
            AppTagNavRow(
                items = TvChannelDraft.MERGE_OPTIONS.map { it.second },
                selectedIndices = setOf(
                    TvChannelDraft.MERGE_OPTIONS.indexOfFirst { it.first == draft.merge }
                ),
                onSelected = { index ->
                    TvChannelDraft.MERGE_OPTIONS.getOrNull(index)?.let { option ->
                        vm.updateDraft { it.copy(merge = option.first) }
                    }
                }
            )
        }
        item {
            Text("卡片样式", style = MaterialTheme.typography.titleSmall)
            // R16 / tasks 16.6：卡片样式选择 = 小药丸轨
            AppTagNavRow(
                items = TvChannelDraft.STYLE_OPTIONS.map { it.second },
                selectedIndices = setOf(
                    TvChannelDraft.STYLE_OPTIONS.indexOfFirst { it.first == draft.style }
                ),
                onSelected = { index ->
                    TvChannelDraft.STYLE_OPTIONS.getOrNull(index)?.let { option ->
                        vm.updateDraft { it.copy(style = option.first) }
                    }
                }
            )
        }
        item {
            OutlinedTextField(
                value = draft.limit.toString(),
                onValueChange = { v -> v.toIntOrNull()?.let { n -> vm.updateDraft { it.copy(limit = n.coerceIn(6, 60)) } } },
                label = { Text("频道条数上限（6~60）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("源（${draft.sources.size}）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { showSourcePicker = true }) { Text("添加源") }
            }
        }
        items(draft.sources.size) { index ->
            val source = draft.sources[index]
            SourceEditorCard(
                index = index,
                source = source,
                sourceName = sourceName(state, source.sourceKey),
                kinds = state.kindsBySource[source.sourceKey].orEmpty(),
                onLimitChange = { v -> vm.updateDraftSource(index) { it.copy(limit = v.coerceIn(4, 40)) } },
                onWeightChange = { v -> vm.updateDraftSource(index) { it.copy(weight = v.coerceIn(1, 10)) } },
                onToggleKind = { kind ->
                    vm.updateDraftSource(index) { cur ->
                        val next = if (cur.kinds.contains(kind)) cur.kinds - kind else cur.kinds + kind
                        cur.copy(kinds = next)
                    }
                },
                onMoveUp = { vm.moveDraftSource(index, -1) },
                onMoveDown = { vm.moveDraftSource(index, 1) },
                onRemove = { vm.removeSourceFromDraft(source.sourceKey) }
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = vm::saveDraft) { Text("保存频道") }
                OutlinedButton(onClick = vm::closeDraft) { Text("取消") }
            }
        }
        item {
            if (state.message.isNotBlank()) {
                Text(state.message, color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (showSourcePicker) {
        val options = if (draft.type == TvChannelDraft.TYPE_RSS) state.rssSources else state.bookSources
        val existing = draft.sources.map { it.sourceKey }.toSet()
        SourcePickerDialog(
            options = options.filterNot { existing.contains(it.key) },
            onPick = { option ->
                vm.addSourceToDraft(option)
                showSourcePicker = false
            },
            onDismiss = { showSourcePicker = false }
        )
    }
}

@Composable
private fun SourceEditorCard(
    index: Int,
    source: TvChannelSourceDraft,
    sourceName: String,
    kinds: List<String>,
    onLimitChange: (Int) -> Unit,
    onWeightChange: (Int) -> Unit,
    onToggleKind: (String) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(sourceName.ifBlank { source.sourceKey }, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                IconButton(onClick = onMoveUp) { Icon(Icons.Filled.KeyboardArrowUp, "上移") }
                IconButton(onClick = onMoveDown) { Icon(Icons.Filled.KeyboardArrowDown, "下移") }
                IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, "移除") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = source.limit.toString(),
                    onValueChange = { v -> v.toIntOrNull()?.let(onLimitChange) },
                    label = { Text("条数") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = source.weight.toString(),
                    onValueChange = { v -> v.toIntOrNull()?.let(onWeightChange) },
                    label = { Text("权重") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            if (kinds.isNotEmpty()) {
                Text("选择分类（不选=默认首个分类）", style = MaterialTheme.typography.bodySmall)
                // R16 / tasks 16.6：分类多选 = 小药丸轨（AppTagNavRow，多选）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    AppTagNavRow(
                        items = kinds,
                        selectedIndices = kinds.indices.filter { source.kinds.contains(kinds[it]) }.toSet(),
                        onSelected = { index -> kinds.getOrNull(index)?.let(onToggleKind) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SourcePickerDialog(
    options: List<TvChannelViewModel.SourceOption>,
    onPick: (TvChannelViewModel.SourceOption) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择源") },
        text = {
            if (options.isEmpty()) {
                Text("没有可添加的源（请先在书源/订阅源管理中导入）")
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(options, key = { it.key }) { option ->
                        TextButton(
                            onClick = { onPick(option) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(option.name)
                                if (option.group.isNotBlank()) {
                                    Text(option.group, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

private fun sourceName(state: TvChannelViewModel.UiState, key: String): String =
    state.bookSources.firstOrNull { it.key == key }?.name
        ?: state.rssSources.firstOrNull { it.key == key }?.name
        ?: ""

private fun mergeLabel(value: String): String =
    TvChannelDraft.MERGE_OPTIONS.firstOrNull { it.first == value }?.second ?: value

private fun styleLabel(value: String): String =
    TvChannelDraft.STYLE_OPTIONS.firstOrNull { it.first == value }?.second ?: value

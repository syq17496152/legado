package io.legado.app.ui.source.recycle

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.SourceRecycleBin
import androidx.viewbinding.ViewBinding
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 源回收站页（产品化二期）。
 * Compose 壳层 [RecycleBinScreen]；数据观察/选择/过滤排序/还原冲突/删除/清空/开关持久化在 Activity。
 */
class RecycleBinActivity : VMBaseActivity<ViewBinding, RecycleBinViewModel>() {

    override val viewModel by viewModels<RecycleBinViewModel>()
    override val binding: ViewBinding by lazy { composeShell(this) }

    // 全部实体（分类计数/筛选的数据源）
    private var allItems = listOf<SourceRecycleBin>()

    // 当前可见实体（与 composeItems 一一对应，供按索引选择/删除）
    private var currentItems = listOf<SourceRecycleBin>()

    // Compose 桥接状态
    private var composeItems by mutableStateOf(listOf<RecycleBinDisplayItem>())
    private var composeTypeCounts by mutableStateOf(mapOf<String, Int>())
    private var typeFilter by mutableStateOf<String?>(null)
    private var query by mutableStateOf("")
    private var sortAsc by mutableStateOf(false)
    private var recycleBinEnabled by mutableStateOf(AppConfig.sourceRecycleBinEnabled)
    private var isLoading by mutableStateOf(true)
    private var composeSelectionCount by mutableStateOf(0)
    private var pendingRestoreItems by mutableStateOf(listOf<RecycleBinDisplayItem>())
    private val selectedIds = linkedSetOf<Long>()

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initComposeHost()
        observeData()
    }

    private fun initComposeHost() {
        binding.root.attachComposeContent {
            LegadoTheme {
                RecycleBinScreen(
                    items = composeItems,
                    typeFilter = typeFilter,
                    typeCounts = composeTypeCounts,
                    query = query,
                    sortAsc = sortAsc,
                    recycleBinEnabled = recycleBinEnabled,
                    isLoading = isLoading,
                    pendingRestoreItems = pendingRestoreItems,
                    selectionCount = composeSelectionCount,
                    onBack = { finish() },
                    onTypeFilterChange = { filter ->
                        typeFilter = filter
                        refreshDerived()
                    },
                    onQueryChange = { q ->
                        query = q
                        // 全局搜索：输入非空时跨分类，切回「全部」
                        if (q.isNotBlank() && typeFilter != null) typeFilter = null
                        refreshDerived()
                    },
                    onSortToggle = {
                        sortAsc = !sortAsc
                        refreshDerived()
                    },
                    onRecycleBinEnabledChange = { enabled ->
                        SourceRecycleBinHelp.setEnabled(enabled)
                        recycleBinEnabled = enabled
                    },
                    onOpenSourceManage = { startActivity<BookSourceActivity>() },
                    onToggleSelect = { index, checked -> toggleSelect(index, checked) },
                    onSelectAll = { selectAll(it) },
                    onRevertSelection = { revertSelection() },
                    onRestoreSelection = { restoreSelection() },
                    onDeleteSelection = { deleteSelection() },
                    onEdit = { RecycleBinEditLauncher.open(this, it) },
                    onRestore = { checkRestore(it) },
                    onDelete = { item -> deleteItem(item) },
                    onRestoreConflict = { mode -> confirmRestoreConflict(mode) },
                    onDismissRestoreConflict = { pendingRestoreItems = emptyList() },
                    onEmptyRecycleBin = {
                        val filter = typeFilter
                        if (filter == null) viewModel.empty() else viewModel.emptyByType(filter)
                    },
                    onHelp = { showHelp("SourceRecycleBinHelp") }
                )
            }
        }
    }

    private fun observeData() {
        lifecycleScope.launch {
            appDb.sourceRecycleBinDao.flowAll().catch {
                AppLog.put("回收站获取数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).collect { entities ->
                allItems = entities
                selectedIds.retainAll(entities.map { it.id })
                // 筛选分类已不存在时回落到「全部」，避免停留在空分类
                typeFilter?.let { filter ->
                    if (entities.none { it.type == filter }) typeFilter = null
                }
                refreshDerived()
                isLoading = false
            }
        }
    }

    /** 依据 allItems + typeFilter + query + sort 重算可见列表 / 分类计数 / 勾选态。 */
    private fun refreshDerived() {
        val allDisplay = allItems.map { it.toDisplayItem() }
        composeTypeCounts = RecycleBinFilters.countByType(allDisplay)
        val effectiveType = if (query.isBlank()) typeFilter else null
        val visible = RecycleBinFilters.sort(
            RecycleBinFilters.filter(allDisplay, effectiveType, query),
            sortAsc
        )
        val byId = allItems.associateBy { it.id }
        currentItems = visible.mapNotNull { byId[it.id] }
        composeItems = visible
        composeSelectionCount = currentItems.count { it.id in selectedIds }
    }

    private fun SourceRecycleBin.toDisplayItem() = RecycleBinDisplayItem(
        id = id,
        key = key,
        name = name.ifBlank { key },
        type = type,
        groupName = groupName,
        deletedAt = deletedAt,
        isSelected = id in selectedIds
    )

    private fun toggleSelect(index: Int, checked: Boolean) {
        val item = currentItems.getOrNull(index) ?: return
        if (checked) selectedIds.add(item.id) else selectedIds.remove(item.id)
        upCountView()
    }

    private fun selectAll(selectAll: Boolean) {
        if (selectAll) {
            selectedIds.addAll(currentItems.map { it.id })
        } else {
            selectedIds.removeAll(currentItems.map { it.id })
        }
        upCountView()
    }

    private fun revertSelection() {
        currentItems.forEach {
            if (selectedIds.contains(it.id)) selectedIds.remove(it.id) else selectedIds.add(it.id)
        }
        upCountView()
    }

    private fun upCountView() {
        composeSelectionCount = currentItems.count { it.id in selectedIds }
        composeItems = composeItems.map { it.copy(isSelected = it.id in selectedIds) }
    }

    private fun selectedItems(): List<SourceRecycleBin> =
        currentItems.filter { it.id in selectedIds }

    private fun restoreSelection() {
        val selection = selectedItems()
        if (selection.isEmpty()) return
        lifecycleScope.launch {
            val conflicts = withContext(IO) { selection.filter { SourceRecycleBinHelp.hasConflict(it) } }
            // 无冲突项直接还原；冲突项进入三态确认
            selection.filterNot { it in conflicts }.forEach {
                viewModel.restore(it, SourceRecycleBinHelp.RestoreMode.SKIP)
            }
            pendingRestoreItems = conflicts.map { it.toDisplayItem() }
        }
    }

    private fun checkRestore(item: RecycleBinDisplayItem) {
        val entity = currentItems.find { it.id == item.id } ?: return
        lifecycleScope.launch {
            val conflict = withContext(IO) { SourceRecycleBinHelp.hasConflict(entity) }
            if (conflict) {
                pendingRestoreItems = listOf(entity.toDisplayItem())
            } else {
                viewModel.restore(entity, SourceRecycleBinHelp.RestoreMode.SKIP)
            }
        }
    }

    private fun confirmRestoreConflict(mode: SourceRecycleBinHelp.RestoreMode) {
        val items = pendingRestoreItems
        pendingRestoreItems = emptyList()
        items.forEach { item ->
            currentItems.find { it.id == item.id }?.let { viewModel.restore(it, mode) }
        }
    }

    private fun deleteItem(item: RecycleBinDisplayItem) {
        currentItems.find { it.id == item.id }?.let { viewModel.delete(it) }
    }

    private fun deleteSelection() {
        val selection = selectedItems()
        if (selection.isEmpty()) return
        viewModel.delete(*selection.toTypedArray())
    }
}

package io.legado.app.ui.rss.source.manage

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.RssSource
import io.legado.app.help.DirectLinkUpload
import io.legado.app.model.CheckRssSource
import io.legado.app.model.ImportCheck
import io.legado.app.model.QualityCheckSession
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.ui.association.ImportRssSourceDialog
import io.legado.app.ui.association.showShibbolethDialog
import io.legado.app.ui.book.source.manage.SourceQualityReportActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.config.ImportCheckConfigDialog
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.qrcode.QrCodeResult
import io.legado.app.ui.rss.source.edit.RssJsSourceEditActivity
import io.legado.app.ui.rss.source.edit.RssSourceEditActivity
import io.legado.app.ui.widget.compose.AppManagementAction
import io.legado.app.ui.widget.compose.AppManagementMenuAction
import io.legado.app.ui.widget.compose.AppManagementScaffold
import io.legado.app.ui.widget.compose.replaceAt
import io.legado.app.ui.widget.compose.replaceByIndex
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeSuggestionTextInputDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.ACache
import io.legado.app.utils.ShibbolethCodec
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.launch
import io.legado.app.utils.sendToClip
import io.legado.app.utils.share
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.splitNotBlank
import io.legado.app.constant.AppPattern
import io.legado.app.help.rss.RssReadRecordMarker
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.startActivity
import io.legado.app.ui.source.recycle.showRecycleMoveUndo
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/**
 * 订阅源管理
 */
class RssSourceActivity : VMBaseActivity<ViewBinding, RssSourceViewModel>() {

    // 原 activity_rss_source.xml 已退役（CE-b）：composeShell 合成壳 + attachComposeContent 单源
    override val binding: ViewBinding by lazy { composeShell(this) }
    override val viewModel by viewModels<RssSourceViewModel>()
    private val importRecordKey = "rssSourceRecordKey"
    private var sourceFlowJob: Job? = null
    private var groups = arrayListOf<String>()
    private val sourcesState = mutableStateListOf<RssSource>()
    /** Rev3：列表首次加载完成前为 true（仅首次；搜索输入不重置），用于骨架/空态门控。 */
    private val listLoading = mutableStateOf(true)
    /** Rev3：列表内容实际变更时递增，驱动 Screen 当帧同步 orderedSources（替代 O(N) 签名拼接）。 */
    internal var rssDataVersion by mutableStateOf(0)
    private val selectedUrls = mutableStateOf<Set<String>>(emptySet())
    private val isSelectMode = mutableStateOf(false)
    private val searchQueryState = mutableStateOf("")
    private val qrCodeResult = registerForActivityResult(QrCodeResult()) {
        it ?: return@registerForActivityResult
        showDialogFragment(ImportRssSourceDialog(it))
    }
    private val importDoc = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            showDialogFragment(ImportRssSourceDialog(uri.toString()))
        }
    }
    private val exportResult = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            val url = uri.toString()
            showComposeConfirmDialog(
                title = getString(R.string.export_success),
                message = if (url.isAbsUrl()) {
                    url + "\n" + DirectLinkUpload.getSummary()
                } else {
                    url
                },
                positiveText = getString(R.string.copy_text),
                negativeText = getString(R.string.cancel),
                neutralText = getString(R.string.shibboleth)
                    .takeIf { ShibbolethCodec.canEncodeUrl(url) },
                onPositive = { sendToClip(url) },
                onNeutral = { showShibbolethDialog(url, ShibbolethCodec.RSS_SOURCE) }
            )
        }
    }

    // 6.1（AD-11）：前端 OPML 导入/导出入口已删除；OPML 内核仍由 RssSourceKernel/Web/MCP 复用。

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（1.5 封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initComposeContent()
        initGroupFlow()
        upSourceFlow()
    }

    private fun initComposeContent() {
        // 原 activity_rss_source.xml 已退役（CE-b）：合成壳 root + attachComposeContent 单源装配
        //（原为「运行时隐藏 title_bar + 摘掉 recyclerView 再手拼 ComposeView 插回原索引位」的死壳装配）
        binding.root.attachComposeContent {
            // G-37/K1：宿主入口须以 LegadoTheme 为承载内容的根作用域（与书源管理页同构）
            LegadoTheme {
                AppManagementScaffold(
                    title = getString(R.string.rss_source_manage),
                    selectedCount = selectedUrls.value.size,
                    totalCount = sourcesState.size,
                    searchQuery = searchQueryState.value,
                    searchHint = getString(R.string.search_rss_source),
                    onSearchChange = ::updateSearchQuery,
                    topActions = listOf(
                        AppManagementAction(
                            text = getString(R.string.menu_action_group),
                            iconRes = R.drawable.ic_groups,
                            menuActions = ::pageGroupMenuActions
                        ),
                        AppManagementAction(
                            text = getString(R.string.rss_source_add_rules),
                            iconRes = R.drawable.ic_add,
                            menuActions = ::addSourceMenuActions
                        ),
                        AppManagementAction(
                            text = getString(R.string.more_menu),
                            iconRes = R.drawable.ic_more_vert,
                            menuActions = ::pageMenuActions
                        )
                    ),
                    bottomActions = listOf(
                        AppManagementAction(
                            text = getString(R.string.enable_selection),
                            onClick = ::enableSelected
                        ),
                        AppManagementAction(
                            text = getString(R.string.disable_selection),
                            onClick = ::disableSelected
                        ),
                        AppManagementAction(
                            text = getString(R.string.add_group),
                            onClick = ::selectionAddToGroups
                        ),
                        AppManagementAction(
                            text = getString(R.string.remove_group),
                            onClick = ::selectionRemoveFromGroups
                        ),
                        AppManagementAction(
                            text = getString(R.string.selection_to_top),
                            onClick = ::topSelected
                        ),
                        AppManagementAction(
                            text = getString(R.string.selection_to_bottom),
                            onClick = ::bottomSelected
                        ),
                        // 与书源管理页同构的巡检入口（NEW-28：此前订阅源巡检服务无任何 UI 入口 ⇒ 整条链路不可达）
                        AppManagementAction(
                            text = getString(R.string.check_select_source),
                            onClick = ::checkRssSelected
                        ),
                        AppManagementAction(
                            text = getString(R.string.export_selection),
                            onClick = ::exportSelected
                        ),
                        AppManagementAction(
                            text = getString(R.string.share_selected_source),
                            onClick = ::shareSelected
                        ),
                        AppManagementAction(
                            text = getString(R.string.check_selected_interval),
                            onClick = ::checkSelectedInterval
                        ),
                        AppManagementAction(
                            text = getString(R.string.move_selected_to_recycle_bin),
                            onClick = ::selectionMoveToRecycleBin
                        ),
                        AppManagementAction(
                            text = getString(R.string.delete),
                            danger = true,
                            onClick = ::delSourceDialog
                        )
                    ),
                    onBack = { finish() },
                    onSelectAll = { selectAll(true) },
                    onInvertSelection = { revertSelection() }
                ) {
                    RssSourceScreen(
                        sources = sourcesState,
                        loading = listLoading.value,
                        dataVersion = rssDataVersion,
                        selectedUrls = selectedUrls.value,
                        isSelectMode = isSelectMode.value,
                        reorderEnabled = searchQueryState.value.isBlank(),
                        searchQuery = searchQueryState.value,
                        onReorder = { reordered -> viewModel.upOrder(reordered) },
                        onToggleSelect = ::toggleSourceSelection,
                        onToggleEnabled = ::toggleSourceEnabled,
                        onEdit = ::editSource,
                        onAdd = { startActivity<RssSourceEditActivity>() },
                        onImportOnline = ::showImportDialog,
                        onClearSearch = { updateSearchQuery("") },
                        sourceMenuActions = ::sourceMenuActions
                    )
                }
            }
        }
    }

    /**
     * 「分组」顶栏菜单（2026-11-18 用户报障「点分组图标没有弹窗」）：
     * 由「DialogFragment 动作列表」改为顶栏锚定弹出菜单（与 ⋮ 溢出菜单同一渲染链路），
     * 不依赖 FragmentManager 状态；分组条目过多时由弹出层自身滚动，规避原 64 项上限抛错风险。
     */
    private fun pageGroupMenuActions(): List<AppManagementMenuAction> {
        return buildRssGroupMenuActions(
            groupManageLabel = getString(R.string.group_manage),
            filters = listOf(
                getString(R.string.enabled) to getString(R.string.enabled),
                getString(R.string.disabled) to getString(R.string.disabled),
                getString(R.string.need_login) to getString(R.string.need_login),
                getString(R.string.no_group) to getString(R.string.no_group)
            ),
            groups = groups.toList(),
            onGroupManage = { showDialogFragment<GroupManageDialog>() },
            onFilterQuery = ::updateSearchQuery
        )
    }

    /** 「添加」下拉：新建订阅源 / 新建 JS 订阅源（对齐书源管理页）。 */
    private fun addSourceMenuActions(): List<AppManagementMenuAction> = listOf(
        AppManagementMenuAction(getString(R.string.rss_source_add_rules)) {
            startActivity<RssSourceEditActivity>()
        },
        AppManagementMenuAction(getString(R.string.rss_source_add_javascript)) {
            startActivity<RssJsSourceEditActivity> { }
        }
    )

    private fun pageMenuActions(): List<AppManagementMenuAction> {
        return listOf(
            AppManagementMenuAction(getString(R.string.import_local)) {
                importDoc.launch {
                    mode = HandleFileContract.FILE
                    // js-rss-source AD-07：本地导入支持单文件 JS 订阅源（与书源导入对齐）
                    allowExtensions = arrayOf("txt", "json", "js")
                }
            },
            AppManagementMenuAction(getString(R.string.import_on_line)) {
                showImportDialog()
            },
            AppManagementMenuAction(getString(R.string.import_by_qr_code)) {
                qrCodeResult.launch()
            },
            AppManagementMenuAction(getString(R.string.import_default_rule)) {
                viewModel.importDefault()
            },
            AppManagementMenuAction(getString(R.string.import_check_config)) {
                showDialogFragment(ImportCheckConfigDialog())
            },
            // 6.1（AD-11）：OPML 导入入口已从管理页移除（内核保留，Web/MCP 仍可导出）
            // W4 / REQ-18：一键全标已读（双入口之一；另一处在文章阅读页「本订阅标为已读」）
            // 范围语义：本页提供「全部订阅源」与「按分组」两种，避免用户误以为只影响当前可见项
            AppManagementMenuAction(getString(R.string.rss_mark_read_all)) {
                confirmMarkRead(
                    titleRes = R.string.rss_mark_read_all,
                    originsProvider = { RssReadRecordMarker.allOrigins() }
                )
            },
            AppManagementMenuAction(getString(R.string.rss_mark_read_by_group)) {
                val tags = groups.flatMap { it.splitNotBlank(AppPattern.splitGroupRegex).toList() }
                    .distinct().sorted()
                if (tags.isEmpty()) {
                    toastOnUi(R.string.rss_mark_read_no_group)
                } else {
                    showComposeActionListDialog(
                        title = getString(R.string.rss_mark_read_by_group),
                        labels = tags
                    ) { index ->
                        val tag = tags.getOrNull(index)
                        if (tag != null) {
                            confirmMarkRead(
                                titleRes = R.string.rss_mark_read_by_group,
                                originsProvider = { RssReadRecordMarker.originsOfGroup(tag) }
                            )
                        }
                    }
                }
            },
            AppManagementMenuAction(getString(R.string.quality_report_title)) {
                showQualityReportScopeDialog()
            },
            // 6.1（AD-11）：OPML 整库导出入口已从管理页移除（内核保留，Web/MCP 仍可导出）
            AppManagementMenuAction(getString(R.string.help)) {
                showHelp("SourceMRssHelp")
            }
        )
    }

    /**
     * W4 / REQ-18：一键全标已读的**公共确认 + 执行 + 回执**流程（全部 / 按分组共用）。
     *
     * @param titleRes 确认框标题（同时用于区分范围语义）
     * @param originsProvider 惰性取范围（确认后才查库，避免白跑一次查询）
     */
    private fun confirmMarkRead(titleRes: Int, originsProvider: suspend () -> List<String>) {
        showComposeConfirmDialog(
            title = getString(titleRes),
            message = getString(R.string.rss_mark_read_confirm_message),
            onPositive = {
                lifecycleScope.launch {
                    val changed = RssReadRecordMarker.markRead(originsProvider())
                    toastOnUi(getString(R.string.rss_mark_read_done, changed))
                }
            }
        )
    }

    /**
     * 质量体检范围选择（与书源管理同构；体检只读不写库）
     */
    private fun showQualityReportScopeDialog() {
        val options = listOf(
            getString(R.string.quality_report_scope_all),
            getString(R.string.quality_report_scope_selected)
        )
        // R10.3：原生 AlertDialog（setItems）→ Compose 选择弹层
        showComposeChoiceListDialog(
            title = getString(R.string.quality_report_title),
            labels = options,
            onSelected = { which ->
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val sources = when (which) {
                        1 -> RssSourceKernel.sourcesByUrls(selectedUrls.value.toList())
                        else -> RssSourceKernel.sources()
                    }
                    if (sources.isEmpty()) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            toastOnUi(getString(R.string.empty))
                        }
                        return@launch
                    }
                    QualityCheckSession.startRssCheck(this@RssSourceActivity, sources, ImportCheck.toProbeOptions())
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        startActivity<SourceQualityReportActivity> {
                            putExtra("type", QualityCheckSession.TAG_RSS)
                        }
                    }
                }
            }
        )
    }

    private fun initGroupFlow() {
        lifecycleScope.launch {
            RssSourceKernel.flowGroups().conflate().collect {
                groups.clear()
                groups.addAll(it)
            }
        }
    }

    private fun enableSelected() {
        val selection = getSelectedSources()
        updateSelectedEnabled(enabled = true)
        viewModel.enableSelection(selection)
    }

    /**
     * 「校验所选订阅源」（NEW-28 接线：此前 `CheckRssSourceService` 全链无 UI 入口，属未接线半成品）。
     *
     * 与书源管理页 `checkSource()` 同构：交前台服务执行（自带 per-source 超时保护 + 结束后按真实域名
     * 去重标记），随后退出选择态。进度由服务前台通知承载（订阅源侧暂无页内横幅，见 issues-found NEW-28 残留）。
     */
    private fun checkRssSelected() {
        val selection = getSelectedSources()
        if (selection.isEmpty()) {
            toastOnUi(getString(R.string.empty))
            return
        }
        CheckRssSource.start(this, selection)
        toastOnUi(getString(R.string.check_rss_source))
        selectedUrls.value = emptySet()
        isSelectMode.value = false
    }

    private fun disableSelected() {
        val selection = getSelectedSources()
        updateSelectedEnabled(enabled = false)
        viewModel.disableSelection(selection)
    }

    private fun topSelected() {
        val selection = getSelectedSources()
        viewModel.topSource(*selection.toTypedArray())
    }

    private fun bottomSelected() {
        val selection = getSelectedSources()
        viewModel.bottomSource(*selection.toTypedArray())
    }

    private fun exportSelected() {
        val selection = getSelectedSources()
        viewModel.saveToFile(selection) { file, name ->
            exportResult.launch {
                mode = HandleFileContract.EXPORT
                fileData = HandleFileContract.FileData(
                    name, file, "application/json"
                )
            }
        }
    }

    private fun shareSelected() {
        val selection = getSelectedSources()
        viewModel.saveToFile(selection) { file, _ ->
            share(file)
        }
    }

    private fun selectionAddToGroups() {
        showComposeSuggestionTextInputDialog(
            title = getString(R.string.add_group),
            hint = getString(R.string.group_name),
            suggestions = groups.toList(),
            positiveText = getString(android.R.string.ok),
            negativeText = getString(R.string.cancel),
            onPositive = { text ->
                if (text.isNotEmpty()) {
                    val selection = getSelectedSources()
                    viewModel.selectionAddToGroups(selection, text)
                }
            }
        )
    }

    private fun selectionRemoveFromGroups() {
        showComposeSuggestionTextInputDialog(
            title = getString(R.string.remove_group),
            hint = getString(R.string.group_name),
            suggestions = groups.toList(),
            positiveText = getString(android.R.string.ok),
            negativeText = getString(R.string.cancel),
            onPositive = { text ->
                if (text.isNotEmpty()) {
                    val selection = getSelectedSources()
                    viewModel.selectionRemoveFromGroups(selection, text)
                }
            }
        )
    }

    fun selectAll(selectAll: Boolean) {
        if (selectAll) {
            selectedUrls.value = sourcesState.map { it.sourceUrl }.toSet()
        } else {
            selectedUrls.value = emptySet()
        }
        isSelectMode.value = selectedUrls.value.isNotEmpty()
    }

    fun revertSelection() {
        val allUrls = sourcesState.map { it.sourceUrl }.toSet()
        selectedUrls.value = allUrls - selectedUrls.value
        isSelectMode.value = selectedUrls.value.isNotEmpty()
    }

    private fun delSourceDialog() {
        showComposeConfirmDialog(
            title = getString(R.string.draw),
            message = getString(R.string.sure_del),
            positiveText = getString(R.string.yes),
            negativeText = getString(R.string.no),
            dangerPositive = true,
            onPositive = {
                val selection = getSelectedSources()
                viewModel.del(*selection.toTypedArray())
                selectedUrls.value = emptySet()
                isSelectMode.value = false
            }
        )
    }

    private fun upSourceFlow(searchKey: String? = null) {
        sourceFlowJob?.cancel()
        sourceFlowJob = lifecycleScope.launch {
            when {
                searchKey.isNullOrBlank() -> {
                    RssSourceKernel.flowAll()
                }

                searchKey == getString(R.string.enabled) -> {
                    RssSourceKernel.flowEnabled()
                }

                searchKey == getString(R.string.disabled) -> {
                    RssSourceKernel.flowDisabled()
                }

                searchKey == getString(R.string.need_login) -> {
                    RssSourceKernel.flowLogin()
                }

                searchKey == getString(R.string.no_group) -> {
                    RssSourceKernel.flowNoGroup()
                }

                searchKey.startsWith("group:") -> {
                    val key = searchKey.substringAfter("group:")
                    RssSourceKernel.flowGroupSearch(key)
                }

                else -> {
                    RssSourceKernel.flowSearch(searchKey)
                }
            }.catch {
                listLoading.value = false
                AppLog.put("订阅源管理界面更新数据出错", it)
            }.flowOn(IO).conflate().collect {
                val changed = sourcesState.replaceByIndex(it, ::sameRssSourceListContent)
                if (changed) rssDataVersion++
                listLoading.value = false
                val currentUrls = it.mapTo(mutableSetOf()) { source -> source.sourceUrl }
                selectedUrls.value = selectedUrls.value.filter { url -> url in currentUrls }.toSet()
                isSelectMode.value = selectedUrls.value.isNotEmpty()
                delay(100)
            }
        }
    }

    private fun showImportDialog() {
        val aCache = ACache.get(cacheDir = false)
        val cacheUrls: MutableList<String> = aCache
            .getAsString(importRecordKey)
            ?.splitNotBlank(",")
            ?.toMutableList() ?: mutableListOf()
        showComposeTextInputDialog(
            title = getString(R.string.import_on_line),
            hint = "url",
            positiveText = getString(android.R.string.ok),
            negativeText = getString(R.string.cancel),
            onPositive = { text ->
                if (text.isNotBlank()) {
                    if (text.isAbsUrl() && !cacheUrls.contains(text)) {
                        cacheUrls.add(0, text)
                        aCache.put(importRecordKey, cacheUrls.joinToString(","))
                    }
                    showDialogFragment(ImportRssSourceDialog(text))
                }
            }
        )
    }

    private fun toggleSourceSelection(source: RssSource) {
        val current = selectedUrls.value.toMutableSet()
        if (source.sourceUrl in current) {
            current.remove(source.sourceUrl)
        } else {
            current.add(source.sourceUrl)
        }
        selectedUrls.value = current
        isSelectMode.value = current.isNotEmpty()
    }

    private fun toggleSourceEnabled(source: RssSource, enabled: Boolean) {
        val updated = source.copy(enabled = enabled)
        val index = sourcesState.indexOfFirst { it.sourceUrl == source.sourceUrl }
        if (index >= 0) {
            // 写回必须走 SnapshotListUpdates（直接下标写在本项目上下文不落地，界面会定格）
            sourcesState.replaceAt(index, updated)
        }
        viewModel.update(updated)
    }

    private fun updateSelectedEnabled(enabled: Boolean) {
        val urls = selectedUrls.value
        if (urls.isEmpty()) return
        sourcesState.indices.forEach { index ->
            val source = sourcesState[index]
            if (source.sourceUrl in urls && source.enabled != enabled) {
                sourcesState.replaceAt(index, source.copy(enabled = enabled))
            }
        }
    }

    private fun sameRssSourceListContent(old: RssSource, new: RssSource): Boolean {
        return old.sourceUrl == new.sourceUrl &&
            old.sourceName == new.sourceName &&
            old.sourceIcon == new.sourceIcon &&
            old.sourceGroup == new.sourceGroup &&
            old.sourceComment == new.sourceComment &&
            old.enabled == new.enabled &&
            old.loginUrl == new.loginUrl &&
            old.lastUpdateTime == new.lastUpdateTime &&
            old.customOrder == new.customOrder &&
            old.type == new.type &&
            old.preload == new.preload &&
            old.cacheFirst == new.cacheFirst
    }

    private fun updateSearchQuery(query: String) {
        if (searchQueryState.value == query) {
            return
        }
        searchQueryState.value = query
        upSourceFlow(query)
    }

    private fun editSource(source: RssSource) {
        startActivity<RssSourceEditActivity> {
            putExtra("sourceUrl", source.sourceUrl)
        }
    }

    private fun sourceMenuActions(source: RssSource): List<AppManagementMenuAction> {
        return listOf(
            AppManagementMenuAction(getString(R.string.selection_to_top)) {
                viewModel.topSource(source)
            },
            AppManagementMenuAction(getString(R.string.selection_to_bottom)) {
                viewModel.bottomSource(source)
            },
            AppManagementMenuAction(
                text = getString(R.string.delete),
                danger = true
            ) {
                showComposeConfirmDialog(
                    title = getString(R.string.draw),
                    message = getString(R.string.sure_del) + "\n" + source.sourceName,
                    positiveText = getString(R.string.yes),
                    negativeText = getString(R.string.no),
                    dangerPositive = true,
                    onPositive = { viewModel.del(source) }
                )
            }
        )
    }

    private fun getSelectedSources(): List<RssSource> {
        val urls = selectedUrls.value
        return sourcesState.filter { it.sourceUrl in urls }
    }

    /** 批量移入回收站：提示「文章将被永久删除，还原仅恢复源配置」。 */
    private fun selectionMoveToRecycleBin() {
        val selection = getSelectedSources()
        if (selection.isEmpty()) return
        val urls = selection.map { it.sourceUrl }
        lifecycleScope.launch {
            val articleCount = kotlinx.coroutines.withContext(IO) {
                io.legado.app.help.source.SourceRecycleBinHelp.countRssArticlesForSources(urls)
            }
            val message = buildString {
                append(getString(R.string.move_to_recycle_bin_msg))
                if (articleCount > 0) {
                    append("\n")
                    append(getString(R.string.recycle_bin_move_rss_articles, articleCount))
                }
            }
            showComposeConfirmDialog(
                title = getString(R.string.draw),
                message = message,
                positiveText = getString(R.string.yes),
                negativeText = getString(R.string.no),
                onPositive = {
                    viewModel.moveToRecycleBin(selection)
                    selectedUrls.value = emptySet()
                    isSelectMode.value = false
                    showRecycleMoveUndo(
                        binding.root,
                        io.legado.app.help.source.SourceRecycleBinHelp.TYPE_RSS_SOURCE,
                        urls,
                        selection.size
                    )
                }
            )
        }
    }

    private fun checkSelectedInterval() {
        val urls = selectedUrls.value
        val positions = mutableListOf<Int>()
        sourcesState.forEachIndexed { index, source ->
            if (source.sourceUrl in urls) {
                positions.add(index)
            }
        }
        if (positions.isEmpty()) return
        val minPos = positions.min()
        val maxPos = positions.max()
        val newSelected = urls.toMutableSet()
        for (i in minPos..maxPos) {
            newSelected.add(sourcesState[i].sourceUrl)
        }
        selectedUrls.value = newSelected
    }

}

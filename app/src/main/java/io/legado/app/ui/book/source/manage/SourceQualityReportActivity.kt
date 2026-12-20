package io.legado.app.ui.book.source.manage

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.material.snackbar.Snackbar
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import io.legado.app.help.quality.QualityExportRow
import io.legado.app.help.quality.QualityHistory
import io.legado.app.help.quality.QualityHistoryStore
import io.legado.app.help.quality.QualityReportExport
import io.legado.app.help.quality.QualityReportExportStore
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.model.QualityCheckSession
import io.legado.app.model.QualityReportApplier
import io.legado.app.model.SourceQualityReport
import io.legado.app.model.SourceQualityScorer
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.AppManagementAction
import io.legado.app.ui.widget.compose.AppManagementLazyColumn
import io.legado.app.ui.widget.compose.AppManagementPalette
import io.legado.app.ui.widget.compose.AppManagementScaffold
import io.legado.app.ui.source.recycle.showRecycleMoveUndo
import io.legado.app.ui.widget.components.AppConfirmDialog
import io.legado.app.ui.widget.components.AppEditDialog
import io.legado.app.ui.widget.components.AppTagNavRow
import io.legado.app.ui.widget.components.EditField
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.rememberAppManagementPalette
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.launch

/**
 * 源质量体检结果页（import-source-quality-filter 场景2）
 *
 * 真机反馈修复（2026-09-13）：
 * - 样式对齐管理族：AppManagementScaffold 单源体系（顶栏/底栏/全选反选/palette 同源）
 * - 暂停/续跑：万条体检可暂停，恢复从断点续跑
 * - 删除反馈闭环：确认框明示"备份+删除"，执行后 toast "已删除 N 条 + 备份路径"，列表即时刷新
 * - 备份目录：Backup.backupPath/quality_backup（与整体备份同域）
 */
class SourceQualityReportActivity : AppCompatActivity() {

    private val viewModel by viewModels<SourceQualityReportViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val type = intent.getStringExtra("type") ?: QualityCheckSession.TAG_BOOK
        viewModel.init(type)
        AppLog.putDebugWithTag(
            QualityCheckSession.LOG_TAG,
            "结果页创建: type=$type",
            level = AppLog.Level.INFO
        )
        setContent {
            LegadoTheme {
                SourceQualityReportScreen(type = type, onBack = { finish() })
            }
        }
    }

    @Composable
    private fun SourceQualityReportScreen(type: String, onBack: () -> Unit) {
        val session: QualityCheckSession<*> = if (type == QualityCheckSession.TAG_BOOK) {
            QualityCheckSession.bookSession
        } else {
            QualityCheckSession.rssSession
        }
        val state by session.state.collectAsState()
        var filter by remember { mutableStateOf<SourceQualityScorer.UserState?>(null) }
        var showLowScoreOnly by remember { mutableStateOf(false) }
        // 选中键集：不得以 state.results 为 remember key（进度/暂停时 results copy 新实例会重置选中，
        // 真机反馈实锤：暂停后选中的源被清空→底栏消失→"全选不生效"）
        val selected = remember { mutableStateOf(setOf<String>()) }
        // "应用结果"确认框（quality-check-unify：体检报告→失效分组/weight 落库）
        var showApplyConfirm by remember { mutableStateOf(false) }
        // F70 删除回执条：删除后页内展示（条数 to 备份路径），替代一次性 toast
        var deleteReceipt by remember { mutableStateOf<Pair<Int, String>?>(null) }
        // R30.1 批量动作确认态：禁用/移入回收站二次确认 + 改分组输入框
        var showDisableConfirm by remember { mutableStateOf(false) }
        var showRecycleConfirm by remember { mutableStateOf(false) }
        var showGroupDialog by remember { mutableStateOf(false) }
        // R30.4 历史趋势：最近 5 次体检摘要（本次完成后自动刷新）+ 展开态
        var history by remember { mutableStateOf(QualityHistoryStore.load(session.typeTag)) }
        var showHistoryDetails by remember { mutableStateOf(false) }
        // 体检结束（running: true→false）时重读历史，拿到本次刚写入的摘要
        LaunchedEffect(state.running) {
            if (!state.running) {
                history = QualityHistoryStore.load(session.typeTag)
            }
        }
        // F69 结论卡计数：基于全部结果（非筛选后）统计，筛选时数字不跳动
        val summary = remember(state.results) {
            var usable = 0
            var suspect = 0
            var failed = 0
            var untested = 0
            state.results.forEach { (_, report) ->
                when (SourceQualityScorer.toUserState(report)) {
                    SourceQualityScorer.UserState.USABLE -> usable++
                    SourceQualityScorer.UserState.SUSPECT -> suspect++
                    SourceQualityScorer.UserState.FAILED -> failed++
                    SourceQualityScorer.UserState.UNTESTED -> untested++
                }
            }
            listOf(usable, suspect, failed, untested)
        }
        // 结果行 URL 键（稳定主键，删除/刷新后映射不漂移）
        val keyOf: (Any?) -> String = { s ->
            (s as? BookSource)?.bookSourceUrl ?: ((s as? RssSource)?.sourceUrl ?: "")
        }
        // R30.1：所选结果中「失败」项计数（确认框显示影响条数；移入回收站只作用于失败项）
        val selectedFailedCount = remember(selected.value, state.results) {
            state.results.count { (source, report) ->
                keyOf(source) in selected.value &&
                    SourceQualityScorer.toUserState(report) == SourceQualityScorer.UserState.FAILED
            }
        }
        val palette = rememberAppManagementPalette()
        val context = LocalContext.current

        val filteredResults = state.results
            .filter { (source, report) ->
                val userState = SourceQualityScorer.toUserState(report)
                val filterOk = filter == null || userState == filter
                val lowScoreOk = !showLowScoreOnly ||
                    (userState != SourceQualityScorer.UserState.FAILED && report.score < 60)
                filterOk && lowScoreOk
            }
            .sortedByDescending { it.second.score }

        // 暂停/继续（真机反馈：万条体检需暂停）
        val pauseLabel = if (session.hasPaused()) {
            stringResource(R.string.quality_report_resume)
        } else {
            stringResource(R.string.quality_report_pause)
        }

        AppManagementScaffold(
            title = stringResource(R.string.quality_report_title),
            selectedCount = selected.value.size,
            totalCount = filteredResults.size,
            onBack = onBack,
            topActions = listOf(
                // R30.2：导出体检报告（CSV + Markdown，脱敏后写 MediaStore）
                AppManagementAction(
                    text = stringResource(R.string.quality_report_export),
                    iconRes = R.drawable.ic_export,
                    onClick = {
                        if (state.results.isEmpty()) {
                            toastOnUi(getString(R.string.quality_report_export_failed))
                        } else {
                            viewModel.exportReport(
                                context = context,
                                typeTag = type,
                                rows = buildExportRows(state.results)
                            ) { location ->
                                if (location != null) {
                                    toastOnUi(getString(R.string.quality_report_export_done, location))
                                } else {
                                    toastOnUi(getString(R.string.quality_report_export_failed))
                                }
                            }
                        }
                    }
                )
            ),
            bottomActions = listOf(
                // R30.1：选中 FAILED 项移入回收站（二次确认显示影响条数；移入后 5 秒可撤销）
                AppManagementAction(
                    text = stringResource(R.string.quality_report_recycle),
                    onClick = {
                        if (selected.value.isEmpty()) return@AppManagementAction
                        if (selectedFailedCount == 0) {
                            toastOnUi(getString(R.string.quality_report_recycle_none))
                        } else {
                            showRecycleConfirm = true
                        }
                    }
                ),
                // R30.1：批量改分组（输入框留空 = 清空分组）
                AppManagementAction(
                    text = stringResource(R.string.quality_report_group),
                    onClick = {
                        if (selected.value.isNotEmpty()) showGroupDialog = true
                    }
                ),
                // quality-check-unify：应用结果（体检报告→失效分组/weight 落库，收编"校验所选"能力）
                AppManagementAction(
                    text = stringResource(R.string.quality_report_apply),
                    onClick = {
                        val keys = selected.value
                        when {
                            keys.isEmpty() -> Unit
                            state.running -> toastOnUi(getString(R.string.quality_report_apply_running))
                            else -> showApplyConfirm = true
                        }
                    }
                ),
                // P4：禁用为主按钮（R30.1：二次确认显示影响条数，执行后可一键恢复）
                AppManagementAction(
                    text = stringResource(R.string.quality_report_disable),
                    primary = true,
                    onClick = {
                        val keys = selected.value
                        if (keys.isNotEmpty()) {
                            AppLog.putDebugWithTag(
                                QualityCheckSession.LOG_TAG,
                                "UI 禁用点击: count=${keys.size}",
                                level = AppLog.Level.INFO
                            )
                            showDisableConfirm = true
                        }
                    }
                ),
                AppManagementAction(
                    text = stringResource(R.string.quality_report_delete),
                    danger = true,
                    onClick = {
                        val keys = selected.value
                        if (keys.isEmpty()) return@AppManagementAction
                        // S6：确认框明示"先备份再删除"
                        // 弹窗族收口（B2.1 M1 弹窗收尾）：原 androidx.appcompat AlertDialog.Builder
                        // 改走 Compose 弹窗族，destructive 语义由 dangerPositive 统一到 AppSemanticColors.Danger
                        showComposeConfirmDialog(
                            title = getString(R.string.quality_report_delete),
                            message = getString(R.string.quality_report_delete_confirm, keys.size),
                            positiveText = getString(R.string.ok),
                            negativeText = getString(R.string.cancel),
                            dangerPositive = true,
                            onPositive = {
                                AppLog.putDebugWithTag(
                                    QualityCheckSession.LOG_TAG,
                                    "UI 删除确认: count=${keys.size}",
                                    level = AppLog.Level.INFO
                                )
                                viewModel.deleteSelected(this@SourceQualityReportActivity, session, keys, keyOf) { path ->
                                    // F70：删除回执由 toast 升级为页内结果条（路径可复制）
                                    deleteReceipt = keys.size to path
                                    selected.value = emptySet()
                                }
                            }
                        )
                    }
                )
            ),
            onSelectAll = {
                // 全选语义对齐管理族基准（TxtTocRule/DictRule：onSelectAll(!allSelected)）：
                // 未全选→全选；已全选→清空。
                // 真机 bug 修复：原实现分支写反（选中 1 条后点"全选"反而清空选中→"全选不生效"）
                val before = selected.value.size
                val allKeys = filteredResults.map { keyOf(it.first) }.toSet()
                val willSelectAll = allKeys.isEmpty() || !selected.value.containsAll(allKeys)
                selected.value = if (willSelectAll) allKeys else emptySet()
                AppLog.putDebugWithTag(
                    QualityCheckSession.LOG_TAG,
                    "全选点击: before=$before after=${selected.value.size} 可见=${allKeys.size}",
                    level = AppLog.Level.INFO
                )
            },
            onInvertSelection = {
                val before = selected.value.size
                selected.value = filteredResults.map { keyOf(it.first) }.toSet() - selected.value
                AppLog.putDebugWithTag(
                    QualityCheckSession.LOG_TAG,
                    "反选点击: before=$before after=${selected.value.size}",
                    level = AppLog.Level.INFO
                )
            }
        ) { palette ->
            // UI 规范归位（2026-09-13 用户批评：暗色下文字黑色看不清）：
            // 内容区取色必须走 AppManagementPalette 直色（ThemeStore 链），
            // 禁止 MaterialTheme.colorScheme（M3 派生色不随主题背景，H9/H11 铁律）
            val settings = palette.settings
            Column(modifier = Modifier.fillMaxSize()) {
                // 进度条（体检中）+ 显式暂停/继续按钮（真机反馈：暂停不能藏在右上角三点菜单里）
                if (state.running || session.hasPaused()) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            text = if (state.running) {
                                stringResource(
                                    R.string.quality_report_progress, state.checked, state.total, state.failedCount
                                )
                            } else {
                                stringResource(R.string.quality_report_paused_hint, state.checked, state.total)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = settings.secondaryText
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LinearProgressIndicator(
                                progress = { if (state.total > 0) state.checked.toFloat() / state.total else 0f },
                                color = settings.accent,
                                trackColor = Color(settings.row),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 6.dp)
                            )
                            // 暂停/继续按钮：管理族底栏同款 LegadoMiuixActionButton（禁止 M3 OutlinedButton 裸色）
                            LegadoMiuixActionButton(
                                text = pauseLabel,
                                palette = palette.miuix,
                                onClick = {
                                    if (state.running) {
                                        AppLog.putDebugWithTag(
                                            QualityCheckSession.LOG_TAG,
                                            "UI 暂停点击: 已检=${state.checked}/${state.total}",
                                            level = AppLog.Level.INFO
                                        )
                                        viewModel.pause(session)
                                    } else if (session.hasPaused()) {
                                        AppLog.putDebugWithTag(
                                            QualityCheckSession.LOG_TAG,
                                            "UI 续跑点击",
                                            level = AppLog.Level.INFO
                                        )
                                        viewModel.resume(session)
                                    }
                                },
                                primary = true,
                                minWidth = 72.dp,
                                minHeight = 34.dp,
                                insidePadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                    }
                }

                // F69 一次性结论卡（顶部）：可用/可疑/失败/未校验 四态计数，点按复用筛选
                SummaryCard(summary = summary, filter = filter, settings = settings) {
                    filter = if (filter == it) null else it
                }

                // R30.4 历史趋势卡：「上次：X% 可用 · N 天前」，点按展开最近 5 次
                QualityHistory.previousOf(history, session.lastSummaryTimestamp())?.let { previous ->
                    TrendCard(
                        previous = previous,
                        history = history,
                        expanded = showHistoryDetails,
                        settings = settings,
                        onToggle = { showHistoryDetails = !showHistoryDetails }
                    )
                }

                // 四态筛选 chips（P5 白话；含 F69 复用的"可用"chip，横向可滚动防溢出）
                // R16 / tasks 16.6：筛选语义 = 小药丸轨（AppTagNavRow），替代自绘 FilterChip
                val usableLabel = stringResource(R.string.import_check_state_usable)
                val failedLabel = stringResource(R.string.import_check_state_failed)
                val suspectLabel = stringResource(R.string.import_check_state_suspect)
                val untestedLabel = stringResource(R.string.import_check_state_untested)
                val lowScoreLabel = stringResource(R.string.import_check_low_score)
                val stateFilters = listOf(
                    SourceQualityScorer.UserState.USABLE,
                    SourceQualityScorer.UserState.FAILED,
                    SourceQualityScorer.UserState.SUSPECT,
                    SourceQualityScorer.UserState.UNTESTED
                )
                AppTagNavRow(
                    items = listOf(usableLabel, failedLabel, suspectLabel, untestedLabel, lowScoreLabel),
                    selectedIndices = buildSet {
                        stateFilters.forEachIndexed { index, state ->
                            if (filter == state) add(index)
                        }
                        if (showLowScoreOnly) add(stateFilters.size)
                    },
                    onSelected = { index ->
                        val state = stateFilters.getOrNull(index)
                        if (state == null) {
                            showLowScoreOnly = !showLowScoreOnly
                        } else {
                            AppLog.putDebugWithTag(
                                QualityCheckSession.LOG_TAG,
                                "筛选切换: state=$state selected=${filter != state}",
                                level = AppLog.Level.INFO
                            )
                            filter = if (filter == state) null else state
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )

                // F70 删除回执条：页内结果条（替代一次性 toast），路径只读 + 一键复制
                deleteReceipt?.let { (count, path) ->
                    ResultReceiptBar(
                        count = count,
                        path = path,
                        settings = settings,
                        miuixPalette = palette.miuix,
                        onCopy = {
                            sendToClip(path)
                            toastOnUi(getString(R.string.quality_report_path_copied))
                        },
                        onDismiss = { deleteReceipt = null }
                    )
                }

                // 列表容器收敛（2026-09-26）：与书源管理同容器（项间距 8dp + 快速滚动条 + 导航栏内边距），
                // 行间距不再由页内自绘分隔线承载
                AppManagementLazyColumn(
                    palette = palette,
                    modifier = Modifier.weight(1f)
                ) {
                    itemsIndexed(filteredResults, key = { _, (s, _) -> keyOf(s) }) { _, (source, report) ->
                        val url = keyOf(source)
                        ReportRow(
                            name = (source as? BookSource)?.bookSourceName
                                ?: (source as RssSource).sourceName,
                            report = report,
                            checked = selected.value.contains(url),
                            palette = palette,
                            onToggle = {
                                selected.value = if (selected.value.contains(url)) {
                                    selected.value - url
                                } else {
                                    selected.value + url
                                }
                            }
                        )
                    }
                }
            }
        }

        // 应用结果确认框（弹框族基线 AppConfirmDialog）
        if (showApplyConfirm) {
            val applyCount = selected.value.size
            AppConfirmDialog(
                title = stringResource(R.string.quality_report_apply),
                body = stringResource(R.string.quality_report_apply_confirm, applyCount),
                confirmText = stringResource(R.string.ok),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    showApplyConfirm = false
                    val keys = selected.value
                    AppLog.putDebugWithTag(
                        QualityCheckSession.LOG_TAG,
                        "UI 应用结果确认: count=$applyCount",
                        level = AppLog.Level.INFO
                    )
                    viewModel.applyResults(session, keys) { applied ->
                        toastOnUi(getString(R.string.quality_report_applied_toast, applied))
                    }
                },
                onDismiss = { showApplyConfirm = false }
            )
        }

        // R30.1：禁用二次确认（显示影响条数）；确认后 Snackbar 提供「恢复」一键重新启用
        if (showDisableConfirm) {
            val disableCount = selected.value.size
            AppConfirmDialog(
                title = stringResource(R.string.quality_report_disable),
                body = stringResource(R.string.quality_report_disable_confirm, disableCount),
                confirmText = stringResource(R.string.ok),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    showDisableConfirm = false
                    val keys = selected.value
                    viewModel.disableSelected(session, keys, keyOf) {
                        toastOnUi(getString(R.string.quality_report_disabled_toast, keys.size))
                        selected.value = emptySet()
                        // 禁用后可一键恢复：Snackbar 动作在 LENGTH_LONG 内可点
                        try {
                            Snackbar.make(
                                findViewById<View>(android.R.id.content),
                                getString(R.string.quality_report_disabled_toast, keys.size),
                                Snackbar.LENGTH_LONG
                            ).setAction(getString(R.string.quality_report_restore)) {
                                viewModel.enableSelected(session, keys) { restored ->
                                    toastOnUi(getString(R.string.quality_report_restored_toast, restored))
                                }
                            }.show()
                        } catch (_: Throwable) {
                            // 无合适根视图时上面 toast 已兜底
                        }
                    }
                },
                onDismiss = { showDisableConfirm = false }
            )
        }

        // R30.1：失败源移入回收站确认（显示失败项条数）；移入后复用 RecycleMoveUndo 5 秒撤销
        if (showRecycleConfirm) {
            val recycleCount = selectedFailedCount
            AppConfirmDialog(
                title = stringResource(R.string.quality_report_recycle),
                body = stringResource(R.string.quality_report_recycle_confirm, recycleCount),
                confirmText = stringResource(R.string.ok),
                dismissText = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {
                    showRecycleConfirm = false
                    val keys = selected.value
                    val typeTag = session.typeTag
                    viewModel.moveFailedToRecycleBin(session, keys) { moved ->
                        if (moved.isEmpty()) {
                            toastOnUi(getString(R.string.quality_report_recycle_none))
                        } else {
                            selected.value = emptySet()
                            showRecycleMoveUndo(
                                findViewById<View>(android.R.id.content),
                                if (typeTag == QualityCheckSession.TAG_BOOK) {
                                    SourceRecycleBinHelp.TYPE_BOOK_SOURCE
                                } else {
                                    SourceRecycleBinHelp.TYPE_RSS_SOURCE
                                },
                                moved,
                                moved.size
                            )
                        }
                    }
                },
                onDismiss = { showRecycleConfirm = false }
            )
        }

        // R30.1：批量改分组输入框（留空 = 清空分组）
        if (showGroupDialog) {
            AppEditDialog(
                title = stringResource(R.string.quality_report_group),
                fields = listOf(
                    EditField(
                        label = stringResource(R.string.quality_report_group_field),
                        initial = "",
                        singleLine = true
                    )
                ),
                confirmText = stringResource(R.string.ok),
                cancelText = stringResource(R.string.cancel),
                onConfirm = { values ->
                    showGroupDialog = false
                    val keys = selected.value
                    viewModel.updateGroup(session, keys, values.firstOrNull()) { updated ->
                        toastOnUi(getString(R.string.quality_report_group_done, updated))
                        selected.value = emptySet()
                    }
                },
                onDismiss = { showGroupDialog = false }
            )
        }
    }


    /** R30.2：会话结果 → 脱敏导出行（源名/状态/分数/覆盖度/失败维度/证据摘要） */
    private fun buildExportRows(results: List<Pair<*, SourceQualityReport>>): List<QualityExportRow> =
        QualityReportExport.rowsFromReports(
            results.map { (source, report) ->
                val name = when (source) {
                    is BookSource -> source.bookSourceName
                    is RssSource -> source.sourceName
                    else -> ""
                }
                name to report
            }
        )

}

/**
 * 体检结果页 ViewModel：会话操作桥接
 */
class SourceQualityReportViewModel : ViewModel() {

    fun init(type: String) = Unit

    fun pause(session: QualityCheckSession<*>) = session.pause()

    fun resume(session: QualityCheckSession<*>) = session.resume()

    fun disableSelected(session: QualityCheckSession<*>, urls: Set<String>, keyOf: (Any) -> String, done: () -> Unit) {
        viewModelScope.launch {
            @Suppress("UNCHECKED_CAST")
            (session as QualityCheckSession<Any>).disableSelected(urls)
            done()
        }
    }

    /** R30.1：选中失败源移入回收站，done 返回实际移入键集（空 = 无失败项） */
    fun moveFailedToRecycleBin(
        session: QualityCheckSession<*>,
        urls: Set<String>,
        done: (List<String>) -> Unit
    ) {
        viewModelScope.launch {
            @Suppress("UNCHECKED_CAST")
            val moved = (session as QualityCheckSession<Any>).moveFailedToRecycleBin(urls)
            done(moved)
        }
    }

    /** R30.1：批量改分组，done 返回更新条数 */
    fun updateGroup(
        session: QualityCheckSession<*>,
        urls: Set<String>,
        group: String?,
        done: (Int) -> Unit
    ) {
        viewModelScope.launch {
            @Suppress("UNCHECKED_CAST")
            val updated = (session as QualityCheckSession<Any>).updateGroup(urls, group)
            done(updated)
        }
    }

    /** R30.1：一键恢复启用所选源，done 返回恢复条数 */
    fun enableSelected(
        session: QualityCheckSession<*>,
        urls: Set<String>,
        done: (Int) -> Unit
    ) {
        viewModelScope.launch {
            @Suppress("UNCHECKED_CAST")
            val restored = (session as QualityCheckSession<Any>).enableSelected(urls)
            done(restored)
        }
    }

    fun deleteSelected(activity: SourceQualityReportActivity, session: QualityCheckSession<*>, urls: Set<String>, keyOf: (Any) -> String, done: (String) -> Unit) {
        viewModelScope.launch {
            @Suppress("UNCHECKED_CAST")
            val path = (session as QualityCheckSession<Any>).deleteSelected(activity, urls)
            done(path)
        }
    }

    /**
     * 应用体检结果（quality-check-unify 桥接）：按选中键集过滤结果，分流书源/订阅源落库
     */
    fun applyResults(session: QualityCheckSession<*>, urls: Set<String>, done: (Int) -> Unit) {
        viewModelScope.launch {
            val checkDomain = session.lastCheckDomain()
            // 结果行 URL 键（与 Screen 侧 keyOf 同语义）
            val keyOf: (Any) -> String = { s ->
                (s as? BookSource)?.bookSourceUrl ?: ((s as? RssSource)?.sourceUrl ?: "")
            }
            @Suppress("UNCHECKED_CAST")
            val results = (session as QualityCheckSession<Any>).state.value.results
                .filter { (s, _) -> keyOf(s) in urls }
            val applied = when (session.typeTag) {
                QualityCheckSession.TAG_BOOK -> {
                    @Suppress("UNCHECKED_CAST")
                    QualityReportApplier.applyBookReports(
                        results.filterIsInstance<Pair<BookSource, SourceQualityReport>>(),
                        checkDomain
                    )
                }
                else -> {
                    @Suppress("UNCHECKED_CAST")
                    QualityReportApplier.applyRssReports(
                        results.filterIsInstance<Pair<RssSource, SourceQualityReport>>(),
                        checkDomain
                    )
                }
            }
            done(applied)
        }
    }

    /**
     * R30.2：导出体检报告（CSV + Markdown），IO 线程生成并经 [QualityReportExportStore] 落盘。
     * @param onDone 成功为写入位置描述（文件名/路径），失败为 null（日志已记 WARN）
     */
    fun exportReport(
        context: Context,
        typeTag: String,
        rows: List<QualityExportRow>,
        onDone: (String?) -> Unit
    ) {
        viewModelScope.launch {
            val timestamp = System.currentTimeMillis()
            val base = QualityReportExport.fileBaseName(timestamp)
            val result = kotlin.runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val csv = QualityReportExport.toCsv(rows)
                    val md = QualityReportExport.toMarkdown(rows, timestamp)
                    val appContext = context.applicationContext
                    val csvLoc = QualityReportExportStore.save(
                        appContext, "$base.csv", QualityReportExportStore.MIME_CSV, csv
                    )
                    val mdLoc = QualityReportExportStore.save(
                        appContext, "$base.md", QualityReportExportStore.MIME_MARKDOWN, md
                    )
                    "$csvLoc, $mdLoc"
                }
            }
            result.onFailure { e ->
                AppLog.putDebugWithTag(
                    QualityCheckSession.LOG_TAG,
                    "体检报告导出失败: type=$typeTag error=${e.javaClass.simpleName}",
                    level = AppLog.Level.WARN
                )
            }
            onDone(result.getOrNull())
        }
    }
}

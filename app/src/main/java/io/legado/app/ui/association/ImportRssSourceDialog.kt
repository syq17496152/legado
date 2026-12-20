package io.legado.app.ui.association

import android.annotation.SuppressLint
import android.content.DialogInterface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Comment
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.RssSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.JsImportConfirmRequest
import io.legado.app.model.CheckDepth
import io.legado.app.model.ImportCheck
import io.legado.app.model.DimState
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppModalBottomSheet
import io.legado.app.ui.widget.components.AppConfirmDialog
import io.legado.app.ui.widget.components.ImportItem
import io.legado.app.ui.widget.components.ImportSourceSheet
import io.legado.app.ui.widget.components.ImportState
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextFormDialogWithChecks
import io.legado.app.ui.widget.dialog.CodeDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi

/**
 * 导入rss源弹出窗口（S6 支干样板：改用 [ImportSourceSheet] Compose 组件渲染）。
 *
 * 业务逻辑（importSource/importSelect/comparisonSource）全部保留在 [ImportRssSourceViewModel]，
 * 本类仅做 ViewModel 状态到 Compose 的桥接：
 *  - LiveData（successLiveData/errorLiveData）→ Fragment 级 Compose 状态字段（mutableStateOf）
 *  - 普通 ArrayList（allSources/checkSources/selectStatus）→ remember 派生 + SnapshotStateList 镜像
 */
class ImportRssSourceDialog() : ComposeDialogFragment(),
    CodeDialog.Callback {

    constructor(source: String, finishOnDismiss: Boolean = false) : this() {
        arguments = Bundle().apply {
            putString("source", source)
            putBoolean("finishOnDismiss", finishOnDismiss)
        }
    }

    override val dialogTheme: Int = R.style.Theme_Legado_ComposeDialog_Bottom
    override val dialogGravity: Int = Gravity.BOTTOM
    override val dialogWindowAnimations: Int = R.style.AnimDialogBottom

    private val viewModel by viewModels<ImportRssSourceViewModel>()

    /** 编辑 CodeDialog 保存后递增，驱动 items 重新派生 */
    private val editTick = mutableIntStateOf(0)

    /** 单文件 JS 订阅源执行前确认请求（js-rss-source AD-07） */
    private val jsConfirmRequest = mutableStateOf<JsImportConfirmRequest?>(null)

    /** LiveData → Compose 状态桥接（Fragment 主线程写入，触发重组） */
    private val successCount = mutableStateOf<Int?>(null)
    private val errorLive = mutableStateOf<String?>(null)

    /** 合集下载进度（已完成/总数），来自 progressLiveData 桥接（spinner-fix delta 2026-09-05） */
    private val progressState = mutableStateOf<Pair<Int, Int>?>(null)

    /** 校验进度（已校验/总数/已过滤），来自 checkProgressLiveData 桥接 */
    private val checkProgressState = mutableStateOf<Triple<Int, Int, Int>?>(null)

    /** 复核窗口数据（过滤结果非空时弹出） */
    private var reviewOutcome by mutableStateOf<ImportCheckOutcome?>(null)

    /** 全选恢复二次确认（P3） */
    private var showRestoreAllConfirm by mutableStateOf(false)

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        // 弹框被关闭等同拒绝执行脚本，避免协程挂到超时
        jsConfirmRequest.value?.let { viewModel.answerJsConfirm(it, false) }
        jsConfirmRequest.value = null
        if (arguments?.getBoolean("finishOnDismiss") == true) {
            activity?.finish()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("NotifyDataSetChanged")
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    ImportRssSourceSheetContent()
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val source = arguments?.getString("source")
        if (source.isNullOrEmpty()) {
            dismiss()
            return
        }
        viewModel.successLiveData.observe(viewLifecycleOwner) {
            successCount.value = it
        }
        viewModel.errorLiveData.observe(viewLifecycleOwner) {
            errorLive.value = it
        }
        viewModel.progressLiveData.observe(viewLifecycleOwner) {
            progressState.value = it
        }
        viewModel.checkProgressLiveData.observe(viewLifecycleOwner) {
            checkProgressState.value = it
        }
        // 单文件 JS 订阅源：执行前确认；用户拒绝则静默关闭（与书源导入同体验）
        viewModel.jsConfirmLiveData.observe(viewLifecycleOwner) {
            jsConfirmRequest.value = it
        }
        viewModel.jsCancelledLiveData.observe(viewLifecycleOwner) {
            if (it == true) dismissAllowingStateLoss()
        }
        viewModel.importSource(source)
    }

    @Composable
    private fun ImportRssSourceSheetContent() {
        var keepName by remember { mutableStateOf(AppConfig.importKeepName) }
        var keepGroup by remember { mutableStateOf(AppConfig.importKeepGroup) }
        var keepEnable by remember { mutableStateOf(AppConfig.importKeepEnable) }
        var showComment by remember { mutableStateOf(AppConfig.importShowComment) }

        val selectFlags = remember { viewModel.selectStatus.toList().toMutableStateList() }
        LaunchedEffect(successCount.value) {
            if (successCount.value != null) {
                selectFlags.clear()
                selectFlags.addAll(viewModel.selectStatus)
            }
        }

        val items = remember(successCount.value, editTick.intValue) {
            viewModel.allSources.mapIndexed { index, s ->
                val local = viewModel.checkSources.getOrNull(index)
                val l1 = viewModel.l1Reports.getOrNull(index)
                val filtered = l1?.deterministicFail == true
                val state = when {
                    filtered -> ImportState.FILTERED
                    local == null -> ImportState.NEW
                    s.lastUpdateTime > local.lastUpdateTime -> ImportState.UPDATE
                    else -> ImportState.EXIST
                }
                val detail = if (filtered) {
                    l1?.dimensions?.values?.firstOrNull { it.state == DimState.FAIL }?.evidence
                } else null
                ImportItem(s.sourceName, s.sourceComment, state, detail)
            }
        }

        val loading = successCount.value == null && errorLive.value == null
        // 进度挂 title：校验进度优先于合集下载进度
        val sheetTitle = when {
            checkProgressState.value != null && viewModel.checkRunning -> {
                val (done, total, filtered) = checkProgressState.value!!
                getString(R.string.import_check_imported_batch, done, total, filtered)
            }
            progressState.value != null -> {
                val (done, total) = progressState.value!!
                "${getString(R.string.import_rss_source)} · ${getString(R.string.import_fetching_progress, done, total)}"
            }
            else -> getString(R.string.import_rss_source)
        }
        val errorMsg = errorLive.value ?: if (successCount.value != null && successCount.value == 0) {
            getString(R.string.wrong_format)
        } else {
            null
        }

        val menuActions = listOf(
            MenuAction(Icons.Default.Add, getString(R.string.diy_source_group)) {
                alertCustomGroup()
            },
            MenuAction(
                Icons.Default.TextFields,
                getString(R.string.keep_original_name),
                checked = keepName
            ) {
                keepName = !keepName
                putPrefBoolean(PreferKey.importKeepName, keepName)
            },
            MenuAction(Icons.Default.Folder, getString(R.string.keep_group), checked = keepGroup) {
                keepGroup = !keepGroup
                putPrefBoolean(PreferKey.importKeepGroup, keepGroup)
            },
            MenuAction(Icons.Default.ToggleOn, getString(R.string.keep_enable), checked = keepEnable) {
                keepEnable = !keepEnable
                AppConfig.importKeepEnable = keepEnable
            },
            MenuAction(
                Icons.Default.Comment,
                getString(R.string.show_source_comment),
                checked = showComment
            ) {
                showComment = !showComment
                AppConfig.importShowComment = showComment
            }
        )

        ImportSourceSheet(
            title = sheetTitle,
            items = items,
            selected = selectFlags,
            showComment = showComment,
            onToggleSelect = { index ->
                if (index < viewModel.selectStatus.size && index < selectFlags.size) {
                    viewModel.selectStatus[index] = !viewModel.selectStatus[index]
                    selectFlags[index] = viewModel.selectStatus[index]
                }
            },
            onToggleSelectAll = {
                val all = viewModel.isSelectAll
                viewModel.selectStatus.forEachIndexed { i, _ ->
                    viewModel.selectStatus[i] = !all
                    if (i < selectFlags.size) selectFlags[i] = !all
                }
            },
            onEditItem = { index -> openCodeDialog(index) },
            onImport = { doImport() },
            onDismiss = { attemptDismiss() },
            menuActions = menuActions,
            loading = loading,
            errorMsg = errorMsg
        )

        // 单文件 JS 订阅源执行前确认（来料脚本不得无提示执行）
        jsConfirmRequest.value?.let { request ->
            AppConfirmDialog(
                title = stringResource(R.string.import_js_confirm_title),
                body = stringResource(R.string.import_js_confirm_message, request.scriptLength),
                confirmText = stringResource(R.string.ok),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    jsConfirmRequest.value = null
                    viewModel.answerJsConfirm(request, true)
                },
                onDismiss = {
                    jsConfirmRequest.value = null
                    viewModel.answerJsConfirm(request, false)
                }
            )
        }

        // 过滤复核弹层（P3/P8）
        reviewOutcome?.let { outcome ->
            FilteredReviewSheet(
                outcome = outcome,
                onRestore = { indexes, autoDisable ->
                    reviewOutcome = null
                    val waitDialog = WaitDialog(requireContext())
                    waitDialog.show()
                    viewModel.restoreFiltered(indexes, autoDisable) {
                        waitDialog.dismiss()
                        toastOnUi(getString(R.string.import_check_filtered_summary, outcome.imported, indexes.size))
                        dismissAllowingStateLoss()
                    }
                },
                onRestoreAll = {
                    showRestoreAllConfirm = true
                },
                onDismiss = { reviewOutcome = null }
            )
        }

        // P3：全选恢复二次确认（弹框族基线：统一 AppConfirmDialog，禁止裸 M3 AlertDialog）
        if (showRestoreAllConfirm) {
            val outcome = reviewOutcome
            AppConfirmDialog(
                title = stringResource(R.string.import_check_filtered_title),
                body = stringResource(R.string.import_check_restore_all_confirm, outcome?.filtered?.size ?: 0),
                confirmText = stringResource(R.string.ok),
                dismissText = stringResource(R.string.cancel),
                onConfirm = {
                    showRestoreAllConfirm = false
                    outcome?.let {
                        reviewOutcome = null
                        val waitDialog = WaitDialog(requireContext())
                        waitDialog.show()
                        viewModel.restoreFiltered(it.filtered.map { f -> f.index }, false) {
                            waitDialog.dismiss()
                            toastOnUi(getString(R.string.import_check_filtered_summary, it.imported, it.filtered.size))
                            dismissAllowingStateLoss()
                        }
                    }
                },
                onDismiss = { showRestoreAllConfirm = false }
            )
        }
    }

    /** 校验中关闭拦截（P2：直接取消 / 导入已通过源） */
    private fun attemptDismiss() {
        if (viewModel.checkRunning) {
            // R10.3：原生 AlertDialog → Compose 弹层（与全站弹层同一套阴影/圆角/动效）
            showComposeConfirmDialog(
                title = getString(R.string.import_check_stop_or_cancel),
                positiveText = getString(R.string.import_check_stop_pass),
                negativeText = getString(R.string.import_check_stop_cancel),
                onPositive = {
                    viewModel.cancelCheck(landPassed = true)
                    dismissAllowingStateLoss()
                },
                onNegative = {
                    viewModel.cancelCheck(landPassed = false)
                    dismissAllowingStateLoss()
                }
            )
        } else {
            dismissAllowingStateLoss()
        }
    }

    private fun doImport() {
        // 导入校验分流：开启且深度>L1 走校验导入
        if (ImportCheck.enabled && ImportCheck.depth != CheckDepth.L1) {
            doImportWithCheck()
            return
        }
        val waitDialog = WaitDialog(requireContext())
        waitDialog.show()
        viewModel.importSelect {
            waitDialog.dismiss()
            dismissAllowingStateLoss()
        }
    }

    private fun doImportWithCheck() {
        checkProgressState.value = null
        val waitDialog = WaitDialog(requireContext())
        waitDialog.show()
        viewModel.importSelectWithCheck(
            onProgress = { _, _, _ -> },
            onComplete = { outcome ->
                waitDialog.dismiss()
                when {
                    outcome == null -> Unit
                    outcome.networkDown -> {
                        toastOnUi(getString(R.string.import_check_network_down, outcome.unCheckedCount))
                        dismissAllowingStateLoss()
                    }
                    outcome.filtered.isEmpty() -> dismissAllowingStateLoss()
                    else -> reviewOutcome = outcome
                }
            }
        )
    }

    private fun openCodeDialog(index: Int) {
        val source = viewModel.allSources.getOrNull(index) ?: return
        showDialogFragment(
            CodeDialog(
                GSON.toJson(source),
                disableEdit = false,
                requestId = index.toString()
            )
        )
    }

    private fun alertCustomGroup() {
        showComposeTextFormDialogWithChecks(
            title = getString(R.string.diy_edit_source_group),
            labels = listOf(getString(R.string.group_name)),
            initialValues = listOf(""),
            checkboxLabels = listOf(getString(R.string.add_group)),
            checkedIndices = emptySet(),
            positiveText = getString(android.R.string.ok),
            negativeText = getString(R.string.cancel),
            onPositive = { values, checks ->
                viewModel.isAddGroup = checks.getOrElse(0) { false }
                viewModel.groupName = values.getOrNull(0)?.trim().orEmpty()
            }
        )
    }

    override fun onCodeSave(code: String, requestId: String?) {
        requestId?.toInt()?.let {
            GSON.fromJsonObject<RssSource>(code).getOrNull()?.let { source ->
                viewModel.allSources[it] = source
                editTick.intValue++
            }
        }
    }

}

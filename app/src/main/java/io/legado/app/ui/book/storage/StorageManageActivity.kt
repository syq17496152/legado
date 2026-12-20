package io.legado.app.ui.book.storage

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.R
import io.legado.app.base.BaseActivity
import androidx.viewbinding.ViewBinding
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.ui.book.cache.CacheStorageDetail
import io.legado.app.ui.book.cache.formatBytes
import io.legado.app.ui.book.cache.storageCategoryNameRes
import io.legado.app.ui.book.cache.storageSkipReasonRes
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.utils.toastOnUi

/**
 * 书库存储管理页（L-B15，S2 列表族 + 统计卡）。
 *
 * R24：分项从 4 类扩到 8 类（书籍/视频/音频/WebView/TTS/图片/下载文件/备份与导入 tmp），
 * 统计与删除统一走 `StorageKernel`（G-22 单源，含 LongTask 接入与保护护栏）。
 * 「一键清理」改为 **dry-run 预估确认**：先取可再生成类别与总大小，确认后才执行删除；
 * 分项删除被保护跳过时展示可读原因（不允许只 toast「删除失败」）。
 */
class StorageManageActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }
    private val viewModel by viewModels<StorageManageViewModel>()

    // Compose 桥接状态
    private var composeItems by mutableStateOf(listOf<StorageManageDisplayItem>())
    private var composeTotalSize by mutableStateOf("")
    private var composeIsLoading by mutableStateOf(true)
    private var composeError by mutableStateOf<String?>(null)
    /** R24.3：dry-run 预估文案；非空即展示一键清理确认弹窗 */
    private var composeClearPlanText by mutableStateOf<String?>(null)
    // 原始分项数据（删除需用 id / deletePaths）
    private var currentDetails = listOf<CacheStorageDetail>()

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（1.5 封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initComposeHost()
        loadData()
    }

    private fun initComposeHost() {
        binding.root.attachComposeContent {
            LegadoTheme {
                StorageManageScreen(
                    items = composeItems,
                    totalSize = composeTotalSize,
                    isLoading = composeIsLoading,
                    loadError = composeError,
                    clearPlanText = composeClearPlanText,
                    onBack = { finish() },
                    onItemClick = { /* 详情弹窗由 Screen 内部 AppTextDialog 管理 */ },
                    onDeleteConfirm = { index -> confirmDelete(index) },
                    onClearAllRequest = { requestClearAllPlan() },
                    onClearAllConfirm = { executeClearAll() },
                    onDismissClearPlan = { composeClearPlanText = null },
                    onRefresh = { loadData() }
                )
            }
        }
    }

    private fun loadData() {
        composeIsLoading = true
        composeError = null
        viewModel.buildStorageBreakdown().onSuccess { list ->
            composeIsLoading = false
            currentDetails = list
            composeItems = list.map { detail ->
                StorageManageDisplayItem(
                    name = getString(detail.nameRes),
                    size = formatBytes(detail.bytes),
                    path = detail.deletePaths.firstOrNull().orEmpty(),
                    detailText = formatBytes(detail.bytes) + "\n" +
                        detail.deletePaths.joinToString("\n")
                )
            }
            composeTotalSize = formatBytes(list.sumOf { it.bytes })
        }.onError {
            composeIsLoading = false
            composeError = getString(R.string.error) + it.localizedMessage
        }
    }

    /** R24.3：一键清理前先 dry-run（只列可再生成且占用 > 0 的类别与总大小），不直接删除。 */
    private fun requestClearAllPlan() {
        viewModel.planClear(regenerableOnly = true).onSuccess { plan ->
            if (plan.items.isEmpty()) {
                toastOnUi(R.string.cache_stats_empty)
                return@onSuccess
            }
            val lines = plan.items.joinToString("\n") { item ->
                "${getString(storageCategoryNameRes(item.id))}: ${formatBytes(item.bytes)}"
            }
            composeClearPlanText = getString(
                R.string.storage_clear_confirm_plan,
                formatBytes(plan.totalBytes),
                lines
            )
        }.onError {
            toastOnUi(R.string.delete_fail)
        }
    }

    /** R24.3：执行一键清理（仅"可再生成"类别；下载文件/书源/进度/备份零触碰）。 */
    private fun executeClearAll() {
        composeClearPlanText = null
        viewModel.clearRegenerable().onSuccess { result ->
            val freed = formatBytes(result.freedBytes)
            if (result.skipped.isNotEmpty()) {
                val skippedNames = result.skipped.joinToString(", ") { getString(storageCategoryNameRes(it.id)) }
                toastOnUi(getString(R.string.storage_clear_done_skipped, freed, skippedNames))
            } else {
                toastOnUi(getString(R.string.storage_clear_done, freed))
            }
            if (result.needRestart) {
                toastOnUi(R.string.storage_clear_need_restart)
            }
            loadData()
        }.onError {
            toastOnUi(R.string.delete_fail)
        }
    }

    private fun confirmDelete(index: Int) {
        val detail = currentDetails.getOrNull(index) ?: return
        viewModel.clearCategory(detail.id).onSuccess { result ->
            val skipped = result.skipped.firstOrNull()
            if (skipped != null) {
                // 被保护跳过：给出可读原因（如视频播放中/朗读中/下载中/备份中）
                toastOnUi(getString(storageSkipReasonRes(skipped.reason)))
            } else {
                toastOnUi(R.string.del_file_success)
                if (result.needRestart) {
                    toastOnUi(R.string.storage_clear_need_restart)
                }
            }
            loadData()
        }.onError {
            toastOnUi(R.string.delete_fail)
        }
    }
}

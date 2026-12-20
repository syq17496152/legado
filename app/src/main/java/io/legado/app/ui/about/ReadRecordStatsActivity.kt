package io.legado.app.ui.about

import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import androidx.viewbinding.ViewBinding
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.constant.AppLog
import io.legado.app.service.kernel.ReadStatsDashboard
import io.legado.app.service.kernel.ReadStatsKernel
import io.legado.app.service.kernel.ReadStatsRecentBook
import io.legado.app.ui.about.ReadRecordGoalConfig
import io.legado.app.ui.about.ReadRecordGoalDialog
import io.legado.app.ui.about.ReadRecordRankDialog
import io.legado.app.ui.about.ReadRecordRankItem
import io.legado.app.ui.about.ReadRecentVisualItem
import io.legado.app.ui.about.ReadRecordComponentConfigDialog
import io.legado.app.ui.about.ReadRecordComponentItem
import io.legado.app.ui.about.ReadRecordComponents
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.image.ImageCropContract
import io.legado.app.ui.main.readrecord.ReadRecordStatsScreen
import io.legado.app.ui.main.readrecord.formatReadRecordDuration
import io.legado.app.utils.ImageCropHelper
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 阅读统计页宿主（纯 Compose）。
 *
 * 状态持有：所选日期 / 仪表盘数据 / 组件配置 / 加载态；数据经 [ReadStatsKernel] 在 IO 聚合，
 * UI 层不直接访问 DAO。页面取色与组件全部在 [ReadRecordStatsScreen] 内通过 palette 单源完成。
 */
class ReadRecordStatsActivity : BaseActivity<ViewBinding>() {

    override val binding: ViewBinding by lazy { composeShell(this) }

    private var selectedDate by mutableStateOf(LocalDate.now())
    private var dashboard by mutableStateOf<ReadStatsDashboard?>(null)
    private var componentItems by mutableStateOf<List<ReadRecordComponentItem>>(ReadRecordComponents.load())
    private var isLoading by mutableStateOf(true)
    private var loadedDate: LocalDate? = null
    private var lastLoadTime = 0L
    private var lastRecentReadTime = 0L
    private var loadJob: Job? = null
    private var pendingAvatarUpdate: ((String) -> Unit)? = null
    private var pendingAvatarCropRequest: ImageCropHelper.Request? = null

    private val selectGoalAvatar = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            startAvatarCrop(uri)
        } ?: run {
            pendingAvatarUpdate = null
        }
    }
    private val cropGoalAvatar = registerForActivityResult(ImageCropContract()) { result ->
        val request = pendingAvatarCropRequest ?: return@registerForActivityResult
        pendingAvatarCropRequest = null
        if (result == null) {
            pendingAvatarUpdate = null
            return@registerForActivityResult
        }
        if (java.io.File(result.path).exists()) {
            pendingAvatarUpdate?.invoke(result.path)
        } else {
            toastOnUi(getString(R.string.image_crop_failed, getString(R.string.unknown)))
        }
        pendingAvatarUpdate = null
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.root.attachComposeContent {
            ReadRecordStatsScreen(
                selectedDate = selectedDate,
                dashboard = dashboard,
                components = componentItems,
                isLoading = isLoading,
                onBack = { finish() },
                onOpenRecords = { startActivity<ReadRecordActivity>() },
                onCustomizeComponents = { showComponentConfigDialog() },
                onSelectDate = { date ->
                    if (date != selectedDate) {
                        selectedDate = date
                        loadData(force = true)
                    }
                },
                onEditGoal = { showGoalDialog() },
                onRecentBookClick = { book -> openReadRecordBook(book, book.name) },
                onRecentBookLongClick = { item -> showRecentBookActions(item) },
                onRecentCoverClick = { item -> openReadRecordBook(item.book, item.snapshot.name) },
                onRecentCoverLongClick = { item -> showRecentCoverActions(item) },
                onRankClick = { item -> openReadRecordBook(item.book, item.displayName) },
                onRankLongClick = { item -> showRankBookActions(item) },
                onShowAllRank = { showAllRankDialog() },
                onDeleteDaily = { date -> deleteDailyRecord(date) }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val latestRecent = runCatching { ReadStatsKernel.latestRecentReadTime() }
                .getOrDefault(lastRecentReadTime)
            loadData(
                force = loadedDate == null ||
                    loadedDate != selectedDate ||
                    isDataStale() ||
                    latestRecent != lastRecentReadTime
            )
        }
    }

    private fun isDataStale(): Boolean {
        return System.currentTimeMillis() - lastLoadTime > DATA_STALE_MS
    }

    private fun loadData(force: Boolean = false) {
        if (!force && loadedDate == selectedDate) return
        if (loadJob?.isActive == true) {
            if (!force) return
            loadJob?.cancel()
        }
        val loadDate = selectedDate
        loadJob = lifecycleScope.launch {
            isLoading = true
            val result = runCatching { ReadStatsKernel.dashboard(loadDate) }
            if (loadDate != selectedDate) return@launch
            result.onSuccess { data ->
                dashboard = data
                loadedDate = loadDate
                lastLoadTime = System.currentTimeMillis()
                lastRecentReadTime = data.latestRecentReadTime
            }.onFailure {
                logError("ReadRecordStats", it)
            }
            isLoading = false
        }
    }

    private fun showComponentConfigDialog() {
        showDialogFragment(
            ReadRecordComponentConfigDialog.create(componentItems) { items ->
                componentItems = items
                ReadRecordComponents.save(items)
            }
        )
    }

    private fun showGoalDialog() {
        val config = dashboard?.goalConfig ?: return
        showDialogFragment(
            ReadRecordGoalDialog.create(
                initial = config,
                onPickAvatarRequest = { update ->
                    pendingAvatarUpdate = update
                    selectGoalAvatar.launch {
                        mode = HandleFileContract.IMAGE
                        title = getString(R.string.read_record_goal_avatar)
                    }
                }
            ) { newConfig ->
                saveGoal(newConfig)
            }
        )
    }

    private fun startAvatarCrop(uri: Uri) {
        val request = ImageCropHelper.buildRequest(
            context = this,
            sourceUri = uri,
            requestCode = requestGoalAvatar,
            aspectWidth = 1,
            aspectHeight = 1,
            dirName = "readRecordGoalAvatar",
            prefix = "avatar",
            targetWidth = 512
        )
        pendingAvatarCropRequest = request
        cropGoalAvatar.launch(request.params)
    }

    private fun saveGoal(config: ReadRecordGoalConfig) {
        lifecycleScope.launch {
            runCatching { ReadStatsKernel.saveGoalConfig(config) }
                .onFailure { logError("ReadRecordGoal", it) }
            loadData(force = true)
        }
    }

    private fun deleteDailyRecord(date: LocalDate) {
        lifecycleScope.launch {
            runCatching { ReadStatsKernel.deleteDailyRecord(date) }
                .onFailure { logError("ReadRecordDaily", it) }
            loadData(force = true)
        }
    }

    private fun deleteReadRecord(bookName: String) {
        lifecycleScope.launch {
            runCatching { ReadStatsKernel.deleteReadRecord(bookName) }
                .onFailure { logError("ReadRecordRank", it) }
            loadData(force = true)
        }
    }

    private fun showRecentBookActions(item: ReadStatsRecentBook) {
        showReadRecordBookActionDialog(
            title = item.book.name,
            book = item.book,
            fallbackName = item.book.name
        ) {
            lifecycleScope.launch {
                runCatching { ReadStatsKernel.deleteRecentBook(item.book) }
                    .onFailure { logError("ReadRecordRecent", it) }
                loadData(force = true)
            }
        }
    }

    private fun showRecentCoverActions(item: ReadRecentVisualItem) {
        showReadRecordBookActionDialog(
            title = item.book?.name ?: item.snapshot.name,
            book = item.book,
            fallbackName = item.snapshot.name
        ) {
            lifecycleScope.launch {
                runCatching {
                    val book = item.book
                    if (book != null) {
                        ReadStatsKernel.deleteRecentBook(book)
                    } else {
                        ReadStatsKernel.deleteRecentSnapshot(item.snapshot.bookUrl)
                    }
                }.onFailure { logError("ReadRecordCover", it) }
                loadData(force = true)
            }
        }
    }

    private fun showRankBookActions(item: ReadRecordRankItem) {
        showReadRecordBookActionDialog(
            title = item.book?.name ?: item.snapshot?.name ?: item.displayName,
            book = item.book,
            fallbackName = item.displayName
        ) {
            deleteReadRecord(item.displayName)
        }
    }

    private fun showAllRankDialog() {
        val items = dashboard?.rankItems ?: return
        showDialogFragment(
            ReadRecordRankDialog.create(items, ::formatDuring) { item ->
                deleteReadRecord(item.displayName)
            }
        )
    }

    private fun formatDuring(mss: Long): String = formatReadRecordDuration(this, mss)

    private fun logError(tag: String, throwable: Throwable) {
        AppLog.putDebugWithTag(
            tag,
            "统计页操作失败: ${throwable.javaClass.name} / ${throwable.localizedMessage}",
            throwable,
            AppLog.Level.ERROR
        )
    }

    companion object {
        private const val DATA_STALE_MS = 60_000L
        private const val requestGoalAvatar = 501
    }
}

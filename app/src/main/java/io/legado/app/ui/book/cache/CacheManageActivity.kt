package io.legado.app.ui.book.cache

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import androidx.viewbinding.ViewBinding
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.book.OrphanChapterCacheCleaner
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.cloud.CloudStorageType
import io.legado.app.lib.cloud.S3ContainerScope
import io.legado.app.service.kernel.VideoCacheKernel
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 缓存管理页（my-compose-full W4.1：composeHost + CacheManageScreen 全量重写）。
 *
 * ViewModel 复用（CacheManageActivityViewModel 零改动）；原 CacheManageAdapter 删除，
 * 列表渲染迁移至 [CacheManageScreen]；任务态经 SnapshotStateMap 定向写实现等效 payload 局部刷新。
 * 数据安全边界：删除/上传/恢复链路（含确认弹框与锁定任务门禁）逻辑原样保留在本 Activity。
 */
class CacheManageActivity :
    VMBaseActivity<ViewBinding, CacheManageActivityViewModel>(),
    CacheChapterDialog.Callback {

    companion object {
        const val EXTRA_INITIAL_SEARCH_KEY = "initialSearchKey"
    }

    override val binding: ViewBinding by lazy { composeShell(this) }
    override val viewModel by viewModels<CacheManageActivityViewModel>()

    private var audioTaskReloadJob: Job? = null
    private var filterJob: Job? = null
    private var lastMissingTaskReloadAt = 0L
    private var lastLoadAt = 0L
    private var pendingReload = false
    private var audioTasksSeeded = false
    private var webDavTasksSeeded = false
    private val handledTerminalTaskReloads = hashSetOf<String>()
    private var cloudContainerId: String? = null
    private var rawItems: List<CacheBookItem> = emptyList()
    private var searchKey: String = ""
    private var sortMode: CacheManageSortMode = CacheManageSortMode.RECENT

    // W4.1 Compose 桥接状态（Activity 为 VM/任务流与 Screen 的唯一桥）
    private val audioStates = mutableStateMapOf<String, AudioCacheTaskState>()
    private val webDavStates = mutableStateMapOf<String, WebDavTaskState>()
    private var displayItems by mutableStateOf(listOf<CacheBookItem>())
    private var summaryTextState by mutableStateOf("")
    private var loadingState by mutableStateOf(false)
    private var modeState by mutableStateOf(CacheManageMode.BOOK)
    private var containerActionVisible by mutableStateOf(false)

    // ui-theme-governance-polish P6：管理族宿主接入背景透明度（1.5 封闭清单成员）
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initComposeHost()
        observeData()
        observeTasks()
        val initialSearchKey = intent.getStringExtra(EXTRA_INITIAL_SEARCH_KEY).orEmpty().trim()
        if (initialSearchKey.isNotBlank()) {
            searchKey = initialSearchKey
        }
        // ADR-03：再次进入先同步渲染进程内快照（无空白/无骨架闪烁），随后后台静默刷新
        prefillSnapshot(CacheManageMode.BOOK)
        reloadNow(CacheManageMode.BOOK)
    }

    private fun prefillSnapshot(mode: CacheManageMode) {
        val snapshot = CacheManageSnapshotStore.get(mode) ?: return
        rawItems = snapshot.rawItems
        displayItems = snapshot.displayItems
        summaryTextState = getString(
            R.string.cache_manage_summary_state,
            snapshot.summary.bookCount,
            snapshot.summary.cachedChapterCount
        )
        loadingState = false
        if (searchKey.isNotBlank()) {
            scheduleFilter(immediate = true)
        }
    }

    private fun reloadNow(mode: CacheManageMode) {
        lastLoadAt = System.currentTimeMillis()
        viewModel.load(mode)
    }

    /** 终态任务触发的刷新：入口 300ms 窗口防抖 + 进行中合并 pending（ADR-05）。 */
    private fun requestTerminalReload() {
        val now = System.currentTimeMillis()
        if (now - lastLoadAt < INITIAL_RELOAD_GUARD_MS) return
        if (viewModel.isLoading()) {
            pendingReload = true
            return
        }
        reloadNow(viewModel.mode)
    }

    override fun onResume() {
        super.onResume()
        updateContainerMenu()
    }

    // W4.1：全页 Compose 渲染（顶栏 AppManagementScaffold+tab/列表/批量按钮均在 Screen 内）
    private fun initComposeHost() {
        binding.root.attachComposeContent {
            LegadoTheme {
                // 视频缓存进度由内核 StateFlow 提供（零额外 IO，避免逐集 reload）
                val videoTaskStates by VideoCacheKernel.states.collectAsState()
                CacheManageScreen(
                    mode = modeState,
                    items = displayItems,
                    summaryText = summaryTextState,
                    loading = loadingState,
                    audioTaskStates = audioStates,
                    webDavTaskStates = webDavStates,
                    videoTaskStates = videoTaskStates,
                    containerVisible = containerActionVisible,
                    onModeSwitch = ::switchMode,
                    onSearch = ::showSearchDialog,
                    onSortSelect = ::showSortSelector,
                    onContainerSelect = ::showContainerSelector,
                    onUploadAll = ::uploadAll,
                    onDeleteAll = ::deleteAll,
                    onCleanOrphan = ::cleanOrphanCache,
                    onRecomputeWords = ::recomputeWordCounts,
                    onDeleteSelected = ::deleteSelected,
                    onItemAction = ::dispatchItemAction
                )
            }
        }
    }

    // W4.1：原 8 个 Adapter.Callback 动作改为枚举分发（Screen → Activity 原方法链，确认弹框前置不变）
    private fun dispatchItemAction(item: CacheBookItem, action: CacheItemAction) {
        when (action) {
            CacheItemAction.OPEN_CHAPTERS -> openChapters(item)
            CacheItemAction.UPLOAD -> upload(item)
            CacheItemAction.DOWNLOAD -> download(item)
            CacheItemAction.SELECT_SYNC -> selectSyncAction(item)
            CacheItemAction.RESTORE_BOOKSHELF -> restoreToBookshelf(item)
            CacheItemAction.DELETE -> deleteBookCache(item)
            CacheItemAction.STOP_AUDIO -> stopItemTask(item)
            CacheItemAction.SELECT_SOURCE -> selectSource(item)
            CacheItemAction.START_CACHE -> startVideoCache(item)
        }
    }

    /**
     * video-cache-and-multiep V1：视频缓存启动/停止。
     * 音频仍走既有 AudioCacheTaskManager；视频走独立 VideoCacheService。
     */
    private fun startVideoCache(item: CacheBookItem) {
        VideoCacheKernel.start(this, item.book.bookUrl, from = 0, to = -1)
    }

    private fun stopItemTask(item: CacheBookItem) {
        if (item.mode == CacheManageMode.VIDEO) {
            VideoCacheKernel.stop(this, item.book.bookUrl)
        } else {
            stopAudioCache(item)
        }
    }

    /** 搜索：弹出关键词输入框，就地过滤列表。 */
    private fun showSearchDialog() {
        showComposeTextInputDialog(
            title = getString(R.string.cache_manage_search_book),
            hint = getString(R.string.cache_manage_search_book),
            initialValue = searchKey,
            positiveText = getString(android.R.string.ok),
            negativeText = getString(android.R.string.cancel),
            onPositive = {
                updateSearchKey(it.trim())
            }
        )
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        return true
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        return super.onCompatOptionsItemSelected(item)
    }

    private fun updateContainerMenu() {
        val containers = AppCloudStorage.listContainers().filter { it.enabled }
        if (AppCloudStorage.type != CloudStorageType.S3) {
            cloudContainerId = containers.firstOrNull()?.id
            containerActionVisible = false
            return
        }
        cloudContainerId = AppCloudStorage.selectedContainer(S3ContainerScope.CACHE)?.id
            ?: containers.firstOrNull()?.id
        containerActionVisible = true
    }

    private fun showContainerSelector() {
        lifecycleScope.launch {
            val containers = withContext(Dispatchers.IO) {
                AppCloudStorage.listContainers().filter { it.enabled }
            }
            if (containers.isEmpty()) {
                toastOnUi(R.string.cloud_storage_config_required)
                return@launch
            }
            val selected = cloudContainerId ?: AppCloudStorage.selectedContainer(S3ContainerScope.CACHE)?.id
            showComposeChoiceListDialog(
                title = getString(R.string.s3_bucket),
                labels = containers.map(AppCloudStorage::containerDisplayLabel)
            ) { index ->
                val container = containers.getOrNull(index) ?: return@showComposeChoiceListDialog
                if (container.id == selected) return@showComposeChoiceListDialog
                AppCloudStorage.selectContainer(S3ContainerScope.CACHE, container.id)
                cloudContainerId = container.id
                updateContainerMenu()
                CacheManageSnapshotStore.clear()
                loadingState = true
                viewModel.clearDisplay()
                reloadNow(viewModel.mode)
            }
        }
    }

    private fun observeData() {
        viewModel.itemsLiveData.observe(this) { items ->
            rawItems = items
            // ADR-04：过滤排序下沉后台线程，主线程只接收结果
            scheduleFilter(immediate = true)
        }
        viewModel.summaryLiveData.observe(this) { summary ->
            summaryTextState = getString(
                R.string.cache_manage_summary_state,
                summary.bookCount,
                summary.cachedChapterCount
            )
            updateSnapshot()
        }
        viewModel.loadingLiveData.observe(this) { loading ->
            loadingState = loading
            if (!loading && pendingReload) {
                pendingReload = false
                reloadNow(viewModel.mode)
            }
        }
    }

    private fun updateSearchKey(key: String) {
        val value = key.trim()
        if (searchKey == value) return
        searchKey = value
        scheduleFilter()
    }

    private fun showSortSelector() {
        val modes = CacheManageSortMode.entries
        showComposeChoiceListDialog(
            title = getString(R.string.cache_manage_sort_title),
            labels = modes.map { getString(it.titleRes) }
        ) { index ->
            val mode = modes.getOrNull(index) ?: return@showComposeChoiceListDialog
            if (sortMode == mode) return@showComposeChoiceListDialog
            sortMode = mode
            scheduleFilter()
        }
    }

    /** ADR-04：150ms 防抖 + 单飞取消；纯过滤排序在 Default 线程执行，主线程一次赋值。 */
    private fun scheduleFilter(immediate: Boolean = false) {
        filterJob?.cancel()
        filterJob = lifecycleScope.launch {
            if (!immediate) delay(FILTER_DEBOUNCE_MS)
            val raw = rawItems
            val key = searchKey
            val sort = sortMode
            val result = withContext(Dispatchers.Default) {
                sortAndFilterCacheItems(raw, key, sort)
            }
            displayItems = result
            updateSnapshot()
        }
    }

    private fun updateSnapshot() {
        val items = rawItems
        CacheManageSnapshotStore.put(
            CacheManageSnapshot(
                mode = viewModel.mode,
                rawItems = items,
                displayItems = displayItems,
                summary = CacheSummary(
                    bookCount = items.size,
                    cachedChapterCount = items.sumOf { it.cachedCount },
                    mode = viewModel.mode,
                ),
            )
        )
    }

    private fun observeTasks() {
        lifecycleScope.launch {
            AudioCacheTaskManager.states.collectLatest { states ->
                // 定向 diff 写入（等效原 Adapter PAYLOAD_TASK_STATE 局部刷新，避免整表重组）
                val changed = (audioStates.keys + states.keys)
                    .filterTo(hashSetOf()) { audioStates[it] != states[it] }
                changed.forEach { key ->
                    states[key]?.let { audioStates[key] = it } ?: audioStates.remove(key)
                }
                if (!audioTasksSeeded) {
                    // ADR-05：首次收集建立终态基线，历史终态不触发重复 load
                    audioTasksSeeded = true
                    states.values
                        .filter { !it.active && it.status.isTerminalForListRefresh() }
                        .forEach { state ->
                            handledTerminalTaskReloads.add(
                                "${state.bookUrl}:${state.status}:${state.completedChapters}:${state.totalChapters}"
                            )
                        }
                } else if (viewModel.mode == CacheManageMode.AUDIO) {
                    reloadAudioItemsWhenNeeded(states)
                }
            }
        }
        lifecycleScope.launch {
            WebDavTaskManager.states.collectLatest { states ->
                val changed = (webDavStates.keys + states.keys)
                    .filterTo(hashSetOf()) { webDavStates[it] != states[it] }
                changed.forEach { key ->
                    states[key]?.let { webDavStates[key] = it } ?: webDavStates.remove(key)
                }
                if (!webDavTasksSeeded) {
                    // ADR-05：新 Activity 首帧收集到的历史 COMPLETED 终态只进基线，不触发二次全量 load
                    webDavTasksSeeded = true
                    states.values
                        .filter { !it.active && it.status.isTerminalForListRefresh() }
                        .forEach { state ->
                            handledTerminalTaskReloads.add("webdav:${state.key}:${state.type}:${state.status}")
                        }
                } else {
                    reloadItemsWhenWebDavTaskFinished(states)
                }
            }
        }
    }

    private fun reloadItemsWhenWebDavTaskFinished(states: Map<String, WebDavTaskState>) {
        states.values
            .filter { !it.active && it.status.isTerminalForListRefresh() }
            .forEach { state ->
                val key = "webdav:${state.key}:${state.type}:${state.status}"
                if (handledTerminalTaskReloads.add(key)) {
                    requestTerminalReload()
                }
            }
    }

    private fun reloadAudioItemsWhenNeeded(states: Map<String, AudioCacheTaskState>) {
        val stateValues = states.values
        val activeTaskBookUrls = stateValues
            .asSequence()
            .filter { it.active }
            .mapTo(hashSetOf<String>()) { it.bookUrl }
        if (activeTaskBookUrls.isNotEmpty()) {
            val visibleBookUrls = hashSetOf<String>()
            displayItems.forEach { item ->
                if (item.sourceVariants.isEmpty()) {
                    visibleBookUrls.add(item.book.bookUrl)
                } else {
                    item.sourceVariants.forEach { visibleBookUrls.add(it.book.bookUrl) }
                }
            }
            val missingActiveTasks = activeTaskBookUrls - visibleBookUrls
            if (missingActiveTasks.isNotEmpty()) {
                val now = System.currentTimeMillis()
                if (now - lastMissingTaskReloadAt > MISSING_TASK_RELOAD_INTERVAL_MS && !viewModel.isLoading()) {
                    lastMissingTaskReloadAt = now
                    scheduleAudioTaskReload(MISSING_TASK_RELOAD_DELAY_MS)
                }
            }
        }
        stateValues
            .filter { !it.active && it.status.isTerminalForListRefresh() }
            .forEach { state ->
                val key = "${state.bookUrl}:${state.status}:${state.completedChapters}:${state.totalChapters}"
                if (handledTerminalTaskReloads.add(key)) {
                    scheduleAudioTaskReload(TERMINAL_TASK_RELOAD_DELAY_MS)
                }
            }
    }

    private fun scheduleAudioTaskReload(delayMs: Long) {
        if (audioTaskReloadJob?.isActive == true) return
        audioTaskReloadJob = lifecycleScope.launch {
            delay(delayMs)
            if (viewModel.mode == CacheManageMode.AUDIO && !viewModel.isLoading()) {
                viewModel.load(CacheManageMode.AUDIO)
            }
        }
    }

    private fun switchMode(mode: CacheManageMode) {
        if (viewModel.mode == mode) return
        modeState = mode
        loadingState = true
        rawItems = emptyList()
        displayItems = emptyList()
        filterJob?.cancel()
        reloadNow(mode)
    }

    private fun openChapters(item: CacheBookItem) {
        if (item.localCachedCount <= 0) {
            toastOnUi(R.string.cache_manage_download_first)
            return
        }
        showDialogFragment(CacheChapterDialog.newInstance(item.book))
    }

    private fun upload(item: CacheBookItem) {
        selectSyncStrategy(R.string.cache_manage_upload_strategy_title) { strategy ->
            val queued = WebDavTaskManager.enqueueCacheUpload(item) {
                viewModel.uploadCacheItem(item, strategy)
            }
            toastOnUi(if (queued) R.string.cache_manage_upload_queued else R.string.cache_manage_webdav_task_duplicate)
        }
    }

    private fun download(item: CacheBookItem) {
        selectSyncStrategy(R.string.cache_manage_download_strategy_title) { strategy ->
            val queued = WebDavTaskManager.enqueueCacheDownload(item) {
                viewModel.downloadRemoteCache(item, strategy)
            }
            toastOnUi(if (queued) R.string.cache_manage_download_queued else R.string.cache_manage_webdav_task_duplicate)
        }
    }

    private fun selectSyncAction(item: CacheBookItem) {
        val actions = listOf(
            R.string.cache_manage_upload to { upload(item) },
            R.string.action_download to { download(item) }
        )
        showComposeChoiceListDialog(
            title = getString(R.string.cache_manage_sync_action),
            labels = actions.map { getString(it.first) }
        ) { index ->
            actions.getOrNull(index)?.second?.invoke()
        }
    }

    private fun restoreToBookshelf(item: CacheBookItem) {
        lifecycleScope.launch {
            kotlin.runCatching {
                viewModel.restoreCacheToBookshelf(item)
            }.onSuccess { success ->
                if (success) {
                    toastOnUi(
                        if (item.inBookshelf) R.string.cache_manage_use_cache_success
                        else R.string.cache_manage_add_bookshelf_success
                    )
                    viewModel.load()
                } else {
                    toastOnUi(R.string.cache_manage_no_cache)
                }
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    private fun deleteBookCache(item: CacheBookItem) {
        selectDeleteTarget(
            item = item,
            localAvailable = item.localCachedCount > 0,
            remoteAvailable = item.hasRemoteCache()
        ) { target ->
            confirmDeleteTarget(target, 1) {
                viewModel.deleteBookCache(item, target) { result ->
                    toastDeleteResult(result)
                }
            }
        }
    }

    private fun stopAudioCache(item: CacheBookItem) {
        AudioCacheTaskManager.togglePause(item.book.bookUrl)
    }

    private fun selectSource(item: CacheBookItem) {
        val variants = item.sourceVariants
        if (variants.size <= 1) return
        val labels: List<CharSequence> = variants.map { variant ->
            buildString {
                append(
                    if (variant.sourceAvailable) {
                        variant.sourceName
                    } else {
                        getString(R.string.cache_manage_source_deleted, variant.sourceName)
                    }
                )
                append(" · ")
                append(variant.cacheCountText(this@CacheManageActivity))
            }
        }
        showComposeChoiceListDialog(
            title = getString(R.string.cache_manage_select_source),
            labels = labels
        ) { index ->
            val variant = variants.getOrNull(index) ?: return@showComposeChoiceListDialog
            viewModel.selectSource(item.groupKey, variant.sourceKey)
        }
    }

    private fun uploadAll() {
        val items = displayItems.filter { it.cachedCount > 0 && !it.hasLockedCacheTask() }
        if (items.isEmpty()) {
            toastOnUi(R.string.cache_manage_batch_empty)
            return
        }
        val queued = items.count { item ->
            WebDavTaskManager.enqueueCacheUpload(item) {
                viewModel.uploadCacheItem(item)
            }
        }
        toastOnUi(getString(R.string.cache_manage_batch_upload_queued, queued))
    }

    /**
     * R7：清理孤立章节缓存（先 dry-run 预估，确认后重新计算差集并执行）。
     * 执行阶段不复用 dry-run 结果 —— 目录在两次扫描之间可能变化。
     */
    private fun cleanOrphanCache() {
        Coroutine.async {
            OrphanChapterCacheCleaner.run(dryRun = true)
        }.onSuccess { report ->
            if (report.deletedFiles == 0 && report.booksDeleted == 0 &&
                report.wordsBackfilled == 0
            ) {
                toastOnUi("没有需要清理的孤立章节缓存")
                return@onSuccess
            }
            showComposeConfirmDialog(
                title = "清理孤立章节缓存",
                message = report.summary() +
                    "。\n仅清理「目录里存在、但当前章节表已不存在」的章节缓存，不动正在阅读的章节与图片。",
                dangerPositive = true,
                positiveText = "确认清理",
                onPositive = {
                    Coroutine.async {
                        OrphanChapterCacheCleaner.run(dryRun = false)
                    }.onSuccess { done ->
                        toastOnUi(done.summary())
                        viewModel.load(modeState)
                    }.onError {
                        toastOnUi("清理失败：${it.localizedMessage}")
                    }
                }
            )
        }.onError {
            toastOnUi("扫描失败：${it.localizedMessage}")
        }
    }

    /**
     * W2-3.6：按书多选清理。
     *
     * 复用既有批量删除链（目标选择 → 二次确认 → `deleteBookCaches`），只把「全部」换成「选中」；
     * 锁定中的任务（音频/视频/WebDav 运行中）不参与，避免删掉正在写的文件。
     */
    private fun deleteSelected(items: List<CacheBookItem>) {
        val available = items.filter {
            !it.hasLockedCacheTask() && (it.localCachedCount > 0 || it.hasRemoteCache())
        }
        if (available.isEmpty()) {
            toastOnUi(R.string.cache_manage_batch_empty)
            return
        }
        val localAvailable = available.any { it.localCachedCount > 0 }
        val remoteAvailable = available.any { it.hasRemoteCache() }
        selectDeleteTarget(localAvailable = localAvailable, remoteAvailable = remoteAvailable) { target ->
            val targets = available.filter { item -> target.canDelete(item) }
            if (targets.isEmpty()) {
                toastOnUi(R.string.cache_manage_batch_empty)
                return@selectDeleteTarget
            }
            confirmDeleteTarget(target, targets.size) {
                viewModel.deleteBookCaches(targets, target) { result ->
                    toastDeleteResult(result)
                }
            }
        }
    }

    /**
     * W2-3.6：离线字数重算 —— 只读本地目录与缓存正文，**不触网**。
     *
     * 结果写回书架 `wordCount`（有变化才写）；完成后重新加载列表并提示更新本数。
     */
    private fun recomputeWordCounts() {
        val books = displayItems.map { it.book }
        if (books.isEmpty()) {
            toastOnUi(R.string.cache_manage_batch_empty)
            return
        }
        showComposeConfirmDialog(
            title = getString(R.string.cache_manage_recompute_words),
            message = getString(R.string.cache_manage_recompute_words_message),
            positiveText = getString(R.string.cache_manage_recompute_words_confirm),
            onPositive = {
                Coroutine.async {
                    viewModel.recomputeWordCounts(books)
                }.onSuccess { count ->
                    toastOnUi(
                        if (count > 0) {
                            getString(R.string.cache_manage_recompute_words_done, count)
                        } else {
                            getString(R.string.cache_manage_recompute_words_none)
                        }
                    )
                    viewModel.load(modeState)
                }.onError {
                    toastOnUi(getString(R.string.cache_manage_recompute_words_failed, it.localizedMessage))
                }
            }
        )
    }

    private fun deleteAll() {
        val items = displayItems.filter {
            !it.hasLockedCacheTask() && (it.localCachedCount > 0 || it.hasRemoteCache())
        }
        if (items.isEmpty()) {
            toastOnUi(R.string.cache_manage_batch_empty)
            return
        }
        val localAvailable = items.any { it.localCachedCount > 0 }
        val remoteAvailable = items.any { it.hasRemoteCache() }
        selectDeleteTarget(localAvailable = localAvailable, remoteAvailable = remoteAvailable) { target ->
            val targets = items.filter { item -> target.canDelete(item) }
            if (targets.isEmpty()) {
                toastOnUi(R.string.cache_manage_batch_empty)
                return@selectDeleteTarget
            }
            confirmDeleteTarget(target, targets.size) {
                viewModel.deleteBookCaches(targets, target) { result ->
                    toastDeleteResult(result)
                }
            }
        }
    }

    private fun selectDeleteTarget(
        item: CacheBookItem? = null,
        localAvailable: Boolean,
        remoteAvailable: Boolean,
        onSelected: (CacheDeleteTarget) -> Unit
    ) {
        val targets = CacheDeleteTarget.entries.filter { target ->
            when (target) {
                CacheDeleteTarget.LOCAL -> localAvailable
                CacheDeleteTarget.REMOTE -> remoteAvailable
                CacheDeleteTarget.BOTH -> localAvailable && remoteAvailable
            }
        }
        if (targets.isEmpty()) {
            toastOnUi(R.string.cache_manage_no_cache)
            return
        }
        if (targets.size == 1) {
            onSelected(targets.first())
            return
        }
        val title = item?.let { getString(R.string.cache_manage_delete_book_title, it.book.name) }
            ?: getString(R.string.delete)
        showComposeChoiceListDialog(
            title = title,
            labels = targets.map { getString(it.labelRes) }
        ) { index ->
            targets.getOrNull(index)?.let(onSelected)
        }
    }

    private fun confirmDeleteTarget(
        target: CacheDeleteTarget,
        count: Int,
        onConfirmed: () -> Unit
    ) {
        val message = when (target) {
            CacheDeleteTarget.LOCAL -> getString(R.string.cache_manage_delete_local_confirm, count)
            CacheDeleteTarget.REMOTE -> getString(R.string.cache_manage_delete_remote_confirm, count)
            CacheDeleteTarget.BOTH -> getString(R.string.cache_manage_delete_both_confirm, count)
        }
        showComposeConfirmDialog(
            title = getString(R.string.delete),
            message = message,
            dangerPositive = true,
            onPositive = onConfirmed
        )
    }

    private fun selectSyncStrategy(
        titleRes: Int,
        onSelected: (CacheSyncStrategy) -> Unit
    ) {
        val strategies = CacheSyncStrategy.entries
        showComposeChoiceListDialog(
            title = getString(titleRes),
            labels = strategies.map { getString(it.labelRes) }
        ) { index ->
            strategies.getOrNull(index)?.let(onSelected)
        }
    }

    private fun toastDeleteResult(result: CacheDeleteResult) {
        result.messageRes?.let {
            toastOnUi(it)
            return
        }
        toastOnUi(result.errorMessage ?: getString(R.string.error))
    }

    override fun onCacheChanged() {
        reloadNow(viewModel.mode)
    }

    override fun openCacheChapter(book: Book, chapter: BookChapter) {
        val target = book.apply {
            durChapterIndex = chapter.index
            durChapterTitle = chapter.title
            durChapterPos = 0
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                appDb.bookDao.update(target)
            }
            startActivityForBook(target)
        }
    }
}

private const val FILTER_DEBOUNCE_MS = 150L
private const val INITIAL_RELOAD_GUARD_MS = 300L
private const val MISSING_TASK_RELOAD_INTERVAL_MS = 2500L
private const val MISSING_TASK_RELOAD_DELAY_MS = 250L
private const val TERMINAL_TASK_RELOAD_DELAY_MS = 600L

private fun CacheBookItem.hasLockedCacheTask(): Boolean {
    if (AudioCacheTaskManager.snapshot(book.bookUrl).locksCacheActions()) return true
    if (WebDavTaskManager.snapshot(cacheKey)?.active == true) return true
    return sourceVariants.any {
        AudioCacheTaskManager.snapshot(it.book.bookUrl).locksCacheActions() ||
            WebDavTaskManager.snapshot(it.cacheKey)?.active == true
    }
}

private fun AudioCacheTaskState?.locksCacheActions(): Boolean {
    return this?.active == true || this?.status == CacheTaskStatus.PAUSED
}

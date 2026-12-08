package io.legado.app.ui.main.bookshelf.style2

import android.os.Bundle
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import androidx.lifecycle.lifecycleScope
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.databinding.FragmentBookshelf2Binding
import io.legado.app.help.config.AppConfig
import io.legado.app.service.kernel.BookshelfKernel
import io.legado.app.ui.book.group.GroupEditDialog
import io.legado.app.ui.book.info.BookInfoNavigator
import io.legado.app.ui.main.bookshelf.BaseBookshelfFragment
import io.legado.app.ui.main.bookshelf.BookshelfScreen
import io.legado.app.ui.main.bookshelf.BookshelfSnapshotStore
import io.legado.app.ui.main.bookshelf.sortedByBook
import io.legado.app.ui.feature.folderdesktop.FolderReorderRequest
import io.legado.app.ui.feature.folderdesktop.reorderByKey
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.MainTopBarView
import io.legado.app.utils.observeEvent
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.help.book.isVideo
import io.legado.app.help.video.VideoPlaylistHolder
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookshelfFragment2() : BaseBookshelfFragment(R.layout.fragment_bookshelf2) {

    companion object {
        /** 快照键的样式前缀（style2 = 平铺分组头 + 书） */
        private const val STYLE_KEY = "style2"
    }

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    private val binding by viewBinding(FragmentBookshelf2Binding::bind)

    private var groupList by mutableStateOf(listOf<BookGroup>())
    /** 桌面文件夹专用：含空分组（AC-15）；顶栏仍用 groupList（show 过滤）。 */
    private var folderGroups by mutableStateOf(listOf<BookGroup>())
    private var folderGroupsJob: Job? = null
    private var currentGroupId by mutableLongStateOf(BookGroup.IdRoot)
    private var currentBooks by mutableStateOf(listOf<Book>())
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf(false)
    private var topScrollTrigger by mutableLongStateOf(0L)
    private var booksJob: Job? = null

    // 受控布局配置（config-needs-restart-fix AD-04/实锤2）：
    // style2 原先零事件监听，配置变更完全无响应；现补 REFRESH+STRUCTURE 双监听（对齐 archive Fragment2:607-615）
    private var shelfLayout by mutableIntStateOf(0)
    private var shelfShowBookname by mutableIntStateOf(1)
    private var shelfListItemStyle by mutableIntStateOf(0)
    private var shelfIntroLines by mutableIntStateOf(2)
    private var shelfMargin by mutableIntStateOf(12)
    private var shelfShowUnread by mutableStateOf(false)
    private var shelfShowReadProgress by mutableStateOf(false)
    private var shelfShowLastUpdateTime by mutableStateOf(false)

    private fun refreshShelfRenderConfig() {
        shelfMargin = AppConfig.bookshelfMargin
        shelfListItemStyle = AppConfig.bookshelfListItemStyle
        shelfIntroLines = AppConfig.bookshelfListIntroLines
        shelfShowUnread = AppConfig.showUnread
        shelfShowReadProgress = AppConfig.showBookshelfReadProgress
        shelfShowLastUpdateTime = AppConfig.showLastUpdateTime
        shelfShowBookname = AppConfig.showBookname
        shelfLayout = AppConfig.bookshelfLayout.coerceIn(0, 6)
    }

    private fun rebuildBookshelfContent() {
        refreshShelfRenderConfig()
        upConnect()
    }

    override var groupId: Long
        get() = currentGroupId
        set(value) {
            currentGroupId = value
        }

    override val books: List<Book> get() = currentBooks

    override var onlyUpdateRead = false

    @Composable
    private fun BookshelfContent() {
        BookshelfScreen(
            bookGroups = folderGroups,
            books = currentBooks,
            loading = loading,
            error = error,
            groupId = currentGroupId,
            isFolder = true,
            topScrollTrigger = topScrollTrigger,
            layout = shelfLayout,
            showBookname = shelfShowBookname,
            listItemStyle = shelfListItemStyle,
            introLines = shelfIntroLines,
            margin = shelfMargin,
            showUnread = shelfShowUnread,
            showReadProgress = shelfShowReadProgress,
            showLastUpdateTime = shelfShowLastUpdateTime,
            // 优化 3（F1 空态操作化）：空书架引导动作（既有菜单同源流程）
            emptyPrimaryAction = emptyPrimaryAction(),
            emptySecondaryActions = emptySecondaryActions(),
            // 优化 5（F5 更新目录页内任务条）：进行中可取消，结束态保留结果回执
            taskState = upTocTaskState,
            taskText = upTocTaskText,
            onTaskCancel = { activityViewModel.cancelUpToc() },
            onRefresh = {
                // 对齐 archive：转圈已由 SwipeRefreshContainer 触发即收，
                // 这里仅触发后台目录更新，列表由 DB flow 静默刷新
                activityViewModel.upToc(currentBooks, onlyUpdateRead)
            },
            onRetry = { upConnect() },
            onGroupSelected = { onGroupSelected(it) },
            onGroupLongClick = { showDialogFragment(GroupEditDialog(it)) },
            onBookClick = { book ->
                if (book.isVideo) {
                    // video-playlist-continuity：书架视频书整表注入（跨影片续播，followup F1 恢复）
                    val videoList = currentBooks.filter { it.isVideo }.map { it.toSearchBook() }
                    val idx = videoList.indexOfFirst { it.bookUrl == book.bookUrl }
                    if (idx >= 0) {
                        VideoPlaylistHolder.set(videoList, idx)
                    }
                }
                startActivityForBook(book)
            },
            onBookLongClick = { book ->
                BookInfoNavigator.open(requireContext(), book)
            },
            onBookDrop = { operation, onUndoReady ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val booksSnapshot = currentBooks
                    // 落点/合并必须用「全部可见分组」（含空分组）解析：顶栏 groupList 由 DAO 的
                    // show LiveData 提供，会过滤掉没有书的分组，导致无法拖入空文件夹、空组合并失败。
                    val groupsSnapshot = folderGroups
                    fun groupByKey(key: String): BookGroup? =
                        groupsSnapshot.firstOrNull { it.groupId.toString() == key }
                    // Merge 的撤销快照必须取「被合并分组全量成员」（含不在当前根页显示的成员），
                    // 故走 kernel 直查 DB，而不是过滤 currentBooks（AC-33 撤销完整性）。
                    val preMasks: Map<String, Long> = when (operation) {
                        is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Move ->
                            mapOf(
                                operation.sourceId to (booksSnapshot.firstOrNull {
                                    it.bookUrl == operation.sourceId
                                }?.group ?: 0L)
                            )
                        is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.CreateFolder ->
                            mapOf(
                                operation.aId to (booksSnapshot.firstOrNull {
                                    it.bookUrl == operation.aId
                                }?.group ?: 0L),
                                operation.bId to (booksSnapshot.firstOrNull {
                                    it.bookUrl == operation.bId
                                }?.group ?: 0L),
                            )
                        is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Merge -> {
                            val fromId = groupByKey(operation.fromKey)?.groupId
                            if (fromId == null) emptyMap()
                            else BookshelfKernel.bookMasksInGroup(fromId)
                        }
                    }
                    val fromGroup = if (
                        operation is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Merge
                    ) {
                        groupByKey(operation.fromKey)
                    } else {
                        null
                    }
                    var createdGroupId: Long? = null
                    val ok = when (operation) {
                        is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Move -> {
                            val target = groupByKey(operation.targetFolderKey)?.groupId
                            // 内置分组（负 id）不是位掩码，不能作为单本写入目标（否则会把 group 写成负数）
                            target != null && target > 0 &&
                                BookshelfKernel.moveBookToGroup(operation.sourceId, target)
                        }

                        is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.CreateFolder -> {
                            val name = io.legado.app.ui.feature.folderdesktop.FolderGrouping
                                .uniqueFolderName(
                                    groupsSnapshot.map { it.groupName },
                                    getString(R.string.folder_auto_name_prefix),
                                )
                            createdGroupId = BookshelfKernel.createGroupForBooks(
                                name, operation.aId, operation.bId
                            )
                            createdGroupId != null
                        }

                        is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Merge -> {
                            val from = groupByKey(operation.fromKey)?.groupId
                            val to = groupByKey(operation.toKey)?.groupId
                            // 合并只允许用户分组之间进行（内置分组不可写、不可删）
                            from != null && to != null && from > 0 && to > 0 &&
                                BookshelfKernel.mergeGroups(from, to)
                        }
                    }
                    if (ok) {
                        onUndoReady {
                            viewLifecycleOwner.lifecycleScope.launch {
                                BookshelfKernel.restoreBookGroups(preMasks)
                                when (operation) {
                                    is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.CreateFolder ->
                                        createdGroupId?.let { BookshelfKernel.deleteGroup(it) }

                                    is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Merge ->
                                        fromGroup?.let { BookshelfKernel.restoreGroup(it) }

                                    is io.legado.app.ui.feature.folderdesktop.FolderDropOperation.Move ->
                                        Unit
                                }
                                upConnect(skipSnapshot = true)
                                reloadBooksFromDb()
                            }
                        }
                    } else {
                        onUndoReady(null)
                    }
                    // 写库成功后跳过快照预填（快照是写前数据）并即时回读，避免界面停留在旧状态
                    upConnect(skipSnapshot = ok)
                    if (ok) reloadBooksFromDb()
                }
            },
            onBookReorder = { request, onUndoReady ->
                handleBookReorder(request, onUndoReady)
            },
        )
    }

    override val topBar: MainTopBarView get() = binding.topBar

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        // K7 存量迁移（先于字段重读与首帧组合，幂等）
        migrateLegacyShowBookname()
        refreshShelfRenderConfig()
        initComposeTopBar()
        initUpTocTaskBar()
        initBookGroupData()
        initFolderGroups()
        initBooksData()
        // REFRESH + STRUCTURE 双监听（对齐 archive Fragment2:607-615，config-needs-restart-fix 实锤 2）
        observeEvent<String>(EventBus.BOOKSHELF_REFRESH) {
            refreshShelfRenderConfig()
        }
        observeEvent<String>(EventBus.BOOKSHELF_STRUCTURE_CHANGED) {
            rebuildBookshelfContent()
        }
        binding.rvBookshelf.setContent {
            LegadoTheme {
                BookshelfContent()
            }
        }
    }

    @Synchronized
    override fun upGroup(data: List<BookGroup>) {
        if (data.isEmpty()) {
            lifecycleScope.launch {
                appDb.bookGroupDao.enableGroup(BookGroup.IdAll)
            }
        } else if (data != groupList) {
            groupList = data
            if (currentGroupId == BookGroup.IdRoot) {
                upTitle()
            }
        }
    }

    private fun onGroupSelected(newGroupId: Long) {
        if (currentGroupId == newGroupId) return
        currentGroupId = newGroupId
        upTitle()
        upConnect()
    }

    /**
     * 桌面文件夹分组流：与右上角「分组管理」同源（`book_groups` 全表），
     * 内置分组（全部/本地/音频/网络未分组/本地未分组/视频）与用户分组一并画成文件夹；
     * 仅保留 `show` 开关打开的分组（与顶栏标签同口径）。
     */
    private fun initFolderGroups() {
        folderGroupsJob?.cancel()
        folderGroupsJob = viewLifecycleOwner.lifecycleScope.launch {
            BookshelfKernel.flowAllGroups().collect { groups ->
                folderGroups = groups.filter { it.show }
            }
        }
    }

    private fun upTitle() {
        if (currentGroupId == BookGroup.IdRoot) {
            composeTopBarTitle = getString(R.string.bookshelf)
            onlyUpdateRead = false
        } else {
            groupList.firstOrNull { it.groupId == currentGroupId }?.let {
                composeTopBarTitle = "${getString(R.string.bookshelf)}(${it.groupName})"
                onlyUpdateRead = it.onlyUpdateRead
            }
        }
        binding.topBar.setTitle(composeTopBarTitle)
    }

    private fun upConnect(skipSnapshot: Boolean = false) {
        loading = true
        error = false
        booksJob?.cancel()
        val sortType = AppConfig.getBookSortByGroupId(currentGroupId)
        // Q6（R 批 §3.1.5）快照优先：先用上次渲染结果填列表（切分组/冷启动首帧不白屏），
        // 随后 DB flow 覆盖真值并回写快照；键由分组/排序/渲染配置/分组签名派生 ⇒ 任一变更即失效回源
        val snapshotKey = BookshelfSnapshotStore.buildKey(
            style = STYLE_KEY,
            groupId = currentGroupId,
            sort = sortType,
            tagFilter = "",
            groups = groupList
        )
        if (!skipSnapshot) {
            BookshelfSnapshotStore.read(snapshotKey)?.let {
                currentBooks = it
                loading = false
            }
        }
        booksJob = lifecycleScope.launch {
            try {
                // 桌面文件夹根页的数据口径：IdRoot 仅返回「未分组」书（BookDao.flowRoot），
                // 用它拼装文件夹会导致分组文件夹全部空壳（用户反馈「分组目录完全没有了」）。
                // 根页文件夹需要全量书架书来算成员，故根页改查 IdAll（仍保持非书架书过滤）。
                val queryGroupId =
                    if (currentGroupId == BookGroup.IdRoot) BookGroup.IdAll else currentGroupId
                BookshelfKernel.flowBooksByGroup(queryGroupId)
                    .map { list -> list.sortedByBook(sortType) }
                    .collect {
                        currentBooks = it
                        loading = false
                        // 快照回写走 IO：flow 可能高频发射（如批量更新目录），避免主线程反复写盘
                        withContext(Dispatchers.IO) {
                            BookshelfSnapshotStore.save(snapshotKey, it)
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = true
                loading = false
                AppLog.putDebugWithTag(AppLog.TAG_DATA, "书架分组书籍加载失败", e)
            }
        }
    }

    private fun initBooksData() {
        upTitle()
        upConnect()
    }

    /**
     * 拖拽/撤销写库后的即时刷新：一次性读 DB 覆盖列表。
     *
     * 不能只依赖 Room Flow —— 写事务提交后立刻重新订阅，首帧可能仍读到旧快照，
     * 且该次失效已被消费不再补发，表现为「拖完书架不动、重启才正常」。
     */
    private fun reloadBooksFromDb() {
        val queryGroupId =
            if (currentGroupId == BookGroup.IdRoot) BookGroup.IdAll else currentGroupId
        val sortType = AppConfig.getBookSortByGroupId(currentGroupId)
        lifecycleScope.launch {
            kotlin.runCatching {
                BookshelfKernel.booksByGroupOnce(queryGroupId).sortedByBook(sortType)
            }.onSuccess {
                currentBooks = it
                loading = false
            }
        }
    }

    /**
     * 拖拽排序（边缘落点）：
     * - 文件夹自身：仅用户分组参与，按列表顺序重写 `BookGroup.order`（内置分组固定不参与）；
     * - 书籍不做手动排序：保持书架排序策略（默认最近阅读在前）；拖书进文件夹等落点仍由 onDrop 处理。
     */
    private fun handleBookReorder(
        request: FolderReorderRequest,
        onUndoReady: (undo: (() -> Unit)?) -> Unit,
    ) {
        if (!request.isFolder) {
            // 书籍顺序由书架排序策略决定，不接受手动序
            onUndoReady(null)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            var undo: (() -> Unit)? = null
            val from = request.fromKey.removePrefix("folder:").toLongOrNull()
            val to = request.toKey.removePrefix("folder:").toLongOrNull()
            // 内置分组（负 id）不可排序；任一端是内置分组直接忽略
            if (from != null && to != null && from > 0 && to > 0) {
                val userGroups = folderGroups.filter { it.groupId > 0 }.sortedBy { it.order }
                // 撤销快照：全部用户分组的原始 order（全量还原）
                val previous = userGroups.associate { it.groupId to it.order }
                val moved = reorderByKey(
                    items = userGroups,
                    fromKey = from.toString(),
                    toKey = to.toString(),
                    after = request.after,
                    keyOf = { it.groupId.toString() },
                )
                if (moved != null) {
                    BookshelfKernel.upOrderGroups(moved)
                    undo = {
                        viewLifecycleOwner.lifecycleScope.launch {
                            BookshelfKernel.restoreGroupOrders(previous)
                            refreshAfterReorder()
                        }
                    }
                }
            }
            onUndoReady(undo)
            refreshAfterReorder()
        }
    }

    /** 排序/撤销写库后的界面刷新（跳过快照预填并即时回读）。 */
    private fun refreshAfterReorder() {
        upConnect(skipSnapshot = true)
        reloadBooksFromDb()
    }

    fun back(): Boolean {
        if (currentGroupId != BookGroup.IdRoot) {
            currentGroupId = BookGroup.IdRoot
            upTitle()
            upConnect()
            return true
        }
        return false
    }

    override fun upSort() {
        upConnect()
    }

    override fun gotoTop() {
        topScrollTrigger++
    }

    fun switchToGroupId(groupId: Long) {
        if (groupList.any { it.groupId == groupId }) {
            onGroupSelected(groupId)
        }
    }

    override fun onDestroyView() {
        booksJob?.cancel()
        folderGroupsJob?.cancel()
        super.onDestroyView()
    }
}
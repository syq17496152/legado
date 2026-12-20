package io.legado.app.ui.main.bookshelf.style1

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
import io.legado.app.databinding.FragmentBookshelf1Binding
import io.legado.app.help.book.BookTagHelper
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.info.BookInfoNavigator
import io.legado.app.ui.main.bookshelf.BaseBookshelfFragment
import io.legado.app.ui.main.bookshelf.BookshelfLocalFilter
import io.legado.app.ui.main.bookshelf.BookshelfScreen
import io.legado.app.ui.main.bookshelf.BookshelfSnapshotStore
import io.legado.app.ui.main.bookshelf.sortedByBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.MainTopBarView
import io.legado.app.ui.widget.ModernActionPopup
import io.legado.app.ui.widget.RoundedTagBarView
import io.legado.app.utils.observeEvent
import io.legado.app.help.book.isVideo
import io.legado.app.help.video.VideoPlaylistHolder
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookshelfFragment1() : BaseBookshelfFragment(R.layout.fragment_bookshelf1) {

    companion object {
        /** 快照键的样式前缀（style1 = 分组胶囊 + 所选组书列表） */
        private const val STYLE_KEY = "style1"
    }

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    private val binding by viewBinding(FragmentBookshelf1Binding::bind)

    private var groupList by mutableStateOf(listOf<BookGroup>())
    private var selectedGroupId by mutableLongStateOf(BookGroup.IdAll)
    private var currentBooks by mutableStateOf(listOf<Book>())
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf(false)
    private var topScrollTrigger by mutableLongStateOf(0L)
    private var booksJob: Job? = null

    // 受控布局配置（config-needs-restart-fix AD-04）：onFragmentCreated 中 migrate 后全量重读，
    // REFRESH/STRUCTURE 事件回调重读传入 BookshelfScreen，替代 Screen 内 remember{AppConfig.x} 快照
    private var shelfLayout by mutableIntStateOf(0)
    private var shelfShowBookname by mutableIntStateOf(1)
    private var shelfListItemStyle by mutableIntStateOf(0)
    private var shelfIntroLines by mutableIntStateOf(2)
    private var shelfMargin by mutableIntStateOf(12)
    // U77：文件夹拼图档位以 State 承载（原直读 AppConfig 致档位设置不即时生效）
    private var shelfMosaicSize by mutableIntStateOf(AppConfig.folderMosaicSize)
    private var shelfShowUnread by mutableStateOf(false)
    // U79：未读强调样式以 State 承载（避免 Compose 内直读 AppConfig 的脆弱接线）
    private var shelfUnreadEmphasis by mutableStateOf(AppConfig.bookshelfUnreadEmphasis)
    private var shelfShowReadProgress by mutableStateOf(false)
    private var shelfShowLastUpdateTime by mutableStateOf(false)

    private fun refreshShelfRenderConfig() {
        shelfMargin = AppConfig.bookshelfMargin
        shelfMosaicSize = AppConfig.folderMosaicSize
        shelfListItemStyle = AppConfig.bookshelfListItemStyle
        shelfIntroLines = AppConfig.bookshelfListIntroLines
        shelfShowUnread = AppConfig.showUnread
        shelfUnreadEmphasis = AppConfig.bookshelfUnreadEmphasis
        shelfShowReadProgress = AppConfig.showBookshelfReadProgress
        shelfShowLastUpdateTime = AppConfig.showLastUpdateTime
        // showBookname/layout 属结构类，REFRESH 场景不变；但重读无副作用，保持一致
        shelfShowBookname = AppConfig.showBookname
        shelfLayout = AppConfig.bookshelfLayout.coerceIn(0, 6)
    }

    private fun rebuildBookshelfContent() {
        shelfLayout = AppConfig.bookshelfLayout.coerceIn(0, 6)
        shelfShowBookname = AppConfig.showBookname
        refreshShelfRenderConfig()
        upConnect()
    }

    private var bookSort: Int = 0

    // 顶栏标签体系（与订阅同源一套 MainTopBarView/RoundedTagBarView）
    private var groupMenuPopup: ModernActionPopup.Handle? = null
    private var bookTags = emptyList<String>()

    /**
     * 当前选中的书本标签（空串=全部）。
     * 必须声明为 Compose 可观察状态：displayedBooks 依赖它过滤列表，
     * 若用普通 var，点击标签只改字段不触发重组，会表现为"标签出现但筛选不生效"。
     */
    private var selectedBookTag by mutableStateOf("")

    override val groupId: Long get() = selectedGroupId

    override val books: List<Book> get() = currentBooks

    override var onlyUpdateRead = false

    private val selectedGroup: BookGroup?
        get() = groupList.firstOrNull { it.groupId == selectedGroupId }

    /**
     * 当前展示书籍：书本标签过滤（selectedBookTag）+ R18.3 本地搜索过滤（书名/作者/分组）。
     * 两者均在内存 List 上做，不触发任何查库。
     */
    private val displayedBooks: List<Book>
        get() {
            val tagFiltered = if (selectedBookTag.isBlank()) {
                currentBooks
            } else {
                currentBooks.filter { BookTagHelper.has(it.customTag, selectedBookTag) }
            }
            return BookshelfLocalFilter.filter(tagFiltered, bookshelfFilterQuery, groupList)
        }

    @Composable
    private fun BookshelfContent() {
        BookshelfScreen(
            bookGroups = groupList,
            books = displayedBooks,
            filtering = bookshelfFilterQuery.isNotBlank(),
            loading = loading,
            error = error,
            groupId = selectedGroupId,
            isFolder = false,
            topScrollTrigger = topScrollTrigger,
            layout = shelfLayout,
            showBookname = shelfShowBookname,
            listItemStyle = shelfListItemStyle,
            introLines = shelfIntroLines,
            margin = shelfMargin,
            gridSize = shelfMosaicSize,
            showUnread = shelfShowUnread,
            unreadEmphasis = shelfUnreadEmphasis,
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
            onBookClick = { book ->
                if (book.isVideo) {
                    // video-playlist-continuity：书架视频书整表注入（跨影片续播，followup F1 恢复）
                    val videoList = displayedBooks.filter { it.isVideo }.map { it.toSearchBook() }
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
            // R6.4（T5）：列表滚动进度 → MainTopBarView 大标题收起（只改字号，动作位保持常驻）
            onCollapseFractionChange = { topBar.setTitleCollapseFraction(it) },
        )
    }

    override val topBar: MainTopBarView get() = binding.topBar

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        // K7 存量迁移（先于字段重读与首帧组合，幂等）
        migrateLegacyShowBookname()
        refreshShelfRenderConfig()
        initComposeTopBar()
        initTopBarTags()
        initUpTocTaskBar()
        initBookGroupData()
        binding.viewPagerBookshelf.setContent {
            LegadoTheme {
                BookshelfContent()
            }
        }
    }

    /**
     * 接线顶栏标签：标题下拉换组（titleSelect）+ 分组胶囊（primaryBar）+ 书本标签（tagsBar）。
     * 全部复用 MainTopBarView 内置的 RoundedTagBarView，与订阅同一套，受 TopBarConfig/主题统一管理。
     */
    private fun initTopBarTags() {
        topBar.titleSelect.setOnClickListener {
            showGroupSwitchMenu(it)
        }
        topBar.primaryBar.setOnTagClickListener { index ->
            selectedBookTag = ""
            switchToGroup(index)
        }
        topBar.showTags(true)
        topBar.tagsBar.setOnTagClickListener { index ->
            val tag = bookTags.getOrNull(index).orEmpty()
            selectedBookTag = tag
            binding.topBar.tagsBar.setSelectedIndex(index, smooth = true)
        }
    }

    override fun observeLiveBus() {
        super.observeLiveBus()
        observeEvent<String>(EventBus.BOOKSHELF_REFRESH) {
            // REFRESH：重读渲染配置（margin/style/introLines/数据类开关）+ 刷数据
            refreshShelfRenderConfig()
            upConnect()
        }
        // STRUCTURE：layout/showBookname 结构变更 → 全量重建（config-needs-restart-fix 实锤 3）
        observeEvent<String>(EventBus.BOOKSHELF_STRUCTURE_CHANGED) {
            rebuildBookshelfContent()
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
            val saved = AppConfig.saveTabPosition.coerceIn(0, data.lastIndex)
            if (selectedGroupId == BookGroup.IdAll || data.none { it.groupId == selectedGroupId }) {
                selectedGroupId = data[saved].groupId
            }
            onlyUpdateRead = selectedGroup?.onlyUpdateRead ?: false
            renderGroupSelector()
            updateHeaderTitle()
            renderBookTags()
            upConnect()
        } else {
            renderGroupSelector()
            updateHeaderTitle()
        }
    }

    private fun onGroupSelected(newGroupId: Long) {
        if (selectedGroupId == newGroupId) return
        selectedGroupId = newGroupId
        val group = groupList.firstOrNull { it.groupId == newGroupId }
        onlyUpdateRead = group?.onlyUpdateRead ?: false
        AppConfig.saveTabPosition = groupList.indexOfFirst { it.groupId == newGroupId }
            .coerceAtLeast(0)
        selectedBookTag = ""
        updateHeaderTitle()
        renderGroupSelector()
        upConnect()
    }

    private fun switchToGroup(index: Int) {
        val group = groupList.getOrNull(index) ?: return
        onGroupSelected(group.groupId)
    }

    private fun renderGroupSelector() {
        val selectedIndex = groupList.indexOfFirst { it.groupId == selectedGroupId }
        binding.topBar.setPrimaryItems(
            groupList.map { RoundedTagBarView.Item(it.groupName) },
            selectedIndex.coerceAtLeast(0)
        )
    }

    private fun updateHeaderTitle() {
        binding.topBar.setTitle(selectedGroup?.groupName ?: getString(R.string.bookshelf))
    }

    /** 从当前分组书籍解析 customTag 标签并刷新 tagsBar（对齐订阅/Rimchars 的 renderBookTags）。 */
    private fun renderBookTags() {
        if (!isAdded) return
        val allText = getString(R.string.bookshelf_tag_all)
        val tags = currentBooks.asSequence()
            .flatMap { BookTagHelper.parse(it.customTag).asSequence() }
            .distinct()
            .sorted()
            .toList()
        bookTags = listOf("") + tags
        if (selectedBookTag.isNotBlank() && selectedBookTag !in tags) {
            selectedBookTag = ""
        }
        binding.topBar.tagsBar.submitItems(
            bookTags.map { RoundedTagBarView.Item(it.ifBlank { allText }) },
            bookTags.indexOf(selectedBookTag).takeIf { it >= 0 } ?: 0
        )
    }

    private fun showGroupSwitchMenu(anchor: View) {
        if (groupList.isEmpty()) return
        groupMenuPopup?.dismiss()
        val selectedId = selectedGroup?.groupId
        val actions = groupList.mapIndexed { index, group ->
            val prefix = if (group.groupId == selectedId) "✓ " else ""
            ModernActionPopup.Action(prefix + group.groupName) {
                selectedBookTag = ""
                switchToGroup(index)
            }
        }
        groupMenuPopup = ModernActionPopup.show(anchor, actions, groupMenuPopup)
    }

    private fun upConnect() {
        loading = true
        error = false
        booksJob?.cancel()
        val sortType = AppConfig.getBookSortByGroupId(selectedGroupId)
        bookSort = sortType
        // Q6（R 批 §3.1.5）快照优先：先用上次渲染结果填列表（切分组/冷启动首帧不白屏），
        // 随后 DB flow 覆盖真值并回写快照；键由分组/排序/渲染配置/分组签名派生 ⇒ 任一变更即失效回源
        val snapshotKey = BookshelfSnapshotStore.buildKey(
            style = STYLE_KEY,
            groupId = selectedGroupId,
            sort = sortType,
            tagFilter = selectedBookTag,
            groups = groupList
        )
        BookshelfSnapshotStore.read(snapshotKey)?.let {
            currentBooks = it
            loading = false
            renderBookTags()
        }
        booksJob = lifecycleScope.launch {
            try {
                appDb.bookDao.flowByGroup(selectedGroupId)
                    .map { list -> list.sortedByBook(sortType) }
                    .collect {
                        currentBooks = it
                        loading = false
                        renderBookTags()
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
        groupMenuPopup?.dismiss()
        groupMenuPopup = null
        super.onDestroyView()
    }
}
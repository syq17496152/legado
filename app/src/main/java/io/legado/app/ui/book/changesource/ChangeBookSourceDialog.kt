package io.legado.app.ui.book.changesource

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import io.legado.app.utils.toastOnUi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle.State.STARTED
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.book.isWebFile
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.SourceSwitchConfidence
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppDropdownMenu
import io.legado.app.ui.widget.components.AppMenuSheet
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.components.SettingsSearchBar
import io.legado.app.ui.widget.compose.AppDialogFrame
import io.legado.app.ui.widget.compose.AppDialogSize
import io.legado.app.ui.widget.compose.AppDialogStyle
import io.legado.app.ui.widget.compose.ComposeDialogFragment
import io.legado.app.ui.widget.compose.LegadoMiuixActionButton
import io.legado.app.ui.widget.compose.LegadoMiuixSelectField
import io.legado.app.ui.widget.compose.rememberAppDialogStyle
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.toMiuixPalette
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.observeEvent
import io.legado.app.utils.startActivity
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 换源界面（Compose 迁移：原 BaseDialogFragment + Toolbar 菜单 + FastScrollRecyclerView
 * 迁移为 ComposeDialogFragment + AppDialogFrame + LazyColumn；
 * 构造器（name/author）、CallBack 接口、ViewModel 数据流行为保持不变）
 */
@OptIn(ExperimentalMaterial3Api::class)
class ChangeBookSourceDialog() : ComposeDialogFragment(),
    ChangeBookSourceCallback {

    override val dialogSize: AppDialogSize = AppDialogSize.Wide

    constructor(name: String, author: String) : this() {
        arguments = Bundle().apply {
            putString("name", name)
            putString("author", author)
        }
    }

    private val callBack: CallBack? get() = activity as? CallBack
    private val viewModel: ChangeBookSourceViewModel by viewModels()
    private val waitDialog by lazy { WaitDialog(requireContext()) }
    private val editSourceResult =
        registerForActivityResult(StartActivityContract(BookSourceEditActivity::class.java)) {
            val origin = it.data?.getStringExtra("origin") ?: return@registerForActivityResult
            viewModel.startSearch(origin)
        }
    private val listState = LazyListState()

    private var titleText by mutableStateOf("")
    private var authorText by mutableStateOf("")
    private var searchBooks by mutableStateOf<List<SearchBook>>(emptyList())
    private var searchState by mutableStateOf(false)
    private var durText by mutableStateOf("")
    private var curBookUrl by mutableStateOf<String?>(null)
    private var groupItems by mutableStateOf<List<String>>(emptyList())
    private var selectedGroup by mutableStateOf("")
    private var screenKey by mutableStateOf("")
    private var menuTarget by mutableStateOf<SearchBook?>(null)
    private var scoreTick by mutableIntStateOf(0)

    /** R12：正文预览任务（单飞：新预览取消旧任务，防并发轰炸目标源） */
    private var previewJob: kotlinx.coroutines.Job? = null

    private val searchFinishCallback: (isEmpty: Boolean) -> Unit = {
        if (it) {
            val searchGroup = AppConfig.searchGroup
            if (searchGroup.isNotEmpty()) {
                lifecycleScope.launch {
                    showComposeConfirmDialog(
                        title = "搜索结果为空",
                        message = "${searchGroup}分组搜索结果为空,是否切换到全部分组",
                        onPositive = {
                            AppConfig.searchGroup = ""
                            selectedGroup = ""
                            viewModel.startSearch()
                        }
                    )
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    Panel()
                }
            }
        }
    }

    override fun onDestroyView() {
        // R12：关窗即取消预览（避免请求悬挂在后台继续抓目标源）
        previewJob?.cancel()
        previewJob = null
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel.initData(arguments, callBack?.oldBook, activity is ReadBookActivity)
        titleText = viewModel.name
        authorText = viewModel.author
        durText = callBack?.oldBook?.originName ?: ""
        curBookUrl = callBack?.oldBook?.bookUrl
        selectedGroup = AppConfig.searchGroup
        viewModel.searchFinishCallback = searchFinishCallback
        initLiveData()
        observeEvent<String>(EventBus.SOURCE_CHANGED) {
            curBookUrl = callBack?.oldBook?.bookUrl
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        viewModel.searchFinishCallback = null
    }

    private fun initLiveData() {
        viewModel.searchStateData.observe(viewLifecycleOwner) {
            searchState = it == true
        }
        lifecycleScope.launch {
            lifecycle.currentStateFlow.first { it.isAtLeast(STARTED) }
            viewModel.searchDataFlow.conflate().collect {
                searchBooks = it
                delay(1000)
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(STARTED) {
                viewModel.changeSourceProgress
                    .drop(1)
                    .collect { (count, name) ->
                        durText = getString(
                            R.string.change_source_progress,
                            searchBooks.size,
                            count,
                            viewModel.totalSourceCount,
                            name
                        )
                        delay(500)
                    }
            }
        }
        lifecycleScope.launch {
            appDb.bookSourceDao.flowEnabledGroups().flowOn(IO).conflate().collect {
                groupItems = it
            }
        }
    }

    private fun selectGroup(group: String) {
        if (group == selectedGroup) return
        selectedGroup = group
        AppConfig.searchGroup = group
        lifecycleScope.launch(IO) {
            viewModel.stopSearch()
            if (viewModel.refreshAwait()) {
                viewModel.startSearch()
            }
        }
    }

    private fun scrollToDurSource() {
        val url = oldBookUrl ?: return
        val index = searchBooks.indexOfFirst { it.bookUrl == url }
        if (index >= 0) {
            lifecycleScope.launch { listState.scrollToItem(index) }
        }
    }

    private fun onItemClicked(searchBook: SearchBook) {
        if (searchBook.bookUrl != oldBookUrl) {
            changeTo(searchBook)
        }
    }

    private fun showDeleteConfirm(searchBook: SearchBook) {
        showComposeConfirmDialog(
            title = getString(R.string.draw),
            message = getString(R.string.sure_del) + "\n" + searchBook.originName,
            positiveText = getString(R.string.yes),
            negativeText = getString(R.string.no),
            dangerPositive = true,
            onPositive = { deleteSource(searchBook) }
        )
    }

    override fun changeTo(searchBook: SearchBook) {
        val oldBookType = callBack?.oldBook?.type ?: 0
        val proceed = {
            checkConfidenceThenChange(searchBook) {
                dismissAllowingStateLoss()
            }
        }
        if (searchBook.sameBookTypeLocal(oldBookType)) {
            proceed()
        } else {
            showComposeConfirmDialog(
                title = getString(R.string.book_type_different),
                message = getString(R.string.soure_change_source),
                onPositive = { proceed() }
            )
        }
    }

    /**
     * W3-4.5（U-P0-5）：换源前核对候选目录与当前章节标题。
     *
     * 高/中置信直接换（与旧行为一致）；低置信（候选里找不到当前章节）弹二次确认，
     * 明确展示候选章数与本应落点，避免「同名异书」换过去后才手动换回。
     * 目录取不到时保持旧行为（交给 [changeSource] 再取一次并报错）。
     */
    private fun checkConfidenceThenChange(searchBook: SearchBook, onSuccess: () -> Unit) {
        val oldBook = callBack?.oldBook
        val oldTitle = oldBook?.durChapterTitle
        val book = viewModel.bookMap[searchBook.primaryStr()] ?: searchBook.toBook()
        if (oldBook == null || oldTitle.isNullOrBlank() || book.isWebFile) {
            changeSource(searchBook) { onSuccess() }
            return
        }
        waitDialog.setText("正在核对候选目录…")
        waitDialog.show()
        val coroutine = viewModel.getToc(book, { toc, _ ->
            waitDialog.dismiss()
            val confidence = SourceSwitchConfidence.evaluate(
                oldIndex = oldBook.durChapterIndex,
                oldTitle = oldTitle,
                chapters = toc.map { SourceSwitchConfidence.ChapterRef(it.index, it.title) }
            )
            if (confidence.needsConfirm) {
                val landing = if (confidence.landingIndex >= 0) {
                    "将按序落到第 ${confidence.landingIndex + 1} 章" +
                        (confidence.landingTitle?.let { "《$it》" } ?: "")
                } else {
                    "候选目录为空"
                }
                showComposeConfirmDialog(
                    title = "换源确认",
                    message = "候选目录共 ${confidence.chapterCount} 章，未找到当前章节《$oldTitle》。\n" +
                        "$landing，可能不是同一处内容。",
                    positiveText = "仍然切换",
                    negativeText = getString(R.string.cancel),
                    onPositive = { changeSource(searchBook) { onSuccess() } }
                )
            } else {
                changeSource(searchBook) { onSuccess() }
            }
        }, {
            waitDialog.dismiss()
            changeSource(searchBook) { onSuccess() }
        })
        waitDialog.setOnCancelListener {
            coroutine.cancel()
        }
    }

    override val oldBookUrl: String?
        get() = callBack?.oldBook?.bookUrl

    override fun topSource(searchBook: SearchBook) {
        viewModel.topSource(searchBook)
    }

    override fun bottomSource(searchBook: SearchBook) {
        viewModel.bottomSource(searchBook)
    }

    override fun editSource(searchBook: SearchBook) {
        editSourceResult.launch {
            putExtra("sourceUrl", searchBook.origin)
        }
    }

    override fun disableSource(searchBook: SearchBook) {
        viewModel.disableSource(searchBook)
    }

    override fun deleteSource(searchBook: SearchBook) {
        viewModel.del(searchBook)
        if (oldBookUrl == searchBook.bookUrl) {
            viewModel.autoChangeSource(callBack?.oldBook?.type) { book, toc, source ->
                callBack?.changeTo(source, book, toc)
            }
        }
    }

    override fun setBookScore(searchBook: SearchBook, score: Int) {
        scoreTick++
        viewModel.setBookScore(searchBook, score)
    }

    override fun getBookScore(searchBook: SearchBook): Int {
        return viewModel.getBookScore(searchBook)
    }

    /**
     * R12：换源前正文预览（纯读：不落库、不写章节缓存），5 秒超时。
     * 并发：单 `previewJob`，新预览先取消旧任务，避免对目标源并发轰炸。
     */
    private fun previewContent(searchBook: SearchBook) {
        previewJob?.cancel()
        waitDialog.setText("正在获取正文预览…")
        waitDialog.show()
        previewJob = lifecycleScope.launch {
            val text = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                val book = viewModel.bookMap[searchBook.primaryStr()] ?: searchBook.toBook()
                val pair = viewModel.getToc(book).getOrNull() ?: return@withTimeoutOrNull null
                val (toc, source) = pair
                val chapter = toc.firstOrNull { it.index == (callBack?.oldBook?.durChapterIndex ?: 0) }
                    ?: toc.firstOrNull()
                    ?: return@withTimeoutOrNull null
                // needSave=false：预览绝不写章节缓存（避免污染换源后的正文）
                val content = io.legado.app.model.webBook.WebBook.getContentAwait(
                    source, book, chapter, nextChapterUrl = null, needSave = false
                )
                io.legado.app.help.book.PreviewTextSanitizer.snippet(content).takeIf { it.isNotBlank() }
            }
            waitDialog.dismiss()
            if (text.isNullOrBlank()) {
                toastOnUi("预览超时或正文为空，可直接换源")
            } else {
                showComposeConfirmDialog(
                    title = "正文预览 · ${searchBook.originName}",
                    message = text,
                    showNegative = false,
                    messageInContent = true,
                    onPositive = {}
                )
            }
        }
    }

    private fun changeSource(searchBook: SearchBook, onSuccess: (() -> Unit)? = null) {
        waitDialog.setText(R.string.load_toc)
        waitDialog.show()
        val book = viewModel.bookMap[searchBook.primaryStr()] ?: searchBook.toBook()
        if (book.isWebFile) { //文件类书源不解析目录
            lifecycleScope.launch {
                val source = withContext(IO) { appDb.bookSourceDao.getBookSource(book.origin) }
                if (source == null) {
                    AppLog.put("书源不存在", null, true)
                    return@launch
                }
                waitDialog.dismiss()
                callBack?.changeTo(source, book, emptyList())
                onSuccess?.invoke()
            }
            return
        }
        val coroutine = viewModel.getToc(book, { toc, source ->
            waitDialog.dismiss()
            callBack?.changeTo(source, book, toc)
            onSuccess?.invoke()
        }, {
            waitDialog.dismiss()
            AppLog.put("换源获取目录出错\n$it", it, true)
        })
        waitDialog.setOnCancelListener {
            coroutine.cancel()
        }
    }

    @Composable
    private fun Panel() {
        val style = rememberAppDialogStyle()
        val palette = style.toMiuixPalette()
        val scope = rememberCoroutineScope()
        var overflowExpanded by remember { mutableStateOf(false) }
        val allGroupLabel = stringResource(R.string.all_source)
        val selectedLabel = selectedGroup.ifEmpty { allGroupLabel }
        AppDialogFrame(
            title = titleText,
            message = authorText.takeIf { it.isNotBlank() },
            scrollContent = false,
            // 三点菜单迁移至标题栏（ui-theme-governance-polish P2）：对齐登录弹框范式，筛选行腾出空间
            titleTrailing = {
                Box {
                    IconButton(onClick = { overflowExpanded = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.more)
                        )
                    }
                    AppDropdownMenu(
                        expanded = overflowExpanded,
                        onDismiss = { overflowExpanded = false },
                        actions = listOf(
                            MenuAction(
                                icon = Icons.Filled.Refresh,
                                title = stringResource(R.string.refresh_list),
                                onClick = { viewModel.startRefreshList() }
                            ),
                            MenuAction(
                                icon = Icons.Filled.Person,
                                title = stringResource(R.string.checkAuthor),
                                checked = AppConfig.changeSourceCheckAuthor,
                                onClick = {
                                    AppConfig.changeSourceCheckAuthor =
                                        !AppConfig.changeSourceCheckAuthor
                                    // 刷新走挂起版（内部 IO）：菜单点击在主线程，直接查库会卡住弹窗
                                    scope.launch { viewModel.refreshAwait() }
                                }
                            ),
                            MenuAction(
                                icon = Icons.Filled.Sort,
                                title = stringResource(R.string.load_word_count),
                                checked = AppConfig.changeSourceLoadWordCount,
                                onClick = {
                                    AppConfig.changeSourceLoadWordCount =
                                        !AppConfig.changeSourceLoadWordCount
                                    viewModel.onLoadWordCountChecked(
                                        AppConfig.changeSourceLoadWordCount
                                    )
                                }
                            ),
                            MenuAction(
                                icon = Icons.Filled.Info,
                                title = stringResource(R.string.load_info),
                                checked = AppConfig.changeSourceLoadInfo,
                                onClick = {
                                    AppConfig.changeSourceLoadInfo =
                                        !AppConfig.changeSourceLoadInfo
                                }
                            ),
                            MenuAction(
                                icon = Icons.Filled.Menu,
                                title = stringResource(R.string.load_toc),
                                checked = AppConfig.changeSourceLoadToc,
                                onClick = {
                                    AppConfig.changeSourceLoadToc =
                                        !AppConfig.changeSourceLoadToc
                                }
                            ),
                            MenuAction(
                                icon = Icons.Filled.Close,
                                title = stringResource(R.string.close),
                                onClick = { dismissAllowingStateLoss() }
                            )
                        )
                    )
                }
            },
            content = {
                SettingsSearchBar(
                    query = screenKey,
                    onQueryChange = {
                        screenKey = it
                        viewModel.screen(it)
                    },
                    placeholder = stringResource(R.string.screen)
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (searchState) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = style.accent,
                        trackColor = style.fieldSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegadoMiuixSelectField(
                        label = stringResource(R.string.group),
                        options = listOf(allGroupLabel) + groupItems,
                        selected = selectedLabel,
                        optionLabel = { it },
                        onSelected = { label ->
                            selectGroup(if (label == allGroupLabel) "" else label)
                        },
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        compact = true
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    LegadoMiuixActionButton(
                        text = if (searchState) {
                            stringResource(R.string.stop)
                        } else {
                            stringResource(R.string.refresh)
                        },
                        palette = palette,
                        onClick = { viewModel.startOrStopSearch() },
                        cornerRadius = style.actionRadius
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (searchBooks.isEmpty() && !searchState) {
                    Text(
                        text = stringResource(R.string.chapter_list_empty),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp)
                            .padding(24.dp),
                        color = style.secondaryText
                    )
                } else if (searchBooks.isNotEmpty()) {
                    var lastTopUrl by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(searchBooks) {
                        val topUrl = searchBooks.firstOrNull()?.bookUrl
                        if (topUrl != null && topUrl != lastTopUrl) {
                            listState.scrollToItem(0)
                        }
                        lastTopUrl = topUrl
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                    ) {
                        // key 必须含 origin：多个书源可返回同一 bookUrl（镜像源），仅用 bookUrl 会触发
                        // LazyColumn「Key was already used」崩溃（口径同 ExploreModernListScreen）
                        items(items = searchBooks, key = { "${it.origin}|${it.bookUrl}" }) { item ->
                            val score = remember(item.bookUrl, scoreTick) { getBookScore(item) }
                            SearchBookRow(
                                item = item,
                                isCurrent = item.bookUrl == curBookUrl,
                                score = score,
                                showWordCount = AppConfig.changeSourceLoadWordCount,
                                style = style,
                                onItemClick = { onItemClicked(item) },
                                onItemLongClick = { menuTarget = item },
                                onGoodClick = {
                                    setBookScore(item, if (score < 0) 1 else 0)
                                },
                                onBadClick = {
                                    setBookScore(item, if (score > 0) -1 else 0)
                                }
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = durText,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { scrollToDurSource() }
                            .padding(horizontal = 10.dp),
                        color = style.primaryText,
                        fontSize = MaterialTheme.typography.bodySmall.fontSize,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = { scope.launch { listState.scrollToItem(0) } }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_drop_up),
                            contentDescription = stringResource(R.string.go_to_top),
                            tint = style.primaryText
                        )
                    }
                    IconButton(onClick = {
                        scope.launch {
                            listState.scrollToItem(searchBooks.lastIndex.coerceAtLeast(0))
                        }
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_drop_down),
                            contentDescription = stringResource(R.string.go_to_bottom),
                            tint = style.primaryText
                        )
                    }
                }
            },
            actions = {
                LegadoMiuixActionButton(
                    text = stringResource(R.string.book_source_manage),
                    palette = palette,
                    onClick = { startActivity<BookSourceActivity>() },
                    cornerRadius = style.actionRadius
                )
                Spacer(modifier = Modifier.width(8.dp))
                LegadoMiuixActionButton(
                    text = stringResource(R.string.close),
                    palette = palette,
                    onClick = { dismissAllowingStateLoss() },
                    cornerRadius = style.actionRadius
                )
            }
        )
        menuTarget?.let { target ->
            AppMenuSheet(
                title = target.originName,
                onDismiss = { menuTarget = null },
                actions = listOf(
                    // R12：换源前先看正文（纯读，5 秒超时）
                    MenuAction(
                        icon = Icons.Filled.Visibility,
                        title = "预览正文",
                        onClick = {
                            val target = menuTarget ?: return@MenuAction
                            menuTarget = null
                            previewContent(target)
                        }
                    ),
                    MenuAction(
                        icon = Icons.Filled.KeyboardArrowUp,
                        title = stringResource(R.string.to_top),
                        onClick = {
                            menuTarget = null
                            topSource(target)
                        }
                    ),
                    MenuAction(
                        icon = Icons.Filled.KeyboardArrowDown,
                        title = stringResource(R.string.to_bottom),
                        onClick = {
                            menuTarget = null
                            bottomSource(target)
                        }
                    ),
                    MenuAction(
                        icon = Icons.Filled.Edit,
                        title = stringResource(R.string.edit_source),
                        onClick = {
                            menuTarget = null
                            editSource(target)
                        }
                    ),
                    MenuAction(
                        icon = Icons.Filled.VisibilityOff,
                        title = stringResource(R.string.disable_source),
                        onClick = {
                            menuTarget = null
                            disableSource(target)
                        }
                    ),
                    MenuAction(
                        icon = Icons.Filled.Delete,
                        title = stringResource(R.string.delete_source),
                        onClick = {
                            menuTarget = null
                            showDeleteConfirm(target)
                        }
                    )
                )
            )
        }
    }

    interface CallBack {
        val oldBook: Book?
        fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>)
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchBookRow(
    item: SearchBook,
    isCurrent: Boolean,
    score: Int,
    showWordCount: Boolean,
    style: AppDialogStyle,
    onItemClick: () -> Unit,
    onItemLongClick: () -> Unit,
    onGoodClick: () -> Unit,
    onBadClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onItemClick, onLongClick = onItemLongClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            // R19.1：热区列宽由 30dp 补到 48dp（图标视觉仍 28dp，点击目标达标）
            modifier = Modifier.width(48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (score >= 0) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onGoodClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_praise),
                        contentDescription = stringResource(R.string.like_source),
                        tint = colorResource(if (score > 0) R.color.md_red_A200 else R.color.md_red_100),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            if (score <= 0) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onBadClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_praise),
                        contentDescription = stringResource(R.string.not_like_source),
                        tint = colorResource(if (score < 0) R.color.md_blue_A200 else R.color.md_blue_100),
                        modifier = Modifier
                            .graphicsLayer { rotationX = 180f }
                            .size(28.dp)
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.originName,
                    modifier = Modifier.weight(1f),
                    color = style.primaryText,
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.author,
                    modifier = Modifier.padding(start = 8.dp),
                    color = style.secondaryText,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = item.getDisplayLastChapterTitle(),
                color = style.secondaryText,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showWordCount && !item.chapterWordCountText.isNullOrBlank()) {
                Text(
                    text = item.chapterWordCountText.orEmpty(),
                    color = style.secondaryText,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize
                )
            }
            if (showWordCount && item.respondTime >= 0) {
                Text(
                    text = stringResource(R.string.respondTime, item.respondTime),
                    color = style.secondaryText,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize
                )
            }
        }
        if (isCurrent) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = style.primaryText,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(22.dp)
            )
        }
    }
}

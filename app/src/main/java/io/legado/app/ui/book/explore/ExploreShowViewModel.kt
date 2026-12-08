package io.legado.app.ui.book.explore

import android.app.Application
import android.content.Intent
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import io.legado.app.BuildConfig
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.removeType
import io.legado.app.help.log.DiagEvent
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.mapLatest
import java.util.concurrent.ConcurrentHashMap


@OptIn(ExperimentalCoroutinesApi::class)
class ExploreShowViewModel(application: Application) : BaseViewModel(application) {
    val bookshelf: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val upAdapterLiveData = MutableLiveData<String>()
    val booksData = MutableLiveData<List<SearchBook>>()
    val addBooksData = MutableLiveData<List<SearchBook>>()
    val errorLiveData = MutableLiveData<String>()
    val errorTopLiveData = MutableLiveData<String>()
    val pageLiveData = MutableLiveData<Int>()
    private var bookSource: BookSource? = null
    private var exploreUrl: String? = null
    private var page = 1
    private var books = linkedSetOf<SearchBook>()

    init {
        execute {
            appDb.bookDao.flowAll().mapLatest { books ->
                val keys = arrayListOf<String>()
                books.filterNot { it.isNotShelf }
                    .forEach {
                        keys.add("${it.name}-${it.author}")
                        keys.add(it.name)
                        keys.add(it.bookUrl)
                    }
                keys
            }.catch {
                AppLog.put("发现列表界面获取书籍数据失败\n${it.localizedMessage}", it)
            }.collect {
                bookshelf.clear()
                bookshelf.addAll(it)
                upAdapterLiveData.postValue("isInBookshelf")
            }
        }.onError {
            AppLog.put("加载书架数据失败", it)
        }
    }

    fun initData(intent: Intent) {
        execute {
            val sourceUrl = intent.getStringExtra("sourceUrl")
            exploreUrl = intent.getStringExtra("exploreUrl")
            if (bookSource == null && sourceUrl != null) {
                bookSource = appDb.bookSourceDao.getBookSource(sourceUrl)
            }
            explore()
        }
    }

    /**
     * 上滑触发的增量更新
     */
    fun explore(page: Int) {
        val source = bookSource
        val url = exploreUrl
        if (source == null || url == null) return
        // NB-12a（S2）：一次上滑动作的 trace 起点（同 trace 贯穿请求/解析/落库）
        val traceId = DiagEvent.newTraceId()
        AppLog.putEvent(
            scene = "explore",
            step = "list_load_trigger",
            traceId = traceId,
            extras = ExploreLoadTrigger.LOAD_MORE.extrasOf(page)
        )
        WebBook.exploreBook(
            viewModelScope,
            source,
            resolveExploreUrl(source, url, page),
            page,
            traceId = traceId
        )
            .timeout(if (BuildConfig.BUILD_DEBUG) 0L else 60000L)
            .onSuccess(IO) { searchBooks ->
                val newBooks = linkedSetOf<SearchBook>()
                newBooks.addAll(searchBooks)
                newBooks.addAll(books)
                books = newBooks
                addBooksData.postValue(searchBooks)
                appDb.searchBookDao.insert(*searchBooks.toTypedArray())
                pageLiveData.postValue(page)
            }.onError {
                it.printOnDebug()
                AppLog.putErrorEnvelope(
                    scene = "explore",
                    step = "explore_done",
                    code = DiagEvent.codeOf(it),
                    hint = it.message,
                    traceId = traceId
                )
                errorTopLiveData.postValue(it.stackTraceStr)
            }
    }
    fun skipPage(page: Int) {
        if (page > 0) {
            books.clear()
            this.page = page
        }
    }

    /**
     * W4-5.13（R-MD3-02）：参数式翻页改写。
     *
     * 只有书源**显式配置** `ruleExplore.pageParam` 才改写 —— 未配置即原样返回，
     * 保证存量书源（含 `{{page}}` / JS 地址）行为零变化。首屏 `page<=1` 不改写，
     * 使首屏请求 URL 与改造前逐字符一致。
     */
    private fun resolveExploreUrl(source: BookSource, url: String, page: Int): String {
        val param = source.ruleExplore?.pageParam?.takeIf { it.isNotBlank() } ?: return url
        val rewritten = ExplorePageParam.withPageParam(url, page, param) ?: return url
        if (rewritten != url) {
            // 只记参数名与页码（不落 URL/域名，符合日志脱敏口径）
            AppLog.putDebugWithTag(
                AppLog.TAG_WEB_BOOK,
                "发现页参数翻页 param=$param page=$page",
                level = AppLog.Level.INFO
            )
        }
        return rewritten
    }

    fun explore() {
        val source = bookSource
        val url = exploreUrl
        if (source == null || url == null) return
        // NB-12a（S2）：分类首次进入的 trace 起点
        val traceId = DiagEvent.newTraceId()
        AppLog.putEvent(
            scene = "explore",
            step = "list_load_trigger",
            traceId = traceId,
            extras = ExploreLoadTrigger.INIT.extrasOf(page)
        )
        WebBook.exploreBook(
            viewModelScope,
            source,
            resolveExploreUrl(source, url, page),
            page,
            traceId = traceId
        )
            .timeout(if (BuildConfig.BUILD_DEBUG) 0L else 60000L)
            .onSuccess(IO) { searchBooks ->
                books.addAll(searchBooks)
                booksData.postValue(books.toList())
                appDb.searchBookDao.insert(*searchBooks.toTypedArray())
                pageLiveData.postValue(page)
                page++
            }.onError {
                it.printOnDebug()
                AppLog.putErrorEnvelope(
                    scene = "explore",
                    step = "explore_done",
                    code = DiagEvent.codeOf(it),
                    hint = it.message,
                    traceId = traceId
                )
                errorLiveData.postValue(it.stackTraceStr)
            }
    }

    fun isInBookShelf(book: SearchBook): Boolean {
        val name = book.name
        val author = book.author
        val bookUrl = book.bookUrl
        val key = if (author.isNotBlank()) "$name-$author" else name
        return bookshelf.contains(key) || bookshelf.contains(bookUrl)
    }

    /**
     * F46：发现列表就地「放入书架」。
     *
     * 与 [io.legado.app.ui.book.info.BookInfoViewModel.addToBookshelf] 同口径：清 notShelf 位、
     * 落最小 order、**带上同名同作者书的既有阅读进度**（否则「加入书架」会把进度抹成 0）；
     * 差异是本方法**不预加载目录**——目录在真正打开阅读时按需拉取，符合「浏览即收藏」的轻量语义。
     *
     * 书架集合由 `flowAll()` 观察流自动刷新 ⇒ 列表「已在书架」圆点无需手工触发。
     */
    fun addToBookshelf(book: SearchBook, success: (() -> Unit)? = null) {
        execute {
            val target = book.toBook()
            target.removeType(BookType.notShelf)
            if (target.order == 0) {
                target.order = appDb.bookDao.minOrder - 1
            }
            appDb.bookDao.getBook(target.name, target.author)?.let {
                target.durChapterIndex = it.durChapterIndex
                target.durChapterPos = it.durChapterPos
                target.durChapterTitle = it.durChapterTitle
            }
            target.save()
        }.onSuccess {
            success?.invoke()
        }.onError {
            AppLog.put("发现列表放入书架失败\n${it.localizedMessage}", it)
        }
    }

    fun sourceTypeHint(): Int? {
        return bookSource?.bookSourceType
    }

}

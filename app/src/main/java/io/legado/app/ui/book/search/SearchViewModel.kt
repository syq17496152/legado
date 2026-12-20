package io.legado.app.ui.book.search

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.SearchKeyword
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.config.AppConfig
import io.legado.app.help.search.SearchResultFilter
import io.legado.app.help.search.SearchHistoryRepository
import io.legado.app.model.webBook.SearchModel
import io.legado.app.ui.video.VideoBookPreloader
import io.legado.app.utils.ConflateLiveData
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(application: Application) : BaseViewModel(application) {
    val handler = Handler(Looper.getMainLooper())
    val bookshelf: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val upAdapterLiveData = MutableLiveData<String>()
    var searchBookLiveData = ConflateLiveData<List<SearchBook>>(1000)
    val searchScope: SearchScope = SearchScope(AppConfig.searchScope)
    var searchFinishLiveData = MutableLiveData<Boolean>()
    var isSearchLiveData = MutableLiveData<Boolean>()
    var searchKey: String = ""
    var hasMore = true

    /** CT-04：最近一次原始结果（未筛选），切换筛选条件时用于重放 */
    private var lastRawBooks: List<SearchBook> = emptyList()

    /** CT-04：结果后二次筛选状态（持久化；关闭时零变化） */
    var filterState: SearchResultFilter.State =
        SearchResultFilter.State.fromJson(AppConfig.searchSecondaryFilterJson)
        private set

    /** CT-04：更新筛选条件并立即重放当前结果 */
    fun setSecondaryFilter(state: SearchResultFilter.State) {
        filterState = state
        AppConfig.searchSecondaryFilterJson = state.toJson()
        searchBookLiveData.postValue(SearchResultFilter.apply(lastRawBooks, state))
    }
    private var searchID = 0L
    private val searchModel = SearchModel(viewModelScope, object : SearchModel.CallBack {

        override fun getSearchScope(): SearchScope {
            return searchScope
        }

        override fun onSearchStart() {
            isSearchLiveData.postValue(true)
        }

        override fun onSearchSuccess(searchBooks: List<SearchBook>) {
            lastRawBooks = searchBooks
            VideoBookPreloader.preloadSearchBooks(viewModelScope, searchBooks)
            // CT-04：结果后二次筛选（关闭时 apply 原样返回）
            searchBookLiveData.postValue(SearchResultFilter.apply(searchBooks, filterState))
        }

        override fun onSearchFinish(isEmpty: Boolean, hasMore: Boolean) {
            this@SearchViewModel.hasMore = hasMore
            isSearchLiveData.postValue(false)
            searchFinishLiveData.postValue(isEmpty)
        }

        override fun onSearchCancel(exception: Throwable?) {
            isSearchLiveData.postValue(false)
            exception?.let {
                context.toastOnUi(it.localizedMessage)
            }
        }

    })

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
            }.flowOn(Dispatchers.Default).catch {
                AppLog.put("搜索界面获取书籍列表失败\n${it.localizedMessage}", it)
            }.collect {
                bookshelf.clear()
                bookshelf.addAll(it)
                upAdapterLiveData.postValue("isInBookshelf")
            }
        }.onError {
            AppLog.put("加载书架数据失败", it)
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
     * 开始搜索
     */
    fun search(key: String) {
        execute {
            if ((searchKey == key) || key.isNotEmpty()) {
                searchModel.cancelSearch()
                searchID = System.currentTimeMillis()
                searchBookLiveData.postValue(emptyList())
                searchKey = key
                hasMore = true
            }
            if (searchKey.isEmpty()) {
                return@execute
            }
            searchModel.search(searchID, searchKey)
        }
    }

    /**
     * 停止搜索
     */
    fun stop() {
        searchModel.cancelSearch()
    }

    fun pause() {
        searchModel.pause()
    }

    fun resume() {
        searchModel.resume()
    }

    /**
     * 保存搜索关键字（书源搜索历史，scene=BOOK）
     */
    fun saveSearchKey(key: String) {
        execute {
            // R23.1：读写统一走 SearchHistoryRepository（同词提顶 + 上限 20）
            SearchHistoryRepository.record(SearchHistoryRepository.Scene.BOOK, key)
        }
    }

    /**
     * 清空书源搜索关键字（仅 BOOK 场景，不影响订阅源/正文搜索历史）
     */
    fun clearHistory() {
        execute {
            SearchHistoryRepository.clear(SearchHistoryRepository.Scene.BOOK)
        }
    }

    fun deleteHistory(searchKeyword: SearchKeyword) {
        execute {
            SearchHistoryRepository.delete(SearchHistoryRepository.Scene.BOOK, searchKeyword)
        }
    }

    override fun onCleared() {
        super.onCleared()
        searchModel.close()
    }

}

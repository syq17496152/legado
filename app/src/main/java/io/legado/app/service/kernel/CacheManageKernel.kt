package io.legado.app.service.kernel

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.CacheBookCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 缓存管理页数据访问内核（ADR-01 / G-77）：
 * UI/ViewModel 只经本内核读取在线缓存候选、完整书与书源集合，不直连 DAO。
 */
object CacheManageKernel {

    internal const val IN_QUERY_CHUNK_SIZE = 500

    /** IN 查询分片（规避 SQLite 绑定参数数量上限），纯函数便于单测覆盖边界。 */
    internal fun chunkedBookUrls(urls: Collection<String>): List<List<String>> =
        urls.chunked(IN_QUERY_CHUNK_SIZE)

    suspend fun getAllBookSourceUrls(): Set<String> = withContext(Dispatchers.IO) {
        appDb.bookSourceDao.getAllBookSourceUrls().toHashSet()
    }

    suspend fun getOnlineCacheCandidates(type: Int): List<CacheBookCandidate> =
        withContext(Dispatchers.IO) {
            appDb.bookDao.getOnlineCacheCandidates(type)
        }

    /** 仅对命中缓存的 bookUrl 取完整实体；按 500 分片规避 SQLite 绑定上限。 */
    suspend fun getBooksByUrls(urls: Collection<String>): List<Book> =
        withContext(Dispatchers.IO) {
            chunkedBookUrls(urls).flatMap { appDb.bookDao.getBooksByUrls(it) }
        }
}

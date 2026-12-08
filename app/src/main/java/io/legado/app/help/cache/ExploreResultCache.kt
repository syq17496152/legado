package io.legado.app.help.cache

import io.legado.app.data.entities.SearchBook

/**
 * NF-07 O2：发现/分类结果短缓存（进程内，不落盘）。
 *
 * 默认开启（2026-11-21 真机 A/B 通过）：慢站夹具下「同分类二次进入」由 4.59s 降至 ≤1.5s；
 * 回滚只需把 [enabled] 改回 false。
 * 命中返回深拷贝，调用方修改不会污染缓存；同键并发由 [ListResultCache] 合并为 1 次加载。
 */
object ExploreResultCache {

    const val TTL_MS = 60_000L
    private const val MAX_ENTRIES = 24
    private const val MAX_BYTES = 4L * 1024 * 1024

    /** 估算：每条 SearchBook 约 1KB */
    private const val BYTES_PER_BOOK = 1024

    @Volatile
    var enabled: Boolean = true

    private val cache = ListResultCache<ArrayList<SearchBook>>(
        maxEntries = MAX_ENTRIES,
        maxBytes = MAX_BYTES,
        ttlMs = TTL_MS,
        sizeOf = { books -> books.size * BYTES_PER_BOOK },
        // 空列表不缓存：站点瞬时异常/风控返回空时，避免把「0 条」锁死 TTL，
        // 让用户重进分类能立即重试（与 RssResultCache 同一契约）
        isCacheable = { books -> books.isNotEmpty() }
    )

    suspend fun getOrLoad(
        key: String,
        sourceUrl: String,
        loader: suspend () -> ArrayList<SearchBook>
    ): ArrayList<SearchBook> = cache.getOrLoad(key, sourceUrl, loader) { books ->
        ArrayList(books.map { it.copy() })
    }

    fun invalidateSource(sourceUrl: String) = cache.invalidateSource(sourceUrl)

    fun clear() = cache.clear()

    fun stats() = cache.stats()
}

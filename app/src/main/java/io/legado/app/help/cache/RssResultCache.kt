package io.legado.app.help.cache

import io.legado.app.data.entities.RssArticle

/**
 * NF-07 O2：订阅（RSS）分类/搜索结果短缓存（进程内，不落盘）。
 *
 * 默认开启（2026-11-21 真机 A/B 通过，同发现页缓存）：回滚只需把 [enabled] 改回 false。
 * 缓存的是 `Pair<文章列表, 下一页信息>`，命中返回深拷贝。
 */
object RssResultCache {

    const val TTL_MS = 60_000L
    private const val MAX_ENTRIES = 16
    private const val MAX_BYTES = 2L * 1024 * 1024

    /** 估算：每篇文章约 1KB */
    private const val BYTES_PER_ARTICLE = 1024

    @Volatile
    var enabled: Boolean = true

    private val cache = ListResultCache<Pair<MutableList<RssArticle>, String?>>(
        maxEntries = MAX_ENTRIES,
        maxBytes = MAX_BYTES,
        ttlMs = TTL_MS,
        sizeOf = { pair -> pair.first.size * BYTES_PER_ARTICLE },
        // 空列表不缓存：站点瞬时异常时避免把「0 条」锁死 60 秒
        isCacheable = { pair -> pair.first.isNotEmpty() }
    )

    suspend fun getOrLoad(
        key: String,
        sourceUrl: String,
        loader: suspend () -> Pair<MutableList<RssArticle>, String?>
    ): Pair<MutableList<RssArticle>, String?> = cache.getOrLoad(key, sourceUrl, loader) { pair ->
        pair.first.map { it.copy() }.toMutableList() to pair.second
    }

    fun invalidateSource(sourceUrl: String) = cache.invalidateSource(sourceUrl)

    fun clear() = cache.clear()

    fun stats() = cache.stats()
}

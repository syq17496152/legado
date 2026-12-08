package io.legado.app.help.cache

import kotlinx.coroutines.CompletableDeferred

/**
 * NF-07 O2：列表结果级短缓存（LRU + TTL + 字节预算 + single-flight）。
 *
 * 设计约束（doc: docs/specs/forks-adoption-and-bugfix/nf07-o2-o3-design.md §1）：
 * - 只缓存「解析后的列表结果」，不缓存 StrResponse / 正文 / 图片；
 * - 命中返回**深拷贝**，调用方修改不污染缓存快照；
 * - 同键并发只发起 1 次加载，其余等待同一结果；
 * - 失败/空结果不写入（空判定由调用方通过 [isCacheable] 注入），且不清除已有旧条目；
 * - 键只在内存使用，不写日志。
 */
class ListResultCache<T>(
    private val maxEntries: Int,
    private val maxBytes: Long,
    private val ttlMs: Long,
    private val sizeOf: (T) -> Int,
    /** 结果是否值得缓存：默认全部缓存（保持既有行为）；空结果场景由调用方声明。 */
    private val isCacheable: (T) -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis
) {

    private class Entry<T>(
        val sourceUrl: String,
        val createdAt: Long,
        val snapshot: T,
        val bytes: Int
    )

    /** 缓存统计（供单测断言，不写日志） */
    data class Stats(val hits: Int, val misses: Int, val size: Int, val bytes: Long)

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<T?>>()
    private var totalBytes = 0L
    private var hitCount = 0
    private var missCount = 0

    /**
     * 命中返回深拷贝；未命中执行 [loader]，仅当加载成功且 [isCacheable] 通过时写入缓存。
     *
     * 简化说明：TTL 过期按未命中处理（不做「旧值直出 + 后台刷新」）——
     * 过期后原链路本就要重新请求，额外引入 UI 二次刷新通道收益低于复杂度。
     * 已知上限：过期瞬间耗时回到原链路。升级路径：stale-while-revalidate + 结果通知。
     */
    suspend fun getOrLoad(
        key: String,
        sourceUrl: String,
        loader: suspend () -> T,
        copy: (T) -> T
    ): T {
        // 命中判定与命中计数在锁内，**深拷贝移到锁外**：命中深拷贝可能是上千条结果的重建，
        // 若持全局锁执行，会让其他源/分类/分页的命中与写入全部排队（发现页并发卡顿）。
        val cached = synchronized(lock) {
            val entry = entries[key]
            when {
                entry == null -> {
                    missCount++
                    null
                }
                now() - entry.createdAt <= ttlMs -> {
                    hitCount++
                    entry.snapshot
                }
                else -> {
                    removeLocked(key)
                    missCount++
                    null
                }
            }
        }
        if (cached != null) return copy(cached)
        val deferred: CompletableDeferred<T?>
        val leader: Boolean
        synchronized(lock) {
            val existing = inFlight[key]
            if (existing != null) {
                deferred = existing
                leader = false
            } else {
                deferred = CompletableDeferred()
                inFlight[key] = deferred
                leader = true
            }
        }
        if (!leader) {
            // 等待同键在途结果；失败（null）时回退为自己加载，避免一次失败放大给所有等待者
            val waited = deferred.await()
            if (waited != null) return copy(waited)
            return loader()
        }
        var value: T? = null
        try {
            val loaded = loader()
            value = loaded
            // 契约：空结果不写入（判定由调用方注入），避免瞬时失败被缓存放大
            if (isCacheable(loaded)) {
                put(key, sourceUrl, loaded)
            }
            return copy(loaded)
        } finally {
            synchronized(lock) { inFlight.remove(key) }
            deferred.complete(value)
        }
    }

    private fun put(key: String, sourceUrl: String, value: T) {
        val bytes = sizeOf(value).coerceAtLeast(0)
        if (bytes > maxBytes) return
        synchronized(lock) {
            removeLocked(key)
            entries[key] = Entry(sourceUrl, now(), value, bytes)
            totalBytes += bytes
            val iterator = entries.entries.iterator()
            // accessOrder=true ⇒ 迭代从最旧开始，天然按 LRU 淘汰
            while ((entries.size > maxEntries || totalBytes > maxBytes) && iterator.hasNext()) {
                val eldest = iterator.next()
                totalBytes -= eldest.value.bytes
                iterator.remove()
            }
        }
    }

    private fun removeLocked(key: String) {
        entries.remove(key)?.let { totalBytes -= it.bytes }
    }

    /** 源被编辑/删除时清理该源全部条目（不同分页/分类一并失效） */
    fun invalidateSource(sourceUrl: String) {
        synchronized(lock) {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.value.sourceUrl == sourceUrl) {
                    totalBytes -= entry.value.bytes
                    iterator.remove()
                }
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            totalBytes = 0
        }
    }

    fun stats(): Stats = synchronized(lock) {
        Stats(hits = hitCount, misses = missCount, size = entries.size, bytes = totalBytes)
    }
}

/**
 * 缓存键构造（纯函数，便于单测断言维度隔离）。
 *
 * 键只在内存中使用；分隔符用 `\u0000` 防源地址与请求地址拼接歧义。
 */
object ListResultCacheKeys {

    private const val SEP = "\u0000"

    fun explore(
        sourceUrl: String,
        requestUrl: String,
        page: Int,
        webView: Boolean,
        ruleVersion: Long,
        cookieEpoch: Int?
    ): String = listOf(
        sourceUrl,
        requestUrl,
        page.toString(),
        if (webView) "1" else "0",
        ruleVersion.toString(),
        cookieEpoch?.toString() ?: "-"
    ).joinToString(SEP)

    fun rss(
        sourceUrl: String,
        sortUrl: String,
        page: Int,
        searchKey: String?,
        ruleVersion: Long,
        cookieEpoch: Int?
    ): String = listOf(
        sourceUrl,
        sortUrl,
        page.toString(),
        searchKey.orEmpty(),
        ruleVersion.toString(),
        cookieEpoch?.toString() ?: "-"
    ).joinToString(SEP)
}

/**
 * 缓存准入判定：含登录配置的源在缺少 cookieEpoch 时一律绕过缓存，
 * 防止跨登录态/跨账号把别人的列表结果返回给当前用户。
 */
object ListResultCachePolicy {

    fun shouldCache(hasLoginConfig: Boolean, cookieEpoch: Int?): Boolean =
        !hasLoginConfig || cookieEpoch != null
}

package io.legado.app.tv.data

import io.legado.app.model.tv.TvChannel
import io.legado.app.model.tv.TvMediaEntry
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.model.tv.TvMergeMode
import io.legado.app.model.tv.TvMergePolicy
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** 首页/分类的频道加载结果。[failedSources] 用于界面标注灰显源。 */
data class TvChannelResult(
    val items: List<TvMediaItem>,
    val failedSources: List<String> = emptyList(),
    val fromCache: Boolean = false
)

/** 源加载端口：实现方负责调用规则引擎（TV 侧由 TvSourceKernel 提供），便于单测注入。 */
interface TvSourceLoader {
    suspend fun load(sourceKey: String, kinds: List<String>, limit: Int): List<TvMediaItem>
}

/**
 * 频道聚合内核（REQ-19 / Phase 5.3）。
 *
 * 契约：
 * - 并发上限 [concurrency]（默认 3），单源超时 [timeoutMs]（默认 8s）后按失败处理，不影响其他源；
 * - 结果按频道 merge 策略混排并截断到 `channel.limit`；
 * - 成功结果缓存 [cacheTtlMs]（默认 5 分钟），命中时不再触发源加载；
 * - 全失败返回空列表 + 全量 [TvChannelResult.failedSources]，由 UI 展示错误态。
 *
 * 纯协程实现，不依赖 Android；G-22：全 suspend，无 runBlocking。
 */
class TvHomeKernel(
    private val loader: TvSourceLoader,
    private val concurrency: Int = 3,
    private val timeoutMs: Long = 8_000,
    private val cacheTtlMs: Long = 5 * 60_000
) {

    private data class CacheEntry(val at: Long, val result: TvChannelResult)

    private val cache = mutableMapOf<String, CacheEntry>()
    private val cacheMutex = Mutex()

    suspend fun load(
        channel: TvChannel,
        now: Long = System.currentTimeMillis(),
        forceRefresh: Boolean = false
    ): TvChannelResult = coroutineScope {
        if (!forceRefresh) {
            cacheMutex.withLock { cache[channel.id] }
                ?.takeIf { now - it.at <= cacheTtlMs }
                ?.let { return@coroutineScope it.result.copy(fromCache = true) }
        }

        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        val tasks = channel.sources.map { source ->
            async {
                semaphore.withPermit {
                    val loaded = withTimeoutOrNull(timeoutMs) {
                        // 单源异常必须就地转为 null（失败隔离）：awaitAll 遇到未捕获异常会整批失败，
                        // 违背「全失败返回空列表 + 失败源清单」契约（TvHomeKernelTest 红线）。
                        kotlin.runCatching {
                            loader.load(source.sourceKey, source.kinds, source.limit)
                        }.getOrNull()
                    }
                    source.sourceKey to loaded
                }
            }
        }
        val settled = tasks.awaitAll()
        val failed = settled.filter { it.second == null }.map { it.first }
        // 混排只作用于「去重键 + 权重」；原始 TvMediaItem 保留在 itemById，混排后按 id 取回，
        // 确保详情链接（detailUrl）不丢失。
        val itemById = HashMap<String, TvMediaItem>()
        val groups = settled
            .filter { !it.second.isNullOrEmpty() }
            .map { pair ->
                pair.second.orEmpty().map { item ->
                    itemById[item.id] = item
                    TvMediaEntry(
                        id = item.id,
                        title = item.title,
                        sourceKey = item.sourceKey,
                        weight = channel.sources.firstOrNull { it.sourceKey == pair.first }?.weight ?: 1
                    )
                }
            }
        val mode = when (channel.merge.lowercase()) {
            "concat" -> TvMergeMode.CONCAT
            "dedupeonly", "dedupe_only" -> TvMergeMode.DEDUPE_ONLY
            else -> TvMergeMode.INTERLEAVE
        }
        val merged = TvMergePolicy.merge(groups, mode, channel.limit)
        val result = TvChannelResult(
            items = merged.mapNotNull { itemById[it.id] },
            failedSources = failed
        )
        if (result.items.isNotEmpty()) {
            cacheMutex.withLock { cache[channel.id] = CacheEntry(now, result) }
        }
        result
    }

    suspend fun invalidate(channelId: String) {
        cacheMutex.withLock { cache.remove(channelId) }
    }
}

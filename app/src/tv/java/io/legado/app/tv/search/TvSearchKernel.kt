package io.legado.app.tv.search

import io.legado.app.model.tv.TvMediaItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** 单源搜索结果分组（按源展示，组内已去重）。 */
data class TvSearchGroup(
    val sourceKey: String,
    val items: List<TvMediaItem>
)

data class TvSearchResult(
    val keyword: String,
    val groups: List<TvSearchGroup>,
    val failedSources: List<String> = emptyList()
) {
    val totalCount: Int get() = groups.sumOf { it.items.size }
}

/** 搜索端口：实现方调用规则引擎的搜索规则（单测可注入）。 */
interface TvSearchPort {
    suspend fun search(sourceKey: String, keyword: String, limit: Int): List<TvMediaItem>
}

/**
 * 输入防抖（Phase 7.1）：300ms 窗口内的连续输入只保留最后一次。
 *
 * 纯时间判定，由 UI 在每次文本变化时 [onInput]，在窗口到期后调用 Kernel 执行。
 */
class TvSearchDebounce(private val windowMs: Long = 300) {

    private var lastInputAt = Long.MIN_VALUE

    fun onInput(now: Long) {
        lastInputAt = now
    }

    fun shouldRun(now: Long): Boolean = now - lastInputAt >= windowMs
}

/**
 * 搜索内核（REQ-21 / Phase 7.1）：并发 3、单源 8s 超时、跨源去重、按源分组。
 *
 * - 空关键词直接返回空结果（不发请求）；
 * - 单源失败/超时只记入 [TvSearchResult.failedSources]，不影响其他源；
 * - 同一内容（[TvMediaItem.id] 相同）只保留 sources 顺序中先出现者。
 * G-22：全 suspend，无 runBlocking。
 */
class TvSearchKernel(
    private val port: TvSearchPort,
    private val concurrency: Int = 3,
    private val timeoutMs: Long = 8_000
) {

    suspend fun search(
        keyword: String,
        sources: List<String>,
        limit: Int = 10
    ): TvSearchResult {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty() || sources.isEmpty()) {
            return TvSearchResult(keyword = trimmed, groups = emptyList())
        }
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        val settled = coroutineScope {
            sources.map { sourceKey ->
                async {
                    semaphore.withPermit {
                        sourceKey to withTimeoutOrNull(timeoutMs) {
                            // 单源异常就地转 null（失败隔离），避免 awaitAll 整批抛错
                            kotlin.runCatching {
                                port.search(sourceKey, trimmed, limit)
                            }.getOrNull()
                        }
                    }
                }
            }.awaitAll()
        }
        val seen = HashSet<String>()
        val groups = ArrayList<TvSearchGroup>(settled.size)
        val failed = ArrayList<String>()
        settled.forEach { (sourceKey, items) ->
            if (items == null) {
                failed += sourceKey
                return@forEach
            }
            val unique = items.filter { item ->
                item.id.isNotBlank() && seen.add(item.id)
            }
            if (unique.isNotEmpty()) {
                groups += TvSearchGroup(sourceKey, unique)
            }
        }
        return TvSearchResult(
            keyword = trimmed,
            groups = groups.sortedByDescending { it.items.size },
            failedSources = failed
        )
    }
}

package io.legado.app.tv.push

/**
 * 推送幂等去重（REQ-06）：`requestId` 在 TTL 内只处理一次。
 *
 * 纯内存、有界（[max] 条，淘汰最旧）；进程重启后允许重放（配合 pairCode TTL 已够用）。
 */
class TvRequestDeduplicator(
    private val ttlMs: Long = 10 * 60_000L,
    private val max: Int = 64
) {

    private val seen = LinkedHashMap<String, Long>()

    /** 返回 true = 首次见到该 requestId（应执行）；false = 重复（直接返回幂等结果）。 */
    fun firstSeen(requestId: String, now: Long): Boolean {
        prune(now)
        if (seen.containsKey(requestId)) return false
        seen[requestId] = now
        while (seen.size > max) {
            val eldest = seen.keys.firstOrNull() ?: break
            seen.remove(eldest)
        }
        return true
    }

    fun size(): Int = seen.size

    private fun prune(now: Long) {
        val expired = seen.filterValues { now - it > ttlMs }.keys
        expired.forEach { seen.remove(it) }
    }
}

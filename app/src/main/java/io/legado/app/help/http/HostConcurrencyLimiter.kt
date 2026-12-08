package io.legado.app.help.http

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * NB-06 补齐：同 host 并发上限（跨请求信号量）。
 *
 * 背景：429 退避只能处理「已被限流」之后的响应；批量刷新/搜索/质检会对同一站点瞬时发起大量请求，
 * 在服务端看来就是突发流量 ⇒ 更容易被限流。此处在请求层按 host 限并发，从源头压低突发。
 *
 * 安全性：
 * - 超时未拿到许可**照常放行**（只记录，不失败）——限流不得让用户请求卡死或报错
 * - 按 host 分桶（不同站点互不影响）
 * - 纯 JVM（无 Android 依赖，可直接单测）
 */
object HostConcurrencyLimiter {

    /** 单 host 并发上限（低于 OkHttp 默认 5，降低突发） */
    const val DEFAULT_LIMIT = 4

    /** 等待许可的上限：超过即放行（保证不阻塞用户） */
    const val DEFAULT_WAIT_MS = 10_000L

    /** 运行期可调（默认取 [DEFAULT_LIMIT]）；**只对之后新建的分桶生效**（本批无 UI 变更入口） */
    @Volatile
    var limit: Int = DEFAULT_LIMIT

    private val buckets = ConcurrentHashMap<String, Semaphore>()

    // 必须用 ConcurrentHashMap.computeIfAbsent（原子）：stdlib 的 getOrPut 是 check-then-put，
    // 并发首访同一 host 会建出两个 Semaphore，被丢弃实例上的许可无法归还 ⇒ 并发上限被静默突破。
    private fun semaphoreOf(host: String): Semaphore =
        buckets.computeIfAbsent(host) { Semaphore(limit.coerceAtLeast(1), true) }

    /**
     * 申请某 host 的并发许可。
     *
     * @return true=已持有（必须 [release]）；false=等待超时（调用方照常放行）
     */
    fun acquire(host: String, waitMs: Long = DEFAULT_WAIT_MS): Boolean {
        if (host.isBlank()) return false
        return runCatching {
            semaphoreOf(host).tryAcquire(waitMs, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    fun release(host: String) {
        if (host.isBlank()) return
        buckets[host]?.release()
    }

    /** 当前可用许可数（测试/诊断用） */
    fun available(host: String): Int = buckets[host]?.availablePermits() ?: limit

    /** 仅供测试：清空分桶并复位上限 */
    fun resetForTest() {
        buckets.clear()
        limit = DEFAULT_LIMIT
    }
}

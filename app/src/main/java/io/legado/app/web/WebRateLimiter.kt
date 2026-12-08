package io.legado.app.web

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Web 服务请求限流（web-mcp-productization 一期 · 1.3.3 / REQ-1-110）。
 *
 * **固定窗口计数**：同键在 [WINDOW_MS] 内超过 [LIMIT] 次即拒绝（返回 429）。
 * 只对**携带令牌**的请求计数（键 = 级别 + 令牌摘要）—— 理由见 tasks §1.3.3 实施修订：
 * 匿名请求若共用一个桶，会在同一 WiFi 多设备场景下互相误伤（且过渡期只读端点本就免令牌）。
 *
 * 简化说明: 固定窗口在窗口交界处可能瞬时放行至多 2×LIMIT 次 | 已知上限: 无令牌请求不限流 |
 * 升级路径: 需更平滑时改滑动窗口/令牌桶。
 *
 * **为什么不复用 `help/ConcurrentRateLimiter.kt`**（design 原计划）：该类按 `BaseSource.getKey()` 键控，
 * 且 `fetchStart()` 在 `source == null` 时直接返回 null（不生效）⇒ 无法用于"按令牌限流"。
 */
object WebRateLimiter {

    /** 窗口内最大请求数（`internal` 供单测引用，避免测试硬编码常量）。 */
    internal const val LIMIT = 60

    /** 窗口长度（毫秒）。 */
    internal const val WINDOW_MS = 10_000L

    private class Window(val startAt: Long, count: Int) {
        @Volatile
        var count: Int = count
    }

    private val windows = ConcurrentHashMap<String, Window>()

    /** 上次清扫时间（惰性清理：避免过期键永久驻留，否则伪造令牌可无界建桶撑爆内存）。 */
    private val lastSweepAt = AtomicLong(0)

    /**
     * 记账一次请求。
     *
     * @param now 单调毫秒时间戳（默认 [monotonicMillis]，避免系统时间回拨/前跳影响窗口）；
     *        参数化仅为单测注入时间，无需 sleep。
     * @return `true` = 放行；`false` = 超限（调用方应返回 429）。
     */
    fun tryAcquire(key: String, now: Long = monotonicMillis()): Boolean {
        sweepExpired(now)
        val window = windows.compute(key) { _, old ->
            when {
                old == null -> Window(now, 1)
                // 时钟回拨时 now 可能小于窗口起点：按新窗口重新计数，避免窗口永远不过期（持续 429）
                now < old.startAt -> Window(now, 1)
                now - old.startAt >= WINDOW_MS -> Window(now, 1)
                else -> old.also { it.count += 1 }
            }
        } ?: return true
        return window.count <= LIMIT
    }

    /**
     * 单调时钟（毫秒）。用 `nanoTime` 而非 `currentTimeMillis`：
     * 后者会被 NTP/手动手动回拨，导致窗口计数长期不滑出（合法请求持续 429）。
     */
    internal fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L

    /** 每个窗口周期至多清扫一次（CAS 保证并发下只由一个线程执行）。 */
    private fun sweepExpired(now: Long) {
        val last = lastSweepAt.get()
        if (now - last < WINDOW_MS) return
        if (!lastSweepAt.compareAndSet(last, now)) return
        // 用显式迭代器移除：Collection.removeIf 是 API 24+ 默认方法（minSdk 23 不安全）
        val iterator = windows.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value.startAt >= WINDOW_MS) iterator.remove()
        }
    }

    /** 当前跟踪的键数（**仅供单测**）。 */
    internal fun trackedWindows(): Int = windows.size

    /** 失效/伪造令牌统一桶名（不落令牌，避免每个假令牌开新窗口）。 */
    internal const val INVALID_TOKEN_KEY = "INVALID_TOKEN"

    /**
     * 计算限流键（唯一口径，供 HttpServer 调用）。
     *
     * - 无令牌（匿名）：null ⇒ 不限流（过渡期只读端点免令牌，多设备同 WiFi 不互相误伤）；
     * - 携带令牌但校验不通过（级别 NONE）：统一桶 ⇒ 防止「换一个伪造 token 就绕开限流」；
     * - 合法令牌：级别 + 令牌摘要分桶。
     */
    fun rateLimitKey(level: TokenManager.Level, token: String?): String? = when {
        token == null -> null
        level == TokenManager.Level.NONE -> INVALID_TOKEN_KEY
        else -> keyOf(level, token)
    }

    /** 限流键：级别 + 令牌明文摘要（不落盘、不外泄），保证不同令牌互不影响。 */
    fun keyOf(level: TokenManager.Level, token: String): String =
        "${level.name}:${TokenManager.sha256Hex(token)}"

    /** 清空计数（**仅供单测**）。 */
    internal fun reset() {
        windows.clear()
        // 必须一并复位清扫时钟：否则他类用真实时间调用过 tryAcquire 后，注入时间的用例会跳过清扫
        lastSweepAt.set(0)
    }
}

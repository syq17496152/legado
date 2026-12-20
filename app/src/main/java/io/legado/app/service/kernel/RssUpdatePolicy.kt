package io.legado.app.service.kernel

/**
 * R24.6 订阅定时刷新纯策略（到期判定 / 并发上限 / 指数退避），无 Android 依赖便于 JVM 单测。
 */
object RssUpdatePolicy {

    /** 定时刷新最小间隔（小时）：1h（再小没有意义，开关为 0 表示关闭） */
    const val MIN_INTERVAL_HOURS = 1

    /** 定时刷新最大间隔（小时）：168h = 7 天（防误填超大值） */
    const val MAX_INTERVAL_HOURS = 168

    /** 并发上限：同时最多刷新 3 个订阅源，避免一次打爆网络/CPU */
    const val MAX_CONCURRENCY = 3

    const val MS_PER_HOUR = 60L * 60L * 1000L
    const val BASE_BACKOFF_MS = 30_000L
    const val MAX_BACKOFF_MS = 60L * 60L * 1000L
    const val PER_SOURCE_TIMEOUT_MS = 60_000L

    /** 归一化刷新间隔：0 = 关闭；其余钳制在 1..168 小时；负数按 0 处理。 */
    fun normalizeIntervalHours(raw: Int): Int = when {
        raw <= 0 -> 0
        raw > MAX_INTERVAL_HOURS -> MAX_INTERVAL_HOURS
        else -> raw
    }

    /**
     * 是否到期：
     * - 源被禁用或间隔为 0 ⇒ 永不刷新（关闭后无任何后台请求）
     * - 从未刷新过（lastRefreshTime <= 0）⇒ 立即到期
     * - 否则 `now - lastRefreshTime >= interval * 1h`
     */
    fun isDue(enabled: Boolean, updateIntervalHours: Int, lastRefreshTime: Long, nowMs: Long): Boolean {
        if (!enabled || updateIntervalHours <= 0) return false
        if (lastRefreshTime <= 0L) return true
        return nowMs - lastRefreshTime >= updateIntervalHours * MS_PER_HOUR
    }

    /** 失败重试指数退避：第 1 次失败 30s，第 2 次 60s … 上限 60min。 */
    fun backoffMs(failures: Int): Long {
        if (failures <= 0) return 0L
        val exp = failures.coerceAtMost(10) - 1
        val delay = BASE_BACKOFF_MS shl exp
        return if (delay <= 0L || delay > MAX_BACKOFF_MS) MAX_BACKOFF_MS else delay
    }
}

/**
 * R24.7 订阅新内容提醒去重纯策略（同源 24h 内只提醒一次；汇总成一条通知）。
 */
object RssNotifyDedupe {

    const val WINDOW_MS = 24L * 60L * 60L * 1000L

    data class Candidate(
        val sourceUrl: String,
        val newCount: Int,
        val lastNotifyTime: Long,
    )

    /** 过滤出本次可提醒的源：有新增 且（从未提醒过 或 距上次提醒 ≥ 24h）。 */
    fun selectDue(
        candidates: List<Candidate>,
        nowMs: Long,
        windowMs: Long = WINDOW_MS,
    ): List<Candidate> = candidates.filter {
        it.newCount > 0 && (it.lastNotifyTime <= 0L || nowMs - it.lastNotifyTime >= windowMs)
    }

    /** 汇总口径：`(有新增的订阅源数, 新增文章总数)`。 */
    fun summarize(candidates: List<Candidate>): Pair<Int, Int> =
        candidates.size to candidates.sumOf { it.newCount }
}

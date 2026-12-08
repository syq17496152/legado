package io.legado.app.help.http

/**
 * NB-06：429 退避策略（纯 Kotlin ⇒ JVM 可单测）。
 *
 * 口径（design AD「429 退避与可观测」）：
 * - 仅 429 触发重试；其余 4xx/5xx 不重试（避免把"规则错误"放大成流量）
 * - `Retry-After`（秒）优先；缺失时按 1s / 2s / 4s 指数退避，最多 3 次
 * - 单次等待上限 [MAX_DELAY_MS]，防止服务端给出离谱值把请求线程挂死
 */
object RetryAfterPolicy {

    const val MAX_ATTEMPTS = 3
    const val BASE_DELAY_MS = 1000L
    const val MAX_DELAY_MS = 10_000L

    fun isRateLimited(code: Int): Boolean = code == 429

    /** 仅解析纯数字秒；HTTP-date 形式返回 null（交给指数退避兜底） */
    fun parseRetryAfterSeconds(header: String?): Long? {
        val raw = header?.trim() ?: return null
        val seconds = raw.toLongOrNull() ?: return null
        return if (seconds >= 0) seconds else null
    }

    /**
     * @param attempt 第几次重试（0 起），0→1s、1→2s、2→4s
     * @param jitterMs 抖动（调用方传随机值，避免同 host 并发同时醒来）
     */
    fun delayForAttempt(attempt: Int, retryAfterSeconds: Long? = null, jitterMs: Long = 0): Long {
        val base = retryAfterSeconds?.let { it * 1000L } ?: (BASE_DELAY_MS shl attempt.coerceIn(0, 3))
        val withJitter = base + jitterMs.coerceAtLeast(0)
        return withJitter.coerceIn(0L, MAX_DELAY_MS)
    }
}

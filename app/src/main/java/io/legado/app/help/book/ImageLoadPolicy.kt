package io.legado.app.help.book

/**
 * CT-14：正文插图加载策略（超时 / 单图重试 / 失败保占位）。
 *
 * 背景：`ImageProvider.cacheImage` 的网络/容器读取是阻塞 IO，慢图会让整页渲染等待；
 * 读取失败时既有实现只记日志并在绘制侧用 `errorBitmap` 占位。
 *
 * 本策略只提供**纯决策**（不持有 IO）：
 * - 单图首次 10s 超时
 * - 超时/失败后**仅重试 1 次**
 * - 两次都失败 → 放弃该图（调用方保留占位，不塌陷布局）
 *
 * 由 `ImageProvider.cacheImageAsync` 消费；关闭开关时行为与历史一致（见
 * `AppConfig.imageLoadPolicyEnabled`，默认关）。
 */
object ImageLoadPolicy {

    /** 单次尝试超时（毫秒） */
    const val ATTEMPT_TIMEOUT_MS = 10_000L

    /** 首次失败后的额外重试次数（=1 ⇒ 共 2 次尝试） */
    const val MAX_RETRY = 1

    /**
     * 第 [attempt] 次（0 基）尝试的超时时间。
     * 未知/越界一律按首轮超时，避免调用方拿到 0 导致立即失败。
     */
    fun timeoutForAttempt(attempt: Int): Long = ATTEMPT_TIMEOUT_MS

    /** 失败后是否还应重试 */
    fun shouldRetry(attempt: Int): Boolean = attempt < MAX_RETRY

    /** 总尝试次数（1 + 重试） */
    fun attemptCount(): Int = 1 + MAX_RETRY
}

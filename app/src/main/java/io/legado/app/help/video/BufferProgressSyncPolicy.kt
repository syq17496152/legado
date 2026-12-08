package io.legado.app.help.video

/**
 * CT-F-06 / P-12 12.1：缓冲进度（secondary progress）单调同步策略。
 *
 * 根因（已定位）：GSY 的 `readyPercentage()` 在 seek 完成/切集瞬间会**回退**，
 * 旧实现直接把每次值写入 `secondaryProgress`，表现为灰条抖动/回跳；
 * 且两条进度条（`bottom_progressbar` 与控制栏 `R.id.progress`）分别写、节奏不一。
 *
 * 本策略是纯函数：只回答「该写什么值」与「是否值得写」，不做任何 UI 调用。
 * 语义：
 * - `reset=true`：以 candidate 为新基线（seek 完成 / 切集 / onPrepared 三处使用）；
 * - `reset=false`：**单调不减**——candidate 落后于 prev 时保留 prev（吞掉回退）；
 * - 值域钳制在 0..100。
 */
object BufferProgressSyncPolicy {

    const val MIN_PERCENT = 0
    const val MAX_PERCENT = 100

    /**
     * @param prev 当前已显示的缓冲百分比
     * @param candidate GSY 本次上报的百分比（可能回退）
     * @param reset 是否为显式重置点（seek 完成 / 切集 / onPrepared）
     * @return 应写入的缓冲百分比
     */
    fun nextSecondary(prev: Int, candidate: Int, reset: Boolean): Int {
        val clamped = candidate.coerceIn(MIN_PERCENT, MAX_PERCENT)
        if (reset) return clamped
        return maxOf(prev.coerceIn(MIN_PERCENT, MAX_PERCENT), clamped)
    }

    /** 值未变化则不写，避免无意义的 View 重绘与日志噪音 */
    fun shouldWrite(prev: Int, next: Int): Boolean = prev != next

    /**
     * 切集判定：令牌变化即新集起播 ⇒ 必须重置基线（否则上一集的高位会压住新集灰条）。
     * 首轮（lastToken 为 -1）也视为变化，保证首集从 0 起算。
     */
    fun shouldResetBaseline(lastToken: Long, currentToken: Long): Boolean = lastToken != currentToken
}

package io.legado.app.help.exoplayer.sr

/**
 * HLS 自适应码率抖动防抖（§14.11 第 4 条）。
 *
 * 同一目标档位桶需在 [windowMs] 窗口内累计 [requiredHits] 次才判定为稳定；
 * 切集/seek/flush 调用 [reset] 清空。纯逻辑，可 JVM 单测。
 */
class SrSizeStabilizer(
    private val windowMs: Long = 3_000L,
    private val requiredHits: Int = 2
) {
    private var candidate: Int = Int.MIN_VALUE
    private var hits: Int = 0
    private var windowStart: Long = 0L
    private var stable: Int? = null

    /** 当前已稳定的档位桶；无则 null。 */
    fun current(): Int? = stable

    /**
     * 输入一次观测到的目标档位桶，返回「可应用的稳定档位」或 null（继续观察）。
     * 连续观察到相同桶达到阈值后返回该桶；已稳定为同一桶时返回该桶（调用方可据此短路）。
     */
    fun feed(bucket: Int, nowMs: Long): Int? {
        if (stable == bucket) {
            clearCandidate()
            return stable
        }
        if (bucket != candidate || nowMs - windowStart > windowMs) {
            candidate = bucket
            hits = 1
            windowStart = nowMs
        } else {
            hits++
        }
        if (hits >= requiredHits) {
            stable = bucket
            clearCandidate()
            return bucket
        }
        return null
    }

    fun reset() {
        candidate = Int.MIN_VALUE
        hits = 0
        windowStart = 0L
        stable = null
    }

    private fun clearCandidate() {
        candidate = Int.MIN_VALUE
        hits = 0
        windowStart = 0L
    }
}

package io.legado.app.help.download

import io.legado.app.help.MemoryPressure

/**
 * HLS 分片下载并发策略（OOM v6.6 M2）。
 *
 * 分片已改流式解密，峰值不再随分片大小翻倍；并发仍按压力档收敛，避免多任务同时占 IO/堆。
 * 在途任务不打断（Semaphore 在任务开始时取值），只影响后续分片。
 */
object DownloadConcurrencyPolicy {

    const val BASE_SEGMENT = 4

    @Volatile
    var enabled: Boolean = true

    fun segmentPermits(level: MemoryPressure.PressureLevel = MemoryPressure.currentLevel): Int {
        if (!enabled) return BASE_SEGMENT
        return when (level) {
            MemoryPressure.PressureLevel.LOW -> 2
            MemoryPressure.PressureLevel.CRITICAL -> 1
            else -> BASE_SEGMENT
        }
    }
}

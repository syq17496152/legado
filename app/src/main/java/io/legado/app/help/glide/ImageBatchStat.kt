package io.legado.app.help.glide

import io.legado.app.constant.AppLog

/**
 * NB-12b（S6）：图片加载 10s 汇总统计（纯 Kotlin + 注入时钟 ⇒ JVM 可单测）。
 *
 * 动机：此前每张图都逐条打日志（`ImgDecrypt` 全 ERROR 级），既刷屏又看不出
 * 「成功/404/网络失败/解密失败/失败缓存命中」的比例（真机曾出现 17 次重复 + 15 次 404 只能靠 grep 猜）。
 * 口径：每 10s 最多输出一条 `image/img_batch_stat`，无任何计数时不输出。
 */
object ImageBatchStat {

    const val DEFAULT_WINDOW_MS = 10_000L

    private var windowStarted = false
    private var windowStartMs = 0L
    private var ok = 0
    private var httpFail = 0
    private var netFail = 0
    private var decryptFail = 0
    private var dedupHit = 0

    fun onOk(nowMs: Long = System.currentTimeMillis()): Map<String, Any?>? {
        ok++
        return flushIfDue(nowMs)
    }

    fun onHttpFail(nowMs: Long = System.currentTimeMillis()): Map<String, Any?>? {
        httpFail++
        return flushIfDue(nowMs)
    }

    fun onNetworkFail(nowMs: Long = System.currentTimeMillis()): Map<String, Any?>? {
        netFail++
        return flushIfDue(nowMs)
    }

    fun onDecryptFail(nowMs: Long = System.currentTimeMillis()): Map<String, Any?>? {
        decryptFail++
        return flushIfDue(nowMs)
    }

    fun onDedupHit(nowMs: Long = System.currentTimeMillis()): Map<String, Any?>? {
        dedupHit++
        return flushIfDue(nowMs)
    }

    /**
     * @return 达到窗口且有计数时返回统计 Map（并清空计数）；否则 null
     */
    @Synchronized
    fun flushIfDue(nowMs: Long = System.currentTimeMillis(), windowMs: Long = DEFAULT_WINDOW_MS): Map<String, Any?>? {
        if (!windowStarted) {
            windowStarted = true
            windowStartMs = nowMs
            return null
        }
        if (nowMs - windowStartMs < windowMs) return null
        val total = ok + httpFail + netFail + decryptFail + dedupHit
        val elapsed = nowMs - windowStartMs
        windowStartMs = nowMs
        if (total == 0) return null
        val stats = mapOf(
            "ok" to ok,
            "httpFail" to httpFail,
            "netFail" to netFail,
            "decryptFail" to decryptFail,
            "dedupHit" to dedupHit,
            "windowMs" to elapsed
        )
        ok = 0
        httpFail = 0
        netFail = 0
        decryptFail = 0
        dedupHit = 0
        return stats
    }

    /** 测试钩子：当前窗口计数快照（字段名与真机事件一致） */
    internal fun snapshot(): Map<String, Int> = mapOf(
        "ok" to ok,
        "httpFail" to httpFail,
        "netFail" to netFail,
        "decryptFail" to decryptFail,
        "dedupHit" to dedupHit
    )

    /** 测试钩子：清空窗口与计数（保证单测相互独立） */
    internal fun resetForTest() {
        windowStarted = false
        windowStartMs = 0L
        ok = 0
        httpFail = 0
        netFail = 0
        decryptFail = 0
        dedupHit = 0
    }
}

/** 汇总到窗口时落一条事件（null 直接忽略，调用点保持单行） */
internal fun Map<String, Any?>?.emitImageStat() {
    this ?: return
    AppLog.putEvent("image", "img_batch_stat", extras = this)
}

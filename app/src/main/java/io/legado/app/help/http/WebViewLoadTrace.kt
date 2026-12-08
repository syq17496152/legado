package io.legado.app.help.http

import io.legado.app.help.log.DiagEvent

/**
 * NB-12a（G-1）：WebView 加载分段计时器（纯 Kotlin ⇒ JVM 可直接单测）。
 *
 * 动机：此前分类路径只有「端到端总耗时」，S2（loadUrl→pageFinished）与
 * S3（pageFinished→首个非空结果）无法拆分，只能靠时间差猜测。
 * 计时口径：`start` 为 getStrResponse 进入；`onPageFinished`/`onFirstNonEmpty` 由客户端回调打点。
 *
 * 注意：同一实例可被重定向触发多次 onPageFinished，后者覆盖前者（取最后一次页面就绪时刻）。
 */
class WebViewLoadTrace(val traceId: String = DiagEvent.newTraceId()) {

    private var started = false
    private var startMs = 0L
    private var pageFinishedMs = 0L

    fun start(nowMs: Long = System.currentTimeMillis()) {
        started = true
        startMs = nowMs
        pageFinishedMs = 0L
    }

    /** @return start → pageFinished 的耗时；未 start 时返回 0（不上报脏数据） */
    fun onPageFinished(nowMs: Long = System.currentTimeMillis()): Long {
        if (!started) return 0L
        pageFinishedMs = nowMs
        return nowMs - startMs
    }

    /** @return (总耗时, pageFinished 后等待)；未记录 pageFinished 时等待为 -1 */
    fun onFirstNonEmpty(nowMs: Long = System.currentTimeMillis()): Pair<Long, Long> {
        val total = elapsedMs(nowMs)
        val afterPageFinished = if (pageFinishedMs > 0L) nowMs - pageFinishedMs else -1L
        return total to afterPageFinished
    }

    fun elapsedMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (started) nowMs - startMs else 0L

    fun hasPageFinished(): Boolean = pageFinishedMs > 0L
}

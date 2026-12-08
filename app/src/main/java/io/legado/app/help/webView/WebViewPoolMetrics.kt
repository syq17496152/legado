package io.legado.app.help.webView

/**
 * NB-12a（G-2）：WebView 池埋点字段契约（纯 Kotlin ⇒ JVM 可直接单测）。
 *
 * 动机：此前池只有「销毁」时打点，无法回答「本次是复用还是冷建」「释放后回池还是被销毁」。
 * 字段只含计数与状态，禁止任何 URL/域名。
 */
object WebViewPoolMetrics {

    /** 释放去向（与真机日志字段 state 一一对应，改动即破坏既有检索口径） */
    enum class ReleaseReason(val wire: String) {
        IDLE("idle"),
        PRESSURE("destroy:pressure"),
        NOT_IN_USE("destroy:notInUse"),
        POOL_FULL("destroy:poolFull")
    }

    fun acquireState(coldCreate: Boolean): String = if (coldCreate) "coldCreate" else "hit"

    fun releaseState(reason: ReleaseReason): String = reason.wire

    fun fields(
        scope: String,
        idle: Int,
        inUse: Int,
        resetting: Int,
        state: String
    ): Map<String, Any?> = mapOf(
        "scope" to scope,
        "idle" to idle,
        "inUse" to inUse,
        "resetting" to resetting,
        "state" to state
    )
}

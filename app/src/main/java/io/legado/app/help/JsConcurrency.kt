package io.legado.app.help

import io.legado.app.help.http.SingleFlightExecutor
import kotlinx.coroutines.sync.Mutex
import org.mozilla.javascript.Context
import org.mozilla.javascript.Function
import java.util.concurrent.ConcurrentHashMap

/**
 * N-03：书源 JS 并发原语运行时（`java.singleFlight` / `java.lock` / `java.tick` 共享状态）。
 *
 * 设计约束：
 * - `lock` 由调用方设置最大等待，超时抛可读异常，禁止无限阻塞 Rhino 线程；
 * - `singleFlight` 复用 [SingleFlightExecutor]，异常广播给所有等待者（由执行器保证）；
 * - 全局跨源共享一张互斥表与节流时间表，按 key 隔离。
 */
internal object JsConcurrency {

    val singleFlight = SingleFlightExecutor<String, Box>()

    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val tickTimes = ConcurrentHashMap<String, Long>()

    fun mutexFor(key: String): Mutex = mutexes.getOrPut(key) { Mutex() }

    fun tick(key: String, intervalMs: Long, now: Long = System.currentTimeMillis()): Boolean =
        JsThrottle.allow(tickTimes, key, intervalMs, now)

    /** 在当前 Rhino 上下文调用 JS 回调（复用 JSAdapter 的父作用域调用范式）。 */
    fun invokeJs(fn: Function, vararg args: Any?): Any? {
        val cx = Context.getCurrentContext()
        return fn.call(cx, fn.parentScope, fn.parentScope, arrayOf(*args))
    }
}

/** 允许 JS 回调返回 null（[SingleFlightExecutor] 的值类型必须非空）。 */
internal class Box(val value: Any?)

/** 节流闸门纯逻辑（可 JVM 单测）：距上次放行 ≥ interval 才放行并刷新时间戳。 */
internal object JsThrottle {
    fun allow(
        times: MutableMap<String, Long>,
        key: String,
        intervalMs: Long,
        now: Long,
    ): Boolean {
        val interval = intervalMs.coerceAtLeast(0L)
        val last = times[key]
        if (last == null || now - last >= interval) {
            times[key] = now
            return true
        }
        return false
    }
}

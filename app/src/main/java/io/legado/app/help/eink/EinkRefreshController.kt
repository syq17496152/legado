package io.legado.app.help.eink

import android.os.SystemClock
import android.view.View
import io.legado.app.constant.AppLog

/**
 * CT-12：墨水屏「全刷」触发（厂商 API 反射，缺失即静默降级）。
 *
 * 为什么用反射：E-ink 全刷没有 Android 标准 API，各厂商（Onyx / 海信 / 汉王…）各有一套类与方法；
 * 强行引入厂商 SDK 会污染通用包并可能触发 ClassNotFound。这里按「已知类名 + 单 View 形参」探测，
 * 全部失败返回 false，且**只记一条**日志（避免每次翻页刷日志）。
 *
 * 节流：同一 View 500ms 内只尝试一次（快速翻页/滚动时全刷会造成闪烁与卡顿）。
 */
object EinkRefreshController {

    private const val THROTTLE_MS = 500L

    /** 各厂商常见的全刷入口（类名 → 方法名），按顺序探测，命中即用 */
    private val vendorTargets = listOf(
        "com.onyx.android.sdk.api.device.epd.EpdController" to "repaintEveryThing",
        "com.onyx.android.sdk.api.device.epd.EpdController" to "repaintNow",
        "com.hmct.epd.EpdController" to "startRefresh"
    )

    /** view(identityHashCode) → 最近一次尝试时间 */
    private val lastAttemptAt = HashMap<Int, Long>()

    private var failureLogged = false

    /** 可注入时钟（单测用），默认系统单调时钟 */
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /** 可注入日志出口（单测用），默认 AppLog */
    internal var logger: (String) -> Unit = { AppLog.put(it) }

    /**
     * 请求一次全刷；**同一 View 500ms 内重复调用直接忽略**。
     *
     * @return true=已成功触发厂商全刷；false=无厂商 API / 触发失败 / 被节流
     */
    @Synchronized
    fun requestFullRefresh(view: View?): Boolean {
        if (view == null) return false
        val now = clock()
        val key = System.identityHashCode(view)
        val last = lastAttemptAt[key]
        if (last != null && now - last < THROTTLE_MS) return false
        lastAttemptAt[key] = now

        val ok = runCatching { invokeVendorRefresh(view) }.getOrDefault(false)
        if (!ok && !failureLogged) {
            failureLogged = true
            logger("EinkRefresh: vendor full-refresh API unavailable, skip silently")
        }
        return ok
    }

    /**
     * 依次反射厂商入口；仅当方法存在且形参可接受一个 View 时才调用。
     */
    private fun invokeVendorRefresh(view: View): Boolean {
        for ((className, methodName) in vendorTargets) {
            val ok = kotlin.runCatching {
                val clazz = Class.forName(className)
                val method = clazz.declaredMethods.firstOrNull {
                    it.name == methodName &&
                        java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                        it.parameterTypes.size == 1 &&
                        it.parameterTypes[0].isAssignableFrom(view.javaClass)
                } ?: return@runCatching false
                method.isAccessible = true
                method.invoke(null, view)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    /** 单测复位：清节流表 + 复位「已记日志」标记与注入项 */
    @Synchronized
    internal fun resetForTest() {
        lastAttemptAt.clear()
        failureLogged = false
        clock = { SystemClock.elapsedRealtime() }
        logger = { AppLog.put(it) }
    }

    @Synchronized
    internal fun failureLoggedForTest(): Boolean = failureLogged
}

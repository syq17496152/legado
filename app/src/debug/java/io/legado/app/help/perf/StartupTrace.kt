package io.legado.app.help.perf

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log

/**
 * R20.1 冷启动分阶段打点 —— **debug 变体实现**（`src/release/` 同名空实现，
 * 按变体拆 sourceSet，与 `DebugAppHook` 同一机制）。
 *
 * 输出两类证据：
 * 1. `Trace.beginSection("startup:xxx")`：Perfetto / atrace 可读的分阶段 trace；
 * 2. `logcat -s StartupTrace`：每阶段输出 `sinceStart=<距进程启动毫秒>`，用于量测表。
 *
 * 仅用于度量，不改变任何启动逻辑；release 变体全部为空操作。
 */
object StartupTrace {

    private const val TAG = "StartupTrace"
    private const val PREFIX = "startup:"

    /** 距进程启动的毫秒数（API 24+ 取 `Process.getStartUptimeMillis`；低版本返回 -1）。 */
    fun sinceProcessStartMs(): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
        } else {
            -1L
        }

    /** 里程碑打点：只记录时间戳，不配对结束。 */
    fun mark(name: String) {
        Log.i(TAG, "mark $name sinceStart=${sinceProcessStartMs()}ms")
    }

    /** 分段开始（须与 [end] 配对；Trace 为线程本地栈）。 */
    fun begin(section: String) {
        Trace.beginSection(PREFIX + section)
        Log.i(TAG, "begin $section sinceStart=${sinceProcessStartMs()}ms")
    }

    /** 分段结束。 */
    fun end(section: String) {
        Trace.endSection()
        Log.i(TAG, "end $section sinceStart=${sinceProcessStartMs()}ms")
    }
}

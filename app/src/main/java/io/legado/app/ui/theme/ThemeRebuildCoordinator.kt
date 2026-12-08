package io.legado.app.ui.theme

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.utils.postEvent

/**
 * R-22：主题重建协调器（防抖 + 冷却 + 留痕）。
 *
 * 各调用点（设置页、阅读页样式对话框）不再直接 `postEvent(RECREATE)`，统一走 [request]：
 * - [ThemeRebuildPolicy.DEBOUNCE_MS] 内的连续请求合并为一次；
 * - 两次真正投递之间至少间隔 [ThemeRebuildPolicy.COOLDOWN_MS]，避免连续调色导致页面连闪重建。
 */
object ThemeRebuildCoordinator {

    private val handler by lazy { Handler(Looper.getMainLooper()) }

    private var lastRequestAt = 0L
    private var lastDispatchAt = 0L

    private val dispatchRunnable = Runnable { dispatch() }

    /** 请求一次主题重建（可安全重复调用）。 */
    fun request(reason: String) {
        val now = SystemClock.uptimeMillis()
        lastRequestAt = now
        handler.removeCallbacks(dispatchRunnable)
        // 冷却中不是丢弃，而是把本次请求重排到冷却结束（防饥饿，见 ThemeRebuildPolicy.resolveDelay）
        handler.postDelayed(
            dispatchRunnable,
            ThemeRebuildPolicy.resolveDelay(lastRequestAt, lastDispatchAt, now)
        )
        AppLog.put("主题重建请求已合并：$reason")
    }

    private fun dispatch() {
        val now = SystemClock.uptimeMillis()
        if (!ThemeRebuildPolicy.canDispatch(lastDispatchAt, now)) {
            val delay = ThemeRebuildPolicy.resolveDelay(lastRequestAt, lastDispatchAt, now)
            handler.postDelayed(dispatchRunnable, delay)
            AppLog.put("主题重建命中冷却，已重排 ${delay}ms")
            return
        }
        lastDispatchAt = now
        postEvent(EventBus.RECREATE, "")
    }
}

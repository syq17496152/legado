package io.legado.app.service

import java.util.concurrent.atomic.AtomicBoolean

/**
 * W2-3.2.3（U-P0-6）：自动任务**看门狗**（独立线程超时）。
 *
 * 已知上限（诚实披露）：Rhino 脚本是同步阻塞执行，协程取消/线程中断都无法把它从 JS 里拽出来。
 * 因此看门狗能保证的是：**服务不会把短时 FGS 窗口拖爆**（到点 `stopSelf`），并留一条明确日志；
 * 未完成规则因 `lastRunAt` 未更新，会在下一轮重新到期（从断点继续，见 `AutoTaskCheckpoint`）。
 */
internal class AutoTaskWatchdog private constructor(
    private val thread: Thread,
    private val finished: AtomicBoolean
) {

    /** 取消看门狗（本轮正常结束后调用；幂等）。 */
    fun cancel() {
        finished.set(true)
        thread.interrupt()
    }

    companion object {
        /**
         * 启动看门狗。
         *
         * @param timeoutMs 超时毫秒；到点且未 [cancel] 时回调 [onTimeout]
         */
        fun start(timeoutMs: Long, onTimeout: () -> Unit): AutoTaskWatchdog {
            val finished = AtomicBoolean(false)
            val thread = Thread {
                runCatching { Thread.sleep(timeoutMs) }
                if (!finished.get()) {
                    runCatching { onTimeout() }
                }
            }.apply {
                name = "AutoTaskWatchdog"
                isDaemon = true
            }
            thread.start()
            return AutoTaskWatchdog(thread, finished)
        }
    }
}

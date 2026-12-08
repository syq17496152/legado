package io.legado.app.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

/**
 * T1-32：自动任务单轮并发执行内核。
 *
 * 修复前 `processDueTasks` 用 `enabled.forEach { runTask(task) }`，而 `runTask` 内部是**同步**执行
 * Rhino（`source.evalJS`，见 [AutoTaskService.runTask]）⇒ 名为挂起实为严格串行：一条慢任务
 * （慢网络/死循环）会把后面所有到期任务推到短时 FGS 窗口之外，被系统连服务一起掐断。
 *
 * 收敛点：
 * - 并发上限 [MAX_CONCURRENT] = 2（并发 Rhino 会成倍占用内存，不追求更高吞吐）；
 * - 预算护栏从「规则之间」提升为「**启动前**判定」，即已并发抢占中的任务不受影响，未启动的按预算跳过；
 * - 关键状态用 [AtomicInteger]，避免并发自增丢计数。
 *
 * 简化说明：Rhino 脚本执行本身不可中断（无指令计数级 ContextFactory），
 * 本内核只保证「不因一条慢任务阻塞其余任务启动」；升级路径：引入可中断的 JS 执行器后给单条任务加墙钟超时。
 */
object AutoTaskConcurrency {

    /** 单轮最大并发数。 */
    const val MAX_CONCURRENT = 2

    /**
     * 并发执行本轮到期任务。
     *
     * @param tasks 到期任务（调用方已完成 cron 校验与到期判定）
     * @param budgetMs 单轮预算（毫秒），已启动的任务不受影响
     * @param startAt 本轮开始时间（毫秒）
     * @param clock 当前时间取数（测试注入用）
     * @param onSkipped 因预算被跳过的任务回调（用于留痕日志）
     * @param runner 单任务执行体
     * @return 本轮因预算跳过（未启动）的任务数
     */
    suspend fun <T> runDueTasks(
        tasks: List<T>,
        budgetMs: Long,
        startAt: Long,
        clock: () -> Long = System::currentTimeMillis,
        onSkipped: (T) -> Unit = {},
        runner: suspend (T) -> Unit
    ): Int {
        if (tasks.isEmpty()) return 0
        val skipped = AtomicInteger(0)
        val semaphore = Semaphore(minOf(MAX_CONCURRENT, tasks.size))
        coroutineScope {
            tasks.forEach { task ->
                launch(Dispatchers.Default) {
                    semaphore.withPermit {
                        if (clock() - startAt > budgetMs) {
                            skipped.incrementAndGet()
                            onSkipped(task)
                            return@withPermit
                        }
                        runner(task)
                    }
                }
            }
        }
        return skipped.get()
    }
}

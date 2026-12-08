package io.legado.app.help.memory

import io.legado.app.constant.AppLog
import io.legado.app.help.ForegroundState
import io.legado.app.help.MemoryPressure
import java.util.concurrent.ConcurrentHashMap

/**
 * W3-4.3（R-NS-02）：把 [FairMemoryPolicy] 接到真实运行时状态上的**唯一适配层**。
 *
 * 只做「取状态 → 调纯函数 → 返回结论」，不持有任务、不清理内存；调用方（缓存预取、
 * 书架目录更新）在自己的批次边界查询一次即可，避免把策略散落到各业务里。
 * 状态变化日志只在**动作跳变**时输出一条，避免 1s 轮询造成日志洪水。
 */
object FairMemoryGate {

    private val lastActions = ConcurrentHashMap<String, FairMemoryPolicy.BackoffAction>()

    /** 当前运行时状态下的策略结论（纯计算，无副作用）。 */
    fun plan(): FairMemoryPolicy.Plan {
        return FairMemoryPolicy.plan(
            level = MemoryPressure.currentLevel,
            foreground = ForegroundState.isForeground(),
            smallHeap = MemoryPressure.isSmallHeap,
            maxMemory = MemoryPressure.maxMemory
        )
    }

    /** 是否暂停「可重入的正文预取」（缓存任务每批开始前查）。 */
    fun isPrefetchPaused(plan: FairMemoryPolicy.Plan = plan()): Boolean {
        return plan.action != FairMemoryPolicy.BackoffAction.NONE
    }

    /** 是否暂停全部后台任务（目录更新等每本开始前查）。 */
    fun isAllBackgroundPaused(plan: FairMemoryPolicy.Plan = plan()): Boolean {
        return plan.action == FairMemoryPolicy.BackoffAction.PAUSE_ALL
    }

    /**
     * 动作跳变时输出一条日志（key 用于区分调用方：cache / upToc）。
     * 日志只含动作与档位/前后台，不含书名等业务数据。
     */
    fun logIfChanged(key: String, plan: FairMemoryPolicy.Plan) {
        val last = lastActions.put(key, plan.action)
        if (last == plan.action) return
        kotlin.runCatching {
            AppLog.putDebugWithTag(
                AppLog.TAG_MEMORY_PRESSURE,
                "后台退避[$key]: ${last ?: "init"} → ${plan.action} (${plan.reason}" +
                    ", text=${plan.budget.textBytes / FairMemoryPolicy.MB}MB" +
                    ", image=${plan.budget.imageBytes / FairMemoryPolicy.MB}MB" +
                    ", audio=${plan.budget.audioBytes / FairMemoryPolicy.MB}MB)",
                level = if (plan.action == FairMemoryPolicy.BackoffAction.NONE) {
                    AppLog.Level.INFO
                } else {
                    AppLog.Level.WARN
                }
            )
        }
    }

    /** 测试辅助：清空跳变记录。 */
    internal fun resetForTest() {
        lastActions.clear()
    }
}

package io.legado.app.help.quality

import io.legado.app.model.SourceQualityScorer

/**
 * R30.3 定时体检调度与自动禁用判定（纯函数，无 Android 依赖）。
 *
 * - 周期固定每周一次（[WEEK_MILLIS]），由 AutoTaskService 每轮调用 [isDue] 判定；
 * - 低分自动禁用的**唯一作用面**是 FAILED 状态（存疑/未测/可用一律不动），且分数低于
 *   [LOW_SCORE_THRESHOLD] 才生效（与体检「低分」筛选项同口径）。
 */
object QualityAutoCheckPolicy {

    /** 定时体检周期：7 天（毫秒） */
    const val WEEK_MILLIS = 7L * 24L * 60L * 60L * 1000L

    /** 低分阈值（< 60 才可能被自动禁用） */
    const val LOW_SCORE_THRESHOLD = 60

    /**
     * 已到期时下一次闹钟的重试间隔（毫秒）。
     *
     * 闹钟模式会在执行任务前先排下一次；若把「已到期(<=now)」直接交给 AlarmManager 会按
     * `now+1s` 反复拉起。体检完成会写 lastRunAt，故用 60s 兜底重试即可避免闹钟风暴。
     */
    const val DUE_RETRY_MILLIS = 60_000L

    /** 是否到期执行定时体检：关闭永不跑；从未跑过（lastRunAt<=0）视为到期 */
    fun isDue(enabled: Boolean, lastRunAt: Long, now: Long): Boolean {
        if (!enabled) return false
        if (lastRunAt <= 0L) return true
        return now - lastRunAt >= WEEK_MILLIS
    }

    /** 下一次到期时刻（供自动任务轮询计算；关闭返回 null；已到期返回 now） */
    fun nextDueAt(enabled: Boolean, lastRunAt: Long, now: Long): Long? {
        if (!enabled) return null
        if (lastRunAt <= 0L) return now
        val due = lastRunAt + WEEK_MILLIS
        return if (due <= now) now else due
    }

    /**
     * 下一次闹钟注册时刻：未到期取到期时刻；已到期则推迟 [DUE_RETRY_MILLIS] 再试，
     * 避免执行前预排程造成 `now+1s` 闹钟风暴。关闭返回 null。
     */
    fun nextAlarmAt(enabled: Boolean, lastRunAt: Long, now: Long): Long? {
        val due = nextDueAt(enabled, lastRunAt, now) ?: return null
        return if (due <= now) now + DUE_RETRY_MILLIS else due
    }

    /**
     * 是否应在本次定时体检中自动禁用该源。
     *
     * 硬约束：仅 FAILED 生效（存疑 SUSPECT / 未测 UNTESTED / 可用 USABLE 永不自动禁用）。
     */
    fun shouldAutoDisable(
        autoDisableEnabled: Boolean,
        state: SourceQualityScorer.UserState,
        score: Int
    ): Boolean =
        autoDisableEnabled &&
            state == SourceQualityScorer.UserState.FAILED &&
            score < LOW_SCORE_THRESHOLD
}

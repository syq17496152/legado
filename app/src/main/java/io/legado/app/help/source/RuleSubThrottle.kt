package io.legado.app.help.source

/**
 * T1-15：规则订阅自动更新节流判定（纯函数 ⇒ JVM 可单测）。
 *
 * 原实现 `update + updateInterval * 3600 * 1000L > now`：
 * ①`updateInterval` 默认 0（实体/DB 默认值都是 0）⇒ 条件恒假，每次启动全量下载；
 * ②`updateInterval * 3600` 是 Int 乘法（大间隔会溢出后再转 Long）；
 * ③`update` 在下载**前**写库 ⇒ 下载失败也会被静默节流到下一个周期。
 *
 * 本类只负责 ①②：0 = 仅手动（与编辑页语义一致）；其余按 Long 计算，从未更新（<=0）视为到期。
 */
object RuleSubThrottle {

    /** 历史数据（interval=0）归一化后的默认间隔。 */
    const val DEFAULT_INTERVAL_HOURS = 24

    private const val HOUR_MILLIS = 3_600_000L

    fun isDue(update: Long, updateIntervalHours: Int, now: Long): Boolean {
        // 0/负数 = 仅手动更新（编辑页也是这个口径）
        if (updateIntervalHours <= 0) return false
        // 从未成功更新过 ⇒ 到期
        if (update <= 0L) return true
        val nextDue = update + updateIntervalHours.toLong() * HOUR_MILLIS
        return now >= nextDue
    }
}

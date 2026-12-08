package io.legado.app.help.book

/**
 * E-21：章节切换冷却判定。
 *
 * 修复前三个切章入口（下一章 / 下一章 Await / 上一章）无任何时间门槛：
 * 目录跳转、章末翻页、无障碍操作都可能在同一瞬间并发触发两次加载。
 * 现在 400ms 内的重复切章被吞掉；**朗读推进豁免**（自动连播需要立即推进）。
 */
object ChapterSwitchCooldownPolicy {

    /** 冷却窗口（毫秒）。 */
    const val COOLDOWN_MS = 400L

    /**
     * 是否应当吞掉本次切换。
     *
     * @param lastSwitchAt 上次成功切换的时间戳（0 = 尚未切换过）
     * @param now 当前时间戳
     * @param fromReadAloud 朗读推进（豁免）
     */
    fun isTooSoon(lastSwitchAt: Long, now: Long, fromReadAloud: Boolean): Boolean {
        if (fromReadAloud) return false
        if (lastSwitchAt <= 0L) return false
        return now - lastSwitchAt < COOLDOWN_MS
    }
}

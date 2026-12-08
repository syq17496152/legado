package io.legado.app.help.reader

import kotlin.math.abs

/**
 * R-02：仿真翻页松手判定（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 背景：改造前只有「位移方向」一个判据（`isCancel` = 手指是否往回拉）——
 * 快速轻扫（位移不足但速度很大）不会翻页，松手全靠卷曲位置，观感"粘手"。
 *
 * 本策略把判据升级为「位移 + 速度」组合（卡片 5 要素中的判定层）：
 * 1. 同向快速轻扫 ⇒ **接住并完成**（哪怕位移很小）；
 * 2. 反向快速甩回 或 最后一段反向拖动 ⇒ **回弹**；
 * 3. 位移达到 [COMMIT_PROGRESS] ⇒ 完成；
 * 4. 其余 ⇒ 回弹。
 *
 * 注：卷曲/阴影/折角等视觉变形由 `SimulationPageDelegate` 负责，本类只决定"翻 / 不翻"。
 */
object PageTurnGesturePolicy {

    /** 位移阈值：拖过 40% 即完成翻页（卡片口径） */
    const val COMMIT_PROGRESS = 0.4f

    /** 速度阈值（px/s）：快速轻扫的最小横向速度 */
    const val FLING_VELOCITY = 900f

    /** 判定原因（供日志/调试，不参与业务） */
    object Reason {
        const val FLING_FORWARD = "fling_forward"
        const val FLING_BACK = "fling_back"
        const val REVERSED = "reversed"
        const val PROGRESS = "progress"
        const val BELOW_THRESHOLD = "below_threshold"
    }

    data class Decision(val complete: Boolean, val reason: String)

    /**
     * 松手判定。
     *
     * @param progress 已拖动比例（0..1；越界夹紧）
     * @param velocityX 松手时横向速度（px/s，**向右为正**，与 `VelocityTracker.xVelocity` 同号）
     * @param forward true = 向后翻（NEXT，手指向左滑）；false = 向前翻（PREV）
     * @param reversed 最后一段移动是否与翻页方向相反（改造前的 `isCancel` 口径）
     */
    fun decide(
        progress: Float,
        velocityX: Float,
        forward: Boolean,
        reversed: Boolean
    ): Decision {
        val safeProgress = if (progress.isNaN()) 0f else progress.coerceIn(0f, 1f)
        val speed = if (velocityX.isNaN()) 0f else velocityX
        // 同向速度：NEXT 向左滑 ⇒ velocityX 为负
        val sameDirectionSpeed = if (forward) -speed else speed
        if (sameDirectionSpeed >= FLING_VELOCITY) {
            return Decision(true, Reason.FLING_FORWARD)
        }
        if (-sameDirectionSpeed >= FLING_VELOCITY) {
            return Decision(false, Reason.FLING_BACK)
        }
        if (reversed) {
            return Decision(false, Reason.REVERSED)
        }
        if (safeProgress >= COMMIT_PROGRESS) {
            return Decision(true, Reason.PROGRESS)
        }
        return Decision(false, Reason.BELOW_THRESHOLD)
    }

    /**
     * 拖动比例（供接线层复用，避免各处重复除零判断）。
     *
     * @param touchX 当前触点
     * @param startX 起始点
     * @param viewWidth 视图宽度（≤0 时返回 0）
     */
    fun progressOf(touchX: Float, startX: Float, viewWidth: Int): Float {
        if (viewWidth <= 0) return 0f
        return (abs(touchX - startX) / viewWidth).coerceIn(0f, 1f)
    }
}

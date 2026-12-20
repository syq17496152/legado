package io.legado.app.ui.widget.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing

/**
 * 全局动效 token（P2 4.3 · 依据 `ui-standards/motion.md`）。
 *
 * 为什么要这一层：改前各弹层/卡片各自写 `tween(180)`/`tween(220)`/`animateFloatAsState` 裸时长，
 * 同一屏里进出速度不一致（用户体感「生硬 / 有的快有的慢」）。本对象把 5 档时长 + 3 条缓动
 * 收敛为单源，并提供 **E-Ink 降级**（0ms 直接跳变，避免墨水屏残影与全刷抖动）。
 *
 * 使用约定：动画时长一律取本对象常量，禁止裸 `tween(数字)`（存量点逐步迁移）。
 */
object AppMotion {

    /** 按压反馈（缩放/水波回落）：最短，保证「跟手」 */
    const val PRESS_MS = 90

    /** 快速（小范围出现/消失：chip、勾选、气泡） */
    const val FAST_MS = 150

    /** 基础（常规进出：卡片、行展开） */
    const val BASE_MS = 220

    /** 强调（弹层进出、页面切换） */
    const val EMPHASIZED_MS = 320

    /** 缓慢（大面板/共享元素转场） */
    const val SLOW_MS = 420

    /** 页面进入（二期 R3）：淡入 + 内容轻微上移，与新页呼吸一致。 */
    const val PAGE_ENTER_MS = 180

    /** 页面退出（二期 R3）：淡出，比进入快，避免"拖尾"。 */
    const val PAGE_EXIT_MS = 120

    /** 页面进入时内容上移距离（dp）。 */
    const val PAGE_ENTER_OFFSET_DP = 6

    /** 标准缓动：进快出慢（M3 emphasized 近似），用于弹层/页面 */
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 减速缓动：从静止加速后匀速收尾，用于「出现」 */
    val Decelerate: Easing = FastOutSlowInEasing

    /** 加速缓动：用于「消失」 */
    val Accelerate: Easing = FastOutLinearInEasing

    /** 线性缓动（进度类） */
    val Linear: Easing = LinearOutSlowInEasing

    /**
     * 时长解析（E-Ink 降级 + 4.24 减弱视觉效果）。
     *
     * @param baseMs token 时长（取本对象常量）
     * @param animationsEnabled `LocalEinkVisual.current.animationsEnabled`；E-Ink 为 false
     * @return 以下任一成立时恒为 0（瞬时切换）：E-Ink / 关闭动画 / 用户开启「减弱视觉效果」
     */
    fun ms(baseMs: Int, animationsEnabled: Boolean = true): Int = AppMotionSpec.duration(
        baseMs = baseMs,
        animationsEnabled = animationsEnabled,
        // runCatching 守卫：JVM 单测里 AppConfig 可能未初始化（appCtx 未 bootstrap），
        // 此时按「未开启」处理即可，不能让一个无障碍开关把纯逻辑单测拖崩。
        reduceVisualEffects = runCatching { io.legado.app.help.config.AppConfig.reduceVisualEffects }
            .getOrDefault(false)
    )
}

/** 动效判定的纯函数（JVM 可断言，不触碰 Android/AppConfig）。 */
object AppMotionSpec {

    /** 返回实际动画时长：任一降级条件成立即为 0（瞬时）。 */
    fun duration(baseMs: Int, animationsEnabled: Boolean, reduceVisualEffects: Boolean): Int {
        if (baseMs <= 0) return 0
        if (!animationsEnabled || reduceVisualEffects) return 0
        return baseMs
    }
}

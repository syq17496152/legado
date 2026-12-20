package io.legado.app.ui.widget.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.legado.app.ui.widget.components.AppMotion

/**
 * T3 · 列表 stagger 进场（`ui-standards/motion.md`）。
 *
 * 为什么需要「递进」而不是「整块淡入」：整块淡入会让一屏 N 个卡片同时出现，用户无法感知先后，
 * 观感发"平"；按 60ms 递进则形成"从左上铺开"的方向感。上限 420ms（7 项）——再多用户会等，
 * 后面的项直接跟随最后一批进场。
 *
 * 「减弱视觉效果」/E-Ink：`AppMotion.ms` 统一归零（时长与延迟同时归零），视觉退化为直接呈现。
 */
object AppStaggerSpec {

    /** 相邻两项的进场间隔。 */
    const val STEP_MS = 60

    /** 递进总时长上限（超过则后续项与最后一批同时进场）。 */
    const val MAX_TOTAL_MS = 420

    /** 进场位移（dp）：从下方 12dp 上浮到原位。 */
    const val OFFSET_DP = 12

    /** 第 [index] 项的进场延迟（ms）。 */
    fun delayMs(index: Int): Int = (index.coerceAtLeast(0) * STEP_MS).coerceAtMost(MAX_TOTAL_MS)

    /** 位移比例：进度 0 → 1 时位移 12dp → 0。 */
    fun offsetDp(progress: Float): Float = OFFSET_DP * (1f - progress.coerceIn(0f, 1f))
}

/**
 * 列表项进场修饰符：淡入 + 上浮，按 [index] 递进。
 *
 * 只应在**首次组合**时播放（Lazy 列表复用 item 时 `remember` 会保留状态，不会重复播）。
 */
@Composable
fun Modifier.appStaggerEnter(index: Int): Modifier {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val progress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(
            durationMillis = AppMotion.ms(AppMotion.BASE_MS),
            delayMillis = AppMotion.ms(AppStaggerSpec.delayMs(index)),
            easing = AppMotion.Standard
        ),
        label = "staggerEnter"
    )
    val offsetDp = AppStaggerSpec.offsetDp(progress)
    return this
        .offset(y = offsetDp.dp)
        .graphicsLayer { alpha = progress }
}

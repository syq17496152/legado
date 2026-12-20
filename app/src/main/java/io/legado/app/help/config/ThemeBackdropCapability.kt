package io.legado.app.help.config

/**
 * R27.4 主题包底材能力判定（纯函数，供导入/应用提示与测试共用）。
 *
 * 降级顺序与 R5.2 一致：无底材 → 减弱视觉效果 → 墨水屏 → API<31。
 * 依赖底材模糊的主题包在降级态下"看起来没生效"，需给用户明确提示，避免误以为导入失败。
 */
enum class BackdropFallbackReason {
    /** 能力可用，底材可正常展示。 */
    NONE,

    /** 主题包本身没有背景底图，不涉及底材降级。 */
    NO_BACKDROP,

    /** 用户开启「减弱视觉效果」。 */
    REDUCE_VISUAL_EFFECTS,

    /** 墨水屏模式：不显示底材。 */
    E_INK,

    /** 系统低于 Android 12（API 31），无 RenderEffect 模糊。 */
    API_TOO_LOW,
}

object ThemeBackdropCapability {

    /** Android 12 / API 31：`RenderEffect` 与系统跨窗口模糊首次可用。 */
    const val MIN_SDK_FOR_BACKDROP_BLUR = 31

    fun resolve(
        sdkInt: Int,
        reduceVisualEffects: Boolean,
        eInkMode: Boolean,
        hasBackdrop: Boolean,
    ): BackdropFallbackReason = when {
        !hasBackdrop -> BackdropFallbackReason.NO_BACKDROP
        reduceVisualEffects -> BackdropFallbackReason.REDUCE_VISUAL_EFFECTS
        eInkMode -> BackdropFallbackReason.E_INK
        sdkInt < MIN_SDK_FOR_BACKDROP_BLUR -> BackdropFallbackReason.API_TOO_LOW
        else -> BackdropFallbackReason.NONE
    }

    /** 是否应给用户展示「底材已降级」提示（仅真降级，不含无底材包）。 */
    fun shouldShowDegradeHint(reason: BackdropFallbackReason): Boolean =
        reason != BackdropFallbackReason.NONE && reason != BackdropFallbackReason.NO_BACKDROP
}

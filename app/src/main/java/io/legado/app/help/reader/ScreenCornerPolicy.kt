package io.legado.app.help.reader

import android.os.Build

/** 四角圆角半径（px）。任一 > 0 视为"屏幕有圆角"。 */
data class ScreenCornerRadii(
    val topLeft: Float = 0f,
    val topRight: Float = 0f,
    val bottomLeft: Float = 0f,
    val bottomRight: Float = 0f
) {
    val hasAny: Boolean
        get() = topLeft > 0f || topRight > 0f || bottomLeft > 0f || bottomRight > 0f

    val maxRadius: Float
        get() = maxOf(topLeft, topRight, bottomLeft, bottomRight)
}

/**
 * NF-06 纯函数内核：阅读页是否按屏幕圆角裁切（AD-22「优先系统能力，取不到就不做」）。
 *
 * 四道闸门缺一不可：
 * ① 用户开关开启；
 * ② API ≥ 31（`WindowInsets.getRoundedCorner` 的可用起点，低版本无可靠圆角来源）；
 * ③ 系统确实返回了圆角（直角屏/模拟器返回 null 或 0 ⇒ 保持现状，不做任何裁切）；
 * ④ 非平板（smallestWidth ≥ 600dp）且非分屏/自由窗口 —— 大屏与多窗口下四角不在屏幕边缘，
 *    裁切会切到正文内容。
 */
object ScreenCornerPolicy {

    const val MIN_API = Build.VERSION_CODES.S

    const val TABLET_MIN_SMALLEST_WIDTH_DP = 600

    fun shouldApply(
        enabled: Boolean,
        apiLevel: Int,
        radii: ScreenCornerRadii?,
        smallestScreenWidthDp: Int,
        isMultiWindow: Boolean
    ): Boolean {
        if (!enabled) return false
        if (apiLevel < MIN_API) return false
        if (radii == null || !radii.hasAny) return false
        if (isMultiWindow) return false
        if (smallestScreenWidthDp >= TABLET_MIN_SMALLEST_WIDTH_DP) return false
        return true
    }
}

package io.legado.app.utils

import android.view.View
import androidx.core.view.WindowInsetsCompat
import io.legado.app.R

val WindowInsetsCompat.navigationBarHeight
    get() = (getInsets(WindowInsetsCompat.Type.systemBars()).bottom - imeHeight).coerceAtLeast(0)

val WindowInsetsCompat.imeHeight
    get() = getInsets(WindowInsetsCompat.Type.ime()).bottom

/**
 * 按边消费「系统栏 + 刘海」insets（Android 15+ 强制 edge-to-edge 的通用避让）。
 *
 * 与既有 [applyStatusBarPadding] / [applyNavigationBarPadding] 的区别：
 * 1. 同时取 [WindowInsetsCompat.Type.systemBars] 与 [WindowInsetsCompat.Type.displayCutout]
 *    ——横屏时刘海在左右，仅取 statusBars 会漏；
 * 2. 一次控制上/下/左右三组边；
 * 3. [includeIme] 为 true 时底部取 IME 与导航栏的较大值，避免键盘遮挡输入框。
 *
 * 幂等：首次调用把 View 当前 padding 记为基线（存 [R.id.tag_safe_inset_initial]），
 * 后续重复调用始终基于同一基线重算，不会叠加。
 * 低版本（decor 已 fit 系统栏）inset 为 0，等价 no-op。
 */
fun View.applySafeInsetPadding(
    top: Boolean = true,
    bottom: Boolean = true,
    horizontal: Boolean = true,
    includeIme: Boolean = false,
    withInitialPadding: Boolean = true
) {
    val baseline: IntArray = (getTag(R.id.tag_safe_inset_initial) as? IntArray) ?: intArrayOf(
        if (withInitialPadding) paddingLeft else 0,
        if (withInitialPadding) paddingTop else 0,
        if (withInitialPadding) paddingRight else 0,
        if (withInitialPadding) paddingBottom else 0
    ).also { setTag(R.id.tag_safe_inset_initial, it) }
    setOnApplyWindowInsetsListenerCompat { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val imeBottom = if (includeIme) {
            insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        } else {
            0
        }
        val p = resolveSafePadding(
            initial = baseline,
            insetLeft = bars.left,
            insetTop = bars.top,
            insetRight = bars.right,
            insetBottom = bars.bottom,
            imeBottom = imeBottom,
            applyTop = top,
            applyBottom = bottom,
            applyHorizontal = horizontal
        )
        v.setPadding(p[0], p[1], p[2], p[3])
        insets
    }
}

/**
 * 纯计算：把 inset 合并到基线 padding，返回 [left, top, right, bottom]。
 * 不依赖 Android 类型，JVM 单测可直接覆盖边界。
 */
internal fun resolveSafePadding(
    initial: IntArray,
    insetLeft: Int,
    insetTop: Int,
    insetRight: Int,
    insetBottom: Int,
    imeBottom: Int,
    applyTop: Boolean,
    applyBottom: Boolean,
    applyHorizontal: Boolean
): IntArray {
    val bottomInset = maxOf(insetBottom, imeBottom)
    return intArrayOf(
        initial[0] + if (applyHorizontal) insetLeft else 0,
        initial[1] + if (applyTop) insetTop else 0,
        initial[2] + if (applyHorizontal) insetRight else 0,
        initial[3] + if (applyBottom) bottomInset else 0
    )
}

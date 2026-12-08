package io.legado.app.help.reader

import android.app.Activity
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowInsets

/**
 * NF-06 接线：把屏幕圆角应用到阅读页根 View（`decorView`）的轮廓上。
 *
 * 为什么裁 `decorView` 而不是正文 View：开合动画期外露的是窗口整块背景，
 * 裁正文会导致内容被切；裁窗口装饰层既覆盖四角又不动排版。
 *
 * 兼容策略：
 * - API < 31 / 系统不报圆角 / 平板 / 多窗口 ⇒ [ScreenCornerPolicy.shouldApply] 返回 false，**不做任何修改**
 * - 轮廓用 `Outline.setRoundRect`（四角半径取最大值）而非 Path：多数设备四角等径，
 *   且避免 `setConvexPath` 在部分 ROM 上抛异常的兼容风险
 */
object ScreenCornerApplier {

    fun applyIfPossible(activity: Activity, enabled: Boolean) {
        if (Build.VERSION.SDK_INT < ScreenCornerPolicy.MIN_API) return
        val decor = activity.window?.decorView ?: return
        if (!decor.isAttachedToWindow) return
        val radii = readRadii(decor)
        val config = activity.resources.configuration
        val shouldApply = ScreenCornerPolicy.shouldApply(
            enabled = enabled,
            apiLevel = Build.VERSION.SDK_INT,
            radii = radii,
            smallestScreenWidthDp = config.smallestScreenWidthDp,
            isMultiWindow = activity.isInMultiWindowMode
        )
        if (!shouldApply || radii == null) return
        val radius = radii.maxRadius
        decor.clipToOutline = true
        decor.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        decor.invalidateOutline()
    }

    /** 读取四角圆角；系统未提供任何一角时返回 null。 */
    private fun readRadii(decor: View): ScreenCornerRadii? {
        val insets: WindowInsets = decor.rootWindowInsets ?: return null
        fun radiusOf(position: Int): Float =
            insets.getRoundedCorner(position)?.radius?.toFloat() ?: 0f
        val radii = ScreenCornerRadii(
            topLeft = radiusOf(RoundedCorner.POSITION_TOP_LEFT),
            topRight = radiusOf(RoundedCorner.POSITION_TOP_RIGHT),
            bottomLeft = radiusOf(RoundedCorner.POSITION_BOTTOM_LEFT),
            bottomRight = radiusOf(RoundedCorner.POSITION_BOTTOM_RIGHT)
        )
        return radii.takeIf { it.hasAny }
    }
}

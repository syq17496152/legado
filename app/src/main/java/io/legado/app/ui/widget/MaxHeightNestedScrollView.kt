package io.legado.app.ui.widget

import android.content.Context
import android.util.AttributeSet
import androidx.core.widget.NestedScrollView

/**
 * 限高 NestedScrollView（2026-11-26 传统播放页信息头）。
 *
 * 竞品式信息头：高度上限由外部（[io.legado.app.ui.video.VideoPlayerActivity] 按可用高 45%
 * 与「至少留一行选集」计算）设定；内容超过上限时头部自身滚动，从而保证下方 weight=1 的
 * 选集网格永远拿得到空间。
 *
 * 未设置 [maxHeight] 时行为与原生 NestedScrollView 完全一致（仅供本页使用，不影响其他页面）。
 */
class MaxHeightNestedScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : NestedScrollView(context, attrs, defStyleAttr) {

    var maxHeight: Int = Int.MAX_VALUE
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (maxHeight == Int.MAX_VALUE) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        // 取父约束与自身限高的较小值，并以 AT_MOST 让内容按需收缩（wrap_content 语义）
        val size = capMeasuredHeight(MeasureSpec.getSize(heightMeasureSpec), maxHeight)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST))
    }
}

/**
 * 限高测量口径（纯函数，JVM 可直接断言）：
 * 未设限高（[Int.MAX_VALUE]）时原样返回父约束；否则取两者较小值。
 */
internal fun capMeasuredHeight(measureSize: Int, maxHeight: Int): Int {
    if (maxHeight == Int.MAX_VALUE) return measureSize
    if (maxHeight <= 0) return 0
    return minOf(measureSize, maxHeight)
}

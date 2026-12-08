package io.legado.app.help

/**
 * R1a：背景填充 run 的合并判定（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 背景：背景填充必须"合并连续同填充色 + 同形状的列后一次绘制"——逐列绘制会把一个胶囊
 * 切成 N 个小胶囊（端部圆角每列都出现）。该判等原先内联在
 * `TextLine.drawHighlightFillRuns`（Android 绘制层，JVM 测不到）→ 抽到此处以便单测锁定。
 *
 * 判等字段：`fill`（含 alpha 的颜色）、`resolvedFillShape`（形状）与 R-03 背景图配置。
 * 其余通道（字色 / 下划线 / 阴影 / 字体…）**不影响**填充合并。
 */
object HighlightFillRuns {

    /**
     * 相邻两列的样式是否属于同一填充 run。
     *
     * R-03 起：**纯背景图**（fill=0 但 bgImage 非空）同样需要合并
     * （逐列绘制会重复解码/重复点九切片，且外扩会让每列各自长出边框）。
     *
     * @return 同色同形状同背景图 → true；否则 false
     */
    fun sameFillRun(a: HighlightStyle?, b: HighlightStyle?): Boolean {
        if (a == null || b == null) return false
        val aHasFill = a.fill != 0
        val bHasFill = b.fill != 0
        if (aHasFill != bHasFill) return false
        if (aHasFill && a.fill != b.fill) return false
        if (!aHasFill && !bHasFill && !a.hasBgImage && !b.hasBgImage) return false
        if (a.resolvedFillShape != b.resolvedFillShape) return false
        return sameBgImage(a, b)
    }

    /** 背景图配置是否一致（未配置图视为一致；配置了则 fit/缩放/外扩/边角保护都要一致） */
    fun sameBgImage(a: HighlightStyle?, b: HighlightStyle?): Boolean {
        if (a == null || b == null) return false
        if (a.bgImage != b.bgImage) return false
        if (!a.hasBgImage) return true
        return a.resolvedBgImageFit == b.resolvedBgImageFit &&
                a.resolvedBgImageScale == b.resolvedBgImageScale &&
                a.resolvedBgImageExtend == b.resolvedBgImageExtend &&
                a.resolvedBgImageInset == b.resolvedBgImageInset
    }
}
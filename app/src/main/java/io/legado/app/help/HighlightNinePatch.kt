package io.legado.app.help

/**
 * R-03：高亮背景图的几何计算（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 三件事：
 * 1. **点九切片**：源图按边角保护比例切成最多 9 块，角区不拉伸、边单轴、中心双轴；
 * 2. **外扩**：背景图相对文字框向四周外扩（三档），营造贴纸/胶带观感；
 * 3. **邻字让位**：外扩量必须被"与相邻内容的间隙"钳制，禁止盖住邻近文字
 *    （正文是预排版引擎，无法像 RecyclerView 那样重排加 padding，只能在绘制层钳制）。
 *
 * 坐标语义：所有 Rect 为 `[left, right) × [top, bottom)` 的浮点矩形；src 用源图像素，
 * dst 用画布像素（调用方已把画布平移到行内坐标）。
 */
object HighlightNinePatch {

    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val isEmpty: Boolean get() = width <= 0f || height <= 0f
    }

    /** 一块切片：源图区域 → 画布区域 */
    data class Patch(val src: Rect, val dst: Rect)

    /** 三档外扩系数（相对字号）：小/中/大 */
    private val EXTEND_FACTORS = floatArrayOf(0.06f, 0.14f, 0.24f)

    /** 外扩上限系数（相对字号）：再大就会明显压到上下行 */
    private const val MAX_EXTEND_FACTOR = 0.25f

    /**
     * 档位 → 外扩像素（未钳制）。
     *
     * @param level 档位（越界夹到 0..2）
     * @param textSize 当前正文字号（px），外扩随字号等比缩放
     */
    fun extendPx(level: Int, textSize: Float): Float {
        val safeLevel = level.coerceIn(0, EXTEND_FACTORS.lastIndex)
        return (textSize * EXTEND_FACTORS[safeLevel]).coerceIn(0f, textSize * MAX_EXTEND_FACTOR)
    }

    /**
     * 邻字让位钳制：外扩量不超过可用间隙的一半（间隙 0 ⇒ 不水平外扩）。
     *
     * @param extendPx 期望外扩（px）
     * @param gapPx 与外框相邻内容的可用间隙（px；可为负/0）
     */
    fun clampExtend(extendPx: Float, gapPx: Float): Float {
        if (extendPx <= 0f) return 0f
        val half = gapPx / 2f
        if (half <= 0f) return 0f
        return minOf(extendPx, half)
    }

    /**
     * 点九九宫格切片。
     *
     * @param srcW/srcH 源图尺寸（px）
     * @param dst 目标外框（画布坐标）
     * @param inset 边角保护比例（0~0.45，四边同值）
     * @param scale 缩放倍率（影响角区在目标中的实际尺寸）
     * @return 1 块（退化）或 9 块（正常）；按行优先顺序返回
     */
    fun stretchPatches(
        srcW: Float, srcH: Float,
        dst: Rect,
        inset: Float,
        scale: Float = 1f
    ): List<Patch> {
        if (srcW <= 0f || srcH <= 0f || dst.isEmpty) return emptyList()
        val safeInset = inset.coerceIn(0f, HighlightStyle.MAX_BG_INSET)
        // 角区在目标中的尺寸 = 源角区 × scale（保证角区不被拉伸变形）
        val cornerW = srcW * safeInset * scale
        val cornerH = srcH * safeInset * scale
        // 目标放不下两侧角区（或 inset=0）⇒ 单块直接拉伸（等价「拉伸铺满」）
        if (safeInset <= 0f || dst.width < cornerW * 2f || dst.height < cornerH * 2f) {
            return listOf(Patch(Rect(0f, 0f, srcW, srcH), dst))
        }
        val srcXs = floatArrayOf(0f, srcW * safeInset, srcW - srcW * safeInset, srcW)
        val srcYs = floatArrayOf(0f, srcH * safeInset, srcH - srcH * safeInset, srcH)
        val dstXs = floatArrayOf(dst.left, dst.left + cornerW, dst.right - cornerW, dst.right)
        val dstYs = floatArrayOf(dst.top, dst.top + cornerH, dst.bottom - cornerH, dst.bottom)
        val patches = ArrayList<Patch>(9)
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val src = Rect(srcXs[col], srcYs[row], srcXs[col + 1], srcYs[row + 1])
                val dstRect = Rect(dstXs[col], dstYs[row], dstXs[col + 1], dstYs[row + 1])
                // 边角保护比例可能让某个分片宽/高为 0（inset 恰好 0 已在上面拦掉）⇒ 跳过
                if (src.isEmpty || dstRect.isEmpty) continue
                patches.add(Patch(src, dstRect))
            }
        }
        return patches
    }

    /**
     * 居中裁剪的源图区域（保持源图比例铺满目标，多余部分裁掉）。
     *
     * @return 需要从源图裁出的区域；源图比例与目标一致时返回整图
     */
    fun centerCropSrcRect(srcW: Float, srcH: Float, dstW: Float, dstH: Float): Rect {
        if (srcW <= 0f || srcH <= 0f || dstW <= 0f || dstH <= 0f) return Rect(0f, 0f, srcW, srcH)
        val srcRatio = srcW / srcH
        val dstRatio = dstW / dstH
        return if (srcRatio > dstRatio) {
            // 源更宽 ⇒ 裁左右
            val cropW = srcH * dstRatio
            val dx = (srcW - cropW) / 2f
            Rect(dx, 0f, dx + cropW, srcH)
        } else {
            // 源更高 ⇒ 裁上下
            val cropH = srcW / dstRatio
            val dy = (srcH - cropH) / 2f
            Rect(0f, dy, srcW, dy + cropH)
        }
    }

    /**
     * 完整显示的目标区域（保持源图比例居中，可能留白）。
     *
     * @return 源图应绘制到的目标矩形（始终落在 [dst] 内部）
     */
    fun fitCenterDstRect(srcW: Float, srcH: Float, dst: Rect): Rect {
        if (srcW <= 0f || srcH <= 0f || dst.isEmpty) return dst
        val scale = minOf(dst.width / srcW, dst.height / srcH)
        val w = srcW * scale
        val h = srcH * scale
        val left = dst.left + (dst.width - w) / 2f
        val top = dst.top + (dst.height - h) / 2f
        return Rect(left, top, left + w, top + h)
    }

    /**
     * 外扩后的绘制外框（居中向四周扩张 [extend]）。
     *
     * 注意：水平/垂直外扩通常不同（垂直有行距可用，水平会压邻字），由调用方分别传入。
     */
    fun expand(
        rect: Rect,
        extendX: Float,
        extendY: Float
    ): Rect = Rect(
        rect.left - extendX,
        rect.top - extendY,
        rect.right + extendX,
        rect.bottom + extendY
    )

    /**
     * 背景图解码采样率（最长边压到 [maxEdge] 以内的最小 2 的幂）。
     *
     * 放在纯函数对象中以便 JVM 单测（缓存对象会持 Android Bitmap/LruCache，测不了）。
     */
    fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
        if (width <= 0 || height <= 0 || maxEdge <= 0) return 1
        var sample = 1
        var edge = maxOf(width, height)
        while (edge / 2 >= maxEdge) {
            edge /= 2
            sample *= 2
        }
        return sample
    }
}

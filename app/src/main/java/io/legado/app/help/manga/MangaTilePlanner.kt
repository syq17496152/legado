package io.legado.app.help.manga

/**
 * T1-36：漫画长图切条规划（纯函数，JVM 可测）。
 *
 * 背景：条漫单页常为 1080×9600+ 的长图，整幅解码 ≈ 41MB；RecyclerView 预取 3~4 张即 120MB+
 * ⇒ 低端机 OOM；同时整图解码高度被上限压缩 ⇒ 视觉糊化。
 *
 * 策略：把一页长图切成若干「解码后不超过 [DEFAULT_MAX_TILE_BYTES]」的竖条，每条独立解码、
 * 离屏回收；滚动长度（所有条解码高度之和）与整图一致，页码仍按「页」计（[io.legado.app.ui.book.manga.entities.MangaPage.index] 不变）。
 *
 * 切条规则：
 * - 高度不足 [MIN_SPLIT_SCREEN_MULTIPLIER] 屏 ⇒ 不切（普通页零变化）
 * - 单条解码高 ≤ min(字节预算, [MAX_TILE_SCREEN_MULTIPLIER] 屏)（预算按「解码宽 × 4B/px」折算）
 * - 条数 = ceil(imgH / 单条高)，再等量回推步长 ⇒ 各条等高且**首尾相接、无重叠**
 *
 * 为什么不用重叠：本方案是「多条视图上下堆叠」，重叠会在接缝处重复像素（可见重影）；
 * 而 `BitmapRegionDecoder` 按精确矩形解码本身不产生接缝伪影，故 overlap = 0。
 */
object MangaTilePlanner {

    /** 单条解码内存预算（ARGB_8888，4 字节/像素） */
    const val DEFAULT_MAX_TILE_BYTES = 4 * 1024 * 1024

    /** 低于「3 屏高」不切（普通页面保持整图路径） */
    const val MIN_SPLIT_SCREEN_MULTIPLIER = 3

    /** 单条高度上限（2 屏高，避免条数过少导致单条内存超标或过多导致解码频繁） */
    const val MAX_TILE_SCREEN_MULTIPLIER = 2

    data class TileRegion(
        /** 源图像素坐标：本条顶部 */
        val top: Int,
        /** 源图像素高度（>0） */
        val height: Int,
    )

    /** 是否需要切条（高 > 3 屏） */
    fun shouldSplit(imgHeight: Int, screenHeight: Int): Boolean {
        if (imgHeight <= 0 || screenHeight <= 0) return false
        return imgHeight > screenHeight * MIN_SPLIT_SCREEN_MULTIPLIER
    }

    /**
     * 规划切条区域。
     *
     * @param imgWidth 源图宽（px）
     * @param imgHeight 源图高（px）
     * @param screenWidth 解码目标宽（px，通常为屏宽）
     * @param screenHeight 屏高（px）
     * @param maxTileBytes 单条解码预算（默认 4MB）
     * @param forceSplit 为 true 时忽略「绝对高 > 3 屏」判定（供图片画布对「折算高 > 上限」的窄高图强制分片，
     *                   避免被 clamp 截断后压扁）；默认 false ⇒ 书源漫画行为零变化
     * @return 至少 1 条；不可切/参数非法时返回「整图单条」
     */
    fun plan(
        imgWidth: Int,
        imgHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        maxTileBytes: Int = DEFAULT_MAX_TILE_BYTES,
        forceSplit: Boolean = false,
    ): List<TileRegion> {
        val single = listOf(TileRegion(0, imgHeight.coerceAtLeast(0)))
        if (imgWidth <= 0 || imgHeight <= 0 || screenHeight <= 0) return single
        if (!forceSplit && !shouldSplit(imgHeight, screenHeight)) return single

        // 解码宽按屏宽（窄图不放大 ⇒ 实际按源宽），逐字节预算折算单条高
        val decodeWidth = if (screenWidth > 0) minOf(screenWidth, imgWidth) else imgWidth
        val bytesPerRow = decodeWidth.toLong() * 4L
        val byteBudgetHeight = if (maxTileBytes > 0) {
            (maxTileBytes / bytesPerRow).toInt()
        } else {
            imgHeight
        }
        var tileHeight = minOf(byteBudgetHeight, screenHeight * MAX_TILE_SCREEN_MULTIPLIER)
        // 预算极小（超宽图）时至少保证 1px，避免除零
        if (tileHeight < 1) tileHeight = 1
        if (tileHeight >= imgHeight) return single

        val count = (imgHeight + tileHeight - 1) / tileHeight
        // 等量回推：各条等高（最后一条可能略短），保证覆盖完整高度
        val step = (imgHeight + count - 1) / count
        return (0 until count).map { index ->
            val top = index * step
            TileRegion(top = top, height = minOf(step, imgHeight - top))
        }
    }

    /** 解码后该条的显示高度（按解码宽与源宽等比缩放，至少 1px） */
    fun displayHeight(region: TileRegion, imgWidth: Int, screenWidth: Int): Int {
        if (region.height <= 0 || imgWidth <= 0 || screenWidth <= 0) return region.height
        val targetWidth = minOf(screenWidth, imgWidth)
        return (region.height.toLong() * targetWidth / imgWidth).toInt().coerceAtLeast(1)
    }
}

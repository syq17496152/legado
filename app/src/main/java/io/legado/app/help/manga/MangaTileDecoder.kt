package io.legado.app.help.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect

/**
 * T1-36：漫画长图分条解码器。
 *
 * 只解码指定竖条区域（`BitmapRegionDecoder.decodeRegion`）+ 2 的幂次采样，
 * 输出宽 ≤ 目标宽 ⇒ 单条内存不超过 [MangaTilePlanner.DEFAULT_MAX_TILE_BYTES] 的规划预算。
 *
 * 不支持区域解码的格式（如动图 WEBP / SVG）返回 null，调用方回退整图路径。
 */
object MangaTileDecoder {

    /** 采样率：最小的 2 的幂，使解码宽不超过目标宽（避免放大模糊，同时受内存预算约束） */
    fun sampleSizeFor(srcWidth: Int, targetWidth: Int): Int {
        if (srcWidth <= 0 || targetWidth <= 0) return 1
        var sample = 1
        while (srcWidth / sample > targetWidth) {
            sample *= 2
        }
        return sample
    }

    /**
     * 解码一条竖条。
     *
     * @param filePath 本地图片文件（Glide 磁盘缓存落地文件）
     * @param region 规划出的条区域（源图像素坐标）
     * @param targetWidth 解码目标宽（通常屏宽）
     * @return 解码成功返回 Bitmap；文件损坏/格式不支持/区域非法返回 null
     */
    @Suppress("DEPRECATION")
    fun decode(filePath: String, region: MangaTilePlanner.TileRegion, targetWidth: Int): Bitmap? {
        if (filePath.isBlank() || region.height <= 0) return null
        var decoder: BitmapRegionDecoder? = null
        return try {
            decoder = BitmapRegionDecoder.newInstance(filePath, false) ?: return null
            val srcWidth = decoder.width
            val srcHeight = decoder.height
            if (srcWidth <= 0 || srcHeight <= 0) return null
            val top = region.top.coerceIn(0, srcHeight - 1)
            val bottom = (region.top + region.height).coerceIn(top + 1, srcHeight)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(srcWidth, targetWidth)
            }
            decoder.decodeRegion(Rect(0, top, srcWidth, bottom), options)
        } catch (e: Exception) {
            null
        } finally {
            kotlin.runCatching { decoder?.recycle() }
        }
    }
}

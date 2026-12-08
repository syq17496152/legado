package io.legado.app.utils

import kotlin.math.max

/**
 * CT-18：统一图片解码采样上限（纯函数）。
 *
 * 目标：大图按 2 的幂次降采样，避免整图解码 OOM；与业务无关，只算 `inSampleSize`。
 */
object ImageDecodeBounds {

    /**
     * 计算 `BitmapFactory.Options.inSampleSize`（2 的幂，>=1）。
     *
     * @param srcWidth/srcHeight 原图尺寸（<=0 视为未知 ⇒ 返回 1，由系统自行处理）
     * @param reqWidth/reqHeight 期望显示尺寸（<=0 表示该维不限制）
     */
    fun inSampleSize(srcWidth: Int, srcHeight: Int, reqWidth: Int, reqHeight: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0) return 1
        if (reqWidth <= 0 && reqHeight <= 0) return 1
        var sample = 1
        while (true) {
            val next = sample * 2
            // 2026-12-02 修正：`<= 0` 的维表示「不限制」，原实现把它替换为原图尺寸，
            // 导致该维永远无法通过 `>=` 判定 ⇒ 单维受限时完全不降采样（大图仍整图解码）。
            val widthFits = reqWidth <= 0 || srcWidth / next >= reqWidth
            val heightFits = reqHeight <= 0 || srcHeight / next >= reqHeight
            if (!widthFits || !heightFits) break
            sample = next
        }
        return max(sample, 1)
    }

    /** 按像素上限降采样（用于只有总像素预算的场景） */
    fun inSampleSizeForMaxPixels(srcWidth: Int, srcHeight: Int, maxPixels: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxPixels <= 0) return 1
        var sample = 1
        while ((srcWidth.toLong() * srcHeight) / (sample.toLong() * sample) > maxPixels) {
            sample *= 2
        }
        return max(sample, 1)
    }
}

package io.legado.app.ui.image

import android.graphics.BitmapFactory
import android.graphics.PointF
import androidx.core.net.toUri
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import io.legado.app.constant.AppLog
import java.io.File

/**
 * 图片金字塔加载器（Phase 3.2 AD-06）
 *
 * 设计目标：
 * - 长图防 OOM：SSIV + BitmapRegionDecoder 按需解码可视区域瓦片，内存占用与图片尺寸无关
 * - 普通图保持 PhotoView（缩放/旋转能力不变）
 * - 适配性最大尺寸展示（Phase 3.3）：不变形不裁剪，极端尺寸安全兜底
 *
 * 路由规则（isLongImage）：
 * - 高宽比 > [LONG_ASPECT_RATIO]（3:1 条漫阈值）
 * - 或解码高度 > 屏幕高度 × [LONG_HEIGHT_SCREEN_MULTIPLIER]（2 倍）
 *
 * 数据来源：Glide downloadOnly() 落地磁盘缓存的原始文件（DATA 缓存），
 * SSIV 直接读取缓存文件做区域解码，不经内存 Bitmap 全量解码。
 */
object ImagePyramidLoader {

    /** EXIF 感知的显示尺寸（rss-image-distortion-fix 迭代2）。 */
    data class DisplayBounds(
        val width: Int,
        val height: Int,
        /** EXIF 方向是否为"正常/未定义"（true 才允许走区域分片解码）。 */
        val exifNormal: Boolean
    )

    /**
     * EXIF 方向是否导致宽高互换（旋转 90°/270° 或对应镜像）。
     * 纯函数（JVM 可测）：Orientation 5/6/7/8 需交换宽高才是显示方向的尺寸。
     */
    fun isExifSwapped(orientation: Int): Boolean =
        orientation == 5 || orientation == 6 || orientation == 7 || orientation == 8

    /**
     * EXIF 方向是否为正常/未定义（仅此时 BitmapRegionDecoder 区域解码的方向与显示方向一致）。
     * 纯函数（JVM 可测）。
     */
    fun isExifNormal(orientation: Int): Boolean = orientation == 0 || orientation == 1

    /**
     * 读取文件内容（路径版；API 23 无 File 构造器，用 String 路径构造）。
     */
    @Suppress("DEPRECATION")
    fun readExifOrientation(file: File): Int = kotlin.runCatching {
        android.media.ExifInterface(file.absolutePath).getAttributeInt(
            android.media.ExifInterface.TAG_ORIENTATION,
            android.media.ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)

    /**
     * EXIF 感知的显示尺寸：在 [decodeBounds] 的原始尺寸基础上，按 EXIF 方向交换宽高，
     * 与 Glide 渲染（会应用 EXIF 旋转）后的显示方向一致。
     *
     * 为什么需要：`BitmapFactory` 只读原始像素尺寸，不应用 EXIF；带旋转 EXIF 的图
     * 若用原始尺寸算宽高比，行高会与真实显示比例不符 → fitCenter 下出现上下空白。
     *
     * @return 显示方向尺寸 + 方向是否正常；bounds 解析失败返回 null
     */
    fun decodeDisplayBounds(file: File): DisplayBounds? {
        val raw = decodeBounds(file) ?: return null
        val orientation = readExifOrientation(file)
        val normal = isExifNormal(orientation)
        return if (isExifSwapped(orientation)) {
            DisplayBounds(raw[1], raw[0], normal)
        } else {
            DisplayBounds(raw[0], raw[1], normal)
        }
    }

    /** 长图判定：高宽比阈值（条漫典型 3:1 以上） */
    const val LONG_ASPECT_RATIO = 3f

    /** 长图判定：解码高度超过屏幕高度的倍数 */
    const val LONG_HEIGHT_SCREEN_MULTIPLIER = 2

    /** 普通图 item 高度上限（屏幕高度倍数，超出后 fitCenter 居中显示，不变形不裁剪） */
    const val NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER = 4

    /** 长图 SSIV item 高度上限（屏幕高度倍数，超出后宽度优先填充 + 平移查看，防极端尺寸撑爆布局） */
    const val SSIV_MAX_HEIGHT_SCREEN_MULTIPLIER = 20

    /**
     * 判断是否为长图（走 SSIV 金字塔）
     *
     * @param imgW 图片原始宽度（px）
     * @param imgH 图片原始高度（px）
     * @param screenH 屏幕高度（px）
     */
    fun isLongImage(imgW: Int, imgH: Int, screenH: Int): Boolean {
        if (imgW <= 0 || imgH <= 0) return false
        return imgH.toFloat() / imgW.toFloat() > LONG_ASPECT_RATIO ||
            imgH > screenH * LONG_HEIGHT_SCREEN_MULTIPLIER
    }

    /**
     * 解码图片原始尺寸（inJustDecodeBounds，仅读文件头，不全量解码）
     *
     * @return 宽高数组 [w, h]；解码失败（非图片/文件损坏）返回 null
     */
    fun decodeBounds(file: File): IntArray? {
        return kotlin.runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                intArrayOf(opts.outWidth, opts.outHeight)
            } else {
                null
            }
        }.onFailure { e ->
            AppLog.putDebugWithTag(
                AppLog.TAG_IMAGE_CANVAS,
                "ImagePyramidLoader.decodeBounds failed: ${e.message?.take(80)}",
                level = AppLog.Level.WARN
            )
        }.getOrNull()
    }

    /**
     * 普通图展示高度（Phase 3.3 适配性最大尺寸）：
     * 宽填满屏幕后按宽高比折算高度，上限 [NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER] 倍屏高。
     * 超限时由 PhotoView fitCenter 居中显示（不变形不裁剪）。
     */
    fun normalDisplayHeight(imgW: Int, imgH: Int, screenW: Int, screenH: Int): Int {
        if (imgW <= 0) return (screenH * 0.6).toInt()
        val aspectHeight = screenW.toLong() * imgH / imgW
        val maxHeight = screenH.toLong() * NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER
        return aspectHeight.coerceAtMost(maxHeight).toInt()
    }

    /**
     * 长图 SSIV 展示高度（Phase 3.3 极端尺寸兜底）：
     * 按宽高比全量展开（不裁剪），上限 [SSIV_MAX_HEIGHT_SCREEN_MULTIPLIER] 倍屏高；
     * 超限时视图截断，SSIV 宽度优先填充 + 平移查看完整长图。
     */
    fun ssivDisplayHeight(imgW: Int, imgH: Int, screenW: Int, screenH: Int): Int {
        if (imgW <= 0) return screenH
        val aspectHeight = screenW.toLong() * imgH / imgW
        val maxHeight = screenH.toLong() * SSIV_MAX_HEIGHT_SCREEN_MULTIPLIER
        return aspectHeight.coerceAtMost(maxHeight).toInt()
    }

    /**
     * 将 Glide 磁盘缓存文件绑定到 SSIV（金字塔区域解码）
     *
     * - 视图高度 == 图片折算高度（未截断）：CENTER_INSIDE 恰好填满视图，无变形无裁剪
     * - 视图高度被上限截断（极端长图）：CUSTOM minScale=宽度填满，初始定位顶部，平移查看全图
     *
     * @param ssiv SubsamplingScaleImageView 实例
     * @param file Glide downloadOnly 磁盘缓存文件
     * @param imgW 图片原始宽度
     * @param imgH 图片原始高度
     * @param viewW 视图宽度（屏幕宽）
     * @param viewH 视图高度（ssivDisplayHeight 计算结果）
     */
    fun bindLongImage(
        ssiv: SubsamplingScaleImageView,
        file: File,
        imgW: Int,
        imgH: Int,
        viewW: Int,
        viewH: Int
    ) = bindImage(ssiv, file, imgW, imgH, viewW, viewH)

    /**
     * W6 7.1 / REQ-26（AD-10）：**长图/普通图统一绑定入口** —— 呈现轨收敛的单一出口。
     *
     * 分流判据 = 「视图高是否被上限截断」（`viewW * imgH / imgW > viewH`）：
     * - **未截断**：`CENTER_INSIDE` 等比填满视图，整图可见、不变形不裁剪（= 原普通图 fitCenter 语义）；
     * - **已截断**（极端长图）：`SCALE_TYPE_CUSTOM` + `minScale = viewW / imgW` 宽度优先填充，
     *   初始定位顶部，平移查看剩余部分（= 原长图语义）。
     *
     * 与 [bindLongImage] **同一实现**（后者为冻结的兼容入口，纯委托，零行为变化）。
     *
     * @param viewH 视图高度：统一轨由 [ssivDisplayHeight] 计算（普通图因宽高比小而不受上限影响）
     */
    fun bindImage(
        ssiv: SubsamplingScaleImageView,
        file: File,
        imgW: Int,
        imgH: Int,
        viewW: Int,
        viewH: Int
    ) {
        ssiv.recycle()
        val capped = imgW > 0 && viewW.toLong() * imgH / imgW > viewH
        if (capped) {
            // 极端长图：宽度优先填充（minScale=viewW/imgW），初始定位顶部，平移查看剩余部分
            val minScale = viewW.toFloat() / imgW.toFloat()
            ssiv.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CUSTOM)
            ssiv.setMinScale(minScale)
            ssiv.setOnImageEventListener(object :
                SubsamplingScaleImageView.DefaultOnImageEventListener() {
                override fun onReady() {
                    // center 为源图坐标：水平居中，垂直定位到可视窗口中心使顶部对齐
                    ssiv.setScaleAndCenter(minScale, PointF(imgW / 2f, viewH / (2f * minScale)))
                }
            })
        } else {
            // 视图与图片等比：CENTER_INSIDE 恰好填满（缩放后宽高均贴合视图）
            ssiv.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE)
        }
        ssiv.setImage(ImageSource.uri(file.toUri().toString()))
    }

    /**
     * W6 7.1 / REQ-26：**普通图绑定**（等比整图可见，不裁剪不变形）。
     *
     * 与 [bindImage] 的差别：**不做截断分流** —— 无论视图高是否被上限截断都用 `CENTER_INSIDE`
     * （整图缩进视图内，可能留边），用于「必须以整图可见为前提」的消费点；
     * 长图滚动轨请用 [bindImage]（被截断时改为宽度优先填充 + 平移）。
     */
    fun bindNormalImage(
        ssiv: SubsamplingScaleImageView,
        file: File
    ) {
        ssiv.recycle()
        ssiv.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE)
        ssiv.setImage(ImageSource.uri(file.toUri().toString()))
    }

    /**
     * 绑定内存 Bitmap（`ImageProvider` 命中缓存的场景，无落盘文件可绑）。
     *
     * 说明：`ImageSource.bitmap` 会在 SSIV 内部再走一次解码/拷贝，成本高于直接 setImageBitmap，
     * 故**仅在确实没有文件**时使用。
     */
    fun bindNormalBitmap(ssiv: SubsamplingScaleImageView, bitmap: android.graphics.Bitmap) {
        ssiv.recycle()
        ssiv.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE)
        ssiv.setImage(ImageSource.bitmap(bitmap))
    }
}

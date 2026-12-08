package io.legado.app.utils

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.drawable.PictureDrawable
import android.util.Size
import io.legado.app.help.MemoryPressure
import io.legado.app.help.memory.PixelBudget
import java.io.FileInputStream
import java.io.InputStream
import com.caverock.androidsvg.SVG
import kotlin.math.max

@Suppress("WeakerAccess", "MemberVisibilityCanBePrivate")
object SvgUtils {

    /**
     * 从Svg中解码bitmap
     */
    
    fun createBitmap(filePath: String, width: Int, height: Int? = null): Bitmap? {
        return kotlin.runCatching {
            // R3（B1，2026-09-23）：文件流必须关闭——原实现直接 new 后不 use ⇒ fd 泄漏
            FileInputStream(filePath).use { inputStream ->
                createBitmap(inputStream, width, height)
            }
        }.getOrNull()
    }

    fun createBitmap(inputStream: InputStream, width: Int, height: Int? = null): Bitmap? {
        return kotlin.runCatching {
            createBitmapOrThrow(inputStream, width, height)
        }.getOrNull()
    }

    internal fun createBitmapOrThrow(inputStream: InputStream, width: Int, height: Int? = null): Bitmap {
        val svg = SVG.getFromInputStream(inputStream)
        return createBitmap(svg, width, height)
    }

    fun createDrawable(inputStream: InputStream): Pair<PictureDrawable, Size>? {
        return kotlin.runCatching {
            val svg = SVG.getFromInputStream(inputStream)
            val size = getSize(svg)
            val picture = svg.renderToPicture()
            Pair(PictureDrawable(picture), size)
        }.getOrNull()
    }

    //获取svg图片大小
    fun getSize(filePath: String): Size? {
        return kotlin.runCatching {
            // R3（B1，2026-09-23）：文件流必须关闭（同 createBitmap(filePath) 的 fd 泄漏问题）
            FileInputStream(filePath).use { inputStream ->
                getSize(inputStream)
            }
        }.getOrNull()
    }

    fun getSize(inputStream: InputStream): Size? {
        return kotlin.runCatching {
            val svg = SVG.getFromInputStream(inputStream)
            getSize(svg)
        }.getOrNull()
    }

    /////// private method
    private fun createBitmap(svg: SVG, width: Int? = null, height: Int? = null): Bitmap {
        val size = getSize(svg)
        // 期望尺寸 <=0 视为「该维不限制」：原实现直接整除，width=0 会抛 ArithmeticException
        val wRatio = imageSampleRatio(size.width, width)
        val hRatio = imageSampleRatio(size.height, height)
        //如果超出指定大小，则缩小相应的比例
        val ratio = when {
            wRatio > 1 && hRatio > 1 -> max(wRatio, hRatio)
            wRatio > 1 -> wRatio
            hRatio > 1 -> hRatio
            else -> 1
        }.coerceAtLeast(
            if (width != null && width > 0) {
                PixelBudget.clamp(
                    srcWidth = size.width,
                    srcHeight = size.height,
                    viewportWidth = width,
                    viewportHeight = height ?: size.height,
                    available = MemoryPressure.availableMemory(),
                    level = MemoryPressure.currentLevel
                ).inSampleSize
            } else {
                1
            }
        )

        val viewBox: RectF? = svg.documentViewBox
        if (viewBox == null && size.width > 0 && size.height > 0) {
            svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
        }

        svg.setDocumentWidth("100%")
        svg.setDocumentHeight("100%")

        val bitmapWidth = (size.width / ratio).coerceAtLeast(1)
        val bitmapHeight = (size.height / ratio).coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)

        svg.renderToCanvas(Canvas(bitmap))
        return bitmap
    }

    private fun getSize(svg: SVG): Size {
        val width = svg.documentWidth.toInt().takeIf { it > 0 }
            ?: (svg.documentViewBox.right - svg.documentViewBox.left).toInt()
        val height = svg.documentHeight.toInt().takeIf { it > 0 }
            ?: (svg.documentViewBox.bottom - svg.documentViewBox.top).toInt()
        return Size(width, height)      
    }

}

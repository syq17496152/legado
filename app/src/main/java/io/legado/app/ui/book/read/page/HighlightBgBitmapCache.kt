package io.legado.app.ui.book.read.page

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import io.legado.app.constant.AppLog
import io.legado.app.help.HighlightNinePatch
import io.legado.app.help.log.DiagEvent
import io.legado.app.utils.isContentScheme
import java.io.File

/**
 * R-03：高亮背景图位图缓存。
 *
 * 设计取舍：
 * - 阅读页每帧都会请求同一批背景图 ⇒ 必须缓存解码结果，否则逐帧 decode 直接卡死；
 * - 解码前先读 bounds + `inSampleSize`，最长边压到 [MAX_EDGE]（背景图是装饰纹理，无需原图精度）；
 * - 失败结果不缓存：用户可能刚好在补图片文件，永久缓存 null 会让"补完仍不显示"。
 */
object HighlightBgBitmapCache {

    /** 解码目标最长边（px）；九宫格绘制时再放大，512 足够覆盖手机高 DPI 的单行高度 */
    private const val MAX_EDGE = 512

    private val cache = object : LruCache<String, Bitmap>(8) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    /**
     * 取背景图（同步解码，调用方保证在绘制线程；首次命中会有一次 IO）。
     *
     * @param path 本地文件路径或 `content://` URI（空返回 null）
     */
    fun get(context: Context, path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        cache.get(path)?.let { return it }
        val bitmap = kotlin.runCatching { decode(context, path) }.getOrNull()
        if (bitmap != null) cache.put(path, bitmap)
        return bitmap
    }

    /** 样式变更/退出阅读时释放（避免长期持有大图） */
    fun clear() = cache.evictAll()

    private fun decode(context: Context, path: String): Bitmap? {
        val opener: () -> java.io.InputStream? = if (Uri.parse(path).isContentScheme()) {
            { context.contentResolver.openInputStream(Uri.parse(path)) }
        } else {
            { File(path).takeIf { it.isFile }?.inputStream() }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        opener()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeOf(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return opener()?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: run {
                // 只记稳定指纹（不落磁盘路径，避免把用户文件名写进日志）
                AppLog.put("高亮背景图解码失败: url#${DiagEvent.hash8(path)}")
                null
            }
    }

    /** 最长边压到 [MAX_EDGE] 以内的最小 2 的幂采样率（算法在纯函数对象中，便于单测） */
    fun sampleSizeOf(width: Int, height: Int): Int =
        HighlightNinePatch.sampleSizeFor(width, height, MAX_EDGE)
}

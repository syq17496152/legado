package io.legado.app.help.config

import android.graphics.Bitmap
import android.util.LruCache

/**
 * R43.5：主题背景「解码 + 模糊后」位图的内存缓存（跨 Activity / 跨子页面复用）。
 *
 * - 仅缓存 Bitmap，不缓存 Drawable（Drawable 的 bounds/alpha 由各 View 持有，共享不安全）；
 * - 缓存位图不得 recycle（调用方需要新 `CenterCropBitmapDrawable(resources, bitmap)` 包装）；
 * - 按字节上限 24MB 的 LRU（当前最多日/夜各一张 + 模糊变体）；
 * - key 含 path/length/lastModified/目标宽高/blur，文件替换或切日夜/改模糊强度自动未命中；
 * - 主题切换/清背景路径经 `ThemeConfig` 清空。
 */
internal object ThemeBackgroundCache {

    private const val MAX_BYTES = 24 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    /** 纯函数：背景位图缓存 key（供单测断言语义：任何影响解码结果的因素都进入 key）。 */
    internal fun keyOf(
        path: String,
        length: Long,
        lastModified: Long,
        width: Int,
        height: Int,
        blur: Int
    ): String = "$path|$length|$lastModified|$width|$height|$blur"

    fun get(key: String): Bitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: Bitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }

    fun clear() {
        synchronized(cache) { cache.evictAll() }
    }
}

package io.legado.app.help.dlna

import io.legado.app.help.MemoryPressure
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 投屏 L1 缓存注册表（OOM v6.6 M3）：按压力档缩容/回弹，不改播放功能。
 */
object CastMemoryRegistry {

    @Volatile
    var enabled: Boolean = true

    private val caches = CopyOnWriteArrayList<CastSegmentCache>()

    fun register(cache: CastSegmentCache) {
        if (!caches.contains(cache)) caches.add(cache)
    }

    fun unregister(cache: CastSegmentCache) {
        caches.remove(cache)
    }

    fun trim(level: MemoryPressure.PressureLevel) {
        if (!enabled) return
        val scale = when (level) {
            MemoryPressure.PressureLevel.LOW -> 0.5
            MemoryPressure.PressureLevel.CRITICAL -> 0.25
            else -> 1.0
        }
        caches.forEach { cache ->
            kotlin.runCatching {
                val target = if (scale >= 1.0) {
                    cache.baseMaxBytes
                } else {
                    (cache.baseMaxBytes * scale).toLong()
                }
                cache.resizeBudget(target)
            }
        }
    }

    internal fun clearForTest() {
        caches.clear()
        enabled = true
    }
}

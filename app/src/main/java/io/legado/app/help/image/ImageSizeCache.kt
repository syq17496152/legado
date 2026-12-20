package io.legado.app.help.image

import io.legado.app.utils.ACache
import java.util.concurrent.ConcurrentHashMap

/**
 * 图片原始宽高比缓存（图片订阅源画布 UX-1：布局稳定性 / 防跳动）。
 *
 * 为什么要它：画布图片在解码前不知道真实高度，若一律用固定占位高，加载完成后行高突变
 * 会造成明显的上下跳动（CLS）。记录「url → 高/宽比例」后，二次进入可直接按真实比例占位，
 * 图片就位后不再改高。
 *
 * 设计约束：
 * - 仅存**比例（Float）**，不存像素宽高，避免不同屏幕/采样率下失真；
 * - 内存 + ACache 两级，key 用 64 位 FNV-1a 稳定哈希（脱敏，不落 URL 明文）；
 * - 容量上限只约束内存，磁盘由 ACache 自身容量策略约束。
 */
object ImageSizeCache {

    private const val PREFIX = "imgAspect_"
    private const val MEMORY_LIMIT = 2000

    /** url(64 位稳定哈希) -> 高宽比（height / width） */
    private val memory = ConcurrentHashMap<Long, Float>()

    /**
     * 稳定 64 位哈希（FNV-1a）：替代 32 位 `String.hashCode()`，显著降低不同 URL 的碰撞概率
     * （碰撞会把 A 图比例用到 B 图，导致行高错误 → 图片拉伸）。仅用于内部 key，不落 URL 明文。
     */
    internal fun stableHash(url: String): Long {
        var h = -0x340d631b7bdddcdbL // FNV offset basis (14695981039346656037 as signed)
        for (c in url) {
            h = h xor c.code.toLong()
            h *= 0x100000001b3L // FNV prime
        }
        return h
    }

    /**
     * 读取高宽比（height / width）；未知返回 null。
     */
    fun getAspect(url: String?): Float? {
        if (url.isNullOrBlank()) return null
        val key = stableHash(url)
        memory[key]?.let { return it }
        val stored = kotlin.runCatching { ACache.get().getAsString(PREFIX + key) }.getOrNull()
        val aspect = stored?.toFloatOrNull()
        if (aspect != null && aspect > 0f) memory[key] = aspect
        return aspect
    }

    /**
     * 纯换算：高宽比 = height / width；任一非法返回 null。
     * 抽为纯函数便于 JVM 单测（不依赖 ACache/Android）。
     */
    fun aspectOf(width: Int, height: Int): Float? {
        if (width <= 0 || height <= 0) return null
        return height.toFloat() / width.toFloat()
    }

    /**
     * 记录图片原始尺寸，换算为高宽比写入内存 + 磁盘。
     */
    fun put(url: String?, width: Int, height: Int) {
        if (url.isNullOrBlank()) return
        val aspect = aspectOf(width, height) ?: return
        val key = stableHash(url)
        memory[key] = aspect
        if (memory.size > MEMORY_LIMIT) {
            // 简单裁剪：清掉一批旧值（不做精确 LRU，避免额外开销；磁盘仍可回填）
            val iterator = memory.keys.iterator()
            var removed = 0
            while (iterator.hasNext() && removed < MEMORY_LIMIT / 4) {
                iterator.next()
                iterator.remove()
                removed++
            }
        }
        kotlin.runCatching { ACache.get().put(PREFIX + key, aspect.toString()) }
    }
}

package io.legado.app.help.memory

import io.legado.app.help.MemoryPressure

/**
 * 弹性内存预算的单一换算入口。
 *
 * 设计约束（OOM 审计 v6.6）：
 * - **按类型分函数**：字节、条数、比例分开，禁止把 Long 直接传给 Int API；
 * - 压力档沿用 [MemoryPressure.currentLevel]，宽裕/正常 1.0、紧张 0.55、危急 0.3；
 * - 只做数学换算，不持有缓存、不做 IO，供 JVM 单测直接验证。
 */
object MemoryBudget {

    /** 各档位的统一缩放比例（1.0 / 0.8 / 0.55 / 0.3）。 */
    fun scaleRatio(level: MemoryPressure.PressureLevel): Float = when (level) {
        MemoryPressure.PressureLevel.NORMAL,
        MemoryPressure.PressureLevel.MODERATE -> 1f

        MemoryPressure.PressureLevel.LOW -> 0.55f
        MemoryPressure.PressureLevel.CRITICAL -> 0.3f
    }

    /** 字节型预算：返回 Long，调用方若需要 Int 必须显式用 [scaleBytesInt]。 */
    fun scaleBytesLong(base: Long, level: MemoryPressure.PressureLevel): Long {
        if (base <= 0L) return 0L
        return (base * scaleRatio(level)).toLong().coerceAtLeast(1L)
    }

    /** 字节型预算（Int API 专用）：内部用 Long 计算后钳到 Int 上限，避免溢出。 */
    fun scaleBytesInt(base: Int, level: MemoryPressure.PressureLevel): Int {
        if (base <= 0) return 0
        val scaled = (base.toLong() * scaleRatio(level)).toLong()
        return scaled.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    /** 只允许“宽裕时上调”的档位（如整图解码高度）；压力档保持 base，不降质。 */
    fun upscaleOnly(base: Int, level: MemoryPressure.PressureLevel, wideFactor: Float = 1.5f): Int {
        if (base <= 0) return 0
        return if (level == MemoryPressure.PressureLevel.NORMAL) {
            (base * wideFactor).toInt().coerceAtLeast(base)
        } else {
            base
        }
    }

    /** 条数/页数型预算：至少保留 [min] 条，避免压力档把缓存压成 0。 */
    fun scaleCount(base: Int, level: MemoryPressure.PressureLevel, min: Int): Int {
        if (base <= 0) return min.coerceAtLeast(0)
        val scaled = (base * scaleRatio(level)).toInt()
        // min 可能大于 base（调用方要求“至少保留 N 条”），此时以 min 为上限而不是压回 base。
        val upper = maxOf(base, min)
        return scaled.coerceAtLeast(min).coerceAtMost(upper)
    }
}

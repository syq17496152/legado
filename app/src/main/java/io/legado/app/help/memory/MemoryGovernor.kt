package io.legado.app.help.memory

import io.legado.app.help.MemoryPressure
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 轻量内存治理器：只做“登记 + 优先级 + 伸缩调度 + 快照”，不接管业务缓存。
 *
 * 设计约束（OOM 审计 v6.6）：
 * - 数值越小越先回收（10 文本/预取 → 20 HTTP 临时 → 30 Glide → 40 图片 LRU → 50 WebView idle）；
 * - 每个 owner 自己实现 `trimTo/expandTo`，Governor 不搬运数据；
 * - 压力解除后回弹到自己的 softCap，不硬编码全局值；
 * - 任一 owner 抛异常不影响其他 owner。
 */
object MemoryGovernor {

    private const val MB = 1024L * 1024L

    /** 回滚开关：false 时 onPressure/onRecover 空转。 */
    @Volatile
    var enabled: Boolean = true

    data class OwnerSnapshot(
        val id: String,
        val priority: Int,
        val currentBytes: Long,
        val softCapBytes: Long,
        val quotaBytes: Long,
        val trims: Int,
        val expands: Int
    )

    private data class Owner(
        val id: String,
        val priority: Int,
        val softCap: () -> Long,
        val current: () -> Long,
        val trimTo: (Long) -> Unit,
        val expandTo: () -> Unit,
        var trims: Int = 0,
        var expands: Int = 0
    )

    private val owners = CopyOnWriteArrayList<Owner>()

    /** 压力档缩放比例：NORMAL/MODERATE 1.0 / LOW 0.55 / CRITICAL 0.3。 */
    fun levelScale(level: MemoryPressure.PressureLevel): Float =
        MemoryBudget.scaleRatio(level)

    /** 全局预算：available 的 55%，但不超过 maxMemory 的 35%（低堆时不被 32MB 硬下限锁死）。 */
    fun totalBudget(available: Long, maxMemory: Long): Long {
        if (available <= 0L || maxMemory <= 0L) return 0L
        val cap = maxOf(32L * MB, (maxMemory * 0.35).toLong())
        return (available * 0.55).toLong().coerceAtMost(cap).coerceAtLeast(0L)
    }

    fun register(
        id: String,
        priority: Int,
        softCapBytes: () -> Long,
        currentBytes: () -> Long,
        trimTo: (Long) -> Unit,
        expandTo: () -> Unit
    ) {
        if (id.isBlank()) return
        unregister(id)
        owners.add(
            Owner(
                id = id,
                priority = priority,
                softCap = softCapBytes,
                current = currentBytes,
                trimTo = trimTo,
                expandTo = expandTo
            )
        )
    }

    fun unregister(id: String) {
        owners.removeAll { it.id == id }
    }

    /** 按优先级回收；返回估算释放字节。 */
    fun onPressure(level: MemoryPressure.PressureLevel): Long {
        if (!enabled) return 0L
        val scale = levelScale(level)
        var released = 0L
        owners.sortedBy { it.priority }.forEach { owner ->
            kotlin.runCatching {
                val before = owner.current().coerceAtLeast(0L)
                val softCap = owner.softCap().coerceAtLeast(0L)
                val target = (softCap * scale).toLong().coerceAtLeast(1L)
                if (before > target) {
                    owner.trimTo(target)
                    owner.trims++
                    released += (before - owner.current().coerceAtLeast(0L)).coerceAtLeast(0L)
                }
            }
        }
        return released
    }

    /** 压力解除：按优先级反向回弹到各 owner 的 softCap。 */
    fun onRecover(): Long {
        if (!enabled) return 0L
        var expanded = 0L
        owners.sortedByDescending { it.priority }.forEach { owner ->
            kotlin.runCatching {
                val before = owner.current().coerceAtLeast(0L)
                owner.expandTo()
                owner.expands++
                expanded += (owner.current().coerceAtLeast(0L) - before).coerceAtLeast(0L)
            }
        }
        return expanded
    }

    fun snapshot(available: Long, maxMemory: Long): List<OwnerSnapshot> {
        val budget = totalBudget(available, maxMemory)
        val count = owners.size.coerceAtLeast(1)
        return owners.map { owner ->
            OwnerSnapshot(
                id = owner.id,
                priority = owner.priority,
                currentBytes = owner.current(),
                softCapBytes = owner.softCap(),
                quotaBytes = budget / count,
                trims = owner.trims,
                expands = owner.expands
            )
        }
    }

    /** 仅 JVM 单测使用。 */
    internal fun clearForTest() {
        owners.clear()
        enabled = true
    }
}

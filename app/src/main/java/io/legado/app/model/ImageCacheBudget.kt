package io.legado.app.model

/**
 * T0-16：位图缓存容量预算（纯函数 ⇒ JVM 可单测）。
 *
 * 修复两个缺陷：
 * ①`LruCache.count` 是派生值（`putCount + createCount - evictionCount - removeCount`），
 *   覆盖同 key 时 `putCount` 仍 +1 ⇒ 计数单调虚高，「条目很少」的分支几乎永不成立；
 *   现改由 key 集合维护真实条目数（见 `ImageProvider.BitmapLruCache.entryCount`）。
 * ②原扩容上限硬编码 `256MB`，可绕过 `maxMemory/8 ≤ 64MB` 的堆约束 ⇒ 低端机 OOM；
 *   现统一收敛到 [hardCap]（用户设置 4 倍 与 堆 1/4 取小）。
 */
object ImageCacheBudget {

    const val MB = 1024 * 1024

    /**
     * 软上限（LRU 初始/常规容量）：用户设置值与堆上限（maxMemory/8，夹在 8MB~64MB）取小。
     */
    fun softCap(userMb: Int, maxMemory: Long): Int {
        val userSize = userMb.toLong() * MB
        val heapBound = (maxMemory / 8).coerceIn(8L * MB, 64L * MB)
        return minOf(userSize, heapBound).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * 硬上限（扩容天花板）：用户设置 4 倍 与 堆 1/4 取小。
     * 单张图超过硬上限时不进缓存，避免「put 后立刻被逐出并 recycle」导致调用方拿到已回收位图。
     *
     * 必须用 Long 中间量：用户设置 512MB 时 `512*4*MB` 会溢出 Int 变成负数（OOM 审计 v6.6）。
     */
    fun hardCap(userMb: Int, maxMemory: Long): Int {
        val userCap = userMb.toLong() * 4L * MB
        val heapCap = maxMemory / 4
        return minOf(userCap, heapCap).coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * 动态软上限：在 [softCap] 基础上按压力档缩放，但永不小于 4MB。
     * 内存宽裕时由 [expandStep] 逐步回到 [softCap]，压力解除不会永久降质。
     */
    fun dynamicSoftCap(
        userMb: Int,
        maxMemory: Long,
        level: io.legado.app.help.MemoryPressure.PressureLevel
    ): Int {
        val base = softCap(userMb, maxMemory)
        val scaled = (base * io.legado.app.help.memory.MemoryBudget.scaleRatio(level)).toInt()
        return scaled.coerceAtLeast(4 * MB).coerceAtMost(base)
    }

    /** 回弹一步：至少 +4MB 或 1.5 倍，但不超过 softCap。 */
    fun expandStep(currentMax: Int, softCap: Int): Int {
        if (currentMax >= softCap) return softCap
        val next = maxOf(currentMax + 4 * MB, (currentMax * 1.5f).toInt())
        return next.coerceAtMost(softCap)
    }

    /**
     * 压力解除后的回弹目标：**一次到位**回到 softCap（下限 4MB）。
     *
     * 缺陷背景：原 `expandStep` 每次只涨 1.5 倍或 +4MB，而调用方只在「档位跃迁到 NORMAL」
     * 时调一次 ⇒ 经历多次压力后容量棘轮式下探，只有重启才复原。回弹必须是幂等的一次到位，
     * 否则「压力解除自动恢复」只是口号。
     */
    fun recoverTarget(currentMax: Int, softCap: Int): Int =
        softCap.coerceAtLeast(4 * MB)

    /**
     * 前台压力档下应保留的缓存比例（相对当前上限）。
     *
     * 前台（用户正在看）不得整清：MODERATE/LOW 保留 70%、CRITICAL 保留 50%；
     * 退后台（UI_HIDDEN/BACKGROUND）仍允许整清，由调用方区分。
     */
    fun pressureTrimRatio(level: io.legado.app.help.MemoryPressure.PressureLevel): Float =
        when (level) {
            io.legado.app.help.MemoryPressure.PressureLevel.CRITICAL -> 0.5f
            io.legado.app.help.MemoryPressure.PressureLevel.LOW,
            io.legado.app.help.MemoryPressure.PressureLevel.MODERATE -> 0.7f
            io.legado.app.help.MemoryPressure.PressureLevel.NORMAL -> 1f
        }

    /** 前台压力档下保留的字节数（下限 4MB）。 */
    fun pressureKeepBytes(currentMax: Int, level: io.legado.app.help.MemoryPressure.PressureLevel): Int {
        if (currentMax <= 0) return 4 * MB
        return (currentMax * pressureTrimRatio(level)).toInt().coerceAtLeast(4 * MB)
    }

    /**
     * 写入单张图前应把 LRU 上限调到多少（仅当返回值大于当前上限时才需要 resize）。
     *
     * @param currentMax 当前 LRU 上限
     * @param currentSize 当前已占用字节
     * @param byteCount 待写入位图字节数
     * @param entryCount 当前真实条目数（T0-16：不再用失真的 `count`）
     * @param hardCap 硬上限
     */
    fun targetMaxSize(
        currentMax: Int,
        currentSize: Int,
        byteCount: Int,
        entryCount: Int,
        hardCap: Int
    ): Int {
        return when {
            // 超过硬上限：不扩容（调用方会跳过缓存）
            byteCount > hardCap -> currentMax
            // 单张超过当前上限：按 1.3 倍余量扩容，但不超过硬上限
            byteCount > currentMax -> minOf(hardCap, (byteCount * 1.3).toInt())
            // 接近写满且条目很少（碎片化）：按占用扩容
            currentSize + byteCount > currentMax && entryCount < 5 ->
                minOf(hardCap, (currentSize + byteCount * 1.3).toInt())
            else -> currentMax
        }
    }

    /** 单张图是否允许进入缓存。 */
    fun shouldCache(byteCount: Int, hardCap: Int): Boolean = byteCount <= hardCap
}

package io.legado.app.help.memory

import io.legado.app.help.MemoryPressure

/**
 * W3-4.3（R-NS-02）：前台阅读 vs 后台缓存任务的**公平内存配额**与**退避决策**（纯函数）。
 *
 * 为什么需要：`App.trimAppMemory` 已能按 TRIM 等级清缓存（7 个模块），但没有任何
 * 「先保证阅读页、再让后台缓存慢下来」的优先级 —— 后台批量缓存可能把刚清理出来的内存
 * 迅速占满，造成阅读页频繁重排/掉帧。这里只做**决策**，不做任何清理或强杀：
 * 后台任务是协程，暂停即可；强杀会留下半截缓存文件（见施工深挖 §2.3）。
 *
 * 输入只有四档压力、前后台、是否小堆与堆上限；并发数沿用既有
 * `AppConfig.updateCacheThreadCount`，本策略只回答「这一批要不要开、配额给多少」。
 *
 * 已知边界：预算只对**动态尺寸**的内存缓存有意义（图片 LRU / 文本 LRU 在创建时固化，
 * 已存在的 LRU 只能靠 TRIM 缩容），因此预算主要用于新任务启动与图片层初始上限。
 */
object FairMemoryPolicy {

    const val MB = 1024 * 1024

    /** 后台任务退避动作。 */
    enum class BackoffAction {
        /** 正常：允许开新批次。 */
        NONE,

        /** 只暂停「可重入的正文预取」，目录更新等轻任务继续（前台阅读时也用它）。 */
        PAUSE_PREFETCH,

        /** 暂停全部后台任务（缓存预取 + 书架目录更新），保证阅读页内存优先。 */
        PAUSE_ALL
    }

    /**
     * 各层内存预算（字节）。
     * - text：书源脚本/缓存字符串的内存 LRU（`CacheManager.memoryLruCache`）
     * - image：图片位图 LRU（`ImageProvider.bitmapLruCache`）
     * - audio：朗读/音频解码缓冲；当前无独立内存 LRU，仅留预算位供后续接入
     */
    data class CacheBudget(
        val textBytes: Int,
        val imageBytes: Int,
        val audioBytes: Int
    )

    /**
     * @param budget 当前档位下各层建议预算
     * @param action 后台任务退避动作
     * @param reason 诊断用（只含枚举/布尔/计数，不含业务数据）
     */
    data class Plan(
        val budget: CacheBudget,
        val action: BackoffAction,
        val reason: String
    )

    private const val TEXT_FLOOR = 8L * MB
    private const val TEXT_CEIL = 50L * MB
    private const val IMAGE_FLOOR = 8L * MB
    private const val IMAGE_CEIL = 64L * MB
    private const val AUDIO_FLOOR = 4L * MB
    private const val AUDIO_CEIL = 24L * MB

    /** 预算缩放下限：再紧也要留住可用的最小缓存，避免「刚放进去就被逐出」。 */
    private const val MIN_TEXT = 4L * MB
    private const val MIN_IMAGE = 4L * MB
    private const val MIN_AUDIO = 2L * MB

    private const val LOW_SCALE = 0.75
    private const val CRITICAL_SCALE = 0.5
    private const val BACKGROUND_SCALE = 0.5
    private const val SMALL_HEAP_IMAGE_SCALE = 0.5

    /**
     * 纯函数：给定压力档位与前后台状态，输出预算与退避动作。
     *
     * 规则（与设计稿一致）：
     * 1. `NORMAL/MODERATE` → 不暂停；
     * 2. `LOW` 且前台 → `PAUSE_PREFETCH`（阅读优先，后台正文预取让路）；
     * 3. `LOW` 且后台 → 允许继续跑，但预算按档位缩到 75%（用户期望退后台也能缓存）；
     * 4. `CRITICAL` → `PAUSE_ALL`（缓存预取与目录更新全部让路）；
     * 5. 后台（`foreground=false`）→ 预算减半；
     * 6. 小堆（`maxMemory <= 320MB`）→ 图片预算再减半。
     */
    fun plan(
        level: MemoryPressure.PressureLevel,
        foreground: Boolean,
        smallHeap: Boolean,
        maxMemory: Long
    ): Plan {
        val textBase = (maxMemory / 16).coerceIn(TEXT_FLOOR, TEXT_CEIL).toInt()
        val imageBase = (maxMemory / 8).coerceIn(IMAGE_FLOOR, IMAGE_CEIL).toInt()
        val audioBase = (maxMemory / 32).coerceIn(AUDIO_FLOOR, AUDIO_CEIL).toInt()

        val levelScale = when (level) {
            MemoryPressure.PressureLevel.NORMAL,
            MemoryPressure.PressureLevel.MODERATE -> 1.0

            MemoryPressure.PressureLevel.LOW -> LOW_SCALE
            MemoryPressure.PressureLevel.CRITICAL -> CRITICAL_SCALE
        }
        val backgroundScale = if (foreground) 1.0 else BACKGROUND_SCALE
        val smallHeapScale = if (smallHeap) SMALL_HEAP_IMAGE_SCALE else 1.0

        val budget = CacheBudget(
            textBytes = scale(textBase, levelScale * backgroundScale, MIN_TEXT),
            imageBytes = scale(
                imageBase,
                levelScale * backgroundScale * smallHeapScale,
                MIN_IMAGE
            ),
            audioBytes = scale(audioBase, levelScale * backgroundScale, MIN_AUDIO)
        )

        val action = when (level) {
            MemoryPressure.PressureLevel.NORMAL,
            MemoryPressure.PressureLevel.MODERATE -> BackoffAction.NONE

            MemoryPressure.PressureLevel.LOW ->
                if (foreground) BackoffAction.PAUSE_PREFETCH else BackoffAction.NONE

            MemoryPressure.PressureLevel.CRITICAL -> BackoffAction.PAUSE_ALL
        }

        val reason = "level=${level.name},foreground=$foreground,smallHeap=$smallHeap"
        return Plan(budget = budget, action = action, reason = reason)
    }

    /**
     * 图片层「软上限」：在 [io.legado.app.model.ImageCacheBudget.softCap] 的堆感知结果上，
     * 小堆设备再减半（R-NS-02 规则 6），并把下限钳到 4MB 防止过度缩水。
     */
    fun imageSoftCap(userMb: Int, maxMemory: Long, smallHeap: Boolean): Int {
        val base = io.legado.app.model.ImageCacheBudget.softCap(userMb, maxMemory)
        return if (smallHeap) {
            (base * SMALL_HEAP_IMAGE_SCALE).toInt().coerceAtLeast(MIN_IMAGE.toInt())
        } else {
            base
        }
    }

    /** 文本内存 LRU 上限（与原 `CacheManager.memoryCacheSize()` 同口径，抽到这里做单一来源）。 */
    fun textBudget(maxMemory: Long): Int {
        return (maxMemory / 16).coerceIn(TEXT_FLOOR, TEXT_CEIL).toInt()
    }

    private fun scale(base: Int, factor: Double, floor: Long): Int {
        return (base * factor).toInt().coerceAtLeast(floor.toInt())
    }
}

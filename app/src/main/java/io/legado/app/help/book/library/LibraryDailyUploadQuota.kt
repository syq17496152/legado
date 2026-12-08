package io.legado.app.help.book.library

/**
 * 云书库每日上传配额的纯逻辑实现（无 Android 依赖，便于 JVM 单测）。
 *
 * 约定：
 * - `limit <= 0` 视为不限量，不写计数；
 * - 跨天（`state.day != today`）自动清零，只保留当天计数；
 * - 计数键为容器 [LibraryContainerConfig.id]。
 *
 * 回归背景：此前「先扣配额再上传」，上传抛异常时额度不回滚，
 * 失败次数会白吃掉当日配额，导致后续正常章节被拒传。
 */
internal object LibraryDailyUploadQuota {

    /**
     * 预留一次上传额度。
     *
     * @return 预留后的新状态；配额已满返回 `null`（调用方应跳过本次上传）
     */
    fun reserve(
        state: LibraryDailyUploadState,
        today: String,
        containerId: String,
        limit: Int
    ): LibraryDailyUploadState? {
        if (limit <= 0) return state
        val counts = if (state.day == today) state.counts.toMutableMap() else mutableMapOf()
        val current = counts[containerId] ?: 0
        if (current >= limit) return null
        counts[containerId] = current + 1
        return LibraryDailyUploadState(today, counts)
    }

    /**
     * 上传失败回滚一次已预留额度。
     *
     * 幂等保护：跨天或当天计数已为 0 时原样返回，避免出现负数计数。
     */
    fun release(
        state: LibraryDailyUploadState,
        today: String,
        containerId: String
    ): LibraryDailyUploadState {
        if (state.day != today) return state
        val current = state.counts[containerId] ?: 0
        if (current <= 0) return state
        val counts = state.counts.toMutableMap()
        if (current == 1) {
            // 计数归零时移除键，避免历史容器 id 长期堆积
            counts.remove(containerId)
        } else {
            counts[containerId] = current - 1
        }
        return LibraryDailyUploadState(today, counts)
    }
}

/**
 * 每日上传计数快照。`day` 为 `LocalDate` 的 ISO 字符串（yyyy-MM-dd）。
 */
internal data class LibraryDailyUploadState(
    val day: String = "",
    val counts: Map<String, Int> = emptyMap()
)

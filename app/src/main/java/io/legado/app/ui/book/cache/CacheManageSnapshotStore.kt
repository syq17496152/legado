package io.legado.app.ui.book.cache

/**
 * 缓存管理列表进程内单槽快照（ADR-03）：
 * 最近一次成功构建的原始列表 + 当前展示列表 + 摘要；再次进入首帧先同步渲染再后台刷新。
 * 仅内存、不落盘；单槽覆盖避免多 mode 同时持有大列表。
 */
data class CacheManageSnapshot(
    val mode: CacheManageMode,
    val rawItems: List<CacheBookItem>,
    val displayItems: List<CacheBookItem>,
    val summary: CacheSummary,
    val savedAt: Long = System.currentTimeMillis(),
)

object CacheManageSnapshotStore {

    private var slot: CacheManageSnapshot? = null

    @Synchronized
    fun get(mode: CacheManageMode): CacheManageSnapshot? {
        val current = slot ?: return null
        return current.takeIf { it.mode == mode }
    }

    @Synchronized
    fun put(snapshot: CacheManageSnapshot) {
        slot = snapshot
    }

    @Synchronized
    fun clear() {
        slot = null
    }
}

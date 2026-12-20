package io.legado.app.ui.feature.folderdesktop

/**
 * 文件夹桌面进程内首帧快照（ADR-10）：
 * 保存最近一次成功构建的渲染结果（items + 源列表 + 分组封面），热返回/视图重建时
 * 先同步呈现上一帧，再后台静默刷新替换。仅进程内内存缓存，不落盘（重启后走骨架首帧）。
 */
data class FolderDesktopSnapshot<T>(
    val items: List<FolderDesktopItem>,
    val sources: List<T>,
    val covers: Map<String, String?>,
)

object FolderDesktopSnapshotStore {

    const val KEY_DISCOVER = "discover"
    const val KEY_RSS = "rss"

    private val snapshots = HashMap<String, FolderDesktopSnapshot<*>>()

    @Suppress("UNCHECKED_CAST")
    @Synchronized
    fun <T> get(key: String): FolderDesktopSnapshot<T>? = snapshots[key] as? FolderDesktopSnapshot<T>

    @Synchronized
    fun <T> put(key: String, snapshot: FolderDesktopSnapshot<T>) {
        snapshots[key] = snapshot
    }

    @Synchronized
    fun clear(key: String? = null) {
        if (key == null) snapshots.clear() else snapshots.remove(key)
    }
}

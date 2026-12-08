package io.legado.app.ui.book.read

/**
 * T0-15：旧阅读页销毁时的临时书记录清理判定（纯函数 ⇒ JVM 可单测）。
 *
 * 缺陷：`onDestroy` 拿到 `ReadBook.unregister()` 的返回值却没用 ⇒ 快速切书时旧页销毁
 * 会按「当前书（已是新书）」删临时记录，把新书删出书架。
 *
 * 口径（双保险）：只有**本次会话仍归属自己**、**非配置变更**、**书未入架**、
 * 且**当前全局书与本次会话书一致**时才清理。
 */
object TempBookCleanupPolicy {

    fun shouldRemove(
        releasedReadSession: Boolean,
        isChangingConfigurations: Boolean,
        inBookshelf: Boolean,
        sessionBookUrl: String?,
        currentBookUrl: String?
    ): Boolean {
        if (isChangingConfigurations) return false
        if (!releasedReadSession) return false
        if (inBookshelf) return false
        if (sessionBookUrl.isNullOrBlank()) return false
        return sessionBookUrl == currentBookUrl
    }
}

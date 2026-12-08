package io.legado.app.service.kernel

import io.legado.app.data.appDb
import io.legado.app.data.entities.Bookmark
import io.legado.app.data.entities.SceneBookmark
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext

/**
 * ③ 书签高亮域业务内核（web-mcp-productization 二期 · tasks 2.10 / 2.28）。
 *
 * 契约同 [BookKernel]：只返回领域对象 / 全链挂起 / 零 `runBlocking` / 失败抛异常。
 *
 * 导出串格式与 `AllBookmarkViewModel.exportBookmark(Md)` **逐字节同构**（仅把写文件换成拼串），
 * 保证"MCP 导出"与"App 导出文件"内容一致。
 */
object BookmarkKernel {

    // ============================================================ 书签

    /** 书签列表：给定书名+作者查该书，否则返回全部。 */
    suspend fun bookmarks(bookName: String?, bookAuthor: String?): List<Bookmark> = withContext(IO) {
        if (bookName.isNullOrBlank()) {
            appDb.bookmarkDao.all
        } else {
            appDb.bookmarkDao.getByBook(bookName, bookAuthor.orEmpty())
        }
    }

    /** 新增 / 保存书签（`time` 为主键：已存在即更新）。 */
    suspend fun saveBookmark(bookmark: Bookmark): Bookmark = withContext(IO) {
        // `time` 是主键：外部客户端（REST/MCP）未传或传 0 时补当前时间，避免与**别的书**的
        // 既有书签主键相同 ⇒ insert 走 REPLACE 静默覆盖对方（数据丢失）。
        val time = bookmarkTimeOrNow(bookmark.time, System.currentTimeMillis())
        val safe = if (time == bookmark.time) bookmark else bookmark.copy(time = time)
        if (appDb.bookmarkDao.getByBook(safe.bookName, safe.bookAuthor)
                .any { it.time == safe.time }
        ) {
            appDb.bookmarkDao.update(safe)
        } else {
            appDb.bookmarkDao.insert(safe)
        }
        safe
    }

    /** 删除书签（按主键 `time`）。 */
    suspend fun deleteBookmark(times: List<Long>): Int = withContext(IO) {
        val targets = appDb.bookmarkDao.all.filter { it.time in times }
        if (targets.isNotEmpty()) appDb.bookmarkDao.delete(*targets.toTypedArray())
        targets.size
    }

    // ============================================================ 名场面书签

    /**
     * 名场面书签列表。
     *
     * 与普通书签的差别：名场面以 `bookUrl` 归属（跨书源同一本书一致），故这里按 `bookUrl` 过滤。
     */
    suspend fun sceneBookmarks(bookUrl: String?): List<SceneBookmark> = withContext(IO) {
        if (bookUrl.isNullOrBlank()) appDb.sceneBookmarkDao.all else appDb.sceneBookmarkDao.getByBook(bookUrl)
    }

    /** 新增 / 保存名场面书签（`id = 0` 视为新增，由自增主键分配）。 */
    suspend fun saveSceneBookmark(bookmark: SceneBookmark): SceneBookmark = withContext(IO) {
        if (bookmark.id > 0) {
            appDb.sceneBookmarkDao.update(bookmark)
        } else {
            bookmark.id = appDb.sceneBookmarkDao.insert(bookmark)
        }
        bookmark
    }

    /** 删除名场面书签（按 id）。 */
    suspend fun deleteSceneBookmark(ids: List<Long>): Int = withContext(IO) {
        var count = 0
        ids.forEach { id ->
            val exist = appDb.sceneBookmarkDao.all.firstOrNull { it.id == id }
            if (exist != null) {
                appDb.sceneBookmarkDao.deleteById(id)
                count++
            }
        }
        count
    }

    // ============================================================ 导出

    /**
     * 书签 Markdown 渲染（纯函数；App「导出书签」与 MCP/Web 导出**同源同格式**）。
     *
     * 缺陷背景：原分组判据写成 `bookName != prevName && bookAuthor != prevAuthor`（语义相反）：
     * 同一作者的不同书、或仅作者变化时不会输出新的 `## 书名 作者` 标题 ⇒ 后一本书的书签被
     * 归到前一本书名下（多书导出时书名标题缺失/错位）。判据应为「书身份任一维变化」。
     */
    fun bookmarksToMarkdown(items: List<Bookmark>): String = buildString {
        var name = ""
        var author = ""
        items.forEach {
            if (it.bookName != name || it.bookAuthor != author) {
                name = it.bookName
                author = it.bookAuthor
                append("## ${it.bookName} ${it.bookAuthor}\n\n")
            }
            append("#### ${it.chapterName}\n\n")
            append("###### 原文\n ${it.bookText}\n\n")
            append("###### 摘要\n ${it.content}\n\n")
        }
    }

    /**
     * 全量书签 Markdown 导出（读 DAO + 渲染一并下沉）。
     *
     * G-77：UI 不得直连 DAO —— App「导出书签」只调本函数，与 MCP/Web 导出共用同一渲染。
     */
    suspend fun exportAllAsMarkdown(): ByteArray =
        bookmarksToMarkdown(appDb.bookmarkDao.all).toByteArray()

    /**
     * 导出书签串（`format = json|md`）。
     *
     * 与 App 导出**同源同格式**：
     * - JSON = `GSON` 序列化整表（同 `exportBookmark`）；
     * - MD = 逐条 `## 书名 作者 / #### 章节 / ###### 原文 / ###### 摘要`（同 `exportBookmarkMd`）。
     */
    suspend fun export(bookName: String?, bookAuthor: String?, format: String): Map<String, Any?> {
        val items = bookmarks(bookName, bookAuthor)
        val text = if (format.equals("md", ignoreCase = true)) {
            bookmarksToMarkdown(items)
        } else {
            GSON.toJson(items)
        }
        return mapOf(
            "format" to if (format.equals("md", ignoreCase = true)) "md" else "json",
            "count" to items.size,
            "content" to text,
        )
    }
}

/**
 * 书签主键时间兜底：非正值（REST/MCP 客户端未传或传 0）改用当前时间。
 *
 * 主键是 `time`，若允许 0 落库，第二本不同书的 time=0 书签会以 REPLACE 覆盖第一本（数据丢失）。
 */
internal fun bookmarkTimeOrNow(time: Long, now: Long): Long = if (time > 0L) time else now

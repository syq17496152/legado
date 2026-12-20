package io.legado.app.service.kernel

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.removeType
import io.legado.app.help.config.AppConfig
import io.legado.app.model.jsSource.hasSearchCapability
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.SourceCallBack
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * ① 书架与书籍域业务内核（web-mcp-productization 二期 · tasks 2.8 / 2.28）。
 *
 * 契约同 [BookKernel]：**只返回领域对象**、**全链挂起**、**零 `runBlocking`**、失败抛异常。
 *
 * 逻辑来源：分组 / 标签 / 排序 / 批量管理 / 换源均**照搬既有 UI 层同一份实现**
 * （`ui/book/manage/BookshelfManageViewModel` 与 `BookGroupDao` / `BookDao`），
 * 只把 `execute { }`（ViewModel 的协程包装）换成 `withContext(IO)` —— 业务规则零新增（AD-10）。
 */
object BookshelfKernel {

    // ============================================================ 分组

    /** 书架分组列表（含内置分组，`order` 升序由 DAO 保证）。 */
    suspend fun groups(): List<BookGroup> = withContext(IO) { appDb.bookGroupDao.all }

    /**
     * 用户分组流（`groupId > 0`，含**空分组**）。
     *
     * 桌面文件夹需要把空分组也画成空文件夹（AC-15）；顶栏分组列表仍走 `bookGroupDao.show`。
     */
    fun flowUserGroups(): Flow<List<BookGroup>> = appDb.bookGroupDao.flowSelect()

    /**
     * 全部分组流（`book_groups` 全表，含「全部/本地/音频/网络未分组/本地未分组/视频」等内置分组）。
     *
     * 桌面文件夹需要与右上角「分组管理」（同为 `flowAll`）保持同一分组集合；
     * 内置分组不是位掩码，成员判定走 `folderGroupAccepts`。
     */
    fun flowAllGroups(): Flow<List<BookGroup>> = appDb.bookGroupDao.flowAll()

    /**
     * 某分组的书架书 Flow（`IdRoot` / `IdAll` 等内置分组同样适用）。
     *
     * 桌面文件夹根页需要**全量书架书**计算文件夹成员，UI 不得直连 DAO（G-77）。
     */
    fun flowBooksByGroup(groupId: Long): Flow<List<Book>> =
        appDb.bookDao.flowByGroup(groupId)

    /**
     * 某分组的书架书快照（一次性查询）。
     *
     * 拖拽/撤销写库后用它**立即**刷新内存列表：Room 的 Flow 在下一次订阅的首帧
     * 可能与刚提交的写事务竞态（订阅瞬间读到旧快照、且该次失效已消费 ⇒ 不再补发），
     * 只靠 Flow 会出现「拖完界面不动、重启才正确」。口径与 [flowBooksByGroup] 一致。
     */
    /** 书架数量轻量统计（ADR-05，口径同 `flowShelfAll`，避免物化全量行）。 */
    suspend fun shelfCount(): Int = withContext(IO) { appDb.bookDao.countShelfAll() }

    suspend fun booksByGroupOnce(groupId: Long): List<Book> = withContext(IO) {
        val raw = if (groupId == BookGroup.IdAll) appDb.bookDao.all
        else appDb.bookDao.getBooksByGroup(groupId)
        // N-02：隐藏分组（show=0）的书籍不上书架，与 flowByGroup / flowShelfAll / 搜索同一口径
        val hiddenMask = appDb.bookGroupDao.hiddenIdSum
        raw.filterNot { it.isNotShelf || (hiddenMask != 0L && (it.group and hiddenMask) != 0L) }
    }

    /**
     * 新增 / 重命名分组。
     *
     * 口径与 `BookGroupDao` 一致：`groupId <= 0` 视为**新增**（分配 `getUnusedId()`），
     * 否则按主键 `update`；`groupName` 为空时抛异常（调用方语义上必须给名字）。
     */
    suspend fun saveGroup(groupId: Long, groupName: String, show: Boolean?, bookSort: Int?): BookGroup =
        withContext(IO) {
            val name = groupName.trim()
            require(name.isNotEmpty()) { "分组名不能为空" }
            if (groupId > 0) {
                val exist = appDb.bookGroupDao.getByID(groupId)
                    ?: throw NoSuchElementException("分组不存在：$groupId")
                exist.groupName = name
                show?.let { exist.show = it }
                bookSort?.let { exist.bookSort = it }
                appDb.bookGroupDao.update(exist)
                exist
            } else {
                val group = BookGroup(
                    groupId = appDb.bookGroupDao.getUnusedId(),
                    groupName = name,
                    show = show ?: true,
                    bookSort = bookSort ?: 0,
                    order = appDb.bookGroupDao.maxOrder + 1,
                )
                appDb.bookGroupDao.insert(group)
                group
            }
        }

    /**
     * 删除分组。
     *
     * 与 UI 同口径（`GroupViewModel.delGroup`）：先删分组行，再用位运算
     * `removeGroup` 从每本书的 `group` 掩码里摘掉该位（保留其它分组），
     * 不产生"孤儿书"。注意：用户分组 id 本身都是 2 的幂，不能用 `isInRules` 当删除闸门。
     */
    suspend fun deleteGroup(groupId: Long) {
        withContext(IO) {
            require(groupId > 0) { "内置分组不可删除" }
            appDb.bookGroupDao.getByID(groupId)?.let { appDb.bookGroupDao.delete(it) }
            appDb.bookDao.removeGroup(groupId)
        }
    }

    /** 设置书籍所属分组（单条）。 */
    suspend fun setBookGroup(bookUrl: String, groupId: Long): Book =
        withContext(IO) {
            val book = appDb.bookDao.getBook(bookUrl)
                ?: throw NoSuchElementException("书籍不存在：$bookUrl")
            require(groupId == 0L || appDb.bookGroupDao.getByID(groupId) != null) {
                "分组不存在：$groupId"
            }
            // 单本移动只能改这一本：不能用 BookDao.upGroup（其语义是按 `group` 相等批量改写，
            // 且会把整条位掩码替换成目标组），否则同组书甚至全部未分组书会被一起搬走。
            book.group = groupId
            appDb.bookDao.update(book)
            book
        }

    /** 经典书架文件夹：单归属移动到目标分组。 */
    suspend fun moveBookToGroup(bookUrl: String, groupId: Long): Boolean = withContext(IO) {
        runCatching { setBookGroup(bookUrl, groupId) }.isSuccess
    }

    /** 新建文件夹并把两本书移入（单归属）；返回新组 id。 */
    suspend fun createGroupForBooks(
        name: String,
        bookUrlA: String,
        bookUrlB: String,
    ): Long? = withContext(IO) {
        runCatching {
            val group = saveGroup(0, name, null, null)
            setBookGroup(bookUrlA, group.groupId)
            setBookGroup(bookUrlB, group.groupId)
            group.groupId
        }.getOrNull()
    }

    /**
     * 合并文件夹：把源分组成员并入目标分组（保留成员的其它分组位），再删除源分组。
     *
     * 不能用 `BookDao.upGroup`：它的语义是「`group` 完全相等才替换」，既匹配不到多分组成员，
     * 也会把整条掩码改成目标组。这里逐本 `(group - from) or to`，与书架的位掩码模型一致。
     */
    suspend fun mergeGroups(fromGroupId: Long, toGroupId: Long): Boolean = withContext(IO) {
        if (fromGroupId == toGroupId || fromGroupId <= 0 || toGroupId <= 0) {
            return@withContext false
        }
        runCatching {
            appDb.bookDao.getBooksByGroup(fromGroupId).forEach { book ->
                book.group = (book.group and fromGroupId.inv()) or toGroupId
                appDb.bookDao.update(book)
            }
            deleteGroup(fromGroupId)
            true
        }.getOrDefault(false)
    }

    /** 按原始位掩码批量回滚（撤销拖拽；保留非用户组位）。 */
    suspend fun restoreBookGroups(values: Map<String, Long>) = withContext(IO) {
        values.forEach { (bookUrl, mask) ->
            appDb.bookDao.getBook(bookUrl)?.let { book ->
                book.group = mask
                appDb.bookDao.update(book)
            }
        }
    }

    /** 某分组下全部书的原始位掩码快照（含非书架书，撤销合并用）。 */
    suspend fun bookMasksInGroup(groupId: Long): Map<String, Long> = withContext(IO) {
        appDb.bookDao.getBooksByGroup(groupId).associate { it.bookUrl to it.group }
    }

    /** 撤销合并：按原主键/名称/排序/封面把被删分组原样插回（已存在则忽略）。 */
    suspend fun restoreGroup(group: BookGroup) = withContext(IO) {
        if (appDb.bookGroupDao.getByID(group.groupId) == null) {
            appDb.bookGroupDao.insert(group)
        }
    }

    /**
     * 文件夹自身排序：按给定列表顺序重写用户分组 `order`（内置分组不参与、保持不变）。
     *
     * 调用方只传用户分组（groupId > 0），列表下标即新的全局顺序。
     */
    suspend fun upOrderGroups(groups: List<BookGroup>) = withContext(IO) {
        groups.forEachIndexed { index, group -> group.order = index }
        appDb.bookGroupDao.update(*groups.toTypedArray())
    }

    /** 恢复用户分组顺序（文件夹排序撤销；values = groupId→原 order）。 */
    suspend fun restoreGroupOrders(values: Map<Long, Int>) = withContext(IO) {
        values.forEach { (groupId, order) ->
            appDb.bookGroupDao.getByID(groupId)?.let {
                it.order = order
                appDb.bookGroupDao.update(it)
            }
        }
    }

    // ============================================================ 书籍详情 / 排序
    /** 书籍详情（含 author / intro / cover / 分组 / 进度字段）。 */
    suspend fun bookInfo(bookUrl: String): Book? = withContext(IO) { appDb.bookDao.getBook(bookUrl) }

    /** 写入搜索书（加书链路把搜索结果落库，供书详情页复用；UI 不得直连 DAO —— G-77）。 */
    suspend fun addSearchBook(searchBook: SearchBook) =
        withContext(IO) { appDb.searchBookDao.insert(searchBook) }

    /**
     * 调整书籍排序 / 移动位置。
     *
     * - `order` 非空 ⇒ **绝对设置**（直接写该值）；
     * - `move` 非空 ⇒ **相对移动**（`top` / `up` / `down` / `bottom`），在同一分组内按 `order` 重排后回写两条记录，
     *   与书架长按拖拽的语义相同（只交换相邻两条的 `order`，不重排全表）。
     */
    suspend fun setBookOrder(bookUrl: String, order: Int?, move: String?): Book =
        withContext(IO) {
            val book = appDb.bookDao.getBook(bookUrl)
                ?: throw NoSuchElementException("书籍不存在：$bookUrl")
            when {
                order != null -> book.order = order
                !move.isNullOrBlank() -> {
                    val siblings = appDb.bookDao.getBooksByGroup(book.group)
                        .sortedBy { it.order }
                        .toMutableList()
                    val index = siblings.indexOfFirst { it.bookUrl == bookUrl }
                    if (index >= 0) {
                        val target = when (move.lowercase()) {
                            "top" -> 0
                            "up" -> (index - 1).coerceAtLeast(0)
                            "down" -> (index + 1).coerceAtMost(siblings.lastIndex)
                            "bottom" -> siblings.lastIndex
                            else -> throw IllegalArgumentException("move 仅支持 top/up/down/bottom")
                        }
                        if (target != index) {
                            val other = siblings.removeAt(index)
                            siblings.add(target, other)
                            siblings.forEachIndexed { i, item -> item.order = i }
                            appDb.bookDao.update(*siblings.toTypedArray())
                            return@withContext appDb.bookDao.getBook(bookUrl) ?: other
                        }
                    }
                }
                else -> throw IllegalArgumentException("order 与 move 至少给一个")
            }
            appDb.bookDao.update(book)
            book
        }

    // ============================================================ 本地书 / 在线导入

    /** 添加本地书（沿用一期 `BookKernel.addLocalBook`）。 */
    suspend fun addLocalBook(fileName: String, filePath: String) =
        BookKernel.addLocalBook(fileName, filePath)

    /**
     * 按 URL 导入在线书籍（txt/umd/epub 文件流）。
     *
     * 复用 [LocalBook.importFileOnLine]（下载 + 落盘 + 建书 + 生成目录，与 App 导入页同一条链）。
     */
    suspend fun importByUrl(name: String, url: String, sourceUrl: String?): Book =
        withContext(IO) {
            val source = sourceUrl?.takeIf { it.isNotBlank() }
                ?.let { appDb.bookSourceDao.getBookSource(it) }
            LocalBook.importFileOnLine(url, name, source)
        }

    // ============================================================ 跨书源搜书

    /**
     * 跨书源全局搜书（返回"可加入书架"的结果集）。
     *
     * @param sourceUrls 指定参与搜索的书源；为空 ⇒ 全部**启用**书源
     * @param maxSources 最多搜索的书源数（默认 8，避免一次打满全部源）
     */
    suspend fun searchBooks(
        key: String,
        page: Int = 1,
        sourceUrls: List<String> = emptyList(),
        maxSources: Int = 8,
    ): List<Map<String, Any?>> {
        if (key.isBlank()) throw IllegalArgumentException("搜索关键词不能为空")
        val sources = withContext(IO) {
            val all = if (sourceUrls.isEmpty()) {
                appDb.bookSourceDao.allEnabled
            } else {
                sourceUrls.mapNotNull { appDb.bookSourceDao.getBookSource(it) }
            }
            all.filter { it.hasSearchCapability() }.take(maxSources.coerceIn(1, 64))
        }
        val result = ArrayList<Map<String, Any?>>()
        sources.forEach { source ->
            val books = kotlin.runCatching { WebBook.searchBookAwait(source, key, page) }
                .onFailure { AppLog.put("MCP 跨源搜书失败：${it.localizedMessage}", it) }
                .getOrNull().orEmpty()
            books.forEach { searchBook ->
                result.add(
                    mapOf(
                        "name" to searchBook.name,
                        "author" to searchBook.author,
                        "kind" to searchBook.kind,
                        "origin" to searchBook.origin,
                        "originName" to searchBook.originName,
                        "bookUrl" to searchBook.bookUrl,
                        "intro" to searchBook.intro,
                        "coverUrl" to searchBook.coverUrl,
                        "latestChapterTitle" to searchBook.latestChapterTitle,
                    )
                )
            }
        }
        return result
    }

    // ============================================================ 批量管理

    /**
     * 批量分组的目标快照：**逐本精确覆盖** `group = groupId`。
     *
     * 抽成纯函数便于 JVM 断言，同时明确语义边界：
     * - 只改传入的书（未传入的同组书不得受牵连）；
     * - 覆盖整条掩码（与书架 UI 的 `book.copy(group = groupId)` 一致），
     *   不是 `BookDao.upGroup` 的「按掩码相等批量替换」。
     */
    internal fun groupAssignment(books: List<Book>, groupId: Long): Array<Book> =
        Array(books.size) { books[it].copy(group = groupId) }

    /**
     * 书架批量操作（spec §4.2① `bookshelf_batch_op`）。
     *
     * 支持动作（均复用既有实现，不自造规则）：
     * - `update_on` / `update_off` ⇒ `canUpdate` 开关（同 `BookshelfManageViewModel.upCanUpdate`）
     * - `clear_cache` ⇒ [BookHelp.clearCache(Book)]
     * - `set_group` ⇒ 批量改分组
     * - `change_source` ⇒ 批量换源（同 `BookshelfManageViewModel.changeSource`，含逐本搜索 + 迁移进度）
     */
    suspend fun batchOp(action: String, bookUrls: List<String>, targetGroup: Long?, targetSource: String?): Map<String, Any?> {
        if (bookUrls.isEmpty()) throw IllegalArgumentException("bookUrls 不能为空")
        val books = withContext(IO) { bookUrls.mapNotNull { appDb.bookDao.getBook(it) } }
        if (books.isEmpty()) throw IllegalArgumentException("没有匹配到的书籍")
        return when (action) {
            "update_on", "update_off" -> {
                val canUpdate = action == "update_on"
                val array = withContext(IO) {
                    Array(books.size) {
                        books[it].copy(canUpdate = canUpdate).apply {
                            if (!canUpdate) removeType(BookType.updateError)
                        }
                    }
                }
                withContext(IO) { appDb.bookDao.update(*array) }
                mapOf("action" to action, "affected" to array.size)
            }

            "clear_cache" -> withContext(IO) {
                books.forEach { BookHelp.clearCache(it) }
                mapOf("action" to action, "affected" to books.size)
            }

            "set_group" -> {
                val groupId = targetGroup ?: throw IllegalArgumentException("set_group 需要 targetGroup")
                withContext(IO) {
                    // 逐本精确写入：`BookDao.upGroup` 的 SQL 是 `where group = :old`，
                    // 会把**未选中但掩码相同**的书一起搬走，并把整条掩码替换成目标组。
                    // 书架 UI 的批量移动是 `book.copy(group = groupId)`（逐本），这里与其对齐。
                    if (groupId != 0L) {
                        require(appDb.bookGroupDao.getByID(groupId) != null) { "分组不存在：$groupId" }
                    }
                    val array = groupAssignment(books, groupId)
                    appDb.bookDao.update(*array)
                    mapOf("action" to action, "affected" to array.size, "groupId" to groupId)
                }
            }

            "change_source" -> {
                val sourceUrl = targetSource?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("change_source 需要 targetSource")
                val source = withContext(IO) { appDb.bookSourceDao.getBookSource(sourceUrl) }
                    ?: throw NoSuchElementException("书源不存在：$sourceUrl")
                changeSource(books, source)
            }

            else -> throw IllegalArgumentException("不支持的动作：$action（可选 update_on/update_off/clear_cache/set_group/change_source）")
        }
    }

    /** 批量换源（逐本：跨源精确搜索 → 拉目录 → 迁移进度 → 落库）。 */
    private suspend fun changeSource(books: List<Book>, source: io.legado.app.data.entities.BookSource): Map<String, Any?> {
        var changed = 0
        var skipped = 0
        val delayMs = AppConfig.batchChangeSourceDelay * 1000L
        books.forEach { book ->
            if (book.isLocal || book.origin == source.bookSourceUrl) {
                skipped++
                return@forEach
            }
            val newBook = kotlin.runCatching { WebBook.preciseSearchAwait(source, book.name, book.author) }
                .onFailure { AppLog.put("MCP 批量换源搜索失败：${it.localizedMessage}", it) }
                .getOrNull()?.getOrNull()
            if (newBook == null) {
                skipped++
                return@forEach
            }
            kotlin.runCatching {
                if (newBook.tocUrl.isEmpty()) WebBook.getBookInfoAwait(source, newBook)
            }.onFailure { skipped++; return@forEach }
            val toc = kotlin.runCatching { WebBook.getChapterListAwait(source, newBook) }
                .onFailure { AppLog.put("MCP 批量换源取目录失败：${it.localizedMessage}", it) }
                .getOrNull()?.getOrNull()
            if (toc == null) {
                skipped++
                return@forEach
            }
            withContext(IO) {
                book.migrateTo(newBook, toc)
                book.removeType(BookType.updateError)
                appDb.bookDao.insert(newBook)
                appDb.bookChapterDao.insert(*toc.toTypedArray())
            }
            changed++
            if (delayMs > 0) delay(delayMs)
        }
        return mapOf("changed" to changed, "skipped" to skipped, "total" to books.size)
    }

    // ============================================================ 标签

    /** 标签卡数据（书 URL / 书名 / 作者 / 自定义标签 / 类型 / 分组）。 */
    suspend fun tags(): List<io.legado.app.data.dao.BookTagInfo> =
        withContext(IO) { appDb.bookDao.allTagInfos }

    /** 批量写自定义标签（传 null / 空串 = 清除标签）。 */
    suspend fun saveTag(bookUrls: List<String>, tag: String?): Map<String, Any?> {
        if (bookUrls.isEmpty()) throw IllegalArgumentException("bookUrls 不能为空")
        val value = tag?.takeIf { it.isNotBlank() }
        withContext(IO) { bookUrls.forEach { appDb.bookDao.updateCustomTag(it, value) } }
        return mapOf("affected" to bookUrls.size, "tag" to value)
    }

    // ============================================================ 删除

    /**
     * 从书架删除书籍（`book_delete`，admin）。
     *
     * 与 `BookshelfManageViewModel.deleteBook` **同一条链**：先删库记录，再对本地书删文件、
     * 对在线书回调书源的 `delBookShelf` 事件（源可用它记日志/更新状态）。
     *
     * @param deleteOriginal 本地书是否连同源文件一起删（默认 false = 仅移出书架）
     */
    suspend fun deleteBooks(bookUrls: List<String>, deleteOriginal: Boolean): Map<String, Any?> {
        if (bookUrls.isEmpty()) throw IllegalArgumentException("bookUrls 不能为空")
        val books = withContext(IO) { bookUrls.mapNotNull { appDb.bookDao.getBook(it) } }
        if (books.isEmpty()) throw IllegalArgumentException("没有匹配到的书籍")
        withContext(IO) {
            appDb.bookDao.delete(*books.toTypedArray())
            books.forEach { book ->
                if (book.isLocal) {
                    LocalBook.deleteBook(book, deleteOriginal)
                } else {
                    val source = appDb.bookSourceDao.getBookSource(book.origin)
                    SourceCallBack.callBackBook(SourceCallBack.DEL_BOOK_SHELF, source, book)
                }
            }
        }
        return mapOf("deleted" to books.size, "deleteOriginal" to deleteOriginal)
    }

    // ============================================================ 分享
    /**
     * 书籍系统分享文本。
     *
     * 与 `BookInfoModernActivity.shareBook()` **同格式**（`bookUrl#bookJson`）——
     * 该串是 App 内"分享给他人导入"的既有协议，AI 侧不应另造格式。
     */
    suspend fun shareText(bookUrl: String): Map<String, Any?> {
        val book = withContext(IO) { appDb.bookDao.getBook(bookUrl) }
            ?: throw NoSuchElementException("书籍不存在：$bookUrl")
        val json = GSON.toJson(book)
        return mapOf(
            "shareText" to "$bookUrl#$json",
            "size" to json.toByteArray(Charsets.UTF_8).size,
        )
    }

    // ============================================================ 三期 G 组（REST：书架搜索）

    /**
     * 书架内搜索（三期 REQ-3-501 `GET /searchBookshelf`）。
     *
     * 与二期 MCP 工具 `bookshelf_search` **同口径**：书名 / 作者不区分大小写包含，**0 网络请求**；
     * 复用 [BookKernel.bookshelf] 的排序结果，保证 REST 与 MCP 行为不漂移（AD-3-01）。
     */
    suspend fun searchBookshelf(keyword: String): List<Book> {
        val key = keyword.trim()
        if (key.isEmpty()) throw IllegalArgumentException("搜索关键词不能为空")
        return BookKernel.bookshelf().filter {
            it.name.contains(key, ignoreCase = true) || it.author.contains(key, ignoreCase = true)
        }
    }
}

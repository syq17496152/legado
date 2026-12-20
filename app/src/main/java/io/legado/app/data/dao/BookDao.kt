package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.TypeConverters
import androidx.room.Update
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.BookSearchIndexer
import io.legado.app.help.book.isNotShelf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min

/** N-09：维护单本书的 FTS 搜索行（须在 Room 事务内调用，与 Book 写入保持一致）。 */
private fun BookDao.upsertSearchRow(book: Book) {
    BookSearchIndexer.index(book)
}

@Dao
interface BookDao {

    /** 隐藏分组（`show = 0`）的位掩码并集；无隐藏组时为 0（成员为 `group` 位，sum 等价 OR）。 */
    @Query("SELECT COALESCE(sum(groupId), 0) FROM book_groups where groupId > 0 and show = 0")
    fun flowHiddenGroupMask(): Flow<Long>

    fun flowByGroup(groupId: Long): Flow<List<Book>> {
        val base = when (groupId) {
            BookGroup.IdRoot -> flowRoot()
            BookGroup.IdAll -> flowAll()
            BookGroup.IdLocal -> flowLocal()
            BookGroup.IdAudio -> flowAudio()
            BookGroup.IdNetNone -> flowNetNoGroup()
            BookGroup.IdLocalNone -> flowLocalNoGroup()
            BookGroup.IdVideo -> flowVideo()
            BookGroup.IdError -> flowUpdateError()
            else -> flowByUserGroup(groupId)
        }
        // N-02：隐藏分组的书籍不上书架（与 flowShelfAll / 搜索 / 文件夹桌面快照同一口径）。
        // 注意：flowAll 原始查询保持全量，供 App 启动 TTS 缓存保留集使用，不做隐藏过滤。
        return combine(base, flowHiddenGroupMask()) { list, hiddenMask ->
            if (hiddenMask == 0L) {
                list.filterNot { it.isNotShelf }
            } else {
                list.filterNot { it.isNotShelf || (it.group and hiddenMask) != 0L }
            }
        }
    }

    fun flowShelfByGroup(groupId: Long): Flow<List<BookShelfDisplay>> {
        return when (groupId) {
            BookGroup.IdRoot -> flowShelfRoot()
            BookGroup.IdAll -> flowShelfAll()
            BookGroup.IdLocal -> flowShelfLocal()
            BookGroup.IdAudio -> flowShelfAudio()
            BookGroup.IdNetNone -> flowShelfNetNoGroup()
            BookGroup.IdLocalNone -> flowShelfLocalNoGroup()
            BookGroup.IdVideo -> flowShelfVideo()
            BookGroup.IdError -> flowShelfUpdateError()
            else -> flowShelfByUserGroup(groupId)
        }
    }

    @Query(
        """
        select * from books where type & ${BookType.text} > 0
        and type & ${BookType.local} = 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        and (select show from book_groups where groupId = ${BookGroup.IdNetNone}) != 1
        """
    )
    fun flowRoot(): Flow<List<Book>>

    @Query("SELECT * FROM books order by durChapterTime desc")
    fun flowAll(): Flow<List<Book>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (COALESCE((SELECT sum(groupId) FROM book_groups where groupId > 0 and show = 0), 0) & `group`) = 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfAll(): Flow<List<BookShelfDisplay>>

    /**
     * 书架数量轻量统计（ADR-05）：口径与 [flowShelfAll] 完全一致（notShelf 位 + 隐藏分组过滤），
     * 避免「我的」页为取数量物化全量书架投影行。
     */
    @Query(
        """
        SELECT count(*) FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (COALESCE((SELECT sum(groupId) FROM book_groups where groupId > 0 and show = 0), 0) & `group`) = 0
        """
    )
    fun countShelfAll(): Int

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.text}) > 0
        AND (type & ${BookType.local}) = 0
        AND ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        AND (select show from book_groups where groupId = ${BookGroup.IdNetNone}) != 1
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfRoot(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.audio}) > 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfAudio(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.video}) > 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfVideo(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.local}) > 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfLocal(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.audio}) = 0
        AND (type & ${BookType.local}) = 0
        AND (type & ${BookType.video}) = 0
        AND ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfNetNoGroup(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.local}) > 0
        AND ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfLocalNoGroup(): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (`group` & :group) > 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfByUserGroup(group: Long): Flow<List<BookShelfDisplay>>

    @Query(
        """
        SELECT bookUrl, origin, originName, name, author, intro, customIntro, customTag, coverUrl, customCoverUrl,
        type, `group`, latestChapterTitle, latestChapterTime, lastCheckCount, totalChapterNum,
        durChapterTitle, durChapterIndex, durChapterTime, canUpdate, `order`, readConfig
        FROM books
        WHERE (type & ${BookType.notShelf}) = 0
        AND (type & ${BookType.updateError}) > 0
        ORDER BY durChapterTime DESC
        """
    )
    fun flowShelfUpdateError(): Flow<List<BookShelfDisplay>>

    @Query("SELECT bookUrl, name, author, (type & ${BookType.notShelf}) > 0 AS isNotShelf FROM books")
    fun flowShelfIdentities(): Flow<List<BookShelfIdentity>>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName, coverUrl, customCoverUrl,
        durChapterTime, type FROM books
        WHERE bookUrl IN (:bookUrls)
        """
    )
    fun getDisplayInfosByUrls(bookUrls: List<String>): List<BookDisplayInfo>

    @Query(
        """
        SELECT bookUrl, name, author, origin, originName, coverUrl, customCoverUrl,
        durChapterTime, type FROM books
        WHERE name IN (:names)
        AND bookUrl = (
            SELECT b2.bookUrl FROM books b2
            WHERE b2.name = books.name
            ORDER BY b2.durChapterTime DESC, b2.bookUrl ASC
            LIMIT 1
        )
        """
    )
    fun getLatestDisplayInfosByNames(names: List<String>): List<BookDisplayInfo>

    @Query(
        """
        SELECT b.bookUrl, b.name, b.author, b.origin, b.originName, b.coverUrl, b.customCoverUrl,
        b.durChapterTime, b.type FROM books b JOIN book_search_fts ON b.bookUrl = book_search_fts.bookUrl
        WHERE book_search_fts MATCH :key
        AND (COALESCE((SELECT sum(groupId) FROM book_groups where groupId > 0 and show = 0), 0) & b.`group`) = 0
        ORDER BY b.durChapterTime DESC
        LIMIT :limit
        """
    )
    fun flowSearchDisplayInfos(key: String, limit: Int = 80): Flow<List<BookDisplayInfo>>

    @Query("SELECT * FROM books WHERE type & ${BookType.audio} > 0")
    fun flowAudio(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE type & ${BookType.video} > 0")
    fun flowVideo(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE type & ${BookType.local} > 0")
    fun flowLocal(): Flow<List<Book>>

    @Query(
        """
        select * from books where type & ${BookType.audio} = 0 and type & ${BookType.local} = 0 and type & ${BookType.video} = 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        """
    )
    fun flowNetNoGroup(): Flow<List<Book>>

    @Query(
        """
        select * from books where type & ${BookType.local} > 0
        and ((SELECT sum(groupId) FROM book_groups where groupId > 0) & `group`) = 0
        """
    )
    fun flowLocalNoGroup(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE (`group` & :group) > 0")
    fun flowByUserGroup(group: Long): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE instr(lower(name), lower(:key)) > 0 or instr(lower(author), lower(:key)) > 0")
    fun flowSearch(key: String): Flow<List<Book>>

    @Query("SELECT * FROM books where type & ${BookType.updateError} > 0 order by durChapterTime desc")
    fun flowUpdateError(): Flow<List<Book>>

    @Query("SELECT * FROM books WHERE (`group` & :group) > 0")
    fun getBooksByGroup(group: Long): List<Book>

    @Query("SELECT * FROM books WHERE `name` in (:names)")
    fun findByName(vararg names: String): List<Book>

    @Query("select * from books where originName = :fileName")
    fun getBookByFileName(fileName: String): Book?

    @Query("SELECT * FROM books WHERE bookUrl = :bookUrl")
    fun getBook(bookUrl: String): Book?

    @Query("SELECT * FROM books WHERE bookUrl IN (:bookUrls)")
    fun getBooks(bookUrls: List<String>): List<Book>

    fun getBooksSafe(bookUrls: List<String>, chunkSize: Int = 100): List<Book> {
        if (bookUrls.isEmpty()) return emptyList()
        val bookMap = bookUrls
            .filter { it.isNotBlank() }
            .distinct()
            .chunked(chunkSize)
            .flatMap { getBooks(it) }
            .associateBy { it.bookUrl }
        return bookUrls.mapNotNull { bookMap[it] }
    }

    @Query("SELECT * FROM books WHERE name = :name and author = :author")
    fun getBook(name: String, author: String): Book?

    @Query("""select distinct bs.* from books, book_sources bs 
        where origin == bookSourceUrl and origin not like '${BookType.localTag}%' 
        and origin not like '${BookType.webDavTag}%'""")
    fun getAllUseBookSource(): List<BookSource>

    /**
     * P1/B1-② 书源引用书籍数：左表为书源（无引用者计 0），子查询按 `origin` 聚合书籍数。
     * 排除本地书（`loc_book` 与 `loc_book::xxx` 两种形态）与 WebDAV 书（`webDav::` 前缀）。
     * 注：`loc_book` 用等值比较而非 `LIKE 'loc_book%'`——后者中的 `_` 是单字符通配符会误匹配。
     * 触发口径：仅随 `book_sources` 变化推送（书籍表变化由页面在结构化变更点主动刷新，避免翻页级重算）。
     */
    @Query(
        """
        SELECT bs.bookSourceUrl AS bookSourceUrl, IFNULL(cnt.c, 0) AS bookCount
        FROM book_sources bs
        LEFT JOIN (
            SELECT origin AS srcUrl, COUNT(*) AS c
            FROM books
            WHERE origin <> '${BookType.localTag}'
              AND origin NOT LIKE '${BookType.localTag}::%'
              AND origin NOT LIKE '${BookType.webDavTag}%'
            GROUP BY origin
        ) cnt ON cnt.srcUrl = bs.bookSourceUrl
        """
    )
    fun flowBookCountByOrigin(): Flow<List<SourceBookCount>>

    /** P1/B1-② 一次性取书源引用书籍数（供"页面进入/结构变更"时主动刷新，避免把 books 纳入观察表） */
    @Query(
        """
        SELECT bs.bookSourceUrl AS bookSourceUrl, IFNULL(cnt.c, 0) AS bookCount
        FROM book_sources bs
        LEFT JOIN (
            SELECT origin AS srcUrl, COUNT(*) AS c
            FROM books
            WHERE origin <> '${BookType.localTag}'
              AND origin NOT LIKE '${BookType.localTag}::%'
              AND origin NOT LIKE '${BookType.webDavTag}%'
            GROUP BY origin
        ) cnt ON cnt.srcUrl = bs.bookSourceUrl
        """
    )
    suspend fun getBookCountByOrigin(): List<SourceBookCount>

    @Query("SELECT * FROM books WHERE name = :name and origin = :origin")
    fun getBookByOrigin(name: String, origin: String): Book?

    @get:Query("select count(bookUrl) from books where (SELECT sum(groupId) FROM book_groups)")
    val noGroupSize: Int

    @get:Query("SELECT * FROM books where type & ${BookType.local} = 0")
    val webBooks: List<Book>

    @get:Query("SELECT * FROM books where type & ${BookType.local} = 0 and canUpdate = 1")
    val hasUpdateBooks: List<Book>

    @get:Query(
        """
        SELECT bookUrl, origin, type, totalChapterNum, durChapterIndex, readConfig
        FROM books
        WHERE type & ${BookType.local} = 0
        AND canUpdate = 1
        """
    )
    val updateBookInfos: List<BookUpdateInfo>

    @get:Query("SELECT * FROM books")
    val all: List<Book>

    @Query("SELECT * FROM books where type & :type > 0 and type & ${BookType.local} = 0")
    fun getByTypeOnLine(type: Int): List<Book>

    /**
     * 缓存管理轻量候选（ADR-01）：只读匹配缓存目录需要的 bookUrl/name，
     * 避免全字段物化数千本在线书；命中后再用 [getBooksByUrls] 取完整实体。
     */
    @Query("SELECT bookUrl, name FROM books where type & :type > 0 and type & ${BookType.local} = 0")
    fun getOnlineCacheCandidates(type: Int): List<io.legado.app.data.entities.CacheBookCandidate>

    /** 按 bookUrl 集合取完整书籍（IN 查询；调用方需保证非空，空集合直接走 Kotlin 空返回）。 */
    @Query("SELECT * FROM books WHERE bookUrl IN (:urls)")
    fun getBooksByUrls(urls: List<String>): List<Book>

    @get:Query("SELECT * FROM books where type & ${BookType.text} > 0 ORDER BY durChapterTime DESC limit 1")
    val lastReadBook: Book?

    @get:Query("SELECT bookUrl FROM books")
    val allBookUrls: List<String>

    @get:Query("SELECT bookUrl, name, author, customTag, type, `group` FROM books")
    val allTagInfos: List<BookTagInfo>

    @get:Query("SELECT COUNT(*) FROM books")
    val allBookCount: Int

    @get:Query("select min(`order`) from books")
    val minOrder: Int

    @get:Query("select max(`order`) from books")
    val maxOrder: Int

    @Query("select exists(select 1 from books where origin = :origin)")
    fun hasBookByOrigin(origin: String): Boolean

    /** 引用了该书源的书籍数（移入回收站前警示用）。 */
    @Query("select count(*) from books where origin = :origin")
    fun countBooksByOrigin(origin: String): Int

    @Query("update books set origin = :newUrl where origin = :oldUrl")
    fun updateOrigin(oldUrl: String, newUrl: String): Int

    @Query("select exists(select 1 from books where bookUrl = :bookUrl)")
    fun has(bookUrl: String): Boolean

    @Query("select exists(select 1 from books where name = :name and author = :author)")
    fun has(name: String, author: String): Boolean

    @Query(
        """select exists(select 1 from books where type & ${BookType.local} > 0 
        and (originName = :fileName or (origin != '${BookType.localTag}' and origin like '%' || :fileName)))"""
    )
    fun hasFile(fileName: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertRaw(vararg book: Book)

    @Update
    fun updateRaw(vararg book: Book)

    @Transaction
    fun insert(vararg book: Book) {
        book.forEach { it.sanitizeForStorage() }
        insertRaw(*book)
        book.forEach { upsertSearchRow(it) }
    }

    @Transaction
    fun update(vararg book: Book) {
        book.forEach { it.sanitizeForStorage() }
        updateRaw(*book)
        book.forEach { upsertSearchRow(it) }
    }

    @Delete
    fun deleteRaw(vararg book: Book)

    @Transaction
    fun delete(vararg book: Book) {
        book.forEach { appDb.bookSearchFtsDao.deleteByBookUrl(it.bookUrl) }
        deleteRaw(*book)
    }

    /**
     * 用新书对象替换旧书。
     *
     * ⚠ T0-13：`delete(book)` 会触发 `chapters` 表的 `ON DELETE CASCADE`（见 `BookChapter.kt`），
     * 把整本章节清空。9 个调用点（详情页/阅读中/书架更新/漫画/音频/缓存管理…）都是
     * 「replace 之后各自 `delByBook + insert` 重建章节」——中途被杀/抛错就留下**无章节的书**。
     * 因此同 `bookUrl` 时改走整行更新（不动行 ⇒ 不触发 CASCADE），仅 URL 变更才 delete+insert。
     */
    @Transaction
    fun replace(oldBook: Book, newBook: Book) {
        newBook.sanitizeForStorage()
        if (oldBook.bookUrl == newBook.bookUrl) {
            if (has(oldBook.bookUrl)) {
                updateRaw(newBook)
            } else {
                insertRaw(newBook)
            }
            // 搜索索引同步（缺陷修复）：原实现只写 books 表，改名/纠正作者后按新名搜不到、
            // 旧名仍命中。与 update() 同口径补索引。
            upsertSearchRow(newBook)
            return
        }
        // bookUrl 变更：旧行必须删除，章节由调用点重建；书签/划线按 name+author 归属，不受影响
        // delete() 内部会按旧 bookUrl 删除 FTS 行（见 delete 默认方法）
        delete(oldBook)
        insertRaw(newBook)
        // 新 URL 必须重建索引，否则该书从书架搜索消失直到下次重启全量回填
        upsertSearchRow(newBook)
    }

    @Query("update books set durChapterPos = :pos where bookUrl = :bookUrl")
    fun upProgress(bookUrl: String, pos: Int)

    @Query(
        """
        update books set
        lastCheckCount = :lastCheckCount,
        durChapterTitle = :durChapterTitle,
        durChapterIndex = :durChapterIndex,
        durChapterPos = :durChapterPos,
        durChapterTime = :durChapterTime
        where bookUrl = :bookUrl
        """
    )
    fun updateReadProgress(
        bookUrl: String,
        lastCheckCount: Int,
        durChapterTitle: String?,
        durChapterIndex: Int,
        durChapterPos: Int,
        durChapterTime: Long
    )

    @Query("update books set customTag = :customTag where bookUrl = :bookUrl")
    fun updateCustomTag(bookUrl: String, customTag: String?)

    /**
     * 单列更新「最近阅读时间」（R 批 Q8，2026-09-26）。
     *
     * 为什么必须有这个 API：`ReadBook.markRecentRead` 原先走 `book.durChapterTime = now; book.update()`，
     * 而 `Book.update()` = `@Update` **整行写** ⇒ 会把内存快照里的**全部列**回写，覆盖掉并发协程
     * 在这期间的修改（如 `latestChapterTitle` / `durChapterIndex` / `group` 的更新被静默回滚 = lost update）。
     * 「只戳时间」的场景（最近在读打点，频率高）用单列写既避免丢更新，也少写 30+ 列。
     */
    @Query("update books set durChapterTime = :readTime where bookUrl = :bookUrl")
    fun updateReadTime(bookUrl: String, readTime: Long)

    @Query("update books set `group` = :newGroupId where `group` = :oldGroupId")
    fun upGroup(oldGroupId: Long, newGroupId: Long)

    @Query("update books set `group` = `group` - :group where `group` & :group > 0")
    fun removeGroup(group: Long)

    /**
     * 清理「临时书」（非书架书）——**身份化清理**（R 批 Q7，2026-09-26）。
     *
     * 为什么不能全删：临时书由搜索/发现浏览创建，而用户可能**直接从搜索结果进入阅读**——
     * 这条路径会经 `ReadBook.markRecentRead` 往 `readRecentBooks` 写一条阅读身份记录。
     * 原实现 `delete from books where type & notShelf > 0`（`MainViewModel.init` 每次启动调用）
     * 会把这些书一并删掉 ⇒ ①该书的阅读进度、章节缓存索引全部丢失 ②`readRecentBooks` 留下
     * 「指向已不存在书」的悬空行（`ReadRecentBookDao.recentBooks` 是 inner join ⇒ 条目静默消失）。
     *
     * 身份化口径：**凡有阅读身份记录（`readRecentBooks` 命中）的临时书一律保留**，其余照旧清理
     * ⇒ 既维持「搜索过的书不进书架」的既有语义，又不丢用户真正读过的书。
     */
    @Query(
        """
        delete from books
        where type & ${BookType.notShelf} > 0
        and bookUrl not in (select bookUrl from readRecentBooks)
        """
    )
    fun deleteTempByIdentity()
}

/** P1/B1-② 书源引用书籍数（查询投影） */
data class SourceBookCount(
    val bookSourceUrl: String,
    val bookCount: Int
)

data class BookShelfIdentity(
    val bookUrl: String,
    val name: String,
    val author: String,
    val isNotShelf: Boolean
)

data class BookTagInfo(
    val bookUrl: String,
    val name: String,
    val author: String,
    val customTag: String?,
    val type: Int,
    val group: Long
)

@TypeConverters(Book.Converters::class)
data class BookUpdateInfo(
    val bookUrl: String,
    val origin: String,
    val type: Int,
    val totalChapterNum: Int,
    val durChapterIndex: Int,
    val readConfig: Book.ReadConfig?
) {
    val isLocal: Boolean
        get() {
            if (type == 0) {
                return origin == BookType.localTag || origin.startsWith(BookType.webDavTag)
            }
            return type and BookType.local > 0
        }

    fun getUnreadChapterNum(): Int {
        val config = readConfig ?: return max(totalChapterNum - durChapterIndex - 1, 0)
        if (!config.readSimulating) {
            return max(totalChapterNum - durChapterIndex - 1, 0)
        }
        val startDate = config.startDate ?: return max(totalChapterNum - durChapterIndex - 1, 0)
        val daysPassed = ChronoUnit.DAYS.between(startDate, LocalDate.now()).toInt() + 1
        val chaptersToUnlock =
            max(0, (config.startChapter ?: 0) + (daysPassed * config.dailyChapters))
        return max(min(totalChapterNum, chaptersToUnlock) - durChapterIndex - 1, 0)
    }
}

@TypeConverters(Book.Converters::class)
data class BookShelfDisplay(
    val bookUrl: String,
    val origin: String,
    val originName: String,
    val name: String,
    val author: String,
    val intro: String?,
    val customIntro: String?,
    val customTag: String?,
    val coverUrl: String?,
    val customCoverUrl: String?,
    val type: Int,
    val group: Long,
    val latestChapterTitle: String?,
    val latestChapterTime: Long,
    val lastCheckCount: Int,
    val totalChapterNum: Int,
    val durChapterTitle: String?,
    val durChapterIndex: Int,
    val durChapterTime: Long,
    val canUpdate: Boolean,
    val order: Int,
    val readConfig: Book.ReadConfig?
) {
    val isLocal: Boolean
        get() {
            if (type == 0) {
                return origin == BookType.localTag || origin.startsWith(BookType.webDavTag)
            }
            return type and BookType.local > 0
        }

    val isAudio: Boolean
        get() = type and BookType.audio > 0

    val isVideo: Boolean
        get() = type and BookType.video > 0

    val isImage: Boolean
        get() = type and BookType.image > 0

    fun getDisplayCover(): String? {
        return if (customCoverUrl.isNullOrEmpty()) coverUrl else customCoverUrl
    }

    fun getDisplayIntro(): String? {
        return if (customIntro.isNullOrEmpty()) intro else customIntro
    }

    fun getUnreadChapterNum(): Int {
        return max(simulatedTotalChapterNum() - durChapterIndex - 1, 0)
    }

    private fun simulatedTotalChapterNum(): Int {
        val config = readConfig ?: return totalChapterNum
        if (!config.readSimulating) {
            return totalChapterNum
        }
        val startDate = config.startDate ?: return totalChapterNum
        val daysPassed = ChronoUnit.DAYS.between(startDate, LocalDate.now()).toInt() + 1
        val chaptersToUnlock =
            max(0, (config.startChapter ?: 0) + (daysPassed * config.dailyChapters))
        return min(totalChapterNum, chaptersToUnlock)
    }

    fun toMinimalBook(): Book {
        return Book(
            bookUrl = bookUrl,
            origin = origin,
            originName = originName,
            name = name,
            author = author,
            customTag = customTag,
            coverUrl = coverUrl,
            customCoverUrl = customCoverUrl,
            type = type,
            group = group,
            latestChapterTitle = latestChapterTitle,
            latestChapterTime = latestChapterTime,
            lastCheckCount = lastCheckCount,
            totalChapterNum = totalChapterNum,
            durChapterTitle = durChapterTitle,
            durChapterIndex = durChapterIndex,
            durChapterTime = durChapterTime,
            canUpdate = canUpdate,
            order = order,
            readConfig = readConfig
        )
    }
}

data class BookDisplayInfo(
    val bookUrl: String,
    val name: String,
    val author: String,
    val origin: String,
    val originName: String,
    val coverUrl: String?,
    val customCoverUrl: String?,
    val durChapterTime: Long,
    val type: Int
) {
    fun toBook(): Book {
        return Book(
            bookUrl = bookUrl,
            name = name,
            author = author,
            origin = origin,
            originName = originName,
            coverUrl = coverUrl,
            customCoverUrl = customCoverUrl,
            durChapterTime = durChapterTime,
            type = type
        )
    }
}

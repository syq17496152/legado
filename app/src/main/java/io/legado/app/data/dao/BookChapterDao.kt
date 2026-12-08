package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import io.legado.app.data.entities.BookChapter

@Dao
interface BookChapterDao {

    // 目录标题搜索用 instr(lower(...)) 而非 LIKE：LIKE 的 %/_ 是通配符，
    // 用户输入「%」会命中全部章节并造成近似全表扫描；lower 两侧保持原 LIKE 的 ASCII 大小写不敏感语义。
    @Query("SELECT * FROM chapters where bookUrl = :bookUrl and instr(lower(title), lower(:key)) > 0 order by `index`")
    fun search(bookUrl: String, key: String): List<BookChapter>

    /**
     * R-SRV-01：跨书目录搜索（不限定 bookUrl）。
     *
     * `isVolume = 0` 排除卷名行；`limit` 由调用方给硬上限（默认 200），避免一次返回全库目录。
     */
    @Query("SELECT * FROM chapters where isVolume = 0 and instr(lower(title), lower(:key)) > 0 order by bookUrl, `index` limit :limit")
    fun searchAll(key: String, limit: Int): List<BookChapter>

    @Query("SELECT * FROM chapters where bookUrl = :bookUrl and `index` >= :start and `index` <= :end and instr(lower(title), lower(:key)) > 0 order by `index`")
    fun search(bookUrl: String, key: String, start: Int, end: Int): List<BookChapter>

    @Query("select * from chapters where bookUrl = :bookUrl order by `index`")
    fun getChapterList(bookUrl: String): List<BookChapter>

    @Query("select * from chapters where bookUrl = :bookUrl and `index` >= :start and `index` <= :end order by `index`")
    fun getChapterList(bookUrl: String, start: Int, end: Int): List<BookChapter>

    @Query("select * from chapters where bookUrl = :bookUrl and `index` = :index")
    fun getChapter(bookUrl: String, index: Int): BookChapter?

    @Query("select * from chapters where bookUrl = :bookUrl and `title` = :title")
    fun getChapter(bookUrl: String, title: String): BookChapter?

    @Query("select count(url) from chapters where bookUrl = :bookUrl")
    fun getChapterCount(bookUrl: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg bookChapter: BookChapter)

    @Update
    fun update(vararg bookChapter: BookChapter)

    @Query("delete from chapters where bookUrl = :bookUrl")
    fun delByBook(bookUrl: String)

    @Query("update chapters set wordCount = :wordCount where bookUrl = :bookUrl and url = :url")
    fun upWordCount(bookUrl: String, url: String, wordCount: String)

}
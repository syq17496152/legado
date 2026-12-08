package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.legado.app.data.entities.BookSearchFts

/** N-09：书架搜索 FTS4 索引读写。 */
@Dao
interface BookSearchFtsDao {

    @Query("DELETE FROM book_search_fts WHERE bookUrl = :bookUrl")
    fun deleteByBookUrl(bookUrl: String)

    @Insert
    fun insert(row: BookSearchFts)

    /** 批量写入（全量重建分批用，避免逐条事务占住单写连接）。 */
    @Insert
    fun insertAll(rows: List<BookSearchFts>)

    @get:Query("SELECT count(*) FROM book_search_fts")
    val count: Int

    @Query("DELETE FROM book_search_fts")
    fun clear()

    /** MATCH 查询：入参必须是已切分并加前缀星号的表达式（见 BookSearchIndexer.tokenizeQuery）。 */
    @Query("SELECT bookUrl FROM book_search_fts WHERE book_search_fts MATCH :match")
    fun searchBookUrls(match: String): List<String>
}

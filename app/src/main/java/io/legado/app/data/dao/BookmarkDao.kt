package io.legado.app.data.dao

import androidx.room.*
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.BookSearchIndexer
import kotlinx.coroutines.flow.Flow


@Dao
interface BookmarkDao {

    @get:Query(
        """
        select * from bookmarks order by bookName collate localized, bookAuthor collate localized, chapterIndex, chapterPos
    """
    )
    val all: List<Bookmark>

    @Query("select * from bookmarks order by bookName collate localized, bookAuthor collate localized, chapterIndex, chapterPos")
    fun flowAll(): Flow<List<Bookmark>>

    @Query(
        """select * from bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        order by chapterIndex"""
    )
    fun flowByBook(bookName: String, bookAuthor: String): Flow<List<Bookmark>>

    @Query(
        """SELECT * FROM bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        and (instr(lower(chapterName), lower(:key)) > 0 or instr(lower(content), lower(:key)) > 0)
        order by chapterIndex"""
    )
    fun flowSearch(bookName: String, bookAuthor: String, key: String): Flow<List<Bookmark>>

    @Query(
        """select * from bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        order by chapterIndex"""
    )
    fun getByBook(bookName: String, bookAuthor: String): List<Bookmark>

    @Query(
        """SELECT * FROM bookmarks 
        where bookName = :bookName and bookAuthor = :bookAuthor 
        and (instr(lower(chapterName), lower(:key)) > 0 or instr(lower(content), lower(:key)) > 0)
        order by chapterIndex"""
    )
    fun search(bookName: String, bookAuthor: String, key: String): List<Bookmark>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertRaw(vararg bookmark: Bookmark)

    @Update
    fun updateRaw(bookmark: Bookmark)

    @Delete
    fun deleteRaw(vararg bookmark: Bookmark)

    // N-09：书签（笔记）变更后在同一事务内回填对应书籍的 FTS 索引
    @Transaction
    fun insert(vararg bookmark: Bookmark) {
        insertRaw(*bookmark)
        bookmark.forEach { BookSearchIndexer.reindexByBookIdentity(it.bookName, it.bookAuthor) }
    }

    @Transaction
    fun update(bookmark: Bookmark) {
        updateRaw(bookmark)
        BookSearchIndexer.reindexByBookIdentity(bookmark.bookName, bookmark.bookAuthor)
    }

    @Transaction
    fun delete(vararg bookmark: Bookmark) {
        val identities = bookmark.map { it.bookName to it.bookAuthor }.distinct()
        deleteRaw(*bookmark)
        identities.forEach { BookSearchIndexer.reindexByBookIdentity(it.first, it.second) }
    }

}
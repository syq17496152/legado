package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Fts4

/**
 * N-09：书架搜索 FTS4 索引表（独立索引，不侵入 Book 表）。
 *
 * 中文处理：Android SQLite 无 ngram tokenizer，`simple` 分词器会把整段中文当一个 token，
 * 无法子串命中 ⇒ 入库前由 [io.legado.app.help.book.BookSearchTokenizer] 按字切分（空格分隔单字），
 * 查询时同样切分并以 `token*` 前缀匹配。
 *
 * `pinyin` 列预留：拼音方案选型（内置轻量表 vs 三方库）见 spec Open Questions，未定前留空。
 */
@Fts4
@Entity(tableName = "book_search_fts")
data class BookSearchFts(
    val bookUrl: String = "",
    /** 已按字切分的书名（如“斗 破 苍 穹”） */
    val bookName: String = "",
    /** 已按字切分的作者 */
    val author: String = "",
    /** 笔记正文（已按字切分；书签按书名+作者归属到书） */
    val noteText: String = "",
    /** 拼音（首字母/全拼），选型未定暂空 */
    val pinyin: String = "",
)

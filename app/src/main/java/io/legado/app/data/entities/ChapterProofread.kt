package io.legado.app.data.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * W4-5.6（R-NS-05）：章节校对**正式层**。
 *
 * 设计约束（见《施工级深挖-W4AI域》§三）：
 * 1. 原正文**永不改写** —— 本表只存「相对原正文的增量 diff」，阅读时按开关叠加；
 * 2. 同一章多次校对按 [version] 递增（`chapterHash + version` 唯一），旧版本不删可回退；
 * 3. 只存 diff 不存全文，控制体积（`diffJson` 见 [io.legado.app.help.ai.ProofreadOverlay]）。
 *
 * [chapterHash] 是**校对基准正文**（正文处理入口的原始缓存正文）的 MD5：
 * 正文变了（换源/更新/替换规则改动导致 hash 变化）就不再叠加，避免把 diff 套到别处。
 */
@Entity(
    tableName = "chapter_proofreads",
    indices = [
        Index(value = ["chapterHash", "version"], unique = true),
        Index(value = ["chapterHash", "status"])
    ]
)
data class ChapterProofread(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(defaultValue = "")
    val chapterHash: String = "",
    @ColumnInfo(defaultValue = "1")
    val version: Int = 1,
    @ColumnInfo(defaultValue = "")
    val diffJson: String = "",
    @ColumnInfo(defaultValue = "")
    val model: String = "",
    @ColumnInfo(defaultValue = "0")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "active")
    val status: String = STATUS_ACTIVE
) {
    companion object {
        /** 当前生效版本（同一章只会有一条 active） */
        const val STATUS_ACTIVE = "active"

        /** 被更高版本取代（保留以便回退比对） */
        const val STATUS_SUPERSEDED = "superseded"

        /** 用户显式回退（不再叠加，原文生效） */
        const val STATUS_REVERTED = "reverted"
    }
}

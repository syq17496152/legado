package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.legado.app.data.entities.AiFeedback

/**
 * W4-5.8（R-NS-07）AI 反馈 DAO。
 *
 * 状态字面量（`accept` / `reject`）与实体常量同口径 —— 注解 SQL 无法引用 Kotlin 常量，
 * 由 `AiFeedbackDaoContractTest` 锁定。
 */
@Dao
interface AiFeedbackDao {

    @Insert
    fun insert(feedback: AiFeedback): Long

    /** 某本书某类提案在 [since] 之后的反馈（保护期判定用；新→旧）。 */
    @Query("SELECT * FROM ai_feedback WHERE bookUrl = :bookUrl AND targetType = :targetType AND createdAt >= :since ORDER BY createdAt DESC")
    fun listSince(bookUrl: String, targetType: String, since: Long): List<AiFeedback>

    /** 全部反馈（CSV 导出；新→旧，带上限防内存爆）。 */
    @Query("SELECT * FROM ai_feedback ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun listAll(limit: Int = 5000): List<AiFeedback>

    @Query("SELECT * FROM ai_feedback WHERE bookUrl = :bookUrl ORDER BY createdAt DESC")
    fun listByBook(bookUrl: String): List<AiFeedback>

    /** 保留清理（导出前的历史归档策略，默认 180 天）。 */
    @Query("DELETE FROM ai_feedback WHERE createdAt < :before")
    fun deleteBefore(before: Long): Int

    @Query("DELETE FROM ai_feedback WHERE bookUrl = :bookUrl")
    fun deleteByBook(bookUrl: String): Int
}

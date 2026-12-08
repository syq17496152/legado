package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import io.legado.app.data.entities.ChapterProofread

/**
 * W4-5.6（R-NS-05）校对正式层 DAO。
 *
 * 状态字面量与实体常量必须一致（`active` / `superseded` / `reverted`）—— Room 注解里的 SQL
 * 不能引用 Kotlin 常量，故此处用字面量并由 `ChapterProofreadDaoContractTest` 锁定口径。
 */
@Dao
interface ChapterProofreadDao {

    /** 当前生效版本（阅读叠加唯一入口）。 */
    @Query("SELECT * FROM chapter_proofreads WHERE chapterHash = :chapterHash AND status = 'active' ORDER BY version DESC LIMIT 1")
    fun getActive(chapterHash: String): ChapterProofread?

    /** 全部历史版本（新→旧，供回退/审计）。 */
    @Query("SELECT * FROM chapter_proofreads WHERE chapterHash = :chapterHash ORDER BY version DESC")
    fun getAll(chapterHash: String): List<ChapterProofread>

    /** 下一版本号 = 历史最大版本 + 1。 */
    @Query("SELECT MAX(version) FROM chapter_proofreads WHERE chapterHash = :chapterHash")
    fun maxVersion(chapterHash: String): Int?

    @Insert
    fun insert(record: ChapterProofread): Long

    /** 新版本落库前把同章旧 active 降级（同一章只保留一条生效）。 */
    @Query("UPDATE chapter_proofreads SET status = 'superseded' WHERE chapterHash = :chapterHash AND status = 'active'")
    fun supersedeActive(chapterHash: String): Int

    @Query("UPDATE chapter_proofreads SET status = :status WHERE id = :id")
    fun updateStatus(id: Long, status: String): Int

    /** 整章回退（所有未回退版本 → reverted）；返回受影响行数。 */
    @Query("UPDATE chapter_proofreads SET status = 'reverted' WHERE chapterHash = :chapterHash AND status != 'reverted'")
    fun revertByHash(chapterHash: String): Int

    @Query("DELETE FROM chapter_proofreads WHERE chapterHash = :chapterHash")
    fun deleteByHash(chapterHash: String): Int
}

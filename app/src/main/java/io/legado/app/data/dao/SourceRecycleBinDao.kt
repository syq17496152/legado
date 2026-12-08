package io.legado.app.data.dao

import androidx.room.*
import io.legado.app.data.entities.SourceRecycleBin

/**
 * AD-04: 规则回收站 DAO（B7，参考 youfengknight_Legado_Max）
 */
@Dao
interface SourceRecycleBinDao {

    @Query("select * from source_recycle_bin order by deletedAt desc, id desc")
    fun flowAll(): kotlinx.coroutines.flow.Flow<List<SourceRecycleBin>>

    @Query("select * from source_recycle_bin where type = :type order by deletedAt desc, id desc")
    fun flowByType(type: String): kotlinx.coroutines.flow.Flow<List<SourceRecycleBin>>

    @Query("select * from source_recycle_bin where id = :id")
    fun getById(id: Long): SourceRecycleBin?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg items: SourceRecycleBin)

    @Delete
    fun delete(vararg items: SourceRecycleBin)

    @Query("delete from source_recycle_bin where id = :id")
    fun deleteById(id: Long)

    /** 按类型清空（回收站「清空该分类」真正删除）；返回删除条数。 */
    @Query("delete from source_recycle_bin where type = :type")
    fun deleteByType(type: String): Int

    /** 同 type+key 去重（同一对象还原后再次移入时清除旧记录）。 */
    @Query("delete from source_recycle_bin where type = :type and key = :key")
    fun deleteByTypeAndKey(type: String, key: String): Int

    /** 按类型 + 键集合查询（移入后「撤销」还原用）。 */
    @Query("select * from source_recycle_bin where type = :type and key in (:keys)")
    fun getByTypeAndKeys(type: String, keys: List<String>): List<SourceRecycleBin>

    @Query("delete from source_recycle_bin")
    fun deleteAll()
}

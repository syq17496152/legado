package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import io.legado.app.constant.AppPattern
import io.legado.app.data.entities.RssSource
import io.legado.app.utils.cnCompare
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

@Dao
interface RssSourceDao {

    @Query("select * from rssSources where sourceUrl = :key")
    fun getByKey(key: String): RssSource?

    @Query("select * from rssSources where sourceUrl in (:sourceUrls)")
    fun getRssSources(vararg sourceUrls: String): List<RssSource>

    @get:Query("SELECT * FROM rssSources order by customOrder")
    val all: List<RssSource>

    /**
     * 所有启用的订阅源（同步，用于 RssSearchScope.getRssSources()）
     */
    @get:Query("SELECT * FROM rssSources where enabled = 1 order by customOrder")
    val allEnabled: List<RssSource>

    @get:Query("select count(sourceUrl) from rssSources")
    val size: Int

    @Query("SELECT * FROM rssSources order by customOrder")
    fun flowAll(): Flow<List<RssSource>>

    /**
     * 订阅文件夹首屏轻量投影（ADR-09）：只取分组/图标/类型/启用/登录地址判定所需字段，
     * 不读取规则/JS 大字段；口径与文件夹原 `sources().filter { it.enabled }` 一致（按 customOrder 排序）。
     */
    @Query(
        "select sourceUrl, sourceName, sourceGroup, sourceIcon, type, enabled, loginUrl " +
            "from rssSources where enabled = 1 order by customOrder asc"
    )
    fun enabledFolderParts(): List<io.legado.app.data.entities.RssSourceFolderItem>

    @Query(
        """SELECT * FROM rssSources
        where instr(lower(sourceName), lower(:key)) > 0
        or instr(lower(sourceUrl), lower(:key)) > 0
        or instr(lower(sourceGroup), lower(:key)) > 0
        or instr(lower(sourceComment), lower(:key)) > 0
        order by customOrder"""
    )
    fun flowSearch(key: String): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources 
        where (sourceGroup = :key
        or sourceGroup like :key || ',%' 
        or sourceGroup like  '%,' || :key
        or sourceGroup like  '%,' || :key || ',%')
        order by customOrder"""
    )
    fun flowGroupSearch(key: String): Flow<List<RssSource>>

    @Query("SELECT * FROM rssSources where enabled = 1 order by customOrder")
    fun flowEnabled(): Flow<List<RssSource>>

    @Query("SELECT * FROM rssSources where enabled = 0 order by customOrder")
    fun flowDisabled(): Flow<List<RssSource>>

    @Query("select * from rssSources where loginUrl is not null and loginUrl != ''")
    fun flowLogin(): Flow<List<RssSource>>

    @Query("select * from rssSources where sourceGroup is null or sourceGroup = '' or sourceGroup like '%未分组%'")
    fun flowNoGroup(): Flow<List<RssSource>>

    @Query("select * from rssSources where type = :type order by customOrder")
    fun flowByType(type: Int): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources
        where type = :type
        and (instr(lower(sourceName), lower(:searchKey)) > 0
            or instr(lower(sourceGroup), lower(:searchKey)) > 0
            or instr(lower(sourceUrl), lower(:searchKey)) > 0
            or instr(lower(sourceComment), lower(:searchKey)) > 0)
        order by customOrder"""
    )
    fun flowByTypeSearch(type: Int, searchKey: String): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources
        where (sourceGroup = :group
        or sourceGroup like :group || ',%'
        or sourceGroup like  '%,' || :group
        or sourceGroup like  '%,' || :group || ',%')
        and (instr(lower(sourceName), lower(:searchKey)) > 0
            or instr(lower(sourceGroup), lower(:searchKey)) > 0
            or instr(lower(sourceUrl), lower(:searchKey)) > 0
            or instr(lower(sourceComment), lower(:searchKey)) > 0)
        order by customOrder"""
    )
    fun flowGroupSearchExact(group: String, searchKey: String): Flow<List<RssSource>>

    @Query("select * from rssSources where enabled = 1 and (sourceGroup is null or sourceGroup = '' or sourceGroup like '%未分组%') order by customOrder")
    fun flowEnabledNoGroup(): Flow<List<RssSource>>

    // F-01 修复：未分组+名称组合查询（onFolderClick 解耦 searchView 后所需）
    @Query(
        """SELECT * FROM rssSources
        where enabled = 1
        and (sourceGroup is null or sourceGroup = '' or sourceGroup like '%未分组%')
        and (instr(lower(sourceName), lower(:searchKey)) > 0
            or instr(lower(sourceGroup), lower(:searchKey)) > 0
            or instr(lower(sourceUrl), lower(:searchKey)) > 0
            or instr(lower(sourceComment), lower(:searchKey)) > 0)
        order by customOrder"""
    )
    fun flowNoGroupSearch(searchKey: String): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources 
        where enabled = 1 
        and (instr(lower(sourceName), lower(:searchKey)) > 0
            or instr(lower(sourceGroup), lower(:searchKey)) > 0
            or instr(lower(sourceUrl), lower(:searchKey)) > 0
            or instr(lower(sourceComment), lower(:searchKey)) > 0)
        order by customOrder"""
    )
    fun flowEnabled(searchKey: String): Flow<List<RssSource>>

    @Query(
        """SELECT * FROM rssSources 
        where enabled = 1 and (sourceGroup = :searchKey
        or sourceGroup like :searchKey || ',%' 
        or sourceGroup like  '%,' || :searchKey
        or sourceGroup like  '%,' || :searchKey || ',%') 
        order by customOrder"""
    )
    fun flowEnabledByGroup(searchKey: String): Flow<List<RssSource>>

    @Query("select distinct sourceGroup from rssSources where trim(sourceGroup) <> ''")
    fun flowGroupsUnProcessed(): Flow<List<String>>

    @Query("select distinct sourceGroup from rssSources where trim(sourceGroup) <> '' and enabled = 1")
    fun flowEnabledGroupsUnProcessed(): Flow<List<String>>

    @get:Query("select distinct sourceGroup from rssSources where trim(sourceGroup) <> ''")
    val allGroupsUnProcessed: List<String>

    @get:Query("select min(customOrder) from rssSources")
    val minOrder: Int

    @get:Query("select max(customOrder) from rssSources")
    val maxOrder: Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg rssSource: RssSource)

    /** T0-17：幂等追加（保留用户对内置项的修改；已存在则跳过） */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIfAbsent(vararg rssSource: RssSource): List<Long>

    @Update
    fun update(vararg rssSource: RssSource)

    @Delete
    fun delete(vararg rssSource: RssSource)

    @Query("delete from rssSources where sourceUrl = :sourceUrl")
    fun delete(sourceUrl: String)

    @Query("delete from rssSources where sourceGroup like 'legado'")
    fun deleteDefault()

    @get:Query("select * from rssSources where sourceGroup is null or sourceGroup = ''")
    val noGroup: List<RssSource>

    @Query("select * from rssSources where sourceGroup like '%' || :group || '%'")
    fun getByGroup(group: String): List<RssSource>

    @Query("select * from rssSources where type = :type and enabled = 1")
    fun getEnabledByType(type: Int): List<RssSource>

    @Query("select exists(select 1 from rssSources where sourceUrl = :key)")
    fun has(key: String): Boolean

    @Query("update rssSources set enabled = :enable where sourceUrl = :sourceUrl")
    fun enable(sourceUrl: String, enable: Boolean)

    @Query("update rssSources set lastHost = :lastHost where sourceUrl = :sourceUrl")
    fun updateLastHost(sourceUrl: String, lastHost: String?)

    /** R24.6：后台刷新完成时间（定点更新，避免整行回写覆盖用户并发修改）。 */
    @Query("update rssSources set lastRefreshTime = :time where sourceUrl = :sourceUrl")
    suspend fun updateLastRefreshTime(sourceUrl: String, time: Long)

    /** R24.7：新内容提醒发出时间（同源 24h 去重用）。 */
    @Query("update rssSources set lastNotifyTime = :time where sourceUrl = :sourceUrl")
    suspend fun updateLastNotifyTime(sourceUrl: String, time: Long)

    @Query("update rssSources set customOrder = :customOrder where sourceUrl = :sourceUrl")
    fun upOrder(sourceUrl: String, customOrder: Int)

    @Transaction
    fun upOrder(sources: List<RssSource>) {
        sources.forEachIndexed { index, source ->
            upOrder(source.sourceUrl, index)
        }
    }

    private fun dealGroups(list: List<String>): List<String> {
        val groups = linkedSetOf<String>()
        list.forEach {
            it.splitNotBlank(AppPattern.splitGroupRegex).forEach { group ->
                groups.add(group)
            }
        }
        return groups.sortedWith { o1, o2 ->
            o1.cnCompare(o2)
        }
    }

    fun allGroups(): List<String> = dealGroups(allGroupsUnProcessed)

    fun flowGroups(): Flow<List<String>> {
        return flowGroupsUnProcessed().map { list ->
            dealGroups(list)
        }.flowOn(IO)
    }

    fun flowEnabledGroups(): Flow<List<String>> {
        return flowEnabledGroupsUnProcessed().map { list ->
            dealGroups(list)
        }.flowOn(IO)
    }

}

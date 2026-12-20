package io.legado.app.help.search

import io.legado.app.data.appDb
import io.legado.app.data.entities.SearchKeyword
import kotlinx.coroutines.flow.Flow

/**
 * R23.1：搜索历史**唯一读写口**（书源 / 订阅 / 正文三类场景共用）。
 *
 * 背景：历史上 `SearchViewModel` / `RssSearchViewModel` / 两个搜索页各写一套
 * `searchKeywordDao.get(...) → usage+1 / insert` 与 type 字面量（0/1），
 * 正文搜索没有历史，且上限与去重口径分散在各处（有的按 usage 排序、有的按时间）。
 *
 * 统一口径（tasks 23.1）：
 * - scene 隔离：BOOK=0 / RSS=1 / CONTENT=2（落库用 [Scene.type]，页面不得再写数字）；
 * - 同词提顶：命中已有词时 usage+1 且刷新 `lastUseTime`，列表按时间倒序即"最新在前"；
 * - 每场景上限 [MAX_PER_SCENE] 条，超出按 `lastUseTime` 淘汰最旧；
 * - 空词/纯空白不入库（避免搜索框回车产生空历史）。
 */
object SearchHistoryRepository {

    /** 每个场景保留的历史条数上限（与 tasks 23.1 一致）。 */
    const val MAX_PER_SCENE = 20

    /**
     * 搜索场景 → `search_keywords.type` 落库值。
     *
     * 0/1 为历史兼容值（书源/订阅），2 为 R23.3 正文搜索新增；列本身是 Int，
     * 无 schema 变更，因此不需要数据库迁移。
     */
    enum class Scene(val type: Int) {
        BOOK(0),
        RSS(1),
        CONTENT(2)
    }

    /** 全部历史（按使用时间倒序 = 最新在前）。 */
    fun flowByTime(scene: Scene): Flow<List<SearchKeyword>> =
        appDb.searchKeywordDao.flowByTime(scene.type)

    /** 输入中的历史联想（LIKE 过滤，仍按使用次数倒序）。 */
    fun flowSearch(scene: Scene, key: String): Flow<List<SearchKeyword>> =
        appDb.searchKeywordDao.flowSearch(scene.type, key)

    /**
     * 记录一次搜索（写入口）。
     *
     * @return true 表示已入库；空词返回 false（调用方可据此跳过 UI 刷新）。
     */
    fun record(
        scene: Scene,
        word: String,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        val key = word.trim()
        if (key.isBlank()) return false
        val dao = appDb.searchKeywordDao
        dao.insert(nextEntry(dao.get(key, scene.type), key, now, scene))
        dao.trimTo(scene.type, MAX_PER_SCENE)
        return true
    }

    /** 清空某场景历史（不影响其它场景）。 */
    fun clear(scene: Scene) {
        appDb.searchKeywordDao.deleteAll(scene.type)
    }

    /** 删除单条（只删同场景同词，防止跨场景误删）。 */
    fun delete(scene: Scene, searchKeyword: SearchKeyword) {
        appDb.searchKeywordDao.get(searchKeyword.word, scene.type)?.let {
            appDb.searchKeywordDao.delete(it)
        }
    }

    /**
     * 纯函数：算出"记录一次"后的实体（可 JVM 单测）。
     *
     * 已有词 → usage+1 + 刷新时间（同词提顶）；新词 → usage=1。
     */
    fun nextEntry(
        existing: SearchKeyword?,
        word: String,
        now: Long,
        scene: Scene
    ): SearchKeyword {
        val key = word.trim()
        return existing?.copy(
            word = key,
            usage = existing.usage + 1,
            lastUseTime = now,
            type = scene.type
        ) ?: SearchKeyword(word = key, usage = 1, lastUseTime = now, type = scene.type)
    }

    /**
     * 纯函数：按"最新在前"排序后裁剪到上限。
     *
     * 只保留最近 [max] 条（同时间戳保持传入顺序，稳定排序），供单测直接断言裁剪口径。
     */
    fun trimToLimit(items: List<SearchKeyword>, max: Int = MAX_PER_SCENE): List<SearchKeyword> =
        items.sortedByDescending { it.lastUseTime }.take(max)
}

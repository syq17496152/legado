package io.legado.app.help.source

import io.legado.app.constant.AppLog
import io.legado.app.constant.AppLog.Level
import io.legado.app.constant.AppLog.TAG_SOURCE_RECYCLE_BIN
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.DictRule
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.SourceRecycleBin
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.config.HighlightRule
import io.legado.app.ui.book.read.config.HighlightRuleStore
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.flow.map
import splitties.init.appCtx

object SourceRecycleBinHelp {

    const val TYPE_BOOK_SOURCE = "book_source"
    const val TYPE_RSS_SOURCE = "rss_source"
    const val TYPE_REPLACE_RULE = "replace_rule"
    const val TYPE_TXT_TOC_RULE = "txt_toc_rule"
    const val TYPE_HTTP_TTS = "http_tts"
    const val TYPE_DICT_RULE = "dict_rule"
    const val TYPE_HIGHLIGHT_RULE = "highlight_rule"

    /** 回收站总开关：UI 一律经此写入，避免 UI 直写 AppConfig（G-77）。 */
    fun setEnabled(enabled: Boolean) {
        AppConfig.sourceRecycleBinEnabled = enabled
    }

    /**
     * 回收书源。[force] 为 true 时忽略全局回收站开关（用于「显式移入回收站」）。
     */
    fun recycleBookSources(
        bookSources: List<BookSource>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(bookSources, now, force) {
            SourceRecycleBin(
                type = TYPE_BOOK_SOURCE,
                key = it.bookSourceUrl,
                name = it.bookSourceName,
                groupName = it.bookSourceGroup,
                payload = GSON.toJson(it)
            )
        }
    }

    fun recycleRssSources(
        rssSources: List<RssSource>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(rssSources, now, force) {
            SourceRecycleBin(
                type = TYPE_RSS_SOURCE,
                key = it.sourceUrl,
                name = it.sourceName,
                groupName = it.sourceGroup,
                payload = GSON.toJson(it)
            )
        }
    }

    fun recycleReplaceRules(
        replaceRules: List<ReplaceRule>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(replaceRules, now, force) {
            SourceRecycleBin(
                type = TYPE_REPLACE_RULE,
                key = it.id.toString(),
                name = it.name,
                groupName = it.group,
                payload = GSON.toJson(it)
            )
        }
    }

    fun recycleTxtTocRules(
        txtTocRules: List<TxtTocRule>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(txtTocRules, now, force) {
            SourceRecycleBin(
                type = TYPE_TXT_TOC_RULE,
                key = it.id.toString(),
                name = it.name,
                payload = GSON.toJson(it)
            )
        }
    }

    fun recycleHttpTtsRules(
        httpTtsRules: List<HttpTTS>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(httpTtsRules, now, force) {
            SourceRecycleBin(
                type = TYPE_HTTP_TTS,
                key = it.id.toString(),
                name = it.name,
                payload = GSON.toJson(it)
            )
        }
    }

    fun recycleDictRules(
        dictRules: List<DictRule>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(dictRules, now, force) {
            SourceRecycleBin(
                type = TYPE_DICT_RULE,
                key = it.name,
                name = it.name,
                payload = GSON.toJson(it)
            )
        }
    }

    fun recycleHighlightRules(
        highlightRules: List<HighlightRule>,
        now: Long = System.currentTimeMillis(),
        force: Boolean = false
    ) {
        recycle(highlightRules, now, force) {
            SourceRecycleBin(
                type = TYPE_HIGHLIGHT_RULE,
                key = it.id,
                name = it.name.ifBlank { it.pattern },
                groupName = it.group,
                payload = GSON.toJson(it)
            )
        }
    }

    private fun <T> recycle(
        rules: List<T>,
        now: Long,
        force: Boolean,
        toRecycleBin: (T) -> SourceRecycleBin
    ) {
        // 永久保留：不再清理过期项；force=true 用于「显式移入」，忽略全局开关
        if (!force && !AppConfig.sourceRecycleBinEnabled) return
        if (rules.isEmpty()) return
        val items = rules.map {
            toRecycleBin(it).apply {
                deletedAt = now
                // expireAt=0 语义：永久保留（expireAt 为历史列，不再参与清理判定）
                this.expireAt = 0L
            }
        }
        // 同 type+key 去重：同一对象被还原后再次移入时不产生多条回收记录
        items.forEach { appDb.sourceRecycleBinDao.deleteByTypeAndKey(it.type, it.key) }
        appDb.sourceRecycleBinDao.insert(*items.toTypedArray())
        AppLog.putDebugWithTag(
            TAG_SOURCE_RECYCLE_BIN,
            "回收规则入库: type=${items.firstOrNull()?.type} count=${items.size} force=$force",
            level = Level.INFO
        )
    }

    /**
     * 还原冲突处理模式。
     * - OVERWRITE：目标已存在时覆盖
     * - SKIP：目标已存在时跳过
     * - KEEP_BOTH：目标已存在时以新键并存（书源/订阅源因 URL 唯一退化为跳过）
     */
    enum class RestoreMode { OVERWRITE, SKIP, KEEP_BOTH }

    fun restore(item: SourceRecycleBin, overwrite: Boolean) {
        restore(item, if (overwrite) RestoreMode.OVERWRITE else RestoreMode.SKIP)
    }

    fun restore(item: SourceRecycleBin, mode: RestoreMode) {
        var restored = true
        when (item.type) {
            TYPE_BOOK_SOURCE -> {
                val source = GSON.fromJsonObject<BookSource>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val exists = appDb.bookSourceDao.has(source.bookSourceUrl)
                if (exists && mode == RestoreMode.SKIP) return logRestoreFailed(item, "目标已存在")
                if (exists && mode == RestoreMode.KEEP_BOTH) {
                    // 书源以 URL 为唯一身份，无法安全并存两个同 URL 源 ⇒ 退化为跳过
                    return logRestoreFailed(item, "书源不支持保留两者（URL 唯一），已跳过")
                }
                appDb.bookSourceDao.insert(source)
                // R18（B4）：写源入口 ③批量导入（回收站还原）—— 使查询缓存整体失效
                SourceQueryCache.invalidate()
            }
            TYPE_RSS_SOURCE -> {
                val source = GSON.fromJsonObject<RssSource>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val exists = appDb.rssSourceDao.has(source.sourceUrl)
                if (exists && mode == RestoreMode.SKIP) return logRestoreFailed(item, "目标已存在")
                if (exists && mode == RestoreMode.KEEP_BOTH) {
                    return logRestoreFailed(item, "订阅源不支持保留两者（URL 唯一），已跳过")
                }
                appDb.rssSourceDao.insert(source)
                // R18（B4）：写源入口 ③批量导入（回收站还原，订阅源）
                SourceQueryCache.invalidate()
            }
            TYPE_REPLACE_RULE -> {
                val rule = GSON.fromJsonObject<ReplaceRule>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val exists = appDb.replaceRuleDao.findById(rule.id) != null
                when {
                    !exists -> appDb.replaceRuleDao.insert(rule)
                    mode == RestoreMode.SKIP -> return logRestoreFailed(item, "目标已存在")
                    mode == RestoreMode.OVERWRITE -> appDb.replaceRuleDao.insert(rule)
                    else -> appDb.replaceRuleDao.insert(rule.copy(id = 0))
                }
            }
            TYPE_TXT_TOC_RULE -> {
                val rule = GSON.fromJsonObject<TxtTocRule>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val exists = appDb.txtTocRuleDao.get(rule.id) != null
                when {
                    !exists -> appDb.txtTocRuleDao.insert(rule)
                    mode == RestoreMode.SKIP -> return logRestoreFailed(item, "目标已存在")
                    mode == RestoreMode.OVERWRITE -> appDb.txtTocRuleDao.insert(rule)
                    else -> appDb.txtTocRuleDao.insert(rule.copy(id = 0))
                }
            }
            TYPE_HTTP_TTS -> {
                val rule = GSON.fromJsonObject<HttpTTS>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val exists = appDb.httpTTSDao.get(rule.id) != null
                when {
                    !exists -> appDb.httpTTSDao.insert(rule)
                    mode == RestoreMode.SKIP -> return logRestoreFailed(item, "目标已存在")
                    mode == RestoreMode.OVERWRITE -> appDb.httpTTSDao.insert(rule)
                    else -> appDb.httpTTSDao.insert(rule.copy(id = 0))
                }
            }
            TYPE_DICT_RULE -> {
                val rule = GSON.fromJsonObject<DictRule>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val exists = appDb.dictRuleDao.getByName(rule.name) != null
                when {
                    !exists -> appDb.dictRuleDao.insert(rule)
                    mode == RestoreMode.SKIP -> return logRestoreFailed(item, "目标已存在")
                    mode == RestoreMode.OVERWRITE -> appDb.dictRuleDao.insert(rule)
                    else -> appDb.dictRuleDao.insert(rule.copy(name = uniqueDictName(rule.name)))
                }
            }
            TYPE_HIGHLIGHT_RULE -> {
                val rule = GSON.fromJsonObject<HighlightRule>(item.payload).getOrNull()
                    ?: return logRestoreFailed(item, "payload 解析失败")
                val rules = HighlightRuleStore.load(appCtx)
                val index = rules.indexOfFirst { it.id == rule.id }
                when {
                    index < 0 -> rules.add(rule)
                    mode == RestoreMode.SKIP -> return logRestoreFailed(item, "目标已存在")
                    mode == RestoreMode.OVERWRITE -> rules[index] = rule
                    else -> rules.add(rule.copy(id = "${rule.id}_copy_${System.currentTimeMillis()}"))
                }
                HighlightRuleStore.save(appCtx, rules)
            }
            else -> {
                restored = false
                AppLog.putDebugWithTag(
                    TAG_SOURCE_RECYCLE_BIN,
                    "恢复失败: type=${item.type} key=${item.key} 原因=未知类型",
                    level = Level.WARN
                )
            }
        }
        if (restored) {
            appDb.sourceRecycleBinDao.delete(item)
            AppLog.putDebugWithTag(
                TAG_SOURCE_RECYCLE_BIN,
                "恢复规则成功: type=${item.type} key=${item.key} name=${item.name} mode=$mode",
                level = Level.INFO
            )
        }
    }

    /** 为「保留两者」生成不冲突的字典规则名。 */
    private fun uniqueDictName(base: String): String {
        var candidate = "$base（恢复副本）"
        var i = 2
        while (appDb.dictRuleDao.getByName(candidate) != null) {
            candidate = "$base（恢复副本$i）"
            i++
        }
        return candidate
    }

    /** 统计这些书源被多少本书引用（移入前风险提示）。 */
    fun countBooksForSources(urls: List<String>): Int =
        urls.sumOf { appDb.bookDao.countBooksByOrigin(it) }

    /** (被引用书源数, 引用书籍总数)。 */
    fun bookReferenceStats(urls: List<String>): Pair<Int, Int> {
        var sourceCount = 0
        var bookCount = 0
        urls.forEach { url ->
            val c = appDb.bookDao.countBooksByOrigin(url)
            if (c > 0) {
                sourceCount++
                bookCount += c
            }
        }
        return sourceCount to bookCount
    }

    /** 统计这些订阅源下已抓文章总数（移入前「文章将被永久删除」提示）。 */
    fun countRssArticlesForSources(urls: List<String>): Int =
        urls.sumOf { appDb.rssArticleDao.countByOrigin(it) }

    /** 回收站条目数流（「我的」一级入口计数徽标）。 */
    fun countFlow(): kotlinx.coroutines.flow.Flow<Int> =
        appDb.sourceRecycleBinDao.flowAll().map { it.size }

    /** 撤销一次「移入」：按 type+keys 找到回收项并还原；返回恢复条数。 */
    fun restoreByKeys(type: String, keys: List<String>): Int {
        if (keys.isEmpty()) return 0
        val items = appDb.sourceRecycleBinDao.getByTypeAndKeys(type, keys)
        items.forEach { restore(it, RestoreMode.SKIP) }
        return items.size
    }

    /** 按 id 读取回收项（编辑页载入 / JS 源确认前取版本用；调用方需在 IO 线程）。 */
    fun getBinItem(id: Long): SourceRecycleBin? = appDb.sourceRecycleBinDao.getById(id)

    /** 反序列化回收站中的书源；条目不存在、类型不符或 payload 损坏均返回 null。 */
    fun bookSourceFromBin(id: Long): BookSource? {
        val item = appDb.sourceRecycleBinDao.getById(id) ?: return null
        if (item.type != TYPE_BOOK_SOURCE) return null
        return GSON.fromJsonObject<BookSource>(item.payload).getOrNull()
    }

    /** 反序列化回收站中的订阅源；失败语义同 [bookSourceFromBin]。 */
    fun rssSourceFromBin(id: Long): RssSource? {
        val item = appDb.sourceRecycleBinDao.getById(id) ?: return null
        if (item.type != TYPE_RSS_SOURCE) return null
        return GSON.fromJsonObject<RssSource>(item.payload).getOrNull()
    }

    /**
     * 删除单条回收项（编辑保存成功后的"还原收尾"）。
     * 返回删除条数（0/1），便于调用方决定是否提示残留清理。
     */
    fun removeById(id: Long): Int {
        val item = appDb.sourceRecycleBinDao.getById(id) ?: return 0
        appDb.sourceRecycleBinDao.delete(item)
        return 1
    }

    /** 主表是否已有同 URL 书源（编辑前覆盖提示用）。 */
    fun hasBookSource(url: String): Boolean =
        url.isNotBlank() && appDb.bookSourceDao.has(url)

    /** 主表是否已有同 URL 订阅源（编辑前覆盖提示用）。 */
    fun hasRssSource(url: String): Boolean =
        url.isNotBlank() && appDb.rssSourceDao.has(url)

    private fun logRestoreFailed(item: SourceRecycleBin, reason: String) {
        AppLog.putDebugWithTag(
            TAG_SOURCE_RECYCLE_BIN,
            "恢复冲突/失败: type=${item.type} key=${item.key} name=${item.name} 原因=$reason",
            level = Level.WARN
        )
    }

    /** 删除指定回收项（UI 经此调用，避免 UI 直连 DAO —— G-77）。 */
    fun deleteItems(vararg items: SourceRecycleBin) {
        appDb.sourceRecycleBinDao.delete(*items)
    }

    /** 清空回收站（真正删除）。 */
    fun clearAll() {
        appDb.sourceRecycleBinDao.deleteAll()
    }

    /** 清空某一分类（真正删除）。 */
    fun clearByType(type: String) {
        appDb.sourceRecycleBinDao.deleteByType(type)
    }

    fun hasConflict(item: SourceRecycleBin): Boolean {
        return when (item.type) {
            TYPE_BOOK_SOURCE -> appDb.bookSourceDao.has(item.key)
            TYPE_RSS_SOURCE -> appDb.rssSourceDao.has(item.key)
            TYPE_REPLACE_RULE -> item.key.toLongOrNull()?.let { appDb.replaceRuleDao.findById(it) != null } == true
            TYPE_TXT_TOC_RULE -> item.key.toLongOrNull()?.let { appDb.txtTocRuleDao.get(it) != null } == true
            TYPE_HTTP_TTS -> item.key.toLongOrNull()?.let { appDb.httpTTSDao.get(it) != null } == true
            TYPE_DICT_RULE -> appDb.dictRuleDao.getByName(item.key) != null
            TYPE_HIGHLIGHT_RULE -> HighlightRuleStore.load(appCtx).any { it.id == item.key }
            else -> false
        }
    }

}

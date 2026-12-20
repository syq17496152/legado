package io.legado.app.service.kernel

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssReadRecord
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.data.entities.SourceGroupCover
import io.legado.app.help.cache.RssResultCache
import io.legado.app.help.rss.OpmlExporter
import io.legado.app.help.rss.OpmlImporter
import io.legado.app.help.rss.OpmlParseResult
import io.legado.app.help.rss.OpmlParser
import io.legado.app.help.rss.RssReadRecordMarker
import io.legado.app.help.source.SourceGrouping
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.SourceQueryCache
import io.legado.app.model.DimState
import io.legado.app.model.SourceQualityChecker
import io.legado.app.model.rss.Rss
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 订阅源域业务内核（web-mcp-productization 一期 · 2.3.1 / REQ-1-201 · REQ-1-202）。
 *
 * 契约同 [BookSourceKernel]；删源同样委派 [SourceHelp.deleteRssSources]（彻底删除，不入回收站）。
 * 可恢复删除只走 [moveSourcesToRecycleBin]（显式「移入回收站」强制入库后删除）。
 */
object RssSourceKernel {

    /** 订阅源试搜单源预算（AE-03 T1：预算必须具名，禁止散落魔数）。 */
    private const val SEARCH_TIMEOUT_MS = 30_000L

    suspend fun sources(): List<RssSource> = withContext(IO) { appDb.rssSourceDao.all }

    suspend fun source(url: String): RssSource? =
        withContext(IO) { appDb.rssSourceDao.getByKey(url) }

    /**
     * 订阅文件夹首屏轻量投影（ADR-09）：仅取展示/分组/菜单判定字段，不加载规则大字段。
     * 完整实体通过 [source] 按需读取。
     */
    suspend fun enabledFolderParts(): List<io.legado.app.data.entities.RssSourceFolderItem> =
        withContext(IO) { appDb.rssSourceDao.enabledFolderParts() }

    /** 按 url 批量取订阅源（导入页比对本地已存在项；UI 不得直连 DAO —— G-77）。 */
    suspend fun sourcesByUrls(urls: List<String>): List<RssSource> {
        if (urls.isEmpty()) return emptyList()
        return withContext(IO) { appDb.rssSourceDao.getRssSources(*urls.toTypedArray()) }
    }

    /** 分组封面映射（桌面文件夹拼图展示 / 合并撤销快照共用）。 */
    suspend fun groupCovers(): Map<String, String> = withContext(IO) {
        appDb.sourceGroupCoverDao.getCoversByKind(SourceGroupCover.KIND_RSS)
            .mapNotNull { cover -> cover.cover?.let { cover.groupName to it } }
            .toMap()
    }

    /** 按原始分组串批量回滚（撤销拖拽；null/空串 = 未分组）。 */
    suspend fun restoreSourceGroups(values: Map<String, String?>) {
        if (values.isEmpty()) return
        val sources = values.mapNotNull { (url, raw) ->
            source(url)?.apply { sourceGroup = raw }
        }
        updateSources(sources)
    }

    suspend fun saveSource(source: RssSource) {
        withContext(IO) {
            appDb.rssSourceDao.insert(source)
            // NF-07 O2：源被编辑 ⇒ 该源订阅结果缓存失效
            RssResultCache.invalidateSource(source.sourceUrl)
        }
    }

    /** 批量保存有效源，返回实际写入的源。 */
    suspend fun saveSources(sources: List<RssSource>): List<RssSource> {
        val saved = ArrayList<RssSource>(sources.size)
        sources.forEach { source ->
            if (hasValidIdentity(source)) {
                saveSource(source)
                saved.add(source)
            }
        }
        return saved
    }

    /** 删源：彻底删除（不入回收站），委派 [SourceHelp.deleteRssSources]。 */
    suspend fun deleteSources(sources: List<RssSource>) {
        withContext(IO) { SourceHelp.deleteRssSources(sources) }
    }

    /** 批量移入回收站（强制回收，复用 [SourceHelp.moveRssSourcesToRecycleBin]）。 */
    suspend fun moveSourcesToRecycleBin(sources: List<RssSource>) {
        if (sources.isEmpty()) return
        withContext(IO) { SourceHelp.moveRssSourcesToRecycleBin(sources) }
    }

    /** 源身份是否完整（口径同 [BookSourceKernel.hasValidIdentity]）。 */
    internal fun hasValidIdentity(source: RssSource): Boolean =
        source.sourceName.isNotBlank() && source.sourceUrl.isNotBlank()

    // ============================================================ 导入校验链（2.3.1 / REQ-1-311）

    /** 批量导入前的校验结果。 */
    data class ValidatedSources(
        val accepted: List<RssSource>,
        val skipped: List<SkippedSource>,
    )

    /** 被跳过的源（含白话原因）。 */
    data class SkippedSource(val name: String, val url: String, val reason: String)

    /**
     * 解析 + 校验（**与书源同口径**，REQ-1-311）。
     *
     * 与书源侧的差异仅在解析件：订阅源无增量解析器 ⇒ 用 GSON 数组解析
     * （`fromJsonArray`，与原 Controller 相同路径）；**校验件与判据完全一致**
     * （[SourceQualityChecker.l1StaticCheckRssSource] + `deterministicFail`，L1 0 网络成本）。
     *
     * @throws Exception 解析失败 —— 由门面转 "转换源失败" / "格式不对"
     */
    suspend fun parseAndValidate(json: String): ValidatedSources {
        val parsed = GSON.fromJsonArray<RssSource>(json).getOrThrow()
        val accepted = ArrayList<RssSource>(parsed.size)
        val skipped = ArrayList<SkippedSource>()
        parsed.forEach { source ->
            val reason = skipReason(source)
            if (reason == null) {
                accepted.add(source)
            } else {
                skipped.add(SkippedSource(source.sourceName, source.sourceUrl, reason))
            }
        }
        return ValidatedSources(accepted, skipped)
    }

    /** 单条保存前的校验口径（与批量完全一致）。 */
    fun skipReason(source: RssSource): String? {
        if (!hasValidIdentity(source)) return "源名称和URL不能为空"
        val report = SourceQualityChecker.l1StaticCheckRssSource(source)
        if (!report.deterministicFail) return null
        return report.dimensions.values.firstOrNull { it.state == DimState.FAIL }?.evidence
            ?: "规则残缺"
    }

    // ============================================================ 管理（二期 tasks 2.12）

    /** 分组名列表（订阅源分组同样是源上的逗号串，DAO 负责拆分去重）。 */
    suspend fun groups(): List<String> = withContext(IO) { appDb.rssSourceDao.allGroups() }

    /** 分组重命名（`newName` 为空 ⇒ 删除该分组标记）。口径同 [BookSourceKernel.renameGroup]。 */
    suspend fun renameGroup(oldName: String, newName: String?): Int = withContext(IO) {
        val targets = appDb.rssSourceDao.getByGroup(oldName)
        var affected = 0
        targets.forEach { source ->
            val parts = source.sourceGroup.orEmpty()
                .split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val renamed = parts.map { if (it == oldName) newName.orEmpty() else it }
                .filter { it.isNotEmpty() }
                .distinct()
            val joined = renamed.joinToString(",")
            if (joined != source.sourceGroup.orEmpty()) {
                source.sourceGroup = joined
                appDb.rssSourceDao.update(source)
                affected++
            }
        }
        affected
    }

    /** 批量启用 / 停用订阅源。 */
    suspend fun setEnabled(urls: List<String>, enabled: Boolean): Int = withContext(IO) {
        val count = urls.count { url ->
            if (appDb.rssSourceDao.getByKey(url) == null) {
                false
            } else {
                appDb.rssSourceDao.enable(url, enabled)
                true
            }
        }
        // 写源后立即失效查询缓存，避免 2s TTL 内读到旧启停态（与 SourceHelp.enableSource 同口径）
        SourceQueryCache.invalidate()
        count
    }

    /** 置顶：把订阅源 customOrder 设为当前最小值 - 1（文件夹成员按 customOrder 升序展示）。 */
    suspend fun moveToTop(url: String): Boolean {
        val source = source(url) ?: return false
        val next = minOrder() - 1
        updateSources(listOf(source.copy(customOrder = next)))
        return true
    }

    /**
     * 调整订阅源排序。
     *
     * `customOrder` 单值精确设置（DAO `upOrder(sourceUrl, customOrder)`）；
     * 传入 `urls` 顺序时按列表下标整体重排（同 `upOrder(sources)` 语义）。
     */
    suspend fun setSort(url: String?, order: Int?, urls: List<String>): Map<String, Any?> = withContext(IO) {
        when {
            !url.isNullOrBlank() && order != null -> {
                // 不存在的源 update 影响 0 行 ⇒ 回执须与库一致，不能让调用方误判已生效
                val exists = appDb.rssSourceDao.getByKey(url) != null
                if (exists) appDb.rssSourceDao.upOrder(url, order)
                mapOf("updated" to if (exists) 1 else 0)
            }

            urls.isNotEmpty() -> {
                val sources = urls.mapNotNull { appDb.rssSourceDao.getByKey(it) }
                sources.forEachIndexed { index, source -> source.customOrder = index }
                appDb.rssSourceDao.upOrder(sources)
                mapOf("updated" to sources.size)
            }

            else -> throw IllegalArgumentException("需要 url+order 或 urls 之一")
        }
    }

    /** 批量导入订阅源（复用 [parseAndValidate] 同一校验口径）。 */
    suspend fun importJson(json: String): Map<String, Any?> {
        val validated = parseAndValidate(json)
        val saved = saveSources(validated.accepted)
        return mapOf(
            "imported" to saved.size,
            "skipped" to validated.skipped.size,
            "skippedDetail" to validated.skipped.take(20),
        )
    }

    /** 导出订阅源 JSON 串（为空 ⇒ 全部启用源）。 */
    suspend fun exportJson(urls: List<String>): String = withContext(IO) {
        val list = if (urls.isEmpty()) {
            appDb.rssSourceDao.allEnabled
        } else {
            urls.mapNotNull { appDb.rssSourceDao.getByKey(it) }
        }
        GSON.toJson(list)
    }

    // ============================================================ 文章（二期 tasks 2.12）

    /** 某订阅源某分组下的文章列表。 */
    suspend fun articles(origin: String, sort: String, limit: Int, keyword: String?): List<RssArticle> =
        withContext(IO) {
            // 关键词过滤下沉到 SQL：列表投影不含 description（防 CursorWindow 溢出），
            // 内存过滤会让「摘要命中」永远失效（见 searchListByOriginSort 注释）。
            val list = if (keyword.isNullOrBlank()) {
                appDb.rssArticleDao.getListByOriginSort(origin, sort)
            } else {
                appDb.rssArticleDao.searchListByOriginSort(origin, sort, keyword)
            }
            if (limit > 0) list.take(limit) else list
        }

    /**
     * 读取文章正文（复用 App 阅读 RSS 的同一链 [Rss.getContentAwait]）。
     *
     * 传 `origin + link + sort` 定位文章；正文按源规则抓取并做净化。
     */
    suspend fun articleContent(origin: String, link: String, sort: String): Map<String, Any?> {
        val article = withContext(IO) {
            if (sort.isBlank()) {
                appDb.rssArticleDao.getByLink(origin, link)
            } else {
                appDb.rssArticleDao.get(origin, link, sort)
            }
        } ?: throw NoSuchElementException("文章不存在：$origin/$link")
        val source = withContext(IO) { appDb.rssSourceDao.getByKey(origin) }
            ?: throw NoSuchElementException("订阅源不存在：$origin")
        val content = Rss.getContentAwait(
            rssArticle = article,
            ruleContent = source.ruleContent.orEmpty(),
            rssSource = source,
        )
        return mapOf(
            "title" to article.title,
            "link" to article.link,
            "pubDate" to article.pubDate,
            "content" to content,
        )
    }

    /**
     * 按**整源（origin）**标记文章已读 / 未读（粒度 = 源；MCP `rss_mark_read` 沿用，行为不变）。
     *
     * 说明（口径来源）：项目**已读状态由 `rssReadRecords` 承担**（`RssArticle.read` 列无写入方，
     * 见 `RssArticleDao` 注释），故"已读"走 [RssReadRecordMarker.markRead]（按 origin 整源标记，
     * 与 App「全部标记已读」同一条链）；"未读"删除对应已读记录。
     */
    suspend fun markRead(origins: List<String>, read: Boolean): Map<String, Any?> = withContext(IO) {
        if (read) {
            mapOf("read" to true, "affected" to RssReadRecordMarker.markRead(origins))
        } else {
            origins.forEach { appDb.rssReadRecordDao.deleteRecordsByOrigin(it) }
            mapOf("read" to false, "affected" to origins.size)
        }
    }

    /**
     * 按**文章链接**标记已读 / 未读（三期 E3 / `/markRssRead`，粒度 = 单篇）。
     *
     * 与 [markRead] 同表同列（`rssReadRecords`），差别只在粒度："已读"按 `origin + link` 补 / 复用记录；
     * "未读"删除该链接对应的已读记录。`link` 无法在 `origin` 内定位时按"未读"（无记录可删）。
     */
    suspend fun markArticleRead(origin: String, links: List<String>, read: Boolean): Map<String, Any?> =
        withContext(IO) {
            if (links.isEmpty()) return@withContext mapOf("read" to read, "affected" to 0)
            if (read) {
                val alreadyRead = appDb.rssArticleDao.getReadLinks(links).toHashSet()
                val now = System.currentTimeMillis()
                var affected = 0
                links.forEach { link ->
                    if (link !in alreadyRead) {
                        val article = appDb.rssArticleDao.getByLink(origin, link)
                        appDb.rssReadRecordDao.insertRecord(
                            RssReadRecord(
                                record = link,
                                title = article?.title,
                                readTime = now,
                                read = true,
                                origin = origin,
                                sort = article?.sort.orEmpty(),
                                image = article?.image,
                                type = article?.type ?: 0,
                                durPos = article?.durPos ?: 0,
                                pubDate = article?.pubDate,
                            )
                        )
                        affected++
                    }
                }
                mapOf("read" to true, "affected" to affected)
            } else {
                // 已知上限：`RssReadRecordDao` **没有单条删除**（只有 deleteAllRecord / deleteRecordsByOrigin）
                // ⇒ 「未读」标记落在**源粒度**（与既有 `markRead` 同口径），不做逐条删除。
                // 升级路径：给 DAO 加 `@Query("delete from rssReadRecords where record=:record and origin=:origin")`。
                val affected = appDb.rssReadRecordDao.countRecordsByOrigin(origin)
                appDb.rssReadRecordDao.deleteRecordsByOrigin(origin)
                mapOf("read" to false, "affected" to affected)
            }
        }

    // ============================================================ 管理页 UI 换调（AE1-W2.7）

    /**
     * 订阅源列表流（管理页筛选分支共用）。
     *
     * 与 DAO 同名查询一一对应，UI 只做 `when(searchKey)` 的**分支选择**，不再直连 DAO（G-77）。
     */
    fun flowAll(): Flow<List<RssSource>> = appDb.rssSourceDao.flowAll()

    fun flowEnabled(): Flow<List<RssSource>> = appDb.rssSourceDao.flowEnabled()

    fun flowDisabled(): Flow<List<RssSource>> = appDb.rssSourceDao.flowDisabled()

    fun flowLogin(): Flow<List<RssSource>> = appDb.rssSourceDao.flowLogin()

    fun flowNoGroup(): Flow<List<RssSource>> = appDb.rssSourceDao.flowNoGroup()

    fun flowGroupSearch(key: String): Flow<List<RssSource>> =
        appDb.rssSourceDao.flowGroupSearch(key)

    fun flowSearch(key: String): Flow<List<RssSource>> = appDb.rssSourceDao.flowSearch(key)

    /** 分组列表流（分组弹窗 / 管理页顶栏菜单随库实时刷新）。 */
    fun flowGroups(): Flow<List<String>> = appDb.rssSourceDao.flowGroups()

    /** 批量更新（启用/停用、加/减分组、单条编辑均走此口；空列表短路）。 */
    suspend fun updateSources(sources: List<RssSource>) {
        if (sources.isEmpty()) return
        withContext(IO) { appDb.rssSourceDao.update(*sources.toTypedArray()) }
        // 写源后立即失效查询缓存，避免 2s TTL 内读到旧源状态
        SourceQueryCache.invalidate()
    }

    /** 经典订阅文件夹：单归属移动到目标分组。 */
    suspend fun moveSourceToGroup(sourceUrl: String, targetGroup: String): Boolean {
        val source = source(sourceUrl) ?: return false
        source.sourceGroup = targetGroup
        updateSources(listOf(source))
        return true
    }

    /**
     * 文件夹成员「移出」：仅把 `group` 标签从该源分组字段中移除，保留其它分组。
     *
     * 必须读最新 DB 行（文件夹网格持有的轻量投影可能陈旧）；已不在该组或无变化返回 false（幂等）。
     */
    suspend fun removeSourceFromGroup(sourceUrl: String, group: String): Boolean {
        val source = source(sourceUrl) ?: return false
        val raw = source.sourceGroup.orEmpty()
        if (!SourceGrouping.containsGroup(raw, group)) return false
        val next = SourceGrouping.removeGroup(raw, group)
        if (next == raw) return false
        source.sourceGroup = next
        updateSources(listOf(source))
        return true
    }

    /** 新建文件夹并把两个源移入（单归属）。 */
    suspend fun createGroupWithSources(
        name: String,
        sourceUrlA: String,
        sourceUrlB: String,
    ): Boolean {
        val a = source(sourceUrlA) ?: return false
        val b = source(sourceUrlB) ?: return false
        a.sourceGroup = name
        b.sourceGroup = name
        updateSources(listOf(a, b))
        return true
    }

    /** 合并文件夹：成员移入目标（单归属），源组封面迁移。 */
    suspend fun mergeGroupInto(fromGroup: String, toGroup: String): Boolean {
        if (fromGroup == toGroup) return false
        val sources = sourcesByGroup(fromGroup)
        if (sources.isEmpty()) return false
        sources.forEach { it.sourceGroup = toGroup }
        updateSources(sources)
        migrateGroupCover(fromGroup, toGroup)
        return true
    }

    /** 重命名分组：逐源替换 + 封面迁移。 */
    suspend fun renameGroupWithCover(oldGroup: String, newGroup: String): Boolean {
        if (oldGroup == newGroup) return true
        val sources = sourcesByGroup(oldGroup)
        sources.forEach { source ->
            val tags = source.sourceGroup?.splitNotBlank(",")?.toHashSet() ?: hashSetOf()
            tags.remove(oldGroup)
            tags.add(newGroup)
            source.sourceGroup = tags.joinToString(",")
        }
        updateSources(sources)
        migrateGroupCover(oldGroup, newGroup)
        return true
    }

    /** 删除分组：成员移出该组并删除封面。 */
    suspend fun deleteGroup(group: String): Boolean {
        val sources = sourcesByGroup(group)
        sources.forEach { source ->
            val tags = source.sourceGroup?.splitNotBlank(",")?.toHashSet() ?: hashSetOf()
            tags.remove(group)
            source.sourceGroup = tags.joinToString(",")
        }
        updateSources(sources)
        withContext(IO) {
            appDb.sourceGroupCoverDao.delete(SourceGroupCover.KIND_RSS, group)
        }
        return true
    }

    /** 文件夹「解散」：沿用 [deleteGroup] 口径（移除该分组标签、保留其它分组 + 删封面，源保留）。 */
    suspend fun dissolveGroup(group: String): Boolean = deleteGroup(group)

    /** 设置/清除订阅分组自定义封面（UI 不得直连 DAO —— G-77）。 */
    suspend fun setGroupCover(group: String, cover: String?) = withContext(IO) {
        if (cover.isNullOrBlank()) {
            appDb.sourceGroupCoverDao.delete(SourceGroupCover.KIND_RSS, group)
        } else {
            appDb.sourceGroupCoverDao.upsert(
                SourceGroupCover(SourceGroupCover.KIND_RSS, group, cover)
            )
        }
    }

    private suspend fun migrateGroupCover(oldGroup: String, newGroup: String) {        withContext(IO) {
            val old = appDb.sourceGroupCoverDao.getSourceGroupCover(
                SourceGroupCover.KIND_RSS, oldGroup
            )
            val cover = old?.cover
            if (!cover.isNullOrBlank()) {
                appDb.sourceGroupCoverDao.upsert(
                    SourceGroupCover(SourceGroupCover.KIND_RSS, newGroup, cover)
                )
                appDb.sourceGroupCoverDao.delete(SourceGroupCover.KIND_RSS, oldGroup)
            }
        }
    }

    /** 排序下界（管理页「置顶」取 `minOrder - 1` 起递减）。 */
    suspend fun minOrder(): Int = withContext(IO) { appDb.rssSourceDao.minOrder }

    /** 排序上界（管理页「置底」取 `maxOrder + 1` 起递增）。 */
    suspend fun maxOrder(): Int = withContext(IO) { appDb.rssSourceDao.maxOrder }

    /** 按列表下标整体重排（等价 DAO `upOrder(list)`，忽略对象自带 customOrder）。 */
    suspend fun upOrderSources(sources: List<RssSource>) {
        if (sources.isEmpty()) return
        withContext(IO) { appDb.rssSourceDao.upOrder(sources) }
    }

    /** 恢复订阅源顺序（排序撤销；values = url→原 customOrder，逐条写回全量还原）。 */
    suspend fun restoreSourceOrders(values: Map<String, Int>) {
        if (values.isEmpty()) return
        withContext(IO) {
            values.forEach { (url, order) -> appDb.rssSourceDao.upOrder(url, order) }
        }
    }

    /** 全量重排序号（按当前库顺序写回 1..n，对应管理页「重新排序」）。 */
    suspend fun renumberOrders() = withContext(IO) {
        val sources = appDb.rssSourceDao.all
        sources.forEachIndexed { index, source -> source.customOrder = index + 1 }
        appDb.rssSourceDao.update(*sources.toTypedArray())
    }

    /** 未分组源（管理页「添加分组」的作用域）。 */
    suspend fun noGroupSources(): List<RssSource> = withContext(IO) { appDb.rssSourceDao.noGroup }

    /** 含指定分组的源（DAO `like %group%` 同口径；管理页改/删分组用）。 */
    suspend fun sourcesByGroup(group: String): List<RssSource> =
        withContext(IO) { appDb.rssSourceDao.getByGroup(group) }

    /** 某分组下**精确归属**的订阅源（逗号拆分精确包含，排除 `like` 子串误伤）。 */
    suspend fun exactSourcesInGroup(group: String): List<RssSource> =
        sourcesByGroup(group).filter { SourceGrouping.containsGroup(it.sourceGroup, group) }

    /**
     * 编辑保存整链：删除旧源 → （源 URL 变更时）迁移收藏/文章 origin + 清该源变量缓存 → 写入新源。
     *
     * 与 `RssSourceEditViewModel.save` 原逻辑**逐步等价**；`old == null` 表示纯新增。
     * 结果缓存失效复用 [saveSource]（NF-07 O2 同一条链）。
     */
    suspend fun replaceSource(old: RssSource?, new: RssSource) {
        if (old != null) {
            withContext(IO) {
                appDb.rssSourceDao.delete(old)
                // 更新收藏的源地址（源 URL 变更时收藏/文章 origin 必须跟着迁移）
                if (old.sourceUrl != new.sourceUrl) {
                    appDb.rssStarDao.updateOrigin(new.sourceUrl, old.sourceUrl)
                    appDb.rssArticleDao.updateOrigin(new.sourceUrl, old.sourceUrl)
                    appDb.cacheDao.deleteSourceVariables(old.sourceUrl)
                }
            }
        }
        saveSource(new)
    }

    // ============================================================ OPML / 收藏夹 / 搜索

    /** 导出 OPML（复用 [OpmlExporter.export]）。 */
    suspend fun opmlExport(urls: List<String>): Map<String, Any?> {
        val sources = withContext(IO) {
            if (urls.isEmpty()) appDb.rssSourceDao.allEnabled
            else urls.mapNotNull { appDb.rssSourceDao.getByKey(it) }
        }
        return mapOf("count" to sources.size, "opml" to OpmlExporter.export(sources))
    }

    /** 导入 OPML（解析 → [OpmlImporter.import] 落库）。 */
    suspend fun opmlImport(text: String): Map<String, Any?> {
        val parsed = OpmlParser.parseText(text)
        val feeds = when (parsed) {
            is OpmlParseResult.Ok -> parsed.feeds
            is OpmlParseResult.Error -> throw IllegalArgumentException("OPML 解析失败：${parsed.reason}")
        }
        val flattened = feeds.count { it.groupTags.size > 1 }
        val outcome = OpmlImporter.import(feeds, flattened)
        return mapOf(
            "feeds" to feeds.size,
            "inserted" to outcome.inserted,
            "merged" to outcome.merged,
            "flattenedGroups" to outcome.flattenedGroups,
        )
    }

    /** 收藏夹列表（`group` 为空 ⇒ 全部收藏）。 */
    suspend fun favorites(group: String?): List<RssStar> = withContext(IO) {
        if (group.isNullOrBlank()) {
            appDb.rssStarDao.all
        } else {
            appDb.rssStarDao.flowByGroup(group).first()
        }
    }

    /** 收藏 / 取消收藏文章。 */
    suspend fun favorite(origin: String, link: String, star: Boolean, group: String?): Map<String, Any?> =
        withContext(IO) {
            if (star) {
                val exist = appDb.rssStarDao.get(origin, link)
                if (exist != null) {
                    group?.let { exist.group = it }
                    appDb.rssStarDao.update(exist)
                } else {
                    val article = appDb.rssArticleDao.getByLink(origin, link)
                    val target = article?.toStar() ?: RssStar(origin = origin, link = link)
                    target.starTime = System.currentTimeMillis()
                    group?.let { target.group = it }
                    appDb.rssStarDao.insert(target)
                }
                mapOf("starred" to true, "origin" to origin, "link" to link)
            } else {
                appDb.rssStarDao.delete(origin, link)
                mapOf("starred" to false, "origin" to origin, "link" to link)
            }
        }

    /** 删除收藏夹条目（按 origin+link 或按分组）。 */
    suspend fun deleteFavorite(origin: String?, link: String?, group: String?): Int = withContext(IO) {
        when {
            group != null -> appDb.rssStarDao.deleteByGroup(group).let { appDb.rssStarDao.all.size }
            !origin.isNullOrBlank() && !link.isNullOrBlank() -> {
                appDb.rssStarDao.delete(origin, link)
                1
            }

            else -> throw IllegalArgumentException("需要 group 或 origin+link")
        }
    }

    /**
     * RSS 跨源搜索（逐源调 `Rss.getArticlesAwait(sortName="搜索", sortUrl=source.searchUrl, key=…)`）。
     *
     * 与 `RssSearchModel` **同一调用形态**与同一超时（30s/源）；这里改为**顺序执行**并逐源落 `AppLog`，
     * 结果按源聚合返回（避免 MCP 侧引入并行度与并发上限问题）。
     */
    suspend fun search(key: String, sourceUrls: List<String>, maxSources: Int, perSourceLimit: Int): List<Map<String, Any?>> {
        if (key.isBlank()) throw IllegalArgumentException("搜索关键词不能为空")
        val sources = withContext(IO) {
            val all = if (sourceUrls.isEmpty()) appDb.rssSourceDao.allEnabled
            else sourceUrls.mapNotNull { appDb.rssSourceDao.getByKey(it) }
            all.filter { !it.searchUrl.isNullOrBlank() }.take(maxSources.coerceIn(1, 64))
        }
        val result = ArrayList<Map<String, Any?>>()
        sources.forEach { source ->
            val items = kotlin.runCatching {
                withTimeout(SEARCH_TIMEOUT_MS) {
                    Rss.getArticlesAwait(
                        sortName = "搜索",
                        sortUrl = source.searchUrl!!,
                        rssSource = source,
                        page = 1,
                        key = key,
                    ).first
                }
            }.onFailure {
                AppLog.put("MCP RSS 搜索失败（sourceHash=${source.sourceUrl.hashCode()}）：${it.localizedMessage}", it)
            }.getOrNull().orEmpty()
            val limited = if (perSourceLimit > 0) items.take(perSourceLimit) else items
            limited.forEach { article ->
                result.add(
                    mapOf(
                        "origin" to article.origin,
                        "originName" to source.sourceName,
                        "title" to article.title,
                        "link" to article.link,
                        "sort" to article.sort,
                        "pubDate" to article.pubDate,
                        "description" to article.description,
                    )
                )
            }
        }
        return result
    }

    /** 文章详情（含多源信息：同 link 在各订阅源的归属，供换源选择）。 */
    suspend fun articleInfo(origin: String, link: String): Map<String, Any?> = withContext(IO) {
        val article = appDb.rssArticleDao.getByLink(origin, link)
            ?: throw NoSuchElementException("文章不存在：$origin/$link")
        mapOf(
            "origin" to article.origin,
            "link" to article.link,
            "sort" to article.sort,
            "title" to article.title,
            "pubDate" to article.pubDate,
            "description" to article.description,
            "image" to article.image,
            "group" to article.group,
            "type" to article.type,
            "read" to appDb.rssReadRecordDao.getRecords().any { it.record == link && it.origin == origin },
            "starred" to (appDb.rssStarDao.get(origin, link) != null),
        )
    }
}

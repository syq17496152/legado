package io.legado.app.service.kernel

import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SourceRecycleBin
import io.legado.app.help.cache.ExploreResultCache
import io.legado.app.help.source.BookSourceIncrementalParser
import io.legado.app.help.source.BookSourceScriptImport
import io.legado.app.help.source.normalizeBookUrlPattern
import io.legado.app.help.source.SourceGrouping
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.SourceQueryCache
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.constant.AppLog
import io.legado.app.model.DimState
import io.legado.app.model.SourceQualityChecker
import io.legado.app.model.jsSource.JsSourceConfig
import io.legado.app.model.jsSource.hasSearchCapability
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.GSON
import io.legado.app.utils.QRCodeUtils
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * 书源域业务内核（web-mcp-productization 一期 · 2.2 / REQ-1-201 · REQ-1-202）。
 *
 * 契约同 [BookKernel]：**只返回领域对象**、**全链挂起**、**零 `runBlocking`**、失败抛异常。
 *
 * 删源语义（2026-12-18 用户裁定）：`deleteSources` / `deleteSourceByUrl` 为**彻底删除**（不写回收站）；
 * 可恢复删除只走 [moveSourcesToRecycleBin]（显式「移入回收站」强制入库后删除）。
 */
object BookSourceKernel {

    /** JS 书源脚本解析预算（AE-03 T1：预算必须具名，禁止散落魔数）。 */
    private const val SCRIPT_EXTRACT_TIMEOUT_MS = 30_000L

    suspend fun sources(): List<BookSource> = withContext(IO) { appDb.bookSourceDao.all }

    /**
     * 全部书源轻量投影（不含规则/JS 等大字段），按 `customOrder` 排序。
     * 文件夹桌面只消费 url/名称/分组，用投影避免大数据量下整表全字段读取。
     */
    suspend fun sourcesPart(): List<BookSourcePart> = withContext(IO) {
        appDb.bookSourceDao.allPart
    }

    /** 启用书源的轻量投影（文件夹桌面映射用；口径同 [sourcesPart]）。 */
    suspend fun enabledSourcesPart(): List<BookSourcePart> = withContext(IO) {
        appDb.bookSourceDao.allEnabledPart
    }

    /**
     * R35 B9：可用书源集合的实时流（搜索页据此区分「没有书源」与「没有搜到」两个空态语义）。
     * UI 不得直连 DAO（G-77）⇒ 由 Kernel 出流，页面只收结果。
     */
    fun enabledSourcesFlow(): Flow<List<BookSourcePart>> = appDb.bookSourceDao.flowEnabled()

    suspend fun source(url: String): BookSource? =
        withContext(IO) { appDb.bookSourceDao.getBookSource(url) }

    /** 按「加书地址」匹配书源（加书链路第 2 步；UI 不得直连 DAO —— G-77）。 */
    suspend fun sourceForAddBook(baseUrl: String): BookSource? =
        withContext(IO) { appDb.bookSourceDao.getBookSourceAddBook(baseUrl) }

    /** 声明了 `bookUrlPattern` 的书源分部（加书链路最后兜底：逐条正则匹配书籍地址）。 */
    suspend fun sourcesWithBookUrlPattern(): List<BookSourcePart> =
        withContext(IO) { appDb.bookSourceDao.hasBookUrlPattern }

    /** 按源 url 取源分部（导入页校验 `getBookSourceParts` 的返回值形状）。 */
    suspend fun partsOf(keys: List<String>): List<BookSourcePart> {
        if (keys.isEmpty()) return emptyList()
        return withContext(IO) { appDb.bookSourceDao.getBookSourceParts(keys) }
    }

    // ============================================================ R-KO-01 兼容端点

    /**
     * 为指定书籍列出可换源候选（兼容第三方插件的 `getAvailableBookSource`）。
     *
     * 排序口径：`weight` 降序（智能排序权重） → `respondTime` 升序（越快越优先） → `customOrder` 升序。
     * 排除书籍当前来源与不支持搜索的源；只返回技术字段，**不含任何登录凭据**。
     *
     * 之所以不新建「源健康表」：M 无历史成功率数据，按既有字段排序即可满足「把明显更快的源排前面」，
     * 引入新表会与 P-2 通道表重复。
     */
    suspend fun availableForBook(bookUrl: String): List<Map<String, Any?>> = withContext(IO) {
        val book = appDb.bookDao.getBook(bookUrl)
            ?: throw NoSuchElementException("书籍不存在：$bookUrl")
        appDb.bookSourceDao.allEnabled
            .filter { it.bookSourceUrl != book.origin && it.hasSearchCapability() }
            .sortedWith(
                compareByDescending<BookSource> { it.weight }
                    .thenBy { it.respondTime }
                    .thenBy { it.customOrder }
            )
            .map { source ->
                mapOf(
                    "sourceUrl" to source.bookSourceUrl,
                    "sourceName" to source.bookSourceName,
                    "group" to source.bookSourceGroup,
                    "weight" to source.weight,
                    "respondTime" to source.respondTime,
                )
            }
    }

    /**
     * 自动换源（兼容 `autoChangeBookSource`）：按 [availableForBook] 顺序尝试前 `maxCandidates` 个。
     *
     * **全部失败也返回结构化结果、不抛异常** —— 与 `exploreBooks` 的 `success=false` 口径一致，
     * HTTP 层因此不会出现 500。换源本体委托 [ContentKernel.changeSource]，不复制业务。
     */
    suspend fun autoChange(bookUrl: String, maxCandidates: Int = 3): Map<String, Any?> {
        val candidates = availableForBook(bookUrl)
        if (candidates.isEmpty()) {
            return mapOf("success" to false, "reason" to "no_candidate", "tried" to emptyList<Any?>())
        }
        val tried = arrayListOf<Map<String, Any?>>()
        for (candidate in candidates.take(maxCandidates.coerceIn(1, 10))) {
            val sourceUrl = candidate["sourceUrl"] as String
            val result = kotlin.runCatching {
                ContentKernel.changeSource(bookUrl, sourceUrl, null, null)
            }
            if (result.isSuccess) {
                return mapOf(
                    "success" to true,
                    "sourceUrl" to sourceUrl,
                    "tried" to tried,
                    "detail" to result.getOrNull(),
                )
            }
            // 不记录 sourceUrl（含域名），只记源名以便对照
            AppLog.put("autoChange 候选源不可用：${candidate["sourceName"]}", result.exceptionOrNull())
            tried.add(
                mapOf(
                    "sourceUrl" to sourceUrl,
                    "error" to (result.exceptionOrNull()?.localizedMessage ?: "unknown"),
                )
            )
        }
        return mapOf("success" to false, "reason" to "all_failed", "tried" to tried)
    }

    /**
     * 跨源搜书（兼容 `searchBook`）：取权重最高的前 `maxSources` 个支持搜索的启用源，各搜第 1 页。
     *
     * 单源失败只记日志并跳过（返回其余源结果），不因一个源挂了整体失败；
     * 这与会话级「按源聚合」的既有搜索体验一致。
     */
    suspend fun searchBooks(key: String, maxSources: Int = 3): List<Map<String, Any?>> {
        require(key.isNotBlank()) { "key 不能为空" }
        val sources = withContext(IO) {
            appDb.bookSourceDao.allEnabled
                .filter { it.hasSearchCapability() }
                .sortedWith(compareByDescending<BookSource> { it.weight }.thenBy { it.respondTime })
                .take(maxSources.coerceIn(1, 10))
        }
        val result = arrayListOf<Map<String, Any?>>()
        for (source in sources) {
            kotlin.runCatching {
                WebBook.searchBookAwait(source, key, 1)
            }.onSuccess { books ->
                books.take(20).forEach { book ->
                    result.add(
                        mapOf(
                            "sourceUrl" to source.bookSourceUrl,
                            "sourceName" to source.bookSourceName,
                            "name" to book.name,
                            "author" to book.author,
                            "bookUrl" to book.bookUrl,
                            "coverUrl" to book.coverUrl,
                        )
                    )
                }
            }.onFailure {
                AppLog.put("searchBook 源搜索失败：${source.bookSourceName}", it)
            }
        }
        return result
    }

    suspend fun saveSource(source: BookSource) {
        withContext(IO) {
            // 列表/历史来源的对象可能不含 mainJs（null）：视为「未改动」，保留库中脚本。
            // 显式传空串（""）才表示清除脚本。
            if (source.mainJs == null) {
                source.mainJs = resolveScriptForSave(null, appDb.bookSourceDao.getMainJs(source.bookSourceUrl))
            }
            // 老源兼容：纯路径 bookUrlPattern 自动补 host（已含协议/NONE 的原样保留）
            source.normalizeBookUrlPattern()
            appDb.bookSourceDao.insert(source)
            // NF-07 O2：源被编辑 ⇒ 该源发现结果缓存失效（规则/登录态可能已变化）
            ExploreResultCache.invalidateSource(source.bookSourceUrl)
        }
    }

    /**
     * 保存时的脚本取值：`null` = 未携带（保持库中值）；`""` = 显式清除；其余 = 覆盖。
     *
     * 这是 Web 列表剥离 `mainJs` 后「列表回填不丢脚本」的关键契约，由单测锁定。
     */
    internal fun resolveScriptForSave(incoming: String?, existing: String?): String? =
        if (incoming == null) existing else incoming

    /**
     * 批量保存**有效**源，返回实际写入的源（与原 Controller 的 `okSources` 语义一致）。
     *
     * 无效源（名称/URL 为空）被跳过而非报错 —— 保持原行为：批量导入时"能进的都进"。
     */
    suspend fun saveSources(sources: List<BookSource>): List<BookSource> {
        val saved = ArrayList<BookSource>(sources.size)
        sources.forEach { source ->
            if (hasValidIdentity(source)) {
                saveSource(source)
                saved.add(source)
            }
        }
        return saved
    }

    /** 删源：彻底删除（不入回收站），委派 [SourceHelp.deleteBookSources]。 */
    suspend fun deleteSources(sources: List<BookSource>) {
        withContext(IO) { SourceHelp.deleteBookSources(sources) }
    }

    /** 按 URL 彻底删除单个书源（不入回收站）；文件夹/列表长按删除入口使用（G-77 内核收口）。 */
    suspend fun deleteSourceByUrl(url: String) {
        withContext(IO) { SourceHelp.deleteBookSource(url) }
    }

    /** 置顶：把书源 customOrder 设为当前最小值 - 1（文件夹成员按 customOrder 升序展示）。 */
    suspend fun moveToTop(url: String): Boolean = withContext(IO) {
        if (appDb.bookSourceDao.getBookSource(url) == null) return@withContext false
        appDb.bookSourceDao.upOrder(url, appDb.bookSourceDao.minOrder - 1)
        true
    }

    /** 批量移入回收站（强制回收，复用 [SourceHelp.moveBookSourcesToRecycleBin]）。 */
    suspend fun moveSourcesToRecycleBin(sources: List<BookSource>) {
        if (sources.isEmpty()) return
        withContext(IO) { SourceHelp.moveBookSourcesToRecycleBin(sources) }
    }

    /**
     * 源身份是否完整。
     *
     * 与改造前口径的**唯一差别**：原 `TextUtils.isEmpty` 只判 null/""，本实现用 `isNotBlank()`
     * 顺带拒掉**纯空白**名称/URL（"空白"实际也是无效源，故视为同义收紧，不影响合法源）。
     */
    internal fun hasValidIdentity(source: BookSource): Boolean =
        source.bookSourceName.isNotBlank() && source.bookSourceUrl.isNotBlank()

    /**
     * 列表条目投影（剥离脚本）。
     *
     * 保留实体全部声明式字段（老 Vue 编辑页依赖），仅把 `mainJs` 换成
     * `isJsSource` + `mainJsLength` 摘要；`mainJs` 字段本身不出现，
     * 配合 [saveSource] 的「缺字段=保持不变」避免列表回填覆盖脚本。
     */
    internal fun BookSource.toListEntry(): Map<String, Any?> {
        val scriptLength = mainJs?.length ?: 0
        // 先摘脚本再序列化：避免把 889KB 脚本 stringify 一遍（列表 N 条会放大成分钟级）
        val light = copy(mainJs = null)
        @Suppress("UNCHECKED_CAST")
        val map = GSON.fromJson(GSON.toJson(light), Map::class.java) as Map<String, Any?>
        return map + mapOf(
            "isJsSource" to (scriptLength != 0),
            "mainJsLength" to scriptLength,
        )
    }

    // ============================================================ 导入校验链（2.2.2）

    /** 批量导入前的校验结果。 */
    data class ValidatedSources(
        val accepted: List<BookSource>,
        val skipped: List<SkippedSource>,
    )

    /** 被跳过的源（含白话原因，供日志/后续控制台明细使用）。 */
    data class SkippedSource(val name: String, val url: String, val reason: String)

    /**
     * 解析 + 校验（2.2.2 / REQ-1-306 的**可复用抽取**）。
     *
     * - **解析**复用真实导入入口 [BookSourceIncrementalParser.parseBookSourcesIncrementalInto]
     *   （自带体积/条数上限，防超大 payload 打爆内存）；
     * - **校验**复用 App 导入页同一件 [SourceQualityChecker.l1StaticCheckBookSource]（L1 **0 网络成本**）。
     *
     * 判据与 App 导入页**同口径**（`ImportBookSourceViewModel:329-334`：`deterministicFail` 的源默认不勾选），
     * 只是 Web 侧没有"手动勾选恢复"的 UI，故表现为"跳过 + 提示失败数"。
     *
     * ⚠️ 该口径依据两条实证：①App 导入页默认不选结构残缺源；②老 vue 页 `ToolBar.vue:112-129`
     * 以 `data`（成功数组）长度算失败数 ⇒ 跳过即显示为"失败 N 条"，**无需改前端**且不误报成功。
     *
     * @throws Exception 解析失败（非法 JSON / 非书源格式）—— 由门面转 "转换源失败"
     */
    suspend fun parseAndValidate(json: String): ValidatedSources {
        // 单文件 JS 书源：整段文本即脚本（与 App 导入页同一分流口径），先解析 config 再走同一校验
        if (BookSourceScriptImport.isScriptText(json)) {
            val scriptSource = withTimeout(SCRIPT_EXTRACT_TIMEOUT_MS) {
                JsSourceConfig.extract(json, currentCoroutineContext())
            }
            val reason = skipReason(scriptSource)
            return if (reason == null) {
                ValidatedSources(listOf(scriptSource), emptyList())
            } else {
                ValidatedSources(
                    emptyList(),
                    listOf(SkippedSource(scriptSource.bookSourceName, scriptSource.bookSourceUrl, reason))
                )
            }
        }
        val parsed = ArrayList<BookSource>()
        BookSourceIncrementalParser.parseBookSourcesIncrementalInto(
            ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)),
            parsed,
        )
        val accepted = ArrayList<BookSource>(parsed.size)
        val skipped = ArrayList<SkippedSource>()
        parsed.forEach { source ->
            val reason = skipReason(source)
            if (reason == null) {
                accepted.add(source)
            } else {
                skipped.add(SkippedSource(source.bookSourceName, source.bookSourceUrl, reason))
            }
        }
        return ValidatedSources(accepted, skipped)
    }

    /** 单条保存前的校验口径（与批量完全一致）。 */
    fun skipReason(source: BookSource): String? {
        if (!hasValidIdentity(source)) return "源名称和URL不能为空"
        val report = SourceQualityChecker.l1StaticCheckBookSource(source)
        if (!report.deterministicFail) return null
        return report.dimensions.values.firstOrNull { it.state == DimState.FAIL }?.evidence
            ?: "规则残缺"
    }

    // ============================================================ 分组（二期 tasks 2.11）

    /** 全部书源分组名（`BookSourceDao.allGroups` 已做逗号拆分 + 去重）。 */
    suspend fun groups(): List<String> = withContext(IO) { appDb.bookSourceDao.allGroups() }

    /** 某分组下的书源（DAO 用 `like` 匹配，与 App 内分组页同口径）。 */
    suspend fun sourcesByGroup(group: String): List<BookSource> =
        withContext(IO) { appDb.bookSourceDao.getByGroup(group) }

    /**
     * 某分组下**精确归属**的书源（逗号拆分后精确包含，排除 `like` 子串误伤）。
     *
     * 批量禁用/删除/回收等写操作必须走本方法，避免误伤同前缀分组。
     */
    suspend fun exactSourcesInGroup(group: String): List<BookSource> =
        sourcesByGroup(group).filter { SourceGrouping.containsGroup(it.bookSourceGroup, group) }

    /**
     * 分组重命名（`newName` 为空 ⇒ 视为删除该分组标记）。
     *
     * 书源分组的存储形态是**每条源上的逗号串**（`BookSource.bookSourceGroup`），没有独立分组表，
     * 故重命名 = 遍历受影响源、逐条改串后回写（与 App 内分组管理同一份数据模型）。
     */
    suspend fun renameGroup(oldName: String, newName: String?): Int = withContext(IO) {
        val targets = appDb.bookSourceDao.getByGroup(oldName)
        var affected = 0
        targets.forEach { source ->
            val parts = source.bookSourceGroup.orEmpty()
                .split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val renamed = parts.map { if (it == oldName) newName.orEmpty() else it }
                .filter { it.isNotEmpty() }
                .distinct()
            val joined = renamed.joinToString(",")
            if (joined != source.bookSourceGroup.orEmpty()) {
                appDb.bookSourceDao.upGroup(source.bookSourceUrl, joined)
                affected++
            }
        }
        affected
    }

    /** 经典发现文件夹：单归属移动到目标分组。 */
    suspend fun moveSourceToGroup(sourceUrl: String, targetGroup: String): Boolean =
        withContext(IO) {
            appDb.bookSourceDao.upGroup(sourceUrl, targetGroup)
            true
        }

    /**
     * 文件夹成员「移出」：仅把 `group` 标签从该源分组字段中移除，保留其它分组。
     *
     * 必须读最新 DB 行（文件夹网格持有的轻量投影可能陈旧）；已不在该组或无变化返回 false（幂等）。
     */
    suspend fun removeSourceFromGroup(sourceUrl: String, group: String): Boolean =
        withContext(IO) {
            val source = appDb.bookSourceDao.getBookSource(sourceUrl) ?: return@withContext false
            val raw = source.bookSourceGroup.orEmpty()
            if (!SourceGrouping.containsGroup(raw, group)) return@withContext false
            val next = SourceGrouping.removeGroup(raw, group)
            if (next == raw) return@withContext false
            appDb.bookSourceDao.upGroup(sourceUrl, next)
            true
        }

    /**
     * 文件夹「解散」：把所有成员从该分组移出（保留其它分组）+ 清理分组封面。
     *
     * @return 受影响（分组串发生变化的）源数。
     */
    suspend fun dissolveGroup(group: String): Int = withContext(IO) {
        val affected = renameGroup(group, null)
        setGroupCover(group, null)
        affected
    }

    /** 新建文件夹并把两个源移入（单归属）。 */
    suspend fun createGroupWithSources(
        name: String,
        sourceUrlA: String,
        sourceUrlB: String,
    ): Boolean = withContext(IO) {
        appDb.bookSourceDao.upGroup(sourceUrlA, name)
        appDb.bookSourceDao.upGroup(sourceUrlB, name)
        true
    }

    /** 恢复书源顺序（排序撤销；values = url→原 customOrder，逐条写回全量还原）。 */
    suspend fun restoreSourceOrders(values: Map<String, Int>) = withContext(IO) {
        values.forEach { (url, order) -> appDb.bookSourceDao.upOrder(url, order) }
    }

    /** 合并文件夹：成员移入目标（单归属）。 */
    suspend fun mergeGroupInto(fromGroup: String, toGroup: String): Boolean = withContext(IO) {
        if (fromGroup == toGroup) return@withContext false
        val targets = appDb.bookSourceDao.getByGroup(fromGroup)
        targets.forEach { appDb.bookSourceDao.upGroup(it.bookSourceUrl, toGroup) }
        targets.isNotEmpty()
    }

    /** 分组封面映射（发现桌面文件夹拼图展示 / 合并撤销快照共用）。 */
    suspend fun groupCovers(): Map<String, String> = withContext(IO) {
        appDb.sourceGroupCoverDao.getCoversByKind(
            io.legado.app.data.entities.SourceGroupCover.KIND_BOOK
        ).mapNotNull { cover -> cover.cover?.let { cover.groupName to it } }.toMap()
    }

    /** 按原始分组串批量回滚（撤销拖拽；null/空串 = 未分组）。 */
    suspend fun restoreSourceGroups(values: Map<String, String?>) = withContext(IO) {
        values.forEach { (url, raw) -> appDb.bookSourceDao.upGroup(url, raw.orEmpty()) }
    }

    /** 设置/清除书源分组自定义封面（UI 不得直连 DAO —— G-77）。 */
    suspend fun setGroupCover(group: String, cover: String?) = withContext(IO) {        if (cover.isNullOrBlank()) {
            appDb.sourceGroupCoverDao.delete(io.legado.app.data.entities.SourceGroupCover.KIND_BOOK, group)
        } else {
            appDb.sourceGroupCoverDao.upsert(
                io.legado.app.data.entities.SourceGroupCover(
                    io.legado.app.data.entities.SourceGroupCover.KIND_BOOK, group, cover
                )
            )
        }
    }

    /** 批量启用 / 停用书源。 */
    suspend fun setEnabled(urls: List<String>, enabled: Boolean): Int = withContext(IO) {
        val count = urls.count { url ->
            val exist = appDb.bookSourceDao.getBookSource(url) ?: return@count false
            appDb.bookSourceDao.enable(exist.bookSourceUrl, enabled)
            true
        }
        // 写源后立即失效查询缓存，避免 2s TTL 内读到旧启停态（与 SourceHelp.enableSource 同口径）
        SourceQueryCache.invalidate()
        count
    }

    // ============================================================ 回收站（二期 tasks 2.11）

    /** 回收站条目（`type` 为空 ⇒ 全部，否则按 book/rss 过滤）。 */
    suspend fun recycleBin(type: String?): List<SourceRecycleBin> = withContext(IO) {
        if (type.isNullOrBlank()) {
            appDb.sourceRecycleBinDao.flowAll().first()
        } else {
            appDb.sourceRecycleBinDao.flowByType(type).first()
        }
    }

    /** 从回收站恢复单条（`overwrite=false` 且同名冲突时返回 `conflict=true`，不落库）。 */
    suspend fun restoreFromRecycle(id: Long, overwrite: Boolean): Map<String, Any?> = withContext(IO) {
        val item = appDb.sourceRecycleBinDao.getById(id)
            ?: throw NoSuchElementException("回收站条目不存在：$id")
        if (!overwrite && SourceRecycleBinHelp.hasConflict(item)) {
            return@withContext mapOf("restored" to false, "conflict" to true, "name" to item.name)
        }
        SourceRecycleBinHelp.restore(item, overwrite)
        appDb.sourceRecycleBinDao.deleteById(id)
        mapOf("restored" to true, "conflict" to false, "name" to item.name, "type" to item.type)
    }

    /** 清空回收站（含已过期条目），返回删除条数。 */
    suspend fun purgeRecycle(): Int = withContext(IO) {
        val all = appDb.sourceRecycleBinDao.flowAll().first()
        if (all.isEmpty()) 0 else {
            appDb.sourceRecycleBinDao.delete(*all.toTypedArray())
            all.size
        }
    }

    // ============================================================ 源变量（二期 tasks 2.11）

    /** 读取源变量（`BaseSource.getVariable`，落 `CacheManager` 的 `sourceVariable_{key}`）。 */
    suspend fun variables(url: String): Map<String, Any?> = withContext(IO) {
        val source = appDb.bookSourceDao.getBookSource(url)
            ?: throw NoSuchElementException("书源不存在：$url")
        mapOf("url" to url, "variable" to source.getVariable())
    }

    /**
     * 保存源变量。
     *
     * `variable` 为 null / 空串 ⇒ 清除（`setVariable(null)`）；否则按 App 的 `putVariable` 语义写入
     * （大值自动转 `RuleBigDataHelp`，与 `VariableDialog` 完全同一条链）。
     */
    suspend fun saveVariables(url: String, variable: String?): Map<String, Any?> = withContext(IO) {
        val source = appDb.bookSourceDao.getBookSource(url)
            ?: throw NoSuchElementException("书源不存在：$url")
        if (variable.isNullOrEmpty()) source.setVariable(null) else source.putVariable(variable)
        mapOf("url" to url, "variable" to source.getVariable())
    }

    // ============================================================ 导出 / 分享（二期 tasks 2.11）

    /** 导出书源 JSON 串（指定 url 列表；为空 ⇒ 全部启用源）。 */
    suspend fun exportJson(urls: List<String>): String = withContext(IO) {
        val list = if (urls.isEmpty()) {
            appDb.bookSourceDao.allEnabled
        } else {
            urls.mapNotNull { appDb.bookSourceDao.getBookSource(it) }
        }
        GSON.toJson(list)
    }

    /**
     * 生成分享二维码（返回内容串 + PNG base64）。
     *
     * 二维码内容串与 App 内「分享书源」同格式（`GSON.toJson(源列表)`），
     * 图片由 [QRCodeUtils.createQRCode] 生成；MCP 出参是 JSON，故以 base64 承载 PNG。
     */
    suspend fun shareQr(urls: List<String>, size: Int): Map<String, Any?> {
        val content = exportJson(urls)
        val bitmap = QRCodeUtils.createQRCode(content, size.coerceIn(200, 1024))
            ?: throw IllegalStateException("二维码生成失败（内容可能过长）")
        val bytes = java.io.ByteArrayOutputStream().use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        bitmap.recycle()
        return mapOf(
            "content" to content,
            "size" to bytes.size,
            "pngBase64" to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
        )
    }

    // ============================================================ 导入（二期 tasks 2.11）

    /**
     * 批量导入书源（复用 [parseAndValidate] 同一校验口径后落库）。
     *
     * 与 App 导入页判据一致：`deterministicFail` 的源默认不导入（返回在 `skipped` 里）。
     */
    suspend fun importJson(json: String): Map<String, Any?> {
        val validated = parseAndValidate(json)
        val saved = saveSources(validated.accepted)
        return mapOf(
            "imported" to saved.size,
            "skipped" to validated.skipped.size,
            "skippedDetail" to validated.skipped.take(20),
        )
    }

    // ============================================================ 源质量报告（二期 tasks 2.11）

    /**
     * 批量源质量报告（**L1 静态体检，0 网络**）。
     *
     * 与 App 导入页/质量报告页同一件 [SourceQualityChecker.l1StaticCheckBookSource]；
     * 需要联网实测的深度体检走 L3 工具 `validate_source`（debug 面）。
     *
     * @param apply 非空时落库：`disable_failed` ⇒ 停用确定性失败的源；`delete_failed` ⇒ 从书架源中删除
     */
    suspend fun qualityReport(urls: List<String>, apply: String?): Map<String, Any?> {
        val sources = withContext(IO) {
            if (urls.isEmpty()) appDb.bookSourceDao.all
            else urls.mapNotNull { appDb.bookSourceDao.getBookSource(it) }
        }
        val reports = sources.map { source ->
            val report = SourceQualityChecker.l1StaticCheckBookSource(source)
            mapOf(
                "bookSourceUrl" to source.bookSourceUrl,
                "bookSourceName" to source.bookSourceName,
                "score" to report.score,
                "coverage" to report.coverage,
                "deterministicFail" to report.deterministicFail,
                "failureKind" to report.failureKind.name,
                "suspectReasons" to report.suspectReasons.map { it.toString() },
                "dimensions" to report.dimensions.map { (dim, result) ->
                    mapOf(
                        "dim" to dim.name,
                        "state" to result.state.name,
                        "resultCount" to result.resultCount,
                        "durationMs" to result.durationMs,
                        "evidence" to result.evidence,
                    )
                },
            )
        }
        var applied = 0
        when (apply) {
            null, "", "none" -> Unit
            "disable_failed" -> {
                val failed = sources.filter { SourceQualityChecker.l1StaticCheckBookSource(it).deterministicFail }
                applied = setEnabled(failed.map { it.bookSourceUrl }, false)
            }

            "delete_failed" -> {
                val failed = sources.filter { SourceQualityChecker.l1StaticCheckBookSource(it).deterministicFail }
                deleteSources(failed)
                applied = failed.size
            }

            else -> throw IllegalArgumentException("apply 仅支持 none/disable_failed/delete_failed")
        }
        return mapOf(
            "total" to reports.size,
            "failedCount" to reports.count { it["deterministicFail"] == true },
            "applied" to applied,
            "reports" to reports,
        )
    }
}

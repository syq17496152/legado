package io.legado.app.help.source

import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import io.legado.app.constant.AppLog
import io.legado.app.constant.SourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.RssSource
import io.legado.app.help.AppCacheManager
import io.legado.app.help.ConcurrentRateLimiter
import io.legado.app.help.cache.ExploreResultCache
import io.legado.app.help.cache.RssResultCache
import io.legado.app.help.config.SourceConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.AudioPlay
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadManga
import io.legado.app.model.VideoPlay
import io.legado.app.service.VideoPlayService
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.utils.EncoderUtils
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import splitties.init.appCtx

object SourceHelp {

    private val list18Plus by lazy {
        try {
            return@lazy String(appCtx.assets.open("18PlusList.txt").readBytes())
                .splitNotBlank("\n").map { EncoderUtils.base64Decode(it).trim().lowercase() }.toHashSet()
        } catch (_: Exception) {
            return@lazy emptySet()
        }
    }

    /**
     * BookSource 内存缓存（LRU + 上限 50）
     *
     * 用途：BackstageWebView.load() 在主线程通过 runBlocking 查询数据库获取 BookSource，
     * 长跑下频繁主线程阻塞影响 UI 流畅度。改为先读内存缓存，未命中再走数据库。
     *
     * 缓存一致性：insertBookSource 写入；deleteBookSourceInternal 删除。
     * 缓存对象为 BookSource 实体，书源编辑后需走 insertBookSource 刷新缓存。
     *
     * 已知上限：50 个 BookSource 约 250KB 内存（每个约 5KB） | 升级路径：如内存紧张可降至 20
     */
    private val bookSourceCache = android.util.LruCache<String, BookSource>(50)

    /**
     * 读取内存缓存中的 BookSource（不查数据库）
     * 调用方：BackstageWebView.load() 主线程场景，未命中需自行 runBlocking 查数据库
     */
    fun getCachedBookSource(key: String): BookSource? = bookSourceCache.get(key)

    /**
     * 写入内存缓存
     * 调用方：insertBookSource / BackstageWebView 未命中后查询数据库写入
     */
    fun putBookSourceCache(key: String, source: BookSource) {
        bookSourceCache.put(key, source)
    }

    /**
     * 删除内存缓存（删源时调用）
     */
    fun removeBookSourceCache(key: String) {
        bookSourceCache.remove(key)
    }

    /**
     * 读取书源/订阅源（会话态优先，其次 R18 短时缓存，未命中回库）。
     *
     * R18（B4）：末段回库查询包进 [SourceQueryCache]（TTL + epoch 失效）；
     * 六类写源入口会让缓存整体失效 ⇒ 「写完立即读到最新」，开关关闭时行为与改造前一致。
     */
    fun getSource(key: String?): BaseSource? {
        key ?: return null
        if (ReadBook.bookSource?.bookSourceUrl == key) {
            return ReadBook.bookSource
        } else if (AudioPlay.bookSource?.bookSourceUrl == key) {
            return AudioPlay.bookSource
        } else if (ReadManga.bookSource?.bookSourceUrl == key) {
            return ReadManga.bookSource
        } else if (VideoPlay.source?.getKey() == key) {
            return VideoPlay.source
        }
        return SourceQueryCache.get("any:$key") {
            appDb.bookSourceDao.getBookSource(key)
                ?: appDb.rssSourceDao.getByKey(key)
        }
    }

    fun getSource(key: String?, @SourceType.Type type: Int): BaseSource? {
        key ?: return null
        return when (type) {
            SourceType.book -> SourceQueryCache.get("book:$key") {
                appDb.bookSourceDao.getBookSource(key)
            }
            SourceType.rss -> SourceQueryCache.get("rss:$key") {
                appDb.rssSourceDao.getByKey(key)
            }
            else -> null
        }
    }

    fun deleteSource(key: String, @SourceType.Type type: Int) {
        when (type) {
            SourceType.book -> deleteBookSource(key)
            SourceType.rss -> deleteRssSource(key)
        }
    }

    fun deleteBookSourceParts(sources: List<BookSourcePart>) {
        appDb.runInTransaction {
            sources.forEach {
                deleteBookSourceInternal(it.bookSourceUrl)
            }
        }
        AppCacheManager.clearSourceVariables()
    }

    fun deleteBookSources(sources: List<BookSource>) {
        appDb.runInTransaction {
            sources.forEach {
                deleteBookSourceInternal(it.bookSourceUrl)
            }
        }
        AppCacheManager.clearSourceVariables()
    }

    private fun deleteBookSourceInternal(key: String, recycle: Boolean = true) {
        // B7 回收站：删除前回收（开关关时 recycle 内部直接 return，不影响原行为；runCatching 防回收异常阻断删除）
        // recycle=false 用于「显式移入回收站」已提前入库后跳过二次回收
        if (recycle) {
            kotlin.runCatching {
                appDb.bookSourceDao.getBookSource(key)?.let {
                    SourceRecycleBinHelp.recycleBookSources(listOf(it))
                }
            }
        }
        removeBookSourceCache(key)
        appDb.bookSourceDao.delete(key)
        // R18（B4）：写源入口 ②删除源 —— 使查询缓存整体失效（epoch++）
        SourceQueryCache.invalidate()
        appDb.cacheDao.deleteSourceVariables(key)
        SourceConfig.removeSource(key)
        // F-P1-C4 删源时清理并发限流记录，避免内存泄漏
        ConcurrentRateLimiter.clearRecord(key)
        // P0-S2 删源联动：清理脚本缓存命名空间（DB+内存+文件三处，失败不阻断删源，E17）
        kotlin.runCatching { BookSourceCacheStore.clear(key) }.onFailure {
            AppLog.putDebugWithTag(
                AppLog.TAG_SOURCE_CACHE,
                "clear source cache failed ns=${BookSourceStorageScope.namespace(key).take(8)} err=${it.localizedMessage}",
                null,
                AppLog.Level.WARN
            )
        }
    }

    fun deleteBookSource(key: String) {
        deleteBookSourceInternal(key)
        AppCacheManager.clearSourceVariables()
    }

    /**
     * 显式「移入回收站」：强制入库（忽略全局开关）后以 recycle=false 删除，
     * 避免重复回收；删除后原列表/搜索立即不可见（含查询缓存失效）。
     */
    fun moveBookSourcesToRecycleBin(sources: List<BookSource>) {
        if (sources.isEmpty()) return
        appDb.runInTransaction {
            val full = sources.mapNotNull { appDb.bookSourceDao.getBookSource(it.bookSourceUrl) }
            if (full.isEmpty()) return@runInTransaction
            SourceRecycleBinHelp.recycleBookSources(full, force = true)
            full.forEach { deleteBookSourceInternal(it.bookSourceUrl, recycle = false) }
        }
        AppCacheManager.clearSourceVariables()
    }

    /**
     * 显式「移入回收站」（按部分实体，供 UI 调用）：UI 不直连 DAO —— G-77。
     */
    fun moveBookSourcePartsToRecycleBin(parts: List<BookSourcePart>) {
        if (parts.isEmpty()) return
        val full = parts.mapNotNull { appDb.bookSourceDao.getBookSource(it.bookSourceUrl) }
        moveBookSourcesToRecycleBin(full)
    }

    fun deleteRssSources(sources: List<RssSource>) {
        appDb.runInTransaction {
            sources.forEach {
                deleteRssSourceInternal(it.sourceUrl)
            }
        }
        AppCacheManager.clearSourceVariables()
    }

    private fun deleteRssSourceInternal(key: String, recycle: Boolean = true) {
        // B7 回收站：删除前回收（开关关时 recycle 内部直接 return，不影响原行为；runCatching 防回收异常阻断删除）
        // recycle=false 用于「显式移入回收站」已提前入库后跳过二次回收
        if (recycle) {
            kotlin.runCatching {
                appDb.rssSourceDao.getByKey(key)?.let {
                    SourceRecycleBinHelp.recycleRssSources(listOf(it))
                }
            }
        }
        appDb.rssSourceDao.delete(key)
        appDb.rssArticleDao.delete(key)
        // R18（B4）：写源入口 ②删除源（订阅）—— 使查询缓存整体失效
        SourceQueryCache.invalidate()
        appDb.cacheDao.deleteSourceVariables(key)
        // F-P1-C4 删源时清理并发限流记录，避免内存泄漏
        ConcurrentRateLimiter.clearRecord(key)
        // P0-S2 删源联动：清理脚本缓存命名空间（RssSource 用 sourceUrl 作 key；前缀清理对未隔离数据无副作用，E17）
        kotlin.runCatching { BookSourceCacheStore.clear(key) }.onFailure {
            AppLog.putDebugWithTag(
                AppLog.TAG_SOURCE_CACHE,
                "clear rss source cache failed ns=${BookSourceStorageScope.namespace(key).take(8)} err=${it.localizedMessage}",
                null,
                AppLog.Level.WARN
            )
        }
    }

    fun deleteRssSource(key: String) {
        deleteRssSourceInternal(key)
        AppCacheManager.clearSourceVariables()
    }

    /**
     * 显式「移入回收站」（订阅源）：强制入库后以 recycle=false 删除，避免重复回收。
     */
    fun moveRssSourcesToRecycleBin(sources: List<RssSource>) {
        if (sources.isEmpty()) return
        appDb.runInTransaction {
            val full = sources.mapNotNull { appDb.rssSourceDao.getByKey(it.sourceUrl) }
            if (full.isEmpty()) return@runInTransaction
            SourceRecycleBinHelp.recycleRssSources(full, force = true)
            full.forEach { deleteRssSourceInternal(it.sourceUrl, recycle = false) }
        }
        AppCacheManager.clearSourceVariables()
    }

    fun enableSource(key: String, @SourceType.Type type: Int, enable: Boolean) {
        when (type) {
            SourceType.book -> appDb.bookSourceDao.enable(key, enable)
            SourceType.rss -> appDb.rssSourceDao.enable(key, enable)
        }
        // R18（B4）：启停属于写源（影响 getSource 命中结果的可用态）⇒ 一并失效
        SourceQueryCache.invalidate()
    }

    fun insertRssSource(vararg rssSources: RssSource) {
        val rssSourcesGroup = rssSources.groupBy {
            is18Plus(it.sourceUrl)
        }
        rssSourcesGroup[true]?.forEach {
            appCtx.toastOnUi("${it.sourceName}是18+网址,禁止导入.")
        }
        rssSourcesGroup[false]?.let {
            appDb.rssSourceDao.insert(*it.toTypedArray())
            // NF-07 O2：源内容变化 ⇒ 该源列表结果缓存立即失效
            it.forEach { source -> RssResultCache.invalidateSource(source.sourceUrl) }
            // R18（B4）：写源入口 ①新增/③批量导入（订阅）
            SourceQueryCache.invalidate()
        }
    }

    fun insertBookSource(vararg bookSources: BookSource) {
        val bookSourcesGroup = bookSources.groupBy {
            is18Plus(it.bookSourceUrl)
        }
        bookSourcesGroup[true]?.forEach {
            appCtx.toastOnUi("${it.bookSourceName}是18+网址,禁止导入.")
        }
        bookSourcesGroup[false]?.let {
            appDb.bookSourceDao.insert(*it.toTypedArray())
            it.forEach { source ->
                putBookSourceCache(source.bookSourceUrl, source)
                // NF-07 O2：源内容变化 ⇒ 该源列表结果缓存立即失效
                ExploreResultCache.invalidateSource(source.bookSourceUrl)
            }
            // R18（B4）：写源入口 ①新增/③批量导入/⑤内置源自动更新（RuleUpdate 经本函数写入）
            SourceQueryCache.invalidate()
        }
        Coroutine.async {
            adjustSortNumber()
        }
    }

    private fun is18Plus(url: String?): Boolean {
        if (list18Plus.isEmpty()) {
            return false
        }
        val host = hostOf(url) ?: return false
        return is18PlusHost(host, list18Plus)
    }

    /** 取 URL 主机名（去端口、小写）；仅接受 http/https，其余返回 null。 */
    internal fun hostOf(url: String?): String? = url?.toHttpUrlOrNull()?.host

    /**
     * 主机名是否命中 18+ 黑名单（纯函数，便于单测）。
     *
     * 修复：原实现取 `baseUrl.split("//", ".")` 的**末两段**（如 `co.uk`）比对，导致
     * ①大小写不同、②带端口、③`.co.uk`/`.com.cn` 这类多级后缀三处均可绕过导入拦截。
     * 现改为「从任一标签边界起到末尾」的后缀匹配（`a.foo.com` → `a.foo.com`、`foo.com`），
     * 黑名单项按注册域名登记即可，同时不会把 `evilfoo.com` 误判为 `foo.com`。
     */
    internal fun is18PlusHost(host: String, hosts: Set<String>): Boolean {
        if (hosts.isEmpty()) return false
        val labels = host.trim().lowercase().split('.').filter { it.isNotEmpty() }
        if (labels.size < 2) return false
        for (i in 0..labels.size - 2) {
            if (hosts.contains(labels.subList(i, labels.size).joinToString("."))) return true
        }
        return false
    }

    /**
     * 调整排序序号
     */
    fun adjustSortNumber() {
        if (
                appDb.bookSourceDao.maxOrder > 99999
                || appDb.bookSourceDao.minOrder < -99999
                || appDb.bookSourceDao.hasDuplicateOrder
            ) {
                val sources = appDb.bookSourceDao.allPart
                sources.forEachIndexed { index, bookSource ->
                    bookSource.customOrder = index
                }
                appDb.bookSourceDao.upOrder(sources)
            }
    }

    fun openVideoPlayer(source: BaseSource?, url: String, title: String, isFloat: Boolean) {
        if (isFloat) {
            val intent = Intent(appCtx, VideoPlayService::class.java).apply {
                putExtra("videoUrl", url)
                putExtra("videoTitle", title)
                putExtra("sourceKey", source?.getKey())
                putExtra("sourceType", source?.getSourceType())
            }
            ContextCompat.startForegroundService(appCtx, intent)
        } else {
            appCtx.startActivity<VideoPlayerActivity> {
                putExtra("videoUrl", url)
                putExtra("videoTitle", title)
                putExtra("sourceKey", source?.getKey())
                putExtra("sourceType", source?.getSourceType())
            }
        }
    }

}
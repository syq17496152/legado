package io.legado.app.model

import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RuleSub
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.RuleSetDigest
import io.legado.app.help.source.RuleSubThrottle
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.SourceTrustStore
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

object RuleUpdate {
    val cacheBookSourceMap = ConcurrentHashMap<String, List<BookSource>>()
    val cacheRssSourceMap = ConcurrentHashMap<String, List<RssSource>>()
    val cacheReplaceRuleMap = ConcurrentHashMap<String, List<ReplaceRule>>()

    /**
     * T0-08：待确认规则集的内容指纹（与三个 cache map 同生命周期）。
     * 用户确认导入时由 `Import*ViewModel` 读取并写入 [io.legado.app.help.source.SourceTrustStore]。
     */
    val cacheDigestMap = ConcurrentHashMap<String, String>()

    /**
     * T1-15：历史订阅 interval=0 一次性归一化为 24h（0 落地为「仅手动」后，
     * 自动更新的老订阅若保持 0 会永不再更新）。
     */
    suspend fun normalizeAutoUpdateInterval() {
        if (!LocalConfig.needNormalizeRuleSubInterval) return
        withContext(IO) {
            appDb.ruleSubDao.all
                .filter { it.autoUpdate && it.updateInterval <= 0 }
                .forEach {
                    it.updateInterval = RuleSubThrottle.DEFAULT_INTERVAL_HOURS
                    appDb.ruleSubDao.update(it)
                }
        }
        LocalConfig.markRuleSubIntervalNormalized()
    }

    /**
     * 按订阅配置拉取并写入规则。
     *
     * T1-15 三条修正：
     * ①interval<=0（仅手动）直接返回，不再每次启动全量下载；
     * ②间隔按 Long 计算，避免 `updateInterval * 3600 * 1000L` 的 Int 乘法溢出；
     * ③`update` 水位改为**成功后才写**（原在下载前写，失败即被静默节流到下一周期）。
     *
     * @return true = 有更新且需弹「导入确认」UI（静默更新不返回 true）
     */
    suspend fun cacheSource(ruleSub: RuleSub): Boolean {
        val url = ruleSub.url
        val type = ruleSub.type
        val silentUpdate = ruleSub.silentUpdate
        if (!RuleSubThrottle.isDue(
                ruleSub.update, ruleSub.updateInterval, System.currentTimeMillis()
            )
        ) {
            return false
        }
        var upRules = false
        var needConfirm = false
        var digest: String? = null
        val result = kotlin.runCatching {
            // T0-08：整包读成文本一次，既做内容指纹，也避免二次下载
            val raw = okHttpClient.newCallResponseBody {
                if (url.endsWith("#requestWithoutUA")) {
                    url(url.substringBeforeLast("#requestWithoutUA"))
                    header(AppConst.UA_NAME, "null")
                } else {
                    url(url)
                }
            }.decompressed().byteStream().use {
                it.readBytes().toString(Charsets.UTF_8)
            }
            digest = RuleSetDigest.digest(raw)
            // T0-08：静默更新必须先过「内容指纹未变化」的信任闸门。
            // 未确认过 / 内容已变化 ⇒ 转走确认导入（复用既有导入预览），不再无提示落库执行源内 JS。
            val silentAllowed = silentUpdate && !SourceTrustStore.needsConfirm(url, digest)
            when (type) {
                0 -> GSON.fromJsonArray<BookSource>(raw).getOrThrow().let { lists ->
                    val source = lists.firstOrNull() ?: return@let
                    if (source.bookSourceUrl.isEmpty()) {
                        throw NoStackTraceException("不是书源")
                    }
                    lists.forEach { list ->
                        val localSource =
                            withContext(IO) { appDb.bookSourceDao.getBookSourcePart(list.bookSourceUrl) }
                        if (localSource == null || localSource.lastUpdateTime < list.lastUpdateTime) {
                            if (silentAllowed) {
                                if (localSource != null) {
                                    list.bookSourceGroup = localSource.bookSourceGroup
                                }
                                SourceHelp.insertBookSource(list)
                                upRules = true
                            } else {
                                cacheBookSourceMap[url] = lists
                                cacheDigestMap[url] = digest.orEmpty()
                                needConfirm = true
                                return@forEach
                            }
                        }
                    }
                }
                1 -> GSON.fromJsonArray<RssSource>(raw).getOrThrow().let { lists ->
                    val source = lists.firstOrNull() ?: return@let
                    if (source.sourceUrl.isEmpty()) {
                        throw NoStackTraceException("不是订阅源")
                    }
                    lists.forEach { list ->
                        val localSource = withContext(IO) { appDb.rssSourceDao.getByKey(list.sourceUrl) }
                        if (localSource == null || localSource.lastUpdateTime < list.lastUpdateTime) {
                            if (silentAllowed) {
                                if (localSource != null) {
                                    list.sourceGroup = localSource.sourceGroup
                                }
                                SourceHelp.insertRssSource(list)
                            } else {
                                cacheRssSourceMap[url] = lists
                                cacheDigestMap[url] = digest.orEmpty()
                                needConfirm = true
                                return@forEach
                            }
                        }
                    }
                }
                2 -> GSON.fromJsonArray<ReplaceRule>(raw).getOrThrow().let { lists ->
                    lists.forEach { list ->
                        val oldRule = withContext(IO) { appDb.replaceRuleDao.findById(list.id) }
                        if (oldRule == null || list.pattern != oldRule.pattern ||
                            list.replacement != oldRule.replacement
                        ) {
                            if (silentAllowed) {
                                withContext(IO) { appDb.replaceRuleDao.insert(list) }
                                upRules = true
                            } else {
                                cacheReplaceRuleMap[url] = lists
                                cacheDigestMap[url] = digest.orEmpty()
                                needConfirm = true
                                return@forEach
                            }
                        }
                    }
                }
            }
        }
        if (result.isFailure) {
            currentCoroutineContext().ensureActive()
            AppLog.put("规则订阅更新失败：${ruleSub.name}\n${result.exceptionOrNull()?.localizedMessage}",
                result.exceptionOrNull())
            // T1-15：失败不推进水位 ⇒ 下次启动重试
            return false
        }
        // 成功（含「已缓存待确认」的手动路径）才写水位
        ruleSub.update = System.currentTimeMillis()
        withContext(IO) { appDb.ruleSubDao.update(ruleSub) }
        if (upRules) {
            ContentProcessor.upReplaceRules()
        }
        return needConfirm
    }
}

package io.legado.app.ui.rss.source.edit

import android.app.Application
import android.content.Intent
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppLog.TAG_SOURCE_RECYCLE_BIN
import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppCacheManager
import io.legado.app.help.ConcurrentRateLimiter.Companion.concurrentRecordMap
import io.legado.app.help.RuleComplete
import io.legado.app.help.http.CookieStore
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.SourceQueryCache
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.help.source.removeSortCache
import io.legado.app.model.SharedJsScope
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getClipText
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers


class RssSourceEditViewModel(application: Application) : BaseViewModel(application) {
    var autoComplete = false
    var rssSource: RssSource? = null

    /** >0 表示当前编辑对象来自回收站；保存成功后据此删除回收项（保存即还原）。 */
    var fromRecycleBinId: Long = 0L
        private set

    fun initData(intent: Intent, onFinally: () -> Unit) {
        execute {
            val recycleBinId = intent.getLongExtra("recycleBinId", 0L)
            if (recycleBinId > 0) {
                // 回收站来源：直接反序列化 payload，不写库、不查主表
                fromRecycleBinId = recycleBinId
                rssSource = SourceRecycleBinHelp.rssSourceFromBin(recycleBinId)
            } else {
                val key = intent.getStringExtra("sourceUrl")
                if (key != null) {
                    RssSourceKernel.source(key)?.let {
                        rssSource = it
                    }
                }
            }
        }.onFinally {
            onFinally()
        }
    }

    fun save(source: RssSource, success: ((RssSource) -> Unit)) {
        execute {
            if (source.sourceUrl.isBlank() || source.sourceName.isBlank()) {
                throw NoStackTraceException(context.getString(R.string.non_null_name_url))
            }
            val oldSource = rssSource ?: RssSource()
            if (!source.equal(oldSource)) {
                source.lastUpdateTime = System.currentTimeMillis()
                if (oldSource.sortUrl != source.sortUrl) {
                    oldSource.removeSortCache()
                }
                if (oldSource.jsLib != source.jsLib) {
                    SharedJsScope.remove(oldSource.jsLib)
                }
            }
            rssSource?.let {
                // 源 URL 变更 ⇒ 源变量内存缓存需整体失效（库内迁移由 Kernel 的 replaceSource 承担）
                if (it.sourceUrl != source.sourceUrl) {
                    AppCacheManager.clearSourceVariables()
                }
            }
            RssSourceKernel.replaceSource(rssSource, source)
            // R18（B4）：写源入口 ①新增/编辑订阅源 —— 使查询缓存整体失效（epoch++）
            SourceQueryCache.invalidate()
            rssSource = source
            // 回收站来源：保存即还原 —— 主表写入成功后删除对应回收项（失败不阻断保存）
            if (fromRecycleBinId > 0) {
                kotlin.runCatching { SourceRecycleBinHelp.removeById(fromRecycleBinId) }
                    .onSuccess { if (it > 0) fromRecycleBinId = 0L }
                    .onFailure {
                        AppLog.putDebugWithTag(
                            TAG_SOURCE_RECYCLE_BIN,
                            "编辑保存后清理回收项失败: id=${fromRecycleBinId}",
                            it
                        )
                    }
            }
            concurrentRecordMap.remove(source.sourceUrl) //删除并发限制缓存
            source
        }.onSuccess {
            success(it)
        }.onError {
            context.toastOnUi(it.localizedMessage)
            it.printOnDebug()
        }
    }

    fun pasteSource(onSuccess: (source: RssSource) -> Unit) {
        execute(context = Dispatchers.Main) {
            var source: RssSource? = null
            context.getClipText()?.let { json ->
                source = GSON.fromJsonObject<RssSource>(json).getOrThrow()
            }
            source
        }.onError {
            context.toastOnUi(it.localizedMessage)
        }.onSuccess {
            if (it != null) {
                onSuccess(it)
            } else {
                context.toastOnUi("格式不对")
            }
        }
    }

    fun importSource(text: String, finally: (source: RssSource) -> Unit) {
        execute {
            val text1 = text.trim()
            GSON.fromJsonObject<RssSource>(text1).getOrThrow().let {
                finally.invoke(it)
            }
        }.onError {
            context.toastOnUi(it.stackTraceStr)
        }
    }

    fun clearCookie(url: String) {
        execute {
            // BUG3 fix: 清除cookie时同步清理多层缓存
            // 1. 清除CookieStore中的cookie
            CookieStore.removeCookie(url)
            // 2. 清除OkHttp DiskCache（缓存了530等错误响应）
            kotlin.runCatching {
                okHttpClient.cache?.evictAll()
            }.onFailure {
                io.legado.app.constant.AppLog.putDebug("clearCookie: OkHttp cache evictAll failed: ${it.message}")
            }
            // 3. 清除WebView cookie
            kotlin.runCatching {
                android.webkit.CookieManager.getInstance().flush()
            }
            // 4. 清除ACache内存缓存
            kotlin.runCatching {
                io.legado.app.utils.ACache.get().remove(url)
            }
            io.legado.app.constant.AppLog.putDebugWithTag(
                io.legado.app.constant.AppLog.TAG_RSS_SOURCE_EDIT,
                "clearCookie: removed cookie+cache for url=/path/${url.hashCode()}",
                level = io.legado.app.constant.AppLog.Level.INFO
            )
        }
    }

    fun ruleComplete(rule: String?, preRule: String? = null, type: Int = 1): String? {
        if (autoComplete) {
            return RuleComplete.autoComplete(rule, preRule, type)
        }
        return rule
    }

}
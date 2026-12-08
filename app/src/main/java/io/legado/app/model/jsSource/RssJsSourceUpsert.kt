package io.legado.app.model.jsSource

import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.help.cache.RssResultCache
import io.legado.app.help.source.SourceHelp
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * 串行校验并保存单文件 JS 订阅源（与 [JsSourceUpsert] 同构）。
 *
 * 与书源版的差异：无「发现分类缓存」概念；保存成功后必须让结果缓存失效，
 * 且刷新 `lastUpdateTime`——它是 `RssResultCache` 的 `ruleVersion` 组成部分，
 * 不刷新会导致「改了脚本仍读旧缓存」（design AD-06 强约束）。
 */
object RssJsSourceUpsert {

    const val MAX_SOURCE_BYTES = 1024 * 1024

    enum class PayloadIssue {
        EMPTY,
        TOO_LARGE,
    }

    private val saveMutex = Mutex()

    fun validatePayload(text: String?): PayloadIssue? {
        if (text.isNullOrBlank()) return PayloadIssue.EMPTY
        if (text.length > MAX_SOURCE_BYTES ||
            text.toByteArray(Charsets.UTF_8).size > MAX_SOURCE_BYTES
        ) {
            return PayloadIssue.TOO_LARGE
        }
        return null
    }

    /**
     * @param text 脚本正文
     * @param openedSourceUrl 从已打开源进入编辑时的原 sourceUrl（用于改名冲突判定）
     */
    suspend fun save(
        text: String,
        openedSourceUrl: String? = null,
    ): RssSource {
        validatePayload(text)?.let {
            throw IllegalArgumentException(
                if (it == PayloadIssue.EMPTY) "JS 订阅源内容为空" else "JS 订阅源不能超过 1 MiB"
            )
        }
        return withSaveLock {
            withContext(IO) {
                val oldUrl = openedSourceUrl?.takeIf(String::isNotBlank)
                val openedSource = oldUrl?.let { appDb.rssSourceDao.getByKey(it) }
                if (oldUrl != null && openedSource == null) {
                    throw IllegalArgumentException("原订阅源已不存在，请重新打开后保存")
                }
                val source = RssJsSourceConfig.extract(
                    text = text,
                    coroutineContext = currentCoroutineContext(),
                    externalJsLib = openedSource?.jsLib,
                )
                val targetSource = appDb.rssSourceDao.getByKey(source.sourceUrl)
                if (openedSource != null &&
                    openedSource.sourceUrl != source.sourceUrl &&
                    targetSource != null
                ) {
                    throw IllegalArgumentException("目标订阅源 URL 已存在，请先删除目标订阅源")
                }
                val old = openedSource ?: targetSource
                val changed = old == null || !source.equal(old)
                if (!changed) return@withContext requireNotNull(old)
                old?.let {
                    // 用户状态优先保留（与书源版同口径）
                    source.enabled = it.enabled
                    source.customOrder = it.customOrder
                    source.weight = it.weight
                    if (source.sourceGroup.isNullOrBlank()) {
                        source.sourceGroup = it.sourceGroup
                    }
                }
                source.lastUpdateTime = System.currentTimeMillis()
                if (old != null && old.sourceUrl != source.sourceUrl) {
                    SourceHelp.deleteRssSources(listOf(old))
                }
                appDb.rssSourceDao.insert(source)
                RssResultCache.invalidateSource(source.sourceUrl)
                source
            }
        }
    }

    internal suspend fun <T> withSaveLock(block: suspend () -> T): T {
        saveMutex.lock()
        return try {
            block()
        } finally {
            saveMutex.unlock()
        }
    }
}

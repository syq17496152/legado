package io.legado.app.help.book

import androidx.annotation.Keep
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AtomicTextFileStore
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import splitties.init.appCtx
import java.io.File

/** GSON 反序列化目标：必须 @Keep —— items 为 List<CacheCloudIndexItem>，
 * 泛型签名被 R8 剥离后元素退化为 LinkedTreeMap（2026-09-22 全量审计命中）
 */
@Keep
data class CacheCloudIndex(
    val version: Int = 1,
    val items: List<CacheCloudIndexItem> = emptyList()
)

data class CacheCloudIndexItem(
    val cacheKey: String = "",
    val groupKey: String = "",
    val sourceKey: String = "",
    val mode: String = "",
    val bookUrl: String = "",
    val origin: String = "",
    val originName: String = "",
    val name: String = "",
    val author: String = "",
    val coverUrl: String? = null,
    val intro: String? = null,
    val latestChapterTitle: String? = null,
    val type: Int = 0,
    val totalChapterCount: Int = 0,
    val cachedChapterCount: Int = 0,
    val zipFileName: String = "",
    val updatedAt: Long = 0L
)

object CacheCloudIndexStore {

    private const val REMOTE_FILE_NAME = "cache_index.json"
    private const val LOCAL_FILE_PREFIX = "cache_index_local_"

    private val rootDir: File
        get() = appCtx.externalFiles.getFile("cachePackages")

    fun remoteFileName(): String = REMOTE_FILE_NAME

    /**
     * 读取本地缓存索引。
     *
     * 容错口径：索引只是**可重建的元数据**，文件缺失 / 读取失败 / JSON 损坏一律按空索引返回，
     * 不得把异常抛给缓存管理页（否则一个坏文件会让整个缓存列表打不开）。
     */
    fun readLocal(storageKey: String, root: File = rootDir): List<CacheCloudIndexItem> {
        val file = localFile(storageKey, root)
        if (!file.exists()) return emptyList()
        return runCatching {
            GSON.fromJsonObject<CacheCloudIndex>(file.readText()).getOrNull()?.items.orEmpty()
        }.onFailure {
            AppLog.put("读取缓存索引失败，按空索引处理：${it.localizedMessage}", it)
        }.getOrDefault(emptyList())
    }

    /**
     * 写本地缓存索引。
     *
     * **必须原子写**：该文件是后续 upsert/merge 的唯一基线，普通 `writeText` 在进程被杀时会留下
     * 半截 JSON ⇒ 下次读取为空 ⇒ 再写回时把其余条目整批抹掉（缓存包还在，索引却「消失」）。
     * 复用全仓统一的 [AtomicTextFileStore]（staging → 校验 → 原子替换）。
     */
    fun writeLocal(items: List<CacheCloudIndexItem>, storageKey: String, root: File = rootDir) {
        root.mkdirs()
        val text = GSON.toJson(CacheCloudIndex(items = items.sortedByDescending { it.updatedAt }))
        AtomicTextFileStore(localFile(storageKey, root)).writeVerified(text) { it == text }
    }

    fun upsertLocal(item: CacheCloudIndexItem, storageKey: String, root: File = rootDir) {
        val merged = linkedMapOf<String, CacheCloudIndexItem>()
        readLocal(storageKey, root).forEach { merged[it.cacheKey] = it }
        val current = merged[item.cacheKey]
        if (current == null || item.updatedAt >= current.updatedAt) {
            merged[item.cacheKey] = item
        }
        writeLocal(merged.values.toList(), storageKey, root)
    }

    fun removeLocal(cacheKey: String, storageKey: String, root: File = rootDir) {
        writeLocal(readLocal(storageKey, root).filterNot { it.cacheKey == cacheKey }, storageKey, root)
    }

    private fun localFile(storageKey: String, root: File): File {
        val digest = MD5Utils.md5Encode(storageKey.ifBlank { "default" })
        return root.getFile("$LOCAL_FILE_PREFIX$digest.json")
    }
}

fun Book.cacheGroupKey(mode: String): String {
    return listOf(mode, name.trim(), getRealAuthor().trim()).joinToString(separator = "\u001F")
}

fun Book.cacheSourceKey(): String {
    return listOf(origin.ifBlank { originName }, bookUrl).joinToString(separator = "\u001F")
}

fun Book.cacheRemoteKey(mode: String): String {
    return listOf(mode, cacheSourceKey()).joinToString(separator = "\u001F")
}

fun Book.cacheSourceName(): String {
    return when {
        isLocal -> appCtx.getString(io.legado.app.R.string.local)
        originName.isNotBlank() -> originName
        origin.isNotBlank() -> origin
        else -> appCtx.getString(io.legado.app.R.string.unknown)
    }
}

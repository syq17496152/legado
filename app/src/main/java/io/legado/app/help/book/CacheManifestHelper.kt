package io.legado.app.help.book

import androidx.annotation.Keep
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isSameOrSubFileOf
import io.legado.app.utils.compress.readTextLimited
import java.io.File

object CacheManifestHelper {

    const val MANIFEST_FILE_NAME = "cache_manifest.json"

    /**
     * 缓存清单读取上限（**唯一真源**）：缓存管理页 / 音频清单 / 章节缓存迁移读同一格式时必须复用。
     *
     * 原为 2MB：每章序列化约 200-260B，连续 1 万章左右的长篇网文（真实存在）就会超过该上限，
     * `readTextLimited` 抛错被 `runCatching` 吞成 null —— 缓存包导出/恢复、`resourceUrl` 回填、
     * 迁移内容指纹全部静默降级，现场没有任何报错。8MB 约可容纳 3 万章，同时仍能拦住异常巨型文件。
     */
    internal const val MAX_MANIFEST_BYTES = 8L * 1024L * 1024L

    /** T1-42：超过该章节数不再计算内容指纹（避免目录刷新时全量读盘）。 */
    private const val MAX_FINGERPRINT_CHAPTERS = 50

    fun manifestFile(book: Book): File {
        return File(BookHelp.getCacheDir(book), MANIFEST_FILE_NAME)
    }

    fun read(book: Book): CacheBookManifest? {
        return read(manifestFile(book))
    }

    fun read(file: File): CacheBookManifest? {
        if (!file.isFile) return null
        return runCatching {
            GSON.fromJsonObject<CacheBookManifest>(file.readTextLimited(MAX_MANIFEST_BYTES)).getOrNull()
        }.getOrNull()
    }

    fun listManifests(): List<CacheBookManifest> {
        return listManifests(listCacheDirs())
    }

    fun listCacheDirs(): List<File> {
        val root = File(BookHelp.cachePath)
        return root.listFiles()
            ?.asSequence()
            ?.filter { it.isDirectory }
            ?.toList()
            .orEmpty()
    }

    fun listManifests(cacheDirs: List<File>): List<CacheBookManifest> {
        return cacheDirs
            .asSequence()
            .mapNotNull { dir ->
                // ADR-02：扫描读路径走 mtime/size 缓存，避免每次进入全量解析大 manifest JSON
                CacheScanCache.manifest(File(dir, MANIFEST_FILE_NAME)) { read(it) }
            }
            .toList()
    }

    /**
     * 写缓存清单。
     *
     * @param contentMd5 T1-42 内容指纹提供者（仅对已缓存章节调用；默认取 `nb` 文件 MD5，
     *        旧清单缺该字段 ⇒ 反序列化为 null，迁移时按「无指纹」保持既有行为）
     * @param isChapterCached 章节是否已缓存（尾随 lambda，保持既有调用形态）
     */
    fun write(
        book: Book,
        chapters: List<BookChapter>,
        contentMd5: (BookChapter) -> String? = { chapter ->
            ContentCacheIdentity.md5Of(BookHelp.getChapterCacheFile(book, chapter, "nb"))
        },
        isChapterCached: (BookChapter) -> Boolean
    ): CacheBookManifest? {
        val realChapters = chapters.filterNot { it.isVolume }
        val cachedByIndex = realChapters.associate { it.index to isChapterCached(it) }
        val cachedCount = cachedByIndex.values.count { it }
        val file = manifestFile(book)
        if (cachedCount <= 0) {
            file.delete()
            return null
        }
        val cacheDir = file.parentFile ?: return null
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val now = System.currentTimeMillis()
        // T1-42：只对「章节数 ≤ 50」的书计算指纹 —— 全量读文件在数百章的书上会明显卡顿，
        // 超过阈值则整本不记指纹（迁移时按「无指纹」走既有 url/标题匹配）
        val fingerprintEnabled = realChapters.size <= MAX_FINGERPRINT_CHAPTERS
        val manifest = CacheBookManifest(
            bookUrl = book.bookUrl,
            tocUrl = book.tocUrl,
            origin = book.origin,
            originName = book.originName,
            name = book.name,
            author = book.author,
            kind = book.kind,
            coverUrl = book.coverUrl,
            intro = book.intro,
            type = book.type,
            folderName = book.getFolderName(),
            latestChapterTitle = book.latestChapterTitle,
            totalChapterNum = chapters.size.takeIf { it > 0 } ?: book.totalChapterNum,
            updatedAt = now,
            chapters = chapters.map { chapter ->
                CacheChapterManifest(
                    index = chapter.index,
                    title = chapter.title,
                    isVolume = chapter.isVolume,
                    url = chapter.url,
                    baseUrl = chapter.baseUrl,
                    isVip = chapter.isVip,
                    isPay = chapter.isPay,
                    resourceUrl = chapter.resourceUrl,
                    tag = chapter.tag,
                    wordCount = chapter.wordCount,
                    start = chapter.start,
                    end = chapter.end,
                    startFragmentId = chapter.startFragmentId,
                    endFragmentId = chapter.endFragmentId,
                    variable = chapter.variable,
                    imgUrl = chapter.imgUrl,
                    cached = !chapter.isVolume && cachedByIndex[chapter.index] == true,
                    contentMd5 = if (fingerprintEnabled && !chapter.isVolume &&
                        cachedByIndex[chapter.index] == true
                    ) {
                        contentMd5(chapter)
                    } else {
                        null
                    }
                )
            }
        )
        // 清单是缓存包导出/恢复、`resourceUrl` 回填与迁移指纹的**唯一真源**，落盘必须原子：
        // 直接 writeText 在进程被杀/磁盘满时会留下半截 JSON，read() 静默返回 null，
        // 而该状态要等到这本书**下一次写入缓存**才会自愈（已完结的书永远不会）—— 用户侧表现为
        // 缓存包「无缓存可导出」且无任何报错。同目录 .tmp + rename，rename 失败退化覆盖写。
        writeAtomically(file, GSON.toJson(manifest))
        CacheScanCache.invalidateManifest(file)
        return manifest
    }

    /** 原子写文本：先写同目录 `.tmp` 再 rename；rename 失败（跨卷/被占用）退化为覆盖写。 */
    internal fun writeAtomically(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
            }
        } finally {
            tmp.delete()
        }
    }

    fun delete(book: Book) {
        val file = manifestFile(book)
        file.delete()
        CacheScanCache.invalidateManifest(file)
        file.parentFile?.let { CacheScanCache.invalidateDir(it) }
    }

    fun delete(manifest: CacheBookManifest) {
        val folderName = manifest.folderName.takeIf { it.isNotBlank() }
            ?: toBook(manifest).getFolderName()
        val file = resolveManifestDeleteTarget(File(BookHelp.cachePath), folderName)
        file?.delete()
        if (file != null) {
            CacheScanCache.invalidateManifest(file)
            file.parentFile?.let { CacheScanCache.invalidateDir(it) }
        }
    }

    /**
     * 解析清单删除目标（纯函数，便于 JVM 单测）。
     *
     * 清单可能来自**可导入的缓存包**（不可信输入）：`folderName` 若为 `../..` 或绝对路径，
     * 直接拼接会越出缓存根目录删除同名文件。这里统一 canonical 化并用仓库原语做包含判定，
     * 越界/非法返回 null（调用方跳过删除）。
     */
    internal fun resolveManifestDeleteTarget(cacheRoot: File, folderName: String): File? {
        if (folderName.isBlank()) return null
        val root = runCatching { cacheRoot.canonicalFile }.getOrNull() ?: return null
        val target = runCatching {
            File(root, folderName).resolve(MANIFEST_FILE_NAME).canonicalFile
        }.getOrNull() ?: return null
        return target.takeIf { it.isSameOrSubFileOf(root) }
    }

    fun toBook(manifest: CacheBookManifest): Book {
        return Book(
            bookUrl = manifest.bookUrl,
            tocUrl = manifest.tocUrl,
            origin = manifest.origin,
            originName = manifest.originName,
            name = manifest.name,
            author = manifest.author,
            kind = manifest.kind,
            coverUrl = manifest.coverUrl,
            intro = manifest.intro,
            type = manifest.type,
            latestChapterTitle = manifest.latestChapterTitle,
            totalChapterNum = manifest.totalChapterNum,
            canUpdate = false
        )
    }

    fun toChapters(
        manifest: CacheBookManifest,
        targetBookUrl: String = manifest.bookUrl
    ): List<BookChapter> {
        return manifest.chapters
            .sortedBy { it.index }
            .map { chapter ->
                BookChapter(
                    url = chapter.url,
                    title = chapter.title,
                    isVolume = chapter.isVolume,
                    baseUrl = chapter.baseUrl,
                    bookUrl = targetBookUrl,
                    index = chapter.index,
                    isVip = chapter.isVip,
                    isPay = chapter.isPay,
                    resourceUrl = chapter.resourceUrl,
                    tag = chapter.tag,
                    wordCount = chapter.wordCount,
                    start = chapter.start,
                    end = chapter.end,
                    startFragmentId = chapter.startFragmentId,
                    endFragmentId = chapter.endFragmentId,
                    variable = chapter.variable,
                    imgUrl = chapter.imgUrl
                )
            }
    }

    fun mergeResourceUrls(
        chapters: List<BookChapter>,
        manifest: CacheBookManifest?
    ): Boolean {
        if (manifest == null) return false
        val byIndex = manifest.chapters.associateBy { it.index }
        var changed = false
        chapters.forEach { chapter ->
            val resourceUrl = byIndex[chapter.index]?.resourceUrl
                ?.takeIf { it.isNotBlank() }
                ?: return@forEach
            if (chapter.resourceUrl.isNullOrBlank()) {
                chapter.resourceUrl = resourceUrl
                changed = true
            }
        }
        return changed
    }
}

/** GSON 反序列化目标（缓存清单 manifest.json）：必须 @Keep —— chapters 为 List<CacheChapterManifest>，
 * 泛型签名被 R8 剥离后元素退化为 LinkedTreeMap（2026-09-22 全量审计命中）
 */
@Keep
data class CacheBookManifest(
    val version: Int = 1,
    val bookUrl: String = "",
    val tocUrl: String = "",
    val origin: String = "",
    val originName: String = "",
    val name: String = "",
    val author: String = "",
    val kind: String? = null,
    val coverUrl: String? = null,
    val intro: String? = null,
    val type: Int = 0,
    val folderName: String = "",
    val latestChapterTitle: String? = null,
    val totalChapterNum: Int = 0,
    val updatedAt: Long = 0L,
    val chapters: List<CacheChapterManifest> = emptyList()
) {
    val cachedChapterCount: Int
        get() = chapters.count { !it.isVolume && it.cached }
}

data class CacheChapterManifest(
    val index: Int = 0,
    val title: String = "",
    val isVolume: Boolean = false,
    val url: String = "",
    val baseUrl: String = "",
    val isVip: Boolean = false,
    val isPay: Boolean = false,
    val resourceUrl: String? = null,
    val tag: String? = null,
    val wordCount: String? = null,
    val start: Long? = null,
    val end: Long? = null,
    val startFragmentId: String? = null,
    val endFragmentId: String? = null,
    val variable: String? = null,
    val imgUrl: String? = null,
    val cached: Boolean = false,
    /** T1-42 内容指纹（旧清单无该字段 ⇒ null = 无指纹，迁移时保持既有行为）。 */
    val contentMd5: String? = null
)

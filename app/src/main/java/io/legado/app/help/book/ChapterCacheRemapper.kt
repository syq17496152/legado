package io.legado.app.help.book

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.utils.createFileIfNotExist

/**
 * T1-42：目录刷新后的章节缓存迁移（从 `BookHelp` 拆出，控制单文件行数）。
 *
 * 匹配链：URL 精确 → 标题唯一兜底 → **内容指纹闸门**（清单记录 `contentMd5` 与源文件实际 MD5
 * 必须一致，否则宁可不迁）。`url + 标题同时变化` 的场景需稳定内容身份（E-01 / R-04），
 * 在拿到新章节内容前无法安全判定，本期不处理（见 tasks.md 残留）。
 */
internal object ChapterCacheRemapper {

    fun remap(book: Book, oldChapters: List<BookChapter>, newChapters: List<BookChapter>) {
        if (book.isLocal || oldChapters.isEmpty() || newChapters.isEmpty()) return
        // 旧清单缺 contentMd5 ⇒ 为空表 ⇒ 保持既有 url/标题匹配行为
        val manifestMd5ByIndex = CacheManifestHelper.read(book)
            ?.chapters
            ?.mapNotNull { entry -> entry.contentMd5?.let { entry.index to it } }
            ?.toMap()
            .orEmpty()
        val oldByUrl = oldChapters
            .filter { !it.isVolume && it.url.isNotBlank() }
            .associateBy { it.url }
        val oldByTitle = oldChapters
            .groupBy { it.title.trim() }
            .mapValues { (_, value) -> value.singleOrNull() }
        newChapters.forEach { newChapter ->
            val oldChapter = oldByUrl[newChapter.url]
                ?: oldByTitle[newChapter.title.trim()]
                ?: return@forEach
            val recordedMd5 = manifestMd5ByIndex[oldChapter.index]
            migrate(book, oldChapter, newChapter, "nb", recordedMd5)
            migrate(book, oldChapter, newChapter, "nr", null)
        }
    }

    private fun migrate(
        book: Book,
        oldChapter: BookChapter,
        newChapter: BookChapter,
        suffix: String,
        recordedMd5: String?
    ) {
        if (oldChapter.getFileName(suffix) == newChapter.getFileName(suffix)) return
        val target = BookHelp.getChapterCacheFile(book, newChapter, suffix)
        if (target.exists()) return
        val source = BookHelp.getChapterCacheFile(book, oldChapter, suffix)
        if (!source.exists()) return
        // 指纹不一致说明源文件已被改坏/替换 ⇒ 宁可不迁（重下更安全）
        if (suffix == "nb" &&
            !ContentCacheIdentity.shouldMigrate(recordedMd5, ContentCacheIdentity.md5Of(source))
        ) {
            AppLog.put("跳过章节缓存迁移：内容指纹不一致（${book.name}/${oldChapter.title}）")
            return
        }
        target.createFileIfNotExist()
        kotlin.runCatching {
            source.copyTo(target, overwrite = true)
            if (source.absolutePath != target.absolutePath) {
                source.delete()
            }
        }
    }
}

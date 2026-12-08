package io.legado.app.model.localBook

import io.legado.app.utils.compress.SafeZipExtractor
import io.legado.app.utils.compress.SafeZipLimits
import java.io.File

/**
 * N-01：CBZ/ZIP 本地漫画页解析。
 *
 * 职责边界（与设计 AD-01 一致）：
 * - **安全解压复用 [SafeZipExtractor]**：zip-slip / 条目数 / 单页 / 总大小 / 压缩比 / 重名校验全部复用，
 *   本类只负责「图片条目过滤 + 自然排序 + 落盘目录」，禁止重写校验逻辑；
 * - 输出按文件名**自然排序**的图片文件列表，供上层装配为本地漫画章节（整本一章）。
 *
 * 说明：加密 ZIP 会被 [SafeZipExtractor] 底层 `java.util.zip` 抛异常，本类不静默跳过；
 * 非图片条目由 [SafeZipExtractor] 的 `filter` 回调过滤，不落盘。
 */
object CbzArchive {

    /** 默认安全限额：5000 页 / 单页 30MB / 总计 1GB / 压缩比 200:1。 */
    val DEFAULT_LIMITS = SafeZipLimits(
        maxEntries = 5000,
        maxEntryBytes = 30L * 1024 * 1024,
        maxTotalBytes = 1024L * 1024 * 1024,
        maxCompressionRatio = 200L,
    )

    private val IMAGE_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "avif", "jfif"
    )

    fun isImageEntry(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    /**
     * 解压 [zipFile] 中的图片条目到 [destDir]，返回按文件名自然排序的图片文件列表。
     *
     * @throws java.io.IOException 当命中 zip-slip / 限额 / 重名 / 损坏 / 加密等安全或格式异常
     */
    fun extractImages(
        zipFile: File,
        destDir: File,
        limits: SafeZipLimits = DEFAULT_LIMITS,
    ): List<File> {
        // 同名书重复导入时 destDir 会残留上一版页面；不清理会把旧页混进新正文（页码错乱、磁盘膨胀）。
        // 但不能先删旧页再解压——压缩包损坏/超限时会把用户可用的旧页也弄丢。
        // 因此先解压到同父目录的临时目录，**成功后再整体替换**；失败则保留旧目录原样。
        val targetDir = destDir.absoluteFile
        val tmpDir = File(targetDir.parentFile, ".${targetDir.name}.extract-${System.nanoTime()}")
        try {
            val extracted = SafeZipExtractor.extract(
                zipFile = zipFile,
                destination = tmpDir,
                limits = limits,
                filter = ::isImageEntry,
            )
            val relativePaths = extracted.map { it.relativeTo(tmpDir.canonicalFile).path }
            targetDir.deleteRecursively()
            if (!tmpDir.renameTo(targetDir)) {
                tmpDir.copyRecursively(targetDir, overwrite = true)
                tmpDir.deleteRecursively()
            }
            return relativePaths
                .map { File(targetDir, it) }
                .sortedWith { a, b -> naturalCompare(a.name, b.name) }
        } catch (e: Throwable) {
            tmpDir.deleteRecursively()
            throw e
        }
    }

    /**
     * 由图片页列表生成章节正文（每页一个 `<img>` 本地 URI，供漫画阅读器 `flowImages` 解析）。
     * 使用 `File.toURI()` 生成合规百分号编码的 `file:` URI。
     */
    fun buildImageContent(pages: List<File>): String =
        pages.joinToString("\n") { "<img src=\"${it.toURI()}\">" }

    /**
     * 文件名自然排序比较器：把连续数字按数值比较（`page2 < page10`），其余按忽略大小写的字典序。
     */
    internal fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val numCmp = na.compareTo(nb)
                if (numCmp != 0) return numCmp
            } else {
                if (ca != cb) return ca.lowercaseChar().compareTo(cb.lowercaseChar())
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

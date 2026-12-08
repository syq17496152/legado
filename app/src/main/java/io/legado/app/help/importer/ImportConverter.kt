package io.legado.app.help.importer

import android.net.Uri
import androidx.core.net.toUri
import io.legado.app.help.md.MdDocumentBuilder
import io.legado.app.help.md.MdFrontmatter
import io.legado.app.help.md.MdRelativeImageInliner
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.readBytesLimited
import me.ag2s.epublib.domain.Author
import me.ag2s.epublib.domain.EpubBook
import me.ag2s.epublib.domain.Metadata
import org.jsoup.Jsoup
import splitties.init.appCtx
import java.io.File

/**
 * 本地书导入转换网关（R-MOZ-03 P1：HTML/HTM/Markdown → 最小 EPUB）。
 *
 * 设计：M 已有完整「EPUB 解析 + 导入落库」链路（`LocalBook.importFile` 五路分派），
 * 所以本网关**不新建导入管线**，只把「非原生格式」翻译成 EPUB，再交回原链路：
 *
 * ```
 * importFile(uri)
 *   └─ ImportConverter.maybeConvert(uri)   // 非 html/htm/md 原样返回
 *        ├─ fromHtml / fromMarkdown → UnifiedDocument
 *        └─ writeEpub → cacheDir/import_convert/<md5>.epub
 *   └─ 后续逻辑与原生 epub 完全一致
 * ```
 *
 * 已知上限（诚实披露）：
 * 1. Markdown 按 `#`~`###` 分章，章节正文交给 [MdDocumentBuilder]（与阅读期同源）；
 *    YAML frontmatter 整块豁免（W2-3.5），base64 图与同目录相对图随正文内联；
 *    SAF 单文件授权下读不到同目录图片 ⇒ 保留原引用（不新增裂图）；
 * 2. HTML 分章仅按 `h1/h2/h3`，无标题时降级为整篇一章并置 `degraded=true`；
 * 3. 转换产物放 `cacheDir`，由系统缓存策略回收（不在书架目录留垃圾）。
 * 升级路径：P2 接入 MOBI/KF8（`MobiBook` 已提供 NCX/封面/资源）。
 */
object ImportConverter {

    private val CONVERTIBLE = setOf("html", "htm", "md", "markdown")
    private val HEADING = Regex("^(#{1,3})\\s+(.+)$")

    /**
     * 单文件读取上限（16MB）。
     *
     * 转换链路是「整文件读入 String → Jsoup/Markdown DOM」：读入即数倍内存放大，
     * 不做上限时一个超大 html/md 可在低端机直接把导入进程打爆（OOM 而非可读错误）。
     * 16MB 已远超正常单篇文章/小说文本；超限给出可操作报错，提示拆分或改格式导入。
     */
    internal const val MAX_CONVERT_BYTES = 16L * 1024 * 1024

    /** 仅这三类需要转换；epub/txt/umd/pdf/mobi 走原生链路。 */
    fun needsConvert(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in CONVERTIBLE

    /**
     * 必要时转换并返回可用 uri。
     *
     * 🔴 可转换格式**失败必须显式抛出**，不回退原 uri：原文件不是原生格式，回退只会让上层
     * 抛 `Unexpected empty File`（真机实测 SAF 的 html 报告 size=0），把真实原因藏掉。
     * 非可转换格式仍原样返回，走既有原生链路。
     */
    fun maybeConvert(uri: Uri): Uri {
        val fileName = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        if (!needsConvert(fileName)) return uri
        return convert(uri, fileName)
    }

    private fun convert(uri: Uri, fileName: String): Uri {
        val raw = appCtx.contentResolver.openInputStream(uri)?.use {
            // 边读边限流：超限立即中止，不把整文件读进内存（见 MAX_CONVERT_BYTES 说明）
            val bytes = runCatching { it.readBytesLimited(MAX_CONVERT_BYTES) }.getOrElse {
                throw IllegalStateException(
                    "文件过大（上限 ${MAX_CONVERT_BYTES / 1024 / 1024}MB），请拆分后再导入：$fileName",
                    it
                )
            }
            bytes.toString(Charsets.UTF_8)
        } ?: throw IllegalStateException("无法读取待转换文件：$fileName")
        require(raw.isNotBlank()) { "待转换文件内容为空：$fileName" }
        val fallbackTitle = fileName.substringBeforeLast('.').ifBlank { "未命名" }
        val document = if (isMarkdownName(fileName)) {
            fromMarkdown(raw, fallbackTitle, MdRelativeImageInliner.forUri(uri))
        } else {
            fromHtml(raw, fallbackTitle)
        }
        require(document.chapters.isNotEmpty()) { "转换结果为空（无可导入内容）" }
        val targetDir = File(appCtx.cacheDir, "import_convert").apply { mkdirs() }
        val target = File(targetDir, MD5Utils.md5Encode16(uri.toString()) + ".epub")
        writeEpub(document, target)
        return target.toUri()
    }

    /** HTML → 按 `h1/h2/h3` 分章；无标题则整篇一章（degraded）。纯函数，便于单测。 */
    internal fun fromHtml(raw: String, fallbackTitle: String): UnifiedDocument {
        val parsed = Jsoup.parse(raw)
        val title = parsed.title().ifBlank { fallbackTitle }
        val chapters = mutableListOf<UnifiedChapter>()
        var currentTitle = title
        val buffer = StringBuilder()
        var sawHeading = false

        fun flush() {
            if (buffer.isBlank()) return
            chapters.add(UnifiedChapter(currentTitle, HtmlSanitizer.sanitize(buffer.toString())))
            buffer.clear()
        }

        parsed.body().children().forEach { element ->
            if (element.tagName() in setOf("h1", "h2", "h3")) {
                flush()
                sawHeading = true
                currentTitle = element.text().trim().ifBlank { currentTitle }
            } else {
                buffer.append(element.outerHtml())
            }
        }
        flush()
        if (chapters.isEmpty()) {
            val html = HtmlSanitizer.sanitize(parsed.body().html())
            return UnifiedDocument(
                title = title,
                chapters = listOf(UnifiedChapter(title, html)),
                degraded = true,
            )
        }
        if (!sawHeading) {
            // 无标题结构：合并为整篇一章并标记降级（不得静默切成多段假章节）
            val merged = chapters.joinToString("") { it.html }
            return UnifiedDocument(
                title = title,
                chapters = listOf(UnifiedChapter(title, merged)),
                degraded = true,
            )
        }
        return UnifiedDocument(title = title, chapters = chapters)
    }

    /**
     * Markdown → 按 `#`~`###` 分章；章节正文交给 [MdDocumentBuilder]（与阅读期同源）。
     * 无标题时整篇一章并标 `degraded`。
     *
     * W2-3.5 补差：
     * - **frontmatter 豁免**：文首 YAML 元数据块整块剔除（既不作标题也不进正文）；
     * - **图片**：同目录相对图由 [imageResolver] 内联成 `data:` URI；base64 图原样保留
     *   （消毒阶段以 `allowDataImages=true` 放行）。
     */
    internal fun fromMarkdown(
        raw: String,
        fallbackTitle: String,
        imageResolver: MdDocumentBuilder.ImageDestinationResolver? = null
    ): UnifiedDocument {
        // 2026-12-03：入口剥离 UTF-8 BOM（Windows 记事本「UTF-8 带 BOM」常见）。
        // 保留 BOM 会让首行 trim 后仍是 "\uFEFF---"，frontmatter 判定失败、首个 ATX 标题匹配失败
        // ⇒ 元数据混入正文且首章结构丢失；与 MdFile 阅读链路的文本读取口径保持一致。
        val text = raw.removePrefix("\uFEFF")
        val body = text.substring(MdFrontmatter.endOffset(text))
        val chapters = mutableListOf<UnifiedChapter>()
        var currentTitle = ""
        val buffer = StringBuilder()
        var sawHeading = false

        fun flush() {
            if (buffer.isBlank()) return
            chapters.add(
                UnifiedChapter(
                    currentTitle.ifBlank { fallbackTitle },
                    renderMarkdown(buffer.toString(), imageResolver),
                )
            )
            buffer.clear()
        }

        body.lines().forEach { line ->
            val heading = HEADING.matchEntire(line.trim())
            if (heading != null) {
                flush()
                sawHeading = true
                currentTitle = heading.groupValues[2].trim()
            } else {
                buffer.append(line).append('\n')
            }
        }
        flush()
        if (chapters.isEmpty()) {
            val html = renderMarkdown(body, imageResolver)
            return UnifiedDocument(
                title = fallbackTitle,
                chapters = listOf(UnifiedChapter(fallbackTitle, html)),
                degraded = true,
            )
        }
        return UnifiedDocument(
            title = chapters.first().title.ifBlank { fallbackTitle },
            chapters = chapters,
            degraded = !sawHeading,
        )
    }

    private fun isMarkdownName(fileName: String): Boolean =
        fileName.substringAfterLast('.').lowercase() in setOf("md", "markdown")

    /**
     * 章节 markdown → 归一化 HTML 片段。
     *
     * 与 md 阅读链路同源（表格/删除线/图片/裸链接一致）；raw HTML 先放行再由
     * [HtmlSanitizer] 清理（保留 `<br>` 等旧行为，同时清掉脚本/事件属性）。
     * 构建器抛异常（如单章超限）⇒ 回退旧的纯文本转义，不让整本书导入失败。
     */
    private fun renderMarkdown(
        markdown: String,
        imageResolver: MdDocumentBuilder.ImageDestinationResolver?
    ): String {
        if (markdown.isBlank()) return ""
        val built = runCatching {
            MdDocumentBuilder.build(
                markdown,
                MdDocumentBuilder.Options(allowRawHtml = true),
                imageResolver
            )
        }.getOrNull()
        return if (built != null) {
            HtmlSanitizer.sanitize(built.html, allowDataImages = true)
        } else {
            HtmlSanitizer.sanitize(markdown)
        }
    }

    /** 写出最小可读 EPUB（复用 `me.ag2s.epublib`，与 `ExportBookService` 同一套 API）。 */
    internal fun writeEpub(document: UnifiedDocument, target: File) {
        val epubBook = EpubBook()
        epubBook.version = "2.0"
        epubBook.metadata = Metadata().apply {
            titles.add(document.title)
            if (document.author.isNotBlank()) authors.add(Author(document.author))
            language = document.language
            publishers.add("Legado")
        }
        document.chapters.forEachIndexed { index, chapter ->
            val body = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
                append("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><meta charset=\"utf-8\"/>")
                append("<title>").append(HtmlSanitizer.escape(chapter.title)).append("</title></head><body>")
                append("<h1>").append(HtmlSanitizer.escape(chapter.title)).append("</h1>")
                append(chapter.html)
                append("</body></html>")
            }
            epubBook.addSection(
                chapter.title,
                me.ag2s.epublib.domain.Resource(body.toByteArray(Charsets.UTF_8), "chapter${index + 1}.xhtml")
            )
        }
        target.outputStream().buffered().use { output ->
            me.ag2s.epublib.epub.EpubWriter().write(epubBook, output)
        }
    }
}

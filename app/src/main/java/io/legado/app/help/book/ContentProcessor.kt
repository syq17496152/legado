package io.legado.app.help.book

import android.os.Build
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppPattern.spaceRegex
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.exception.RegexTimeoutException
import io.legado.app.help.ai.ChapterProofreadService
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.utils.ChineseUtils
import io.legado.app.utils.escapeRegex
import io.legado.app.utils.replace
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.runBlocking
import splitties.init.appCtx
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.regex.Pattern

/**
 * ContentProcessor 实例缓存键（纯函数，可 JVM 单测）。
 *
 * 含 `bookUrl` 才能隔离「同名同 origin」的不同书；`\u0000` 分隔避免 name/origin 边界碰撞
 * （如 ("ab","c") 与 ("a","bc")）。
 */
internal fun contentProcessorCacheKey(
    bookName: String,
    bookOrigin: String,
    bookUrl: String
): String = buildString {
    append(bookName).append('\u0000')
    append(bookOrigin).append('\u0000')
    append(bookUrl)
}

class ContentProcessor private constructor(
    private val bookName: String,
    private val bookOrigin: String,
    private val bookUrl: String
) {

    companion object {
        /**
         * 全局单例注册表（**必须并发安全**）：`ReadBook` 的正文处理在 IO 协程执行，
         * 而编辑替换规则/清缓存来自 UI 线程 ⇒ 普通 HashMap 并发 get/put/forEach 会丢条目或 CME。
         */
        private val processors =
            java.util.concurrent.ConcurrentHashMap<String, WeakReference<ContentProcessor>>()
        private val isAndroid8 = Build.VERSION.SDK_INT in 26..27
        private val createLock = Any()

        fun get(book: Book) = get(book.name, book.origin, book.bookUrl)

        fun get(bookName: String, bookOrigin: String, bookUrl: String): ContentProcessor {
            return synchronized(createLock) {
                // 键必须含 bookUrl：本地书 origin 恒为 loc_book，同名不同书仅靠 name+origin 会共用实例，
                // 造成标题去重缓存/替换规则互相污染；分隔符避免 name/origin 边界误碰撞。
                val key = contentProcessorCacheKey(bookName, bookOrigin, bookUrl)
                processors[key]?.get()?.let { return it }
                ContentProcessor(bookName, bookOrigin, bookUrl).also {
                    processors[key] = WeakReference(it)
                }
            }
        }

        fun upReplaceRules() {
            processors.forEach {
                it.value.get()?.upReplaceRules()
            }
        }

    }

    private val titleReplaceRules = CopyOnWriteArrayList<ReplaceRule>()
    private val contentReplaceRules = CopyOnWriteArrayList<ReplaceRule>()
    /** 已去重标题的章节文件名集合：IO 线程 `getContent` 读、UI 线程刷新写 ⇒ 必须并发安全。 */
    val removeSameTitleCache: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        upReplaceRules()
        upRemoveSameTitle()
    }

    fun upReplaceRules() {
        titleReplaceRules.run {
            clear()
            addAll(runBlocking(IO) { appDb.replaceRuleDao.findEnabledByTitleScope(bookName, bookOrigin) })
        }
        contentReplaceRules.run {
            clear()
            addAll(runBlocking(IO) { appDb.replaceRuleDao.findEnabledByContentScope(bookName, bookOrigin) })
        }
    }

    private fun upRemoveSameTitle() {
        // 按唯一主键 bookUrl 取书：同名同 origin（尤其本地书恒为 loc_book）时按 name+origin 可能取到另一本，
        // 会把别人的章节文件名灌进去重缓存。
        val book = runBlocking(IO) { appDb.bookDao.getBook(bookUrl) } ?: return
        removeSameTitleCache.clear()
        val files = BookHelp.getChapterFiles(book).filter {
            it.endsWith("nr")
        }
        removeSameTitleCache.addAll(files)
    }

    fun getTitleReplaceRules(): List<ReplaceRule> {
        return titleReplaceRules
    }

    @Suppress("MemberVisibilityCanBePrivate")
    fun getContentReplaceRules(): List<ReplaceRule> {
        return contentReplaceRules
    }

    fun getContent(
        book: Book,
        chapter: BookChapter,
        content: String,
        includeTitle: Boolean = true,
        useReplace: Boolean = true,
        chineseConvert: Boolean = true,
        reSegment: Boolean = true
    ): BookContent {
        AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "开始正文处理 bookNameLen=${book.name.length} chapterIndex=${chapter.index} contentLen=${content.length} includeTitle=$includeTitle useReplace=$useReplace chineseConvert=$chineseConvert reSegment=$reSegment", level = AppLog.Level.INFO)
        var mContent = content
        var sameTitleRemoved = false
        /** W3-4.2：标题前缀被剥离的字符数（供历史书签换算；本切片只记录）。 */
        var titleRemovedChars = 0
        var effectiveReplaceRules: ArrayList<ReplaceRule>? = null
        /** W3-4.2：替换规则生效前的正文（构建坐标映射用；未走替换时为 null）。 */
        var contentBeforeReplace: String? = null
        val replaceBook by lazy { book.toReplaceBook() }
        if (content != "null") {
            // W4-5.6（R-NS-05）：校对正式层叠加。作用于**原始缓存正文**（后续清洗/替换/分段都基于它），
            // 因此 chapterHash 与下游坐标映射天然一致；开关默认关、无记录/坏 diff 一律回退原文。
            if (AppConfig.proofreadOverlay) {
                val overlaid = ChapterProofreadService.applyIfPresent(mContent)
                if (overlaid !== mContent) {
                    mContent = overlaid
                }
            }
            //去除重复标题
            val fileName = chapter.getFileName("nr")
            if (!removeSameTitleCache.contains(fileName)) try {
                val name = Pattern.quote(book.name)
                var title = chapter.title.escapeRegex().replace(spaceRegex, "\\\\s*")
                var matcher = Pattern.compile("^(\\s|\\p{P}|${name})*${title}(\\s)*")
                    .matcher(mContent)
                if (matcher.find()) {
                    mContent = mContent.substring(matcher.end())
                    sameTitleRemoved = true
                    titleRemovedChars = matcher.end()
                } else if (useReplace && book.getUseReplaceRule()) {
                    title = Pattern.quote(
                        chapter.getDisplayTitle(
                            titleReplaceRules,
                            chineseConvert = false,
                            replaceBook = replaceBook
                        )
                    )
                    matcher = Pattern.compile("^(\\s|\\p{P}|${name})*${title}(\\s)*")
                        .matcher(mContent)
                    if (matcher.find()) {
                        mContent = mContent.substring(matcher.end())
                        sameTitleRemoved = true
                        titleRemovedChars = matcher.end()
                    }
                }
            } catch (e: Exception) {
                AppLog.put("去除重复标题出错\n${e.localizedMessage}", e)
            }
            // NF-04：清洗正文中的页码/翻页提示噪音行（行锚定，只删独占整行的噪音；开关默认开）
            if (AppConfig.cleanPageNoise) {
                val noise = PageNoiseCleaner.clean(mContent)
                if (noise.removedLines > 0) {
                    mContent = noise.content
                    AppLog.putEvent(
                        "content",
                        "page_noise_clean",
                        extras = mapOf("removed" to noise.removedLines)
                    )
                }
            }
            // NF-08：语义段落接回（必须在 NF-04 之后：页码行已先移除，接回后行边界才是最终态）
            if (AppConfig.semanticParagraphMerge) {
                val merged = SemanticParagraphMerger.merge(mContent)
                if (merged.seams.isNotEmpty()) {
                    mContent = merged.content
                    AppLog.putEvent(
                        "content",
                        "paragraph_merge",
                        extras = mapOf("seams" to merged.seams.size)
                    )
                }
            }
            if (reSegment && book.getReSegment()) {
                //重新分段
                mContent = ContentHelp.reSegment(mContent, chapter.title)
            }
            if (chineseConvert) {
                //简繁转换
                try {
                    when (AppConfig.chineseConverterType) {
                        1 -> mContent = ChineseUtils.t2s(mContent)
                        2 -> mContent = ChineseUtils.s2t(mContent)
                    }
                } catch (_: Exception) {
                    appCtx.toastOnUi("简繁转换出错")
                }
            }
            val useHtmlMap = mutableMapOf<String, String>()
            if (AppConfig.adaptSpecialStyle) { //html处理
                mContent = AppPattern.useHtmlRegex.replace(mContent) { matchResult ->
                    val placeholder = "${SpecialContentProtector.USEHTML_MARKER_PREFIX}${useHtmlMap.size}\uE001"
                    useHtmlMap[placeholder] = "\n${matchResult.value.replace("\n","")}\n"
                    placeholder
                }
            }
            if (useReplace && book.getUseReplaceRule()) {
                // W3-4.2：记录替换前正文（用于构建 source↔rendered 坐标映射）
                contentBeforeReplace = mContent
                //替换
                val protectedContent = SpecialContentProtector.protect(mContent)
                mContent = protectedContent.content
                if (protectedContent.useHtmlCount + protectedContent.imgCount + protectedContent.newPageCount > 0) {
                    AppLog.putDebugWithTag(
                        AppLog.TAG_SPECIAL_CONTENT,
                        "protect useHtml=${protectedContent.useHtmlCount} img=${protectedContent.imgCount} newpage=${protectedContent.newPageCount}",
                        level = AppLog.Level.INFO
                    )
                }
                effectiveReplaceRules = arrayListOf()
                mContent = mContent.lines().joinToString("\n") { it.trim() }
                getContentReplaceRules().forEach { item ->
                    if (item.pattern.isEmpty()) {
                        return@forEach
                    }
                    try {
                        val tmp = if (item.isRegex) {
                            mContent.replace(
                                item.name,
                                item.regex,
                                item.replacement,
                                item.getValidTimeoutMillisecond(),
                                chapter,
                                replaceBook
                            )
                        } else {
                            mContent.replace(item.pattern, item.replacement)
                        }
                        if (mContent != tmp) {
                            effectiveReplaceRules.add(item)
                            mContent = tmp
                        }
                    } catch (e: RegexTimeoutException) {
                        // 超时规则自动停用，但**正文必须保留替换前内容**：原实现把「规则名 + 完整堆栈」
                        // 写进 mContent ⇒ 这一章会以异常文本被缓存/导出/朗读/搜索（用户看到整页报错）。
                        item.isEnabled = false
                        runBlocking(IO) { appDb.replaceRuleDao.update(item) }
                        AppLog.put("替换净化: 规则 ${item.name} 正则超时，已自动停用并保留原文", e)
                    } catch (e: CancellationException) {
                        // 取消信号必须原样重抛（铁律：取消不得被吞，否则父协程感知不到取消、内容处理被误判为"已完成"）
                        throw e
                    } catch (e: Exception) {
                        AppLog.put("替换净化: 规则 ${item.name}替换出错.\n${mContent}", e)
                        appCtx.toastOnUi("替换净化: 规则 ${item.name}替换出错")
                    }
                }
                mContent = try {
                    val restored = protectedContent.restore(mContent)
                    val residual = SpecialContentProtector.residualCount(restored)
                    if (residual > 0) {
                        AppLog.putDebugWithTag(
                            AppLog.TAG_SPECIAL_CONTENT,
                            "restore FAIL residual=$residual",
                            level = AppLog.Level.ERROR
                        )
                    } else if (protectedContent.useHtmlCount + protectedContent.imgCount + protectedContent.newPageCount > 0) {
                        AppLog.putDebugWithTag(
                            AppLog.TAG_SPECIAL_CONTENT,
                            "restore ok",
                            level = AppLog.Level.INFO
                        )
                    }
                    restored
                } catch (e: Exception) {
                    AppLog.putDebugWithTag(AppLog.TAG_SPECIAL_CONTENT, "restore 异常", e)
                    mContent
                }
            }
            useHtmlMap.forEach { (placeholder, originalContent) ->
                mContent = mContent.replace(placeholder, originalContent)
            }
        }
        if (includeTitle) {
            //重新添加标题
            mContent = chapter.getDisplayTitle(
                getTitleReplaceRules(),
                useReplace = useReplace && book.getUseReplaceRule(),
                replaceBook = replaceBook
            ) + "\n" + mContent
        }
        if (isAndroid8) {
            mContent = mContent.replace('\u00A0', ' ')
        }
        val contents = arrayListOf<String>()
        mContent.split("\n").forEach { str ->
            val paragraph = str.trim {
                it.code <= 0x20 || it == '　'
            }
            if (paragraph.isNotEmpty()) {
                if (contents.isEmpty() && includeTitle) {
                    contents.add(paragraph)
                } else {
                    contents.add("${ReadBookConfig.paragraphIndent}$paragraph")
                }
            }
        }
        val offsetIndex = buildOffsetIndex(
            contentBeforeReplace = contentBeforeReplace,
            rendered = contents,
            includeTitle = includeTitle,
            replaceActive = useReplace && book.getUseReplaceRule(),
            hitRuleCount = effectiveReplaceRules?.size ?: 0
        )
        val result = BookContent(
            sameTitleRemoved = sameTitleRemoved,
            textList = contents,
            effectiveReplaceRules = effectiveReplaceRules,
            offsetIndex = offsetIndex,
            titleRemovedChars = titleRemovedChars
        )
        AppLog.putDebugWithTag(AppLog.TAG_CONTENT, "正文处理完成 bookNameLen=${book.name.length} chapterIndex=${chapter.index} 段落数=${contents.size} sameTitleRemoved=$sameTitleRemoved replaceRules=${effectiveReplaceRules?.size ?: 0}", level = AppLog.Level.INFO)
        return result
    }

    /**
     * W3-4.2：构建 source（替换前）↔ rendered（替换后）坐标映射。
     *
     * 不构建的情况（保持零开销/不产生错误映射）：
     * - 替换未开启或本次没有规则真正命中；
     * - `includeTitle=true`：首段是补回的标题，与替换前段落列表错位一位 ⇒ 宁可不建；
     * - 替换前后规范化段落为空。
     */
    private fun buildOffsetIndex(
        contentBeforeReplace: String?,
        rendered: List<String>,
        includeTitle: Boolean,
        replaceActive: Boolean,
        hitRuleCount: Int
    ): ChapterOffsetIndex? {
        if (!replaceActive || includeTitle || hitRuleCount == 0) return null
        val before = contentBeforeReplace ?: return null
        val sourceParagraphs = splitNormalized(before)
        if (sourceParagraphs.isEmpty()) return null
        val index = ChapterOffsetIndex.build(sourceParagraphs, rendered)
        if (index != null) {
            AppLog.putDebugWithTag(
                AppLog.TAG_CONTENT,
                "坐标映射就绪 paragraphs=${rendered.size}/${sourceParagraphs.size}" +
                    " changed=${index.changedSegments.size} cross=${index.crossParagraph}" +
                    " renderedLen=${index.renderedLength} sourceLen=${index.sourceLength}",
                level = AppLog.Level.INFO
            )
        }
        return index
    }

    /** 与最终分段同口径：按 `\n` 切分、去首尾空白（含全角空格）、丢弃空段。 */
    private fun splitNormalized(text: String): List<String> =
        text.split("\n")
            .map { it.trim { c -> c.code <= 0x20 || c == '　' } }
            .filter { it.isNotEmpty() }

}

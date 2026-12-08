package io.legado.app.data.entities

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.constant.PageAnim
import io.legado.app.data.appDb
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.getFolderNameNoCache
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isImage
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.runBlocking
import kotlinx.parcelize.IgnoredOnParcel
import kotlinx.parcelize.Parcelize
import java.nio.charset.Charset
import java.time.LocalDate
import kotlin.math.max

@Parcelize
@TypeConverters(Book.Converters::class)
@Entity(
    tableName = "books",
    indices = [Index(value = ["name", "author"], unique = true)]
)
data class Book(
    // 详情页Url(本地书源存储完整文件路径)
    @PrimaryKey
    @ColumnInfo(defaultValue = "")
    override var bookUrl: String = "",
    // 目录页Url (toc=table of Contents)
    @ColumnInfo(defaultValue = "")
    var tocUrl: String = "",
    // 书源URL(默认BookType.local)
    @ColumnInfo(defaultValue = BookType.localTag)
    var origin: String = BookType.localTag,
    //书源名称 or 本地书籍文件名
    @ColumnInfo(defaultValue = "")
    var originName: String = "",
    // 书籍名称(书源获取)
    @ColumnInfo(defaultValue = "")
    override var name: String = "",
    // 作者名称(书源获取)
    @ColumnInfo(defaultValue = "")
    override var author: String = "",
    // 分类信息(书源获取)
    override var kind: String? = null,
    // 分类信息(用户修改)
    var customTag: String? = null,
    // 封面Url(书源获取)
    var coverUrl: String? = null,
    // 封面Url(用户修改)
    var customCoverUrl: String? = null,
    // 简介内容(书源获取)
    var intro: String? = null,
    // 简介内容(用户修改)
    var customIntro: String? = null,
    // 自定义字符集名称(仅适用于本地书籍)
    var charset: String? = null,
    // 类型,详见BookType
    @ColumnInfo(defaultValue = "0")
    var type: Int = BookType.text,
    // 自定义分组索引号
    @ColumnInfo(defaultValue = "0")
    var group: Long = 0,
    // 最新章节标题
    var latestChapterTitle: String? = null,
    // 最新章节标题更新时间
    @ColumnInfo(defaultValue = "0")
    var latestChapterTime: Long = System.currentTimeMillis(),
    // 最近一次更新书籍信息的时间
    @ColumnInfo(defaultValue = "0")
    var lastCheckTime: Long = System.currentTimeMillis(),
    // 最近一次发现新章节的数量
    @ColumnInfo(defaultValue = "0")
    var lastCheckCount: Int = 0,
    // 书籍目录总数
    @ColumnInfo(defaultValue = "0")
    var totalChapterNum: Int = 0,
    // 当前章节名称
    var durChapterTitle: String? = null,
    // 当前章节索引
    @ColumnInfo(defaultValue = "0")
    var durChapterIndex: Int = 0,
    @ColumnInfo(defaultValue = "0")
    /**  当前卷索引  **/
    var durVolumeIndex: Int = 0,
    @ColumnInfo(defaultValue = "0")
    /**  相对于卷的索引  **/
    var chapterInVolumeIndex: Int = 0,
    // 当前阅读的进度(首行字符的索引位置)
    @ColumnInfo(defaultValue = "0")
    var durChapterPos: Int = 0,
    // 最近一次阅读书籍的时间(打开正文的时间)
    @ColumnInfo(defaultValue = "0")
    var durChapterTime: Long = System.currentTimeMillis(),
    // W3 / REQ-16（AD-07）：**朗读专用段落锚点** —— 当前朗读段落的起点（章内字符索引）。
    // 为什么另立字段：`durChapterPos` 是**多义共享字段**（文字=首行字符索引；漫画=图片序号，
    // 见 ReadManga.kt），朗读若复用会与二者互相覆盖；故朗读进度单独存锚点。
    @ColumnInfo(defaultValue = "0")
    var voiceParagraphAnchor: Int = 0,
    // 锚点归属的章节索引（-1 = 无锚点）；与锚点**成对校验**，防切章后误用旧锚点跳错位置
    @ColumnInfo(defaultValue = "-1")
    var voiceParagraphAnchorChapter: Int = -1,
    //字数
    override var wordCount: String? = null,
    // 刷新书架时更新书籍信息
    @ColumnInfo(defaultValue = "1")
    var canUpdate: Boolean = true,
    // W4-5.2（R-NS-22）：整本缓存标记 —— true ⇒ 图片/音视频的磁盘预算淘汰对该书整体豁免
    @ColumnInfo(defaultValue = "0")
    var cachePinned: Boolean = false,
    // 手动排序
    @ColumnInfo(defaultValue = "0")
    var order: Int = 0,
    //书源排序
    @ColumnInfo(defaultValue = "0")
    var originOrder: Int = 0,
    // 自定义书籍变量信息(用于书源规则检索书籍信息)
    override var variable: String? = null,
    //阅读设置
    var readConfig: ReadConfig? = null,
    //同步时间
    @ColumnInfo(defaultValue = "0")
    var syncTime: Long = 0L
) : Parcelable, BaseBook {

    override fun equals(other: Any?): Boolean {
        if (other is Book) {
            return other.bookUrl == bookUrl
        }
        return false
    }

    override fun hashCode(): Int {
        return bookUrl.hashCode()
    }

    @delegate:Transient
    @delegate:Ignore
    @IgnoredOnParcel
    override val variableMap: MutableMap<String, String> by lazy {
        // T1-27：并发安全（脚本/搜索线程可能同时写同一本书的变量）
        java.util.concurrent.ConcurrentHashMap(
            GSON.fromJsonObject<HashMap<String, String>>(variable).getOrNull() ?: hashMapOf()
        )
    }

    @Ignore
    @IgnoredOnParcel
    override var infoHtml: String? = null

    @Ignore
    @IgnoredOnParcel
    override var tocHtml: String? = null

    @Ignore
    @IgnoredOnParcel
    var downloadUrls: List<String>? = null

    @Ignore
    @IgnoredOnParcel
    private var folderName: String? = null

    @get:Ignore
    @IgnoredOnParcel
    val lastChapterIndex get() = totalChapterNum - 1

    fun getRealAuthor() = author.replace(AppPattern.authorRegex, "")

    fun getUnreadChapterNum() = max(simulatedTotalChapterNum() - durChapterIndex - 1, 0)

    fun getDisplayCover() = if (customCoverUrl.isNullOrEmpty()) coverUrl else customCoverUrl

    fun getDisplayIntro() = if (customIntro.isNullOrEmpty()) intro else customIntro

    //自定义简介有自动更新的需求时，可通过更新intro再调用upCustomIntro()完成
    @Suppress("unused")
    fun upCustomIntro() {
        customIntro = intro
    }

    fun fileCharset(): Charset {
        return charset(charset ?: "UTF-8")
    }

    @IgnoredOnParcel
    val config: ReadConfig
        get() {
            if (readConfig == null) {
                readConfig = ReadConfig()
            }
            return readConfig!!
        }

    fun setReverseToc(reverseToc: Boolean) {
        config.reverseToc = reverseToc
    }

    fun getReverseToc(): Boolean {
        return config.reverseToc
    }

    /** R-07：目录显示反向开关（纯展示，不影响任何 index / 存储顺序）。 */
    fun setTocReverseDisplay(reverseDisplay: Boolean) {
        config.tocReverseDisplay = reverseDisplay
    }

    fun getTocReverseDisplay(): Boolean {
        return config.tocReverseDisplay
    }

    fun setUseReplaceRule(useReplaceRule: Boolean) {
        config.useReplaceRule = useReplaceRule
    }

    fun getUseReplaceRule(): Boolean {
        val useReplaceRule = config.useReplaceRule
        if (useReplaceRule != null) {
            return useReplaceRule
        }
        //图片类书源 epub本地 默认关闭净化
        if (isImage || isEpub) {
            return false
        }
        return AppConfig.replaceEnableDefault
    }

    fun setReSegment(reSegment: Boolean) {
        config.reSegment = reSegment
    }

    fun getReSegment(): Boolean {
        return config.reSegment
    }

    fun setPageAnim(pageAnim: Int?) {
        config.pageAnim = pageAnim
    }

    fun getPageAnim(): Int {
        var pageAnim = config.pageAnim
            ?: if (isImage) PageAnim.scrollPageAnim else ReadBookConfig.pageAnim
        if (pageAnim < 0) {
            pageAnim = ReadBookConfig.pageAnim
        }
        return pageAnim
    }

    fun setImageStyle(imageStyle: String?) {
        config.imageStyle = imageStyle
    }

    fun getImageStyle(): String? {
        return config.imageStyle
    }

    fun setTtsEngine(ttsEngine: String?) {
        config.ttsEngine = ttsEngine
    }

    fun getTtsEngine(): String? {
        return config.ttsEngine
    }

    fun setSplitLongChapter(limitLongContent: Boolean) {
        config.splitLongChapter = limitLongContent
    }

    fun getSplitLongChapter(): Boolean {
        return config.splitLongChapter
    }

    // readSimulating 的 setter 和 getter
    fun setReadSimulating(readSimulating: Boolean) {
        config.readSimulating = readSimulating
    }

    fun getReadSimulating(): Boolean {
        return config.readSimulating
    }

    // startDate 的 setter 和 getter
    fun setStartDate(startDate: LocalDate?) {
        config.startDate = startDate
    }

    fun getStartDate(): LocalDate? {
        if (!config.readSimulating || config.startDate == null) {
            return LocalDate.now()
        }
        return config.startDate
    }

    // startChapter 的 setter 和 getter
    fun setStartChapter(startChapter: Int) {
        config.startChapter = startChapter
    }

    fun getStartChapter(): Int {
        if (config.readSimulating) return config.startChapter ?: 0
        return this.durChapterIndex
    }

    // dailyChapters 的 setter 和 getter
    fun setDailyChapters(dailyChapters: Int) {
        config.dailyChapters = dailyChapters
    }

    fun getDailyChapters(): Int {
        return config.dailyChapters
    }

    // 片头 的 setter 和 getter
    fun setOpenCredits(openCredits: Int) {
        config.openCredits = openCredits
    }

    fun getOpenCredits(): Int {
        return config.openCredits
    }
    // 片尾 的 setter 和 getter
    fun setCloseCredits(closeCredits: Int) {
        config.closeCredits = closeCredits
    }

    fun getCloseCredits(): Int {
        return config.closeCredits
    }

    // 播放模式 的 setter 和 getter
    fun setPlayMode(playMode: Int) {
        config.playMode = playMode
    }

    fun getPlayMode(): Int {
        return config.playMode
    }

    // 播放速度 的 setter 和 getter
    fun setPlaySpeed(playSpeed: Float) {
        config.playSpeed = playSpeed
    }

    fun getPlaySpeed(): Float {
        return config.playSpeed
    }

    fun getDelTag(tag: Long): Boolean {
        return config.delTag and tag == tag
    }

    fun addDelTag(tag: Long) {
        config.delTag = config.delTag or tag
    }

    fun removeDelTag(tag: Long) {
        config.delTag = config.delTag and tag.inv()
    }

    fun getFolderName(): String {
        folderName?.let {
            return it
        }
        //防止书名过长,只取9位
        folderName = getFolderNameNoCache()
        return folderName!!
    }

    fun toSearchBook() = SearchBook(
        name = name,
        author = author,
        kind = kind,
        bookUrl = bookUrl,
        origin = origin,
        originName = originName,
        type = type,
        wordCount = wordCount,
        latestChapterTitle = latestChapterTitle,
        coverUrl = coverUrl,
        intro = intro,
        tocUrl = tocUrl,
        originOrder = originOrder,
        variable = variable
    ).apply {
        this.infoHtml = this@Book.infoHtml
        this.tocHtml = this@Book.tocHtml
    }

    fun toReplaceBook() = ReplaceBook(
        name = name,
        author = author,
        kind = kind,
        bookUrl = bookUrl,
        origin = origin,
        originName = originName,
        type = type,
        wordCount = wordCount,
        latestChapterTitle = latestChapterTitle,
        coverUrl = coverUrl,
        intro = intro,
        tocUrl = tocUrl,
        originOrder = originOrder
    )

    /**
     * 迁移旧的书籍的一些信息到新的书籍中
     */
    fun migrateTo(newBook: Book, toc: List<BookChapter>): Book {
        if (toc.isNotEmpty()) {
            newBook.durChapterIndex = BookHelp
                .getDurChapter(durChapterIndex, durChapterTitle, toc, totalChapterNum)
            newBook.durChapterTitle = toc[newBook.durChapterIndex].getDisplayTitle(
                ContentProcessor.get(newBook).getTitleReplaceRules(),
                getUseReplaceRule(),
                replaceBook = toReplaceBook()
            )
            newBook.durChapterPos = durChapterPos
        }
        newBook.durChapterTime = durChapterTime
        newBook.group = group
        newBook.order = order
        newBook.customCoverUrl = customCoverUrl
        newBook.customIntro = customIntro
        newBook.customTag = customTag
        newBook.canUpdate = canUpdate
        newBook.readConfig = readConfig
        return newBook
    }

    fun createBookMark(): Bookmark {
        return Bookmark(
            bookName = name,
            bookAuthor = author,
        )
    }

    fun save() {
        sanitizeForStorage()
        runBlocking(IO) {
            if (appDb.bookDao.has(bookUrl)) {
                appDb.bookDao.update(this@Book)
            } else {
                appDb.bookDao.insert(this@Book)
            }
        }
    }

    /**
     * 存储前字段长度安全校验（对齐 Archive）
     * - 长文本字段（intro/customIntro/variable）超限截断；带标记（useweb/usehtml/md）的保留标记只截内容
     * - URL 字段（coverUrl/customCoverUrl）超限置空，防止异常封面撑爆数据库
     */
    fun sanitizeForStorage() {
        intro = intro.limitBookTextField()
        customIntro = customIntro.limitBookTextField()
        variable = variable.limitBookTextField()
        coverUrl = coverUrl.limitBookUrlField()
        customCoverUrl = customCoverUrl.limitBookUrlField()
    }

    private fun String?.limitBookTextField(): String? {
        val value = this ?: return null
        if (value.length <= MaxBookTextFieldLength) {
            return value
        }
        return when {
            value.startsWith("<useweb>", ignoreCase = true) -> value.limitTaggedBookText("useweb")
            value.startsWith("<usehtml>", ignoreCase = true) -> value.limitTaggedBookText("usehtml")
            value.startsWith("<md>", ignoreCase = true) -> value.limitTaggedBookText("md")
            else -> value.take(MaxBookTextFieldLength)
        }
    }

    private fun String.limitTaggedBookText(tag: String): String {
        val startTag = "<$tag>"
        val endTag = "</$tag>"
        // 只有「结构完整」（以结束标签收尾）才按标签内截断；
        // 缺结束标签的脏数据若走标签路径，会在截断处**凭空补一个结束标签**，改变存储语义 ⇒ 退回普通截断。
        if (!endsWith(endTag, ignoreCase = true)) {
            return take(MaxBookTextFieldLength)
        }
        val maxContentLength = (MaxBookTextFieldLength - startTag.length - endTag.length)
            .coerceAtLeast(0)
        val content = drop(startTag.length).substringBeforeLast(endTag)
        return startTag + content.take(maxContentLength) + endTag
    }

    private fun String?.limitBookUrlField(): String? {
        val value = this ?: return null
        return if (value.length > MaxBookUrlFieldLength) null else value
    }

    fun delete() {
        if (ReadBook.book?.bookUrl == bookUrl) {
            ReadBook.book = null
        }
        runBlocking(IO) {
            appDb.bookDao.delete(this@Book)
        }
    }

    @Suppress("ConstPropertyName")
    companion object {
        const val hTag = 2L
        const val rubyTag = 4L
        const val imgStyleDefault = "DEFAULT"
        const val imgStyleFull = "FULL"
        const val imgStyleText = "TEXT"
        const val imgStyleSingle = "SINGLE"
        private const val MaxBookTextFieldLength = 262_144
        private const val MaxBookUrlFieldLength = 32_768
    }

    @Parcelize
    data class ReadConfig(
        /** 目录**存储**语义标志（拉取目录时决定表的物理顺序，历史遗留；R-07 起 UI 不再改写它） */
        var reverseToc: Boolean = false,
        /**
         * R-07：目录**显示**反向开关（per-book）。
         *
         * 与 [reverseToc] 严格分离：显示方向只影响目录列表的渲染顺序，
         * 不重排 `BookChapter` 的 index ⇒ 书签 / 进度 / 章节缓存始终按稳定的 index 定位。
         */
        var tocReverseDisplay: Boolean = false,
        var pageAnim: Int? = null,
        var reSegment: Boolean = false,
        var imageStyle: String? = null,
        var useReplaceRule: Boolean? = null,// 正文使用净化替换规则
        var delTag: Long = 0L,//去除标签
        var ttsEngine: String? = null,
        var splitLongChapter: Boolean = true,
        var readSimulating: Boolean = false,
        var startDate: LocalDate? = null,
        var startChapter: Int? = null,     // 用户设置的起始章节
        var dailyChapters: Int = 3,    // 用户设置的每日更新章节数
        var openCredits: Int = 0,       //音频片头
        var closeCredits: Int = 0,       //音频片尾
        var playMode: Int = 0,           //音频播放模式
        var playSpeed: Float = 1.0f,     //音频播放速度
        var mangaHorizontalScroll: Boolean? = null,
        var mangaDisablePageAnim: Boolean? = null,
        var mangaDisableHorizontalPageSnap: Boolean? = null,
        var mangaDisableClickScroll: Boolean? = null,
        var mangaDisableScale: Boolean? = null,
        var mangaAutoPageSpeed: Int? = null,
        var mangaPageAnim: Int? = null
    ) : Parcelable

    class Converters {

        @TypeConverter
        fun readConfigToString(config: ReadConfig?): String = GSON.toJson(config)

        @TypeConverter
        fun stringToReadConfig(json: String?) = GSON.fromJsonObject<ReadConfig>(json).getOrNull()
    }
}
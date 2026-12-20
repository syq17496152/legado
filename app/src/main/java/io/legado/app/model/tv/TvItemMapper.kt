package io.legado.app.model.tv

import java.security.MessageDigest

/** TV 归一化媒体类型（契约见 tv-component-data-contract §1）。 */
enum class TvMediaType {
    IMAGE,
    VIDEO,
    LIVE,
    NEWS,
}

data class TvMediaItem(
    val id: String,
    val title: String,
    val coverUrl: String? = null,
    val subtitle: String? = null,
    val sourceKey: String = "",
    val mediaType: TvMediaType = TvMediaType.VIDEO,
    val detailUrl: String = ""
)

data class TvNewsItem(
    val id: String,
    val title: String,
    val link: String,
    val summary: String? = null,
    val imageUrl: String? = null,
    val pubDate: String? = null,
    val sourceKey: String = "",
    val mediaType: TvMediaType = TvMediaType.NEWS
)

/**
 * 源字段 → TV 模型归一化（REQ-25 / AD-22）。
 *
 * 位于主源码（`model.tv`）以便手机端编排预览与 TV 端共用；纯 Kotlin，无 Android 依赖。
 * TV UI 只接收本模型，禁止直接接触 `ruleXxx` 字段。
 */
object TvItemMapper {

    /** 书源类型（BookSourceType）：1 音频 / 2 图片 / 4 视频。 */
    private const val BOOK_IMAGE = 2
    private const val BOOK_VIDEO = 4

    /** 订阅源类型（RssSourceType）：0 网页(新闻) / 1 图片 / 2 视频(直播)。 */
    private const val RSS_NEWS = 0
    private const val RSS_IMAGE = 1
    private const val RSS_VIDEO = 2

    /** 稳定去重键：去 scheme/www/查询串/尾斜杠后取 SHA-256 前 8 字节（16 hex）。 */
    fun normalizeId(raw: String): String {
        var text = raw.trim()
        text = text.removePrefix("https://").removePrefix("http://")
        text = text.removePrefix("www.")
        text = text.substringBefore('#').substringBefore('?')
        text = text.trimEnd('/')
        if (text.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** 书源条目 → TV 卡片；缺标题或详情链接返回 null（该条丢弃）。 */
    fun fromBook(
        sourceKey: String,
        name: String?,
        coverUrl: String?,
        kind: String?,
        bookUrl: String?,
        sourceType: Int
    ): TvMediaItem? {
        val type = when (sourceType) {
            BOOK_IMAGE -> TvMediaType.IMAGE
            BOOK_VIDEO -> TvMediaType.VIDEO
            else -> return null
        }
        if (name.isNullOrBlank() || bookUrl.isNullOrBlank()) return null
        return TvMediaItem(
            id = normalizeId(bookUrl),
            title = name.trim(),
            coverUrl = coverUrl?.takeIf { it.isNotBlank() },
            subtitle = kind?.takeIf { it.isNotBlank() },
            sourceKey = sourceKey,
            mediaType = type,
            detailUrl = bookUrl.trim()
        )
    }

    /** 订阅源条目 → 新闻/图片卡片；缺标题或链接返回 null。 */
    fun fromRss(
        sourceKey: String,
        title: String?,
        image: String?,
        link: String?,
        pubDate: String?,
        sourceType: Int
    ): TvNewsItem? {
        val mediaType = when (sourceType) {
            RSS_NEWS -> TvMediaType.NEWS
            RSS_IMAGE -> TvMediaType.IMAGE
            RSS_VIDEO -> TvMediaType.VIDEO
            else -> return null
        }
        if (title.isNullOrBlank() || link.isNullOrBlank()) return null
        return TvNewsItem(
            id = normalizeId(link),
            title = title.trim(),
            link = link.trim(),
            summary = null,
            imageUrl = image?.takeIf { it.isNotBlank() },
            pubDate = pubDate?.takeIf { it.isNotBlank() },
            sourceKey = sourceKey,
            mediaType = mediaType
        )
    }

    /** 从章节名解析集数：`第12集/话/期` 或纯数字；失败返回 -1。 */
    fun episodeIndex(name: String?): Int {
        if (name.isNullOrBlank()) return -1
        val match = Regex("第\\s*(\\d+)\\s*[集话期]").find(name)
        if (match != null) return match.groupValues[1].toIntOrNull() ?: -1
        return name.trim().toIntOrNull() ?: -1
    }
}

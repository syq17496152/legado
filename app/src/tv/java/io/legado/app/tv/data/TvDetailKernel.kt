package io.legado.app.tv.data

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.book.isVideo
import io.legado.app.model.tv.TvMediaType
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.kernel.BookKernel

/** 剧集/章节条目（详情页选集网格）。 */
data class TvEpisode(
    val index: Int,
    val name: String,
    val url: String
)

/** 详情页模型（简介/换源/选集）。 */
data class TvBookDetail(
    val bookUrl: String,
    val name: String,
    val author: String?,
    val intro: String?,
    val coverUrl: String?,
    val kind: String?,
    val mediaType: TvMediaType,
    val episodes: List<TvEpisode> = emptyList()
)

/**
 * TV 详情接入（Phase 6.1）。
 *
 * 复用既有引擎链路：`getBookInfoAwait`（详情）→ `BookKernel.saveBook`（入库，播放器依赖已存 Book）
 * → `getChapterListAwait`（选集）。任何一步失败返回 null / 空选集，由 UI 展示错误态或换源入口。
 */
class TvDetailKernel {

    suspend fun load(
        sourceKey: String,
        bookUrl: String,
        nameHint: String? = null,
        coverHint: String? = null
    ): TvBookDetail? {
        val source = appDb.bookSourceDao.getBookSource(sourceKey) ?: return null
        val seed = Book(
            bookUrl = bookUrl,
            name = nameHint.orEmpty(),
            origin = sourceKey,
            coverUrl = coverHint.orEmpty()
        )
        val info = WebBook.getBookInfoAwait(source, seed)
        BookKernel.saveBook(info)
        val chapters = WebBook.getChapterListAwait(source, info).getOrNull().orEmpty()
        return TvBookDetail(
            bookUrl = info.bookUrl,
            name = info.name,
            author = info.author?.takeIf { it.isNotBlank() },
            intro = info.intro?.takeIf { it.isNotBlank() },
            coverUrl = info.coverUrl?.takeIf { it.isNotBlank() },
            kind = info.kind?.takeIf { it.isNotBlank() },
            mediaType = if (info.isVideo) TvMediaType.VIDEO else TvMediaType.IMAGE,
            episodes = chapters.map { TvEpisode(it.index, it.title, it.url) }
        )
    }
}

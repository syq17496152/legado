package io.legado.app.tv.data

import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.rss.Rss
import io.legado.app.model.tv.TvItemMapper
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.model.tv.TvNewsItem
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.tv.search.TvSearchPort

/**
 * TV 数据接入层（Phase 5.3 / REQ-25）。
 *
 * 复用现有规则引擎：书源走 `WebBook`（探索/搜索），订阅源走 `Rss.getArticlesAwait`；
 * 输出统一经 [TvItemMapper] 归一化，TV UI 不接触任何 `ruleXxx` 字段。
 *
 * 键空间：`sourceKey` 同时兼容书源 bookSourceUrl 与订阅源 sourceUrl（先书源，后订阅源）。
 * 异常策略：单源异常向上抛，由 [TvHomeKernel] / [io.legado.app.tv.search.TvSearchKernel] 隔离。
 */
class TvSourceKernel : TvSourceLoader, TvSearchPort {

    override suspend fun load(sourceKey: String, kinds: List<String>, limit: Int): List<TvMediaItem> {
        val cap = limit.coerceIn(1, 100)
        val bookSource = appDb.bookSourceDao.getBookSource(sourceKey)
        if (bookSource != null) {
            val books = loadBookExplore(sourceKey, bookSource.bookSourceType, kinds, cap)
            if (books.isNotEmpty()) return books
        }
        val rssSource = RssSourceKernel.source(sourceKey) ?: return emptyList()
        return loadRssArticles(rssSource, kinds.firstOrNull(), cap)
    }

    override suspend fun search(sourceKey: String, keyword: String, limit: Int): List<TvMediaItem> {
        val cap = limit.coerceIn(1, 100)
        val bookSource = appDb.bookSourceDao.getBookSource(sourceKey)
        if (bookSource != null) {
            return WebBook.searchBookAwait(bookSource, keyword, 1)
                .take(cap)
                .mapNotNull { result ->
                    TvItemMapper.fromBook(
                        sourceKey = sourceKey,
                        name = result.name,
                        coverUrl = result.coverUrl,
                        kind = result.kind,
                        bookUrl = result.bookUrl,
                        sourceType = bookSource.bookSourceType
                    )
                }
        }
        val rssSource = RssSourceKernel.source(sourceKey) ?: return emptyList()
        return searchRss(rssSource, keyword, cap)
    }

    private suspend fun loadBookExplore(
        sourceKey: String,
        bookType: Int,
        kinds: List<String>,
        cap: Int
    ): List<TvMediaItem> {
        val part = appDb.bookSourceDao.getBookSourcePart(sourceKey) ?: return emptyList()
        val allKinds = part.exploreKinds()
        val targets = allKinds.filter { kinds.isEmpty() || it.title in kinds }.ifEmpty { allKinds.take(1) }
        val source = appDb.bookSourceDao.getBookSource(sourceKey) ?: return emptyList()
        val out = ArrayList<TvMediaItem>(cap)
        for (kind in targets) {
            if (out.size >= cap) break
            val kindUrl = kind.url?.takeIf { it.isNotBlank() } ?: continue
            val books = WebBook.exploreBookAwait(source, kindUrl, 1)
            for (book in books) {
                if (out.size >= cap) break
                TvItemMapper.fromBook(sourceKey, book.name, book.coverUrl, book.kind, book.bookUrl, bookType)
                    ?.let(out::add)
            }
        }
        return out
    }

    private suspend fun loadRssArticles(
        rssSource: RssSource,
        sortName: String?,
        cap: Int
    ): List<TvMediaItem> {
        val (articles, _) = Rss.getArticlesAwait(
            sortName ?: rssSource.sourceName,
            rssSource.sortUrl ?: rssSource.sourceUrl,
            rssSource,
            1
        )
        return articles.take(cap).mapNotNull { article ->
            TvItemMapper.fromRss(
                sourceKey = rssSource.sourceUrl,
                title = article.title,
                image = article.image,
                link = article.link,
                pubDate = article.pubDate,
                sourceType = rssSource.type
            )?.let { news -> news.toMediaItem(rssSource.sourceUrl) }
        }
    }

    private suspend fun searchRss(rssSource: RssSource, keyword: String, cap: Int): List<TvMediaItem> {
        val (articles, _) = Rss.getArticlesAwait(
            rssSource.sourceName,
            rssSource.sortUrl ?: rssSource.sourceUrl,
            rssSource,
            1,
            keyword
        )
        return articles.take(cap).mapNotNull { article ->
            TvItemMapper.fromRss(
                sourceKey = rssSource.sourceUrl,
                title = article.title,
                image = article.image,
                link = article.link,
                pubDate = article.pubDate,
                sourceType = rssSource.type
            )?.let { news -> news.toMediaItem(rssSource.sourceUrl) }
        }
    }

    /** 订阅源条目转统一的搜索卡片模型（保持详情链接与类型）。 */
    private fun TvNewsItem.toMediaItem(sourceKey: String): TvMediaItem = TvMediaItem(
        id = id,
        title = title,
        coverUrl = imageUrl,
        subtitle = pubDate,
        sourceKey = sourceKey,
        mediaType = mediaType,
        detailUrl = link
    )
}

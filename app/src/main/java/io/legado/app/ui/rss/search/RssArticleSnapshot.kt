package io.legado.app.ui.rss.search

import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.SearchRssArticle

/**
 * 订阅文章详情页数据快照（AD-10 / 5.4）。
 *
 * 阅读页/播放页销毁会清空 [RssSearchSourceHolder]，详情页若只依赖 Holder，
 * 返回后再改选源就会「点阅读无反应」。因此详情页在进入时把 Holder 数据快照到
 * [RssArticleInfoViewModel]（可扛 Activity 重建），每次阅读前再用快照重新播种 Holder。
 *
 * 本类只含纯数据与纯函数，便于单测断言「选中源优先级」与「换源不缩表」。
 */
internal data class RssArticleSnapshot(
    val searchArticle: SearchRssArticle? = null,
    /** key = 订阅源 sourceUrl（即 RssArticle.origin） */
    val articles: Map<String, RssArticle> = emptyMap(),
    val rssArticles: List<RssArticle> = emptyList()
) {

    val isEmpty: Boolean
        get() = searchArticle == null || articles.isEmpty()

    /**
     * 选中源优先级：Compose 实时态 > 旧字段 > 首个源。
     * 只有存在于快照中的 origin 才算有效，避免阅读页返回后指向已失效的源。
     */
    fun resolveOrigin(selectedState: String?, legacy: String?): String? =
        selectedState?.takeIf { articles.containsKey(it) }
            ?: legacy?.takeIf { articles.containsKey(it) }
            ?: articles.keys.firstOrNull()

    /** 按 origin 取对应源的 RssArticle */
    fun articleOf(origin: String?): RssArticle? = origin?.let { articles[it] }

    /** 播种到 Holder 用的多源映射副本（保持源数与内容不变，不缩表） */
    fun articlesCopy(): HashMap<String, RssArticle> = HashMap(articles)

    companion object {

        /** 从 Holder 捕获快照（仅详情页进入时调用一次） */
        fun capture(): RssArticleSnapshot {
            val article = RssSearchSourceHolder.searchArticle ?: return RssArticleSnapshot()
            return RssArticleSnapshot(
                searchArticle = article,
                articles = RssSearchSourceHolder.articles.orEmpty(),
                rssArticles = RssSearchSourceHolder.rssArticles.orEmpty()
            )
        }
    }
}

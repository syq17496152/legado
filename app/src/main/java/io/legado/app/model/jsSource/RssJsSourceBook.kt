package io.legado.app.model.jsSource

import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssEpisode
import io.legado.app.data.entities.RssSource
import io.legado.app.model.Debug
import kotlin.coroutines.coroutineContext

/**
 * 单文件 JS 订阅源的业务链（与书源侧 [JsSourceBook] 同构）。
 *
 * 契约：
 * - `articles(url, page, key)` → 文章数组或 `{items, nextUrl}`；
 * - `content(article)` → 正文/视频直链；
 * - `routes(article)` + `episodes(article, routeIndex)` → 多线路多集（可选，成对）；
 * - 可选 `login` / `loginUi` / `loginAction`（沿用 LoginUiV2 协议，由既有登录链调用）。
 *
 * 分流入口全部在 [io.legado.app.model.rss.Rss]，本类不感知调用方。
 */
object RssJsSourceBook {

    /**
     * 列表链。
     *
     * @return 文章列表 + 下一页（JS 未返回 `nextUrl` 时为 null，交由既有翻页逻辑处理）
     */
    suspend fun articlesAwait(
        source: RssSource,
        sortName: String,
        url: String,
        page: Int,
        key: String? = null,
    ): Pair<MutableList<RssArticle>, String?> {
        val json = JsSourceEngine(source, source.mainJs.orEmpty(), coroutineContext).callFunction(
            "articles",
            listOf("url" to url, "page" to page, "key" to key.orEmpty()),
        )
        Debug.log(source.sourceUrl, json.orEmpty(), state = 10)
        val pageResult = RssJsSourceMarshaller.parseArticlePage(
            json = json,
            source = source,
            sortName = sortName,
            baseUrl = url,
        )
        Debug.log(source.sourceUrl, "◇JS订阅源列表完成，共${pageResult.articles.size}条")
        return pageResult.articles to pageResult.nextUrl
    }

    /**
     * 正文链（含多线路自动分流）。
     *
     * 脚本同时实现 `routes` 时先取线路结构：非空即返回（与声明式 `ruleRoutes/ruleEpisodes`
     * 分支返回嵌套 JSON 的语义一致，由 VideoPlay 消费）；为空则回落 `content`。
     */
    suspend fun contentAwait(
        source: RssSource,
        article: RssArticle,
    ): String {
        val engine = JsSourceEngine(source, source.mainJs.orEmpty(), coroutineContext)
        if (JsSourceFunctionProbe.hasFunction(source, "routes")) {
            val routeJson = engine.callFunctionIfExists("routes", listOf("article" to article))
            val routes = RssJsSourceMarshaller.parseRoutes(routeJson, article.link)
            Debug.log(source.sourceUrl, routes, state = 20)
            if (routes.isNotEmpty()) {
                Debug.log(source.sourceUrl, "◇JS订阅源线路采集完成")
                return routes
            }
        }
        val content = engine.callFunction("content", listOf("article" to article)).orEmpty()
        Debug.log(source.sourceUrl, content, state = 40)
        return content
    }

    /** 切换线路时按需采集集数。 */
    suspend fun episodesAwait(
        source: RssSource,
        article: RssArticle,
        routeIndex: Int,
    ): List<RssEpisode> {
        val json = JsSourceEngine(source, source.mainJs.orEmpty(), coroutineContext)
            .callFunctionIfExists(
                "episodes",
                listOf("article" to article, "routeIndex" to routeIndex),
            )
        Debug.log(source.sourceUrl, json.orEmpty(), state = 20)
        return RssJsSourceMarshaller.parseEpisodes(json, article.link)
    }

    /** 供调试/校验复用的能力探测入口。 */
    fun hasFunction(source: RssSource, name: String): Boolean =
        JsSourceFunctionProbe.hasFunction(source, name)
}

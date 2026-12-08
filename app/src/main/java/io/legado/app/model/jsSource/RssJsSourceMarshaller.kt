package io.legado.app.model.jsSource

import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssEpisode
import io.legado.app.data.entities.RssSource
import io.legado.app.utils.NetworkUtils
import org.json.JSONArray
import org.json.JSONObject

/**
 * JS 订阅源返回值 → 数据模型（纯函数，供 JVM 单测覆盖）。
 *
 * 契约见 `docs/specs/archive/2026-11-26-js-rss-source/design.md` AD-04：
 * - `articles` 返回 `Array<Article>` 或 `{items: Array<Article>, nextUrl?: string}`；
 * - `content` 返回字符串（正文或视频直链）；
 * - `routes` 返回 `[{name, episodes:[{title,url}]}]`；
 * - `episodes` 返回 `[{title,url}]` 或纯 URL 数组/多行串。
 *
 * 容错原则：单条数据不合法只跳过该条，不因一条脏数据让整页失败（与声明式逐项解析一致）。
 */
internal object RssJsSourceMarshaller {

    /** 列表页解析结果：文章 + 下一页（无则 null）。 */
    data class ArticlePage(
        val articles: MutableList<RssArticle>,
        val nextUrl: String?,
    )

    /**
     * 解析 `articles()` 返回值。
     *
     * @param json 脚本返回（JSON 串；空/null 视为空页）
     * @param source 订阅源（提供 origin 与 type 兜底）
     * @param sortName 分类名（写入 `RssArticle.sort`）
     * @param baseUrl 相对地址基址（通常是本次实际请求到的 URL）
     */
    fun parseArticlePage(
        json: String?,
        source: RssSource,
        sortName: String,
        baseUrl: String,
    ): ArticlePage {
        val body = json?.trim().orEmpty()
        if (body.isEmpty()) return ArticlePage(mutableListOf(), null)
        return when (body.first()) {
            '[' -> ArticlePage(parseArticleArray(body, source, sortName), null)
            '{' -> {
                val obj = runCatching { JSONObject(body) }.getOrNull()
                    ?: return ArticlePage(mutableListOf(), null)
                val items = obj.optJSONArray("items") ?: obj.optJSONArray("list")
                val next = obj.optString("nextUrl").ifBlank { obj.optString("next_page") }
                    .ifBlank { obj.optString("next") }
                val articles = items?.let { parseArticleArray(it.toString(), source, sortName) }
                    ?: mutableListOf()
                ArticlePage(
                    articles = articles,
                    nextUrl = next.takeIf { it.isNotBlank() }
                        ?.let { NetworkUtils.getAbsoluteURL(baseUrl, it) },
                )
            }
            else -> ArticlePage(mutableListOf(), null)
        }
    }

    private fun parseArticleArray(
        arrayJson: String,
        source: RssSource,
        sortName: String,
    ): MutableList<RssArticle> {
        val array = runCatching { JSONArray(arrayJson) }.getOrNull() ?: return mutableListOf()
        val result = ArrayList<RssArticle>(array.length())
        for (i in 0 until array.length()) {
            val item = array.opt(i)
            val article = when (item) {
                is JSONObject -> articleFromObject(item, source, sortName)
                is String -> articleFromLink(item, source, sortName)
                else -> null
            }
            if (article != null) result.add(article)
        }
        return result
    }

    private fun articleFromObject(
        item: JSONObject,
        source: RssSource,
        sortName: String,
    ): RssArticle? {
        val title = item.optString("title").trim()
        val rawLink = item.optString("link").ifBlank { item.optString("url") }.trim()
        if (title.isEmpty() || rawLink.isEmpty()) return null
        val link = NetworkUtils.getAbsoluteURL(source.sourceUrl, rawLink)
        return RssArticle(
            origin = source.sourceUrl,
            sort = sortName,
            title = title,
            link = link,
            pubDate = item.optString("pubDate").ifBlank { item.optString("pub_date") }
                .takeIf { it.isNotBlank() },
            description = item.optString("description").takeIf { it.isNotBlank() },
            image = item.optString("image").takeIf { it.isNotBlank() }
                ?.let { NetworkUtils.getAbsoluteURL(source.sourceUrl, it) },
            type = item.optInt("type", source.type),
        )
    }

    /** 纯链接项：标题暂用链接本身，保证列表可见（作者应优先返回对象）。 */
    private fun articleFromLink(
        link: String,
        source: RssSource,
        sortName: String,
    ): RssArticle? {
        val raw = link.trim()
        if (raw.isEmpty()) return null
        val absolute = NetworkUtils.getAbsoluteURL(source.sourceUrl, raw)
        return RssArticle(
            origin = source.sourceUrl,
            sort = sortName,
            title = raw,
            link = absolute,
            type = source.type,
        )
    }

    /**
     * 解析 `episodes()` 返回值：`[{title,url}]` / 纯 URL 数组 / 多行 URL 串。
     */
    fun parseEpisodes(json: String?, baseUrl: String): List<RssEpisode> {
        val body = json?.trim().orEmpty()
        if (body.isEmpty()) return emptyList()
        if (body.startsWith("[")) {
            val array = runCatching { JSONArray(body) }.getOrNull() ?: return emptyList()
            val result = ArrayList<RssEpisode>(array.length())
            for (index in 0 until array.length()) {
                val item = array.opt(index)
                val episode = when (item) {
                    is JSONObject -> {
                        val url = item.optString("url").trim()
                        if (url.isEmpty()) null else RssEpisode(
                            title = item.optString("title").ifBlank { "第${index + 1}集" },
                            url = NetworkUtils.getAbsoluteURL(baseUrl, url),
                        )
                    }
                    is String -> item.trim().takeIf { it.isNotEmpty() }?.let {
                        RssEpisode(title = "第${index + 1}集", url = NetworkUtils.getAbsoluteURL(baseUrl, it))
                    }
                    else -> null
                }
                if (episode != null) result.add(episode)
            }
            return result
        }
        // 多行 URL 串
        return body.split("\n", "\r")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { index, url ->
                RssEpisode(title = "第${index + 1}集", url = NetworkUtils.getAbsoluteURL(baseUrl, url))
            }
    }

    /**
     * 解析 `routes()` 返回值并规范化为与 `Rss.getRoutesContentAwait` 同构的嵌套 JSON：
     * `[{"name":"线路1","episodes":[{"title":"第1集","url":"..."}]}]`。
     *
     * 非数组/空 ⇒ 返回空串（调用方据此回落 `content()`）。
     */
    fun parseRoutes(json: String?, baseUrl: String): String {
        val body = json?.trim().orEmpty()
        if (!body.startsWith("[")) return ""
        val array = runCatching { JSONArray(body) }.getOrNull() ?: return ""
        val routes = JSONArray()
        for (i in 0 until array.length()) {
            val route = array.optJSONObject(i) ?: continue
            val name = route.optString("name").ifBlank { "线路${i + 1}" }
            val episodes = route.optJSONArray("episodes") ?: JSONArray()
            val normalizedEps = JSONArray()
            for (j in 0 until episodes.length()) {
                val ep = episodes.optJSONObject(j) ?: continue
                val url = ep.optString("url").trim()
                if (url.isEmpty()) continue
                normalizedEps.put(
                    JSONObject().apply {
                        put("title", ep.optString("title").ifBlank { "第${j + 1}集" })
                        put("url", NetworkUtils.getAbsoluteURL(baseUrl, url))
                    }
                )
            }
            routes.put(
                JSONObject().apply {
                    put("name", name)
                    put("episodes", normalizedEps)
                }
            )
        }
        return if (routes.length() == 0) "" else routes.toString()
    }
}

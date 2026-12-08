package io.legado.app.help.video

import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssRoute
import io.legado.app.data.entities.RssSource
import io.legado.app.model.VideoPlay
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.RuleDataInterface

/**
 * WS-H / AD-18：视频调试探针（书源 + 订阅源共用）。
 *
 * 背景：正文阶段结束后，视频源仍看不到「形态 → 嗅探 → 线路 → 集数 → 播放地址」。
 * 本对象把这段链路做成**可复用的探针**，App 调试页与 MCP/REST（[SourceDebugKernel]）**同源**：
 *  - **纯分类** [classify]：直链 / MPD / HTML / 未知（复用 `isDirectVideoStreamUrl`、`contains("<MPD")`）；
 *  - **纯函数** [bookRoutes]：书源目录卷章 → 线路/集数（无卷结构标「单线路」）；
 *  - **suspend 探针** [probeBook] / [probeRss]：HTML 走 `extractPrecise` → `extractVideoUrlForEpisode`
 *    （页面加载后嗅探），订阅源多线路复用 `VideoPlay.parseRssRoutes`。
 *
 * **输出安全**：地址经 [VideoUrlExtractor.sanitizeUrl] 打码（只留 path 片段，不带域名/query），
 * Header 只回**键名**，不返回值；登录/Cookie 内容不在本对象出现。
 */
object DebugVideoProbe {

    /** 内容/取流形态。 */
    enum class Form(val label: String) {
        DIRECT("直链"),
        MPD("MPD 清单"),
        HTML("HTML 页面"),
        UNKNOWN("未知"),
    }

    /** 单线路摘要：名称 + 集数 + 前 3 集标题（避免大列表刷屏）。 */
    data class RouteSummary(
        val name: String,
        val episodeCount: Int,
        val firstEpisodes: List<String>,
    )

    /** 视频探测报告（可直接序列化为 Map 供 MCP/REST 消费，也可一行摘要供 App 展示）。 */
    data class DebugVideoReport(
        val form: Form,
        val candidateCount: Int,
        val selectedUrlMasked: String?,
        val routeCount: Int,
        val routes: List<RouteSummary>,
        val headerKeys: List<String>,
        val hasCenc: Boolean,
        val hasKid: Boolean,
        val browserMode: Boolean,
        val error: String? = null,
    ) {
        fun toMap(): Map<String, Any?> = mapOf(
            "form" to form.label,
            "candidateCount" to candidateCount,
            "selectedUrlMasked" to selectedUrlMasked,
            "routeCount" to routeCount,
            "routes" to routes.map {
                mapOf(
                    "name" to it.name,
                    "episodeCount" to it.episodeCount,
                    "firstEpisodes" to it.firstEpisodes,
                )
            },
            "headerKeys" to headerKeys,
            "hasCenc" to hasCenc,
            "hasKid" to hasKid,
            "browserMode" to browserMode,
            "error" to error,
        )

        /** 一行摘要（App 调试页 / 完成结论用）。 */
        fun toSummary(): String = buildString {
            append("视频形态：").append(form.label).append(" · 候选 ").append(candidateCount)
            if (routeCount > 0) append(" · 线路 ").append(routeCount)
            selectedUrlMasked?.let { append(" · 地址 ").append(it) }
            error?.let { append(" · ").append(it) }
        }
    }

    // ──────────────────────────── 纯分类 ────────────────────────────

    /** 纯分类：直链 / MPD / HTML / 未知（与线上取流同口径）。 */
    fun classify(contentText: String?): Form {
        val t = contentText.orEmpty().trim()
        if (t.isEmpty()) return Form.UNKNOWN
        return when {
            t.contains("<MPD", ignoreCase = true) -> Form.MPD
            t.startsWith("<") -> Form.HTML
            t.startsWith("http://") || t.startsWith("https://") -> Form.DIRECT
            else -> Form.UNKNOWN
        }
    }

    /**
     * 纯函数：书源目录卷章 → 线路/集数。
     *
     * - 无卷结构（`isVolume` 全 false）⇒ 单线路「单线路」，集数 = 全部非卷章节；
     * - 有卷结构 ⇒ 每个卷名一条线路，其下非卷章节为集数；卷前散章归入「线路1」。
     */
    fun bookRoutes(chapters: List<BookChapter>): List<RouteSummary> {
        val episodes = chapters.filter { !it.isVolume }
        if (chapters.none { it.isVolume }) {
            return listOf(RouteSummary("单线路", episodes.size, episodes.take(3).map { it.title }))
        }
        val routes = mutableListOf<RouteSummary>()
        var name: String? = null
        var titles = mutableListOf<String>()
        fun flush() {
            if (name != null || titles.isNotEmpty()) {
                routes.add(RouteSummary(name ?: "线路${routes.size + 1}", titles.size, titles.take(3)))
            }
            titles = mutableListOf()
        }
        chapters.forEach { ch ->
            if (ch.isVolume) {
                flush()
                name = ch.title.ifBlank { "线路${routes.size + 1}" }
            } else {
                titles.add(ch.title)
            }
        }
        flush()
        return routes.ifEmpty { listOf(RouteSummary("单线路", episodes.size, emptyList())) }
    }

    // ──────────────────────────── suspend 探针 ────────────────────────────

    /**
     * 书源探针：正文文本 + 目录卷章 → 报告。
     *
     * @param contentText 正文/取流阶段返回的文本
     * @param pageUrl 章节页 URL（HTML 分支用于精确提取/页面嗅探）
     * @param source 书源（构造 header）
     * @param chapters 目录卷章（用于统计线路/集数，可空）
     * @param ruleData 规则数据（当前章节，用于 Referer）
     */
    suspend fun probeBook(
        contentText: String?,
        pageUrl: String,
        source: BaseSource?,
        chapters: List<BookChapter>,
        ruleData: RuleDataInterface?,
    ): DebugVideoReport = build(
        contentText = contentText,
        pageUrl = pageUrl,
        source = source,
        ruleData = ruleData,
        rssRoutes = null,
        bookChapters = chapters,
    )

    /**
     * 订阅源探针：正文文本 + ruleRoutes/ruleEpisodes → 报告（多线路复用 [VideoPlay.parseRssRoutes]）。
     */
    suspend fun probeRss(
        contentText: String?,
        pageUrl: String,
        source: RssSource,
        ruleData: RssArticle?,
    ): DebugVideoReport {
        val routes: List<RssRoute>? = runCatching {
            val raw = contentText.orEmpty()
            if (!source.ruleRoutes.isNullOrBlank() || !source.ruleEpisodes.isNullOrBlank() ||
                raw.contains("\"episodes\"")
            ) {
                VideoPlay.parseRssRoutes(raw, pageUrl)
            } else {
                null
            }
        }.getOrNull()
        return build(
            contentText = contentText,
            pageUrl = pageUrl,
            source = source,
            ruleData = ruleData,
            rssRoutes = routes,
            bookChapters = emptyList(),
        )
    }

    /** 内部统一组装（书源/订阅源共用）。 */
    private suspend fun build(
        contentText: String?,
        pageUrl: String,
        source: BaseSource?,
        ruleData: RuleDataInterface?,
        rssRoutes: List<RssRoute>?,
        bookChapters: List<BookChapter>,
    ): DebugVideoReport {
        val form = classify(contentText)
        var candidates: List<String> = emptyList()
        var error: String? = null
        when (form) {
            Form.DIRECT -> {
                candidates = listOfNotNull(contentText?.trim()?.takeIf { it.isNotEmpty() })
            }
            Form.HTML -> {
                val precise = runCatching {
                    VideoUrlExtractor.extractPrecise(contentText.orEmpty(), pageUrl)
                }.getOrDefault(emptyList())
                candidates = if (precise.isNotEmpty()) {
                    precise
                } else {
                    listOfNotNull(
                        VideoUrlExtractor.extractVideoUrlForEpisode(pageUrl, source, ruleData)?.url
                    )
                }
                if (candidates.isEmpty()) error = "未在页面中找到视频地址"
            }
            Form.MPD -> Unit // MPD 清单文本本身不是可直接播放的 URL
            Form.UNKNOWN -> error = "内容既非直链也非页面，无法判定取流形态"
        }
        val selected = candidates.firstOrNull()
        val routes = when {
            rssRoutes != null -> rssRoutes.map {
                RouteSummary(
                    name = it.name.ifBlank { "线路" },
                    episodeCount = it.episodes.size,
                    firstEpisodes = it.episodes.take(3).map { ep -> ep.title },
                )
            }
            bookChapters.isNotEmpty() -> bookRoutes(bookChapters)
            else -> emptyList()
        }
        return DebugVideoReport(
            form = form,
            candidateCount = candidates.size,
            selectedUrlMasked = selected?.let { VideoUrlExtractor.sanitizeUrl(it) },
            routeCount = routes.size,
            routes = routes,
            headerKeys = headerKeysOf(selected, source, ruleData),
            hasCenc = hasCencDecl(contentText),
            hasKid = hasKidDecl(contentText),
            browserMode = isBrowserMode(source),
            error = error,
        )
    }

    /** Header 只回键名（不返回值，避免 Cookie/鉴权外泄）。 */
    private fun headerKeysOf(
        url: String?,
        source: BaseSource?,
        ruleData: RuleDataInterface?,
    ): List<String> {
        if (url.isNullOrBlank()) return emptyList()
        return runCatching {
            AnalyzeUrl(url, source = source, ruleData = ruleData).headerMap.keys.toList()
        }.getOrDefault(emptyList())
    }

    /** 是否存在 CENC 加密声明（`"encryption"` / `"key"` 字段）。 */
    private fun hasCencDecl(contentText: String?): Boolean {
        val t = contentText.orEmpty()
        return t.contains("\"encryption\"") || t.contains("\"key\"")
    }

    /** 是否存在 kid 声明。 */
    private fun hasKidDecl(contentText: String?): Boolean =
        contentText.orEmpty().contains("\"kid\"")

    /** 源是否处于「内置浏览器播放」模式（源变量 playmode=browser）。 */
    private fun isBrowserMode(source: BaseSource?): Boolean {
        if (source == null) return false
        val raw = runCatching { source.getVariable() }.getOrDefault("")
        return raw.split(';', '\n', '&').any {
            it.trim().replace(" ", "") == "playmode=browser"
        }
    }
}

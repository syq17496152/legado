package io.legado.app.model

import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.help.source.SourceLoginInspector
import io.legado.app.help.ui.DebugSummary
import io.legado.app.help.video.DebugVideoProbe
import io.legado.app.service.kernel.SourceStepTracer

/**
 * WS-H / AD-16/18：调试「登录态摘要 + 视频探针」桥接（从 [Debug] 抽出以控制单文件行数，G-38）。
 *
 * 三个入口只做**事件编排**：把 [DebugVideoProbe] / [SourceLoginInspector] 的结果按阶段写入
 * [Debug] 事件流（`log` / `logStructured`）；阶段推进复用 [SourceStepTracer]。
 * 与 App 调试页、MCP/REST 共用同一份探针与摘要纯函数，避免三端漂移。
 */
internal object DebugVideoBridge {

    /** 订阅源视频探针：形态→嗅探→线路→集数→播放，逐阶段写事件流。 */
    suspend fun runRssVideoProbe(
        sourceUrl: String?,
        rssSource: RssSource,
        rssArticle: RssArticle,
        content: String,
    ) {
        Debug.updateStage(SourceStepTracer.STEP_VIDEO_SNIFF)
        val pageUrl = rssArticle.link.ifBlank { rssSource.sourceUrl }
        val report = runCatching {
            DebugVideoProbe.probeRss(content, pageUrl, rssSource, rssArticle)
        }.getOrElse { e ->
            logProbeError(sourceUrl, e)
            return
        }
        logReport(sourceUrl, report)
    }

    /** 书源视频探针：形态→嗅探→线路→集数→播放，逐阶段写事件流。 */
    suspend fun runBookVideoProbe(
        sourceUrl: String?,
        bookSource: BookSource,
        book: Book,
        chapter: BookChapter,
        contentText: String?,
        tocChapters: List<BookChapter>,
    ) {
        Debug.updateStage(SourceStepTracer.STEP_VIDEO_SNIFF)
        val pageUrl = chapter.url.ifBlank { book.bookUrl }
        val report = runCatching {
            DebugVideoProbe.probeBook(contentText, pageUrl, bookSource, tocChapters, chapter)
        }.getOrElse { e ->
            logProbeError(sourceUrl, e)
            return
        }
        logReport(sourceUrl, report)
    }

    /** 登录态摘要（只回是否配置 + Cookie 数量，不含内容）。 */
    fun emitLoginSummary(sourceUrl: String?, source: BaseSource) {
        Debug.updateStage(SourceStepTracer.STEP_LOGIN)
        val info = SourceLoginInspector.inspect(source)
        Debug.logStructured(
            sourceUrl, 1,
            DebugSummary.login(
                info.hasLoginUrl, info.hasLoginCheckJs, info.hasLoginUi, info.cookieCount
            ),
        )
        val suggestion = if (!info.hasLoginUrl && !info.hasLoginUi) {
            "未配置登录入口；如需登录请在源编辑里配置 loginUrl/loginUi"
        } else {
            "可在调试页「去登录」完成登录后重试"
        }
        Debug.log(sourceUrl, "提示：$suggestion")
    }

    private fun logProbeError(sourceUrl: String?, e: Throwable) {
        Debug.logStructured(
            sourceUrl, -1,
            DebugSummary.error(
                SourceStepTracer.labelForStep(SourceStepTracer.STEP_VIDEO_SNIFF),
                e.javaClass.simpleName,
                SourceStepTracer.hintForStep(SourceStepTracer.STEP_VIDEO_SNIFF),
            ),
        )
    }

    private fun logReport(sourceUrl: String?, report: DebugVideoProbe.DebugVideoReport) {
        Debug.logStructured(sourceUrl, 1, report.toSummary(), payload = report.toMap().toString())
        Debug.updateStage(SourceStepTracer.STEP_ROUTES)
        Debug.log(
            sourceUrl,
            "线路：${report.routeCount} 条" +
                if (report.routes.isNotEmpty()) {
                    " · " + report.routes.joinToString("；") { "${it.name}(${it.episodeCount}集)" }
                } else "",
        )
        Debug.updateStage(SourceStepTracer.STEP_PLAYBACK)
        Debug.log(
            sourceUrl,
            "播放地址：${report.selectedUrlMasked ?: "（无直链，MPD/页面形态）"}" +
                " · Header=${report.headerKeys.joinToString(",")}" +
                " · 浏览器播放=${report.browserMode}",
        )
    }
}

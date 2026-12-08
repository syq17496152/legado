package io.legado.app.service.kernel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * 源调试**阶段追踪器**（web-mcp-productization 二期 · tasks 5.4 / REQ-2-404）。
 *
 * **为什么在 main**：书源/订阅源的调试链有三条消费方 —— ①App 内 WebSocket 调试
 * （`web/socket/BookSourceDebugWebSocket`）②REST 调试端点 ③MCP 的 L3 工具。
 * 三者若各写一套"阶段 + 计时 + 错误措辞"，必然漂移（同一坏源在三个入口给出不同结论）。
 * 故把**阶段模型与结果信封**单源化到本类，位于 `main` ⇒ release/debug 都编入，
 * L3 工具名则只在 debug 声明（REQ-2-403）。
 *
 * **阶段粒度为「步骤级」**（source → search/toc/content/explore/rss，以及 WS-H 追加的
 * login/video_sniff/routes/episodes/playback），**非规则行级**：
 * 既有解析链（`AnalyzeUrl` / `AnalyzeRule` / `WebBook` / `Rss`）在规则解析失败时**只抛异常**，
 * 不携带"失败发生在哪一条规则/哪一行"⇒ 若要行级定位，需在解析链内插桩改造（属后续事项，
 * 见 tasks 5.5 的接线评估）。本类**如实**只给步骤级，不虚报"已精确定位"。
 *
 * **输出安全**：错误文本经 [DiagKernel.maskUrl] 打码（本类不 import `web` 层，见 G-22）。
 *
 * **当前接线状态（诚实标注）**：已由 [SourceDebugKernel] 薄委托接入（同一份信封/计时/措辞）；
 * 与 `BookSourceDebugWebSocket` 的接线（tasks 5.5）待做 —— 那一步需要回归验证 App 内 WS 调试行为。
 */
object SourceStepTracer {

    /** 单步硬超时默认值（防慢源把调用挂死；与 [SourceDebugKernel] / `RssSourceKernel` 同量级）。 */
    const val DEFAULT_TIMEOUT_MS = 30_000L

    // ── 阶段名常量（三端统一措辞，避免同一环节在不同入口叫不同名字）──
    const val STEP_SOURCE = "source"
    const val STEP_INFO = "info"
    const val STEP_SEARCH = "search"
    const val STEP_TOC = "toc"
    const val STEP_CONTENT = "content"
    const val STEP_EXPLORE = "explore"
    const val STEP_RSS = "rss"

    // ── WS-H / AD-16：调试可观测性扩展阶段（登录 / 视频嗅探 / 线路 / 集数 / 播放）──
    /** 登录态摘要（是否配置登录 URL/JS/UI、Cookie 数量）。 */
    const val STEP_LOGIN = "login"
    /** 视频取流形态判定与页面嗅探（直链/MPD/HTML）。 */
    const val STEP_VIDEO_SNIFF = "video_sniff"
    /** 多线路解析结果。 */
    const val STEP_ROUTES = "routes"
    /** 集数/选集清单。 */
    const val STEP_EPISODES = "episodes"
    /** 最终播放地址（打码）与播放器参数。 */
    const val STEP_PLAYBACK = "playback"

    /** 规则失败时未定位到具体行的固定措辞（防上层误读为"已精确诊断"）。 */
    const val NOTE_NO_RULE_LINE =
        "规则解析失败，未定位到具体规则行（既有解析 API 不返回失败规则/行号）"

    /** 单条阶段记录。 */
    data class Stage(
        val name: String,
        val ok: Boolean,
        val elapsedMs: Long,
        val detail: String? = null,
    ) {
        fun toMap(): Map<String, Any?> = mapOf(
            "name" to name,
            "ok" to ok,
            "elapsedMs" to elapsedMs,
            "detail" to detail,
        )
    }

    /** 一次追踪的全过程（阶段序列 + 总判定）。 */
    data class Trace(
        val ok: Boolean,
        val stages: List<Stage>,
        val error: String? = null,
    ) {
        fun toMap(): Map<String, Any?> = mapOf(
            "ok" to ok,
            "stages" to stages.map { it.toMap() },
            "error" to error,
        )
    }

    /**
     * 记录一步：耗时就地度量；失败**不中断**（记为 `ok=false` 并把打码后的错误留在该步）。
     *
     * @return 步骤成功时的返回值；失败返回 `null`（调用方据此决定后续是否继续）
     */
    suspend fun <T> record(
        stages: MutableList<Stage>,
        name: String,
        block: suspend () -> T,
    ): T? {
        val start = System.currentTimeMillis()
        return try {
            val value = block()
            stages.add(Stage(name, true, elapsedSince(start)))
            value
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            stages.add(Stage(name, false, elapsedSince(start), describeError(e)))
            null
        }
    }

    /**
     * 带硬超时的探测执行。
     *
     * 口径：**真取消原样抛出**（协程取消不能被吞成"业务失败"）；**超时**与**业务异常**
     * 都归入 `Result.failure`，由调用方转成结构化信封。
     */
    suspend fun <T> probe(timeoutMs: Long = DEFAULT_TIMEOUT_MS, block: suspend () -> T): Result<T> =
        try {
            Result.success(withTimeout(timeoutMs) { block() })
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
            Result.failure(e)
        } catch (e: Throwable) {
            Result.failure(e)
        }

    fun elapsedSince(start: Long): Long = System.currentTimeMillis() - start

    /** 异常转白话（URL 敏感参数打码；与诊断域复用同一实现，避免两套脱敏口径）。 */
    fun describeError(e: Throwable?): String {
        if (e == null) return "未知错误"
        val raw = e.localizedMessage ?: e.javaClass.simpleName
        return "${e.javaClass.simpleName}: ${DiagKernel.maskUrl(raw)}"
    }

    /** 成功信封（与 L3 工具的返回形状一致：`success/elapsedMs/detail/error`）。 */
    fun ok(elapsedMs: Long, detail: Any?): Map<String, Any?> = mapOf(
        "success" to true,
        "elapsedMs" to elapsedMs,
        "detail" to detail,
        "error" to null,
    )

    /** 失败信封（`step` 指出失败环节；`hint` 给出下一步排查建议，供 App/MCP 共用）。 */
    fun fail(step: String, message: String, elapsedMs: Long = 0L): Map<String, Any?> = mapOf(
        "success" to false,
        "step" to step,
        "elapsedMs" to elapsedMs,
        "detail" to null,
        "error" to message,
        "hint" to hintForStep(step),
    )

    /**
     * 阶段中文名（三端共享：App 调试页徽标 / 失败摘要 / MCP 失败信封）。
     * 未知或空回退「准备」，与 `DebugUiCommon.stageLabel` 保持同源。
     */
    fun labelForStep(step: String?): String = when (step) {
        STEP_SOURCE -> "准备"
        STEP_SEARCH -> "搜索"
        STEP_EXPLORE -> "发现"
        STEP_INFO -> "详情"
        STEP_TOC -> "目录"
        STEP_CONTENT -> "正文"
        STEP_RSS -> "列表"
        STEP_LOGIN -> "登录"
        STEP_VIDEO_SNIFF -> "嗅探"
        STEP_ROUTES -> "线路"
        STEP_EPISODES -> "集数"
        STEP_PLAYBACK -> "播放"
        else -> "准备"
    }

    /**
     * 阶段级下一步建议（纯函数，无业务数据）。
     *
     * 口径：既有解析 API 不返回失败规则行号，故只给**阶段级**建议，不冒充精确诊断；
     * App 调试摘要与 MCP 失败信封共用同一份文案，避免两端漂移。
     */
    fun hintForStep(step: String): String = when (step) {
        STEP_SOURCE -> "检查源是否启用、入口 URL 与必填规则是否齐全"
        STEP_SEARCH -> "检查搜索 URL / 关键词编码与 ruleSearch.bookList"
        STEP_EXPLORE -> "检查发现 URL 与发现列表规则"
        STEP_INFO -> "检查 ruleBookInfo 与登录态/反爬（Cookie、Header）"
        STEP_TOC -> "检查 ruleToc.chapterList 与下一页规则"
        STEP_CONTENT -> "检查 ruleContent、登录态与视频取流规则"
        STEP_RSS -> "检查 ruleArticles / ruleContent 与分页规则"
        STEP_LOGIN -> "检查登录 URL / 登录校验 JS / 登录 UI 配置，必要时在「去登录」完成登录"
        STEP_VIDEO_SNIFF -> "检查正文是否返回播放页；页面型地址需允许 WebView 嗅探，或改用「内置浏览器播放」"
        STEP_ROUTES -> "检查 ruleRoutes / 线路列表规则；单线路源可忽略"
        STEP_EPISODES -> "检查集数（ruleEpisodes / 目录卷章）与选集规则"
        STEP_PLAYBACK -> "检查最终地址是否需要 Referer/Cookie；可点「试播」交给线上播放器验证"
        else -> "查看完整日志定位失败阶段"
    }
}
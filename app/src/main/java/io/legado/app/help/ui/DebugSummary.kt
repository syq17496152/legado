package io.legado.app.help.ui

/**
 * AD-19：调试日志「摘要」纯函数（无 Android/网络依赖，便于 JVM 单测锁定）。
 *
 * 目标：把大块 HTML/JSON 响应折叠成**一行人读结论**，全文另存 `DebugEvent.payload`。
 * 三端（App 调试页 / MCP / REST）共用同一份文案口径，避免同一坏源在不同入口措辞不一。
 *
 * 约定：所有函数都不含业务敏感数据（URL/密钥已在调用方打码），只做计数与截断。
 */
object DebugSummary {

    private const val CONTENT_HEAD = 80
    private const val TITLE_MAX = 24

    /** 列表响应：`列表响应 · N 条 · 首条「标题」` */
    fun listResponse(count: Int, firstTitle: String?): String = buildString {
        append("列表响应 · ").append(count).append(" 条")
        firstTitle?.takeIf { it.isNotBlank() }?.let {
            append(" · 首条「").append(clip(it)).append("」")
        }
    }

    /** 目录响应：`目录响应 · N 章 · 首章「标题」` */
    fun tocResponse(count: Int, firstTitle: String?): String = buildString {
        append("目录响应 · ").append(count).append(" 章")
        firstTitle?.takeIf { it.isNotBlank() }?.let {
            append(" · 首章「").append(clip(it)).append("」")
        }
    }

    /** 正文/内容响应：`内容响应 · N 字 · 前 80 字：「…」` */
    fun contentResponse(text: String?): String {
        val t = text.orEmpty()
        val head = if (t.length <= CONTENT_HEAD) t else t.take(CONTENT_HEAD) + "…"
        return "内容响应 · ${t.length} 字 · 前 $CONTENT_HEAD 字：「$head」"
    }

    /**
     * 错误摘要：`失败于 {阶段} · {异常类型} · 建议：{hint}`
     *
     * @param stepLabel 阶段中文名（调用方用 `SourceStepTracer.labelForStep` 生成）
     * @param exceptionType 异常类型（如 `IllegalStateException`）
     * @param hint 阶段级建议（`SourceStepTracer.hintForStep`）
     */
    fun error(stepLabel: String, exceptionType: String, hint: String): String =
        "失败于 $stepLabel · $exceptionType · 建议：$hint"

    /** 登录态摘要（只回「是否配置」与 Cookie 数量，不含内容）。 */
    fun login(
        hasLoginUrl: Boolean,
        hasLoginCheckJs: Boolean,
        hasLoginUi: Boolean,
        cookieCount: Int,
    ): String = buildString {
        append("登录态 · loginUrl=").append(if (hasLoginUrl) "已配置" else "未配置")
        append(" · 校验JS=").append(if (hasLoginCheckJs) "有" else "无")
        append(" · 登录UI=").append(if (hasLoginUi) "有" else "无")
        append(" · Cookie=").append(cookieCount).append(" 条")
    }

    /** 视频形态摘要：`视频形态：{直链/MPD/HTML/未知}` */
    fun videoForm(label: String): String = "视频形态：$label"

    private fun clip(s: String, max: Int = TITLE_MAX): String =
        if (s.length <= max) s else s.take(max) + "…"
}

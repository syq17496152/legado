package io.legado.app.ui.book.explore

import io.legado.app.constant.AppPattern
import io.legado.app.model.analyzeRule.AnalyzeUrl

/**
 * W4-5.13（R-MD3-02）发现页「参数式翻页」纯函数。
 *
 * 语义与 md3 / essentialreader / azuki **逐字对齐**（见
 * `research/forks-comparison/md3/.../ExploreShowViewModel.kt:530-553`），避免行为漂移：
 * - 仅「纯 URL」参与改写：含 `{{`/`}}`、`<`（`<page>` 或 `<js>`）、JS 片段、
 *   `AnalyzeUrl.paramPattern`（逗号 + `{` 开头的请求参数段）时一律不改写；
 * - `page <= 1` 不改写 —— 首屏请求与原地址逐字符一致（不破坏缓存键与登录校验）；
 * - 已有同名数字参数则替换值，否则 `?` / `&` 追加；
 * - `#fragment` 始终留在末尾原位。
 *
 * 与 md3 的差异（M 无「运行时分类地址」概念）：是否改写由调用方按
 * 书源 `ruleExplore.pageParam` 是否**显式配置**决定 —— 未配置即零改写，
 * 保证存量书源行为完全不变。
 */
object ExplorePageParam {

    /** 默认参数名（与 md3 一致；仅在书源启用参数翻页而未填名称时兜底） */
    const val DEFAULT_PARAM = "page"

    /**
     * 该地址是否支持参数式翻页（幂等纯函数）。
     */
    fun supports(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (url.contains("{{") || url.contains("}}")) return false
        // `<page>` 是 AnalyzeUrl 的页码模板；`<js>`/`<...>` 都是脚本地址
        if (url.contains('<') || AppPattern.JS_PATTERN.matcher(url).find()) return false
        if (AnalyzeUrl.paramPattern.matcher(url).find()) return false
        return true
    }

    /**
     * 把页码写入查询参数并返回新地址。
     *
     * 不满足 [supports] 或 `page <= 1` 时**原样返回**（引用相同，调用方可零分支接入）。
     */
    fun withPageParam(url: String?, page: Int, param: String? = null): String? {
        if (url == null || page <= 1 || !supports(url)) return url
        val name = param?.takeIf { it.isNotBlank() } ?: DEFAULT_PARAM
        // 先摘出 fragment，避免把参数拼到 `#` 后面
        val hashIndex = url.indexOf('#')
        val base = if (hashIndex >= 0) url.substring(0, hashIndex) else url
        val fragment = if (hashIndex >= 0) url.substring(hashIndex) else ""
        val pattern = Regex("([?&])${Regex.escape(name)}=\\d+")
        val withPage = if (pattern.containsMatchIn(base)) {
            pattern.replace(base) { "${it.groupValues[1]}$name=$page" }
        } else {
            base + (if (base.contains('?')) "&" else "?") + "$name=$page"
        }
        return withPage + fragment
    }
}

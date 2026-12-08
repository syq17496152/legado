package io.legado.app.ui.rss.article

/**
 * NB-07：RSS 文章列表「后发优先」代次守卫（纯 Kotlin ⇒ JVM 可单测）。
 *
 * 背景：切分类/连续翻页时旧请求可能后到，此前会把旧页结果写库并刷新 UI（串页/页码回跳）。
 * 口径：每次发起请求自增 token，回调仅在 token 仍为当前值时应用。
 */
internal object RssArticlesLoadGuard {

    fun isStale(token: Int, currentToken: Int): Boolean = token != currentToken

    /**
     * 翻页结果额外校验页码：即使 token 匹配，目标页与当前页不一致也视为过期
     * （防「加载中被手动选页」把结果贴到错误页）。
     */
    fun isStalePage(token: Int, currentToken: Int, targetPage: Int, currentPage: Int): Boolean =
        isStale(token, currentToken) || targetPage != currentPage
}

package io.legado.app.ui.rss.read

/**
 * NB-10：RSS 正文「后发优先 + 身份校验」守卫（纯 Kotlin ⇒ JVM 可单测）。
 *
 * 背景：快速切上/下篇时，旧文章正文可能后到并覆盖当前展示、还会把旧正文写进当前文章记录。
 * 口径：token 不匹配 ⇒ 丢弃；当前已切到别的文章（link 不同）⇒ 丢弃。
 */
internal object ReadRssContentGuard {

    fun isStale(
        token: Int,
        currentToken: Int,
        expectedLink: String?,
        currentLink: String?
    ): Boolean {
        if (token != currentToken) return true
        // 当前展示文章为空时（首读尚未回填）不做身份否定，避免把首次加载误判为过期
        return currentLink != null && currentLink != expectedLink
    }
}

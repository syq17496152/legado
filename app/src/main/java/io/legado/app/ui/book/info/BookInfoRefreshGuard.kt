package io.legado.app.ui.book.info

/**
 * NB-11：书籍详情/目录刷新「代次 + 源身份」守卫（纯 Kotlin ⇒ JVM 可单测）。
 *
 * 背景：连点刷新或刷新中换源时，旧请求后到会用旧源结果覆盖新详情/新目录（甚至把旧目录写库）。
 * 口径：代次不一致 ⇒ 丢弃；抓取时的源与回调时的源不一致（已换源）⇒ 丢弃。
 */
internal object BookInfoRefreshGuard {

    fun isStale(
        token: Int,
        currentToken: Int,
        expectedSourceUrl: String?,
        currentSourceUrl: String?
    ): Boolean = token != currentToken || expectedSourceUrl != currentSourceUrl

    /**
     * NB-11 补齐：换源任务自身的代次判定。
     *
     * 连续换源时前一次任务可能已越过取消点 ⇒ 落地前按代次丢弃，防止旧源数据覆盖新源。
     */
    fun isStaleChangeSource(token: Int, currentToken: Int): Boolean = token != currentToken

    /**
     * 异步搜封面的迟到守卫：仅当书籍当前仍没有任何封面时才允许回写。
     *
     * 背景：`BookCover.searchCover` 含网络请求，返回时用户可能已手选封面、
     * 或信息刷新已带回官方封面 —— 此时再写入搜索结果会覆盖用户/更新的结果。
     */
    fun shouldApplySearchedCover(coverUrl: String?, customCoverUrl: String?): Boolean =
        coverUrl.isNullOrBlank() && customCoverUrl.isNullOrBlank()
}

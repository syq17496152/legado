package io.legado.app.model.webBook

/**
 * NB-12a：WebBook 三段（S2 发现 / S4 目录 / S5 正文）事件的 extras 契约。
 *
 * 纯函数集中定义，目的有二：
 * 1. 字段名与取值只在单点维护，避免同一事件在不同调用点漂移；
 * 2. 单测可断言「禁止字段」不出现（源名称/URL/标题/正文一律不得进入日志）。
 */
object WebBookDiag {

    /** 事件 extras 禁止出现的关键字（业务数据/凭据） */
    val FORBIDDEN_KEYWORDS = listOf("name", "url", "title", "summary", "content", "cookie", "token")

    fun exploreExtras(page: Int?, count: Int, scope: String, js: Boolean): Map<String, Any?> = mapOf(
        "page" to page,
        "count" to count,
        "scope" to scope,
        "js" to js
    )

    fun tocExtras(
        chapters: Int,
        perJs: Boolean,
        fromInfo: Boolean,
        cache: String = "net",
    ): Map<String, Any?> = mapOf(
        "chapters" to chapters,
        "perJs" to perJs,
        "fromInfo" to fromInfo,
        "cache" to cache
    )

    /**
     * S5 缓存命中（缓存在 ReadBook 侧读取，不在 WebBook 网络段）：
     * `layer=memory` 内存已排版章节；`layer=disk` 本地章节内容缓存。
     */
    fun contentCacheExtras(layer: String, index: Int): Map<String, Any?> = mapOf(
        "layer" to layer,
        "index" to index
    )

    fun contentExtras(words: Int, index: Int, save: Boolean, js: Boolean): Map<String, Any?> = mapOf(
        "words" to words,
        "index" to index,
        "save" to save,
        "js" to js
    )

    /** S1 搜索：sourceHash 为 DiagEvent.hash8(源标识)，禁止放源名称/URL */
    fun searchExtras(page: Int?, count: Int, sourceHash: String, js: Boolean): Map<String, Any?> = mapOf(
        "page" to page,
        "count" to count,
        "src" to sourceHash,
        "js" to js
    )
}

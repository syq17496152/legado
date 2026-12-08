package io.legado.app.ui.book.explore

/**
 * NB-12a（S2）：分类列表加载触发源。
 *
 * wire 值是真机日志的检索键（`list_load_trigger` 事件），改动会破坏既有采集口径。
 */
enum class ExploreLoadTrigger(val wire: String) {
    INIT("init"),
    LOAD_MORE("loadMore");

    fun extrasOf(page: Int): Map<String, Any?> = mapOf("trigger" to wire, "page" to page)
}

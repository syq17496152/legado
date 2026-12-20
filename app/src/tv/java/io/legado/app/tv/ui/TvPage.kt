package io.legado.app.tv.ui

/**
 * TV V1 页面（与 tv-ui-ia 九页一致）。
 *
 * [isTab] 表示可作为顶部 Tab 的页面；详情/图片/播放/直播/我的属于内容页（压栈进入）。
 */
enum class TvPage(val title: String, val isTab: Boolean = false) {
    HOME("首页", true),
    CATEGORY("分类", true),
    SEARCH("搜索", true),
    SETTINGS("设置", true),
    DETAIL("详情"),
    IMAGE("图片"),
    PLAYER("播放"),
    LIVE("直播"),
    MINE("我的");

    companion object {
        /** Tab 顺序（数字键 1..4 对应）。 */
        val TABS: List<TvPage> = listOf(HOME, CATEGORY, SEARCH, SETTINGS)
    }
}

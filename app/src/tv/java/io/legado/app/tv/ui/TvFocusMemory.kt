package io.legado.app.tv.ui

/**
 * 焦点记忆（纯 Kotlin）：按页面记录上次焦点元素的 tag，返回页面时恢复。
 *
 * Activity 侧通过 `View.findViewWithTag(tag)` 恢复；找不到时回落到页面首个可聚焦元素。
 */
class TvFocusMemory {

    private val memory = mutableMapOf<TvPage, String>()

    fun remember(page: TvPage, focusTag: String) {
        memory[page] = focusTag
    }

    fun recall(page: TvPage): String? = memory[page]

    fun clear(page: TvPage) {
        memory.remove(page)
    }
}

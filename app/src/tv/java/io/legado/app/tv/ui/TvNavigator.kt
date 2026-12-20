package io.legado.app.tv.ui

/**
 * TV 页面栈（纯 Kotlin，便于 JVM 单测）。
 *
 * 语义（tv-remote-interaction 为输入唯一权威）：
 * - 内容页 [push] 压栈；[pop] 逐级返回，栈底返回 false（由 Activity 决定「回首页/再按退出」）。
 * - Tab 切换用 [toTab]：清栈后只保留该 Tab，避免「返回」不断退回历史 Tab。
 */
class TvNavigator(initial: TvPage = TvPage.HOME) {

    private val stack = ArrayDeque<TvPage>()

    init {
        stack.addLast(if (initial.isTab) initial else TvPage.HOME)
    }

    fun current(): TvPage = stack.last()

    fun depth(): Int = stack.size

    /** 压栈；与栈顶相同则忽略（防空转）。 */
    fun push(page: TvPage) {
        if (page == current()) return
        stack.addLast(page)
    }

    /** 返回上一页；栈底返回 false。 */
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeLast()
        return true
    }

    /** 切 Tab：清栈重置为该 Tab（非 Tab 页忽略）。 */
    fun toTab(page: TvPage) {
        if (!page.isTab) return
        stack.clear()
        stack.addLast(page)
    }

    /** 长按返回：回首页；已在首页返回 false。 */
    fun backToHome(): Boolean {
        if (current() == TvPage.HOME) return false
        toTab(TvPage.HOME)
        return true
    }
}

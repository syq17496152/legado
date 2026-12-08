package io.legado.app.ui.book.read

/**
 * T1-04：阅读页底部弹窗计数与菜单显隐的判定。
 *
 * 修复前 `bottomDialog` 归零即无条件 `onMenuHide()`（子类据此恢复自动翻页），
 * 关掉「子弹窗」（如设置面板）会被当成关闭主菜单：菜单明明还开着，自动翻页却被恢复。
 *
 * 现在：
 * - 计数 >0 ⇒ 显示菜单；
 * - 仅「从 >0 归零」且菜单布局确实不可见（主菜单/搜索菜单都不在）时才隐藏菜单。
 */
object BottomDialogVisibilityPolicy {

    fun shouldShowMenu(prev: Int, current: Int): Boolean = current > 0

    fun shouldHideMenu(prev: Int, current: Int, menuLayoutVisible: Boolean): Boolean =
        prev > 0 && current == 0 && !menuLayoutVisible
}

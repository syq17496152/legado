package io.legado.app.ui.main.bookshelf

/**
 * CT-F-09 / 8F.8.1：书架长按编辑态（纯状态机，零 UI 依赖）。
 *
 * - `enter/exit` 只切换编辑态，退清空已选（避免误带出上次选择）；
 * - `toggle` 在非编辑态调用无效（返回自身），保证长按误触不改变选择；
 * - `selectAll` 只在编辑态生效，传入集合即「全选当前可见书」；
 * - `count` 供顶栏「已选 N」展示。
 */
data class BookshelfEditState(
    val editing: Boolean = false,
    val selectedIds: Set<Long> = emptySet()
) {

    val count: Int get() = selectedIds.size

    fun enter(): BookshelfEditState = copy(editing = true)

    fun exit(): BookshelfEditState = BookshelfEditState(editing = false, selectedIds = emptySet())

    fun toggle(bookId: Long): BookshelfEditState {
        if (!editing) return this
        val next = if (bookId in selectedIds) selectedIds - bookId else selectedIds + bookId
        return copy(selectedIds = next)
    }

    fun selectAll(bookIds: Collection<Long>): BookshelfEditState {
        if (!editing) return this
        return copy(selectedIds = bookIds.toSet())
    }
}

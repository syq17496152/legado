package io.legado.app.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** TvKeyRouter 按键语义单测（G-01 配对）。 */
class TvKeyRouterTest {

    @Test
    fun `返回键短按与长按区分`() {
        assertEquals(TvKeyAction.BACK, TvKeyRouter.route(TvKeyRouter.KEY_BACK, false).action)
        assertEquals(TvKeyAction.LONG_BACK, TvKeyRouter.route(TvKeyRouter.KEY_BACK, true).action)
    }

    @Test
    fun `数字键1到4映射Tab索引`() {
        val expected = listOf(0, 1, 2, 3)
        val keys = listOf(
            TvKeyRouter.KEY_1,
            TvKeyRouter.KEY_2,
            TvKeyRouter.KEY_3,
            TvKeyRouter.KEY_4
        )
        keys.forEachIndexed { i, key ->
            val result = TvKeyRouter.route(key, false)
            assertEquals(TvKeyAction.SWITCH_TAB, result.action)
            assertEquals(expected[i], result.tabIndex)
        }
    }

    @Test
    fun `确认键映射CONFIRM`() {
        assertEquals(TvKeyAction.CONFIRM, TvKeyRouter.route(TvKeyRouter.KEY_DPAD_CENTER, false).action)
        assertEquals(TvKeyAction.CONFIRM, TvKeyRouter.route(TvKeyRouter.KEY_ENTER, false).action)
    }

    @Test
    fun `方向键交给焦点系统`() {
        listOf(19, 20, 21, 22).forEach { key ->
            assertEquals(TvKeyAction.NONE, TvKeyRouter.route(key, false).action)
        }
    }
}

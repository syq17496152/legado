package io.legado.app.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvNavigator 栈语义单测（G-01 配对）。 */
class TvNavigatorTest {

    @Test
    fun `初始为首页且深度为1`() {
        val nav = TvNavigator()
        assertEquals(TvPage.HOME, nav.current())
        assertEquals(1, nav.depth())
    }

    @Test
    fun `内容页压栈与逐级返回`() {
        val nav = TvNavigator()
        nav.push(TvPage.DETAIL)
        nav.push(TvPage.PLAYER)
        assertEquals(TvPage.PLAYER, nav.current())
        assertEquals(3, nav.depth())

        assertTrue(nav.pop())
        assertEquals(TvPage.DETAIL, nav.current())
        assertTrue(nav.pop())
        assertEquals(TvPage.HOME, nav.current())
        assertFalse("栈底返回 false", nav.pop())
    }

    @Test
    fun `重复压栈同页被忽略`() {
        val nav = TvNavigator()
        nav.push(TvPage.DETAIL)
        nav.push(TvPage.DETAIL)
        assertEquals(2, nav.depth())
    }

    @Test
    fun `切 Tab 清栈且非 Tab 页被忽略`() {
        val nav = TvNavigator()
        nav.push(TvPage.DETAIL)
        nav.toTab(TvPage.CATEGORY)
        assertEquals(TvPage.CATEGORY, nav.current())
        assertEquals(1, nav.depth())

        nav.toTab(TvPage.DETAIL)
        assertEquals("非 Tab 页不应改变当前页", TvPage.CATEGORY, nav.current())
    }

    @Test
    fun `长按返回回首页且首页返回 false`() {
        val nav = TvNavigator(TvPage.SETTINGS)
        assertTrue(nav.backToHome())
        assertEquals(TvPage.HOME, nav.current())
        assertFalse(nav.backToHome())
    }
}

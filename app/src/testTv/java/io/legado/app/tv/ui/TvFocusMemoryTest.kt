package io.legado.app.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TvFocusMemory 单测（G-01 配对）。 */
class TvFocusMemoryTest {

    @Test
    fun `按页面记忆与恢复焦点`() {
        val memory = TvFocusMemory()
        memory.remember(TvPage.HOME, "hero:1")
        memory.remember(TvPage.CATEGORY, "chip:2")
        assertEquals("hero:1", memory.recall(TvPage.HOME))
        assertEquals("chip:2", memory.recall(TvPage.CATEGORY))
        assertNull(memory.recall(TvPage.SEARCH))
    }

    @Test
    fun `清除后不再恢复`() {
        val memory = TvFocusMemory()
        memory.remember(TvPage.HOME, "hero:1")
        memory.clear(TvPage.HOME)
        assertNull(memory.recall(TvPage.HOME))
    }
}

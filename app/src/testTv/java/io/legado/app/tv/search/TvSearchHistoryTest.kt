package io.legado.app.tv.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvSearchHistory 单测（G-01 配对）：去重/最近优先/上限/清空。 */
class TvSearchHistoryTest {

    private fun history(initial: List<String> = emptyList()): Pair<TvSearchHistory, MutableList<String>> {
        val store = initial.toMutableList()
        val h = TvSearchHistory(load = { store.toList() }, save = { store.clear(); store.addAll(it) })
        return h to store
    }

    @Test
    fun `最近优先且大小写去重`() {
        val (h, store) = history()
        h.add("Movie")
        h.add("movie")
        h.add("新闻")
        assertEquals(listOf("新闻", "movie"), store)
        assertEquals(listOf("新闻", "movie"), h.list())
    }

    @Test
    fun `超过上限截断最旧`() {
        val (h, _) = history()
        (1..25).forEach { h.add("k$it") }
        val list = h.list()
        assertEquals(20, list.size)
        assertEquals("k25", list.first())
        assertTrue("k5" !in list)
    }

    @Test
    fun `空关键词不写入`() {
        val (h, store) = history()
        h.add("   ")
        assertTrue(store.isEmpty())
    }

    @Test
    fun `清空后为空`() {
        val (h, store) = history(listOf("a", "b"))
        assertEquals(emptyList<String>(), h.clear())
        assertTrue(store.isEmpty())
    }
}

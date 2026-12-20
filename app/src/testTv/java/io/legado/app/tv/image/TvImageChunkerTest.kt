package io.legado.app.tv.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvImageChunker 单测（G-01 配对）。 */
class TvImageChunkerTest {

    @Test
    fun `不超过上限为单块`() {
        assertEquals(listOf(0 until 3000), TvImageChunker.split(3000))
    }

    @Test
    fun `恰好两块且全覆盖`() {
        val ranges = TvImageChunker.split(8192)
        assertEquals(2, ranges.size)
        assertEquals(0, ranges.first().first)
        assertEquals(8191, ranges.last().last)
        assertTrue("覆盖不得有空洞", ranges.zipWithNext().all { (a, b) -> a.last + 1 == b.first })
    }

    @Test
    fun `超长图按上限均分`() {
        val ranges = TvImageChunker.split(10000)
        assertEquals(3, ranges.size)
        assertTrue("每块不超过 4096", ranges.all { it.last - it.first + 1 <= TvImageChunker.MAX_CHUNK_PX })
        assertEquals(9999, ranges.last().last)
    }

    @Test
    fun `非法高度返回空`() {
        assertTrue(TvImageChunker.split(0).isEmpty())
        assertTrue(TvImageChunker.split(-10).isEmpty())
    }
}

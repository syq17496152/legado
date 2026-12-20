package io.legado.app.tv.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvRequestDeduplicator 单测（G-01 配对）。 */
class TvRequestDeduplicatorTest {

    @Test
    fun `首次为true重复为false`() {
        val dedup = TvRequestDeduplicator()
        assertTrue(dedup.firstSeen("r1", 1_000))
        assertFalse(dedup.firstSeen("r1", 1_001))
    }

    @Test
    fun `过期后同一requestId可再次执行`() {
        val dedup = TvRequestDeduplicator(ttlMs = 1_000)
        assertTrue(dedup.firstSeen("r1", 1_000))
        assertTrue("TTL 过期后允许重试", dedup.firstSeen("r1", 2_001))
    }

    @Test
    fun `容量上限淘汰最旧`() {
        val dedup = TvRequestDeduplicator(max = 2)
        dedup.firstSeen("r1", 1_000)
        dedup.firstSeen("r2", 1_001)
        dedup.firstSeen("r3", 1_002)
        assertEquals(2, dedup.size())
        assertTrue("最旧的已被淘汰，可重新执行", dedup.firstSeen("r1", 1_003))
    }
}

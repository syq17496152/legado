package io.legado.app.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TvPlaybackFallback 单测（G-01 配对）。 */
class TvPlaybackFallbackTest {

    @Test
    fun `单线路按硬解软解降分辨率降级`() {
        val fallback = TvPlaybackFallback(1)
        assertEquals(TvPlaybackStrategy.HARDWARE, fallback.current().strategy)
        assertEquals(TvPlaybackStrategy.SOFTWARE, fallback.onFailure()?.strategy)
        assertEquals(TvPlaybackStrategy.LOWER_RESOLUTION, fallback.onFailure()?.strategy)
        assertNull("单线路耗尽后不再有尝试", fallback.onFailure())
    }

    @Test
    fun `线路耗尽后换线路并回到硬解`() {
        val fallback = TvPlaybackFallback(2)
        fallback.onFailure() // SOFTWARE
        fallback.onFailure() // LOWER_RESOLUTION
        val next = fallback.onFailure()
        assertEquals("换线路", 1, next?.lineIndex)
        assertEquals("新线路回到硬解", TvPlaybackStrategy.HARDWARE, next?.strategy)
    }

    @Test
    fun `线路数下限为1`() {
        val fallback = TvPlaybackFallback(0)
        assertEquals(0, fallback.current().lineIndex)
        fallback.onFailure()
        fallback.onFailure()
        assertNull(fallback.onFailure())
    }

    @Test
    fun `重置回到首线路硬解`() {
        val fallback = TvPlaybackFallback(3)
        fallback.onFailure()
        fallback.reset()
        assertEquals(0, fallback.current().lineIndex)
        assertEquals(TvPlaybackStrategy.HARDWARE, fallback.current().strategy)
    }
}

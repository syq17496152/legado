package io.legado.app.tv.ui.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TvLivePage 结构契约测试（G-01 配对）。 */
class TvLivePageContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/ui/live/TvLivePage.kt").readText()
    }

    @Test
    fun `颜色必须走 token`() {
        assertFalse(Regex("0x[0-9A-Fa-f]{8}").containsMatchIn(source))
        assertTrue(source.contains("R.color.tv_"))
    }

    @Test
    fun `EPG 缺失必须显示正在直播`() {
        assertTrue(source.contains("正在直播"))
    }

    @Test
    fun `频道项必须可聚焦可播放`() {
        assertTrue(source.contains("isFocusable = true"))
        assertTrue(source.contains("setOnClickListener { onPlay(channel) }"))
        assertTrue("空态引导", source.contains("请在手机上推送"))
    }
}

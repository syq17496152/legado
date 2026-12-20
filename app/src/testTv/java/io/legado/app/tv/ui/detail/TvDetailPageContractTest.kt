package io.legado.app.tv.ui.detail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TvDetailPage 结构契约测试（G-01 配对）。 */
class TvDetailPageContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/ui/detail/TvDetailPage.kt").readText()
    }

    @Test
    fun `颜色必须走 token`() {
        assertFalse(Regex("0x[0-9A-Fa-f]{8}").containsMatchIn(source))
        assertTrue(source.contains("R.color.tv_"))
    }

    @Test
    fun `必须覆盖加载失败与空目录三态`() {
        assertTrue(source.contains("fun showLoading("))
        assertTrue(source.contains("fun showError("))
        assertTrue(source.contains("暂无目录"))
    }

    @Test
    fun `选集必须可聚焦并可点击`() {
        assertTrue(source.contains("isFocusable = true"))
        assertTrue(source.contains("setOnClickListener { onEpisode(episode) }"))
        assertTrue("选集网格每行 6 个", source.contains("COLUMNS = 6"))
    }
}

package io.legado.app.tv.ui.image

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TvImageReaderPage 结构契约测试（G-01 配对）。 */
class TvImageReaderPageContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/ui/image/TvImageReaderPage.kt").readText()
    }

    @Test
    fun `颜色必须走 token`() {
        assertFalse(Regex("0x[0-9A-Fa-f]{8}").containsMatchIn(source))
        assertTrue(source.contains("R.color.tv_"))
    }

    @Test
    fun `必须限制解码尺寸并分页指示`() {
        assertTrue("限制解码宽度", source.contains("override(TARGET_WIDTH)"))
        assertTrue("分页指示", source.contains("\${index + 1}/"))
    }

    @Test
    fun `必须覆盖加载失败与页码态`() {
        assertTrue(source.contains("fun showError("))
        assertTrue(source.contains("图片加载失败"))
    }
}

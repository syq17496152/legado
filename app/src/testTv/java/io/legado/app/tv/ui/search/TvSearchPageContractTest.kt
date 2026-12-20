package io.legado.app.tv.ui.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TvSearchPage 结构契约测试（G-01 配对）。 */
class TvSearchPageContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/ui/search/TvSearchPage.kt").readText()
    }

    @Test
    fun `颜色必须走 token`() {
        assertFalse(Regex("0x[0-9A-Fa-f]{8}").containsMatchIn(source))
        assertTrue(source.contains("R.color.tv_"))
    }

    @Test
    fun `必须以手机扫码输入为主路径`() {
        assertTrue("主路径提示必须存在", source.contains("请用手机扫码输入"))
    }

    @Test
    fun `必须覆盖空结果与失败源提示`() {
        assertTrue(source.contains("没有找到相关内容"))
        assertTrue(source.contains("个源失败"))
        assertTrue(source.contains("fun showError("))
    }
}

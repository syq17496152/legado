package io.legado.app.tv.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TvHomeViews 结构契约测试（G-01 配对）。
 *
 * View 组件不可 JVM 实例化，守护其关键契约：
 * 颜色必须走 token、卡片必须有焦点态、首页必须有空态引导、封面必须有占位。
 */
class TvHomeViewsContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/ui/home/TvHomeViews.kt").readText()
    }

    @Test
    fun `颜色必须走 token 禁止硬编码`() {
        assertFalse("不得出现裸 ARGB", Regex("0x[0-9A-Fa-f]{8}").containsMatchIn(source))
        assertTrue(source.contains("R.color.tv_"))
    }

    @Test
    fun `卡片焦点态必须缩放并描边`() {
        assertTrue("焦点时必须有缩放动画", source.contains("scaleX("))
        assertTrue("焦点描边必须用 focus_ring token", source.contains("tv_focus_ring"))
    }

    @Test
    fun `首页必须提供空态与推送引导`() {
        assertTrue(source.contains("fun showEmpty("))
        assertTrue("空态需引导手机推送", source.contains("请在你的手机上推送") || source.contains("请在手机上推送"))
    }

    @Test
    fun `封面空时必须占位`() {
        assertTrue("空封面走占位色", source.contains("placeholderColor("))
        assertTrue("占位需可读描述", source.contains("contentDescription"))
    }
}

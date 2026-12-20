package io.legado.app.tv.ui.search

import org.junit.Assert.assertTrue
import org.junit.Test

/** TvSearchIdleText 单测（G-01 配对）：空闲态文案包含输入地址/历史/清空提示。 */
class TvSearchIdleTextTest {

    @Test
    fun `有地址时展示手机入口与最近搜索`() {
        val text = TvSearchIdleText.build(listOf("电影", "新闻"), "http://192.168.1.9:1122/tv/search/session?sid=x")
        assertTrue(text.contains("手机浏览器访问"))
        assertTrue(text.contains("sid=x"))
        assertTrue(text.contains("最近搜索：电影 · 新闻"))
        assertTrue(text.contains("历史 2 条"))
        assertTrue(text.contains("数字键 0 清空"))
    }

    @Test
    fun `无地址时提示启动 Web 服务`() {
        val text = TvSearchIdleText.build(emptyList(), "")
        assertTrue(text.contains("启动 Web 服务"))
        assertTrue(text.contains("历史 0 条"))
    }
}

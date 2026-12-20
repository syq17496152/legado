package io.legado.app.tv.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TvSourceKernel 结构契约测试（G-01 配对）。
 *
 * Kernel 依赖 appDb / 网络，不可 JVM 实例化；守护其「复用既有引擎 + 统一归一化 + 双通道」契约。
 */
class TvSourceKernelContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/data/TvSourceKernel.kt").readText()
    }

    @Test
    fun `必须复用既有规则引擎而不自建解析`() {
        assertTrue("书源探索走 WebBook", source.contains("WebBook.exploreBookAwait("))
        assertTrue("书源搜索走 WebBook", source.contains("WebBook.searchBookAwait("))
        assertTrue("订阅源走 Rss.getArticlesAwait", source.contains("Rss.getArticlesAwait("))
    }

    @Test
    fun `输出必须经 TvItemMapper 归一化`() {
        assertTrue(source.contains("TvItemMapper.fromBook("))
        assertTrue(source.contains("TvItemMapper.fromRss("))
    }

    @Test
    fun `键空间先书源后订阅源且限幅`() {
        val bookIndex = source.indexOf("getBookSource(")
        val rssIndex = source.indexOf("RssSourceKernel.source(")
        assertTrue("必须先查书源", bookIndex in 1 until rssIndex)
        assertTrue("数量必须限幅", source.contains("coerceIn(1, 100)"))
    }
}

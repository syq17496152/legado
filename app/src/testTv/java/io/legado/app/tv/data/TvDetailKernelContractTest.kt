package io.legado.app.tv.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TvDetailKernel 结构契约测试（G-01 配对）。 */
class TvDetailKernelContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/data/TvDetailKernel.kt").readText()
    }

    @Test
    fun `详情链路必须复用既有引擎并落库`() {
        assertTrue("必须调用 getBookInfoAwait", source.contains("WebBook.getBookInfoAwait("))
        assertTrue("必须调用 saveBook 供播放器使用", source.contains("BookKernel.saveBook("))
        assertTrue("必须调用 getChapterListAwait", source.contains("WebBook.getChapterListAwait("))
    }

    @Test
    fun `选集必须映射章节字段`() {
        assertTrue(source.contains("TvEpisode(it.index, it.title, it.url)"))
    }

    @Test
    fun `媒体类型由书籍类型判定`() {
        assertTrue(source.contains("info.isVideo"))
        assertTrue(source.contains("TvMediaType.VIDEO"))
        assertTrue(source.contains("TvMediaType.IMAGE"))
    }
}

package io.legado.app.tv.ui.category

import io.legado.app.model.tv.TvChannelSource
import org.junit.Assert.assertEquals
import org.junit.Test

/** TvCategoryQuery 单测（G-01 配对）：分类筛选的源作用域。 */
class TvCategoryQueryTest {

    private val sources = listOf(
        TvChannelSource(sourceKey = "s1", kinds = listOf("电影", "电视剧")),
        TvChannelSource(sourceKey = "s2", kinds = emptyList()),
        TvChannelSource(sourceKey = "s3", kinds = listOf("综艺"))
    )

    @Test
    fun `全部保留原始源配置`() {
        assertEquals(sources, TvCategoryQuery.scopeSources(sources, TvCategoryPage.FILTER_ALL))
    }

    @Test
    fun `具体分类只保留匹配或未限定的源`() {
        val scoped = TvCategoryQuery.scopeSources(sources, "电影")
        assertEquals(listOf("s1", "s2"), scoped.map { it.sourceKey })
        assertEquals(listOf("电影"), scoped[0].kinds)
        // 未限定分类的源被限定为当前分类
        assertEquals(listOf("电影"), scoped[1].kinds)
    }

    @Test
    fun `未限定分类的源在任意分类下都参与（并限定为该分类）`() {
        val scoped = TvCategoryQuery.scopeSources(sources, "纪录片")
        assertEquals(listOf("s2"), scoped.map { it.sourceKey })
        assertEquals(listOf("纪录片"), scoped.single().kinds)
    }
}

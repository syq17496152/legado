package io.legado.app.tv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** TvSearchSourceScope 单测（G-01 配对）：搜索范围合并去重。 */
class TvSearchSourceScopeTest {

    @Test
    fun `书源与订阅源合并并去重`() {
        assertEquals(
            listOf("b1", "b2", "r1"),
            TvSearchSourceScope.merge(listOf("b1", "b2"), listOf("r1", "b1"))
        )
    }

    @Test
    fun `空输入返回空`() {
        assertEquals(emptyList<String>(), TvSearchSourceScope.merge(emptyList(), emptyList()))
    }
}

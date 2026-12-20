package io.legado.app.tv.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvPushKernel 单测（G-01 配对；覆盖类型白名单/去重/统计）。 */
class TvPushKernelTest {

    private fun item(key: String, type: Int) = TvPushItem(key = key, type = type)

    @Test
    fun `书源只接受图片2与视频4`() {
        val plan = TvPushKernel.plan(
            TvPushKind.BOOK,
            listOf(item("a", 2), item("b", 4), item("c", 0), item("d", 1)),
            emptySet()
        )
        assertEquals(listOf("a", "b"), plan.accepted.map { it.key })
        assertEquals(2, plan.skippedType)
    }

    @Test
    fun `订阅源接受0-1-2`() {
        val plan = TvPushKernel.plan(
            TvPushKind.RSS,
            listOf(item("a", 0), item("b", 1), item("c", 2), item("d", 9)),
            emptySet()
        )
        assertEquals(3, plan.acceptedCount)
        assertEquals(1, plan.skippedType)
    }

    @Test
    fun `批次内重复与已存在源均计为重复`() {
        val plan = TvPushKernel.plan(
            TvPushKind.BOOK,
            listOf(item("a", 2), item("a", 2), item("b", 4)),
            setOf("b")
        )
        assertEquals(listOf("a"), plan.accepted.map { it.key })
        assertEquals(2, plan.duplicated)
    }

    @Test
    fun `空键计为非法`() {
        val plan = TvPushKernel.plan(TvPushKind.BOOK, listOf(item("  ", 2), item("a", 2)), emptySet())
        assertEquals(1, plan.invalid)
        assertEquals(1, plan.acceptedCount)
    }

    @Test
    fun `空批次返回空计划`() {
        val plan = TvPushKernel.plan(TvPushKind.RSS, emptyList(), emptySet())
        assertTrue(plan.accepted.isEmpty())
        assertEquals(0, plan.skippedType + plan.duplicated + plan.invalid)
    }
}

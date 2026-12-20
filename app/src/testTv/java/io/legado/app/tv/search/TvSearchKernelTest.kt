package io.legado.app.tv.search

import io.legado.app.model.tv.TvMediaItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvSearchKernel / TvSearchDebounce 单测（G-01 配对；覆盖防抖/超时/去重/分组）。 */
class TvSearchKernelTest {

    private class FakePort(
        private val behavior: suspend (String, String) -> List<TvMediaItem>
    ) : TvSearchPort {
        val calls = mutableListOf<String>()
        override suspend fun search(sourceKey: String, keyword: String, limit: Int): List<TvMediaItem> {
            calls += "$sourceKey:$keyword"
            return behavior(sourceKey, keyword)
        }
    }

    private fun item(id: String, sourceKey: String) =
        TvMediaItem(id = id, title = "t-$id", sourceKey = sourceKey)

    @Test
    fun `300ms 窗口内不触发 到期后触发`() {
        val debounce = TvSearchDebounce(300)
        debounce.onInput(1_000)
        assertFalse("窗口内不应执行", debounce.shouldRun(1_200))
        assertTrue("窗口到期应执行", debounce.shouldRun(1_300))
    }

    @Test
    fun `空关键词不发起请求`() = runTest {
        val port = FakePort { _, _ -> error("不应调用") }
        val result = TvSearchKernel(port).search("   ", listOf("s1"))
        assertTrue(result.groups.isEmpty())
        assertEquals(0, port.calls.size)
    }

    @Test
    fun `跨源按 id 去重且按命中数降序分组`() = runTest {
        val port = FakePort { sourceKey, _ ->
            if (sourceKey == "s1") listOf(item("x", "s1"), item("y", "s1")) else listOf(item("x", "s2"))
        }
        val result = TvSearchKernel(port).search("剧", listOf("s1", "s2"))
        assertEquals(2, result.totalCount)
        assertEquals("s1", result.groups.first().sourceKey)
        assertTrue(result.failedSources.isEmpty())
    }

    @Test
    fun `单源超时不影响其他源`() = runTest {
        val port = FakePort { sourceKey, _ ->
            if (sourceKey == "slow") {
                delay(10_000)
                listOf(item("late", sourceKey))
            } else {
                listOf(item("ok", sourceKey))
            }
        }
        val result = TvSearchKernel(port, timeoutMs = 500).search("剧", listOf("slow", "fast"))
        assertEquals(1, result.totalCount)
        assertEquals("fast", result.groups.single().sourceKey)
        assertEquals(listOf("slow"), result.failedSources)
    }

    @Test
    fun `全部失败返回空分组与失败清单`() = runTest {
        val port = FakePort { _, _ -> throw IllegalStateException("boom") }
        val result = TvSearchKernel(port).search("剧", listOf("s1", "s2"))
        assertEquals(0, result.totalCount)
        assertEquals(setOf("s1", "s2"), result.failedSources.toSet())
    }

    @Test
    fun `limit 原样透传给源`() = runTest {
        var received = -1
        val port = object : TvSearchPort {
            override suspend fun search(sourceKey: String, keyword: String, limit: Int): List<TvMediaItem> {
                received = limit
                return listOf(item("a", sourceKey))
            }
        }
        TvSearchKernel(port).search("剧", listOf("s1"), limit = 7)
        assertEquals(7, received)
    }
}

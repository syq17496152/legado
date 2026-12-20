package io.legado.app.tv.data

import io.legado.app.model.tv.TvChannel
import io.legado.app.model.tv.TvChannelSource
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.model.tv.TvMergeMode
import io.legado.app.model.tv.TvMergePolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvHomeKernel 单测（G-01 配对；覆盖并发/超时隔离/混排/缓存）。 */
class TvHomeKernelTest {

    private class FakeLoader(
        private val behavior: suspend (String) -> List<TvMediaItem>
    ) : TvSourceLoader {
        val calls = mutableListOf<String>()
        override suspend fun load(sourceKey: String, kinds: List<String>, limit: Int): List<TvMediaItem> {
            calls += sourceKey
            return behavior(sourceKey)
        }
    }

    private fun channel(
        id: String = "c1",
        limit: Int = 30,
        merge: String = "interleave",
        sources: List<TvChannelSource> = listOf(
            TvChannelSource(sourceKey = "s1", limit = 10),
            TvChannelSource(sourceKey = "s2", limit = 10)
        )
    ) = TvChannel(id = id, title = "频道", limit = limit, merge = merge, sources = sources)

    private fun item(id: String, sourceKey: String) =
        TvMediaItem(id = id, title = "t-$id", sourceKey = sourceKey)

    @Test
    fun `双源成功按交错混排`() = runTest {
        val loader = FakeLoader { key ->
            if (key == "s1") listOf(item("a1", key), item("a2", key)) else listOf(item("b1", key))
        }
        val result = TvHomeKernel(loader).load(channel())
        assertEquals(listOf("a1", "b1", "a2"), result.items.map { it.id })
        assertTrue(result.failedSources.isEmpty())
    }

    @Test
    fun `单源超时不影响其他源`() = runTest {
        val loader = FakeLoader { key ->
            if (key == "s1") {
                delay(10_000)
                listOf(item("late", key))
            } else {
                listOf(item("ok", key))
            }
        }
        val result = TvHomeKernel(loader, timeoutMs = 1_000).load(channel())
        assertEquals(listOf("ok"), result.items.map { it.id })
        assertEquals(listOf("s1"), result.failedSources)
    }

    @Test
    fun `limit 截断生效`() = runTest {
        val loader = FakeLoader { key -> (1..20).map { item("$key-$it", key) } }
        val result = TvHomeKernel(loader).load(channel(limit = 5))
        assertEquals(5, result.items.size)
    }

    @Test
    fun `缓存命中不再调用源`() = runTest {
        val loader = FakeLoader { key -> listOf(item("$key-1", key)) }
        val kernel = TvHomeKernel(loader)
        val first = kernel.load(channel(), now = 1_000)
        val callsAfterFirst = loader.calls.size
        val second = kernel.load(channel(), now = 2_000)
        assertEquals(callsAfterFirst, loader.calls.size)
        assertTrue(second.fromCache)
        assertEquals(first.items.map { it.id }, second.items.map { it.id })
    }

    @Test
    fun `缓存过期后重新加载`() = runTest {
        val loader = FakeLoader { key -> listOf(item("$key-1", key)) }
        val kernel = TvHomeKernel(loader, cacheTtlMs = 1_000)
        kernel.load(channel(), now = 1_000)
        val sizeBefore = loader.calls.size
        kernel.load(channel(), now = 10_000)
        assertTrue("过期后必须重查", loader.calls.size > sizeBefore)
    }

    @Test
    fun `全失败返回空且列出全部失败源`() = runTest {
        val loader = FakeLoader { throw IllegalStateException("boom") }
        val result = TvHomeKernel(loader).load(channel())
        assertTrue(result.items.isEmpty())
        assertEquals(setOf("s1", "s2"), result.failedSources.toSet())
    }

    @Test
    fun `单源抛异常不影响其他源`() = runTest {
        val loader = FakeLoader { key ->
            if (key == "s1") throw IllegalStateException("boom") else listOf(item("ok", key))
        }
        val result = TvHomeKernel(loader).load(channel())
        assertEquals(listOf("ok"), result.items.map { it.id })
        assertEquals(listOf("s1"), result.failedSources)
    }

    @Test
    fun `concat 策略按源顺序拼接`() = runTest {
        val loader = FakeLoader { key ->
            if (key == "s1") listOf(item("a1", key), item("a2", key)) else listOf(item("b1", key))
        }
        val result = TvHomeKernel(loader).load(channel(merge = "concat"))
        assertEquals(listOf("a1", "a2", "b1"), result.items.map { it.id })
    }
}

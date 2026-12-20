package io.legado.app.tv.search

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvSearchSessionHub 单测（G-01 配对）：会话生命周期 / 先提交后轮询 / 一次性消费 / 超时。 */
class TvSearchSessionHubTest {

    @Test
    fun `新会话覆盖旧会话`() = runTest {
        val first = TvSearchSessionHub.issue(1_000)
        val second = TvSearchSessionHub.issue(2_000)
        assertFalse(TvSearchSessionHub.hasSession(first))
        assertTrue(TvSearchSessionHub.hasSession(second))
        TvSearchSessionHub.close(second)
    }

    @Test
    fun `手机先提交后 TV 立即取回且只消费一次`() = runTest {
        val sid = TvSearchSessionHub.issue()
        assertTrue(TvSearchSessionHub.submit(sid, "  电影  "))
        assertEquals("电影", TvSearchSessionHub.await(sid, 1_000))
        assertNull("同一关键词不得重复消费", TvSearchSessionHub.await(sid, 100))
        TvSearchSessionHub.close(sid)
    }

    @Test
    fun `TV 先轮询手机后提交可被唤醒`() = runTest {
        val sid = TvSearchSessionHub.issue()
        val poll = async { TvSearchSessionHub.await(sid, 2_000) }
        delay(50)
        assertTrue(TvSearchSessionHub.submit(sid, "纪录片"))
        assertEquals("纪录片", poll.await())
        TvSearchSessionHub.close(sid)
    }

    @Test
    fun `无效会话拒绝提交且轮询返回 null`() = runTest {
        assertFalse(TvSearchSessionHub.submit("nope", "x"))
        assertNull(TvSearchSessionHub.await("nope", 100))
    }

    @Test
    fun `空关键词不提交`() = runTest {
        val sid = TvSearchSessionHub.issue()
        assertFalse(TvSearchSessionHub.submit(sid, "   "))
        TvSearchSessionHub.close(sid)
    }
}

package io.legado.app.tv.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvPairState 单测（G-01 配对；覆盖 TTL/一次性/重发）。 */
class TvPairStateTest {

    @Test
    fun `生成后可用且为6位数字`() {
        val state = TvPairState()
        val code = state.issue(1_000)
        assertTrue(code.matches(Regex("\\d{6}")))
        assertEquals(code, state.current(1_000))
    }

    @Test
    fun `过期后不可用`() {
        val state = TvPairState(ttlMs = 1_000)
        state.issue(1_000)
        assertNull("超过 TTL 必须失效", state.current(2_001))
        assertFalse(state.consume("123456", 2_001))
    }

    @Test
    fun `错误码不消费`() {
        val state = TvPairState(generator = { "654321" })
        state.issue(1_000)
        assertFalse(state.consume("123456", 1_000))
        assertEquals("错误输入不应使有效码失效", "654321", state.current(1_000))
    }

    @Test
    fun `正确码一次性消费`() {
        val state = TvPairState(generator = { "111222" })
        state.issue(1_000)
        assertTrue(state.consume("111222", 1_000))
        assertFalse("同一码不可二次使用", state.consume("111222", 1_000))
    }

    @Test
    fun `重新生成使旧码失效`() {
        var seq = 0
        val state = TvPairState(generator = { if (seq++ == 0) "111111" else "222222" })
        state.issue(1_000)
        state.issue(2_000)
        assertFalse(state.consume("111111", 2_000))
        assertTrue(state.consume("222222", 2_000))
    }

    @Test
    fun `主动撤销后不可用`() {
        val state = TvPairState(generator = { "333333" })
        state.issue(1_000)
        state.revoke()
        assertNull(state.current(1_000))
    }
}

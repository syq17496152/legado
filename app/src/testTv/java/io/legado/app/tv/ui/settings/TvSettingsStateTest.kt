package io.legado.app.tv.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TvSettingsState 单测（G-01 配对）。 */
class TvSettingsStateTest {

    @Test
    fun `接收推送默认开启且可切换`() {
        val state = TvSettingsState()
        assertTrue(state.pushEnabled)
        assertTrue("PUSH 项应被处理", state.toggle(TvSettingItem.PUSH))
        assertFalse(state.pushEnabled)
        assertEquals("已关闭", state.describe(TvSettingItem.PUSH))
        assertTrue(state.toggle(TvSettingItem.PUSH))
        assertEquals("已开启", state.describe(TvSettingItem.PUSH))
    }

    @Test
    fun `非开关项不改变状态`() {
        val state = TvSettingsState()
        listOf(TvSettingItem.REMOTE_HELP, TvSettingItem.DIAG, TvSettingItem.ABOUT, TvSettingItem.EXIT)
            .forEach { item ->
                assertFalse("$item 不应被 toggle 处理", state.toggle(item))
            }
        assertTrue(state.pushEnabled)
    }

    @Test
    fun `初始关闭可恢复`() {
        val state = TvSettingsState(initialPushEnabled = false)
        assertFalse(state.pushEnabled)
        assertEquals("已关闭", state.describe(TvSettingItem.PUSH))
    }
}

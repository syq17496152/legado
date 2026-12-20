package io.legado.app.tv.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TvMainActivity 结构契约测试（G-01 配对）。
 *
 * Activity 本身不可 JVM 实例化（依赖 Android 运行时），但其**接线契约**可静态守护：
 * 任一契约被破坏（改走裸按键码、去掉二次返回窗口、颜色硬编码、焦点记忆未接线）都会让本用例变红。
 */
class TvMainActivityContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/ui/TvMainActivity.kt").readText()
    }

    @Test
    fun `按键语义必须委托 TvKeyRouter`() {
        assertTrue("按键路由必须调用 TvKeyRouter.route", source.contains("TvKeyRouter.route("))
        assertTrue("必须处理数字键切 Tab", source.contains("TvKeyAction.SWITCH_TAB"))
        assertTrue("必须处理长按返回", source.contains("TvKeyAction.LONG_BACK"))
    }

    @Test
    fun `首页二次返回退出窗口固定2秒`() {
        assertTrue(
            "二次返回窗口必须为 2000ms",
            source.contains("DOUBLE_BACK_WINDOW_MS = 2000L")
        )
        assertTrue("必须存在 finish() 退出路径", source.contains("finish()"))
    }

    @Test
    fun `Tab 顺序与数字键映射同源`() {
        assertTrue("Tab 必须取自 TvPage.TABS", source.contains("TvPage.TABS"))
        assertTrue("初始焦点必须落在首个 Tab", source.contains("tabViews.first().requestFocus()"))
    }

    @Test
    fun `焦点记忆必须真实接线`() {
        assertTrue("切页前必须记忆焦点", source.contains("focusMemory.remember("))
        assertTrue("渲页后必须恢复焦点", source.contains("focusMemory.recall("))
    }

    @Test
    fun `颜色必须走 token 禁止硬编码`() {
        val hexPattern = Regex("0x[0-9A-Fa-f]{8}")
        assertFalse("TV Activity 不得出现裸 ARGB 色值", hexPattern.containsMatchIn(source))
        assertTrue("必须引用 tv_colors token", source.contains("R.color.tv_"))
    }

    @Test
    fun `设置最小集必须持久化接收推送开关`() {
        assertTrue("设置项必须由 TvSettingItem 提供", source.contains("TvSettingItem.values()"))
        assertTrue("开关状态键必须为 push_enabled", source.contains("PREF_PUSH_ENABLED"))
        assertTrue("切换后必须写回 SharedPreferences", source.contains("putBoolean(PREF_PUSH_ENABLED"))
    }
}

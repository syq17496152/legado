package io.legado.app.ui.widget.preview

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * C1b · `@Preview` 目录的**真实渲染**证据（Roborazzi，无需 Android Studio Preview 通道）。
 *
 * 为什么必须渲染而不是只编译：`@Preview` 只声明不渲染时，「12×8 态里到底有没有被裁切」无人可知；
 * 这里把 12 个样本在 **昼/夜 × 竖/横 4 态** 下逐一落成 PNG（`build/outputs/roborazzi/preview-*.png`），
 * 尺寸 >1KB 才算真的画出来了。8 态中的「字号 1.3×」「英文」两维由 [UiPreviewCatalog.states] 声明，
 * 其中英文维度已由 C2 的 `ScreenshotMatrixTest` 覆盖真实长文案（此处不重复出图）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class PreviewCatalogRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderAll(state: String) {
        // 注意：`setContent` 每个测试只能调用一次（第二次会抛 IllegalStateException），
        // 故用同一份 content 索引切换样本，而不是循环重设内容。
        var current by mutableStateOf(0)
        composeRule.setContent {
            Stage { UiPreviewCatalog.entries[current].second() }
        }
        UiPreviewCatalog.entries.indices.forEach { index ->
            composeRule.runOnIdle { current = index }
            val name = UiPreviewCatalog.entries[index].first
            val out = "build/outputs/roborazzi/preview-$state-${index + 1}-$name.png"
            composeRule.onRoot().captureRoboImage(out)
            val file = File(out)
            assertTrue("预览出图缺失：$out", file.isFile)
            assertTrue("预览出图为空（<$out> 仅 ${file.length()}B）", file.length() > 1_000)
        }
    }

    @Test
    fun dayPortrait() = renderAll("day")

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun nightPortrait() = renderAll("night")

    @Test
    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    fun dayLandscape() = renderAll("day-land")

    @Test
    @Config(qualifiers = "w891dp-h411dp-night-xxhdpi")
    fun nightLandscape() = renderAll("night-land")

    @Test
    fun catalogDeclaresTwelveByEightStates() {
        assertEquals("目录必须恰好 12 个规格样本", 12, UiPreviewCatalog.entries.size)
        assertEquals("状态矩阵必须恰好 8 态", 8, UiPreviewCatalog.states.size)
        assertEquals(
            "样本名不得重复（否则出图会互相覆盖）",
            UiPreviewCatalog.entries.size,
            UiPreviewCatalog.entries.map { it.first }.toSet().size
        )
    }
}

/** 预览舞台（与样本的深/浅背景同源，避免透明底把出图变成全黑）。 */
@Composable
private fun Stage(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFFF6F4FA))) { content() }
}

package io.legado.app.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.ui.widget.compose.AppPageSpacing

/**
 * CT-F-02 / 8F.6：风格 → 页面级间距映射（方案 A）。
 *
 * Classic 直接复用 [AppPageSpacing]（保证默认零差异）；Archive 只放大间距。
 * **不含圆角**：圆角一律走 `AppShapes` × `uiCornerScale`（源码探针禁止 `AppShapes.rounded`）。
 */
object UiStyleSpacing {

    fun page(style: UiStyle): Dp = when (style) {
        UiStyle.Classic -> AppPageSpacing.Page
        UiStyle.Archive -> 24.dp
    }

    fun section(style: UiStyle): Dp = when (style) {
        UiStyle.Classic -> AppPageSpacing.Section
        UiStyle.Archive -> 24.dp
    }

    fun entry(style: UiStyle): Dp = when (style) {
        UiStyle.Classic -> AppPageSpacing.Entry
        UiStyle.Archive -> 14.dp
    }
}

package io.legado.app.ui.widget.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * R18 / tasks 18.1：全站搜索**入口与输入条**的规格单源（`Entry` / `Field` 两态，不允许第三态）。
 *
 * 背景（`docs/specs/ui-hyperos-parity2-20261214/r18-unified-search-entry.md` §六/§七）：
 * 全站曾有 16 处搜索 UI、3 套形态、5 种尺寸字号（44dp 输入条 13 处 / 42dp 原生 SearchView 1 处 /
 * 44dp 自绘入口 1 处 / 36dp 顶栏胶囊 1 处）。
 *
 * - **Entry（入口态）**：内容页顶栏胶囊，36dp 高 / 18dp 圆角 / 14sp / 14dp 内距，点击展开为输入态；
 * - **Field（输入条）**：满宽输入条，44dp 高 / 12dp 圆角（`AppShapes.Button`，与现值一致，
 *   避免 13 处输入条视觉回归）/ 14sp / 12dp 输入内距。
 *
 * 硬约束：新增搜索 UI 一律取本规格；不得再写字面量高度/字号/圆角；取色走 `TopBarSearchStyle` /
 * `searchFieldBackgroundColor`（见设计文档 §七 表格）。
 */
object AppSearchBarSpec {

    // ---------------- Entry（顶栏胶囊入口） ----------------

    /** 入口收起态视觉高度。 */
    val EntryHeight: Dp = 36.dp

    /** 入口胶囊圆角（= 高度一半，与 [AppTabSpec.CornerRadius] 同档）。 */
    val EntryCornerRadius: Dp = 18.dp

    /** 入口水平内距（沿用 `searchEntry.setPadding(14dp)` 现值）。 */
    val EntryHorizontalPadding: Dp = 14.dp

    // ---------------- Field（满宽输入条） ----------------

    /** 输入条高度（40dp 输入区 + 上下 2dp）。 */
    val FieldHeight: Dp = 44.dp

    /** 输入条水平内距（图标到文字）。 */
    val FieldInputPaddingHorizontal: Dp = 12.dp

    // ---------------- 两态共用 ----------------

    /** 唯一字号（13 处输入条零变化；入口 13→14、套件 16→14）。 */
    val TextSize: TextUnit = 14.sp

    /** 搜索图标尺寸（沿用 20dp 图标档）。 */
    val IconSize: Dp = 20.dp

    /** 最小触摸热区（入口视觉 36dp，热区补到 48dp）。 */
    val MinTouchTarget: Dp = 48.dp

    /** 输入防抖（与 R17 文件夹过滤一致）。 */
    const val DEBOUNCE_MS: Long = 150L

    /** 输入条底色透明度（日间）。 */
    const val FIELD_ALPHA_DAY: Float = 0.18f

    /** 输入条底色透明度（夜间）。 */
    const val FIELD_ALPHA_NIGHT: Float = 0.42f

    /**
     * 输入条圆角形状：取 `AppShapes.Search`（面板半径档）。
     *
     * 订正（2026-12-15，18.6 接线时实测）：原注释写"沿用 `AppShapes.Button`"，但 13 处输入条实际用的是
     * `AppShapes.Search`（`PANEL_RADIUS` ≠ `ACTION_RADIUS`）。若按原注释改成 Button 会造成全站输入条
     * 圆角回归，故规格改为与现状一致的面板半径档。
     */
    val FieldShape: RoundedCornerShape get() = AppShapes.Search
}

package io.legado.app.ui.widget.refresh

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import io.legado.app.utils.dpToPx

/**
 * R11.5 下拉刷新指示器单源（统一取色与抬升偏移）。
 *
 * 为什么需要单源：全仓 5 处 `SwipeRefreshLayout` 各自复制了「强调色 + `-28dp/+56dp` 偏移」两行配置，
 * 任一处漏配就会出现「书架转圈在卡片下面、订阅转圈浮在顶栏上」的观感差异（历史已发生过）。
 * 偏移为负是刻意的：让转圈**浮出顶栏下沿**而不是压在列表首行，与 HyperOS 的下拉反馈一致。
 *
 * 判据与常量本文件唯一，调用方只允许 `applyAppRefreshStyle(accentColor)`，禁止再写数值。
 */
object AppRefreshIndicatorSpec {

    /** 转圈起始偏移（dp）：负数 = 向上抬出内容区。 */
    const val OFFSET_START_DP = -28

    /** 转圈结束偏移（dp）。 */
    const val OFFSET_END_DP = 56

    /** 指示器唯一取色口径：跟随主题强调色（禁止写死品牌色/白色）。 */
    fun color(accentColor: Int): Int = accentColor
}

/**
 * 应用统一下拉刷新样式：强调色 + 抬升偏移。
 *
 * @param accentColor 主题强调色（`context.accentColor` / `ThemeUiPalette.accent`）
 */
fun SwipeRefreshLayout.applyAppRefreshStyle(accentColor: Int) {
    setColorSchemeColors(AppRefreshIndicatorSpec.color(accentColor))
    setProgressViewOffset(
        true,
        AppRefreshIndicatorSpec.OFFSET_START_DP.dpToPx(),
        AppRefreshIndicatorSpec.OFFSET_END_DP.dpToPx()
    )
}

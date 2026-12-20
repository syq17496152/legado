package io.legado.app.ui.widget.components

/**
 * 全局阴影（海拔）token（P1 3.3 / 3.9 · 依据 `ui-standards/material.md` 阴影三档）。
 *
 * 改前问题：弹窗/菜单阴影写在各自组件里（0dp / 8dp / 14dp 混用），且与描边叠加 ⇒
 * 「同一层级的弹层厚度不同」，浅色主题下还会出现「灰边 + 阴影」双份层级。
 *
 * 口径（与 material.md 一致）：
 * - 对话框 = 12dp（最高层，浮在页面与菜单之上）
 * - 下拉菜单 = 6dp
 * - 底部面板 = 0dp（贴底，靠遮罩与上圆角表达层级）
 * - 卡片 = 2dp（极轻，仅用于「去描边后仍与背景分离」，见 3.9）
 */
object AppElevation {

    /** 对话框阴影（dp） */
    const val DIALOG_DP = 12f

    /** 下拉菜单阴影（dp） */
    const val DROPDOWN_DP = 6f

    /** 底部面板阴影（dp）：贴底不投影，层级由遮罩表达 */
    const val SHEET_DP = 0f

    /** 卡片阴影（dp）：极轻，配合去描边后的面层次 */
    const val CARD_DP = 2f
}

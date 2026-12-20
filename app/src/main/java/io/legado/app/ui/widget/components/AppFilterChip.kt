package io.legado.app.ui.widget.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/**
 * 可选中胶囊 chip（筛选/开关类单源实现）。
 *
 * R14 归一（2026-12-14，用户裁定「不能归一么」）：
 * 此前 FilterChip 是 32dp 淡底 + 描边，与 Tab 的 36dp 实心胶囊并存 —— 同语义两套外观。
 * 现在外观**完全交给 [AppTabPill]**（与 [AppTabRow] 同一份绘制代码），
 * 唯一差异只剩行为：本组件由调用方逐个控制 [selected]，可实现单选也可多选。
 *
 * 取色：选中 = `palette.accent` 实心 + `contrastOn` 反色文字；
 * 未选中 = 透明底 + `primaryText` 66% 透明。
 *
 * @param selected 是否选中；只表达状态，切换语义由 [onClick] 调用方决定
 */
@Composable
fun AppFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AppTabPill(
        text = text,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        // R25.7：筛选 chip 用可勾选角色，去掉「Tab」误报
        role = Role.Checkbox,
    )
}

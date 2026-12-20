package io.legado.app.ui.feature.folderdesktop

/**
 * 展开面板成员 tile 的圆角（dp）：必须与父级裁剪 8dp 一致。
 *
 * 若沿用 `CoverStyle.DETAIL` 的 12dp，封面阴影的 CLEAR 半径会大于裁剪半径，
 * 5~12dp 之间的角落会残留黑色阴影像素（ui-micro-defect-audit-202610）。
 */
internal fun folderMemberTileRadiusDp(): Float = 8f

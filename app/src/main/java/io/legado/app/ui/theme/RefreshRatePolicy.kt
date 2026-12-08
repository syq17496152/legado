package io.legado.app.ui.theme

/**
 * R-32：高刷新率显示模式选择策略。
 *
 * 修复前 `useHighRefreshRate` 开关只存在于偏好里，**没有任何生效点**：
 * 窗口从不设置 `preferredDisplayModeId`，高刷屏永远停在系统默认（多为 60Hz）。
 */
object RefreshRatePolicy {

    /** 显示模式（仅取选择所需字段，便于单测不依赖 Android）。 */
    data class Mode(
        val id: Int,
        val width: Int,
        val height: Int,
        val refreshRate: Float
    )

    /**
     * 选择同分辨率下刷新率最高的模式。
     *
     * @param currentWidth 当前显示宽度（像素）
     * @param currentHeight 当前显示高度（像素）
     * @param useHighRefresh 开关关闭时返回 null（不修改窗口）
     * @return 目标 `modeId`；无匹配返回 null（保持系统默认）
     */
    fun bestModeId(
        modes: List<Mode>,
        currentWidth: Int,
        currentHeight: Int,
        useHighRefresh: Boolean
    ): Int? {
        if (!useHighRefresh) return null
        return modes
            .filter { it.width == currentWidth && it.height == currentHeight }
            .maxByOrNull { it.refreshRate }
            ?.id
    }
}

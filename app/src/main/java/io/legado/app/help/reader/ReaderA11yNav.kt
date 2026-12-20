package io.legado.app.help.reader

/**
 * R25.5 TalkBack 翻页替代策略（纯函数，无 Android 依赖）。
 *
 * 读屏（touch exploration）开启时：
 * - 渲染器注入独立的「上一页 / 下一页」悬浮按钮作为替代翻页路径（用户可在手势配置页关闭）；
 * - 九宫格单击动作默认禁用（单击会被读屏接管，避免与悬浮按钮形成双重触发）。
 */
object ReaderA11yNav {

    /** 悬浮翻页按钮是否显示：仅读屏开启且用户未关闭时显示。 */
    fun shouldShowFloatingNav(touchExplorationEnabled: Boolean, userEnabled: Boolean): Boolean =
        touchExplorationEnabled && userEnabled

    /** 九宫格单击动作是否禁用：读屏开启时默认禁用。 */
    fun shouldDisableGridGestures(touchExplorationEnabled: Boolean): Boolean =
        touchExplorationEnabled
}

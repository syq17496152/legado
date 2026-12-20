package io.legado.app.help.reader

/**
 * R25.3 手势示意页数据映射（纯函数，无 Android 依赖）。
 *
 * 九宫格顺序固定为：TL/TC/TR/ML/MC/MR/BL/BC/BR（与 `PreferKey.clickAction*` 与 `ReadView` 取用一致）；
 * 示意页按 3×3 网格呈现各格已绑动作（对应设计文档「点击区域示意」）。
 *
 * 一次性提示复用 `PreferKey.videoGestureGuideShown` 同款机制：改动作后若尚未确认过提示 ⇒ 弹一次，
 * 用户确认后写 `true`，后续不再打扰；再次修改绑定会重新解除标记以便再看一次说明。
 */
object ReaderGestureGuide {

    /** 九宫格单格：区域 + 绑定动作 id（与 ClickActionConfigDialog.actionOptions 同域）。 */
    data class GuideSlot(val zone: ReaderGestureSpec.TapZone, val actionId: Int)

    private val ZONE_ORDER = listOf(
        ReaderGestureSpec.TapZone.TOP_LEFT,
        ReaderGestureSpec.TapZone.TOP_CENTER,
        ReaderGestureSpec.TapZone.TOP_RIGHT,
        ReaderGestureSpec.TapZone.MIDDLE_LEFT,
        ReaderGestureSpec.TapZone.MIDDLE_CENTER,
        ReaderGestureSpec.TapZone.MIDDLE_RIGHT,
        ReaderGestureSpec.TapZone.BOTTOM_LEFT,
        ReaderGestureSpec.TapZone.BOTTOM_CENTER,
        ReaderGestureSpec.TapZone.BOTTOM_RIGHT
    )

    /** 把 9 个绑定值（TL..BR 顺序）映射为带区域标签的格子；缺项以「无动作」(-1) 补齐。 */
    fun slots(values: List<Int>): List<GuideSlot> =
        ZONE_ORDER.mapIndexed { index, zone ->
            GuideSlot(zone, values.getOrNull(index) ?: -1)
        }

    /** 一次性提示是否应展示（未确认过才提示）。 */
    fun shouldShowHint(hintShown: Boolean): Boolean = !hintShown

    /** 修改绑定后是否应重新标记为「未看过提示」。 */
    fun markDirtyAfterChange(changed: Boolean, hintShown: Boolean): Boolean =
        if (changed) false else hintShown
}

package io.legado.app.ui.widget

import android.content.Context
import android.util.TypedValue
import io.legado.app.lib.theme.UiCorner

/**
 * R16 / tasks 16.3：**小药丸轨**（分类导航 / 筛选）的规格单源。
 *
 * 双轨裁定（2026-12-15，见 `docs/specs/ui-hyperos-parity2-20261214/analysis-splash-icon-and-tab-gaps-20261215.md` §四）：
 * - 大药丸轨（管理页子页面 Tab / 选择 chip）= [io.legado.app.ui.widget.components.AppTabSpec]（36dp/18dp/13sp/8dp/无底栏）
 * - **小药丸轨**（分类导航 / 分组筛选）= 本文件（30dp/12dp/14sp/栏底 20dp 圆角/渐隐 30dp）
 *
 * 改造前这些数字散落在 `values/dimens.xml`（`bookshelf_tag_*` 十条）与 `RoundedTagBarView` 的
 * `30.dp/8.dp/1.dp` 硬编码里，改一处要跨三处对齐 ⇒ 收敛到本对象后，[RoundedTagBarView] **只读这里**，
 * 外观变更必须改本文件（单测 `AppTagNavSpecTest` 锁定每个值）。
 *
 * 刻意不做成「一套外观两种语义」：圆角仍走 [UiCorner]，因为它受用户「全局圆角缩放」偏好影响
 * （`uiCornerScale`），固定成 dp 会让该偏好对小药丸失效（观感回归）。
 */
object AppTagNavSpec {

    // ---------------- 项（小药丸） ----------------

    /** 项最小高度（短标签也保持 30dp 的胶囊触感）。 */
    const val ITEM_MIN_HEIGHT_DP = 30f

    /** 项字号：比大药丸（13sp）大一档，是小药丸轨的识别特征之一。 */
    const val ITEM_TEXT_SIZE_SP = 14f

    /**
     * 项水平内距。
     *
     * 【实测差异】旧实现 `item_bookshelf_group_tag.xml` 写 10dp，但绑定期被代码覆盖为 12dp
     * （`bookshelf_tag_item_padding_horizontal`）⇒ 真实生效值是 12dp，以本值为准。
     */
    const val ITEM_PADDING_HORIZONTAL_DP = 12f

    /** 项垂直内距（同时用作 RecyclerView 上下内距，旧实现两者同值 4dp）。 */
    const val ITEM_PADDING_VERTICAL_DP = 4f

    /** TEXT 形态（无底纯文字）的水平内距。 */
    const val ITEM_TEXT_MODE_PADDING_HORIZONTAL_DP = 8f

    /**
     * 项间距。
     *
     * 【实测差异】旧 dimen `bookshelf_tag_item_margin_horizontal`(2dp) **从未被消费**
     * （layout 无 margin、RecyclerView 无 ItemDecoration）⇒ 真实间距为 0。
     * 本项若改成 2dp 会改变现有页面像素，故按实测登记 0；要加间距须同批复拍全部 5 处消费点。
     */
    const val ITEM_GAP_DP = 0f

    // ---------------- 栏（容器） ----------------

    /** 栏可视高度（宿主布局高度，含项 30dp + 栏上下内距）。 */
    const val BAR_HEIGHT_DP = 38f

    /** 栏水平内距（选中胶囊距栏底边缘）。 */
    const val BAR_PADDING_HORIZONTAL_DP = 3f

    /** 栏垂直内距。 */
    const val BAR_PADDING_VERTICAL_DP = 1f

    /** 横向溢出渐隐遮罩宽度（可滚动性的视觉暗示）。 */
    const val FADE_WIDTH_DP = 30f

    /** 最小触摸热区（宿主外包高度，无障碍要求）。 */
    const val MIN_TOUCH_TARGET_DP = 48f

    // ---------------- 二级层级（F29） ----------------

    /** 二级标签相对一级的字号比例。 */
    const val SECONDARY_TEXT_SCALE = 0.86f

    /** 二级标签描边透明度。 */
    const val SECONDARY_STROKE_ALPHA = 0.45f

    /** 二级标签选中弱底透明度。 */
    const val SECONDARY_SELECTED_FILL_ALPHA = 0.18f

    /** 栏底透明度低于此值视为「无可见底色」⇒ 渐隐收敛色回落到顶栏页面底色。 */
    const val FADE_MIN_BAR_ALPHA = 40

    // ---------------- 取值入口（View 侧唯一消费面） ----------------

    /** dp → px（四舍五入，与 `getDimensionPixelSize` 同口径）。 */
    fun dpPx(context: Context, dp: Float): Int =
        (dp * context.resources.displayMetrics.density + 0.5f).toInt()

    /** 项圆角：跟随全局圆角缩放（12dp × `uiCornerScale`）。 */
    fun itemRadiusPx(context: Context): Float = UiCorner.actionRadius(context)

    /** 栏底圆角：跟随全局圆角缩放（20dp × `uiCornerScale`）。 */
    fun barRadiusPx(context: Context): Float = UiCorner.panelRadius(context)

    fun itemMinHeightPx(context: Context): Int = dpPx(context, ITEM_MIN_HEIGHT_DP)

    fun itemPaddingHorizontalPx(context: Context): Int = dpPx(context, ITEM_PADDING_HORIZONTAL_DP)

    fun itemPaddingVerticalPx(context: Context): Int = dpPx(context, ITEM_PADDING_VERTICAL_DP)

    fun itemTextModePaddingHorizontalPx(context: Context): Int =
        dpPx(context, ITEM_TEXT_MODE_PADDING_HORIZONTAL_DP)

    fun barHeightPx(context: Context): Int = dpPx(context, BAR_HEIGHT_DP)

    fun barPaddingHorizontalPx(context: Context): Int = dpPx(context, BAR_PADDING_HORIZONTAL_DP)

    fun barPaddingVerticalPx(context: Context): Int = dpPx(context, BAR_PADDING_VERTICAL_DP)

    fun fadeWidthPx(context: Context): Float = dpPx(context, FADE_WIDTH_DP).toFloat()

    /** 字号 px（按 sp 缩放，供 `TextView.setTextSize` 与二级比例换算）。 */
    fun itemTextSizePx(context: Context): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        ITEM_TEXT_SIZE_SP,
        context.resources.displayMetrics
    )
}

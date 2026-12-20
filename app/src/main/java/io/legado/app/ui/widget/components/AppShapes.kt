package io.legado.app.ui.widget.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.lib.theme.UiCorner

/**
 * 全局统一圆角 token（样式统一专项，task 12.1A / ui-theme-gap-audit G2）。
 *
 * 根因（2026-08-16 审计）：此前各组件/页面硬编码 `RoundedCornerShape(N.dp)`，
 * N 从 2 到 18 发散（卡 18/12/8/10/6/4、Sheet 16/12、按钮 12/8 混用），
 * 导致已 Compose 化页面视觉不统一。本文件收敛为 ui-standards §1 全局基线：
 * **卡 18dp / 按钮 12dp / 底部弹层顶角 16dp**，并派生通用 token。
 *
 * ui-theme-gap-audit G2（2026-08-26）：全部 token 改为 getter 随「圆角倍率」
 * （AppConfig.uiCornerScale，UiCorner.scale()）缩放——修复「主题改圆角倍率对
 * Compose 组件不生效」的 P0 联动缺口；特殊语义（Circle/Capsule/CornerZero）
 * 不随倍率（圆形/胶囊必须保持正圆，否则变椭圆）。
 *
 * 使用约定：新代码一律引用本 token，禁止再硬编码 `RoundedCornerShape`。
 * 存量硬编码点逐步迁移（见 tasks 12.1A）。
 */
object AppShapes {
    /**
     * 面板圆角基准（dp）——**与 `res/values/dimens.xml` 的 `ui_panel_radius` 同值单源**。
     * 两者分居 Compose / XML 双栈，无法互相引用，故由 `AppShapesTokenTest` 读 dimens.xml
     * 断言与本常量一致（G-GEO 守卫），改一处必须改另一处。
     * 2026-12-12：10 → 20dp（HyperOS 大圆角口径，原型 v5 与施工图 redlines 同源）。
     */
    const val PANEL_RADIUS_DP = 20f

    /** 动作圆角基准（dp）——与 `ui_action_radius` 同值单源（按钮/输入框/菜单），9→12dp。 */
    const val ACTION_RADIUS_DP = 12f

    /** 底部弹层顶角（dp）：与面板同族，20dp。 */
    const val SHEET_TOP_RADIUS_DP = 20f

    /** 图标容器（40dp 图标块）圆角（dp）：同心圆角 = 面板 20 - 内边距 8 = 12。 */
    const val ICON_CONTAINER_RADIUS_DP = 12f

    /** 小标签/Chip/缩略小图（dp）。 */
    const val CHIP_RADIUS_DP = 8f

    /** 极小块状元素（dp）。 */
    const val TINY_RADIUS_DP = 4f

    /** 卡片容器（SettingsCard/卡片化条目/弹窗）：20dp，随圆角倍率 */
    val Card: RoundedCornerShape get() = RoundedCornerShape((PANEL_RADIUS_DP * UiCorner.scale()).dp)

    /** 按钮（M3 默认圆角族）：12dp，随圆角倍率 */
    val Button: RoundedCornerShape get() = RoundedCornerShape((ACTION_RADIUS_DP * UiCorner.scale()).dp)

    /** 搜索框（与卡片同族）：20dp，随圆角倍率 */
    val Search: RoundedCornerShape get() = RoundedCornerShape((PANEL_RADIUS_DP * UiCorner.scale()).dp)

    /** 搜索框圆角（dp 值单源，供只接受 Dp 的容器组件如 LegadoMiuixCard 使用） */
    val SearchRadius: Dp get() = (PANEL_RADIUS_DP * UiCorner.scale()).dp

    /** 底部弹层顶角（ModalBottomSheet）：20dp，随圆角倍率 */
    val SheetTop: RoundedCornerShape
        get() = RoundedCornerShape(
            topStart = (SHEET_TOP_RADIUS_DP * UiCorner.scale()).dp,
            topEnd = (SHEET_TOP_RADIUS_DP * UiCorner.scale()).dp
        )

    /** 图标容器（MetricTile 内图标底/小功能图标）：12dp，随圆角倍率 */
    val IconContainer: RoundedCornerShape
        get() = RoundedCornerShape((ICON_CONTAINER_RADIUS_DP * UiCorner.scale()).dp)

    /** 小标签/Chip/缩略小图：8dp，随圆角倍率 */
    val Chip: RoundedCornerShape get() = RoundedCornerShape((CHIP_RADIUS_DP * UiCorner.scale()).dp)

    /** 极小块状元素（进度标/点状装饰）：4dp，随圆角倍率 */
    val Tiny: RoundedCornerShape get() = RoundedCornerShape((TINY_RADIUS_DP * UiCorner.scale()).dp)

    /** 正圆（头像/圆形图标底），不随圆角倍率 */
    val Circle: RoundedCornerShape = RoundedCornerShape(50.dp)

    /** 胶囊（Chip/搜索胶囊等全圆角），不随圆角倍率 */
    val Capsule: RoundedCornerShape = RoundedCornerShape(999.dp)

    /** 直角，不随圆角倍率 */
    val CornerZero: RoundedCornerShape = RoundedCornerShape(0.dp)

    /** 通用圆角（按 dp 值，随圆角倍率）——存量硬编码 `RoundedCornerShape(N.dp)` 迁移入口 */
    fun rounded(dp: Int): RoundedCornerShape = RoundedCornerShape((dp * UiCorner.scale()).dp)

    /**
     * 同心圆角（P2 4.6 · HyperOS G2）：内层圆角 = 外层圆角 - 内边距。
     *
     * 为什么必须同心：外层 20dp 卡 + 内层写死 8dp/12dp 时，内层圆角的弧心与外层不重合，
     * 视觉上会出现「内块顶到外卡边上」的错位感（尤其 40dp 图标块贴卡片边缘时）。
     * 同心公式保证两条弧平行，留白均匀。
     *
     * 纯函数（不依赖 Compose/主题上下文），可 JVM 直接断言；结果钳制 ≥0（padding 大于外圆角时取直角）。
     *
     * @param outerDp 外层圆角（dp）
     * @param paddingDp 内外层之间的留白（dp）
     */
    fun innerRadiusDp(outerDp: Float, paddingDp: Float): Float =
        (outerDp - paddingDp).coerceAtLeast(0f)

    /** [innerRadiusDp] 的 Compose 形状版（随圆角倍率） */
    fun innerRadius(outerDp: Float, paddingDp: Float): RoundedCornerShape =
        RoundedCornerShape((innerRadiusDp(outerDp, paddingDp) * UiCorner.scale()).dp)
}

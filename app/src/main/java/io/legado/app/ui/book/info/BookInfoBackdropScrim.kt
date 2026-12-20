package io.legado.app.ui.book.info

import android.content.Context
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig

/**
 * 详情页底图遮罩的**唯一计算源**（经典 View 与 Compose 两栈共用）。
 *
 * 背景（二期 R2 / AD-21）：经典版 `activity_book_info.xml` 的 `vw_bg` 固定 `@color/transparent50`，
 * Compose 版在底图之上叠 `background.copy(alpha = 0.22f)` —— 两栈值不同、都不可配；
 * 主题包声明了整页底图（`bookInfoBackgroundImgPath`）却被压得几乎不可见（用户报「夜间主题包有黑色遮罩」）。
 *
 * 口径：
 * - **未声明主题底图** ⇒ 保持既有「50% 平铺」行为（零回归，对应 `@color/transparent50`）。
 * - **声明主题底图** ⇒ 轻量垂直渐变，默认 顶 8% / 中 12% / 底 36%（底段保留压暗以护正文对比度 G-84）。
 * - 主题包可用 `scrimStrength`（0–100，默认 30）按比例放大/缩小整组 alpha：`0` = 完全去遮罩，`100` ≈ 3.3 倍（逐段裁到 1.0）。
 *
 * 遮罩**颜色**不在此决定：由调用方取当前页背景色（日/夜/主题包自动跟随），本类只给透明度。
 */
object BookInfoBackdropScrim {

    /** 默认顶段 alpha。 */
    const val TOP_ALPHA = 0.08f

    /** 默认中段 alpha。 */
    const val MID_ALPHA = 0.12f

    /** 默认底段 alpha。 */
    const val BOTTOM_ALPHA = 0.36f

    /** 主题包默认强度（等价于「原样使用 8/12/36」）。 */
    const val DEFAULT_STRENGTH = 30

    /** 强度上限（与主题包 `scrimStrength` 取值范围一致）。 */
    const val STRENGTH_MAX = 100

    /**
     * 三段透明度。
     *
     * [isFlat] 为 true 表示「无主题底图，走既有 50% 平铺」；此三段值不参与绘制，
     * 调用方应改用既有平铺色（经典 `@color/transparent50`）。
     */
    data class Stops(
        val top: Float,
        val mid: Float,
        val bottom: Float,
        val isFlat: Boolean,
    )

    /**
     * @param themeHasBackdrop 当前主题包是否声明了详情页底图
     * @param strength 主题包遮罩强度（0–100，越界会被钳制）
     */
    fun resolve(themeHasBackdrop: Boolean, strength: Int = DEFAULT_STRENGTH): Stops {
        if (!themeHasBackdrop) {
            // 零回归：沿用既有 50% 平铺（实色由资源 transparent50 提供）
            return Stops(top = 0f, mid = 0f, bottom = 0f, isFlat = true)
        }
        val factor = strength.coerceIn(0, STRENGTH_MAX).toFloat() / DEFAULT_STRENGTH
        return Stops(
            top = (TOP_ALPHA * factor).coerceIn(0f, 1f),
            mid = (MID_ALPHA * factor).coerceIn(0f, 1f),
            bottom = (BOTTOM_ALPHA * factor).coerceIn(0f, 1f),
            isFlat = false,
        )
    }

    /**
     * 读取当前主题包声明的强度（`bookInfoScrimStrength`，0–100）。
     *
     * 未声明 ⇒ 默认 [DEFAULT_STRENGTH]（等价 8/12/36）；0 = 完全去遮罩；100 ≈ 3.3 倍（底段压满）。
     */
    fun currentStrength(context: Context): Int =
        ThemeConfig.getThemeConfig(context, AppConfig.isNightTheme).bookInfoScrimStrength
            ?.coerceIn(0, STRENGTH_MAX)
            ?: DEFAULT_STRENGTH
}

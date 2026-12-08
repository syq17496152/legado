package io.legado.app.ui.browser

/**
 * T1-24：网页全屏方向恢复策略。
 *
 * 修复前 `onShowCustomView` 只隐系统栏、从不申请横屏；`onHideCustomView` 却把方向复位成
 * `UNSPECIFIED` ⇒ 用户原本锁定的竖屏（或横屏）在退出全屏后被改掉。
 *
 * 现在：进入全屏先记录当前 `requestedOrientation`，退出时按记录恢复；未记录（0）才回落 `unset`。
 */
object FullscreenOrientationPolicy {

    /**
     * 退出全屏时应恢复的方向。
     *
     * @param saved 进入全屏前记录的方向（0 = 未记录）
     * @param unset 未记录时的回落值（调用方传 `SCREEN_ORIENTATION_UNSPECIFIED`）
     */
    fun restore(saved: Int, unset: Int): Int = if (saved == 0) unset else saved
}

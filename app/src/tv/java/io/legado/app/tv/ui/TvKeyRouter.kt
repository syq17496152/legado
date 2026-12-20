package io.legado.app.tv.ui

/**
 * 遥控按键 → 动作路由（纯 Kotlin，便于 JVM 单测）。
 *
 * 只做「全局语义」判定；方向键的焦点移动交给 Android 焦点系统（返回 [TvKeyAction.NONE]）。
 * 键码用常量而非 KeyEvent，避免单测依赖 Android 运行时。
 */
object TvKeyRouter {

    const val KEY_BACK = 4
    const val KEY_1 = 8
    const val KEY_2 = 9
    const val KEY_3 = 10
    const val KEY_4 = 11
    const val KEY_DPAD_CENTER = 23
    const val KEY_ENTER = 66

    private val NUMBER_KEYS = mapOf(
        KEY_1 to 0,
        KEY_2 to 1,
        KEY_3 to 2,
        KEY_4 to 3,
    )

    /** 路由结果。[tabIndex] 仅在 [TvKeyAction.SWITCH_TAB] 时有效。 */
    data class Result(val action: TvKeyAction, val tabIndex: Int = -1)

    fun route(keyCode: Int, longPress: Boolean): Result {
        if (keyCode == KEY_BACK) {
            return Result(if (longPress) TvKeyAction.LONG_BACK else TvKeyAction.BACK)
        }
        NUMBER_KEYS[keyCode]?.let { index ->
            return Result(TvKeyAction.SWITCH_TAB, index.coerceAtMost(TvPage.TABS.lastIndex))
        }
        if (keyCode == KEY_DPAD_CENTER || keyCode == KEY_ENTER) {
            return Result(TvKeyAction.CONFIRM)
        }
        return Result(TvKeyAction.NONE)
    }
}

enum class TvKeyAction {
    NONE,
    CONFIRM,
    BACK,
    LONG_BACK,
    SWITCH_TAB,
}

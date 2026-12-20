package io.legado.app.help.reader

/**
 * R25.1 阅读器手势优先级单源（纯函数，无 Android 依赖）。
 *
 * 规格优先级（r25 §1.2.1）：
 * 长按(≥400ms) > 划词拖动 > 双指缩放 > 单击九宫格动作 > 边缘滑动翻页
 *
 * 附加规则：
 * - 长按后 200ms 内滑动 ⇒ 进入选字并取消翻页；
 * - 翻页动画期间（<300ms）忽略新输入；
 * - 工具栏展开时单击空白只收起工具栏。
 */
enum class ReaderGesture {
    /** 翻页动画期内的新输入：忽略 */
    IGNORED,

    /** 工具栏展开时点击空白：只收起工具栏 */
    COLLAPSE_TOOLBAR,

    /** 双指缩放（漫画/图片） */
    PINCH_ZOOM,

    /** 长按进入选字 */
    LONG_PRESS_SELECT,

    /** 长按后快速滑动：进入划词选字（取消翻页） */
    TEXT_SELECTION_DRAG,

    /** 单击九宫格动作（死区判定见 R25.2） */
    TAP_ZONE,

    /** 边缘滑动翻页 */
    EDGE_SWIPE_PAGE
}

/**
 * 手势输入信号（由阅读器触摸层归一化后传入）。
 *
 * @param pressDurationMs 按下持续时长（ms）
 * @param pointers 触点数量（1=单指，≥2=多指）
 * @param dragging 是否存在滑动位移
 * @param slideAfterLongPressMs 长按成立后首次滑动距长按成立的毫秒数；null=未滑动或长按未成立
 * @param inEdgeZone 是否起始于屏幕边缘滑动区
 * @param pageAnimElapsedMs 翻页动画已持续时间；null=当前未处于翻页动画
 * @param toolbarExpanded 工具栏/菜单是否展开
 */
data class ReaderGestureInput(
    val pressDurationMs: Long = 0L,
    val pointers: Int = 1,
    val dragging: Boolean = false,
    val slideAfterLongPressMs: Long? = null,
    val inEdgeZone: Boolean = false,
    val pageAnimElapsedMs: Long? = null,
    val toolbarExpanded: Boolean = false
)

object ReaderGestureSpec {

    const val LONG_PRESS_MS = 400L

    /** 长按成立后该窗口内发生滑动 ⇒ 进入划词选字并取消翻页 */
    const val LONG_PRESS_DRAG_GRACE_MS = 200L

    /** 翻页动画期输入锁时长 */
    const val PAGE_ANIM_LOCK_MS = 300L

    /** 双击判定窗口（R25.2 使用） */
    const val DOUBLE_TAP_WINDOW_MS = 250L

    /** 边缘误触死区（dp，R25.2 使用） */
    const val EDGE_DEAD_ZONE_DP = 12

    /** 九宫格点击区域（3×3）。 */
    enum class TapZone {
        TOP_LEFT, TOP_CENTER, TOP_RIGHT,
        MIDDLE_LEFT, MIDDLE_CENTER, MIDDLE_RIGHT,
        BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT
    }

    /** 翻页动画期输入锁：动画开始后 <300ms ⇒ 忽略新输入。 */
    fun isInputLocked(pageAnimElapsedMs: Long?): Boolean =
        pageAnimElapsedMs != null && pageAnimElapsedMs in 0 until PAGE_ANIM_LOCK_MS

    /**
     * R25.2 双击判定窗口：距上次抬起 <250ms 视为双击（用于避免"想翻页却缩放"）。
     * null 或越界（负值/≥250ms）均返回 false。
     */
    fun isWithinDoubleTapWindow(elapsedSinceLastTapMs: Long?): Boolean =
        elapsedSinceLastTapMs != null && elapsedSinceLastTapMs in 0 until DOUBLE_TAP_WINDOW_MS

    /**
     * R25.2 点击坐标 → 九宫格区域；边缘 12dp 死区内返回 null（不触发九宫格动作，防误触）。
     * 宽高非法（≤0）时同样返回 null；坐标超出边界按边界钳制到合法格点。
     */
    fun tapZoneAt(
        xDp: Float,
        yDp: Float,
        widthDp: Float,
        heightDp: Float,
        edgeDeadZoneDp: Float = EDGE_DEAD_ZONE_DP.toFloat()
    ): TapZone? {
        if (widthDp <= 0f || heightDp <= 0f) return null
        val dead = edgeDeadZoneDp.coerceAtLeast(0f)
        if (xDp < dead || yDp < dead || xDp > widthDp - dead || yDp > heightDp - dead) return null
        val col = ((xDp - dead) / ((widthDp - 2 * dead) / 3f)).toInt().coerceIn(0, 2)
        val row = ((yDp - dead) / ((heightDp - 2 * dead) / 3f)).toInt().coerceIn(0, 2)
        return when (row) {
            0 -> when (col) {
                0 -> TapZone.TOP_LEFT
                1 -> TapZone.TOP_CENTER
                else -> TapZone.TOP_RIGHT
            }
            1 -> when (col) {
                0 -> TapZone.MIDDLE_LEFT
                1 -> TapZone.MIDDLE_CENTER
                else -> TapZone.MIDDLE_RIGHT
            }
            else -> when (col) {
                0 -> TapZone.BOTTOM_LEFT
                1 -> TapZone.BOTTOM_CENTER
                else -> TapZone.BOTTOM_RIGHT
            }
        }
    }

    /** 长按后 200ms 内滑动 ⇒ 划词选字（取消翻页）。 */
    fun longPressSlideBecomesSelection(slideAfterLongPressMs: Long?): Boolean =
        slideAfterLongPressMs != null && slideAfterLongPressMs in 0..LONG_PRESS_DRAG_GRACE_MS

    /**
     * 优先级判定（唯一入口）：
     * 动画期 > 双指缩放 > 长按 / 划词拖动 > 工具栏收起 > 边缘滑动翻页 > 单击九宫格
     *
     * 长按成立（pressDurationMs >= 400 且单指）优先于缩放之后的一切分支；
     * 长按期间双指仍按 PINCH_ZOOM 处理（多指优先）。
     */
    fun resolve(input: ReaderGestureInput): ReaderGesture {
        if (isInputLocked(input.pageAnimElapsedMs)) return ReaderGesture.IGNORED
        if (input.pointers >= 2) return ReaderGesture.PINCH_ZOOM
        val longPressEstablished = input.pressDurationMs >= LONG_PRESS_MS
        if (longPressEstablished) {
            return if (input.dragging && longPressSlideBecomesSelection(input.slideAfterLongPressMs)) {
                ReaderGesture.TEXT_SELECTION_DRAG
            } else {
                ReaderGesture.LONG_PRESS_SELECT
            }
        }
        if (input.toolbarExpanded) {
            // 工具栏展开：单击空白只收起工具栏；边缘滑动仍允许翻页
            return if (input.dragging && input.inEdgeZone) {
                ReaderGesture.EDGE_SWIPE_PAGE
            } else {
                ReaderGesture.COLLAPSE_TOOLBAR
            }
        }
        if (input.dragging) {
            return if (input.inEdgeZone) ReaderGesture.EDGE_SWIPE_PAGE else ReaderGesture.IGNORED
        }
        return ReaderGesture.TAP_ZONE
    }
}

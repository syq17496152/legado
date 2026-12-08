package io.legado.app.help.video

/**
 * CT-F-06 / P-01（8F.4.4）：播放器屏幕锁定判定（纯逻辑）。
 *
 * 锁定后：播放区所有手势（单击/双击/滑动/长按/双指）一律拦截，仅解锁按钮可点；
 * 切集与退出播放自动解锁，避免用户在新一集「点了没反应」。
 */
object VideoLockPolicy {

    enum class Gesture {
        SingleTap,
        DoubleTap,
        Scroll,
        LongPress,
        Fling,
        Pinch
    }

    /** 锁定态下任何播放区手势都不处理（解锁按钮在独立控件层，不受此判定影响） */
    fun allowsGesture(isLocked: Boolean, gesture: Gesture): Boolean {
        if (!isLocked) return true
        // 锁定后全部拦截；保留分支便于后续按手势细分（如允许双击解锁）
        return when (gesture) {
            Gesture.SingleTap,
            Gesture.DoubleTap,
            Gesture.Scroll,
            Gesture.LongPress,
            Gesture.Fling,
            Gesture.Pinch -> false
        }
    }

    /** 切集（令牌变化）或退出播放 ⇒ 自动解锁 */
    fun shouldAutoUnlock(isLocked: Boolean, episodeChanged: Boolean, leavingPlayer: Boolean): Boolean {
        return isLocked && (episodeChanged || leavingPlayer)
    }
}

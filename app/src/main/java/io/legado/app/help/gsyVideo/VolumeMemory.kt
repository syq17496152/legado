package io.legado.app.help.gsyVideo

import android.os.Handler
import android.os.Looper
import io.legado.app.model.VideoPlay

/**
 * AD-03 v1.1：播放器音量档位记忆（进程内，不落盘）。
 *
 * 语义：
 * - 起播未静音：回本次运行上次档位；从未调节过 → 1.0
 * - 用户手动解除静音：从未调节过 → 0.5（避免骤然满音量），并记为「已调节」
 * - 拖动音量：经 [VolumeWriteCoalescer] 400ms 合并写入 [VideoPlay.sessionVolumeOrNull]；<0.05 视为静音手势不覆盖档位
 * - 换集/换片保持；杀进程后归零（回默认静音），跨会话不再记忆
 *
 * 单例内部持有主线程 Handler，因此 **单测只覆盖 [VolumeWriteCoalescer]**，
 * 不在此对象上做 Android 依赖注入。
 */
object VolumeMemory {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val writer by lazy {
        VolumeWriteCoalescer(
            scheduleAt = { delay, task -> mainHandler.postDelayed(task, delay) },
            persist = { volume -> VideoPlay.sessionVolumeOrNull = volume }
        )
    }

    /** 起播/程序化恢复用：从未调节 → 1.0 */
    fun restoreVolume(): Float = VideoPlay.sessionVolumeOrNull ?: 1.0f

    /**
     * 用户手动解除静音：从未调节 → 0.5 并记住；否则回上次档位。
     * @return 本次应应用的音量
     */
    fun onManualUnmute(): Float {
        val v = VideoPlay.sessionVolumeOrNull ?: 0.5f
        writer.submit(v)
        return v
    }

    /** 手势拖动音量回调 */
    fun onVolumeChanged(volume: Float) {
        writer.submit(volume)
    }

    /** 静音状态写回（播放器每次 prepare 亦会调用，值相同无副作用） */
    fun onMuteChanged(muted: Boolean) {
        // P5：静音态只记在当前播放会话（不落盘），跨会话由「起播静音」设置决定
        VideoPlay.sessionMutedOrNull = muted
    }

    /** 退出播放页时补写窗口内未落盘的最终档位 */
    fun flush() {
        writer.flush()
    }
}

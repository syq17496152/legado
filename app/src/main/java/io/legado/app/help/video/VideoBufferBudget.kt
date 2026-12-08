package io.legado.app.help.video

import io.legado.app.help.MemoryPressure

/**
 * ExoPlayer 缓冲字节预算（OOM v6.6 M1）。
 *
 * `DefaultLoadControl.setTargetBufferBytes` 只在构建期生效，无法热切在途播放器；
 * 因此压力档只影响**下一次 build**：宽裕/紧张 100%、危急 90%，起播/缓冲时长不变。
 *
 * 回归修复（2026-12-06）：原 LOW 80% / CRITICAL 60% 收缩过猛，叠加视频解码+图片缓存
 * 常态进入 LOW，导致缓冲字节上限被无谓压低、灰条补不动。现仅在最危急档做轻微收缩。
 */
object VideoBufferBudget {

    private const val MB = 1024 * 1024

    @Volatile
    var enabled: Boolean = true

    fun scale(level: MemoryPressure.PressureLevel): Float = when (level) {
        MemoryPressure.PressureLevel.CRITICAL -> 0.9f
        else -> 1f
    }

    fun targetBytes(base: Int, level: MemoryPressure.PressureLevel): Int {
        if (!enabled || base <= 0) return base.coerceAtLeast(0)
        val scaled = (base * scale(level)).toInt()
        return scaled.coerceIn(16 * MB, VideoBufferPolicy.MAX_TARGET_BUFFER_BYTES)
    }
}

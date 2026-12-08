package io.legado.app.help.exoplayer

import androidx.media3.common.PlaybackException

/**
 * P1（2026-11-25 真机）：CENC/DRM 运行时失败归类。
 *
 * 真机证据：`CencGate: active=true, kidNull=false` 之后 `DefaultDrmSessionMgr` 抛
 * `IllegalStateException`，ExoPlayer 以 `1004 ERROR_CODE_FAILED_RUNTIME_CHECK` 终止。
 * 归类为纯函数，供错误处理分支做定向日志/提示（不承担自愈：重解需走管线，见 design §2.1）。
 */
object CencDrmErrorPolicy {

    fun isDrmRuntimeFailure(errorCode: Int, cencActive: Boolean): Boolean =
        cencActive && errorCode == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK
}

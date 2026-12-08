package io.legado.app.help.exoplayer.sr

import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi

/**
 * 超分播放器监听器（避免覆写父类 IjkExo2MediaPlayer 的 Player.Listener 方法）。
 *
 * 在 [Exo2MediaPlayer][io.legado.app.help.gsyVideo.Exo2MediaPlayer] attach/detach 时随播放器挂载/解绑；
 * 尺寸或轨道变化后同步 [SrSession]，并由会话回调触发效果链重注入。
 */
@OptIn(UnstableApi::class)
class SrPlayerListener(
    private val session: SrSession
) : Player.Listener {

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        session.updateSize(videoSize.width, videoSize.height)
        session.notifyChanged()
    }

    override fun onTracksChanged(tracks: Tracks) {
        session.updateFormat(selectedVideoFormat(tracks))
        session.refreshDrmFromPlayer()
        // 直播清单在轨道确定时已可判定（动态 timeline），先于首帧禁用超分
        session.refreshLiveFromPlayer()
        session.notifyChanged()
    }

    private fun selectedVideoFormat(tracks: Tracks): androidx.media3.common.Format? {
        for (group in tracks.groups) {
            if (group.type != androidx.media3.common.C.TRACK_TYPE_VIDEO) continue
            if (!group.isSelected) continue
            if (group.length > 0) {
                return group.getTrackFormat(0)
            }
        }
        return null
    }
}

package io.legado.app.help.gsyVideo

import android.os.Message
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.shuyu.gsyvideoplayer.GSYVideoBaseManager
import io.legado.app.R
import io.legado.app.constant.AppLog
import androidx.media3.effect.Presentation
import io.legado.app.help.exoplayer.PlayerInstancePool
import io.legado.app.help.exoplayer.sr.SrSessionRegistry
import io.legado.app.help.exoplayer.sr.SrSizeStabilizer
import io.legado.app.help.exoplayer.sr.VideoEffectChainBuilder
import io.legado.app.model.VideoPlay

/**
基类管理器
 */
class ExoVideoManager: GSYVideoBaseManager() {
    companion object {
        val SMALL_ID: Int = R.id.small_id
        val FULLSCREEN_ID: Int = R.id.full_id
        var TAG: String = "GSYExoVideoManager"
    }

    init {
        super.init()
    }

    @OptIn(UnstableApi::class)
    override fun getPlayManager(): ExoPlayerManager {
        return ExoPlayerManager()
    }

//    fun prepare(
//        url: String,
//        mapHeadData: MutableMap<String?, String?>?,
//        index: Int,
//        loop: Boolean,
//        speed: Float,
//        cache: Boolean,
//        cachePath: File?,
//        overrideExtension: String?
//    ) {
//        val msg = Message()
//        msg.what = HANDLER_PREPARE
//        msg.obj =GSYModel(url, mapHeadData, loop, speed, cache, cachePath, overrideExtension)
//        sendMessage(msg)
//    }
    /**
     * 上一集
     */
    @OptIn(UnstableApi::class)
    fun previous() {
        if (playerManager == null) {
            return
        }
        (playerManager as ExoPlayerManager).previous()
    }


    fun setDisplayNew(holder: Any?) {
        val msg = Message()
        msg.what = HANDLER_SETDISPLAY
        msg.obj = holder
        if (playerManager != null) {
            playerManager.showDisplay(msg)
        }
    }

    /**
     * 下一集
     */
    @OptIn(UnstableApi::class)
    fun next() {
        if (playerManager == null) {
            return
        }
        (playerManager as ExoPlayerManager).next()
    }

    /**
     * 播放就绪进度（0..100，含已落盘的预取分片）；无播放器返回 -1。
     *
     * AD-39：`playerManager` 为 protected，透传必须在管理器内部完成
     * （同 getAudioTracks/releaseSniffResources 先例）。
     */
    @OptIn(UnstableApi::class)
    fun readyPercentage(): Int {
        return (playerManager as? ExoPlayerManager)?.getReadyPercentage() ?: -1
    }

    /**
     * 获取所有音轨
     */
    @OptIn(UnstableApi::class)
    fun getAudioTracks(): List<Pair<Int, String>> {
        if (playerManager == null) return emptyList()
        return (playerManager as ExoPlayerManager).getAudioTracks()
    }

    /**
     * 切换音轨
     */
    @OptIn(UnstableApi::class)
    fun selectAudioTrack(groupIndex: Int) {
        if (playerManager != null) {
            (playerManager as ExoPlayerManager).selectAudioTrack(groupIndex)
        }
    }

    /**
     * T1.8: 释放嗅探资源（VideoFragment.onDestroyView 调用）
     *
     * 通过 ExoPlayerManager 获取 Exo2MediaPlayer 实例，调用 releaseSniffResources()
     * 取消嗅探协程 + 设置 isReleased 标志位，避免 onDestroy 后嗅探协程回调 setMediaItem
     */
    @OptIn(UnstableApi::class)
    fun releaseSniffResources() {
        try {
            val exoPlayer = (playerManager as? ExoPlayerManager)?.getMediaPlayer() as? Exo2MediaPlayer
            exoPlayer?.releaseSniffResources()
        } catch (e: Exception) {
            // 忽略释放异常，避免影响 onDestroyView 流程
        }
    }

    private var lastSignature: String? = null
    private var lastInjectedHadSr: Boolean = false
    /** HLS 自适应码率防抖（§14.11 第 4 条）：同目标档位桶 2 次/3s 才重建。 */
    private val sizeStabilizer = SrSizeStabilizer()

    /**
     * video-player-image-enhance B2.1 + video-super-resolution P1：唯一 setVideoEffects 注入点。
     *
     * 效果链由 [VideoEffectChainBuilder] 统一构建：
     * - 超分开启：`降噪(可选) → Anime4KEffect`（不注入锐化，避免双锐化）；
     * - 超分关闭：沿用画质增强链（降噪 + 锐化）；
     * - 空链不注入（media3 1.10.1 空列表会激活 GL VideoGraph → 7001）。
     *
     * 关闭超分时的残留清理：若此前注入过超分（[lastInjectedHadSr]），用当前源尺寸的身份
     * `Presentation` 覆盖整条效果链（非空），使管线回到原解码分辨率；不调用 setVideoEffects(空列表)。
     */
    @OptIn(UnstableApi::class)
    fun applyVideoEffects(force: Boolean = true) {
        try {
            val exoManager = playerManager as? ExoPlayerManager ?: return
            val mediaPlayer = exoManager.getMediaPlayer() as? Exo2MediaPlayer ?: return
            val player = mediaPlayer.exoPlayerInstance ?: return
            val srSpec = SrSessionRegistry.activeSpec()
            // HLS 防抖：非强制注入时，目标档位桶需稳定（2 次/3s）才允许重建；首次(lastSignature=null)放行
            val bucket = srSpec?.targetW ?: 0
            if (force) {
                sizeStabilizer.reset()
            } else if (lastSignature != null) {
                val stable = sizeStabilizer.feed(bucket, SystemClock.elapsedRealtime())
                if (stable != bucket) return
            }
            var effects = VideoEffectChainBuilder.build(
                VideoPlay.enhanceEnabled,
                VideoPlay.enhanceSharpenLevel,
                VideoPlay.enhanceDenoiseLevel,
                srSpec
            )
            if (effects.isEmpty()) {
                if (lastInjectedHadSr) {
                    val v = player.videoSize
                    if (v.width > 0 && v.height > 0) {
                        effects = listOf(
                            Presentation.createForWidthAndHeight(
                                v.width, v.height, Presentation.LAYOUT_SCALE_TO_FIT
                            )
                        )
                    }
                }
                if (effects.isEmpty()) {
                    lastInjectedHadSr = false
                    lastSignature = null
                    return
                }
            }
            val signature = "$srSpec|${VideoPlay.enhanceEnabled}|" +
                "${VideoPlay.enhanceSharpenLevel}|${VideoPlay.enhanceDenoiseLevel}"
            if (!force && signature == lastSignature) return
            player.setVideoEffects(effects)
            AppLog.put("VideoSr: setVideoEffects ok sr=$srSpec count=${effects.size}")
            PlayerInstancePool.markTainted(player)
            lastSignature = signature
            lastInjectedHadSr = srSpec != null
        } catch (t: Throwable) {
            // 效果链注入失败不影响播放（media3 管线异常兜底）
            AppLog.put("VideoSr: setVideoEffects failed: ${t.message}")
        }
    }

    /** 播放器尺寸/轨道变化后调用：签名不变则跳过，避免重复重建效果管线。 */
    fun applyVideoEffectsIfNeeded() = applyVideoEffects(force = false)

    /** 兼容画质增强既有调用点（设置面板滑条变更等），强制重新注入。 */
    fun applyImageEnhanceEffects() = applyVideoEffects(force = true)

    /** video-super-resolution R12：透传渲染表面类型（TextureView 才允许超分）。 */
    fun updateSrRenderType(isTexture: Boolean) {
        try {
            val exoManager = playerManager as? ExoPlayerManager ?: return
            (exoManager.getMediaPlayer() as? Exo2MediaPlayer)?.updateSrRenderType(isTexture)
        } catch (t: Throwable) {
            AppLog.put("VideoSr: updateRenderType failed: ${t.message}")
        }
    }

}
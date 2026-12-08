package io.legado.app.help.exoplayer.sr

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.constant.AppLog
import io.legado.app.model.VideoPlay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 每播放器一个的超分会话（§14.11 第 1 条）。
 *
 * 运行态（源分辨率/格式/热/决策/fps/降档）只放这里，不写全局单例；
 * 由 [Exo2MediaPlayer][io.legado.app.help.gsyVideo.Exo2MediaPlayer] 持有，随播放器创建/释放。
 * `setVideoEffects` 仍只在 [ExoVideoManager][io.legado.app.help.gsyVideo.ExoVideoManager] 内调用。
 *
 * 门控（§R3 / §14.10 B-09）：
 * - 热 WARM 降一档、HOT 降两档、CRITICAL 回退原画；
 * - 实时 fps 低于所选模式底线（24/30）自动降档（先降模型→再降目标）；
 * - 不可见（后台/PiP/邻页）[setActive] 为 false 时挂起。
 */
@OptIn(UnstableApi::class)
class SrSession(
    private val player: ExoPlayer,
    private val context: Context,
    private val cap: SrCapability
) {
    val metrics = SrMetricsSource()

    private var srcW = 0
    private var srcH = 0
    private var fmtInfo = SrFormatInfo.Info(false, false, false)
    private var drmActive = false
    private var live = false
    /** 运行期失败（如 GL 7001）后的本会话禁用原因；换片源时清除。 */
    private var failedReason: SrFallbackReason? = null
    private var isTextureView = true
    private var thermal = SrPolicy.THERMAL_NORMAL
    private var active = true
    private var manualDegrade = 0
    private var lastFps = 0

    private val _state = MutableStateFlow(SrUiState())
    val state: StateFlow<SrUiState> = _state

    /** 决策变化/降档/热变化时回调（供宿主触发效果链重注入）。 */
    @Volatile
    var onChanged: (() -> Unit)? = null

    var decision: SrDecision = SrDecision.disabled(SrFallbackReason.NONE)
        private set

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var lastTick = 0L

    fun updateSize(width: Int, height: Int) {
        if (width > 0 && height > 0 && (width != srcW || height != srcH)) {
            srcW = width
            srcH = height
            // 换集/清晰度切换：清空自动降档与运行期失败，重新评估
            manualDegrade = 0
            failedReason = null
            recompute()
        }
    }

    fun updateFormat(format: Format?) {
        fmtInfo = SrFormatInfo.from(format)
        recompute()
    }

    fun setDrmActive(active: Boolean) {
        if (drmActive != active) {
            drmActive = active
            recompute()
        }
    }

    /** 从当前媒体项刷新 DRM 判定（CENC 本地解密后的 file:// 无 drmConfiguration，允许超分）。 */
    fun refreshDrmFromPlayer() {
        setDrmActive(player.currentMediaItem?.localConfiguration?.drmConfiguration != null)
    }

    /** 直播流判定（design §3.4 规则 5）：直播置灰不做超分。 */
    fun setLive(value: Boolean) {
        if (live != value) {
            live = value
            recompute()
        }
    }

    /**
     * 运行期失败回退（R5）：GL 效果管线在设备上失败时，本会话禁用超分并回原画，
     * 不再静默保留失败的效果链。换片源（[updateSize] 尺寸变化）后自动重新评估。
     */
    fun forceFallback(reason: SrFallbackReason) {
        if (failedReason == reason) return
        failedReason = reason
        recompute()
    }

    /** 轨道回调时立即判定直播，避免先注入再等 1s ticker 才发现（直播首帧闪一次超分）。 */
    fun refreshLiveFromPlayer() {
        setLive(runCatching { player.isCurrentMediaItemLive }.getOrDefault(false))
    }

    fun setRenderType(isTexture: Boolean) {
        if (isTextureView != isTexture) {
            isTextureView = isTexture
            recompute()
        }
    }

    /** 可见性（后台/PiP/邻页）：false 时挂起超分。 */
    fun setActive(value: Boolean) {
        if (active != value) {
            active = value
            recompute()
        }
    }

    fun recompute() {
        val previous = decision
        decision = computeDecision()
        publish()
        if (decision != previous) {
            AppLog.put(
                "VideoSr decide: enabled=${decision.enabled}, fast=${decision.modelFast}, " +
                    "target=${decision.targetW}x${decision.targetH}, reason=${decision.reason}"
            )
            onChanged?.invoke()
        }
    }

    private fun computeDecision(): SrDecision {
        if (!SrFeatureGate.P1_ENABLED || !VideoPlay.videoSrEnabled) {
            return SrDecision.disabled(SrFallbackReason.USER_OFF)
        }
        if (!active) {
            return SrDecision.disabled(SrFallbackReason.SUSPENDED)
        }
        failedReason?.let { return SrDecision.disabled(it) }
        val base = SrPolicy.decide(
            cap = cap,
            input = SrInput(
                srcW, srcH, fmtInfo.hdr, fmtInfo.dolbyVision, fmtInfo.tenBit,
                drmActive, isTextureView, live
            ),
            mode = SrMode.of(VideoPlay.videoSrMode),
            targetSetting = SrTargetSetting.of(VideoPlay.videoSrTarget),
            thermal = thermal
        )
        if (!base.enabled) return base
        val degrade = maxOf(manualDegrade, thermalDegrade())
        if (degrade <= 0) return base
        // 降档：先用轻量 S 模型；仍不足则退回源分辨率（restore-only）
        val targetW = if (degrade >= 2 && srcW > 0) srcW else base.targetW
        val targetH = if (degrade >= 2 && srcH > 0) srcH else base.targetH
        return base.copy(modelFast = true, targetW = targetW, targetH = targetH)
    }

    private fun thermalDegrade(): Int = when (thermal) {
        SrPolicy.THERMAL_WARM -> 1
        SrPolicy.THERMAL_HOT -> 2
        else -> 0
    }

    /**
     * 当前片源不可超分的原因（与用户开关无关）。
     * 供设置面板在「超分关闭」时也能置灰开关并显示原因（design §3.4 规则 5）。
     */
    private fun formatBlockReason(): SrFallbackReason? = when {
        fmtInfo.dolbyVision -> SrFallbackReason.DOLBY_VISION
        fmtInfo.hdr -> SrFallbackReason.HDR
        fmtInfo.tenBit -> SrFallbackReason.TEN_BIT
        drmActive -> SrFallbackReason.DRM
        live -> SrFallbackReason.LIVE
        else -> null
    }

    fun effectSpec(): SrEffectSpec? = SrEffectSpec.from(decision)

    fun start() {
        if (running) return
        running = true
        runCatching { player.setVideoFrameMetadataListener(metrics) }
        lastTick = SystemClock.elapsedRealtime()
        scheduleTick()
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        metrics.reset()
    }

    /** 供监听器在尺寸/轨道回调后触发重注入。 */
    fun notifyChanged() {
        onChanged?.invoke()
    }

    private fun scheduleTick() {
        handler.postDelayed({ tick() }, 1_000L)
    }

    private fun tick() {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        val fps = metrics.drainFps(now - lastTick)
        lastTick = now
        lastFps = fps

        val level = ThermalMonitor.currentLevel(context)
        if (level != thermal) {
            thermal = level
            recompute()
        }

        // 直播状态随 timeline 变化（起播时未知）：每秒校验一次，由会话统一驱动 UI 置灰
        val isLiveNow = runCatching { player.isCurrentMediaItemLive }.getOrDefault(false)
        if (isLiveNow != live) {
            live = isLiveNow
            recompute()
        }

        if (decision.enabled && fps > 0) {
            val minFps = SrMode.of(VideoPlay.videoSrMode).minFps
            if (fps < minFps && manualDegrade < 2) {
                manualDegrade++
                recompute()
            }
        }
        if (_state.value.enabled && _state.value.fps != fps) {
            _state.value = _state.value.copy(fps = fps)
        }
        scheduleTick()
    }

    private fun publish() {
        val snapshot = SrUiState(
            enabled = decision.enabled,
            srcWidth = srcW,
            srcHeight = srcH,
            targetWidth = decision.targetW,
            targetHeight = decision.targetH,
            fps = lastFps,
            modelFast = decision.modelFast,
            reason = decision.reason,
            unavailableReason = formatBlockReason()
        )
        _state.value = snapshot
        // 同步到全局状态，供设置面板跨组件订阅（无需持有会话引用）
        SrSessionRegistry.state.value = snapshot
    }
}

/** 当前 active 会话（P1 单播放实例；ViewPager2 邻页非 active 不注入）。 */
object SrSessionRegistry {

    /** 全局运行态快照（由当前会话 publish 同步），供设置面板 UI 订阅。 */
    val state = MutableStateFlow(SrUiState())

    @Volatile
    private var current: SrSession? = null

    fun setActive(session: SrSession?) {
        current = session
    }

    fun active(): SrSession? = current

    fun activeSpec(): SrEffectSpec? = current?.effectSpec()

    fun clear(session: SrSession) {
        if (current === session) current = null
    }
}

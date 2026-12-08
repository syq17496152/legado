package io.legado.app.ui.video

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R

/**
 * 播放统计浮层（R-NS-46 / R3，P1，只读）。
 *
 * 设计要点：
 * - **只读展示**：解码器 / 状态 / 码率 / 缓冲 / 渲染帧 / 丢帧 / 分辨率，不含任何 URL/key/cookie 明文；
 * - **数据与渲染解耦**：指标由外部 [PlayerStatsSource] 提供，本类只管节流、代次与定位 ⇒ 纯逻辑可 JVM 单测；
 * - **1s 节流 + 代次校验**：每 [TICK_MS] 唤醒一次，但仅在距上次 ≥ [StatsPanelPolicy.INTERVAL_MS] 时刷新；
 *   切集/换播放器（`sessionToken` 变化）时旧帧立即作废，不把旧数据写到新会话上；
 * - **letterbox 定位**：按视频可见区（视频宽高比在宿主视图内的居中矩形）摆放面板，避开黑边；
 * - **默认关闭**：由视频菜单入口显式开启，关闭后停止轮询（[hide] 移除所有回调）。
 *
 * 复用的几何/策略全部抽成本文件的纯函数/对象（[computeLetterboxRect] / [StatsPanelPolicy]），
 * 便于 `PlayerStatisticsOverlayPolicyTest` 在不依赖 Android 的情况下断言。
 */
class PlayerStatisticsOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val panel = TextView(context)
    private val handler = Handler(Looper.getMainLooper())

    /** 视频视图（用于把面板定位到其可见区），由 [bind] 注入。 */
    private var videoView: View? = null

    /** 指标来源，由宿主 Activity 注入（读取当前播放器快照）。 */
    var source: PlayerStatsSource? = null
        private set

    /** 是否正在展示/轮询。 */
    var isShowing: Boolean = false
        private set

    private var running = false
    private var lastEmitMs = 0L
    private var lastToken = 0

    init {
        visibility = GONE
        panel.apply {
            // 取色走主题资源（K1/G-02）：表面色 + 主文本色，随日/夜主题切换，无硬编码字面量
            setTextColor(ContextCompat.getColor(context, R.color.primaryText))
            textSize = 12f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(ContextCompat.getColor(context, R.color.dialog_surface))
            includeFontPadding = false
        }
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** 绑定视频视图与指标来源（可重复调用以换播放器；不会自动开启展示）。 */
    fun bind(video: View, source: PlayerStatsSource) {
        this.videoView = video
        this.source = source
    }

    /** 开启展示并开始轮询；重复调用无副作用。 */
    fun show() {
        if (isShowing) return
        isShowing = true
        running = true
        lastEmitMs = 0L
        lastToken = 0
        visibility = VISIBLE
        handler.post(tickRunnable)
    }

    /** 关闭展示并停止轮询（关闭后不再有任何回调触发）。 */
    fun hide() {
        isShowing = false
        running = false
        handler.removeCallbacks(tickRunnable)
        visibility = GONE
    }

    /** 从宿主移除自身（Activity 销毁时调用）。 */
    fun detach() {
        hide()
        (parent as? ViewGroup)?.removeView(this)
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            // 节流：每 TICK_MS 唤醒，但仅在满 1s 窗口时刷新
            if (StatsPanelPolicy.shouldEmit(now, lastEmitMs)) {
                lastEmitMs = now
                renderTick()
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun renderTick() {
        val src = source ?: return
        val stats = runCatching { src.read() }.getOrNull() ?: return
        if (StatsPanelPolicy.isSessionStale(lastToken, stats.sessionToken)) {
            // 切集/换播放器：旧帧作废，本帧不写；下一帧（token 稳定后）再刷新
            lastToken = stats.sessionToken
            panel.text = "播放统计：刷新中…"
            positionPanel(null)
            return
        }
        lastToken = stats.sessionToken
        panel.text = formatStats(stats)
        positionPanel(stats)
    }

    private fun formatStats(stats: PlayerStats): String {
        if (!stats.available) return "播放统计：无播放器"
        return buildString {
            append("状态：").append(stats.state.ifBlank { "—" })
            append("\n解码器：").append(stats.decoder.ifBlank { "—" })
            append("\n码率：").append(if (stats.bitrateKbps > 0) "${stats.bitrateKbps} kbps" else "—")
            append("\n缓冲：").append(formatMs(stats.bufferMs))
            append("\n渲染帧：").append(if (stats.renderedFrames >= 0) stats.renderedFrames.toString() else "—")
            append("\n丢帧：").append(if (stats.droppedFrames >= 0) stats.droppedFrames.toString() else "—")
            append("\n分辨率：").append(
                if (stats.videoWidth > 0 && stats.videoHeight > 0) {
                    "${stats.videoWidth}×${stats.videoHeight}"
                } else {
                    "—"
                }
            )
        }
    }

    private fun formatMs(ms: Long): String {
        if (ms <= 0) return "0.0s"
        return "%.1fs".format(ms / 1000f)
    }

    /** 将面板定位到视频可见区（letterbox）左上角；[stats] 为空时按铺满处理。 */
    private fun positionPanel(stats: PlayerStats?) {
        val video = videoView ?: return
        if (width <= 0 || height <= 0) return
        val overlayLoc = IntArray(2)
        val videoLoc = IntArray(2)
        getLocationInWindow(overlayLoc)
        video.getLocationInWindow(videoLoc)
        val videoW = video.width
        val videoH = video.height
        if (videoW <= 0 || videoH <= 0) return
        val letterbox = computeLetterboxRect(
            containerWidth = videoW,
            containerHeight = videoH,
            videoWidth = stats?.videoWidth ?: 0,
            videoHeight = stats?.videoHeight ?: 0
        )
        val offsetX = (videoLoc[0] - overlayLoc[0]).toFloat()
        val offsetY = (videoLoc[1] - overlayLoc[1]).toFloat()
        val lp = panel.layoutParams as LayoutParams
        lp.leftMargin = (offsetX + letterbox.left + dp(8)).toInt()
        lp.topMargin = (offsetY + letterbox.top + dp(8)).toInt()
        panel.layoutParams = lp
    }

    companion object {
        /** 唤醒周期（节流窗口内多醒一次以便切集后尽快恢复，实际刷新仍按 [StatsPanelPolicy.INTERVAL_MS]）。 */
        const val TICK_MS = 250L
    }
}

/** 一次播放指标快照（只读、脱敏：不含 URL/key/cookie）。 */
data class PlayerStats(
    /** 会话代次（取当前播放器实例身份）；变化即代表切集/换播放器，旧帧必须作废。 */
    val sessionToken: Int = 0,
    val available: Boolean = false,
    val state: String = "",
    val decoder: String = "",
    val bitrateKbps: Int = 0,
    val bufferMs: Long = 0L,
    /** 渲染帧；< 0 表示当前链路未导出（显示「—」）。 */
    val renderedFrames: Long = -1L,
    /** 丢帧；< 0 表示当前链路未导出（显示「—」）。 */
    val droppedFrames: Long = -1L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0
)

/** 指标来源（由宿主提供当前播放器快照）。 */
fun interface PlayerStatsSource {
    fun read(): PlayerStats
}

/** 可见区矩形（纯数据，不依赖 Android，便于 JVM 单测）。 */
data class LetterboxRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * 在 [containerWidth]×[containerHeight] 的宿主视图内，按视频宽高比计算居中 letterbox 矩形。
 *
 * - 容器/视频尺寸非法（≤0）⇒ 兜底为铺满容器（不崩溃）；
 * - 容器更宽 ⇒ 左右留黑边（按高度铺满）；容器更高 ⇒ 上下留黑边（按宽度铺满）。
 */
fun computeLetterboxRect(
    containerWidth: Int,
    containerHeight: Int,
    videoWidth: Int,
    videoHeight: Int
): LetterboxRect {
    val cw = containerWidth.toFloat()
    val ch = containerHeight.toFloat()
    if (cw <= 0f || ch <= 0f) return LetterboxRect(0f, 0f, 0f, 0f)
    if (videoWidth <= 0 || videoHeight <= 0) return LetterboxRect(0f, 0f, cw, ch)
    val videoRatio = videoWidth.toFloat() / videoHeight
    val containerRatio = cw / ch
    return if (containerRatio > videoRatio) {
        // 容器更宽：左右黑边
        val w = ch * videoRatio
        val left = (cw - w) / 2f
        LetterboxRect(left, 0f, left + w, ch)
    } else {
        // 容器更高：上下黑边
        val h = cw / videoRatio
        val top = (ch - h) / 2f
        LetterboxRect(0f, top, cw, top + h)
    }
}

/** 浮层刷新策略（纯逻辑，JVM 可测）：节流窗口 + 会话代次判定。 */
object StatsPanelPolicy {

    /** 刷新节流窗口（1s）。 */
    const val INTERVAL_MS = 1000L

    /**
     * 是否应在本帧刷新。
     *
     * @param nowMs 当前时刻（单调时钟）
     * @param lastEmitMs 上次刷新时刻；≤0 表示首次（首帧必刷）
     * @param intervalMs 节流窗口
     */
    fun shouldEmit(nowMs: Long, lastEmitMs: Long, intervalMs: Long = INTERVAL_MS): Boolean =
        lastEmitMs <= 0L || nowMs - lastEmitMs >= intervalMs

    /**
     * 会话是否已过期（切集/换播放器）。[previousToken] 为 0 表示首次，不判过期。
     */
    fun isSessionStale(previousToken: Int, newToken: Int): Boolean =
        previousToken != 0 && newToken != previousToken
}

package io.legado.app.help.gsyVideo

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.TextView
import com.shuyu.gsyvideoplayer.listener.LockClickListener
import com.shuyu.gsyvideoplayer.utils.CommonUtil
import com.shuyu.gsyvideoplayer.utils.GSYVideoType
import com.shuyu.gsyvideoplayer.video.StandardGSYVideoPlayer
import com.shuyu.gsyvideoplayer.video.base.GSYVideoPlayer
import androidx.core.graphics.ColorUtils
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.video.ImageEnhanceController
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.help.video.VideoMutePolicy
import io.legado.app.help.video.VideoTrace
import io.legado.app.model.VideoPlay
import io.legado.app.utils.postEvent
import master.flame.danmaku.controller.DrawHandler
import master.flame.danmaku.danmaku.loader.IllegalDataException
import master.flame.danmaku.danmaku.loader.android.DanmakuLoaderFactory
import master.flame.danmaku.danmaku.model.BaseDanmaku
import master.flame.danmaku.danmaku.model.DanmakuTimer
import master.flame.danmaku.danmaku.model.IDisplayer
import master.flame.danmaku.danmaku.model.android.DanmakuContext
import master.flame.danmaku.danmaku.model.android.SpannedCacheStuffer
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser
import master.flame.danmaku.ui.widget.DanmakuView
import java.io.File
import java.io.FileInputStream

class VideoPlayer: StandardGSYVideoPlayer {
    constructor(context: Context?, fullFlag: Boolean?) : super(context, fullFlag) //必须的,全屏时依靠这个构建知道获取全屏布局
    constructor(context: Context?) : super(context)
    constructor(context: Context?, attrs: AttributeSet?) : super(context, attrs)

    /**
     * P3（2026-11-25 用户反馈）：是否抑制 GSY 控制条上的「选集/下一集」入口。
     *
     * 传统布局由页内内嵌分组面板承担选集，这里是**实例级**开关（不能用伴生对象/静态，
     * 否则会串到 ViewPager2 里沉浸式使用的播放器实例）。
     */
    var episodesUiSuppressed: Boolean = false

    /** 按 [episodesUiSuppressed] 重放抑制（initView / onPrepared 均需调用，GSY 会重建控制条）。 */
    fun applyEpisodeUiSuppression() {
        if (!episodesUiSuppressed) return
        episodeList?.visibility = GONE
        btnNext?.visibility = GONE
    }

    init {
        // dual-layout W3-fix：音频焦点丢失改为暂停而非释放（GSY 默认 mReleaseWhenLossAudio=true）
        // 铁证：2026-09-04 模拟器日志，起播 10s 后播放器被 releaseVideos() 整体回收
        // （ExoPlayer 网络错误自动重试排程后 2ms 即被杀 → isReleased=true → 黑屏死播放器），
        // 释放链唯一入口 releaseVideos()，静态排查无布局切换/onNewIntent/视图 detach 证据，
        // 最大嫌疑即 GSY 默认"焦点丢失=整体释放"。改为暂停（GSY 官方语义），
        // 并在 onAudioFocusLoss 埋点，后续若复现可从日志确认触发源
        mReleaseWhenLossAudio = false
    }

    override fun onAudioFocusLoss() {
        AppLog.put("GSY VideoPlayer onAudioFocusLoss: policy=pause-no-release")
        super.onAudioFocusLoss()
    }

    private var episodeList: TextView? = null
    private var playbackSpeed: TextView? = null
    /** video-gesture-overhaul: 改为 internal 供 VideoFragment 访问（长按倍速恢复原速） */
    internal var playSpeed: Float = 1.0f
    private var btnNext: ImageView? = null
    private var ivMute: ImageView? = null
    private var isMuted = false

    /** R3 阶段2：供外部读取当前静音状态 */
    val isMutedPublic: Boolean get() = isMuted

    /**
     * 文章模式下阻止 GSY 调用 parent.requestDisallowInterceptTouchEvent(true)
     *
     * GSY 在 ACTION_DOWN 时会调用 parent.requestDisallowInterceptTouchEvent(true)
     * 确保自己能持续接收触摸事件（进度条/亮度/音量）。但这会阻止 ViewPager2
     * 的 onInterceptTouchEvent 被调用，导致垂直滑动无法切换文章。
     *
     * 文章模式下（rssArticles 不为空且 size > 1），我们忽略 GSY 的 true 调用，
     * 让 ViewPager2 始终能通过 onInterceptTouchEvent 检测垂直滑动并拦截。
     * ViewPager2 方向为垂直，水平滑动不会被拦截，GSY 的进度条功能不受影响。
     *
     * 非文章模式下保持原有行为。
     */
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept &&
            !VideoPlay.rssArticles.isNullOrEmpty() &&
            VideoPlay.rssArticles!!.size > 1
        ) {
            // 文章模式：忽略 GSY 的 requestDisallowInterceptTouchEvent(true)
            return
        }
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    /** R3 阶段2：切换静音状态，更新播放器+图标 */
    fun toggleMute() {
        isMuted = !isMuted
        val player = getGSYVideoManager().player
        if (isMuted) {
            player?.setNeedMute(true)
        } else {
            // CT-03：手动解除静音优先用「上次档位」；从未调节过则 0.5，避免骤然满音量
            val volume = VolumeMemory.onManualUnmute()
            player?.setVolume(volume, volume)
        }
        VolumeMemory.onMuteChanged(isMuted)
        updateMuteIcon()
    }

    /** R3 阶段5：供设置面板调用画面比例选择 */
    internal fun showRatioDialogPublic() {
        showRatioDialog()
    }

    /** R3 阶段5：供设置面板调用音轨选择 */
    internal fun showAudioTrackDialogPublic() {
        showAudioTrackDialog()
    }

    private var tipView: TextView? = null
    private var isChanging = false
    private var isLongPressSpeed = false
    private var tvRatio: TextView? = null
    private var currentRatioIndex = 0 // 0:默认 1:16:9 2:4:3 3:填充 4:原始
    private var tvAudio: TextView? = null

    private var mParser: BaseDanmakuParser? = null //解析器对象
    private var mDanmakuView: DanmakuView? = null //弹幕view
    private var mDanmakuContext: DanmakuContext? = null
    var mToggleDanmaku: TextView? = null //弹幕开关
    private var mDanmakuStartSeekPosition: Long = -1


    override fun getLayoutId(): Int {
        return if (mIfCurrentIsFullscreen)
            R.layout.video_layout_controller_full
        else R.layout.video_layout_controller
    }

    override fun getFullWindowPlayer(): VideoPlayer? {
        val activity = CommonUtil.scanForActivity(context) ?: return null
        val vp = activity.findViewById<View?>(Window.ID_ANDROID_CONTENT) as ViewGroup
        val full = vp.findViewById<View?>(fullId)
        var gsyVideoPlayer: VideoPlayer? = null
        if (full != null) {
            gsyVideoPlayer = full as VideoPlayer
        }
        return gsyVideoPlayer
    }
    override fun getSmallWindowPlayer(): VideoPlayer? = null

    override fun getCurrentPlayer(): VideoPlayer {
        val fullVideoPlayer = getFullWindowPlayer()
        if (fullVideoPlayer != null) {
            return fullVideoPlayer
        }
        val smallVideoPlayer = getSmallWindowPlayer()
        if (smallVideoPlayer != null) {
            return smallVideoPlayer
        }
        return this
    }

    fun getLockCurScreen() = mLockCurScreen

    public override fun lockTouchLogic() = super.lockTouchLogic()

    /**
     * F2-Bug3 标志：GSY 原始控件是否应保持可见
     *
     * 根因：GSY 的 changeUiToPlayingBufferingClear()（缓冲结束时调用）和
     * changeUiToClear()（被 changeUiToPlayingClear/changeUiToPauseClear 调用）
     * 会将 mTopContainer/mBottomContainer/mStartButton 设为 INVISIBLE，
     * 覆盖我们通过 setGsyControlVisibility(true) 设置的 VISIBLE 状态。
     *
     * m3u8 流媒体播放时缓冲事件频繁，每次缓冲结束后 GSY 都会隐藏控件，
     * 导致用户点击显示控件后很快又被 GSY 内部逻辑隐藏。
     *
     * 修复：此标志在 setGsyControlVisibility 中设置，override 的 changeUiToClear() 和
     * changeUiToPlayingBufferingClear() 检查此标志，为 true 时在 super 调用后恢复控件可见性。
     */
    private var gsyControlsVisible = false

    /**
     * R3 F2 修复：供 VideoFragment 调用，同步切换 GSY 原始控件显隐
     *
     * F2 触摸事件修复后，VideoFragment 的 OnTouchListener 替换了 GSY 的 OnTouchListener，
     * 导致 GSY 内部的 onClickUiToggle 不再被触发，GSY 原始控件（底部播放条/倍速/静音/设置/
     * 暂停播放按钮）隐藏后无法通过点击重新显示。
     *
     * 此方法供 VideoFragment 在 applyState 中调用，同步切换 GSY 原始控件与我们自定义控件层。
     *
     * 根因修复（F2-Bug2）：直接设置 visibility=VISIBLE 不够——GSY 有内部 UI 状态机，
     * hideAllWidget() 将 UI 状态设为"hide"后，GSY 后续事件（缓冲/seek/播放状态变化）会
     * 通过 changeUiToXXX 覆盖我们的 visibility 设置，导致控件重新隐藏。
     * 正确做法：调用 GSY 标准 changeUiToPlayingShow()/changeUiToPauseShow() 切换 UI 状态。
     *
     * 根因修复（F2-Bug3）：即使调用了 changeUiToPlayingShow()，m3u8 流媒体缓冲结束时
     * GSY 会调用 changeUiToPlayingBufferingClear() 将控件设为 INVISIBLE。
     * 通过 gsyControlsVisible 标志 + override changeUiToClear/changeUiToPlayingBufferingClear
     * 确保 GSY 内部状态变化不覆盖我们的显隐设置。
     *
     * 注意：不启动 GSY 的 dismissControlViewTimer，使用 VideoFragment 的 scheduleAutoHide
     * 统一管理自动隐藏，避免两套计时器不同步。
     *
     * @param show true=显示GSY原始控件，false=隐藏GSY原始控件
     */
    fun setGsyControlVisibility(show: Boolean) {
        gsyControlsVisible = show  // F2-Bug3：设置标志供 override 方法检查
        if (show) {
            // 调用 GSY 标准 UI 切换方法，正确设置 UI 状态并显示所有控件
            // 直接设置 visibility 不够：GSY 的 UI 状态机仍是"hide"状态，
            // 后续事件（缓冲/seek/播放状态变化）会通过 changeUiToXXX 覆盖
            when (mCurrentState) {
                CURRENT_STATE_PAUSE -> {
                    changeUiToPauseShow()
                }
                CURRENT_STATE_PLAYING -> {
                    changeUiToPlayingShow()
                }
                else -> {
                    // 其他状态（PREPARING/NORMAL/ERROR等）直接设置 visibility
                    mTopContainer?.visibility = VISIBLE
                    mBottomContainer?.visibility = VISIBLE
                    mStartButton?.visibility = VISIBLE
                }
            }
            // 取消 GSY 自带的 dismissControlViewTimer
            // changeUiToPlayingShow/changeUiToPauseShow 会启动 dismissControlViewTimer，
            // 我们用自己的 scheduleAutoHide 统一管理自动隐藏
            cancelDismissControlViewTimer()
        } else {
            hideAllWidget()  // 隐藏所有 GSY 原始控件（内部会 cancelDismissControlViewTimer）
        }
    }

    /**
     * F2-Bug3 修复：override changeUiToPlayingBufferingClear
     *
     * GSY 在 m3u8 流媒体缓冲结束时调用此方法，将 mTopContainer/mBottomContainer/mStartButton
     * 设为 INVISIBLE。当 gsyControlsVisible=true 时（用户要求控件可见），在 super 调用后
     * 恢复这三个容器的可见性，防止 GSY 内部缓冲状态变化覆盖用户的显隐设置。
     *
     * 同帧内先隐藏再恢复，不会产生视觉闪烁。
     */
    override fun changeUiToPlayingBufferingClear() {
        super.changeUiToPlayingBufferingClear()
        if (gsyControlsVisible) {
            // 缓冲结束后恢复控件可见性，防止 GSY 内部逻辑覆盖用户的"显示控件"设置
            mTopContainer?.visibility = VISIBLE
            mBottomContainer?.visibility = VISIBLE
            mStartButton?.visibility = VISIBLE
        }
    }

    /**
     * F2-Bug3 修复：override changeUiToClear
     *
     * changeUiToClear 被 changeUiToPlayingClear() 和 changeUiToPauseClear() 调用，
     * 将 mTopContainer/mBottomContainer/mStartButton 设为 INVISIBLE。
     * changeUiToPlayingClear/PauseClear 由 GSY 的 dismissControlViewTimer 触发
     * （我们通过 cancelDismissControlViewTimer 取消），但作为安全兜底，
     * 当 gsyControlsVisible=true 时仍恢复控件可见性。
     */
    override fun changeUiToClear() {
        super.changeUiToClear()
        if (gsyControlsVisible) {
            mTopContainer?.visibility = VISIBLE
            mBottomContainer?.visibility = VISIBLE
            mStartButton?.visibility = VISIBLE
        }
    }

    override fun init(context: Context) {
        super.init(context)
        initView()
        // video-player-theme-unify：初始化即应用主题高亮（控制条深色悬浮层保持）
        applyThemeColors()
        post {
            gestureDetector = GestureDetector(
                getContext().applicationContext,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        touchDoubleUp(e)
                        return super.onDoubleTap(e)
                    }

                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        if (!mChangePosition && !mChangeVolume && !mBrightness && mCurrentState != CURRENT_STATE_ERROR
                        ) {
                            onClickUiToggle(e)
                        }
                        return super.onSingleTapConfirmed(e)
                    }

                    override fun onLongPress(e: MotionEvent) {
                        if (mCurrentState == CURRENT_STATE_PLAYING) {
                            val speed = VideoPlay.longPressSpeed / 10.0f
                            setVideoSpeed(speed)
                            showOverlayTip(context.getString(R.string.video_speed_long_press, speed))
                            isLongPressSpeed = true
                        }
                        super.onLongPress(e)
                    }
                }
            )
            mLockClickListener = LockClickListener { view, lock ->
                VideoPlay.lockCurScreen = lock
            }
        }
    }
    override fun touchSurfaceUp(){
        if (isLongPressSpeed) {
            isLongPressSpeed = false
            setVideoSpeed(playSpeed)
            showOverlayTip()
            val time = getCurrentPositionWhenPlaying()
            resolveDanmakuStart(time)
        }
        super.touchSurfaceUp()
    }

    /** video-gesture-overhaul: 改为 internal 供 VideoFragment 访问（长按倍速设置） */
    internal fun setVideoSpeed(speed: Float) {
        setSpeed(speed, true)
        if (mDanmakuView != null&& !mDanmakuView!!.isPaused) {
            mDanmakuContext!!.setScrollSpeedFactor(VideoPlay.danmakuSpeed - (speed - 1f) / 6f)
            mDanmakuView!!.invalidate()
        }
    }

    private fun updateMuteIcon() {
        ivMute?.setImageResource(
            if (isMuted) R.drawable.ic_volume_off
            else R.drawable.ic_volume_up
        )
    }

    override fun onPrepared() {
        super.onPrepared()
        // P3：GSY 重建控制条后可能把按钮显隐复位，这里每次准备完成都重放一次抑制
        applyEpisodeUiSuppression()
        onPrepareDanmaku(this)
        // V-01 修复：换集时跟随用户当前静音状态（isMuted），而非每次强制 muteOnStart
        // 首次播放时 isMuted 已在 initView 初始化为 VideoPlay.muteOnStart
        getGSYVideoManager().player?.setNeedMute(isMuted)
        // 检查音轨数量，多音轨时显示音轨按钮
        post {
            val tracks = getGSYVideoManager().getAudioTracks()
            tvAudio?.visibility = if (tracks.size > 1) VISIBLE else GONE
        }
        // video-player-image-enhance A1.2: 播放准备完成后应用画质增强滤镜
        //（K2 实证：GSY 播放状态变化会重置渲染视图，必须在此重新应用，切集/重播均会触发本回调）
        post { ImageEnhanceController.apply(this) }
        // video-player-image-enhance B2.3: 锐化/降噪效果链注入（每次播放管线构建时生效，主线程回调安全）
        // 语义：仅增强开启（效果链非空）时才真正注入；增强关闭时为 no-op，
        // 绝不调用 setVideoEffects(空列表)——那会在 media3 1.10.1 激活 GL VideoGraph 管线（7001 规避）
        post { ImageEnhanceController.applyEffectsToPlayer() }
        // video-super-resolution R12：渲染间隙校验——非 TextureView（如 SurfaceView）时禁用超分
        post {
            val showView = mTextureView?.getShowView()
            if (showView != null) {
                io.legado.app.model.VideoPlay.videoManager
                    .updateSrRenderType(showView is android.view.TextureView)
            }
        }
    }
    private fun onPrepareDanmaku(gsyVideoPlayer: VideoPlayer) {
        val view = gsyVideoPlayer.mDanmakuView
        val par = gsyVideoPlayer.mParser
        val con = gsyVideoPlayer.mDanmakuContext
        if ( view != null && !view.isPrepared && par != null) {
            view.prepare(par, con)
        }
    }

    override fun onVideoPause() {
        super.onVideoPause()
        danmakuOnPause()
    }
    fun danmakuOnPause() {
        if (mDanmakuView != null && mDanmakuView!!.isPrepared) {
            mDanmakuView!!.pause()
        }
    }

    override fun onVideoResume(isResume: Boolean) {
        super.onVideoResume(isResume)
        danmakuOnResume()
    }
    fun danmakuOnResume() {
        if (mDanmakuView != null && mDanmakuView!!.isPrepared && mDanmakuView!!.isPaused) {
            mDanmakuView!!.resume()
        }
    }

    override fun clickStartIcon() {
        super.clickStartIcon()
        if (mCurrentState == CURRENT_STATE_PLAYING) {
            danmakuOnResume()
        } else if (mCurrentState == CURRENT_STATE_PAUSE) {
            danmakuOnPause()
        }
    }

    override fun onAutoCompletion() { //播放完成
        VideoTrace.event(
            stage = "ended",
            "playerId" to System.identityHashCode(this),
            "rssIndex" to VideoPlay.rssEpisodeIndex,
            "chapterInVolumeIndex" to VideoPlay.chapterInVolumeIndex,
            "isBook" to (VideoPlay.book != null),
            "state" to mCurrentState
        )
        super.onAutoCompletion()
        // §3.2：统一续播入口（书源/订阅源分派、去重、守卫均由 VideoPlay 单点负责）
        VideoPlay.advanceEpisode(this, "player")
    }

    override fun onCompletion() {
        VideoTrace.event(
            stage = "completion_callback",
            "playerId" to System.identityHashCode(this),
            "state" to mCurrentState
        )
        super.onCompletion()
        // §14.2：本集播完不再即时释放弹幕视图——自动续播时下一集 setUp 会重建，
        // 提前释放会让连播过程中弹幕消失；会话结束（release）统一释放。
    }
    fun releaseDanmaku(gsyVideoPlayer: VideoPlayer) {
        // V-13：解析器与视图都必须释放并置空。
        // 修复前只 release 视图、mParser 保留旧实例 ⇒ 切集时 Danmakus/文件源随实例一路堆积到 GC；
        // 且 view.prepare(旧parser) 可能复用已释放的解析器。
        gsyVideoPlayer.mParser?.release()
        gsyVideoPlayer.mParser = null
        gsyVideoPlayer.mDanmakuView?.release()
        gsyVideoPlayer.mDanmakuView = null
    }


    override fun onSeekComplete() {
        super.onSeekComplete()
        val time = mProgressBar.progress * getDuration() / 100
        //如果已经初始化过的，直接seek到对于位置
        if (mHadPlay && mDanmakuView != null && mDanmakuView!!.isPrepared) {
            resolveDanmakuSeek(time)
        } else if (mHadPlay && mDanmakuView != null && !mDanmakuView!!.isPrepared) {
            //如果没有初始化过的，记录位置等待
            mDanmakuStartSeekPosition = time
        }
    }


    fun showOverlayTip(message: String? = null, delay: Long = 0) {
        tipView?.apply {
            message?.also {
                text = it
                visibility = VISIBLE
                alpha = 1f
                if (delay > 0) {
                    postDelayed({
                        alpha = 0f
                    }, delay)
                }
            } ?: run {
                visibility = INVISIBLE
                alpha = 0f
            }
        }
    }

    /**
     * video-player-theme-unify：主题化播放器控件
     *
     * 控制条保持深色半透明悬浮层（视频站标准，日夜间可读），仅让进度条/缓冲/缩略图
     * 高亮元素动态取 ThemeStore.accentColor()，主题切换经 init / RECREATE /
     * onConfigurationChanged 时机触发（页面 recreateOnThemeChange=false，静态色不自动刷新）。
     *
     * 说明：GSY 库内置 video_seek_progress 的 progress 层为 clip(shape solid style_color=#005fff)，
     * 该结构下仅靠 progressTintList 不生效（进度条仍显库默认蓝色、不随主题），故此处动态重建
     * LayerDrawable + ClipDrawable 并 setProgressDrawable/setThumb，100% 取主题主色。
     */
    fun applyThemeColors() {
        val accent = ThemeStore.accentColor(context)
        val buffer = ColorUtils.setAlphaComponent(accent, 0x66)
        val secondary = ColorUtils.setAlphaComponent(accent, 0xB3)
        // 主控制条进度条：动态重建 drawable，摆脱 GSY 库硬编码蓝色
        mProgressBar?.let { seekBar ->
            seekBar.progressDrawable = buildVideoSeekDrawable(accent, buffer)
            seekBar.thumb = buildVideoThumbDrawable(accent)
        }
        // 底部迷你进度条：播放=主题色、缓冲=主题色半透明
        mBottomProgressBar?.let { seekBar ->
            seekBar.progressDrawable = buildVideoSeekDrawable(accent, secondary)
        }
        // tint 兜底（部分设备 layer-list 走 tint 路径时生效）
        mProgressBar?.progressTintList = ColorStateList.valueOf(accent)
        mProgressBar?.secondaryProgressTintList = ColorStateList.valueOf(buffer)
        mProgressBar?.thumbTintList = ColorStateList.valueOf(accent)
        mBottomProgressBar?.progressTintList = ColorStateList.valueOf(accent)
    }

    private fun buildVideoSeekDrawable(progressColor: Int, bufferColor: Int): Drawable {
        val radius = 2f * context.resources.displayMetrics.density
        val background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(0x4D999999)
        }
        val bufferClip = ClipDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(bufferColor)
            },
            Gravity.START, ClipDrawable.HORIZONTAL
        )
        val progressClip = ClipDrawable(
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(progressColor)
            },
            Gravity.START, ClipDrawable.HORIZONTAL
        )
        return LayerDrawable(arrayOf(background, bufferClip, progressClip)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.secondaryProgress)
            setId(2, android.R.id.progress)
        }
    }

    private fun buildVideoThumbDrawable(color: Int): Drawable {
        val size = (14 * context.resources.displayMetrics.density).toInt()
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setSize(size, size)
        }
    }

    private fun initView() {
        isNeedLockFull = true //使用锁定按钮
        playbackSpeed = findViewById(R.id.playback_speed)
        playbackSpeed?.setOnClickListener {
            if (mHadPlay && !isChanging) {
                showSpeedDialog()
            }
        }
        tipView = findViewById(R.id.tip_view)
        if (mIfCurrentIsFullscreen && !VideoPlay.fullBottomProgressBar) {
            mBottomProgressBar = null
        }
        //切换选集
        episodeList = findViewById(R.id.episode_list)
        btnNext = findViewById(R.id.next)
        // P3（2026-11-25 用户反馈）：传统布局的选集由页内内嵌分组面板承担，
        // GSY 控制条的「选集/下一集」是重复入口 —— 由 Activity 置位后隐藏（沉浸式默认不置位）
        applyEpisodeUiSuppression()
        //静音按钮
        ivMute = findViewById(R.id.iv_mute)
        // P5（2026-11-25）：起播静音以设置为基线，仅本会话内手动静音切换可覆盖（不跨会话记忆）
        isMuted = VideoMutePolicy.resolveStartMuted(
            muteOnStart = VideoPlay.muteOnStart,
            sessionMuted = VideoPlay.sessionMutedOrNull,
            isNewSession = false,
        )
        updateMuteIcon()
        // 静音开关单源：点击回调和 `toggleMute()` 共用同一实现
        // （NEW-86 续 —— 原内联回调体与 `toggleMute()` 逐字重复，属同一判据两份实现）
        ivMute?.setOnClickListener { toggleMute() }
        //画面比例按钮
        tvRatio = findViewById(R.id.tv_ratio)
        tvRatio?.setOnClickListener {
            if (mHadPlay && !isChanging) {
                showRatioDialog()
            }
        }
        //音轨按钮（默认隐藏，有多音轨时显示）
        tvAudio = findViewById(R.id.tv_audio)
        tvAudio?.setOnClickListener {
            if (mHadPlay && !isChanging) {
                showAudioTrackDialog()
            }
        }
        if (VideoPlay.episodes == null) {
            episodeList?.visibility = GONE
            btnNext?.visibility = GONE
            return
        }
        episodeList?.setOnClickListener {
            if (mHadPlay && !isChanging) {
                showEpisodeDialog()
            }
        }
        btnNext?.setOnClickListener {
            VideoPlay.upDurIndex(1,this)
        }
    }


    override fun setUp(url: String?, cacheWithPlay: Boolean, cachePath: File?, title: String?): Boolean {
        initDanmaku()
        return super.setUp(url, cacheWithPlay, cachePath, title)
    }

    private fun initDanmaku() {
        // V-13：切集重建前先释放上一集的解析器/视图，避免旧实例随切集累积
        if (mParser != null || mDanmakuView != null) {
            releaseDanmaku(this)
        }
        val danmakuFile = VideoPlay.danmakuFile
        val danmakuStr = VideoPlay.danmakuStr
        if (danmakuFile == null && danmakuStr.isNullOrBlank()) {
            mToggleDanmaku?.visibility = GONE
            return
        }
        mDanmakuView = findViewById<DanmakuView>(R.id.danmaku_view)?.also {
            it.visibility = VISIBLE
        }
        //弹幕开关
        mToggleDanmaku = findViewById<TextView>(R.id.toggle_danmaku)?.also {
            it.visibility = VISIBLE
            it.setOnClickListener { //按钮事件
                VideoPlay.danmakuShow = !VideoPlay.danmakuShow
                resolveDanmakuShow()
            }
        }
        if (mDanmakuView != null) {
            // 设置最大显示行数
            val maxLinesPair = HashMap<Int?, Int?>()
            maxLinesPair[BaseDanmaku.TYPE_SCROLL_RL] = 5 // 滚动弹幕最大显示5行
            // 设置是否禁止重叠
            val overlappingEnablePair = HashMap<Int?, Boolean?>()
            overlappingEnablePair[BaseDanmaku.TYPE_SCROLL_RL] = true
            overlappingEnablePair[BaseDanmaku.TYPE_FIX_TOP] = true
            val danmakuAdapter = DanmakuAdapter(mDanmakuView)
            mDanmakuContext = DanmakuContext.create() //初始化上下文
            mDanmakuContext!!.setDanmakuStyle(IDisplayer.DANMAKU_STYLE_STROKEN, 3f) //设置弹幕类型
                .setDuplicateMergingEnabled(false) //设置是否合并重复弹幕
                .setScrollSpeedFactor(VideoPlay.danmakuSpeed) //设置弹幕滚动速度
                .setScaleTextSize(1.0f) //设置弹幕字体大小
                .setCacheStuffer(SpannedCacheStuffer(), danmakuAdapter) //设置缓存绘制填充器 图文混排使用SpannedCacheStuffer
                .setMaximumLines(maxLinesPair) //设置最大行数
                .preventOverlapping(overlappingEnablePair) //设置是否禁止重叠
            mParser = createParser(danmakuFile, danmakuStr) //加载弹幕资源文件
            mDanmakuView!!.setCallback(object : DrawHandler.Callback {
                override fun updateTimer(timer: DanmakuTimer?) {}
                override fun drawingFinished() {}
                override fun danmakuShown(danmaku: BaseDanmaku?) {}
                override fun prepared() {
                    if (mDanmakuView != null) {
                        mDanmakuView!!.start()
                        if (mDanmakuStartSeekPosition != -1L) {
                            resolveDanmakuSeek(mDanmakuStartSeekPosition)
                            mDanmakuStartSeekPosition = -1L
                        }
                        resolveDanmakuShow()
                    }
                }
            })
            mDanmakuView!!.enableDanmakuDrawingCache(true)
        }
    }

    /**
     * 弹幕是否可用（本集有弹幕数据且视图已初始化）
     *
     * `initDanmaku()` 在无弹幕数据时早退、不创建 `mDanmakuView`，故以该字段作为可用性判据；
     * 沉浸式悬浮层据此决定是否展示弹幕开关入口（与传统模式 GSY 控制条 `toggle_danmaku`
     * 在无数据时置 `GONE` 的口径一致）。
     */
    val isDanmakuAvailable: Boolean
        get() = mDanmakuView != null

    /** 当前是否显示弹幕（与传统模式 `toggle_danmaku` 共用 `VideoPlay.danmakuShow` 状态源） */
    val isDanmakuShowing: Boolean
        get() = VideoPlay.danmakuShow

    /**
     * 翻转弹幕显隐（沉浸式悬浮层开关入口）
     *
     * 与 `toggle_danmaku` 的点击逻辑完全一致：改全局状态 + 走同一 `resolveDanmakuShow()` 落显隐，
     * 保证两种布局模式的弹幕状态互通，不产生第二套状态源。
     */
    fun toggleDanmakuShow() {
        VideoPlay.danmakuShow = !VideoPlay.danmakuShow
        resolveDanmakuShow()
    }

    /**
     * 弹幕偏移
     */
    private fun resolveDanmakuSeek(time: Long) {
        if (mHadPlay && mDanmakuView != null && mDanmakuView!!.isPrepared) {
            mDanmakuView!!.seekTo(time)
        }
    }

    private fun resolveDanmakuStart(time: Long) {
        if (mHadPlay && mDanmakuView != null && mDanmakuView!!.isPrepared) {
            mDanmakuView!!.seekTo(time)
        }
    }


    private fun resolveDanmakuShow() {
        post {
            if (VideoPlay.danmakuShow) {
                if (!mDanmakuView!!.isShown) mDanmakuView!!.show()
                mToggleDanmaku?.text = context.getString(R.string.video_danmaku_off)
            } else {
                if (mDanmakuView!!.isShown) mDanmakuView!!.hide()
                mToggleDanmaku?.text = context.getString(R.string.video_danmaku_on)
            }
        }
    }

    /**
     * 创建解析器对象，解析输入流
     *
     * @param stream
     * @return
     */
    private fun createParser(danmakuFile: File?, danmakuStr: String?): BaseDanmakuParser {
        val loader = DanmakuLoaderFactory.create(DanmakuLoaderFactory.TAG_BILI)
        try {
            if (danmakuFile != null) {
                loader.load(FileInputStream(danmakuFile))
            } else if (danmakuStr != null) {
                if (danmakuStr.startsWith("http",true)) {
                    loader.load(danmakuStr)
                } else {
                    loader.load(danmakuStr.byteInputStream())
                }
            }
        } catch (e: IllegalDataException) {
            AppLog.put("VideoPlayer: release", e)
        }
        val parser: BaseDanmakuParser = BiliDanmukuParser()
        val dataSource = loader.dataSource
        parser.load(dataSource)
        return parser
    }

    /**
     * 选集弹框（video-cache-and-multiep R7 / V4 统一入口）。
     *
     * 书源目录与订阅源集数**共用**同一分组弹框；选择后立即切集播放，
     * 订阅源分支额外 postEvent 通知页内选集高亮刷新。
     */
    private fun showEpisodeDialog() {
        if (!mHadPlay) return
        val bookEpisodes = VideoPlay.episodes
        val rssEpisodes = VideoPlay.rssEpisodes
        val titles: List<String>
        val currentIndex: Int
        when {
            !bookEpisodes.isNullOrEmpty() -> {
                titles = bookEpisodes.map { it.title }
                currentIndex = VideoPlay.chapterInVolumeIndex
            }
            !rssEpisodes.isNullOrEmpty() -> {
                titles = rssEpisodes.map { it.title }
                currentIndex = VideoPlay.rssEpisodeIndex
            }
            else -> return
        }
        isChanging = true
        val choiceEpisodeDialog = ChoiceEpisodeDialog(mContext)
        choiceEpisodeDialog.initListByTitles(titles, object :
            ChoiceEpisodeDialog.OnListItemClickListener {
            override fun onItemClick(position: Int) {
                if (!bookEpisodes.isNullOrEmpty()) {
                    VideoPlay.chapterInVolumeIndex = position
                    VideoPlay.saveRead(0)
                    VideoPlay.startPlay(this@VideoPlayer)
                } else {
                    val episodes = VideoPlay.rssEpisodes ?: return
                    VideoPlay.rssEpisodeIndex = position
                    VideoPlay.playRssEpisode(this@VideoPlayer, episodes[position])
                    postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
                }
            }

            override fun finishDialog() {
                isChanging = false
            }
        }, currentIndex)
        choiceEpisodeDialog.show()
    }

    private fun showSpeedDialog() {
        if (!mHadPlay) {
            return
        }
        isChanging = true
        val choiceSpeedDialog = ChoiceSpeedDialog(mContext)
        // video-cache-and-multiep R9 / V5：档位来源收敛到 ChoiceSpeedDialog.SPEED_VALUES
        // （去掉 0.5x，常用档位正好一排 5 个；更高档位横向滑动可达）
        choiceSpeedDialog.initList(ChoiceSpeedDialog.SPEED_VALUES, object :
            ChoiceSpeedDialog.OnListItemClickListener {
            @SuppressLint("SetTextI18n")
            override fun onItemClick(value: Float) {
                playSpeed = value
                setSpeed(playSpeed, true)
                if (playSpeed != 1.0f) {
                    playbackSpeed?.text = "${playSpeed}X"
                    showOverlayTip(context.getString(R.string.video_speed_playing, playSpeed), 2000)
                } else {
                    playbackSpeed?.text = context.getString(R.string.video_speed)
                }
            }

            override fun finishDialog() {
                isChanging = false
            }
        }, currentSpeed = playSpeed)
        choiceSpeedDialog.show()
    }

    private fun showRatioDialog() {
        isChanging = true
        val ratios = arrayOf(
            context.getString(R.string.video_ratio_default),
            context.getString(R.string.video_ratio_16_9),
            context.getString(R.string.video_ratio_4_3),
            context.getString(R.string.video_ratio_fill)
        )
        // video-player-theme-unify：改 alert() 扩展走项目主题，替代原生 AlertDialog
        context.alert(title = context.getString(R.string.video_ratio)) {
            singleChoiceItems(ratios, currentRatioIndex) { dialog, which ->
                currentRatioIndex = which
                applyRatio(which)
                tvRatio?.text = if (which == 0) {
                    context.getString(R.string.video_ratio_button)
                } else {
                    ratios[which]
                }
                dialog.dismiss()
            }
            onDismiss { isChanging = false }
        }
    }

    private fun applyRatio(index: Int) {
        val showType = when (index) {
            1 -> GSYVideoType.SCREEN_TYPE_16_9     // 16:9
            2 -> GSYVideoType.SCREEN_TYPE_4_3      // 4:3
            3 -> GSYVideoType.SCREEN_TYPE_FULL     // 填充
            else -> GSYVideoType.SCREEN_TYPE_DEFAULT  // 默认
        }
        GSYVideoType.setShowType(showType)
        // 触发重新测量以应用新的比例
        mTextureView?.requestLayout()
        val labels = arrayOf(
            context.getString(R.string.video_ratio_default),
            context.getString(R.string.video_ratio_16_9),
            context.getString(R.string.video_ratio_4_3),
            context.getString(R.string.video_ratio_fill)
        )
        showOverlayTip(context.getString(R.string.video_ratio_playing, labels[index]), 2000)
    }

    private fun showAudioTrackDialog() {
        val tracks = getGSYVideoManager().getAudioTracks()
        if (tracks.size <= 1) {
            showOverlayTip(context.getString(R.string.video_no_audio_track), 2000)
            return
        }
        isChanging = true
        val labels = tracks.map { it.second }.toTypedArray()
        // video-player-theme-unify：改 alert() 扩展走项目主题，替代原生 AlertDialog
        context.alert(title = context.getString(R.string.video_audio_track)) {
            items(labels.toList()) { dialog, _, which ->
                val trackIndex = tracks[which].first
                getGSYVideoManager().selectAudioTrack(trackIndex)
                showOverlayTip(
                    context.getString(R.string.video_audio_track_playing, labels[which]),
                    2000
                )
                dialog.dismiss()
            }
            onDismiss { isChanging = false }
        }
    }

    override fun updateStartImage() {
        if (mIfCurrentIsFullscreen) {
            if (mStartButton is ImageView) {
                val imageView = mStartButton as ImageView
                when (mCurrentState) {
                    CURRENT_STATE_PLAYING -> {
                        imageView.setImageResource(R.drawable.ic_pause_24dp)
                    }
                    CURRENT_STATE_ERROR -> {
                        imageView.setImageResource(R.drawable.ic_pause_outline_24dp)
                    }
                    else -> {
                        imageView.setImageResource(R.drawable.ic_play_24dp)
                    }
                }
            }
        } else {
            super.updateStartImage()
        }
    }

    override fun onError(what: Int, extra: Int) {
        super.onError(what, extra)
        VideoPlay.saveRead()
        mSeekOnStart = VideoPlay.durChapterPos.toLong()
    }


    /**
     * 处理播放器在全屏切换时，弹幕显示的逻辑
     * 需要格外注意的是，因为全屏和小屏，是切换了播放器，所以需要同步之间的弹幕状态
     */
    override fun startWindowFullscreen(
        context: Context?,
        actionBar: Boolean,
        statusBar: Boolean
    ): VideoPlayer? {
        val gsyBaseVideoPlayer = super.startWindowFullscreen(context, actionBar, statusBar)
        if (gsyBaseVideoPlayer != null) {
            val gsyVideoPlayer = gsyBaseVideoPlayer as VideoPlayer
            // video-player-theme-unify：全屏新建实例同步应用主题高亮
            gsyVideoPlayer.applyThemeColors()
            //对弹幕设置偏移记录
//            gsyVideoPlayer.mDanmakuView = this.mDanmakuView
            gsyVideoPlayer.mDanmakuStartSeekPosition = this.getCurrentPositionWhenPlaying()
            onPrepareDanmaku(gsyVideoPlayer)
        }
        return gsyBaseVideoPlayer
    }

    /**
     * 处理播放器在退出全屏时，弹幕显示的逻辑
     * 需要格外注意的是，因为全屏和小屏，是切换了播放器，所以需要同步之间的弹幕状态
     */
    override fun resolveNormalVideoShow(
        oldF: View?,
        vp: ViewGroup?,
        gsyVideoPlayer: GSYVideoPlayer?
    ) {
        super.resolveNormalVideoShow(oldF, vp, gsyVideoPlayer)
        // video-player-theme-unify：退出全屏后小屏播放器保持主题高亮
        applyThemeColors()
        if (gsyVideoPlayer != null) {
            val videoPlayer = gsyVideoPlayer as VideoPlayer
            if (mDanmakuView != null && mDanmakuView!!.isPrepared) {
                resolveDanmakuSeek(videoPlayer.getCurrentPositionWhenPlaying())
                resolveDanmakuShow()
                releaseDanmaku(videoPlayer)
            }
        }
    }

    override fun release() {
        super.release()
        releaseDanmaku(this)
    }

    /**********以下重载GSYVideoPlayer的GSYVideoViewBridge相关实现***********/
    override fun getGSYVideoManager(): ExoVideoManager {
        return VideoPlay.videoManager.apply { initContext(context.applicationContext) }
    }
    public override fun backFromFull(context: Context?): Boolean {
        return VideoPlay.backFromWindowFull(context)
    }
    override fun releaseVideos() {
        VideoPlay.releaseAllVideos()
    }

    override fun getFullId(): Int {
        return ExoVideoManager.FULLSCREEN_ID
    }

    override fun getSmallId(): Int {
        return ExoVideoManager.SMALL_ID
    }
    override fun setDisplay(surface: Surface?) {
        if (surface != null && mTextureView.getShowView() is SurfaceView) {
            val surfaceView = (mTextureView.getShowView() as SurfaceView?)
            gsyVideoManager.setDisplayNew(surfaceView)
        } else if (surface != null) {
            gsyVideoManager.setDisplay(surface)
        } else {
            gsyVideoManager.setDisplayNew(null)
        }
    }
    fun nextUI() { resetProgressAndTime() }


    //播放器转移
    fun setSurfaceToPlay() {
        addTextureView()
        gsyVideoManager.setListener(this)
        checkoutState()
    }

    var needDestroy: Boolean = true
    override fun onSurfaceDestroyed(surface: Surface?): Boolean {
        if (needDestroy) {
            return super.onSurfaceDestroyed(surface)
        } else {
            releaseSurface(surface)
            needDestroy = true
            return true
        }
    }

    fun saveState(): VideoPlayer {
        return this
    }

    fun cloneState(switchVideo: StandardGSYVideoPlayer) {
        cloneParams(switchVideo, this)
    }
}
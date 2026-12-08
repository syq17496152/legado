package io.legado.app.service

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
import android.os.Bundle
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import androidx.media.AudioFocusRequestCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.Status
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.MediaHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.player.AudioTimerFade
import io.legado.app.help.player.PlaybackErrorAction
import io.legado.app.help.player.PlaybackErrorPolicy
import io.legado.app.help.player.PlaybackErrorSession
import io.legado.app.model.AudioPlay
import io.legado.app.model.ListeningPlaybackCoordinator
import io.legado.app.model.ReadAloud
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.getMediaItem
import io.legado.app.receiver.MediaButtonReceiver
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.broadcastPendingIntent
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.postEvent
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import splitties.init.appCtx
import splitties.systemservices.audioManager
import splitties.systemservices.notificationManager
import splitties.systemservices.powerManager
import splitties.systemservices.wifiManager

/**
 * 音频播放服务
 */
class AudioPlayService : BaseService(),
    AudioManager.OnAudioFocusChangeListener,
    Player.Listener {

    companion object {
        @JvmStatic
        var isRun = false
            private set

        @JvmStatic
        var pause = true
            private set

        @JvmStatic
        var timeMinute: Int = 0

        @JvmStatic
        var playSpeed: Float = 1f

        var url: String = ""
            private set

        private const val MEDIA_SESSION_ACTIONS = (PlaybackStateCompat.ACTION_PLAY
                or PlaybackStateCompat.ACTION_PAUSE
                or PlaybackStateCompat.ACTION_PLAY_PAUSE
                or PlaybackStateCompat.ACTION_SEEK_TO
                or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                or PlaybackStateCompat.ACTION_SKIP_TO_NEXT)

        private const val APP_ACTION_STOP = "Stop"
        private const val APP_ACTION_TIMER = "Timer"
    }

    private val useWakeLock = AppConfig.audioPlayUseWakeLock
    private val wakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legado:AudioPlayService")
            .apply {
                this.setReferenceCounted(false)
            }
    }
    private val wifiLock by lazy {
        @Suppress("DEPRECATION")
        wifiManager?.createWifiLock(WIFI_MODE_FULL_HIGH_PERF, "legado:AudioPlayService")?.apply {
            setReferenceCounted(false)
        }
    }
    private val mFocusRequest: AudioFocusRequestCompat by lazy {
        MediaHelp.buildAudioFocusRequestCompat(this)
    }
    private val exoPlayer: ExoPlayer by lazy {
        ExoPlayerHelper.createHttpExoPlayer(this)
    }
    private val mediaSessionCompat by lazy {
        MediaSessionCompat(this, "readAloud")
    }
    private var broadcastReceiver: BroadcastReceiver? = null
    private var needResumeOnAudioFocusGain = false
    private var position = AudioPlay.book?.durChapterPos ?: 0
    private var dsJob: Job? = null
    private var upNotificationJob: Coroutine<*>? = null
    private var upPlayProgressJob: Job? = null

    /** R13：定时收尾渐弱任务（非空即表示正在渐弱，用于避免重复启动与漏恢复音量） */
    private var fadeOutJob: Job? = null

    /** W2 / REQ-13：听书播放错误自愈记账（上限 3 次 + 冷却 60s；与播放会话同生命周期）。 */
    private val playbackErrorSession = PlaybackErrorSession()
    private var cover: Bitmap =
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.icon_read_book)

    override fun onCreate() {
        super.onCreate()
        isRun = true
        exoPlayer.addListener(this)
        AudioPlay.registerService(this)
        initMediaSession()
        initBroadcastReceiver()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        doDs()
        execute {
            ImageLoader
                .loadBitmap(this@AudioPlayService, AudioPlay.book?.getDisplayCover())
                .submit()
                .get()
        }.onSuccess {
            if (it.width > 16 && it.height > 16) {
                cover = it
                upMediaMetadata()
                upAudioPlayNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                IntentAction.play, IntentAction.playNew -> {
                    exoPlayer.stop()
                    upPlayProgressJob?.cancel()
                    // R13：切集/新播放会话一律取消渐弱并恢复音量（否则新集起播即静音）
                    cancelFadeOut()
                    // W2 / REQ-13：新播放会话复位错误自愈记账（切章/切书不继承历史失败预算）
                    playbackErrorSession.reset()
                    pause = false
                    position = when (action) {
                        IntentAction.playNew -> 0
                        else -> AudioPlay.book?.durChapterPos ?: 0
                    }
                    url = AudioPlay.durPlayUrl
                    if (playSpeed != 1f) {
                        upSpeed(playSpeed)
                    }
                    upMediaSessionPlaybackState(PlaybackStateCompat.STATE_BUFFERING)
                    play()
                }

                IntentAction.stopPlay -> {
                    exoPlayer.stop()
                    upPlayProgressJob?.cancel()
                    cancelFadeOut()
                    AudioPlay.status = Status.STOP
                    upMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED)
                    postEvent(EventBus.AUDIO_STATE, Status.STOP)
                    pause = true
                    upAudioPlayNotification()
                }

                IntentAction.pause -> pause()
                IntentAction.resume -> resume()
                IntentAction.prev -> AudioPlay.prev()
                IntentAction.next -> AudioPlay.next()
                IntentAction.setSpeed -> upSpeed(intent.getFloatExtra("speed", 1f))
                // R13：跳过静音开关对现有播放器实例实时生效（偏好已由 UI 侧落盘）
                IntentAction.setSkipSilence ->
                    upSkipSilence(intent.getBooleanExtra("enabled", AppConfig.audioSkipSilence))
                IntentAction.addTimer -> addTimer()
                IntentAction.setTimer -> setTimer(intent.getIntExtra("minute", 0))
                IntentAction.adjustProgress -> {
                    adjustProgress(intent.getIntExtra("position", position))
                }

                IntentAction.stop -> stopSelf()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        super.onDestroy()
        // R22（B4）：释放听书播放权（模式不匹配会被忽略 ⇒ 不会误清朗读占用）
        ListeningPlaybackCoordinator.release(ListeningPlaybackCoordinator.Mode.AUDIO_PLAY)
        if (useWakeLock) {
            wakeLock.release()
            wifiLock?.release()
        }
        // R13：服务销毁时取消渐弱任务（播放器即将释放，不再回写音量）
        cancelFadeOut(restoreVolume = false)
        isRun = false
        abandonFocus()
        exoPlayer.release()
        // 终态必须在下发前 MediaSession 仍有效：原顺序先 release 再 setPlaybackState，
        // 终态实际被丢弃（锁屏/蓝牙停在旧的暂停态）。
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED)
        mediaSessionCompat.release()
        unregisterReceiver(broadcastReceiver)
        AudioPlay.status = Status.STOP
        postEvent(EventBus.AUDIO_STATE, Status.STOP)
        AudioPlay.unregisterService()
        upNotificationJob?.invokeOnCompletion {
            notificationManager.cancel(NotificationId.AudioPlayService)
        }
    }

    /**
     * 播放音频
     */
    @OptIn(UnstableApi::class)
    @SuppressLint("WakelockTimeout")
    private fun play() {
        // R22（B4）：听书与朗读互斥 —— 起播前终止正在进行的朗读（两向互斥的唯一入口）
        ListeningPlaybackCoordinator.acquire(ListeningPlaybackCoordinator.Mode.AUDIO_PLAY) { mode ->
            if (mode == ListeningPlaybackCoordinator.Mode.READ_ALOUD) {
                // 走既有朗读停止通道（下发 stop action；非阻塞，符合协调器回调约束）
                ReadAloud.stop(this)
            }
        }
        if (useWakeLock) {
            wakeLock.acquire()
            wifiLock?.acquire()
        }
        upAudioPlayNotification()
        if (!requestFocus()) {
            return
        }
        val book = AudioPlay.book
        execute(context = Main) {
            AudioPlay.status = Status.STOP
            postEvent(EventBus.AUDIO_STATE, Status.STOP)
            upPlayProgressJob?.cancel()
            if (url.isJsonArray()) {
                val mediaSource = ExoPlayerHelper.getMediaSource(this@AudioPlayService, url)
                if (mediaSource ==  null) {
                    NoStackTraceException("url格式错误")
                    return@execute
                }
                exoPlayer.setMediaSource(mediaSource)
                position = 0
            } else {
                val analyzeUrl = AnalyzeUrl(
                    url,
                    source = AudioPlay.bookSource,
                    ruleData = book,
                    chapter = AudioPlay.durChapter,
                    coroutineContext = coroutineContext
                )
                exoPlayer.setMediaItem(analyzeUrl.getMediaItem())
            }
            exoPlayer.playWhenReady = true
            // R13：跳过静音参数在每次准备播放时下发（偏好可能在播放器实例创建后才被修改）
            upSkipSilence(AppConfig.audioSkipSilence)
            //获取片头设定
            val skipStartMs = (book?.getOpenCredits() ?: 0) * 1000L
            val playtime = if (position == 0) skipStartMs else position.toLong()
            exoPlayer.seekTo(playtime)
            exoPlayer.prepare()
        }.onError {
            AppLog.put("播放出错\n${it.localizedMessage}", it)
            toastOnUi("$url ${it.localizedMessage}")
            stopSelf()
        }
    }

    /**
     * 暂停播放
     */
    private fun pause(abandonFocus: Boolean = true) {
        if (useWakeLock) {
            wakeLock.release()
            wifiLock?.release()
        }
        try {
            pause = true
            // R13：暂停即取消渐弱并恢复音量，避免「暂停后再播没声音」
            cancelFadeOut()
            if (abandonFocus) {
                abandonFocus()
            }
            upPlayProgressJob?.cancel()
            position = exoPlayer.currentPosition.toInt()
            if (exoPlayer.isPlaying) exoPlayer.pause()
            upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PAUSED)
            AudioPlay.status = Status.PAUSE
            postEvent(EventBus.AUDIO_STATE, Status.PAUSE)
            upAudioPlayNotification()
        } catch (e: Exception) {
            e.printOnDebug()
        }
    }

    /**
     * 恢复播放
     */
    @SuppressLint("WakelockTimeout")
    private fun resume() {
        if (useWakeLock) {
            wakeLock.acquire()
            wifiLock?.acquire()
        }
        try {
            pause = false
            if (url.isEmpty()) {
                AudioPlay.loadOrUpPlayUrl()
                return
            }
            if (exoPlayer.playbackState == Player.STATE_IDLE) {
                // 如果播放器处于空闲状态，重新开始播放
                position = 0
                play()
                return
            }
            if (!exoPlayer.isPlaying) {
                exoPlayer.play()
            }
            upPlayProgress()
            AudioPlay.status = Status.PLAY
            postEvent(EventBus.AUDIO_STATE, Status.PLAY)
            upAudioPlayNotification()
        } catch (e: Exception) {
            e.printOnDebug()
            stopSelf()
        }
    }

    /**
     * 调节进度
     */
    private fun adjustProgress(position: Int) {
        this.position = position
        exoPlayer.seekTo(position.toLong())
    }

    /**
     * 调节速度
     */
    private fun upSpeed(speed: Float) {
        kotlin.runCatching {
            playSpeed = speed
            exoPlayer.setPlaybackSpeed(playSpeed)
            postEvent(EventBus.AUDIO_SPEED, playSpeed)
        }
    }

    /**
     * R13：下发「跳过静音」参数；失败只记日志不中断播放（部分设备/解码器不支持该 AudioProcessor）。
     */
    private fun upSkipSilence(enabled: Boolean) {
        kotlin.runCatching {
            exoPlayer.skipSilenceEnabled = enabled
        }.onFailure {
            AppLog.put("AudioPlaySkipSilence: 设置失败 ${it.localizedMessage}")
        }
    }

    /**
     * R13：开始定时收尾渐弱（仅最后 30 秒）。已在渐弱时重复调用直接忽略。
     */
    private fun startFadeOut() {
        if (fadeOutJob != null) return
        AppLog.putInfo("AudioTimerFade: start ${AudioTimerFade.DURATION_MS}ms")
        fadeOutJob = lifecycleScope.launch {
            var elapsed = 0L
            while (isActive && elapsed < AudioTimerFade.DURATION_MS) {
                delay(AudioTimerFade.STEP_MS)
                elapsed += AudioTimerFade.STEP_MS
                kotlin.runCatching {
                    exoPlayer.volume = AudioTimerFade.volumeAt(elapsed)
                }
            }
        }
    }

    /**
     * R13：取消渐弱并（默认）恢复原始音量。未处于渐弱时直接返回，避免无谓创建播放器/写音量。
     */
    private fun cancelFadeOut(restoreVolume: Boolean = true) {
        val job = fadeOutJob ?: return
        job.cancel()
        fadeOutJob = null
        if (restoreVolume) {
            kotlin.runCatching { exoPlayer.volume = 1f }
        }
        AppLog.putInfo("AudioTimerFade: cancel restoreVolume=$restoreVolume")
    }

    /**
     * 播放状态监控
     */
    override fun onPlaybackStateChanged(playbackState: Int) {
        super.onPlaybackStateChanged(playbackState)
        when (playbackState) {
            Player.STATE_IDLE -> {
                // 空闲
            }

            Player.STATE_BUFFERING -> {
                // 缓冲中
            }

            Player.STATE_READY -> {
                // 准备好
                AudioPlay.upLoading(false)
                if (exoPlayer.playWhenReady) {
                    AudioPlay.status = Status.PLAY
                    postEvent(EventBus.AUDIO_STATE, Status.PLAY)
                } else {
                    AudioPlay.status = Status.PAUSE
                    postEvent(EventBus.AUDIO_STATE, Status.PAUSE)
                }
                postEvent(EventBus.AUDIO_SIZE, exoPlayer.duration.toInt())
                upMediaMetadata()
                upPlayProgress()
                AudioPlay.saveDurChapter(exoPlayer.duration)
            }

            Player.STATE_ENDED -> {
                // 结束
                upPlayProgressJob?.cancel()
                AudioPlay.playPositionChanged(exoPlayer.duration.toInt())
                AudioPlay.next()
            }
        }
        upAudioPlayNotification()
    }

    private fun upMediaMetadata() {
        val metadata = MediaMetadataCompat.Builder()
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, cover)
            .putText(MediaMetadataCompat.METADATA_KEY_TITLE, AudioPlay.durChapter?.title ?: "null")
            .putText(MediaMetadataCompat.METADATA_KEY_ARTIST, AudioPlay.book?.name ?: "null")
            .putText(MediaMetadataCompat.METADATA_KEY_ALBUM, AudioPlay.book?.author ?: "null")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, exoPlayer.duration)
            .build()
        mediaSessionCompat.setMetadata(metadata)
    }

    /**
     * 播放错误事件（W2 / REQ-13 / AD-04：**由「零自愈」补齐为「有界自愈」**）。
     *
     * 裁决走 [PlaybackErrorPolicy] 单一来源（与视频侧 `Exo2MediaPlayer` 终端点同表）：
     * - [PlaybackErrorAction.SELF_HEAL]（网络抖动 / 直播追帧）：**同源原地续播**（保留位置重新 prepare）；
     * - [PlaybackErrorAction.DEGRADE]（HTTP 状态 / 资源 / 解析类）：**重新经书源规则取播放地址**（换链）后由
     *   既有播放通道续播（不在本回调内 release/stop，避免与既有播放权协调器冲突）；
     * - [PlaybackErrorAction.ABORT]（解码 / DRM / 未知，**不可自愈类不换线**）与预算耗尽（上限 3 次 + 冷却
     *   60s，见 [PlaybackErrorSession]）：走原有终止逻辑（状态置 STOP + 非空错误提示）。
     *
     * 会话生命周期：`IntentAction.play/playNew` 与 `onDestroy` 处复位记账，避免跨章节/跨书串扰。
     */
    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        val kind = PlaybackErrorPolicy.classify(error.errorCode)
        val action = playbackErrorSession.decide(kind)
        // 诊断日志（日志子规范：功能优化须留可定位日志；仅技术字段，无 URL/Cookie）
        AppLog.putInfo(
            "AudioPlaybackSelfHeal: kind=$kind, action=$action, " +
                "code=${error.errorCode}(${error.errorCodeName}), " +
                "attempts=${playbackErrorSession.attempts}/${PlaybackErrorPolicy.MAX_ATTEMPTS}, " +
                "cooling=${playbackErrorSession.isCoolingDown()}"
        )
        when (action) {
            PlaybackErrorAction.SELF_HEAL -> {
                val resumed = runCatching {
                    exoPlayer.seekTo(exoPlayer.currentPosition.coerceAtLeast(0L))
                    exoPlayer.prepare()
                }.isSuccess
                AppLog.put("AudioPlaybackSelfHeal: SELF_HEAL 原地续播, ok=$resumed")
                if (!resumed) handleAudioPlayFatal(error)
            }

            PlaybackErrorAction.DEGRADE -> {
                AppLog.put("AudioPlaybackSelfHeal: DEGRADE 重新取播放地址（换链）")
                AudioPlay.reloadPlayUrl()
            }

            PlaybackErrorAction.ABORT -> handleAudioPlayFatal(error)
        }
    }

    /**
     * 播放失败的终止档（原有行为，逐行保留）：状态置 STOP + 加载态复位 + 非空错误提示。
     */
    private fun handleAudioPlayFatal(error: PlaybackException) {
        AudioPlay.status = Status.STOP
        postEvent(EventBus.AUDIO_STATE, Status.STOP)
        AudioPlay.upLoading(false)
        val errorMsg = "音频播放出错\n${error.errorCodeName} ${error.errorCode}"
        AppLog.put(errorMsg, error)
        toastOnUi(errorMsg)
    }

    private fun setTimer(minute: Int) {
        timeMinute = minute
        doDs()
    }

    private fun addTimer() {
        if (timeMinute == 180) {
            timeMinute = 0
        } else {
            timeMinute += 10
            if (timeMinute > 180) timeMinute = 180
        }
        doDs()
    }

    /**
     * 定时
     */
    private fun doDs() {
        postEvent(EventBus.AUDIO_DS, timeMinute)
        upAudioPlayNotification()
        dsJob?.cancel()
        // R13：定时值变更（含取消定时）一律撤销进行中的渐弱并恢复音量
        cancelFadeOut()
        dsJob = lifecycleScope.launch {
            while (isActive) {
                delay(60000)
                if (!pause) {
                    if (timeMinute >= 0) {
                        timeMinute--
                    }
                    // R13：剩最后 1 分钟 ⇒ 30 秒后开始渐弱，正好在 timeMinute 归零时收到 0
                    if (timeMinute == 1) {
                        startFadeOut()
                    }
                    if (timeMinute == 0) {
                        // 收敛到停止点：先取消渐弱任务（播放器马上停，无需回写音量）
                        cancelFadeOut(restoreVolume = false)
                        AudioPlay.stop()
                        postEvent(EventBus.AUDIO_DS, timeMinute)
                        break
                    }
                }
                postEvent(EventBus.AUDIO_DS, timeMinute)
                upAudioPlayNotification()
            }
        }
    }

    /**
     * 每隔0.5秒发送播放进度
     */
    private fun upPlayProgress() {
        upPlayProgressJob?.cancel()
        upPlayProgressJob = lifecycleScope.launch {
            val skipEnds = AudioPlay.book?.getCloseCredits() ?: 0
            while (isActive) {
                val durP = exoPlayer.currentPosition
                //更新buffer位置
                AudioPlay.playPositionChanged(durP.toInt())
                // W3 / REQ-15（AD-06）：播放中周期性结清听书时长（节流在 AudioPlay.upReadTime 内部，
                // 10s 一次写库）；暂停态不结算（避免把暂停时间算作听书时长）。
                if (!pause) {
                    AudioPlay.upReadTime()
                }
                postEvent(EventBus.AUDIO_BUFFER_PROGRESS, exoPlayer.bufferedPosition.toInt())
                postEvent(EventBus.AUDIO_PROGRESS, AudioPlay.durChapterPos)
                postEvent(EventBus.AUDIO_SIZE, exoPlayer.duration.toInt())
                upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
                //更新歌词
                AudioPlay.callback?.upLyricP(durP.toInt())
                // === 添加片尾跳过检查 ===
                if (skipEnds > 0) {
                    val duration = exoPlayer.duration
                    if (duration > 0) {
                        val skipThreshold = duration - (skipEnds * 1000L)
                        if (durP >= skipThreshold) {
                            //同Player.STATE_ENDED
                            upPlayProgressJob?.cancel()
                            AudioPlay.playPositionChanged(exoPlayer.duration.toInt())
                            pause = true
                            AudioPlay.next()
                        }
                    }
                }
                delay(500)
            }
        }
    }

    /**
     * 更新媒体状态
     */
    private fun upMediaSessionPlaybackState(state: Int) {
        mediaSessionCompat.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(MEDIA_SESSION_ACTIONS)
                .setState(state, exoPlayer.currentPosition, 1f)
                .setBufferedPosition(exoPlayer.bufferedPosition)
                .addCustomAction(
                    APP_ACTION_STOP,
                    getString(R.string.stop),
                    R.drawable.ic_stop_black_24dp
                )
                .addCustomAction(
                    APP_ACTION_TIMER,
                    getString(R.string.set_timer),
                    R.drawable.ic_time_add_24dp
                )
                .build()
        )
    }

    /**
     * 初始化MediaSession, 注册多媒体按钮
     */
    @SuppressLint("UnspecifiedImmutableFlag")
    private fun initMediaSession() {
        mediaSessionCompat.setFlags(
            MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        mediaSessionCompat.setCallback(object : MediaSessionCompat.Callback() {
            override fun onSeekTo(pos: Long) {
                position = pos.toInt()
                exoPlayer.seekTo(pos)
            }

            override fun onMediaButtonEvent(mediaButtonEvent: Intent): Boolean {
                return MediaButtonReceiver.handleIntent(this@AudioPlayService, mediaButtonEvent)
            }

            override fun onPlay() = resume()

            override fun onPause() = pause()

            override fun onCustomAction(action: String?, extras: Bundle?) {
                action ?: return

                when (action) {
                    APP_ACTION_STOP -> stopSelf()
                    APP_ACTION_TIMER -> addTimer()
                }
            }

            override fun onSkipToPrevious() {
                super.onSkipToPrevious()
                AudioPlay.prev()
            }

            override fun onSkipToNext() {
                super.onSkipToNext()
                AudioPlay.next()
            }

        })
        mediaSessionCompat.setMediaButtonReceiver(
            broadcastPendingIntent<MediaButtonReceiver>(Intent.ACTION_MEDIA_BUTTON)
        )
        mediaSessionCompat.isActive = true
    }

    /**
     * 断开耳机监听
     */
    private fun initBroadcastReceiver() {
        broadcastReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY == intent.action) {
                    pause()
                }
            }
        }
        val intentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        registerReceiver(broadcastReceiver, intentFilter)
    }

    /**
     * 音频焦点变化
     */
    override fun onAudioFocusChange(focusChange: Int) {
        if (AppConfig.ignoreAudioFocus) {
            AppLog.put("忽略音频焦点处理(有声)")
            return
        }
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (needResumeOnAudioFocusGain) {
                    AppLog.put("音频焦点获得,继续播放")
                    resume()
                } else {
                    AppLog.put("音频焦点获得")
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                AppLog.put("音频焦点丢失,暂停播放")
                pause()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                AppLog.put("音频焦点暂时丢失并会很快再次获得,暂停播放")
                if (!pause) {
                    needResumeOnAudioFocusGain = true
                    pause(false)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 短暂丢失焦点，这种情况是被其他应用申请了短暂的焦点希望其他声音能压低音量（或者关闭声音）凸显这个声音（比如短信提示音），
                AppLog.put("音频焦点短暂丢失,不做处理")
            }
        }
    }

    private fun createNotification(): NotificationCompat.Builder {
        var nTitle: String = when {
            pause -> getString(R.string.audio_pause)
            timeMinute in 1..60 -> getString(
                R.string.playing_timer,
                timeMinute
            )

            else -> getString(R.string.audio_play_t)
        }
        nTitle += ": ${AudioPlay.book?.name}"
        var nSubtitle = AudioPlay.durChapter?.title
        if (nSubtitle.isNullOrEmpty()) {
            nSubtitle = getString(R.string.audio_play_s)
        }
        val builder = NotificationCompat
            .Builder(this@AudioPlayService, AppConst.channelIdReadAloud)
            .setSmallIcon(R.drawable.ic_volume_up)
            .setSubText(getString(R.string.audio))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(nTitle)
            .setContentText(nSubtitle)
            .setContentIntent(
                activityPendingIntent<AudioPlayActivity>("activity")
            )
        builder.setLargeIcon(cover)
        builder.addAction(
            R.drawable.ic_skip_previous,
            getString(R.string.previous),
            servicePendingIntent<AudioPlayService>(IntentAction.prev)
        )
        if (pause) {
            builder.addAction(
                R.drawable.ic_play_24dp,
                getString(R.string.resume),
                servicePendingIntent<AudioPlayService>(IntentAction.resume)
            )
        } else {
            builder.addAction(
                R.drawable.ic_pause_24dp,
                getString(R.string.pause),
                servicePendingIntent<AudioPlayService>(IntentAction.pause)
            )
        }
        builder.addAction(
            R.drawable.ic_skip_next,
            getString(R.string.next),
            servicePendingIntent<AudioPlayService>(IntentAction.next)
        )
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.stop),
            servicePendingIntent<AudioPlayService>(IntentAction.stop)
        )
        builder.addAction(
            R.drawable.ic_time_add_24dp,
            getString(R.string.set_timer),
            servicePendingIntent<AudioPlayService>(IntentAction.addTimer)
        )
        builder.setStyle(
            androidx.media.app.NotificationCompat.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2)
                .setMediaSession(mediaSessionCompat.sessionToken)
        )
        builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        return builder
    }

    private fun upAudioPlayNotification() {
        upNotificationJob = execute {
            try {
                val notification = createNotification()
                notificationManager.notify(NotificationId.AudioPlayService, notification.build())
            } catch (e: Exception) {
                AppLog.put("创建音频播放通知出错,${e.localizedMessage}", e, true)
            }
        }
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        execute {
            try {
                val notification = createNotification()
                startForeground(NotificationId.AudioPlayService, notification.build())
            } catch (e: Exception) {
                AppLog.put("创建音频播放通知出错,${e.localizedMessage}", e, true)
                //创建通知出错不结束服务就会崩溃,服务必须绑定通知
                stopSelf()
            }
        }
    }

    /**
     * 请求音频焦点
     * @return 音频焦点
     */
    private fun requestFocus(): Boolean {
        if (AppConfig.ignoreAudioFocus) {
            return true
        }
        return MediaHelp.requestFocus(mFocusRequest)
    }

    /**
     * 放弃音频焦点
     */
    private fun abandonFocus() {
        @Suppress("DEPRECATION")
        audioManager.abandonAudioFocus(this)
    }

}
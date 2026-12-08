package io.legado.app.model

import android.annotation.SuppressLint
import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.core.content.edit
import com.shuyu.gsyvideoplayer.listener.GSYMediaPlayerListener
import com.shuyu.gsyvideoplayer.utils.CommonUtil
import com.shuyu.gsyvideoplayer.video.StandardGSYVideoPlayer
import com.shuyu.gsyvideoplayer.video.base.GSYBaseVideoPlayer
import com.shuyu.gsyvideoplayer.video.base.GSYVideoView
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.EventBus
import io.legado.app.constant.SourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.help.player.PlaybackErrorKind
import io.legado.app.help.player.PlaybackErrorSession
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssEpisode
import io.legado.app.data.entities.RssReadRecord
import io.legado.app.data.entities.RssRoute
import io.legado.app.data.entities.RssSource
import io.legado.app.help.exoplayer.FirstFramePreloader
import io.legado.app.help.exoplayer.VideoPreloader
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.video.VideoTrace
import io.legado.app.help.exoplayer.VideoPrefiller
import io.legado.app.help.exoplayer.VideoSegmentPrefetcher
import io.legado.app.help.exoplayer.SegmentPrefetchPolicy
import io.legado.app.data.entities.RssStar
import io.legado.app.help.CacheManager
import io.legado.app.help.book.getDanmaku
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.update
import io.legado.app.help.book.isVideo
import io.legado.app.help.source.isVideoSource
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.gsyVideo.ExoVideoManager
import io.legado.app.help.gsyVideo.ExoVideoManager.Companion.FULLSCREEN_ID
import io.legado.app.help.gsyVideo.FloatingPlayer
import io.legado.app.help.gsyVideo.VideoPlayer
import io.legado.app.help.video.AdvanceCountdown
import io.legado.app.help.video.AdvanceTarget
import io.legado.app.help.video.EndedTokenDeduper
import io.legado.app.help.video.EntryContext
import io.legado.app.help.video.EntryModeResolver
import io.legado.app.help.video.EpisodeAdvancePolicy
import io.legado.app.help.video.LocalMediaResolver
import io.legado.app.help.video.NextEpisodeResolver
import io.legado.app.help.video.NextEpisodeWarmup
import io.legado.app.help.video.PlaybackMode
import io.legado.app.help.video.PlaybackModeState
import io.legado.app.help.video.VideoFavoriteResolver
import io.legado.app.help.video.VideoPlaybackPipeline
import io.legado.app.help.video.VideoPlaylistHolder
import io.legado.app.help.video.VideoUrlExtractor
import io.legado.app.ui.video.VideoBookPreloader
import io.legado.app.help.video.engine.HeaderResolver
import io.legado.app.help.video.engine.SniffEngine
import io.legado.app.help.video.engine.SniffRequest
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.rss.Rss
import io.legado.app.model.webBook.WebBook
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.externalCache
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import splitties.systemservices.connectivityManager
import org.json.JSONArray
import io.legado.app.data.PlayHistoryStore
import io.legado.app.help.dlna.CastTuner
import io.legado.app.help.dlna.CastTuning
import io.legado.app.help.dlna.DlnaConstants
import io.legado.app.help.exoplayer.DeviceInfoHelper
import java.io.File

/**
 * 迟到的播放结束事件判定（IF-04，纯函数，单测锁定）。
 *
 * 重播/重建会新建播放器实例，上一轮 AUTO_COMPLETE 仍可能派发到新实例（真机实测 128ms 后到达）；
 * 此时若「刚开始起播」或「当前正在播放」，该事件必为陈旧事件，必须忽略，
 * 否则会把刚开始的新播放立即判定 Stop（黑屏 + 「单视频无下一集」）。
 *
 * 判据不依赖播放位置 API（GSY 在非播放态可能返回 0，会误伤正常播完推进），
 * 改用「距本次起播的时长」：短于 [MIN_SETUP_AGE_MS] 的结束事件不可能来自真实播完。
 *
 * 已知上限：若用户在距片尾 <1.5s 处恢复播放并立即播完，该次真实结束会被忽略（不自动续播，
 * 可手动上滑/点下一集）。换取的是重播不再被旧结束事件打断（IF-04 真机缺陷）。
 */
internal fun isStaleCompletion(
    sinceSetupMs: Long,
    isPlaying: Boolean,
    minSetupAgeMs: Long = MIN_SETUP_AGE_MS,
): Boolean = isPlaying || sinceSetupMs < minSetupAgeMs

/** 起播后至少经过该时长，结束事件才可能真实（覆盖短视频最小可播时长） */
internal const val MIN_SETUP_AGE_MS: Long = 1_500L

/** IF-05：距片尾小于该阈值即视为「已看完」，进度按 0 落库 */
internal const val END_SNAP_MS: Long = 2_000L

/**
 * IF-05：单 URL 播完后的进度落库口径。
 *
 * 播到片尾时 `saveRead` 会把「片尾位置」写进 `video_pos_<url>`，下次进入
 * `seekOnStart` 直接 seek 到片尾 ⇒ 起播即 ENDED（黑屏，需手点）。
 * 这里在落库前把「距片尾 < [END_SNAP_MS]」的位置归零，下次从 0 重新播放。
 */
internal fun resumePositionForSave(positionMs: Int, durationMs: Long): Int {
    if (durationMs <= 0L) return positionMs
    return if (positionMs.toLong() >= durationMs - END_SNAP_MS) 0 else positionMs
}

/**
 * IF-05 读取侧兜底：恢复历史进度的口径。
 *
 * 与 [resumePositionForSave] 对称——保存侧修好只能保证「新写的记录干净」，
 * 但设备上已存在的旧记录（或异常退出写入的片尾位置）仍会让用户一进播放页
 * 就 `READY → ENDED`（黑屏停在播放键）。故读取时同样把「距片尾 < [END_SNAP_MS]」
 * 归零，从 0 起播。
 *
 * @return 实际 seek 位置；0 表示从头播放（调用方应跳过 seek 与「已续播」提示）
 */
internal fun resumePositionForRestore(positionMs: Int, durationMs: Long): Int {
    if (positionMs <= 0) return 0
    if (durationMs <= 0L) return positionMs
    return if (positionMs.toLong() >= durationMs - END_SNAP_MS) 0 else positionMs
}

/**
 * IF-08：切换线路时保留当前集号的目标索引。
 *
 * 旧行为是切线路后一律播新线路第 1 集（`chapterInVolumeIndex = 0`），用户换线路后
 * 必须重新选集数（2026-11-07 真机：第 50 集切线路 → 秒变第 01 集，`switch_req fromIndex=0`）。
 * 新行为保持原集号；新线路集数不足时退到最后一集（不越界、不静默播空）。
 *
 * @param keepIndex 切换前的集内索引（0-based）
 * @param newSize 新线路集数总数
 * @return 目标索引；新线路无集数时返回 0（调用方需再判空）
 */
internal fun routeTargetIndex(keepIndex: Int, newSize: Int): Int {
    if (newSize <= 0) return 0
    return keepIndex.coerceIn(0, newSize - 1)
}

object VideoPlay : CoroutineScope by MainScope(){
    private const val VIDEO_POS_NAME = "video_pos_" //单链接播放进度
    private const val VIDEO_POS_SAVE_TIME = 60 * 60 * 24 * 20 //20天
    private var needClearTemp = true //需要清理缓存

    /** IF-04：本次起播时刻（elapsedRealtime），用于识别重播/切集后迟到的结束事件 */
    @Volatile
    private var lastPlaybackSetupAt = 0L

    /** 标记一次新的起播（首次/重播/切集均会更新） */
    private fun markPlaybackSetup() {
        lastPlaybackSetupAt = android.os.SystemClock.elapsedRealtime()
    }
    private const val VIDEO_TEMP_PATH = "video_temp"
    internal val videoTempFile by lazy { File(FileUtils.getCachePath(), VIDEO_TEMP_PATH) }

    const val VIDEO_PREF_NAME = "video_config"

    // video-buffer-prefetch-v2：预取/回看默认值（单测锁定；改默认值必须同步测试）
    internal const val PREF_SEGMENT_PREFETCH_ENABLED = "segmentPrefetchEnabled"
    internal const val PREF_LONG_VIDEO_BACK_CACHE_SEC = "longVideoBackCacheSec"
    internal const val PREF_PREFETCH_ON_MOBILE = "prefetchOnMobile"
    internal const val DEFAULT_SEGMENT_PREFETCH_ENABLED = true
    internal const val DEFAULT_LONG_VIDEO_BACK_CACHE_SEC = 120

    /** 移动网络也预取（2026-11-13 用户裁定：默认开，可在播放设置关闭） */
    internal const val DEFAULT_PREFETCH_ON_MOBILE = true

    /** CT-10：已看集偏好键（分集记录，与续播点分离） */
    internal const val PREF_WATCHED_EPISODES = "watchedEpisodes"

    /** P-04 / 9.6.4：已知不可播集偏好键（per book 章节索引，不落 DB） */
    internal const val PREF_UNSUPPORTED_EPISODES = "unsupportedEpisodes"


    internal const val PREF_ADVANCE_COUNTDOWN_SEC = "advanceCountdownSec"
    /** 播完续播倒计时默认 3 秒（0=立即续播） */
    internal const val DEFAULT_ADVANCE_COUNTDOWN_SEC = 3

    private val videoPrefs: SharedPreferences by lazy { appCtx.getSharedPreferences(VIDEO_PREF_NAME, MODE_PRIVATE) }
    /**  是否自动播放  **/
    var autoPlay
        get() = videoPrefs.getBoolean("autoPlay", true)
        set(value) {
            videoPrefs.edit { putBoolean("autoPlay", value) }
        }
    /**  直接全屏，需先启用自动播放  **/
    var startFull
        get() = videoPrefs.getBoolean("startFull", false)
        set(value) {
            videoPrefs.edit { putBoolean("startFull", value) }
        }
    /**  长按倍速  **/
    var longPressSpeed
        get() = videoPrefs.getInt("longPressSpeed", 30)
        set(value) {
            videoPrefs.edit { putInt("longPressSpeed", value) }
        }
    /**  滑动快进灵敏度（video-player-ux-fixes P2）：存 10 倍整数值（5=0.5x/7=0.7x/10=1.0x/15=1.5x/20=2.0x），默认 10=1.0x
     *  seek 量 = 滑动比例 × (seekSensitivity / 10f) × 视频时长，变更即时生效
     **/
    var seekSensitivity
        get() = videoPrefs.getInt("seekSensitivity", 10)
        set(value) {
            videoPrefs.edit { putInt("seekSensitivity", value) }
        }

    /**
     * 听视频模式（video-cache-and-multiep R10 / V6）。
     *
     * 开启后隐藏画面但**继续播放**（音频照常、自动连播不中断），并允许退到后台/锁屏继续播。
     * 会话级内存态：每次进入播放器默认「看视频」（避免上次听模式导致进来无画面）；
     * 进度仍由 `saveRead` 持久化 ⇒ 看/听都续播。
     */
    var listenMode: Boolean = false

    /**
     * 后台继续播放判据（纯策略，单测锁定）：仅听视频模式允许 Activity 离屏后不停播。
     */
    internal fun shouldContinueInBackground(listenMode: Boolean): Boolean = listenMode

    // ==================== add-dlna-cast：DLNA/UPnP 投屏偏好（AD-10） ====================
    // 全部落 video_config，零 DB 迁移；读取不到键即取默认值，覆盖安装天然兼容。

    /** 启用投屏功能（默认开）：关闭后播放器菜单不显示「投屏」 */
    var dlnaCastEnabled: Boolean
        get() = videoPrefs.getBoolean(DlnaConstants.PREF_CAST_ENABLED, true)
        set(value) {
            videoPrefs.edit { putBoolean(DlnaConstants.PREF_CAST_ENABLED, value) }
        }

    /** 强制走代理（默认关）：所有流经手机转发，仅用于直投失败排查 */
    var dlnaForceProxy: Boolean
        get() = videoPrefs.getBoolean(DlnaConstants.PREF_FORCE_PROXY, false)
        set(value) {
            videoPrefs.edit { putBoolean(DlnaConstants.PREF_FORCE_PROXY, value) }
        }

    /** 上次成功投屏的设备 UDN */
    var dlnaLastDeviceUdn: String?
        get() = videoPrefs.getString(DlnaConstants.PREF_LAST_DEVICE_UDN, null)
        set(value) {
            videoPrefs.edit { putString(DlnaConstants.PREF_LAST_DEVICE_UDN, value) }
        }

    /** 上次成功投屏的设备显示名 */
    var dlnaLastDeviceName: String?
        get() = videoPrefs.getString(DlnaConstants.PREF_LAST_DEVICE_NAME, null)
        set(value) {
            videoPrefs.edit { putString(DlnaConstants.PREF_LAST_DEVICE_NAME, value) }
        }

    /**
     * 已知「拒收 DIDL 元数据」的设备 UDN 列表（逗号分隔）。
     *
     * 用途见 AD-11 降级链：首次投递带元数据失败后记下该设备，后续直接跳过元数据，
     * 避免每次都要先失败一次。**带 LRU 上限**（红队第 2 轮）：只保留最近
     * [DlnaConstants.NO_META_DEVICES_MAX] 条，防止字符串无限增长。
     */
    var dlnaNoMetaDevices: String?
        get() = videoPrefs.getString(DlnaConstants.PREF_NO_META_DEVICES, null)
        set(value) {
            videoPrefs.edit { putString(DlnaConstants.PREF_NO_META_DEVICES, value) }
        }

    /** 该设备是否已知"无元数据兼容" */
    fun isNoMetaDevice(udn: String?): Boolean {
        if (udn.isNullOrBlank()) return false
        return dlnaNoMetaDevices
            ?.split(',')
            ?.any { it.trim() == udn } == true
    }

    /** 记录"该设备拒收元数据"，并按 LRU 上限裁剪（最近使用排前） */
    fun markNoMetaDevice(udn: String?) {
        if (udn.isNullOrBlank()) return
        val current = dlnaNoMetaDevices
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && it != udn }
            .orEmpty()
        val updated = (listOf(udn) + current).take(DlnaConstants.NO_META_DEVICES_MAX)
        dlnaNoMetaDevices = updated.joinToString(",")
    }

    // ==================== 2026-09-16d 投屏流畅度：缓存与预取参数（AD-16）====================
    // 全部**用户可配**（投屏设置内），代码只提供默认值——性能参数取决于设备能力，
    // 禁止写死保守值（用户裁决 2026-09-16）。

    /** 分片内存缓存上限（MB）：32 / 64 / 128 / 256 */
    var dlnaCacheMb: Int
        get() = videoPrefs.getInt(DlnaConstants.PREF_CACHE_MB, DlnaConstants.DEFAULT_CACHE_MB)
        set(value) {
            videoPrefs.edit { putInt(DlnaConstants.PREF_CACHE_MB, value) }
        }

    /** 预取窗口（片数）：3 / 5 / 10 */
    var dlnaPrefetchWindow: Int
        get() = videoPrefs.getInt(
            DlnaConstants.PREF_PREFETCH_WINDOW,
            DlnaConstants.DEFAULT_PREFETCH_WINDOW
        )
        set(value) {
            videoPrefs.edit { putInt(DlnaConstants.PREF_PREFETCH_WINDOW, value) }
        }

    /** 预取并发：2 / 3 / 4 */
    var dlnaPrefetchConcurrency: Int
        get() = videoPrefs.getInt(
            DlnaConstants.PREF_PREFETCH_CONCURRENCY,
            DlnaConstants.DEFAULT_PREFETCH_CONCURRENCY
        )
        set(value) {
            videoPrefs.edit { putInt(DlnaConstants.PREF_PREFETCH_CONCURRENCY, value) }
        }

    /** 二级磁盘缓存容量（MB）：0 = 关闭；128 / 256 / 512 */
    var dlnaDiskCacheMb: Int
        get() = videoPrefs.getInt(
            DlnaConstants.PREF_DISK_CACHE_MB,
            DlnaConstants.DEFAULT_DISK_CACHE_MB
        )
        set(value) {
            videoPrefs.edit { putInt(DlnaConstants.PREF_DISK_CACHE_MB, value) }
        }

    /** 「流畅优先」：多码率清单锁定最低带宽变体；关闭 = 画质优先（保持原多码率行为） */
    var dlnaPreferSmooth: Boolean
        get() = videoPrefs.getBoolean(DlnaConstants.PREF_PREFER_SMOOTH, true)
        set(value) {
            videoPrefs.edit { putBoolean(DlnaConstants.PREF_PREFER_SMOOTH, value) }
        }

    // ============ dlna-cast-cache-unify：缓存统一与档位（AD-01 / AD-04）============

    /** 复用播放器视频缓存：投屏 L2 与播放器共享同一个 media3 `SimpleCache` 实例（默认开） */
    var dlnaReusePlayerCache: Boolean
        get() = videoPrefs.getBoolean(DlnaConstants.PREF_REUSE_PLAYER_CACHE, true)
        set(value) {
            videoPrefs.edit { putBoolean(DlnaConstants.PREF_REUSE_PLAYER_CACHE, value) }
        }

    /** 本会话不写入共享缓存（仅内存 L1 + 回源，避免挤占播放器缓存；默认关） */
    var dlnaSessionMemoryOnly: Boolean
        get() = videoPrefs.getBoolean(DlnaConstants.PREF_SESSION_MEMORY_ONLY, false)
        set(value) {
            videoPrefs.edit { putBoolean(DlnaConstants.PREF_SESSION_MEMORY_ONLY, value) }
        }

    /**
     * 档位模式：自动（按设备内存取推荐档）/ 自定义（用上面三项手动值）。
     *
     * 语义：**只有显式切到自定义，手动值才参与生效计算**——自动模式下即使偏好里残留旧的手动值
     * 也一律忽略，避免"推荐档被旧值污染"。改档只在**下一次投屏会话**生效。
     */
    var dlnaTuningMode: String
        get() = videoPrefs.getString(DlnaConstants.PREF_TUNING_MODE, DlnaConstants.TUNING_MODE_AUTO)
            ?: DlnaConstants.TUNING_MODE_AUTO
        set(value) {
            videoPrefs.edit { putString(DlnaConstants.PREF_TUNING_MODE, value) }
        }

    /** 生效档位（会话创建时读取一次）：自动档 + 按共享缓存容量收敛预取窗口 */
    val dlnaTuning: CastTuning
        get() = CastTuner.resolve(
            mode = dlnaTuningMode,
            manual = CastTuning(dlnaCacheMb, dlnaPrefetchWindow, dlnaPrefetchConcurrency),
            totalMemoryMb = DeviceInfoHelper.totalMemoryMb(),
            sharedCapacityBytes = dlnaSharedCacheCapacityBytes(),
            heapMaxMb = dlnaHeapMaxMb
        )

    /** 推荐档（**仅供设置面板展示**，不参与生效计算） */
    val dlnaRecommendedTuning: CastTuning
        get() = CastTuner.recommend(DeviceInfoHelper.totalMemoryMb(), dlnaHeapMaxMb)

    /**
     * 应用可用 Java 堆上限（MB）。
     *
     * 投屏内存缓存挂在 Java 堆上，必须按堆而不是物理内存封顶：
     * 真机铁证 2026-12-05 —— 15.4GB 手机堆上限仅 256MB，旧逻辑推荐 512MB 缓存直接 OOM。
     */
    private val dlnaHeapMaxMb: Long
        get() = Runtime.getRuntime().maxMemory() / (1024L * 1024L)

    /**
     * 共享缓存容量（字节）：
     *  - 复用开 → 播放器视频缓存容量（同一实例，容量口径自然合并，见 AD-01 Tradeoff）
     *  - 复用关 → 0（不限制窗口，走投屏独立磁盘缓存）
     */
    fun dlnaSharedCacheCapacityBytes(): Long =
        if (dlnaReusePlayerCache) videoCacheSize.toLong() * 1024 * 1024 else 0L

    // ==================== 画质增强（video-player-image-enhance A 期） ====================
    // 存储模式（AD-04）：Int 十倍值。亮度/对比度/色温 -500~500（实际 -50.0~50.0），饱和度 -1000~1000（实际 -100.0~100.0）

    /** 画质增强总开关（关闭时完全回退原画渲染） */
    var enhanceEnabled
        get() = videoPrefs.getBoolean("enhanceEnabled", false)
        set(value) {
            videoPrefs.edit { putBoolean("enhanceEnabled", value) }
        }
    /** 亮度（实际 -50.0~50.0，0 原画） */
    var enhanceBrightness
        get() = videoPrefs.getInt("enhanceBrightness", 0)
        set(value) {
            videoPrefs.edit { putInt("enhanceBrightness", value) }
        }
    /** 对比度（实际 -50.0~50.0，0 原画） */
    var enhanceContrast
        get() = videoPrefs.getInt("enhanceContrast", 0)
        set(value) {
            videoPrefs.edit { putInt("enhanceContrast", value) }
        }
    /** 饱和度（实际 -100.0~100.0，0 原画） */
    var enhanceSaturation
        get() = videoPrefs.getInt("enhanceSaturation", 0)
        set(value) {
            videoPrefs.edit { putInt("enhanceSaturation", value) }
        }
    /** 色温（实际 -50.0 冷 ~ +50.0 暖，0 原画） */
    var enhanceColorTemp
        get() = videoPrefs.getInt("enhanceColorTemp", 0)
        set(value) {
            videoPrefs.edit { putInt("enhanceColorTemp", value) }
        }
    /** 预设：0 原画 / 1 护眼 / 2 鲜艳 / 3 自定义 */
    var enhancePreset
        get() = videoPrefs.getInt("enhancePreset", 0)
        set(value) {
            videoPrefs.edit { putInt("enhancePreset", value) }
        }
    /** B 批：锐化档位 0 关 / 1 轻 / 2 中 / 3 强（默认关，低端机保护 RB6） */
    var enhanceSharpenLevel
        get() = videoPrefs.getInt("enhanceSharpenLevel", 0)
        set(value) {
            videoPrefs.edit { putInt("enhanceSharpenLevel", value) }
        }
    /** B 批：降噪档位 0 关 / 1 轻 / 2 中（默认关） */
    var enhanceDenoiseLevel
        get() = videoPrefs.getInt("enhanceDenoiseLevel", 0)
        set(value) {
            videoPrefs.edit { putInt("enhanceDenoiseLevel", value) }
        }
    /** 视频超分总开关（默认关；低分辨率 SDR 才生效，HDR/DRM 自动跳过） */
    var videoSrEnabled
        get() = videoPrefs.getBoolean("videoSrEnabled", false)
        set(value) {
            videoPrefs.edit { putBoolean("videoSrEnabled", value) }
        }
    /** 视频超分模式：0 画质优先(24fps) / 1 流畅优先(30fps) */
    var videoSrMode
        get() = videoPrefs.getInt("videoSrMode", 0)
        set(value) {
            videoPrefs.edit { putInt("videoSrMode", value) }
        }
    /** 视频超分目标：0 自动 / 1 720p / 2 1080p */
    var videoSrTarget
        get() = videoPrefs.getInt("videoSrTarget", 0)
        set(value) {
            videoPrefs.edit { putInt("videoSrTarget", value) }
        }
    /** 视频超分引擎：0 自动 / 1 Anime4K / 2 NCNN（P2 置灰） */
    var videoSrEngine
        get() = videoPrefs.getInt("videoSrEngine", 0)
        set(value) {
            videoPrefs.edit { putInt("videoSrEngine", value) }
        }
    /** 「新」角标是否已看过（一次性） */
    var videoSrBadgeSeen
        get() = videoPrefs.getBoolean("videoSrBadgeSeen", false)
        set(value) {
            videoPrefs.edit { putBoolean("videoSrBadgeSeen", value) }
        }
    /** 低端机风险确认是否已确认 */
    var videoSrRiskAck
        get() = videoPrefs.getBoolean("videoSrRiskAck", false)
        set(value) {
            videoPrefs.edit { putBoolean("videoSrRiskAck", value) }
        }
    /** 已完成风险确认的设备指纹（变化则需重新确认） */
    var videoSrRiskAckDevice
        get() = videoPrefs.getString("videoSrRiskAckDevice", "") ?: ""
        set(value) {
            videoPrefs.edit { putString("videoSrRiskAckDevice", value) }
        }
    /**  全屏底部进度条  **/
    var fullBottomProgressBar
        get() = videoPrefs.getBoolean("fullBottomProgressBar", true)
        set(value) {
            videoPrefs.edit { putBoolean("fullBottomProgressBar", value) }
        }
    /**  边下边播缓存（已废弃，保留字段仅为兼容旧配置数据）
     * P0-2 统一缓存机制：ExoPlayer SimpleCache 已默认接管所有视频缓存（见 ExoPlayerHelper.cacheDataSourceFactory），
     * 旧版 GSY ProxyCacheManager 代理缓存路径对带 header/m3u8/特殊 URL 不兼容会导致播放失败，故永久关闭。
     * getter 始终返回 false，setter 保留仅为避免旧 UI 调用崩溃。
     */
    @Deprecated("ExoPlayer SimpleCache 已默认接管缓存，此开关不再生效")
    var cachePlay
        get() = false
        set(value) {
            videoPrefs.edit { putBoolean("cachePlay", value) }
        }
    /**  视频缓存容量（MB）：0=自动（按设备内存分档 + 可用存储 5% 封顶），可选手动 50/100/200/500
     * P0-3 缓存容量可配置：修改后需重启 App 生效（SimpleCache 单例在首次访问时初始化，不可动态修改大小）
     **/
    var videoCacheSize: Int
        get() = videoPrefs.getInt("videoCacheSize", 0)
        set(value) {
            videoPrefs.edit { putInt("videoCacheSize", value) }
        }
    /**  视频缓存总开关（控制 ExoPlayer SimpleCache 边下边播缓存），默认开启
     * P0-3-cache-play 接线：统一缓存由 ExoPlayerHelper.cacheDataSourceFactory 实现
     * 关闭后播放请求直连不写入磁盘缓存（省存储）。修改需重启 App 生效
     * （cacheDataSourceFactory 为 lazy 单例，首次访问时按当前值决定是否缓存）
     */
    var videoCache: Boolean
        get() = videoPrefs.getBoolean("videoCache", true)
        set(value) {
            videoPrefs.edit { putBoolean("videoCache", value) }
        }

    /**
     * CT-F-06 / P-12 12.5：是否显示缓冲进度（灰条）。
     *
     * 默认 true = 沿用改造前行为（底部条 + 控制栏条同步显示已缓冲区间）。
     * 关闭后：底部条隐藏、两条进度条的 secondary 清零，控制栏主进度仍可拖动。
     * 读取方为 `VideoFragment.tickBufferProgress()`（每 500ms 轮询，实时生效）。
     */
    var videoShowBufferProgress: Boolean
        get() = videoPrefs.getBoolean("videoShowBufferProgress", true)
        set(value) {
            videoPrefs.edit { putBoolean("videoShowBufferProgress", value) }
        }

    /**
     * R3 视频预缓冲用户可配置参数（默认 HIGH 档位激进值，用户可往下调）
     *
     * 设计决策（AD-12 R3）：
     * - 默认值对齐 HIGH 档位激进策略（用户要求"默认中高端机参数"）
     * - 用户可通过设置界面往下调（如 MID 档位参数或更低）
     * - 0 表示使用 DeviceInfoHelper 检测的档位默认值（动态适配）
     */

    /** R3 最大缓冲时长（秒），默认 0=按设备档位自动（HIGH=120s/MID=90s），用户可往下调 */
    var videoMaxBufferSec: Int
        get() = videoPrefs.getInt("videoMaxBufferSec", 0)
        set(value) {
            videoPrefs.edit { putInt("videoMaxBufferSec", value) }
        }

    /** R3 预加载数量（个），默认 0=按设备档位自动（HIGH=10/MID=7），用户可往下调 */
    var videoPreloadCount: Int
        get() = videoPrefs.getInt("videoPreloadCount", 0)
        set(value) {
            videoPrefs.edit { putInt("videoPreloadCount", value) }
        }

    /** R3 预加载字节数（MB），默认 0=按设备档位自动（HIGH=10/MID=5），用户可往下调 */
    var videoPreloadBytesMB: Int
        get() = videoPrefs.getInt("videoPreloadBytesMB", 0)
        set(value) {
            videoPrefs.edit { putInt("videoPreloadBytesMB", value) }
        }

    // video-sniff-403-and-rss-classic-fix 4.8a（AD-12）：videoPreloadTriggerProgress 已删除。
    // 依据（引用面核查：全库仅本文件定义、零调用方、无 UI 暴露）：新语义预嗅探触发点=播放启动
    // （playRssEpisode 链路）而非播放进度门控，进度参数无可复用语义，按设计"零引用才允许删除"清理。

    /** AD-01 首帧预加载开关（默认true，关闭时不预加载首帧，WEAK 档行为） */
    var playerFirstFramePreload: Boolean
        get() = videoPrefs.getBoolean("playerFirstFramePreload", true)
        set(value) {
            videoPrefs.edit { putBoolean("playerFirstFramePreload", value) }
        }

    /** 移动网络也预取（默认开：用户明确要求移动网络下也要尽快缓冲；可在播放设置关闭） */
    var prefetchOnMobile: Boolean
        get() = videoPrefs.getBoolean(PREF_PREFETCH_ON_MOBILE, DEFAULT_PREFETCH_ON_MOBILE)
        set(value) {
            videoPrefs.edit { putBoolean(PREF_PREFETCH_ON_MOBILE, value) }
        }

    /** 播完续播倒计时秒数（AD-49：0=立即续播；默认 3 秒可取消） */
    var advanceCountdownSec: Int
        get() = videoPrefs.getInt(PREF_ADVANCE_COUNTDOWN_SEC, DEFAULT_ADVANCE_COUNTDOWN_SEC)
        set(value) {
            videoPrefs.edit { putInt(PREF_ADVANCE_COUNTDOWN_SEC, value.coerceIn(0, 10)) }
        }

    /**
     * CT-F-06 / P-05（8F.4.7）：自动播放下一集总开关（默认 true = 既有行为）。
     *
     * 关闭后播完当前集即停（`EpisodeAdvancePolicy` 走 `REASON_AUTO_OFF`），
     * 与「播完立即续播」倒计时是两个维度：本开关决定**是否续播**，后者决定**何时续播**。
     */
    var autoAdvanceEnabled: Boolean
        get() = videoPrefs.getBoolean("autoAdvanceEnabled", true)
        set(value) {
            videoPrefs.edit { putBoolean("autoAdvanceEnabled", value) }
        }

    // ==================== §12 播放模式（FEED / SERIES / SINGLE）====================

    /** 入口一次性模式提示（§12.5；未注入时按列表上下文推导） */
    @Volatile
    var modeHint: PlaybackMode? = null

    /** 本次会话播放模式；SERIES 末集只允许单向降级为 SINGLE（§12.1/§12.9） */
    @Volatile
    var playbackModeState: PlaybackModeState = PlaybackModeState(PlaybackMode.SERIES)
        private set

    /**
     * 推导初始模式（纯判定的薄封装；逻辑本身在 [EntryModeResolver] 单测锁定）
     *
     * 书源：有播放列表（书架/发现/搜索注入）⇒ FEED；详情/下载/历史等单部入口 ⇒ SERIES。
     * 订阅源：有文章列表 ⇒ FEED（上滑下一篇）；集数/单篇 ⇒ SERIES。
     */
    internal fun resolveInitialMode(): PlaybackMode {
        modeHint?.let { return it }
        val listSize: Int
        val isSeriesEntry: Boolean
        if (book != null) {
            listSize = VideoPlaylistHolder.books?.size ?: 0
            isSeriesEntry = !VideoPlaylistHolder.containsBookUrl(book?.bookUrl)
        } else {
            listSize = rssArticles?.size ?: 0
            isSeriesEntry = listSize <= 1
        }
        return EntryModeResolver.resolve(EntryContext(listSize, isSeriesEntry))
    }

    /** 末集单向降级（幂等；只允许 SERIES → SINGLE） */
    internal fun degradeModeToSingle() {
        val next = playbackModeState.degradeToSingle()
        if (next != playbackModeState) {
            VideoTrace.event(
                "mode_degrade",
                "from" to playbackModeState.mode.name,
                "to" to next.mode.name
            )
            playbackModeState = next
        }
    }

    /** AD-01 预缓存范围 0=关闭(按设备档位自动)/1/2/3（默认1，上限5防过多消耗带宽） */
    var playerPrecacheRange: Int
        get() = videoPrefs.getInt("playerPrecacheRange", 1)
        set(value) {
            videoPrefs.edit { putInt("playerPrecacheRange", value) }
        }

    /** AD-02 缓冲策略 0=自动/1=GOOD/2=MEDIUM/3=WEAK（默认0自动，首次播放按网络类型选择档位） */
    var playerBufferStrategy: Int
        get() = videoPrefs.getInt("playerBufferStrategy", 0)
        set(value) {
            videoPrefs.edit { putInt("playerBufferStrategy", value) }
        }

    /** video-buffer-prefetch-v2：当前集分片预取总开关（默认开，异常可一键关闭回基线） */
    var segmentPrefetchEnabled: Boolean
        get() = videoPrefs.getBoolean(PREF_SEGMENT_PREFETCH_ENABLED, DEFAULT_SEGMENT_PREFETCH_ENABLED)
        set(value) {
            videoPrefs.edit { putBoolean(PREF_SEGMENT_PREFETCH_ENABLED, value) }
        }

    /** video-buffer-prefetch-v2：长视频回看滚动窗口秒数（默认 120；0=关闭回基线） */
    var longVideoBackCacheSec: Int
        get() = videoPrefs.getInt(PREF_LONG_VIDEO_BACK_CACHE_SEC, DEFAULT_LONG_VIDEO_BACK_CACHE_SEC)
        set(value) {
            videoPrefs.edit { putInt(PREF_LONG_VIDEO_BACK_CACHE_SEC, value) }
        }

    /** AD-04 播放历史开关（默认true，关闭时不保存播放进度） */
    var playerHistoryEnabled: Boolean
        get() = videoPrefs.getBoolean("playerHistoryEnabled", true)
        set(value) {
            videoPrefs.edit { putBoolean("playerHistoryEnabled", value) }
        }

    /** AD-03 播放错误提示开关（默认true，关闭时不显示ErrorMapper错误提示） */
    var playerErrorTip: Boolean
        get() = videoPrefs.getBoolean("playerErrorTip", true)
        set(value) {
            videoPrefs.edit { putBoolean("playerErrorTip", value) }
        }

    /** 自动重连开关（默认true，播放失败时自动重试） */
    var playerAutoReconnect: Boolean
        get() = videoPrefs.getBoolean("playerAutoReconnect", true)
        set(value) {
            videoPrefs.edit { putBoolean("playerAutoReconnect", value) }
        }

    /**  默认静音（播放时默认关闭声音，用户可手动开启）  **/
    var muteOnStart
        get() = videoPrefs.getBoolean("muteOnStart", true)
        set(value) {
            videoPrefs.edit { putBoolean("muteOnStart", value) }
            // P5：修改设置即视为新的起播基线，清空本会话内记忆（下次起播按新值）
            sessionMutedOrNull = null
        }

    /**
     * P5（2026-11-25）：本次播放会话内的静音选择（进程内，不落盘）。
     *
     * null = 本会话尚未手动切换 ⇒ 起播以 [muteOnStart] 为准。
     * 旧实现把该状态持久化为 `videoPlayerMuted` 并压过设置，导致「默认静音时好时坏」；
     * 现在跨会话不再记忆，仅同一会话内换集沿用。
     */
    var sessionMutedOrNull: Boolean? = null

    /**
     * P5 迁移：清理旧版跨会话静音记忆键（`videoPlayerMuted`）。
     *
     * 只在新会话入口调用一次；命中时写日志便于真机核对。
     */
    fun migrateLegacyMuteMemory() {
        if (videoPrefs.contains("videoPlayerMuted")) {
            AppLog.put("mute_migrate: 清理旧跨会话静音记忆，改用会话级 sessionMutedOrNull")
            videoPrefs.edit { remove("videoPlayerMuted") }
        }
        // AD-03 v1.1：音量改为进程内记忆后，旧版跨会话音量键一并清理
        if (videoPrefs.contains("videoPlayerVolume")) {
            AppLog.put("mute_migrate: 清理旧跨会话音量记忆，改用进程级 sessionVolumeOrNull")
            videoPrefs.edit { remove("videoPlayerVolume") }
        }
    }

    /**
     * AD-03 v1.1：本次播放会话内的音量档位（进程内，不落盘）。
     * null 表示「本次运行从未调节过」——起播回 1.0，首次手动解除静音回 0.5。
     * 语义与 [sessionMutedOrNull] 一致：换集/换片沿用，杀进程后归零（回默认）。
     * 写入统一经 `help/gsyVideo/VolumeMemory` 的 400ms 合并器。
     */
    var sessionVolumeOrNull: Float? = null

    /**
     * CT-10：已看集记忆（per book JSON，仅章节索引）。
     * 与单点续播分离；编解码在 `help/video/WatchedEpisodesStore`，此处只做存取。
     */
    var watchedEpisodesJson: String?
        get() = videoPrefs.getString(PREF_WATCHED_EPISODES, null)
        set(value) {
            videoPrefs.edit {
                if (value == null) {
                    remove(PREF_WATCHED_EPISODES)
                } else {
                    putString(PREF_WATCHED_EPISODES, value)
                }
            }
        }

    /**
     * P-04 / 9.6.4：已知不可播集（per book JSON，仅章节索引）。
     * 编解码在 `help/video/UnsupportedEpisodesStore`，此处只做存取；不落数据库。
     */
    var unsupportedEpisodesJson: String?
        get() = videoPrefs.getString(PREF_UNSUPPORTED_EPISODES, null)
        set(value) {
            videoPrefs.edit {
                if (value == null) {
                    remove(PREF_UNSUPPORTED_EPISODES)
                } else {
                    putString(PREF_UNSUPPORTED_EPISODES, value)
                }
            }
        }

    /**  快进/快退时间（秒），默认 60 秒，右侧功能区快进快退按钮使用  **/
    var videoSkipTime: Int
        get() = videoPrefs.getInt("videoSkipTime", 60)
        set(value) {
            videoPrefs.edit { putInt("videoSkipTime", value) }
        }
    /**  弹幕滚动速度  **/
    var danmakuSpeed = 1.2f
    /**  锁屏  **/
    var lockCurScreen = false
    /**  竖屏视频  **/
    var isPortraitVideo = false

    val videoManager by lazy { ExoVideoManager() }
    private var isLoading = false
    internal fun isLoadingFalse() {
        isLoading = false
    }
    private val loadScope = CoroutineScope(SupervisorJob() + IO)
    /** FR-4/FR-6: switchToArticle 异步任务引用（用于取消前一个异步任务，防止快速切换竞争） */
    private var switchArticleJob: Coroutine<*>? = null
    /** FR-4: playRssEpisode 异步任务引用（用于取消前一个异步任务，防止切集竞争） */
    private var playEpisodeJob: Coroutine<*>? = null
    // video-sniff-403-and-rss-classic-fix 2.7/R-P1-5（AD-04）：切换令牌守卫。
    // 根因：startPlay 内层嗅探协程是 loadScope 顶层并列子协程，switchArticleJob?.cancel() 不覆盖，
    // 连续上滑时旧嗅探迟到回调覆盖当前播放会话（黑屏+嗅探失败主因之一）。
    // 机制：每次 switchToArticle/playRssEpisode 递增 token，异步回调执行前校验，过期丢弃。
    private val switchTokenCounter = java.util.concurrent.atomic.AtomicLong(0)
    @Volatile
    var currentSwitchToken: Long = 0
        private set
    /**
     * video-source-multiline-l0-preload AD-03：startPlay 防抖状态（同 key 300ms 窗口）
     * 与 token 解耦：logs9 铁证重复 startPlay 的两次 token 不同（第二次调用前已 increment），
     * "同 token"条件拦不住；改为基于章节/视频 URL 判重。
     */
    @Volatile
    private var lastStartPlayDebounceKey: String = ""
    @Volatile
    private var lastStartPlayAt: Long = 0
    /** FR-6: switchToArticle 状态标志（异步加载期间为 true，完成后清除；仅用于状态跟踪，不阻止入口） */
    @Volatile
    private var isSwitchingArticle = false
    var videoUrl: String? = null //播放链接
    /**
     * CENC Clear-Key（AD-05）：书源 ruleContent 返回 `{url,kid,encryption}` 时写入。
     * 与 [videoUrl] 生命周期一致——每次采集入口先 [clearCenc]，仅命中声明时才置值。
     */
    @Volatile
    var cencKid: String? = null
    @Volatile
    var cencEncryption: String? = null

    /**
     * CENC 声明对应的**原始远端地址**：播放器仅当 `currentUrl == cencUrl` 时才启用 DRM/注入器。
     * 软件降级切到本地明文文件后 `currentUrl` 不再匹配 ⇒ 即使播放器实例上还残留声明也不会误启用。
     */
    @Volatile
    var cencUrl: String? = null

    /** 清空 CENC 声明（换集/换源/普通明文播放前必须调用，防上一集残留） */
    fun clearCenc() {
        cencKid = null
        cencEncryption = null
        cencUrl = null
        clearCencKey()
    }

    /**
     * SD-03：源下发的瞬时内容密钥（仅内存）。
     * - 有 kid ⇒ 走 ClearKey（注册进 `CencKeyStore`）；
     * - 无 kid ⇒ [cencStreamingUrl] 非空时走流式兜底。
     */
    @Volatile
    var cencKeyTransient: ByteArray? = null

    /** 源声明的编码（h264/h265/bytevc2…），仅用于提示与拒绝策略。 */
    @Volatile
    var cencCodec: String? = null

    /** 仅当 key 无 kid 时设置：播放器仅对该地址启用流式解密。 */
    @Volatile
    var cencStreamingUrl: String? = null

    /** 清零瞬时 key 与流式标记；由 [clearCenc] 统一调用。 */
    fun clearCencKey() {
        cencKeyTransient?.fill(0)
        cencKeyTransient = null
        cencCodec = null
        cencStreamingUrl = null
        io.legado.app.help.exoplayer.CencKeyStore.clearTransient()
    }

    /**
     * CT-02：手动刷新当前集的解析缓存（只失效目标集，不动其他集/整书）。
     *
     * 背景：`startPlayBookChapter` 的自动刷新策略只在「视频源且无本地缓存」时生效，
     * 且不清 `NextEpisodeResolver`；用户点「刷新」时必须显式失效，否则重建 Activity 后
     * 仍会复用失效地址。
     */
    fun invalidateChapterSource(book: Book? = this.book, chapter: BookChapter? = this.chapter) {
        val episodeUrl = chapter?.url ?: resolvedChapterUrl ?: return
        if (resolvedChapterUrl == episodeUrl) {
            videoUrl = null
            resolvedChapterUrl = null
        }
        val cacheKey = NextEpisodeResolver.key(episodeUrl, source?.getKey(), null)
        NextEpisodeResolver.invalidate(cacheKey)
        AppLog.put("CT_INVALIDATE: idx=${chapter?.index ?: -1}, hitResolver=true")
    }
    /**
     * video-sniff-403-and-rss-classic-fix 4.8b（Z9）：嗅探前原始 URL（播放历史键）。
     * 记录原始链接（episode.url/文章链接/书源正文链接）而非嗅探后地址——
     * 源侧 token 轮换后原始链接仍可重嗅，嗅探后地址会永久失配导致进度记忆失效。
     * 保存/恢复播放历史统一经 [historyKeyUrl] 取键（旧字段兜底，零破坏迁移）。
     */
    @Volatile
    var originalPlayUrl: String? = null
    /** 播放历史统一查询键：优先嗅探前原始 URL，未捕获时兜底 videoUrl（兼容 singleUrl 等直连场景） */
    val historyKeyUrl: String?
        get() = originalPlayUrl ?: videoUrl
    var singleUrl = false
    var videoTitle: String? = null
    /** P0: 当前播放使用的 Headers（供备份恢复/重试复用） */
    var currentPlayHeaders: Map<String, String>? = null
    /**
     * P0 + video-sniff-403-and-rss-classic-fix Phase 2 (3.6a/3.8a)：播放器类型
     * 语义收敛：0=AUTO 自动选择, 1=EXO_PLAYER 强制内置播放器（原 2=WEB_VIEW 已随 WebView 播放器删除）
     * - getter 内一次性持久化迁移（F-06/R-P2-2）：读旧值 2 → 写回 1 并返回 1（含备份/导入路径，
     *   任何来源写入的 2 在首次读取时即被迁移，消除废弃值存储残留）
     * - setter 钳制 coerceIn(0,1)（R-P2-2）
     */
    var playerType: Int
        get() {
            val stored = videoPrefs.getInt("playerType", 0)
            if (stored == 2) {
                // 存量 playerType=2（WEB_VIEW 已废弃）一次性迁移：读 2 写 1
                AppLog.put("playerType migration: legacy 2 (WEB_VIEW removed) -> 1 (EXO_PLAYER)")
                videoPrefs.edit { putInt("playerType", 1) }
                return 1
            }
            return stored
        }
        set(value) {
            videoPrefs.edit { putInt("playerType", value.coerceIn(0, 1)) }
        }

    /**
     * video-player-dual-layout AD-02：播放页布局模式
     * 语义：0=沉浸式（默认，ViewPager2 竖滑），1=传统布局（上播放器+下部信息区）
     * - getter 异常值容错（备份导入/手改 prefs 出现非法值时回落 0，参照 playerType 先例）
     * - 布局分发：本字段是唯一数据源（单源）。实际走统一入口 `dispatchLayoutMode()` 的调用点为 **2 处**
     *   （VideoPlayerActivity 新会话 initFromIntent / 悬浮窗恢复）；onNewIntent 场景直接 `if(useViewPagerMode)`
     *   分支处理，未走该统一入口。原注释所称"四个分发点"与源码实况不符，2026-09-11 按注释铁律修正。
     */
    var layoutMode: Int
        get() {
            val stored = videoPrefs.getInt("layoutMode", 0)
            return if (stored == 1) 1 else 0
        }
        set(value) {
            videoPrefs.edit { putInt("layoutMode", if (value == 1) 1 else 0) }
        }

    var inBookshelf = true
    var isResumeFromFloat = false  // P0-1: 从悬浮窗恢复标志，Fragment.activatePlayer 据此决定 clonePlayState 还是 startPlay
    /**
     * P0: 当前播放使用的源（IO 线程写：initSource/switchToArticle；Main 线程读：startPlay）
     * B2 修复：加 @Volatile 保证跨线程可见性（避免 switchToArticle 在 IO 线程更新 source 后，Main 线程 startPlay 读到旧值）
     */
    @Volatile
    var source: BaseSource? = null
    /**
     * A2 修复：首次播放成功标志（CDN 冷启动场景判断）
     * - initSource 时重置为 false（新源加载视为首次，BUFFERING 超时 25s）
     * - Exo2MediaPlayer STATE_READY 时置 true（后续切换文章 BUFFERING 超时 12s）
     * - 切换同源文章（switchToArticle）不重置，保持 true（CDN 已热，用 12s）
     * @Volatile：IO 线程写（initSource）、Main 线程读（Exo2MediaPlayer bufferingTimeoutRunnable）
     */
    @Volatile
    var hasPlayedSuccessfully: Boolean = false

    /**
     * video-regression-fix-0906 AD-03：当前 videoUrl 已解析成功的章节 URL（书源链）
     * 布局切换短路重采集用——resolvedChapterUrl == chapter.url 时复用 videoUrl 直起播，
     * 免 getContent/三层嗅探死窗；起播失败/章节变化时置 null 回退全量采集链
     */
    @Volatile
    var resolvedChapterUrl: String? = null
    var book: Book? = null
    var toc: List<BookChapter>? =  null
    var chapter: BookChapter? = null
    var volumes = arrayListOf<BookChapter>()
    var episodes: List<BookChapter>? =  null
    /**  在当前episodes中的位置  **/
    var chapterInVolumeIndex = 0
    /**  卷章节 -> 线路或者季数  **/
    var durVolumeIndex = 0
    /**  当前卷  **/
    var durVolume: BookChapter? = null
    /**  本集的进度  **/
    var durChapterPos = 0
    /**  订阅收藏  **/
    var rssStar: RssStar? = null
    /**  订阅历史记录,收藏优先  **/
    var rssRecord: RssReadRecord? = null
    /**  订阅源多集列表（R1 多集选择播放，ruleContent 返回 JSON 数组或多行 URL 时解析）  **/
    var rssEpisodes: List<RssEpisode>? = null
    /**  当前订阅源集索引（R1 多集选择播放）  **/
    var rssEpisodeIndex: Int = 0
    /**  订阅源多线路列表（R3 多线路支持，ruleContent 返回嵌套 JSON 时解析）  **/
    var rssRoutes: List<RssRoute>? = null
    /**  当前线路索引（R3 多线路支持）  **/
    var rssRouteIndex: Int = 0
    /**
     * video-playlist-continuity：书源视频集名显示策略（头部顶栏/左下角共用）
     *
     * 源站单集影片的集名常为无语义占位（"全集完结"/"正片"/"HD"等），直接显示会与
     * 详情抽屉（影片名）对不上，用户感知为"标题错乱"。规则：
     * - 集名为空、等于影片名、属于常见无语义占位、或影片仅一集 → 显示影片名
     * - 其余（多集且集名有语义，如"第N集"/"第xxxx期"）→ 显示集名
     */
    fun displayEpisodeTitle(episodeTitle: String?): String {
        val name = book?.name?.takeIf { it.isNotBlank() } ?: videoTitle ?: ""
        val et = episodeTitle?.takeIf { it.isNotBlank() } ?: return name
        val meaninglessNames = hashSetOf("正片", "全集完结", "完结", "HD", "HD中字", "抢先版", "预告", "花絮")
        val singleEpisode = book != null && (episodes?.size ?: 0) <= 1
        return if (singleEpisode || et == name || et in meaninglessNames) name else et
    }

    /** switchToRoute 竞态守卫序号（每次切换递增，异步回调校验是否过期） **/
    private var switchToRouteToken: Int = 0
    /** video-playlist-continuity：跨影片切换防重标记（占位页一次触发） **/
    @Volatile
    var switchBookAppending: Boolean = false
        private set

    /** AD-06：切换窗口进度短路标记（initSource 重建期间 saveRead/定时保存跳过，防进度串写） */
    @Volatile
    var switchingInProgress: Boolean = false
        private set

    /**
     * video-player-dual-layout AD-05：布局切换窗口进度短路标记
     * （播放页内切换布局的重建窗口置 true，savePlayHistory 跳过定时/普通保存防串写；
     * 与 switchingInProgress 分离——后者为 private set 的既有守卫，互不侵入）
     */
    @Volatile
    var layoutSwitchInProgress: Boolean = false
    /** AD-07：切换异步任务引用（快速连滑时 cancel 前一任务） */
    private var switchBookJob: Coroutine<*>? = null

    /**
     * video-booksource-align-rss AD-02：书源单页模式列表驱动切换影片
     *
     * 上滑(+1)=列表下一影片 / 下滑(-1)=上一影片，复用 initSource 换源式全链重建
     * （无 generation 校验、无占位页），完成后发 VIDEO_BOOK_UNIT_SWITCHED 由
     * Activity 走显式激活链定位首集。与订阅源 switchToArticle 同构。
     *
     * @param offset +1 下一部 / -1 上一部
     * @param player 播放器实例
     * @return true 已发起切换（异步），false 无相邻影片（已 toast 边界提示）或已在切换中
     */
    fun switchToBookFromList(offset: Int, player: GSYBaseVideoPlayer): Boolean {
        val book = book ?: return false
        if (switchBookAppending) return false
        val next = VideoPlaylistHolder.neighborOf(book.bookUrl, offset)
        if (next == null) {
            // video-regression-fix-0906 AD-04：无队列（详情页直进等入口）降级集内切换；
            // 越界 toast。严禁此处再转投本函数（upDurIndex 末集越界会回投，防互递归）
            val eps = episodes
            val targetIdx = chapterInVolumeIndex + offset
            if (!eps.isNullOrEmpty() && targetIdx >= 0 && targetIdx < eps.size) {
                AppLog.put("switchToBookFromList: 无队列降级集内切换, offset=$offset, targetIdx=$targetIdx")
                val stdPlayer = player as? StandardGSYVideoPlayer
                if (stdPlayer != null) {
                    // 集内切换同样要取消上一集的续播倒计时（否则倒计时到点再跳一集）
                    cancelPendingAdvance("switch_book_episode")
                    return upDurIndex(offset, stdPlayer)
                }
            }
            appCtx.toastOnUi(if (offset > 0) "已是最后一个视频" else "已到开头")
            return false
        }
        switchBookAppending = true
        switchingInProgress = true
        // 切影片前取消上一影片的续播倒计时（否则倒计时到点会切回上一影片/多跳一次）
        cancelPendingAdvance("switch_book_from_list")
        // AD-07：cancel 前一异步任务 + token 双保险（onError 仅在 token 未过期时复位状态）
        switchBookJob?.cancel()
        val token = switchTokenCounter.incrementAndGet()
        currentSwitchToken = token
        switchBookJob = Coroutine.async(loadScope, IO) {
            // video-source-multiline-l0-preload 1.0c：切换耗时归属埋点（initSource vs 起播）
            val switchStartMs = System.currentTimeMillis()
            // 复用 initSource 写入链：sourceType=book、record=null（相邻影片无历史）
            val ok = initSource(next.origin, SourceType.book, next.bookUrl, null)
            AppLog.put(
                "VideoRoutesDiag switchToBook: offset=$offset, next=${next.bookUrl.takeLast(24)}, " +
                    "initSourceMs=${System.currentTimeMillis() - switchStartMs}, ok=$ok"
            )
            withContext(Main) {
                // token 过期（期间已发起新切换）→ 状态由新切换管理，本次静默退出
                if (currentSwitchToken != token) {
                    AppLog.put("switchToBookFromList: token expired ($token < $currentSwitchToken), drop late callback")
                    return@withContext
                }
                switchingInProgress = false
                switchBookAppending = false
                if (!ok) {
                    AppLog.put("VbsQueue: 切换影片失败 dir=$offset, bookUrl=${next.bookUrl.take(30)}")
                    postEvent(
                        EventBus.VIDEO_PLAY_ERROR,
                        "播放失败：视频加载失败，请重试或返回列表选择其他影片"
                    )
                } else {
                    // 通知播放器：新影片就绪，走显式激活链定位首集+刷新
                    postEvent(EventBus.VIDEO_BOOK_UNIT_SWITCHED, 0)
                }
            }
            ok
        }.onError {
            // Coroutine 框架保证 CancellationException 不进入 onError（Coroutine.kt 守卫）；
            // token 校验防旧任务异常复位新切换状态
            if (currentSwitchToken != token) return@onError
            switchingInProgress = false
            switchBookAppending = false
            AppLog.put("VbsQueue: 切换影片异常 ${it.localizedMessage}", it)
            postEvent(EventBus.VIDEO_PLAY_ERROR, "播放失败：视频加载异常，请重试")
        }
        return true
    }

    /**
     * video-source-multiline-l0-preload AD-02：步进式预取"前方一部"目录（fire-and-forget）
     *
     * 进入播放器 / 书源切换完成后调用：预取队列中当前影片的下一部目录写库，
     * 使下次上滑切换时 initSource 命中 DB 缓存秒起播（logs9 铁证：无预取时每次切换网络拉目录 700-900ms）。
     * - 仅书源模式：book 非空且 VideoPlaylistHolder 含当前影片且有 +1 邻居才预取
     * - 仅预取前方一部（不预取 -1/全队列），步进式保证用户总滑向已预取的下一部
     * - 预取并发/失败均静默（VideoBookPreloader 内部处理），绝不阻塞播放
     */
    fun prefetchNextNeighbor() {
        // crash-hardening AD-03：内存降载期（LOW 起）停止"非当前内容"的预取，避免清理后立刻又被占满
        if (!io.legado.app.help.MemoryPressure.throttleState().prefetchAllowed) return
        val book = book ?: return
        if (!VideoPlaylistHolder.containsBookUrl(book.bookUrl)) return
        val next = VideoPlaylistHolder.neighborOf(book.bookUrl, 1) ?: return
        VideoBookPreloader.preloadBookByUrl(loadScope, next.bookUrl, next.origin)
        AppLog.put("VideoRoutesDiag prefetchNextNeighbor: fired, next=${next.bookUrl.takeLast(24)}")
    }

    /**  订阅源文章列表（上下滑动切换文章，从 RssArticlesFragment 传入）  */
    var rssArticles: List<RssArticle>? = null
    /**  当前订阅源文章索引（上下滑动切换文章）  **/
    var rssArticleIndex: Int = 0

    // ==================== 阶段8：分页加载 + 预缓冲 + 位置记忆 ====================

    /** 分页加载：分类名称（从 RssArticlesViewModel 传入） **/
    var rssSortName: String? = null
    /** 分页加载：分类URL（从 RssArticlesViewModel 传入） **/
    var rssSortUrl: String? = null
    /** 分页加载：下一页URL（Rss.getArticles 返回） **/
    var rssNextPageUrl: String? = null
    /** 分页加载：当前页码 **/
    var rssArticlePage: Int = 1
    /** 分页加载：是否还有更多文章 **/
    var rssArticlesHasMore: Boolean = true
    /** 分页加载：防重复加载标记 **/
    var isLoadingMoreArticles: Boolean = false
    /** 预缓冲：文章页面HTML缓存（key=article.link, value=page HTML），startPlay R5分支优先使用 **/
    val preloadedHtmls: MutableMap<String, String> = mutableMapOf()
    /** 预缓冲：已预加载的文章link集合（避免重复预加载） **/
    val preloadedArticles: MutableSet<String> = mutableSetOf()
    /** 位置记忆：退出播放器时正在看的文章link **/
    var lastPlayedArticleLink: String? = null
    /**  弹幕相关  **/
    var danmakuFile: File? = null
    var danmakuStr: String? = null
    var danmakuShow = true

    // ==================== W2 / REQ-13：播放错误自愈（AD-04 三态裁决）====================

    /**
     * 播放错误自愈的**会话级记账**（上限 3 次 + 冷却 60s）。
     *
     * 单一实例由两侧共用：
     * - 播放器侧（`Exo2MediaPlayer.onPlayerError` 终端点）消耗预算并记录错误大类；
     * - UI 侧（`VideoPlayerActivity` 的统一错误观察点）据此决定「换线路自愈」还是弹错误框。
     * 播放器成功起播（STATE_READY）与新播放会话（prepareAsyncInternal）均复位，避免跨会话串扰。
     */
    val routeSelfHealSession = PlaybackErrorSession()

    /** 最近一次播放失败的大类（技术分类，不含任何业务信息）；供换线自愈裁决使用。 */
    @Volatile
    var lastPlaybackErrorKind: PlaybackErrorKind? = null

    // ==================== §13.8 卡顿自愈（会话级累计 + 一次提示） ====================

    /** 本轮会话的卡顿统计与「只提示一次」状态（纯逻辑，单测锁定） */
    private val rebufferSession = RebufferSession()

    /** 是否存在可切换线路：书源看卷/线路分组，订阅源看 rssRoutes */
    internal fun hasAlternativeRoute(): Boolean =
        volumes.size > 1 || (rssRoutes?.size ?: 0) > 1

    /**
     * 播放器上报一次稳态卡顿（design §1.14 #6）。
     *
     * ≥2 次或单次 ≥3s 且存在可切线路时提示一次「可切换线路」；
     * 单线路场景只记归因日志，不打扰用户。
     */
    internal fun onRebuffer(durationMs: Long) {
        val hasAlternative = hasAlternativeRoute()
        val update = rebufferSession.record(durationMs, hasAlternative)
        AppLog.putInfo(
            "RebufferSession: count=${update.stats.count}, maxMs=${update.stats.maxSingleMs}, " +
                "totalMs=${update.stats.totalMs}, singleMs=$durationMs, altRoute=$hasAlternative"
        )
        VideoTrace.event(
            "rebuffer_session",
            "count" to update.stats.count,
            "singleMs" to durationMs,
            "maxMs" to update.stats.maxSingleMs,
            "totalMs" to update.stats.totalMs,
            "altRoute" to hasAlternative
        )
        if (update.notifySwitchRoute) {
            appCtx.toastOnUi(R.string.video_rebuffer_route_hint)
            VideoTrace.event("rebuffer_alert", "count" to update.stats.count)
        }
    }

    /** 新会话/换源时复位卡顿累计 */
    internal fun resetRebufferStats() {
        rebufferSession.reset()
    }

    /**
     * 开始播放
     */
    fun startPlay(player: StandardGSYVideoPlayer) {
        markPlaybackSetup()
        // video-source-multiline-l0-preload AD-03：同 key 300ms 防抖（消除 logs9 双起播铁证：同影片 5ms 内两次 startPlay）
        // key = 章节 URL ?: 当前视频 URL；key 空白（URL 未就绪）时不防抖，护首播/initSource 早期；
        // 新影片（key 不同）不受限；与 switchToken 解耦（token 在两次调用间已递增，同 token 防抖拦不住）。
        val debounceKey = chapter?.url ?: videoUrl.orEmpty()
        if (debounceKey.isNotBlank() && debounceKey == lastStartPlayDebounceKey &&
            System.currentTimeMillis() - lastStartPlayAt < 300
        ) {
            AppLog.put("VideoRoutesDiag startPlay: 300ms 内同key重复调用丢弃, keyLen=${debounceKey.length}")
            return
        }
        lastStartPlayDebounceKey = debounceKey
        lastStartPlayAt = System.currentTimeMillis()
        // P0: singleUrl 模式（直接传 videoUrl 播放）不需要 source，跳过 source == null 检查
        // 根因：adb am start 传 videoUrl 直接播放 m3u8 时，source 为 null，
        //   原 `if (source == null) return` 导致 singleUrl 分支永远不执行，播放器无法启动
        // 2.7/R-P1-5 补强（校验报告 D-5）：捕获入口 token，全部异步出口校验——
        // startPlay 内层 async 挂 loadScope 不受 switchArticleJob/playEpisodeJob cancel 覆盖，
        // 迟到回调 setUp 前必须校验 token，防止连续切换时旧回调覆盖当前播放会话
        val startPlayToken = currentSwitchToken
        AppLog.put("VideoPlay.startPlay called: singleUrl=$singleUrl, source=${source?.getKey()?.take(2)}, videoUrl=${videoUrl?.take(2)}, token=$startPlayToken")
        if (source == null && !singleUrl) {
            AppLog.put("VideoPlay.startPlay early return: source=null and !singleUrl")
            return
        }
        danmakuStr = null
        danmakuFile = null
        val player = player.getCurrentPlayer()
        if (singleUrl) {
            val mUrl = videoUrl ?: return
            // 4.8b（Z9）：singleUrl 直链即原始 URL，同步历史键
            originalPlayUrl = mUrl
            AppLog.put("VideoPlay.startPlay entering singleUrl branch, mUrl=${mUrl.take(2)}")
            Coroutine.async(loadScope, IO) {
                CacheManager.getLong(VIDEO_POS_NAME + mUrl)?.let {
                    player.seekOnStart = it
                }
                // P0-7：singleUrl 直连同样按书架身份判定（旧行为硬编码 true ⇒ 临时书被当成已入架）；
                // 无 book 身份（纯 URL 直连/下载播放）时保持「已入架」，与既有 intent 缺省语义一致
                inBookshelf = book?.let { resolveVideoBookshelfState(it) } ?: true
                val analyzeUrl = AnalyzeUrl(
                    mUrl,
                    source = source,
                    ruleData = book,
                    chapter = null
                )
                AppLog.put("VideoPlay.startPlay AnalyzeUrl ok, headerMap.size=${analyzeUrl.headerMap.size}, url=${analyzeUrl.url.take(2)}")
                withContext(Main) {
                    if (currentSwitchToken != startPlayToken) {
                        AppLog.put("startPlay singleUrl: token expired, drop late callback")
                        return@withContext
                    }
                    player.mapHeadData = analyzeUrl.headerMap
                    currentPlayHeaders = analyzeUrl.headerMap
                    // Bug8 修复：统一解析播放器页面 URL，避免 3003 错误
                    val url = VideoUrlExtractor.resolvePlayerPageUrl(analyzeUrl.url)
                    player.setUp(url, cachePlay, File(appCtx.externalCache, "exoplayer"), videoTitle)
                    AppLog.put("VideoPlay.startPlay setUp done, autoPlay=$autoPlay, starting playLogic")
                    if (autoPlay) {
                        player.startPlayLogic()
                    }
                }
            }.onError {
                AppLog.put("加载视频链接失败", it, true)
            }
            return
        }
        durChapterPos.takeIf { it > 0 }?.toLong()?.let { player.seekOnStart = it }
        (source as? RssSource)?.let { s ->
            val rssArticle = rssStar?.toRssArticle() ?: rssRecord?.toRssArticle() ?: rssArticles?.getOrNull(rssArticleIndex)
            if (rssArticle == null) {
                // BUG4 fix: 正常滑动退出时rssArticle变null属正常流程，toast干扰用户体验
                // 改为静默日志，保留问题可追溯性
                AppLog.putWarn("VideoPlay: rssArticle is null in startPlay, rssArticleIndex=$rssArticleIndex")
                return
            }
            val ruleContent = s.ruleContent
            // 多线路多集按需采集新模式：ruleRoutes/ruleEpisodes非空时走Rss.getContent（getContentAwait内部走getRoutesContentAwait分支）
            val hasNewRoutesMode = !s.ruleRoutes.isNullOrBlank() && !s.ruleEpisodes.isNullOrBlank()
            if (ruleContent.isNullOrBlank() && !hasNewRoutesMode) {
                // R5 自动视频链接抓取 + R3 title 修复
                videoTitle = rssArticle.title
                // 4.8b（Z9）：嗅探前捕获原始 URL（文章链接可重嗅），作为播放历史键
                originalPlayUrl = rssArticle.link
                postEvent(EventBus.VIDEO_SUB_TITLE, "正在抓取视频链接...")
                Coroutine.async(loadScope, IO) {
                    // 阶段8 F10：优先使用预缓冲的 HTML 缓存，跳过网络请求
                    val cachedHtml = preloadedHtmls[rssArticle.link]
                    val html = if (cachedHtml != null) {
                        cachedHtml
                    } else {
                        // 获取文章页面 HTML
                        val pageAnalyzeUrl = AnalyzeUrl(rssArticle.link, source = source, ruleData = rssArticle)
                        val res = pageAnalyzeUrl.getStrResponseAwait()
                        res.body ?: ""
                    }
                    // app-stability-round2 P1-4: 精确方法优先（标签/Meta/JSON/JS变量），正则后移为兜底的兜底
                    // 根因：原 extract 5种方法混合，正则抓到非视频链接（?url= 参数页面）直接播放，不触发嗅探
                    val videoUrls = VideoUrlExtractor.extractPrecise(html, rssArticle.link)
                    when {
                        videoUrls.size == 1 -> {
                            // R5 单 URL 分支
                            val mUrl = videoUrls[0]
                            videoUrl = mUrl
                            val playAnalyzeUrl = AnalyzeUrl(mUrl, source = source, ruleData = rssArticle)
                            // R5 Header 修复：注入 Referer（模拟 WebView 行为，解决 CDN 防盗链 404）
                            if (!playAnalyzeUrl.headerMap.any { it.key.equals("Referer", ignoreCase = true) }) {
                                playAnalyzeUrl.headerMap["Referer"] = rssArticle.link
                            }
                            withContext(Main) {
                                if (currentSwitchToken != startPlayToken) {
                                    AppLog.put("startPlay R5命中: token expired, drop late callback")
                                    return@withContext
                                }
                                player.mapHeadData = playAnalyzeUrl.headerMap
                                currentPlayHeaders = playAnalyzeUrl.headerMap
                                // Bug8 修复：统一解析播放器页面 URL
                                val resolvedUrl = VideoUrlExtractor.resolvePlayerPageUrl(playAnalyzeUrl.url)
                                player.setUp(resolvedUrl, cachePlay, File(appCtx.externalCache, "exoplayer"), rssArticle.title)
                                postEvent(EventBus.VIDEO_SUB_TITLE, rssArticle.title)
                                if (autoPlay) {
                                    player.startPlayLogic()
                                }
                            }
                        }
                        videoUrls.size > 1 -> {
                            // R5 多 URL 分支：构建 RssRoute（包装为单线路，保持数据层一致）
                            val episodes = videoUrls.mapIndexed { i, url ->
                                RssEpisode(title = "第${i + 1}集", url = url)
                            }
                            val route = RssRoute(name = "线路1", episodes = episodes)
                            rssRoutes = listOf(route)
                            rssRouteIndex = 0
                            rssEpisodes = episodes
                            rssEpisodeIndex = 0
                            withContext(Main) {
                                postEvent(EventBus.VIDEO_SUB_TITLE, rssArticle.title)
                                playRssEpisode(player, episodes[0])
                                postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
                            }
                        }
                        else -> {
                            // R5 第二层降级：网络抓包拦截（BackstageWebView shouldInterceptRequest + JS hook）
                            // 静态 HTML 解析未命中时，启动 WebView 加载页面，拦截 fetch/XHR/MediaSource 等动态请求
                            // 适用场景：JS 动态构造视频 URL、播放器运行时请求 m3u8、CDN 鉴权 URL 等
                            AppLog.putInfo("R5静态解析未命中, 启动网络抓包拦截, ${VideoUrlExtractor.sanitizeUrl(rssArticle.link)}")
                            // app-stability-round2 P2-2: 嗅探超时从 15s 缩短为 10s（慢站点由 delayTime 自适应）
                            val webViewCandidate = VideoUrlExtractor.extractWithWebView(
                                url = rssArticle.link,
                                source = source,
                                delayTime = VideoUrlExtractor.R5_DELAY_TIME,
                                timeout = VideoUrlExtractor.R5_TIMEOUT
                            )
                            val webViewUrl = webViewCandidate?.url
                            if (webViewUrl != null) {
                                // R5 网络抓包命中：走单 URL 播放流程（复用单 URL 分支模式）
                                AppLog.putInfo("R5网络抓包命中, ${VideoUrlExtractor.sanitizeUrl(webViewUrl)}")
                                videoUrl = webViewUrl
                                val playAnalyzeUrl = AnalyzeUrl(webViewUrl, source = source, ruleData = rssArticle)
                                // R-P1-2 过渡版 → Phase 3 收口：HeaderResolver.merge 三层头合并（嗅探覆盖源配置 + Referer 兜底页面链接 + CookieManager 域内兜底）
                                val merged = HeaderResolver.merge(
                                    candidate = webViewCandidate,
                                    baseHeaders = playAnalyzeUrl.headerMap,
                                    refererFallback = rssArticle.link,
                                    targetUrl = webViewUrl
                                )
                                playAnalyzeUrl.headerMap.clear()
                                playAnalyzeUrl.headerMap.putAll(merged)
                                withContext(Main) {
                                    if (currentSwitchToken != startPlayToken) {
                                        AppLog.put("startPlay 视频URL分支: token expired, drop late callback")
                                        return@withContext
                                    }
                                    player.mapHeadData = playAnalyzeUrl.headerMap
                                    currentPlayHeaders = playAnalyzeUrl.headerMap
                                    // Bug8 修复：统一解析播放器页面 URL
                                    val resolvedUrl = VideoUrlExtractor.resolvePlayerPageUrl(playAnalyzeUrl.url)
                                    player.setUp(resolvedUrl, cachePlay, File(appCtx.externalCache, "exoplayer"), rssArticle.title)
                                    postEvent(EventBus.VIDEO_SUB_TITLE, rssArticle.title)
                                    if (autoPlay) {
                                        player.startPlayLogic()
                                    }
                                }
                            } else {
                                // app-stability-round2 P1-4: 第三层兜底——正则提取（嗅探失败后）
                                // 正则用 isStrictVideoUrl 严格过滤，不再抓到 ?url= 等非视频页面链接
                                AppLog.putInfo("R5嗅探未命中, 启动正则兜底, ${VideoUrlExtractor.sanitizeUrl(rssArticle.link)}")
                                val regexUrls = VideoUrlExtractor.extractByRegex(html, rssArticle.link)
                                if (regexUrls.isNotEmpty()) {
                                    // 正则兜底命中：走单 URL 播放流程
                                    AppLog.putInfo("R5正则兜底命中, count=${regexUrls.size}, ${VideoUrlExtractor.sanitizeUrl(regexUrls[0])}")
                                    val mUrl = regexUrls[0]
                                    videoUrl = mUrl
                                    val playAnalyzeUrl = AnalyzeUrl(mUrl, source = source, ruleData = rssArticle)
                                    if (!playAnalyzeUrl.headerMap.any { it.key.equals("Referer", ignoreCase = true) }) {
                                        playAnalyzeUrl.headerMap["Referer"] = rssArticle.link
                                    }
                                    withContext(Main) {
                                        if (currentSwitchToken != startPlayToken) {
                                            AppLog.put("startPlay 正则兜底: token expired, drop late callback")
                                            return@withContext
                                        }
                                        player.mapHeadData = playAnalyzeUrl.headerMap
                                        currentPlayHeaders = playAnalyzeUrl.headerMap
                                        val resolvedUrl = VideoUrlExtractor.resolvePlayerPageUrl(playAnalyzeUrl.url)
                                        player.setUp(resolvedUrl, cachePlay, File(appCtx.externalCache, "exoplayer"), rssArticle.title)
                                        postEvent(EventBus.VIDEO_SUB_TITLE, rssArticle.title)
                                        if (autoPlay) {
                                            player.startPlayLogic()
                                        }
                                    }
                                } else {
                                    // T2.10: 第四层降级——正则兜底也失败，不再回退文章链接给 ExoPlayer
                                    // 原方案：回退 rssArticle.link（肯定非视频流URL）→ ExoPlayer 加载报 UnrecognizedInputFormatException
                                    // 新方案：提示用户抓取失败（video-sniff-403-and-rss-classic-fix Phase 2 (3.7)：
                                    // 原"WebView 降级"已随 WebView 播放器删除，改统一错误提示）
                                    // 解决 Bug-19：ExoPlayer 不再加载非视频流URL
                                    AppLog.putWarn("R5全层降级失败, 触发统一错误提示, ${VideoUrlExtractor.sanitizeUrl(rssArticle.link)}")
                                    withContext(Main) {
                                        postEvent(
                                            EventBus.VIDEO_PLAY_ERROR,
                                            "播放失败：视频地址抓取失败（R5 全层降级均失败），请重试、切换线路/源，或用系统浏览器打开"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.onError {
                    AppLog.put("R5自动抓取视频链接失败", it, true)
                }
            } else {
                Rss.getContent(loadScope, rssArticle, ruleContent ?: "", s)
                    .onSuccess(IO) { content ->
                        val content = content.trim()
                        // 4.8b（Z9）：嗅探前捕获原始 URL（文章链接可重嗅），作为播放历史键
                        //（多线路分支随后的 playRssEpisode 会覆写为 episode.url）
                        originalPlayUrl = rssArticle.link
                        // R3 多线路支持：优先解析为多线路列表，兼容旧版扁平JSON/多行URL
                        val routes = parseRssRoutes(content, rssArticle.link)
                        AppLog.putDebugWithTag(AppLog.TAG_RSS, "parseRssRoutes结果: routesNull=${routes == null}, routesSize=${routes?.size ?: 0}", level = AppLog.Level.DEBUG)
                        if (routes != null && routes.isNotEmpty()) {
                            rssRoutes = routes
                            // direct-route-first: 自动选集优先直链线路——ffzy 等站首线路为 /share/ 分享页
                            // （需二次解析且页面 HTML 为空不可解析），次线路直接给 .m3u8 直链；
                            // 无直链线路时回落首线路（保持旧行为）
                            val directRouteIdx = routes.indexOfFirst { rt ->
                                rt.episodes.any { VideoUrlExtractor.isDirectVideoStreamUrl(it.url) }
                            }.takeIf { it > 0 } ?: 0
                            rssRouteIndex = directRouteIdx
                            rssEpisodes = routes[directRouteIdx].episodes
                            rssEpisodeIndex = 0
                            AppLog.put("VideoRoutesDiag startPlay rssRoutes rebuilt: routes=${routes.size}, routeIdx=$directRouteIdx, episodes=${rssEpisodes?.size}")
                            postEvent(EventBus.VIDEO_SUB_TITLE, rssArticle.title) // R3 title 修复
                            playRssEpisode(player, routes[directRouteIdx].episodes[0])
                            postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1)) //通知 UI 更新多集列表
                            return@onSuccess
                        }
                        // 单 URL（现有逻辑）
                        AppLog.put("VideoRoutesDiag startPlay rssRoutes null -> fallback single: routes=${routes?.size}, current rssEpisodes=${rssEpisodes?.size}")
                        // 2.4/R-P1-2：嗅探上下文头收集（T4.4/P3-1 两分支命中时记录，analyzeUrl 组装后 merge）
                        var sniffMergedHeaders: Map<String, String> = emptyMap()
                        val mUrl = if (content.isEmpty()) {
                            // T4.4: 视频型订阅源（有视频规则）正文为空走正常空分支，不抛异常
                            // 日志实证：视频型订阅源正文解析 100% 走异常分支（ContentEmptyException），异常噪音大
                            // 视频地址本就可由嗅探获取，正文为空属正常场景——降级 R5 嗅探（与 P3-1 无效 URL 降级路径一致）
                            // 未配置视频规则的源（type=0 网页模式）保持 ReadRssViewModel 现有异常路径，便于发现真实解析故障
                            AppLog.putInfo("T4.4: 视频型订阅源正文为空, 降级R5嗅探, ${VideoUrlExtractor.sanitizeUrl(rssArticle.link)}")
                            val sniffCandidate = VideoUrlExtractor.extractWithWebView(
                                url = rssArticle.link, source = source,
                                delayTime = VideoUrlExtractor.R5_DELAY_TIME,
                                timeout = VideoUrlExtractor.R5_TIMEOUT
                            )
                            sniffMergedHeaders = sniffCandidate?.headers ?: emptyMap()
                            val sniffUrl = sniffCandidate?.url
                            if (sniffUrl != null) {
                                AppLog.putInfo("T4.4降级R5嗅探命中, ${VideoUrlExtractor.sanitizeUrl(sniffUrl)}")
                                sniffUrl
                            } else {
                                AppLog.putWarn("T4.4降级R5嗅探未命中, 回退文章链接, ${VideoUrlExtractor.sanitizeUrl(rssArticle.link)}")
                                rssArticle.link
                            }
                        } else if (content.contains("<MPD", ignoreCase = true)) { //当作mpd文本（P1-A修复：精确判断DASH清单，避免HTML/XML误判）
                            val name = MD5Utils.md5Encode(content) + ".mpd"
                            val file = FileUtils.createFileIfNotExist(videoTempFile,name)
                            file.writeText(content)
                            Uri.fromFile(file).toString()
                        } else {
                            val resolved = NetworkUtils.getAbsoluteURL(rssArticle.link, content)
                            // P3-1 修复（检查点2扩展测试发现）：ruleContent返回content有效性校验
                            // 根因：源11-12 ruleContent配置错误，Rss.getContent返回HTML(6816字节含<script>)而非视频URL
                            // 底层无校验直接当URL→ExoPlayer 2004错误→降级WebView也失败
                            // 修复：校验URL有效性(长度≤2048+无HTML标签)，失败时降级R5嗅探
                            if (isValidVideoContentUrl(resolved)) {
                                resolved
                            } else {
                                AppLog.putWarn("P3-1: ruleContent返回非视频URL, 先试精确提取, len=${resolved.length}, hasScript=${resolved.contains("<script", ignoreCase = true)}")
                                // REQ-10 / tasks 2.1：R5 嗅探（需 WebView 渲染，秒级）之前先用**零成本**的
                                // `extractPrecise` 在**已取到的正文 HTML** 里精确找直链（标签/Meta/JSON/JS 变量四法）：
                                // 命中即秒级出地址；未命中才回落原有 R5 嗅探（行为不劣化，不新增网络请求）。
                                // 注意：不得改动 `extractWithWebView` 的内存去重 key（完整 URL）。
                                val preciseStart = System.currentTimeMillis()
                                val precise = kotlin.runCatching {
                                    VideoUrlExtractor.extractPrecise(content, rssArticle.link)
                                }.getOrDefault(emptyList())
                                if (precise.isNotEmpty()) {
                                    AppLog.putInfo(
                                        "精确提取命中 ruleContent失败回退: count=${precise.size}, elapsed=${System.currentTimeMillis() - preciseStart}ms, url=${VideoUrlExtractor.sanitizeUrl(precise.first())}"
                                    )
                                    precise.first()
                                } else {
                                    AppLog.putInfo(
                                        "精确提取未命中, 回落R5嗅探: elapsed=${System.currentTimeMillis() - preciseStart}ms"
                                    )
                                    val sniffCandidate = VideoUrlExtractor.extractWithWebView(
                                        url = rssArticle.link, source = source,
                                        delayTime = VideoUrlExtractor.R5_DELAY_TIME,
                                        timeout = VideoUrlExtractor.R5_TIMEOUT
                                    )
                                    sniffMergedHeaders = sniffCandidate?.headers ?: emptyMap()
                                    val sniffUrl = sniffCandidate?.url
                                    if (sniffUrl != null) {
                                        AppLog.putInfo("P3-1降级R5嗅探命中, ${VideoUrlExtractor.sanitizeUrl(sniffUrl)}")
                                        sniffUrl
                                    } else {
                                        AppLog.putWarn("P3-1降级R5嗅探未命中, 回退文章链接, ${VideoUrlExtractor.sanitizeUrl(rssArticle.link)}")
                                        rssArticle.link
                                    }
                                }
                            }
                        }
                        videoUrl = mUrl
                        val analyzeUrl = AnalyzeUrl(
                            mUrl,
                            source = source,
                            ruleData = rssArticle
                        )
                        // 2.4/R-P1-2：嗅探上下文优先 merge（覆盖源配置默认值，防 403 收益覆盖全部降级路径）
                        sniffMergedHeaders.forEach { (k, v) ->
                            analyzeUrl.headerMap[k] = v
                        }
                        // R5 Header 修复：注入 Referer（模拟 WebView 行为，解决 CDN 防盗链 404）
                        if (!analyzeUrl.headerMap.any { it.key.equals("Referer", ignoreCase = true) }) {
                            analyzeUrl.headerMap["Referer"] = rssArticle.link
                        }
                        val playUrl = analyzeUrl.url
                        withContext(Main) {
                            if (currentSwitchToken != startPlayToken) {
                                AppLog.put("startPlay 单URL: token expired, drop late callback")
                                return@withContext
                            }
                            player.mapHeadData = analyzeUrl.headerMap
                            currentPlayHeaders = analyzeUrl.headerMap
                            // Bug8 修复：统一解析播放器页面 URL
                            val resolvedUrl = VideoUrlExtractor.resolvePlayerPageUrl(playUrl)
                            player.setUp(resolvedUrl, cachePlay, File(appCtx.externalCache, "exoplayer"), rssArticle.title)
                            postEvent(EventBus.VIDEO_SUB_TITLE, rssArticle.title) // R3 title 修复
                            if (autoPlay) {
                                player.startPlayLogic()
                            }
                        }
                    }.onError {
                        AppLog.put("加载订阅源为链接的正文失败", it, true)
                    }
            }
            return
        }
        val book = book
        if (book == null) {
            appCtx.toastOnUi("未找到书籍")
            return
        }
        chapter = if (episodes.isNullOrEmpty()) {
            //没有卷目录，那么卷就是播放的章节（适合电影类，没有剧集，全是线路卷章节，如果全是章节没有卷的写法，播放完后会继续下一个线路重复播放）
            val durVolume = durVolume
            when {
                durVolume == null -> null
                durVolume.url.startsWith(durVolume.title) -> null //卷章节没获取到链接（链接以标题开头）则返回null
                else -> durVolume
            }
        } else {
            // 优先获取当前索引的剧集，如果不存在则尝试获取第一个剧集
            episodes?.getOrNull(chapterInVolumeIndex) ?: run {
                chapterInVolumeIndex = 0
                episodes?.getOrNull(chapterInVolumeIndex)
            }
        }
        val chapter = chapter
        if (chapter == null) {
            AppLog.put("startPlay: 未找到章节, tocSize=${toc?.size}, volumes=${volumes.size}, episodes=${episodes?.size ?: -1}, durVolumeIndex=$durVolumeIndex, chInVol=$chapterInVolumeIndex, bookDurChIdx=${book.durChapterIndex}")
            appCtx.toastOnUi("未找到章节")
            return
        }
        // video-booksource-align-rss task 2.5：书源分支瘦身为定位章节+委托，
        // 采集链（L0 直链/getContent/嗅探/头合并/setUp）唯一实现在 VideoPlaybackPipeline
        startPlayBookChapter(player, book, chapter)
        isLoading = false
    }

    /**
     * 退出全屏，主要用于返回键
     *
     * @return 返回是否全屏
     */
    fun backFromWindowFull(context: Context?): Boolean {
        var backFrom = false
        val vp =
            (CommonUtil.scanForActivity(context)).findViewById<View?>(Window.ID_ANDROID_CONTENT) as ViewGroup
        val oldF = vp.findViewById<View?>(FULLSCREEN_ID)
        if (oldF != null) {
            backFrom = true
            CommonUtil.hideNavKey(context)
            if (videoManager.lastListener() != null) {
                videoManager.lastListener().onBackFullscreen()
            }
        }
        return backFrom
    }
    /**
     * 页面销毁了记得调用是否所有的video
     */
    fun releaseAllVideos() {
        // 诊断埋点：releaseVideos() 触发源定位（铁证：2026-09-04 播放页 10s 后播放器被莫名整体回收）
        AppLog.put(
            "VideoPlay.releaseAllVideos: caller=" +
                Throwable().stackTrace.take(4).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        )
        if (videoManager.listener() != null) {
            videoManager.listener().onCompletion()
        }
        videoManager.releaseMediaPlayer()
        // §14.5：会话结束统一释放预解析/预填/预缓冲（先取消在途预取，避免释放后又写回残留；
        // 日志 stage=preload_release 可证）
        clearPreloadCache("session_end")
        // 布局切换修复（2026-09-14 用户真机铁证 17:27:25 段落：沉浸式→传统 0->1 无响应）：
        // switchLayoutMode 释放旧容器（GSYVideoView.release→releaseVideos）牵连本函数清空
        // source/book/toc 全局状态，而 setupLegacyMode→startLegacyPlayback 依赖残留状态起播，
        // 清空后 startPlay early return(source=null) 播放器无响应（17:30:29 反向切换碰巧因
        // isLoading 悬挂未清空而幸存，症状不对称）。layoutSwitchInProgress 窗口内跳过状态清空，
        // 仅释放 mediaPlayer；Activity 销毁路径（开关已复位）不受影响。
        if (!isLoading && !layoutSwitchInProgress) {
            //还原所有状态
            videoUrl = null
            originalPlayUrl = null // 4.8b：历史键同步清空
            singleUrl = false
            videoTitle = null
            source = null
            book = null
            toc = null
            chapter = null
            volumes.clear()
            episodes = null
            chapterInVolumeIndex = 0
            durVolumeIndex = 0
            durVolume = null
            durChapterPos = 0
            inBookshelf = true
            rssStar = null
            rssRecord = null
            danmakuStr = null
            danmakuFile = null
            lockCurScreen = false
            isPortraitVideo = false
            rssEpisodes = null
            rssEpisodeIndex = 0
            rssRoutes = null
            rssRouteIndex = 0
            release()
            if (needClearTemp) {
                needClearTemp = false
                FileUtils.delete(videoTempFile)
            }
        }
    }
    /**
     * singleTask 复用（VideoPlayerActivity.onNewIntent）前重置播放会话状态
     *
     * 与 [releaseAllVideos] 的区别：
     * - 不释放 videoManager 媒体播放器（ViewPager2 模式下各 Fragment 自行管理播放器，由 Activity 先释放旧 Fragment）
     * - rssArticles 文章列表上下文由调用方（ReadRss/搜索链路）在 startActivity 前写入 VideoPlay，
     *   新意图为订阅源文章时需保留（preserveRssArticlesContext=true），否则会被误清导致文章上下滑动模式丢失
     *
     * 用途：清空上一次播放会话残留字段，避免污染下一次播放
     * （铁证：下载管理播放完下载视频后，再从订阅源在线播放，因旧 videoUrl/singleUrl 残留导致仍播旧视频）。
     */
    fun resetForNewIntent(preserveRssArticlesContext: Boolean = false) {
        // 取消进行中的异步切换/抓取任务，避免旧会话回调写回新会话状态
        switchArticleJob?.cancel()
        playEpisodeJob?.cancel()
        stopLoading()
        isLoading = false
        hasPlayedSuccessfully = false
        isResumeFromFloat = false
        release()
        videoUrl = null
        originalPlayUrl = null // 4.8b：历史键同步清空
        singleUrl = false
        videoTitle = null
        currentPlayHeaders = null
        source = null
        book = null
        toc = null
        chapter = null
        volumes.clear()
        episodes = null
        chapterInVolumeIndex = 0
        durVolumeIndex = 0
        durVolume = null
        durChapterPos = 0
        inBookshelf = true
        rssStar = null
        rssRecord = null
        danmakuStr = null
        danmakuFile = null
        lockCurScreen = false
        isPortraitVideo = false
        rssEpisodes = null
        rssEpisodeIndex = 0
        rssRoutes = null
        rssRouteIndex = 0
        // 加载标记必须无条件复位：preserve=true 时上一会话的分页任务已被取消，
        // 取消不会走 onError ⇒ 标记若不复位会永久为 true，导致后续分页恒被跳过。
        isLoadingMoreArticles = false
        if (!preserveRssArticlesContext) {
            rssArticles = null
            rssArticleIndex = 0
            rssSortName = null
            rssSortUrl = null
            rssNextPageUrl = null
            rssArticlePage = 1
            rssArticlesHasMore = true
            lastPlayedArticleLink = null
        }
        clearPreloadCache("new_intent")
    }

    /**
     * 暂停播放
     */
    fun onPause() {
        if (videoManager.listener() != null) {
            videoManager.listener().onVideoPause()
        }
    }

    /**
     * 恢复播放
     */
    fun onResume() {
        if (videoManager.listener() != null) {
            videoManager.listener().onVideoResume()
        }
    }


    /**
     * 恢复暂停状态
     * @param seek 是否产生seek动作,直播设置为false
     */
    fun onResume(seek: Boolean) {
        if (videoManager.listener() != null) {
            videoManager.listener().onVideoResume(seek)
        }
    }

    //播放器移植 - 辅助函数
    @SuppressLint("StaticFieldLeak")
    private var sSwitchVideo: StandardGSYVideoPlayer? = null
    private var sMediaPlayerListener: GSYMediaPlayerListener? = null
    fun savePlayState(switchVideo: StandardGSYVideoPlayer) {
        when (switchVideo) {
            is VideoPlayer -> sSwitchVideo = switchVideo.saveState()
            is FloatingPlayer -> sSwitchVideo = switchVideo.saveState()
        }
        sMediaPlayerListener = switchVideo
    }
    fun clonePlayState(switchVideo: StandardGSYVideoPlayer) {
        when (switchVideo) {
            is VideoPlayer -> sSwitchVideo?.let { switchVideo.cloneState(it) }
            is FloatingPlayer -> sSwitchVideo?.let { switchVideo.cloneState(it) }
        }
    }

    /**
     * §10.1：解绑播放状态引用，**不再模拟 `onAutoCompletion`**
     *
     * 旧实现在此主动触发完成回调，等于「切悬浮窗/退出页面」被当成「本集播完」，
     * 会在统一续播入口（[advanceEpisode]）接线下误推进一集；且与真实结束共用去重窗口，
     * 可能吞掉真实结束事件。释放语义只做解绑。
     */
    fun release() {
        cancelPendingAdvance("release")
        sMediaPlayerListener = null
        sSwitchVideo = null
    }

    fun stopLoading() {
        loadScope.coroutineContext.cancelChildren()
    }

    suspend fun initSource(sourceKey: String?, sourceType: Int?, bookUrl: String?, record:String?): Boolean = withContext(IO) {
        isLoading = true
        // §7.1：新会话开始前取消上一会话尚未执行的续播倒计时
        cancelPendingAdvance("session_switch")
        // A2 修复：新源加载视为首次播放（CDN 冷启动场景，BUFFERING 超时 25s）
        hasPlayedSuccessfully = false
        // 多线路多集状态初始化：initSource 是所有 isNew=true 新会话的必经入口
        // （Activity 首次进入 / onNewIntent / Service 新播放），此处统一重置线路/集数状态，
        // 防止上一会话残留导致左下角选择器显示旧视频数据（主动退出后重新进入场景）。
        // 悬浮窗恢复（isNew=false）不经过本函数，当前会话状态不受影响；
        // 多线路多集数据由后续解析链路重建（startPlay 多线路分支 / 书源卷章映射 / R5 多 URL）。
        rssRoutes = null
        rssEpisodes = null
        rssRouteIndex = 0
        rssEpisodeIndex = 0
        // §1.6：新会话复位结束令牌，避免上一会话的结束事件影响本次推进判定
        EndedTokenDeduper.reset()
        // §13.8：新会话复位卡顿累计（换片/换源不继承上一部作品的卡顿提示）
        resetRebufferStats()
        // §6.5 / §14.5：换源/新会话时预解析与预填结果全部失效（禁止跨源命中旧 finalUrl），
        // 释放日志 stage=preload_release reason=source_switch 可证无残留
        clearPreloadCache("source_switch")
        AppLog.put("VideoRoutesDiag initSource begin: sourceKey=${sourceKey?.take(2)}***, sourceType=$sourceType, singleUrl=$singleUrl, bookUrlNotNull=${bookUrl != null}, recordNotNull=${record != null}, routes=null, episodes=null")
        source = sourceKey?.let {
            when (sourceType) {
                SourceType.book -> appDb.bookSourceDao.getBookSource(it)
                SourceType.rss -> appDb.rssSourceDao.getByKey(it)
                else -> null
            }
        }
        // P0-7：库中身份先取一次，供书架判定与 book 兜底复用（避免同一 bookUrl 两次 DB 查询）
        val storedBook = bookUrl?.let { appDb.bookDao.getBook(it) }
        book = bookUrl?.let {
            toc = appDb.bookChapterDao.getChapterList(it)
            volumes.clear()
            toc?.forEach { t ->
                if (t.isVolume) {
                    volumes.add(t)
                }
            }
            storedBook ?: appDb.searchBookDao.getSearchBook(it)?.toBook()
        }?.also { b ->
            // P0-7：书架身份按**库中身份**解析（库中无记录 ⇒ 纯搜索书/临时书 ⇒ 未入架），
            // 取代旧行为「intent 缺省 true 恒定已入架」——否则仅搜索过的书退出时不再询问加入书架
            inBookshelf = resolveVideoBookshelfState(storedBook)
            chapterInVolumeIndex = b.chapterInVolumeIndex
            durVolumeIndex = b.durVolumeIndex
            durChapterPos = b.durChapterPos
            source = appDb.bookSourceDao.getBookSource(b.origin)
            withContext(Main) {
                SourceCallBack.callBackBook(SourceCallBack.START_READ, source as BookSource?, b, chapter)
            }
        }
        // video-booksource-multiroute fix："未找到章节"根因修复——视频书源首次进入时
        // 目录可能尚未入库（发现页 VideoBookPreloader 只预加载前 12 项，且加载与点击存在竞态），
        // 此处同步加载目录，不再依赖预加载碰运气；目录仍空时才由 startPlay 报"未找到章节"
        val bsVideoForToc = source as? BookSource
        val bookForToc = book
        // video-source-multiline-l0-preload 1.0b：目录来源+耗时埋点（DB 命中 or 即时加载）
        val tocFromDb = toc?.isNotEmpty() == true
        val instantLoadStartMs = System.currentTimeMillis()
        // video-source-dual-track AD-03：门禁解耦——原条件含静态视频类型判定，对"视频身份由目录 JS
        // 运行时写入 book.type"的自定义源恒为假，导致目录永不加载（死锁式"未找到章节"）。
        // 现仅解耦该条件：源为 BookSource 且目录为空即触发即时加载；是否按视频链路处理交由
        // 后续映射环节的 AD-02 helper 判定（保留 BookSource 非空守卫，避免订阅源/单 URL 会话误入）。
        // video-cache-and-multiep AD-06：视频书源且目标集未缓存 ⇒ 强制刷新目录（不复用旧目录）
        val targetChapter = chapter
        val forceRefreshToc = bsVideoForToc != null && bookForToc != null && targetChapter != null &&
                bsVideoForToc.isVideoSource(bookForToc.type) &&
                !LocalMediaResolver.hasLocal(bookForToc, targetChapter)
        if (bsVideoForToc != null && bookForToc != null && (toc.isNullOrEmpty() || forceRefreshToc)) {
            if (forceRefreshToc) {
                AppLog.put("VideoRoutesDiag tocSource: forcedRefresh=true（目标集未缓存，重新拉目录）")
            }
            // MacCMS detail 接口响应本身含 vod_play_url，tocUrl 空时用 bookUrl 直接当目录地址
            if (bookForToc.tocUrl.isBlank()) {
                bookForToc.tocUrl = bookForToc.bookUrl
            }
            kotlin.runCatching {
                val chapters = WebBook.getChapterListAwait(bsVideoForToc, bookForToc).getOrThrow()
                if (chapters.isNotEmpty()) {
                    bookForToc.save()
                    appDb.bookChapterDao.delByBook(bookForToc.bookUrl)
                    appDb.bookChapterDao.insert(*chapters.toTypedArray())
                    toc = chapters
                }
            }.onFailure {
                AppLog.put("视频书源目录即时加载失败 ${it.localizedMessage}", it)
            }
            volumes.clear()
            toc?.forEach { t ->
                if (t.isVolume) {
                    volumes.add(t)
                }
            }
            if (bsVideoForToc.isVideoSource(bookForToc?.type)) {
                AppLog.put(
                    "VideoRoutesDiag initSource tocSource: fromDb=false, instantLoad=true, " +
                        "tocSize=${toc?.size}, volumes=${volumes.size}, " +
                        "loadMs=${System.currentTimeMillis() - instantLoadStartMs}"
                )
            }
        } else if (tocFromDb && bsVideoForToc.isVideoSource(bookForToc?.type)) {
            AppLog.put(
                "VideoRoutesDiag initSource tocSource: fromDb=true, instantLoad=false, " +
                    "tocSize=${toc?.size}, volumes=${volumes.size}, branch=volumes/flat判定"
            )
        }
        upEpisodes()
        AppLog.put("initSource: 视频书源目录映射, tocSize=${toc?.size}, volumes=${volumes.size}, durVolumeIndex=$durVolumeIndex, chInVol=$chapterInVolumeIndex, bookDurChIdx=${book?.durChapterIndex}")
        // video-booksource-multiroute：视频书源时把卷章映射为线路/集数模型，
        // 复用订阅源线路/集数选择器 UI（数据源 rssRoutes/rssEpisodes），UI 层零改动
        val bookSourceForRoutes = source as? BookSource
        if (bookSourceForRoutes.isVideoSource(bookForToc?.type) && volumes.isNotEmpty()) {
            val tocList = toc.orEmpty()
            val mappedRoutes: List<RssRoute> = volumes.mapIndexed { vIndex, volume ->
                val start = volume.index
                val end = volumes.getOrNull(vIndex + 1)?.index ?: tocList.size
                RssRoute(
                    name = volume.title,
                    episodes = tocList.subList(start, end)
                        .filter { !it.isVolume }
                        .map { RssEpisode(title = it.title, url = it.url) }
                )
            }
            // 书源视频直链线路优选（对齐订阅源 directRouteIdx，红队 R3-4 同源问题）：
            // 首线路常为网页播放页（需二次嗅探、易失败黑屏），多线路时优先选含 m3u8/mp4 直链的线路。
            // 仅在无历史进度时生效（book.durChapterIndex>0 尊重用户上次选择）
            var preferIdx = 0
            if ((bookForToc?.durChapterIndex ?: 0) <= 0) {
                mappedRoutes.indexOfFirst { rt ->
                    rt.episodes.any { VideoUrlExtractor.isDirectVideoStreamUrl(it.url) }
                }.takeIf { it > 0 }?.let { preferIdx = it }
            }
            durVolumeIndex = preferIdx
            rssRoutes = mappedRoutes
            upEpisodes()
            rssEpisodes = mappedRoutes.getOrNull(durVolumeIndex)?.episodes
            rssRouteIndex = durVolumeIndex
            rssEpisodeIndex = chapterInVolumeIndex
            AppLog.put("VideoRoutesDiag initSource book#volumes: volumes=${volumes.size}, routes=${rssRoutes?.size}, episodes=${rssEpisodes?.size}, routeIdx=$rssRouteIndex, epIdx=$rssEpisodeIndex")
            // 通知 UI 重建线路/集数选择器：书源卷章映射完成即刷新（首次进入/切换影片共用）
            postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
            // video-booksource-align-rss AD-01：书源侧 VideoPlaybackQueue 接入删除（单页化后
            // 无扁平位映射/占位页需求），组件文件保留供订阅源多集分页改造后续用
        } else if (bookSourceForRoutes.isVideoSource(bookForToc?.type)) {
            // ui-batch-fix-0905：无卷书源回退——TOC 为扁平章节列表（无卷行）时映射整体跳过，
            // 导致沉浸式左下角集数选择器与详情抽屉空白（与订阅源体验不一致）。
            // 镜像 parseRssRoutes 扁平回退：全部章节包装为单线路"线路1"，
            // 复用 UP_VIDEO_INFO 事件链，UI 层零改动（线路选择器沿用 size>1 渲染规则，单线路不显示）
            val flatToc = toc.orEmpty().filter { !it.isVolume }
            if (flatToc.isNotEmpty()) {
                val episodes = flatToc.map { RssEpisode(title = it.title, url = it.url) }
                val singleRoute = listOf(RssRoute(name = "线路1", episodes = episodes))
                rssRoutes = singleRoute
                upEpisodes()
                rssEpisodes = episodes
                rssRouteIndex = 0
                rssEpisodeIndex = chapterInVolumeIndex.coerceIn(0, (episodes.size - 1).coerceAtLeast(0))
                AppLog.put("VideoRoutesDiag initSource book#flat: episodes=${episodes.size}, routeIdx=$rssRouteIndex, epIdx=$rssEpisodeIndex")
                // 通知 UI 重建线路/集数选择器
                postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
                AppLog.put("initSource: 无卷书源单线路回退, episodes=${episodes.size}, rssEpisodeIndex=$rssEpisodeIndex")
            }
        }
        // P0: singleUrl 模式（直接传 videoUrl 播放）不需要源，跳过 source == null 检查
        // 根因：adb am start 传 videoUrl 直接播放 m3u8 时，sourceKey 为 null 导致 source == null，
        //   initSource 返回 false → VideoPlayerActivity finish() 退出，无法测试播放
        if (source == null && !singleUrl) {
            // V-004-P0-2: initSource 失败记录详细原因（不静默返回 false）
            // 根因：004 日志 18:48-19:16 期间 9 次 Activity 启动但播放器未初始化，
            //   initSource 返回 false 时无日志，无法定位失败原因
            AppLog.put(
                "VideoPlay.initSource failed: source not found, " +
                    "sourceKey=${sourceKey?.take(2)}***, sourceType=$sourceType, " +
                    "bookUrl=${bookUrl?.take(2)}***, record=${record?.take(2)}***"
            )
            withContext(Main) {
                appCtx.toastOnUi("未找到源")
            }
            return@withContext false
        }
        record?.let{ //订阅源
            val sourceKey = sourceKey ?: return@let
            rssStar =appDb.rssStarDao.get(sourceKey, it)?.also{ r ->
                durChapterPos = r.durPos
            }
            if (rssStar == null) {
                rssRecord = appDb.rssReadRecordDao.getRecord(it,sourceKey)?.also{ r ->
                    durChapterPos = r.durPos
                }
            }
        }
        // video-live-favorite-fix AD-04：记录链兜底——订阅源视频若既无收藏又无阅读记录，
        // 此处「先查后插」补一条（不依赖 ReadRss 的 fire-and-forget 写入时序），
        // 保证收藏/历史/续播三处均可用。
        if (source is RssSource) {
            ensureReadRecord()
        }
        // A5 预热：initSource 完成后异步预加载当前文章 HTML，加速 startPlay 首帧
        // 场景：用户点击视频列表项 → initSource → 预加载 HTML → startPlay 命中 preloadedHtmls 缓存跳过网络请求
        prewarmCurrentArticleHtml(record)
        // §12.2：入口一次性判定播放模式（页面内禁止 FEED↔SERIES 互切；悬浮窗恢复不经过本函数）
        playbackModeState = PlaybackModeState(resolveInitialMode())
        modeHint = null
        VideoTrace.event(
            "session_start",
            "mode" to playbackModeState.mode.name,
            "isBook" to (book != null),
            "singleUrl" to singleUrl
        )
        return@withContext true
    }

    /**
     * A5：首个视频预热机制（预加载当前文章 HTML）
     *
     * 触发点：initSource 完成后（source 已就绪）
     * 价值：startPlay 的 R5 分支会优先使用 preloadedHtmls 缓存跳过网络请求，
     *      VideoUrlExtractor.extractPrecise 仍需执行但耗时极低，首帧延迟主要来自网络请求。
     *
     * 条件：
     * - source 是 RssSource（订阅源视频）
     * - ruleContent 为空（走 R5 抓取，非 Rss.getContent 模式）
     * - ruleRoutes/ruleEpisodes 不同时非空（非多线路多集新模式）
     * - preloadedHtmls 未缓存当前文章
     *
     * @param record 文章 link（rssArticle.link）
     */
    private fun prewarmCurrentArticleHtml(record: String?) {
        val link = record ?: return
        val rssSource = source as? RssSource ?: return
        // ruleContent 不为空 或 ruleRoutes/ruleEpisodes非空（多线路多集新模式）时走 Rss.getContent 而非 R5 抓取，无需预加载 HTML
        if (!rssSource.ruleContent.isNullOrBlank()) return
        if (!rssSource.ruleRoutes.isNullOrBlank() && !rssSource.ruleEpisodes.isNullOrBlank()) return
        // 已预加载过则跳过
        if (preloadedArticles.contains(link) || preloadedHtmls.containsKey(link)) return

        preloadedArticles.add(link)
        AppLog.put("A5 prewarm: start prewarm current article HTML, linkPath=${link.take(2)}***")

        Coroutine.async(loadScope, IO) {
            val rssArticle = rssStar?.toRssArticle() ?: rssRecord?.toRssArticle()
                ?: rssArticles?.getOrNull(rssArticleIndex)
            val pageAnalyzeUrl = AnalyzeUrl(link, source = source, ruleData = rssArticle)
            val res = pageAnalyzeUrl.getStrResponseAwait()
            val html = res.body ?: ""
            if (html.isNotEmpty()) {
                preloadedHtmls[link] = html
                AppLog.put("A5 prewarm: success, htmlLen=${html.length}, linkPath=${link.take(2)}***")
            } else {
                AppLog.put("A5 prewarm: empty html, linkPath=${link.take(2)}***")
            }
        }.onError {
            AppLog.put("A5 prewarm: failed, linkPath=${link.take(2)}***", it)
        }
    }

    fun upEpisodes() {
        val volumes = volumes
        if (volumes.isEmpty()) {
            durVolume = null
            episodes = toc
            return
        }
        val toc = toc ?: return
        durVolume = volumes.getOrNull(durVolumeIndex)
        if (durVolume == null) {
            durVolumeIndex = 0
            durVolume = volumes.getOrNull(durVolumeIndex)
        }
        val startInt = durVolume?.index ?: 0
        val endInt = volumes.getOrNull(durVolumeIndex + 1)?.index ?: toc.size
        episodes = toc.subList(startInt + 1, endInt)
    }

    /**
     * 自动连播边界（纯策略，单测锁定）。
     *
     * 语义为「当前视频的下一集」：目标下标必须仍落在本剧集范围内；
     * 末集之后再前进即越界（调用方给末集提示，不跨影片）。
     */
    internal fun shouldAdvanceEpisode(targetIndex: Int, total: Int): Boolean =
        total > 0 && targetIndex in 0 until total

    fun upDurIndex(offset: Int, player: StandardGSYVideoPlayer): Boolean {
        val episodes = episodes ?: run {
            VideoTrace.event("advance_decision", "offset" to offset, "target" to "STOP", "reason" to "episodes_null")
            return false
        }
        val index = chapterInVolumeIndex + offset
        VideoTrace.event(
            stage = "advance_decision",
            "offset" to offset,
            "from" to chapterInVolumeIndex,
            "to" to index,
            "total" to episodes.size,
            "isBook" to (book != null)
        )
        if (index < 0) {
            appCtx.toastOnUi("已到开头")
            VideoTrace.event("advance_decision", "target" to "STOP", "reason" to "head")
            return false
        }
        if (!shouldAdvanceEpisode(index, episodes.size)) {
            // video-cache-and-multiep R7 / V4：自动播放语义收敛为「当前视频下一集」。
            // 末集播完**不再**跨影片自动切换（跨影片改由用户主动上/下滑手势触发 switchToBookFromList）。
            appCtx.toastOnUi(R.string.video_episode_last_toast)
            VideoTrace.event("advance_decision", "target" to "STOP", "reason" to "last_episode")
            return false
        }
        chapterInVolumeIndex = index
        // 2026-10-25 真机修复：书源线路映射下 `rssEpisodes` 是章节镜像（initSource 时逐集对齐），
        // 自动连播/上一集下一集只推进 chapterInVolumeIndex ⇒ 选集面板与「第X集 · 全Y集」停留旧集。
        // 订阅源不受影响（其 rssEpisodeIndex 由 playRssEpisode 维护）。
        if (book != null) {
            rssEpisodes?.let { mapped ->
                rssEpisodeIndex = index.coerceIn(0, (mapped.size - 1).coerceAtLeast(0))
            }
        }
        saveRead(0)
        startPlay(player)
        postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1)) //更新选集视图
        return true
    }

    /**
     * 统一自动续播入口（design §1.3 / §3.1，AD-01 单一权威）
     *
     * 四个「播放结束」回调（播放器自身 `onAutoCompletion`、沉浸式 Fragment / 传统布局 Activity /
     * 悬浮窗 Service 的 `onAutoComplete`）一律委托本函数，避免各入口按局部状态各自决策：
     * ① 去重：同一次结束多入口同时到达，只放行一次（[EndedTokenDeduper]）；
     * ② 守卫：切换中 / 布局切换中 / 播放器无效 / 上次播放失败，一律不推进；
     * ③ 裁决：交给纯函数 [EpisodeAdvancePolicy] 出唯一目标；
     * ④ 分派：书源走 [upDurIndex]（章节/卷/线路映射）、订阅源集数走 [upRssEpisodeIndex]、
     *    文章模式走 [switchToArticle]，索引镜像与 UI 事件由既有执行器维护。
     *
     * @param player 触发结束的播放器实例
     * @param origin 入口标识（player/fragment/activity/service），仅用于日志归因
     * @return true=已发起推进；false=未推进（日志已记录 reason）
     */
    fun advanceEpisode(player: GSYBaseVideoPlayer, origin: String): Boolean {
        // IF-04：重播/重建后，上一轮的 AUTO_COMPLETE 事件仍可能再次派发（旧播放器实例 →
        // 令牌身份变化导致去重失效）。起播不足 1.5s 或当前在播时，一律视为陈旧事件忽略。
        val sinceSetup = android.os.SystemClock.elapsedRealtime() - lastPlaybackSetupAt
        if (isStaleCompletion(
                sinceSetupMs = sinceSetup,
                isPlaying = player.currentState == GSYVideoView.CURRENT_STATE_PLAYING
            )
        ) {
            VideoTrace.event(
                "advance_decision", "entry" to origin, "target" to "IGNORE",
                "reason" to "stale_completion", "sinceSetupMs" to sinceSetup
            )
            return false
        }
        val isBook = book != null
        val isArticleMode = !isBook && rssEpisodes.isNullOrEmpty() && !rssArticles.isNullOrEmpty()
        val currentIndex = when {
            isBook -> chapterInVolumeIndex
            isArticleMode -> rssArticleIndex
            else -> rssEpisodeIndex
        }
        val total = when {
            isBook -> episodes?.size ?: 0
            isArticleMode -> rssArticles?.size ?: 0
            else -> rssEpisodes?.size ?: 0
        }
        // 令牌只用播放器实例身份：同一次结束的多入口串行到达，索引/切换世代会被第一个入口改写
        val token = EndedTokenDeduper.playerToken(System.identityHashCode(player))
        if (!EndedTokenDeduper.allow(token)) {
            VideoTrace.event(
                "advance_decision", "entry" to origin, "target" to "STOP",
                "reason" to "duplicate", "token" to token
            )
            return false
        }
        // §7.1：倒计时等待期内的再次结束回调同样视为重复（去重窗口只有 1.2s，短于 3s 倒计时）
        val stdPlayer = player as? StandardGSYVideoPlayer
        val guardReason = advanceBlockReason(
            switching = switchingInProgress,
            layoutSwitching = layoutSwitchInProgress,
            playerValid = stdPlayer != null,
            playError = lastPlaybackErrorKind != null,
            countdownPending = advanceCountdownJob?.isActive == true
        )
        if (guardReason != null) {
            VideoTrace.event(
                "advance_decision", "entry" to origin, "target" to "STOP",
                "reason" to guardReason, "error" to lastPlaybackErrorKind?.name
            )
            return false
        }
        // §12.2 落地前：直链单片= SINGLE，其余按 SERIES 交给边界规则裁决（纯函数单测锁定）
        val snapshot = EpisodeAdvancePolicy.snapshotOf(
            isBook = isBook,
            isArticleMode = isArticleMode,
            currentIndex = currentIndex,
            total = total,
            singleUrl = singleUrl,
            volumesSize = volumes.size,
            durVolumeIndex = durVolumeIndex,
            autoAdvance = autoAdvanceEnabled
        )
        val target = EpisodeAdvancePolicy.decide(snapshot)
        if (target is AdvanceTarget.Stop &&
            (target.reason == EpisodeAdvancePolicy.REASON_LAST_EPISODE ||
                target.reason == EpisodeAdvancePolicy.REASON_LAST_ARTICLE)
        ) {
            // §12.9：末集/末篇不是硬停——SERIES 单向降级为 SINGLE，后续上滑按单片语义提示
            degradeModeToSingle()
        }
        VideoTrace.event(
            "advance_decision", "entry" to origin, "from" to currentIndex, "total" to total,
            "isBook" to isBook, "isArticle" to isArticleMode, "mode" to snapshot.mode.name,
            "target" to target::class.simpleName
        )
        val targetPlayer = stdPlayer ?: return false
        // §7.1：有 UI 宿主时先给 3 秒可取消提示，避免误连播；
        // 无宿主（悬浮窗 / 后台 Service）保持原来的立即续播，避免「播完黑屏 3 秒」。
        if (target is AdvanceTarget.NextEpisode || target is AdvanceTarget.NextArticle) {
            val plan = AdvanceCountdown.plan(advanceCountdownListeners.isNotEmpty(), advanceCountdownSec)
            if (plan is AdvanceCountdown.Plan.Delay) {
                scheduleAdvance(target, origin, targetPlayer, plan.seconds)
                return true
            }
        }
        return dispatchAdvance(target, origin, targetPlayer)
    }

    /**
     * 立即执行续播分派（书源章节 / 订阅源集数 / 文章）
     *
     * 从 [advanceEpisode] 抽出，供「倒计时到点」与「无倒计时宿主」两条路径共用。
     */
    /** 最近一次「完成度 → 下一集预热」的集标识（每集只触发一次） */
    @Volatile
    private var completionSignaledFor: String? = null

    /**
     * 完成度联动（R37 / AD-26）：本集预取完成后，把带宽转给下一集预热（仅 FAST+，每集一次）。
     *
     * 由 `Exo2MediaPlayer` 5s tick 在 `isEpisodeComplete` 为真时调用。
     */
    fun onEpisodePrefetchComplete(sessionId: Long) {
        val tier = VideoSegmentPrefetcher.lastTier() ?: return
        if (!tier.isFullEpisodeCapable) return
        val key = "${book?.bookUrl ?: source?.getKey()}#$chapterInVolumeIndex/$rssEpisodeIndex/$rssArticleIndex"
        if (key == completionSignaledFor) return
        completionSignaledFor = key
        val target = when {
            book != null -> AdvanceTarget.NextEpisode(chapterInVolumeIndex + 1)
            !rssEpisodes.isNullOrEmpty() -> AdvanceTarget.NextEpisode(rssEpisodeIndex + 1)
            !rssArticles.isNullOrEmpty() -> AdvanceTarget.NextArticle(rssArticleIndex + 1)
            else -> return
        }
        VideoTrace.event("prefetch_complete", "session" to sessionId, "tier" to tier.name)
        startNextEpisodeWarmup(target)
    }

    /**
     * 启动下一集增量预热（倒计时 / 完成度两条路径共用）。
     *
     * 预算取当前档位预算（不再落默认 1.5MB/s）；目标片数按 [AdvanceCountdown.warmupPlan]。
     */
    private fun startNextEpisodeWarmup(target: AdvanceTarget) {
        val bandwidth = maxOf(
            ExoPlayerHelper.bandwidthMeter.bitrateEstimate,
            ExoPlayerHelper.lastObservedThroughputBps,
        )
        val tier = VideoSegmentPrefetcher.lastTier() ?: SegmentPrefetchPolicy.tierOf(bandwidth)
        val plan = AdvanceCountdown.warmupPlan(tier, isShort = false, remainingSegments = Int.MAX_VALUE)
        if (plan.count <= 0) return
        val limit = if (bandwidth > 0L) {
            // IF-14（D）：高倍速时让位给即时播放，预算取档位比与倍速比的较小者
            val ratio = io.legado.app.help.exoplayer.SpeedBufferPolicy.effectiveBudgetRatio(
                tier.budgetRatio,
                ExoPlayerHelper.playbackSpeedSnapshot,
            )
            (bandwidth * ratio).toLong().coerceIn(
                SegmentPrefetchPolicy.MIN_BUDGET_BPS,
                tier.maxBudgetBps,
            )
        } else {
            SegmentPrefetchPolicy.MIN_BUDGET_BPS
        }
        val ctx = buildWarmupContext(target, plan.count, limit) ?: return
        NextEpisodeWarmup.start(ctx)
    }

    /**
     * 构造预热上下文（目标集/文章的解析器注入，避免 [NextEpisodeWarmup] 读全局状态）。
     */
    private fun buildWarmupContext(
        target: AdvanceTarget,
        count: Int,
        limitBytesPerSec: Long,
    ): NextEpisodeWarmup.Context? {
        if (target !is AdvanceTarget.NextEpisode && target !is AdvanceTarget.NextArticle) return null
        // 书源：下一章
        if (book != null) {
            val chapter = episodes?.getOrNull(chapterInVolumeIndex + 1) ?: return null
            if (chapter.url.isBlank()) return null
            val src = source ?: return null
            val b = book ?: return null
            val key = NextEpisodeResolver.key(chapter.url, src.getKey(), null)
            return NextEpisodeWarmup.Context(
                key = key,
                targetUrl = chapter.url,
                count = count,
                limitBytesPerSec = limitBytesPerSec,
                resolve = resolve@{
                    NextEpisodeResolver.get(key)?.let {
                        return@resolve NextEpisodeWarmup.Resolved(it.finalUrl, it.headers)
                    }
                    val result = SniffEngine.play(
                        SniffRequest(targetUrl = chapter.url, source = src, ruleData = b)
                    )
                    val candidate = result.selected ?: return@resolve null
                    val baseHeaders = kotlin.runCatching {
                        AnalyzeUrl(chapter.url, source = src, ruleData = b, chapter = chapter).headerMap
                    }.getOrNull() ?: emptyMap()
                    val headers = HeaderResolver.merge(candidate, baseHeaders, chapter.url, candidate.url)
                    NextEpisodeResolver.put(
                        key,
                        NextEpisodeResolver.PreResolved(
                            finalUrl = candidate.url,
                            headers = headers,
                            resolvedAt = android.os.SystemClock.uptimeMillis(),
                            engine = candidate.source,
                        )
                    )
                    NextEpisodeWarmup.Resolved(candidate.url, headers)
                },
            )
        }
        // 订阅源集数
        val episodesList = rssEpisodes
        if (!episodesList.isNullOrEmpty()) {
            val episode = episodesList.getOrNull(rssEpisodeIndex + 1) ?: return null
            if (episode.url.isBlank()) return null
            val src = source ?: return null
            val article = rssStar?.toRssArticle() ?: rssRecord?.toRssArticle()
                ?: rssArticles?.getOrNull(rssArticleIndex) ?: return null
            val key = NextEpisodeResolver.key(episode.url, src.getKey(), article.link)
            return NextEpisodeWarmup.Context(
                key = key,
                targetUrl = episode.url,
                count = count,
                limitBytesPerSec = limitBytesPerSec,
                resolve = resolve@{
                    NextEpisodeResolver.get(key)?.let {
                        return@resolve NextEpisodeWarmup.Resolved(it.finalUrl, it.headers)
                    }
                    val result = SniffEngine.play(
                        SniffRequest(targetUrl = episode.url, source = src, ruleData = article)
                    )
                    val candidate = result.selected ?: return@resolve null
                    val baseHeaders = kotlin.runCatching {
                        AnalyzeUrl(episode.url, source = src, ruleData = article).headerMap
                    }.getOrNull() ?: emptyMap()
                    val headers = HeaderResolver.merge(candidate, baseHeaders, article.link, candidate.url)
                    NextEpisodeResolver.put(
                        key,
                        NextEpisodeResolver.PreResolved(
                            finalUrl = candidate.url,
                            headers = headers,
                            resolvedAt = android.os.SystemClock.uptimeMillis(),
                            engine = candidate.source,
                        )
                    )
                    NextEpisodeWarmup.Resolved(candidate.url, headers)
                },
            )
        }
        // 文章模式：下一篇
        val articles = rssArticles
        if (!articles.isNullOrEmpty()) {
            val article = articles.getOrNull(rssArticleIndex + 1) ?: return null
            if (article.link.isBlank()) return null
            val src = source ?: return null
            val key = NextEpisodeResolver.key(article.link, src.getKey(), article.link)
            return NextEpisodeWarmup.Context(
                key = key,
                targetUrl = article.link,
                count = count,
                limitBytesPerSec = limitBytesPerSec,
                resolve = resolve@{
                    NextEpisodeResolver.get(key)?.let {
                        return@resolve NextEpisodeWarmup.Resolved(it.finalUrl, it.headers)
                    }
                    val result = SniffEngine.play(
                        SniffRequest(targetUrl = article.link, source = src, ruleData = article)
                    )
                    val candidate = result.selected ?: return@resolve null
                    val baseHeaders = kotlin.runCatching {
                        AnalyzeUrl(article.link, source = src, ruleData = article).headerMap
                    }.getOrNull() ?: emptyMap()
                    val headers = HeaderResolver.merge(candidate, baseHeaders, article.link, candidate.url)
                    NextEpisodeResolver.put(
                        key,
                        NextEpisodeResolver.PreResolved(
                            finalUrl = candidate.url,
                            headers = headers,
                            resolvedAt = android.os.SystemClock.uptimeMillis(),
                            engine = candidate.source,
                        )
                    )
                    NextEpisodeWarmup.Resolved(candidate.url, headers)
                },
            )
        }
        return null
    }

    /**
     * 立即执行续播分派（书源章节 / 订阅源集数 / 文章）
     *
     * 从 [advanceEpisode] 抽出，供「倒计时到点」与「无倒计时宿主」两条路径共用。
     */
    private fun dispatchAdvance(
        target: AdvanceTarget,
        origin: String,
        targetPlayer: StandardGSYVideoPlayer
    ): Boolean = when (target) {
        is AdvanceTarget.NextEpisode -> {
            val ok =
                if (book != null) upDurIndex(1, targetPlayer) else upRssEpisodeIndex(1, targetPlayer)
            VideoTrace.event(
                "advance_decision", "entry" to origin, "target" to "NEXT_EPISODE",
                "next" to target.nextIndex, "executed" to ok
            )
            ok
        }
        is AdvanceTarget.NextArticle -> {
            val ok = switchToArticle(target.nextIndex, targetPlayer)
            VideoTrace.event(
                "advance_decision", "entry" to origin, "target" to "NEXT_ARTICLE",
                "next" to target.nextIndex, "executed" to ok
            )
            ok
        }
        is AdvanceTarget.AskNextRoute -> {
            appCtx.toastOnUi("${EpisodeAdvancePolicy.REASON_ROUTE_END}")
            false
        }
        is AdvanceTarget.Stop -> {
            appCtx.toastOnUi(target.reason)
            false
        }
    }

    // ==================== §7.1 播完续播倒计时（可取消） ====================

    /** 倒计时提示宿主（Activity 注册；无宿主时保持立即续播） */
    interface AdvanceCountdownListener {
        /** 剩余秒数（每秒级刷新） */
        fun onAdvanceCountdown(secondsLeft: Int)

        /** 倒计时结束或取消：宿主应隐藏提示 */
        fun onAdvanceCountdownFinished()
    }

    private val advanceCountdownListeners =
        java.util.concurrent.CopyOnWriteArraySet<AdvanceCountdownListener>()

    /** 待执行的续播倒计时任务（跨线程读写：initSource 在 IO，调度在主线程） */
    @Volatile
    private var advanceCountdownJob: Job? = null

    /**
     * 世代号：新倒计时/取消时递增。
     * 旧协程被取消后仍会进入 finally，靠世代号避免把新任务引用清空。
     */
    private var advanceCountdownGeneration = 0

    fun addAdvanceCountdownListener(listener: AdvanceCountdownListener) {
        advanceCountdownListeners.add(listener)
    }

    fun removeAdvanceCountdownListener(listener: AdvanceCountdownListener) {
        advanceCountdownListeners.remove(listener)
    }

    /**
     * 取消待执行的续播（用户点「取消」/会话切换）
     *
     * @return true=确实取消了一个待执行倒计时
     */
    fun cancelPendingAdvance(reason: String): Boolean {
        val job = advanceCountdownJob ?: return false
        advanceCountdownGeneration++
        advanceCountdownJob = null
        job.cancel()
        // 调用方可能位于 IO（initSource）；宿主 UI 回调统一切回主线程
        launch { notifyAdvanceCountdownFinished() }
        VideoTrace.event("advance_countdown", "action" to "cancel", "reason" to reason)
        return true
    }

    private fun notifyAdvanceCountdown(secondsLeft: Int) {
        advanceCountdownListeners.forEach {
            runCatching { it.onAdvanceCountdown(secondsLeft) }
        }
    }

    private fun notifyAdvanceCountdownFinished() {
        advanceCountdownListeners.forEach {
            runCatching { it.onAdvanceCountdownFinished() }
        }
    }

    /**
     * 调度延迟续播：倒计时结束才执行 [dispatchAdvance]；被取消则什么也不做。
     */
    private fun scheduleAdvance(
        target: AdvanceTarget,
        origin: String,
        targetPlayer: StandardGSYVideoPlayer,
        seconds: Int
    ) {
        advanceCountdownJob?.cancel()
        val generation = ++advanceCountdownGeneration
        val totalMs = seconds * 1000L
        VideoTrace.event(
            "advance_countdown", "action" to "start", "seconds" to seconds, "entry" to origin
        )
        var fired = false
        val job = launch {
            val start = android.os.SystemClock.uptimeMillis()
            try {
                notifyAdvanceCountdown(seconds)
                // R36 / AD-24：倒计时一开始就并行预热下一集（独立 scope，取消续播不中断）
                startNextEpisodeWarmup(target)
                while (true) {
                    delay(AdvanceCountdown.TICK_MS)
                    val left = AdvanceCountdown.secondsLeft(
                        android.os.SystemClock.uptimeMillis() - start, totalMs
                    )
                    if (left <= 0) break
                    notifyAdvanceCountdown(left)
                }
                fired = true
                notifyAdvanceCountdownFinished()
                VideoTrace.event("advance_countdown", "action" to "fire", "entry" to origin)
                dispatchAdvance(target, origin, targetPlayer)
            } finally {
                // 取消路径也要隐藏提示；到点路径已在上面隐藏过
                if (!fired) notifyAdvanceCountdownFinished()
                if (generation == advanceCountdownGeneration) {
                    advanceCountdownJob = null
                }
            }
        }
        advanceCountdownJob = job
    }

    /**
     * R1 多集选择播放：解析 ruleContent 返回的内容为多集列表
     *
     * 支持三种模式（兼容性保证：现有单 URL 订阅源无需修改，自动走模式①）：
     * - 模式①单 URL：返回 null，交由现有逻辑处理（100% 向后兼容）
     * - 模式②多行 URL：每行合法 URL（http/https/绝对路径）才判定多集
     * - 模式③JSON 数组：[{"url":"...","title":"..."}]，url 必须，title 可选（缺省"第N集"）
     *
     * 详见 docs/specs/rss-video-player-enhancement/design.md 1.5 节"内容规则编写指南"
     */
    private fun parseRssEpisodes(content: String, baseUrl: String): List<RssEpisode>? {
        val trimmed = content.trim()
        // 模式③：JSON 数组（完整多集，支持 title 等可选字段）
        if (trimmed.startsWith("[")) {
            return try {
                val arr = JSONArray(trimmed)
                (0 until arr.length()).map { i ->
                    val obj = arr.getJSONObject(i)
                    RssEpisode(
                        title = obj.optString("title", "第${i + 1}集"),
                        url = NetworkUtils.getAbsoluteURL(baseUrl, obj.optString("url"))
                    )
                }.filter { it.url.isNotBlank() }
            } catch (e: Exception) {
                null
            }
        }
        // 模式②：多行 URL（简写多集，每行必须是合法 URL）
        val lines = trimmed.split("\n").map { it.trim() }.filter { it.isNotBlank() }
        if (lines.size > 1 && lines.all { isLikelyUrl(it) }) {
            return lines.mapIndexed { i, url ->
                RssEpisode(title = "第${i + 1}集", url = NetworkUtils.getAbsoluteURL(baseUrl, url))
            }
        }
        // 模式①：单 URL，交由现有逻辑处理
        return null
    }

    private fun isLikelyUrl(s: String): Boolean {
        return s.startsWith("http://") || s.startsWith("https://") || s.startsWith("/")
    }

    /**
     * P3-1 修复（检查点2扩展测试发现）：校验 ruleContent 返回的 content 是否是有效的视频 URL
     *
     * 根因：源 ruleContent 配置错误时，Rss.getContent 可能返回 HTML 页面内容（含 <script> 等标签）
     * 而非干净视频 URL。底层无校验直接当 URL 传给播放器，导致 ExoPlayer 请求失败(2004)。
     *
     * 校验规则：
     * - 长度 ≤ 2048 字符（正常视频 URL 极少超过 500 字符，6816 字节明显异常）
     * - 不含 HTML 标签字符（< > 换行，URL 不应含这些字符）
     * - 必须以 http:// 或 https:// 开头
     *
     * @return true=有效URL可播放，false=无效需降级R5嗅探
     */
    private fun isValidVideoContentUrl(url: String): Boolean {
        if (url.length > 2048) return false
        if (url.contains("<") || url.contains(">") || url.contains("\n")) return false
        return url.startsWith("http://") || url.startsWith("https://")
    }

    /**
     * R3 多线路支持：解析 ruleContent 返回的内容为多线路列表
     *
     * 支持三种格式（兼容性保证：现有单URL/扁平JSON/多行URL订阅源无需修改）：
     * - 格式①嵌套JSON：[{"name":"线路1","episodes":[{"title":"第1集","url":"..."}]}]
     *   name可选（缺省"线路N"），episodes必须，每个episode的url必须/title可选
     * - 格式②扁平JSON/多行URL：回退到 parseRssEpisodes，包装为单元素 List<RssRoute>
     * - 格式③单URL：返回null，交由现有逻辑处理
     *
     * 详见 docs/specs/video-player-style/design.md ruleContent JS 标准数据格式
     */
    fun parseRssRoutes(content: String, baseUrl: String): List<RssRoute>? {
        val trimmed = content.trim()
        // 格式①：嵌套 JSON 数组（含 episodes 字段判定为多线路格式）
        if (trimmed.startsWith("[")) {
            return try {
                val arr = JSONArray(trimmed)
                // 先检查是否是嵌套格式：第一个元素是否包含 episodes 字段
                if (arr.length() > 0) {
                    val firstObj = arr.getJSONObject(0)
                    if (firstObj.has("episodes")) {
                        // 嵌套 JSON 格式：解析为多线路
                        // 按需采集模式：其他线路episodes为空是正常的（切换时才采集），保留所有线路
                        val routes = (0 until arr.length()).map { i ->
                            val obj = arr.getJSONObject(i)
                            val epArr = obj.optJSONArray("episodes")
                            val episodes = if (epArr != null) {
                                (0 until epArr.length()).map { j ->
                                    val epObj = epArr.getJSONObject(j)
                                    RssEpisode(
                                        title = epObj.optString("title", "第${j + 1}集"),
                                        url = NetworkUtils.getAbsoluteURL(baseUrl, epObj.optString("url"))
                                    )
                                }.filter { it.url.isNotBlank() }
                            } else {
                                emptyList()
                            }
                            RssRoute(
                                name = obj.optString("name", "线路${i + 1}"),
                                episodes = episodes
                            )
                        }
                        // 仅当所有线路episodes都为空时返回null，否则保留所有线路（含空episodes的）
                        return if (routes.any { it.episodes.isNotEmpty() }) routes else null
                    }
                }
                // 扁平 JSON 数组（无 episodes 字段）：回退到 parseRssEpisodes，包装为单线路
                val episodes = parseRssEpisodes(content, baseUrl)
                if (episodes != null && episodes.isNotEmpty()) {
                    listOf(RssRoute(name = "线路1", episodes = episodes))
                } else {
                    null
                }
            } catch (e: Exception) {
                // JSON 解析失败，回退到 parseRssEpisodes
                val episodes = parseRssEpisodes(content, baseUrl)
                if (episodes != null && episodes.isNotEmpty()) {
                    listOf(RssRoute(name = "线路1", episodes = episodes))
                } else {
                    null
                }
            }
        }
        // 多行 URL 格式：回退到 parseRssEpisodes，包装为单线路
        val episodes = parseRssEpisodes(content, baseUrl)
        return if (episodes != null && episodes.isNotEmpty()) {
            listOf(RssRoute(name = "线路1", episodes = episodes))
        } else {
            null
        }
    }

    /**
     * R3 多线路支持：切换线路（**旧模式内存切换**，新/旧两条路都要保集号）
     *
     * IF-08 回归（2026-11-08 真机）：传统布局点线路 chip 时，`isNewRoutesMode()` 因
     * `volumes` 为空返回 false ⇒ 走到本函数；原实现硬编码 `rssEpisodeIndex = 0`
     * 把第 51 集换成线路 2 的第 01 集。现与 `switchBookRoute` 同口径：
     * 用 [routeTargetIndex] 保留集号、越界退末集、空列表安全。
     *
     * @return 目标集（由调用方执行播放），索引非法返回 null
     */
    fun switchRssRoute(index: Int): RssEpisode? {
        val routes = rssRoutes ?: return null
        if (index < 0 || index >= routes.size) return null
        val keepIndex = rssEpisodeIndex
        rssRouteIndex = index
        val route = routes[index]
        rssEpisodes = route.episodes
        val targetIndex = routeTargetIndex(keepIndex, route.episodes.size)
        rssEpisodeIndex = targetIndex
        postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
        return route.episodes.getOrNull(targetIndex)
    }

    /**
     * 判断当前源是否为多线路多集按需采集新模式（ruleRoutes/ruleEpisodes 非空即判定，不校验源 type）
     * UI 层据此决定调用 switchToRoute（异步按需采集）还是 switchRssRoute（内存切换）
     * video-booksource-multiroute：视频书源（目录含线路卷）同样视为多线路模式
     */
    fun isNewRoutesMode(): Boolean {
        val s = source as? RssSource
        if (s != null) {
            return !s.ruleRoutes.isNullOrBlank() && !s.ruleEpisodes.isNullOrBlank()
        }
        // 视频书源：目录含线路卷（isVolume）即为多线路模式
        val b = source as? BookSource ?: return false
        return b.isVideoSource(book?.type) && volumes.isNotEmpty()
    }

    /**
     * 多线路多集按需采集：切换线路时重新执行 ruleEpisodes 采集新线路集数列表
     * 仅用于 ruleRoutes/ruleEpisodes 非空的新模式（废弃老模式 switchRssRoute；不限源 type）
     *
     * @param routeIndex 线路索引（0-based）
     * @param player 播放器实例（与 playRssEpisode 一致用 GSYBaseVideoPlayer 父类）
     * @return true 切换成功，false 切换失败
     */
    fun switchToRoute(routeIndex: Int, player: GSYBaseVideoPlayer): Boolean {
        // video-booksource-multiroute：视频书源分支——目录卷章内存切片，无网络采集
        val bookSource = source as? BookSource
        if (bookSource.isVideoSource(book?.type)) {
            return switchBookRoute(routeIndex, player)
        }
        // source 是 BaseSource，需 cast 为 RssSource 才能访问 ruleEpisodes
        val rssSource = source as? RssSource ?: return false
        val ruleEpisodes = rssSource.ruleEpisodes?.takeIf { it.isNotBlank() } ?: return false
        val rssArticle = rssStar?.toRssArticle() ?: rssRecord?.toRssArticle()
            ?: rssArticles?.getOrNull(rssArticleIndex) ?: return false
        // 重置集数状态（IF-08：保留切换前集号，供新线路按同索引定位）
        val keepEpisodeIndex = rssEpisodeIndex
        rssRouteIndex = routeIndex
        rssEpisodeIndex = 0
        // 竞态守卫：记录切换序号，异步回调时校验是否过期
        val switchToken = ++switchToRouteToken
        Coroutine.async(loadScope, IO) {
            // 执行 ruleEpisodes 采集新线路集数列表
            val episodes = Rss.getEpisodesAwait(rssArticle, ruleEpisodes, routeIndex, rssSource)
            withContext(Main) {
                // 竞态守卫：若用户在采集期间又切换了线路，丢弃本次结果
                if (switchToken != switchToRouteToken) {
                    AppLog.put("switchToRoute 丢弃过期结果: token=$switchToken, current=$switchToRouteToken")
                    return@withContext
                }
                rssEpisodes = episodes
                // 更新 VideoFragment 集数列表 UI
                postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
                // IF-08：按原集号落到新线路（越界退到最后一集），不再一律回第 1 集
                val targetIndex = routeTargetIndex(keepEpisodeIndex, episodes?.size ?: 0)
                episodes?.getOrNull(targetIndex)?.let { playRssEpisode(player, it) }
            }
        }.onError {
            AppLog.put("切换线路采集集数失败: routeIndex=$routeIndex", it, true)
        }
        return true
    }

    /**
     * video-booksource-multiroute：视频书源切换线路（内存卷章切片，无网络采集）
     *
     * 切 durVolumeIndex → upEpisodes() 重新切片 → 同步映射集数到 rssEpisodes
     * （复用订阅源集数选择器 UI）→ **保留当前集号**播放（IF-08；集数不足退末集）。
     *
     * @param routeIndex 线路索引（0-based，对应 volumes 索引）
     * @param player 播放器实例
     * @return true 切换成功，false 切换失败（索引越界/无目录）
     */
    fun switchBookRoute(routeIndex: Int, player: GSYBaseVideoPlayer): Boolean {
        val toc = toc ?: return false
        if (volumes.getOrNull(routeIndex) == null) return false
        // 竞态守卫：与订阅源 switchToRoute 同一令牌池
        val switchToken = ++switchToRouteToken
        // IF-08：保留切换前的集号（旧实现直接归零 ⇒ 第 50 集换线路后秒变第 01 集）
        val keepIndex = chapterInVolumeIndex
        durVolumeIndex = routeIndex
        // 线路索引镜像同步（订阅源 switchToRoute 同款），详情抽屉线路 Tab 高亮依赖
        rssRouteIndex = routeIndex
        upEpisodes()
        // 卷章 → RssEpisode 映射，复用订阅源集数选择器 UI（数据源 rssEpisodes）
        val routeEpisodes = episodes.orEmpty().map { RssEpisode(title = it.title, url = it.url) }
        if (switchToken != switchToRouteToken) {
            AppLog.put("switchBookRoute 丢弃过期结果: token=$switchToken, current=$switchToRouteToken")
            return true
        }
        rssEpisodes = routeEpisodes
        postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1))
        // IF-08：按原集号落到新线路（越界退到最后一集），播放链用章节索引
        val targetIndex = routeTargetIndex(keepIndex, routeEpisodes.size)
        chapterInVolumeIndex = targetIndex
        routeEpisodes.getOrNull(targetIndex)?.let { playBookEpisode(player, targetIndex, it) }
        return true
    }

    /**
     * video-booksource-multiroute：视频书源选集播放（章节播放链）
     *
     * 与 startPlay 书源分支共用同一采集链（WebBook.getContent 正文=视频地址，
     * 直链直出 / 播放页 URL 三层嗅探兜底），startPlay 播当前进度章节，
     * 本方法按 episodeIndex 定位后播放（选集/切线路第一集共用）。
     *
     * @param player 播放器实例
     * @param episodeIndex 集数在当前线路（episodes）内的索引
     * @param episode 集数模型（title/url 与章节一致，来自 rssEpisodes 映射）
     */
    fun playBookEpisode(player: GSYBaseVideoPlayer, episodeIndex: Int, episode: RssEpisode) {
        markPlaybackSetup()
        val book = book ?: return
        val toc = toc ?: return
        VideoTrace.event(
            stage = "switch_req",
            "chain" to "book",
            "fromIndex" to chapterInVolumeIndex,
            "toIndex" to episodeIndex,
            "episode" to episode.title,
            "url" to VideoTrace.urlPath(episode.url),
            "thread" to Thread.currentThread().name
        )
        // 卷内索引 → 全目录索引（durVolume.index 为卷起始章索引，+1 跳过卷行本身）
        val durChapterIndex = if (volumes.isEmpty()) episodeIndex
        else (durVolume?.index ?: 0) + episodeIndex + 1
        val chapter = toc.getOrNull(durChapterIndex) ?: return
        this.chapter = chapter
        chapterInVolumeIndex = episodeIndex
        book.chapterInVolumeIndex = episodeIndex
        book.durChapterIndex = durChapterIndex
        durChapterPos = 0
        // video-booksource-align-rss AD-01：双索引镜像删除——此处唯一写点直接同步
        // rssEpisodeIndex（详情抽屉/集数选择器选中态权威源）
        rssEpisodeIndex = episodeIndex
        startPlayBookChapter(player, book, chapter)
    }

    /**
     * video-cache-and-multiep AD-06：视频书源且目标集**无本地缓存**时为真。
     *
     * 为真表示不得复用旧的解析地址（`resolvedChapterUrl`）与旧目录，必须重新采集。
     * 已缓存时由 [LocalMediaResolver.localUri] 直接播本地，本判定不参与。
     */
    private fun shouldForceRefreshBookVideo(book: Book, chapter: BookChapter): Boolean {
        val bs = source as? BookSource ?: return false
        return shouldForceRefreshVideo(
            isVideoSource = bs.isVideoSource(book.type),
            hasLocal = LocalMediaResolver.hasLocal(book, chapter),
        )
    }

    /**
     * 纯策略（单测锁定）：视频书源且该集无本地缓存 ⇒ 必须刷新，禁止复用旧地址。
     */
    internal fun shouldForceRefreshVideo(isVideoSource: Boolean, hasLocal: Boolean): Boolean {
        return isVideoSource && !hasLocal
    }

    /**
     * video-booksource-multiroute：书源章节播放采集链（video-booksource-align-rss task 2.2 委托）
     *
     * 瘦身为状态准备（历史键/标题/token）+ 委托 VideoPlaybackPipeline.playBookChapter：
     * L0 直链快速路径 / getContent → MPD 落盘 → 三层嗅探 → 头合并 → setUp 唯一实现见 Pipeline。
     */
    private fun startPlayBookChapter(player: GSYBaseVideoPlayer, book: Book, chapter: BookChapter) {
        // 2026-10-25 用户真机反馈：切集后采集/嗅探空窗只有黑屏（流量在跑）⇒ 先亮加载反馈。
        // 收起点：Pipeline.setUpAndPlay（setUp 完成）与 VIDEO_PLAY_ERROR 观察者（失败）。
        // 本期 AD-24：切集入口取消旧目标的预热（新集起播后由整集模式/triggerBookPreload 接管）
        NextEpisodeWarmup.cancelAll("book_switch")
        postEvent(EventBus.VIDEO_SWITCH_LOADING, true)
        // 4.8b（Z9）：嗅探前捕获原始 URL（书源正文链接可重嗅），作为播放历史键
        originalPlayUrl = chapter.url
        videoTitle = chapter.title
        // video-cache-and-multiep AD-11：本地缓存命中优先，直接播本地（零网络）
        // book-info-unified-cache AD-06：视频身份用复合判定（书源类型兜底 `book.type` 未写位）
        val sourceVideo = (source as? BookSource)?.isVideoSource(book.type) == true
        val localUri = LocalMediaResolver.localUri(book, chapter, sourceVideo)
        // 诊断「已缓存却在播在线」的三条候选根因（不经本函数 / 身份漏判 / 落盘主名不符）
        AppLog.put(
            "startPlayBookChapter: idx=${chapter.index}, isVideo=${book.isVideo}, " +
                "sourceVideo=$sourceVideo, " +
                "hasLocal=${LocalMediaResolver.hasLocal(book, chapter, sourceVideo)}, " +
                "localUri=${localUri != null}"
        )
        if (localUri != null) {
            AppLog.put("startPlayBookChapter: 本地缓存命中, 直接播放")
            val token = switchTokenCounter.incrementAndGet()
            currentSwitchToken = token
            hasPlayedSuccessfully = false
            videoUrl = localUri
            resolvedChapterUrl = chapter.url
            VideoPlaybackPipeline.replayBookChapter(
                VideoPlaybackPipeline.PipelineContext(
                    scope = loadScope,
                    player = player,
                    source = source,
                    token = token,
                    title = chapter.title,
                    refererFallback = chapter.url,
                    ruleData = book,
                    book = book,
                    chapter = chapter,
                    onStarted = { armPreloadDwell { triggerBookPreload() } }
                )
            )
            return
        }
        // video-cache-and-multiep AD-06：视频书源且该集未缓存 ⇒ 禁止复用旧解析地址，
        // 必须重新拉目录/正文并重新嗅探（站点策略变化后旧地址可能已失效）
        val forceRefresh = shouldForceRefreshBookVideo(book, chapter)
        if (forceRefresh) {
            AppLog.put("startPlayBookChapter: FORCE_REFRESH_VIDEO, 丢弃旧解析地址")
            videoUrl = null
            resolvedChapterUrl = null
        }
        // video-regression-fix-0906 AD-03：短路重采集——布局切换等场景当前章节已解析出视频地址
        // 时复用直起播，免 getContent/三层嗅探死窗（对齐订阅源切布局丝滑体验）
        val cachedUrl = videoUrl
        if (!forceRefresh && !cachedUrl.isNullOrBlank() && resolvedChapterUrl == chapter.url) {
            AppLog.put("startPlayBookChapter: 短路重采集, 复用已解析地址, urlEnd=${cachedUrl.takeLast(24)}")
            val token = switchTokenCounter.incrementAndGet()
            currentSwitchToken = token
            // 新起播尝试：重置成功标志供看门狗判定（对齐 initSource"新源视为首次播放"语义）
            hasPlayedSuccessfully = false
            VideoPlaybackPipeline.replayBookChapter(
                VideoPlaybackPipeline.PipelineContext(
                    scope = loadScope,
                    player = player,
                    source = source,
                    token = token,
                    title = chapter.title,
                    refererFallback = chapter.url,
                    ruleData = book,
                    book = book,
                    chapter = chapter,
                    onStarted = { armPreloadDwell { triggerBookPreload() } }
                )
            )
            // AD-03 兜底：12s 内未起播（地址失效等）→ 清解析缓存自动回退全量采集链一次
            Coroutine.async(loadScope, IO) {
                delay(12000)
                if (currentSwitchToken == token && !hasPlayedSuccessfully
                    && resolvedChapterUrl == chapter.url
                ) {
                    AppLog.put("startPlayBookChapter: 短路复用超时未起播, 自动回退全量采集链")
                    resolvedChapterUrl = null
                    videoUrl = null
                    withContext(Main) {
                        startPlayBookChapter(player, book, chapter)
                    }
                }
            }
            return
        }
        val token = switchTokenCounter.incrementAndGet()
        currentSwitchToken = token
        VideoPlaybackPipeline.playBookChapter(
            VideoPlaybackPipeline.PipelineContext(
                scope = loadScope,
                player = player,
                source = source,
                token = token,
                title = chapter.title,
                refererFallback = chapter.url,
                ruleData = book,
                book = book,
                chapter = chapter,
                // T1-45：全量采集链同样要过实播门控（此前只有短路复用路径过门控，此处漏接）
                onStarted = { armPreloadDwell { triggerBookPreload() } }
            )
        )
    }

    /**
     * 上下滑动切换文章（video-article-swipe-switch spec）
     *
     * 切换到 rssArticles 中指定索引的文章，更新 rssStar/rssRecord 匹配新文章，
     * 重置集数/线路状态，复用 startPlay 加载该文章的视频信息。
     * 数据库查询在 IO 线程执行（Room 禁止主线程查询），startPlay 回到主线程执行。
     *
     * @param index 文章在 rssArticles 中的索引
     * @param player 播放器实例
     * @return true 切换成功，false 切换失败（无文章列表或索引越界）
     */
    fun switchToArticle(index: Int, player: StandardGSYVideoPlayer): Boolean {
        val articles = rssArticles ?: return false
        val article = articles.getOrNull(index) ?: return false
        rssArticleIndex = index
        // 手动切换必须取消上一集的自动续播倒计时：否则倒计时到点会「再跳一集」或切走新文章
        cancelPendingAdvance("switch_article")
        // 重置集数/线路状态
        rssEpisodes = null
        rssRoutes = null
        rssEpisodeIndex = 0
        rssRouteIndex = 0
        videoTitle = article.title
        AppLog.put("VideoRoutesDiag switchToArticle idx=$index: 清空 rssRoutes/rssEpisodes, 异步 startPlay 将重建")
        // FR-4: 取消前一个 switchToArticle 异步任务，防止快速切换竞争
        // FR-6: isSwitchingArticle 状态保护，异步加载期间为 true
        switchArticleJob?.cancel()
        isSwitchingArticle = true
        // 2.7/R-P1-5：递增切换令牌，本次异步回调持 token 校验
        val token = switchTokenCounter.incrementAndGet()
        currentSwitchToken = token
        SniffEngine.invalidate() // Phase 3: 页面切换清引擎去重缓存
        AppLog.put("switchToArticle: debounce, cancel previous async task, index=$index, token=$token")
        // 异步查询 rssStar/rssRecord（Room 禁止主线程查询）+ 加载视频信息
        switchArticleJob = Coroutine.async(loadScope, IO) {
            // B2 修复：同步更新 source 以匹配 article.origin
            // 铁证：switchToArticle 加载 rssArticles[index]，但 source 仍是 initSource 中加载的（用户选的源），
            //   若 source 与 rssArticle 不匹配（不同源页面结构不同），ruleContent 解析失败 → 播放失败
            val currentRssSource = source as? RssSource
            if (currentRssSource == null || currentRssSource.sourceUrl != article.origin) {
                val newSource = appDb.rssSourceDao.getByKey(article.origin)
                if (newSource == null) {
                    // null 处理：source 不存在时输出 ERROR 日志并停止播放（避免 startPlay 用 null source 崩溃）
                    AppLog.put(
                        "switchToArticle: source not found, origin=${article.origin.take(2)}***"
                    )
                    isSwitchingArticle = false
                    return@async
                }
                source = newSource
                AppLog.put("switchToArticle: source 更新为 ${article.origin.take(2)}***")
            }
            // 更新 rssStar/rssRecord 以匹配新文章（startPlay 依赖这些字段获取 rssArticle）
            rssStar = appDb.rssStarDao.get(article.origin, article.link)
            if (rssStar == null) {
                rssRecord = appDb.rssReadRecordDao.getRecord(article.link, article.origin)
            }
            // video-live-favorite-fix AD-04：与 initSource 同款记录链兜底——上滑切换到的下一篇
            // 直播此前从未被点击读取，库中无记录 ⇒ 不兜底则 rssRecord 被置空、收藏再次失效、历史续播丢失。
            ensureReadRecord()
            withContext(Main) {
                // 2.7/R-P1-5：token 过期（期间用户已再次切换）→ 丢弃迟到回调，不执行 startPlay
                if (switchTokenCounter.get() != token) {
                    AppLog.put("switchToArticle: token expired ($token < ${switchTokenCounter.get()}), drop late callback")
                    isSwitchingArticle = false
                    return@withContext
                }
                // FR-6: 清除 isSwitchingArticle 标志（startPlay 调用前）
                isSwitchingArticle = false
                // 重新加载该文章的视频信息（复用 startPlay 的 RssSource 分支）
                startPlay(player)
            }
        }.onError {
            AppLog.put("切换文章加载视频信息失败", it, true)
        }
        return true
    }

    /**
     * 阶段8 F9：分页加载下一页文章
     *
     * 当 ViewPager2 滑到最后一个文章时触发，异步请求下一页文章列表，
     * 追加到 rssArticles 并通过 EventBus.ARTICLES_LOADED 通知 adapter 刷新。
     *
     * 复用 Rss.getArticles 逻辑，分页上下文（sortName/sortUrl/nextPageUrl/page）保存在 VideoPlay 单例中。
     *
     * @return true 触发加载（已发起异步请求或正在加载），false 无需加载（无更多/无分页上下文）
     */
    fun loadMoreArticles(): Boolean {
        // 防重复加载
        if (isLoadingMoreArticles) {
            return false
        }
        // 无更多文章
        if (!rssArticlesHasMore) {
            return false
        }
        // 分页上下文缺失
        val rssSource = source as? RssSource ?: return false
        val sortName = rssSortName ?: return false
        val pageUrl = rssNextPageUrl ?: rssSortUrl
        if (pageUrl.isNullOrBlank()) {
            return false
        }

        // 页码只在成功后推进：原实现先 ++ 再在 onError 回退，但协程被取消时 onError 不执行
        //（Coroutine 框架跳过取消回调）⇒ 页码永久 +1 且加载标记卡死，后续分页被永久跳过。
        val nextPage = rssArticlePage + 1
        isLoadingMoreArticles = true

        Rss.getArticles(loadScope, sortName, pageUrl, rssSource, nextPage, null)
            .onSuccess(IO) { pair ->
                isLoadingMoreArticles = false
                rssArticlePage = nextPage
                val articles = pair.first
                val newNextPageUrl = pair.second
                if (articles.isEmpty()) {
                    rssArticlesHasMore = false
                    return@onSuccess
                }
                // 追加到内存列表
                val currentList = rssArticles?.toMutableList() ?: mutableListOf()
                currentList.addAll(articles)
                rssArticles = currentList
                // 更新下一页URL和是否有更多
                rssNextPageUrl = newNextPageUrl
                // 解析器仅在存在分页能力时返回nextUrl（含隐式PAGE模式：未填下一页规则但URL含{{page}}）
                rssArticlesHasMore = !newNextPageUrl.isNullOrEmpty()
                // 通知 adapter 刷新（传递新增文章数量）
                postEvent(EventBus.ARTICLES_LOADED, articles.size)
            }.onError {
                isLoadingMoreArticles = false
                AppLog.put("分页加载文章失败", it, true)
            }
        return true
    }

    /**
     * 阶段8 F10：预缓冲下一个文章的页面 HTML
     *
     * 当当前视频播放进度超过 80% 时触发，后台预加载下一个文章的页面 HTML，
     * 存入 preloadedHtmls 缓存。startPlay 的 R5 分支会优先使用缓存 HTML 跳过网络请求。
     *
     * 设计决策（ADR-8）：只预加载页面 HTML（轻量级），不预缓冲完整视频流。
     * 原因：预缓冲完整视频流需要创建额外播放器实例，管理复杂度高；
     * 而预加载 HTML 可跳过最大的延迟部分（网络请求），VideoUrlExtractor.extract 仍需执行但耗时极低。
     *
     * @param currentIndex 当前播放的文章索引
     */
    fun preloadNextArticleHtml(currentIndex: Int) {
        val articles = rssArticles ?: return
        val nextIndex = currentIndex + 1
        val nextArticle = articles.getOrNull(nextIndex) ?: return
        val link = nextArticle.link

        // 已预加载过则跳过
        if (preloadedArticles.contains(link) || preloadedHtmls.containsKey(link)) {
            return
        }
        val rssSource = source as? RssSource ?: return
        // ruleContent 不为空 或 ruleRoutes/ruleEpisodes非空（多线路多集新模式）时走 Rss.getContent 而非 R5 抓取，无需预加载 HTML
        if (!rssSource.ruleContent.isNullOrBlank()) return
        if (!rssSource.ruleRoutes.isNullOrBlank() && !rssSource.ruleEpisodes.isNullOrBlank()) return

        preloadedArticles.add(link)

        Coroutine.async(loadScope, IO) {
            val pageAnalyzeUrl = AnalyzeUrl(link, source = source, ruleData = nextArticle)
            val res = pageAnalyzeUrl.getStrResponseAwait()
            val html = res.body ?: ""
            if (html.isNotEmpty()) {
                preloadedHtmls[link] = html
            }
        }.onError {
            AppLog.put("预缓冲下一文章HTML失败: ${nextArticle.title}", it)
        }
    }

    /**
     * 阶段8：清理预缓冲缓存
     *
     * 退出播放器时调用，释放内存。
     *
     * §14.5：同时释放下一集预解析缓存与预填记录（会话结束/换源后无残留 prepared），
     * 并通过 `stage=preload_release` 日志（含释放条目数）提供可验证证据。
     */
    fun clearPreloadCache(reason: String = "unspecified") {
        // 先取消在途预取任务：否则任务在 clear 之后完成会重新写回，造成「已释放仍有残留」
        preloadJob?.cancel()
        bookPreloadJob?.cancel()
        val resolved = NextEpisodeResolver.size()
        val articles = preloadedArticles.size
        preloadedHtmls.clear()
        preloadedArticles.clear()
        // T2.2/T2.3: 退出播放器时同步清理预加载器缓存，释放内存
        FirstFramePreloader.clearCache()
        VideoPreloader.clearCache()
        // 4.8a：清理新预填器记录（video-sniff-403-and-rss-classic-fix）
        VideoPrefiller.clearCache()
        // §14.5：下一集预解析结果同样失效，禁止跨会话命中
        NextEpisodeResolver.clear()
        VideoTrace.event(
            "preload_release",
            "reason" to reason,
            "resolved" to resolved,
            "articles" to articles
        )
    }

    /**
     * R1 多集选择播放：播放指定集
     *
     * 采集链已委托 VideoPlaybackPipeline.playEpisode（AnalyzeUrl/setUp/startPlayLogic 由 Pipeline 统一实现）
     */
    fun playRssEpisode(player: GSYBaseVideoPlayer, episode: RssEpisode) {
        // 本期 AD-24：切集入口取消旧目标的预热（新集起播后由整集模式/triggerPreload 接管）
        NextEpisodeWarmup.cancelAll("rss_switch")
        markPlaybackSetup()
        VideoTrace.event(
            stage = "switch_req",
            "chain" to "rss",
            "fromIndex" to rssEpisodeIndex,
            "episode" to episode.title,
            "url" to VideoTrace.urlPath(episode.url),
            "thread" to Thread.currentThread().name
        )
        // 切集加载反馈（与书源链同口径）：订阅源视频/普通订阅源集数均覆盖到 setUp 完成
        postEvent(EventBus.VIDEO_SWITCH_LOADING, true)
        // video-booksource-multiroute：视频书源分派——episode 来自卷章映射，按索引走章节播放链
        val bookSource = source as? BookSource
        if (bookSource.isVideoSource(book?.type)) {
            val idx = rssEpisodes?.indexOfFirst { it.url == episode.url && it.title == episode.title } ?: -1
            if (idx >= 0) {
                rssEpisodeIndex = idx
                playBookEpisode(player, idx, episode)
            }
            return
        }
        val rssArticle = rssStar?.toRssArticle() ?: rssRecord?.toRssArticle() ?: rssArticles?.getOrNull(rssArticleIndex)
        if (rssArticle == null) {
            // BUG4 fix: 正常滑动退出时rssArticle变null属正常流程，toast干扰用户体验
            // 改为静默日志，保留问题可追溯性
            AppLog.putWarn("VideoPlay: rssArticle is null in playRssEpisode, rssArticleIndex=$rssArticleIndex")
            return
        }
        // 4.8b（Z9）：嗅探前捕获原始 URL（episode.url 可重嗅，嗅探后地址源侧 token 轮换会失配）
        originalPlayUrl = episode.url
        videoUrl = episode.url
        videoTitle = episode.title
        // FR-4: 取消前一个 playRssEpisode 异步任务，防止快速切集竞争
        playEpisodeJob?.cancel()
        // 2.7/R-P1-5：递增切换令牌
        val token = switchTokenCounter.incrementAndGet()
        currentSwitchToken = token
        AppLog.put("playRssEpisode: debounce, cancel previous async task, episode=${episode.title}, token=$token")
        // video-booksource-align-rss task 2.3：采集链委托 VideoPlaybackPipeline.playEpisode
        // （三层嗅探/头合并/setUp/VIDEO_SUB_TITLE 唯一实现），preload hook 经 onStarted 保留
        playEpisodeJob = VideoPlaybackPipeline.playEpisode(
            VideoPlaybackPipeline.PipelineContext(
                scope = loadScope,
                player = player,
                source = source,
                token = token,
                title = episode.title,
                displayTitle = rssArticle.title,
                refererFallback = rssArticle.link,
                ruleData = rssArticle,
                article = rssArticle,
                episode = episode,
                onStarted = { armPreloadDwell { triggerPreload() } }
            )
        )
    }

    /**
     * AD-12 预加载重设计（video-sniff-403-and-rss-classic-fix 4.8a / R-P3-7/R-P3-8）：
     * 预加载语义重写为"预嗅探下一集 + finalUrl 键预填首分片"。
     *
     * - 旧预加载器（FirstFramePreloader/VideoPreloader）存在 NPE 未修，长期注释禁用（Z1），
     *   且用嗅探前原始页 URL 写 SimpleCache 与播放键（重定向 finalUrl）不一致（Z4）——按设计
     *   "禁止带病复活"，禁用调用代码块一并清理，预填职责移交 VideoPrefiller（键对齐播放键，根治 Z4）
     * - 新语义：下一集存在时异步调 SniffEngine.play(SniffRequest{下一集链接, source, ruleData, PLAY})，
     *   复用引擎去重缓存与并发去重；命中候选后以 finalUrl（嗅探最终 URL）为键预填首分片入 SimpleCache，
     *   头组装走 HeaderResolver.merge（嗅探上下文 > 源配置 > Referer 页面链接兜底 > CookieManager 域内兜底）
     * - 触发缓解：仅 WiFi/以太网触发（移动网络省流量，design AD-12）；前台缓解由触发点天然保证
     *   （本函数仅从 playRssEpisode 播放启动链路调用）；失败静默 AppLog，不影响播放
     * - 书源/单 URL 等拿不到下一集上下文的场景安全跳过
     *
     * 简化说明：项目无全局前台生命周期 tracker，前台缓解依赖触发点语义（播放中即前台）
     * 已知上限：SniffEngine 去重缓存为"进行中去重"非结果缓存，上滑后 playRssEpisode 仍会正式嗅探一次，
     * 预载收益体现为 finalUrl 键缓存命中 + CDN/DNS 预热 | 升级路径：Phase 4 引擎结果缓存化
     */
    private var preloadJob: Coroutine<*>? = null

    /** 预载实播门控任务（AD-48 / T1-45 / V-11） */
    private var preloadDwellJob: kotlinx.coroutines.Job? = null

    /**
     * 起播后不立即预载，先等「实播累计 15s」（按播放位置增量，暂停/缓冲不计）。
     *
     * 根因（T1-45）：Pipeline 在 setUp 后即回调 onStarted，点开即退也会预嗅探下一集、抢主播放带宽。
     */
    private fun armPreloadDwell(onGo: () -> Unit) {
        preloadDwellJob?.cancel()
        preloadDwellJob = io.legado.app.help.video.PlaybackDwellGate.arm(
            scope = loadScope,
            token = { currentSwitchToken },
            positionMs = { videoManager.currentPosition.toLong() },
            onGo = onGo,
        )
    }

    private fun triggerPreload() {
        // 复用 AD-01 预加载总开关（关闭时不预嗅探/预填）
        if (!playerFirstFramePreload) return
        val episodes = rssEpisodes ?: return
        val nextEpisode = episodes.getOrNull(rssEpisodeIndex + 1) ?: return
        if (nextEpisode.url.isBlank()) return
        // 默认仅 WiFi/以太网触发（省流量）；用户显式开启「移动网络也预解析」后放开
        if (!isUnmeteredNetworkForPreload() && !prefetchOnMobile) return
        val rssArticle = rssStar?.toRssArticle() ?: rssRecord?.toRssArticle()
            ?: rssArticles?.getOrNull(rssArticleIndex) ?: return
        val rssSource = source ?: return
        AppLog.put(
            "triggerPreload: pre-sniff next episode, index=${rssEpisodeIndex + 1}/${episodes.size}, " +
                "urlPath=${ExoPlayerHelper.sanitizeUrl(nextEpisode.url)}"
        )
        preloadJob?.cancel()
        preloadJob = Coroutine.async(loadScope, IO) {
            // 预嗅探下一集（复用引擎去重缓存与 r5InProgress 并发去重）
            val result = SniffEngine.play(
                SniffRequest(
                    targetUrl = nextEpisode.url,
                    source = rssSource,
                    ruleData = rssArticle
                )
            )
            val candidate = result.selected
            if (candidate == null) {
                AppLog.put("triggerPreload: pre-sniff no candidate, skip prefill")
                return@async
            }
            // finalUrl 键预填首分片（SimpleCache 键与播放写入键一致，根治 Z4）
            val finalUrl = candidate.url
            val baseHeaders = kotlin.runCatching {
                AnalyzeUrl(nextEpisode.url, source = rssSource, ruleData = rssArticle).headerMap
            }.getOrNull() ?: emptyMap()
            val headers = HeaderResolver.merge(
                candidate = candidate,
                baseHeaders = baseHeaders,
                refererFallback = rssArticle.link,
                targetUrl = finalUrl
            )
            // §6.3：结果入缓存，切到该集时管线直接 setUp（跳过三层嗅探）
            val cacheKey = NextEpisodeResolver.key(nextEpisode.url, rssSource.getKey(), rssArticle.link)
            NextEpisodeResolver.put(
                cacheKey,
                NextEpisodeResolver.PreResolved(
                    finalUrl = finalUrl,
                    headers = headers,
                    resolvedAt = android.os.SystemClock.uptimeMillis(),
                    engine = candidate.source
                )
            )
            VideoPrefiller.prefill(finalUrl, headers)
            // §14.5：预 prepared 成功证据（resolved=1 可由后续 preload_release 对账）
            VideoTrace.event(
                "preload_ready",
                "chain" to "rss",
                "engine" to candidate.source,
                "key" to cacheKey
            )
        }.onError {
            // 失败静默（预加载不干扰播放主链路）
            AppLog.put("triggerPreload: pre-sniff/prefill failed silently", it)
        }
    }

    /**
     * 4.8a：预嗅探触发网络门禁（WiFi/以太网视为不限量网络）
     * 检测异常/不可用时返回 false 跳过预载（省流量优先）
     */
    private fun isUnmeteredNetworkForPreload(): Boolean = kotlin.runCatching {
        val nc = connectivityManager.activeNetwork
            ?.let { connectivityManager.getNetworkCapabilities(it) }
        nc?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true ||
            nc?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true
    }.getOrDefault(false)

    /**
     * §6.3：书源同线路下一章预解析
     *
     * 与订阅源 `triggerPreload` 同口径：只在该集起播后触发、仅不限量网络（或用户显式允许移动网络）、
     * 失败静默。结果写入 [NextEpisodeResolver]，下一次切集由管线直接 setUp（跳过 getContent + 三层嗅探）。
     */
    private var bookPreloadJob: Coroutine<*>? = null

    private fun triggerBookPreload() {
        if (!playerFirstFramePreload) return
        val episodes = episodes ?: return
        val next = episodes.getOrNull(chapterInVolumeIndex + 1) ?: return
        if (next.url.isBlank()) return
        if (!isUnmeteredNetworkForPreload() && !prefetchOnMobile) return
        val bookSource = source as? BookSource ?: return
        val book = book ?: return
        bookPreloadJob?.cancel()
        bookPreloadJob = Coroutine.async(loadScope, IO) {
            val result = SniffEngine.play(
                SniffRequest(targetUrl = next.url, source = bookSource, ruleData = book)
            )
            val candidate = result.selected
            if (candidate == null) {
                AppLog.put("triggerBookPreload: no candidate, skip")
                return@async
            }
            val baseHeaders = kotlin.runCatching {
                AnalyzeUrl(next.url, source = bookSource, ruleData = book, chapter = next).headerMap
            }.getOrNull() ?: emptyMap()
            val headers = HeaderResolver.merge(
                candidate = candidate,
                baseHeaders = baseHeaders,
                refererFallback = next.url,
                targetUrl = candidate.url
            )
            val cacheKey = NextEpisodeResolver.key(next.url, bookSource.getKey(), null)
            NextEpisodeResolver.put(
                cacheKey,
                NextEpisodeResolver.PreResolved(
                    finalUrl = candidate.url,
                    headers = headers,
                    resolvedAt = android.os.SystemClock.uptimeMillis(),
                    engine = candidate.source
                )
            )
            // §14.5：书源链补齐首分片预填（此前仅订阅源链预填），切集可直接命中 SimpleCache
            VideoPrefiller.prefill(candidate.url, headers)
            VideoTrace.event(
                "preload_ready",
                "chain" to "book",
                "engine" to candidate.source,
                "key" to cacheKey
            )
        }.onError {
            AppLog.put("triggerBookPreload: failed silently", it)
        }
    }

    /**
     * §12.3：垂直手势统一分派（上滑 offset=+1 / 下滑 offset=-1）
     *
     * - FEED：优先切换列表/文章中的下一个作品（与既有真机语义一致）；
     *   列表到边界时按 AD-04 降级为本作品集内切换，避免"滑了没反应"；
     * - SERIES：只切本剧下一集（详情/下载/历史等单部入口，不跨作品）；
     * - SINGLE：末集降级后的单片语义，提示已播完；若仍有列表上下文允许继续上滑下一部（§12.9）。
     *
     * @return true=已发起切换
     */
    fun dispatchVerticalSwitch(offset: Int, player: GSYBaseVideoPlayer): Boolean {
        VideoTrace.event(
            "vertical_switch",
            "mode" to playbackModeState.mode.name,
            "offset" to offset,
            "isBook" to (book != null)
        )
        return when (playbackModeState.mode) {
            PlaybackMode.FEED ->
                switchToNeighborWork(offset, player) || switchEpisodeWithinSeries(offset, player)
            PlaybackMode.SERIES -> switchEpisodeWithinSeries(offset, player)
            PlaybackMode.SINGLE -> {
                if (switchToNeighborWork(offset, player)) {
                    true
                } else {
                    appCtx.toastOnUi(if (offset > 0) "已播完最后一集" else "已到开头")
                    false
                }
            }
        }
    }

    /** 列表/文章维度的相邻作品切换（FEED 语义） */
    private fun switchToNeighborWork(offset: Int, player: GSYBaseVideoPlayer): Boolean {
        if (book != null) {
            val bookUrl = book?.bookUrl ?: return false
            if (VideoPlaylistHolder.neighborOf(bookUrl, offset) == null) return false
            return switchToBookFromList(offset, player)
        }
        val articles = rssArticles ?: return false
        val target = rssArticleIndex + offset
        if (target !in articles.indices) return false
        val stdPlayer = player as? StandardGSYVideoPlayer ?: return false
        return switchToArticle(target, stdPlayer)
    }

    /** 本作品集内切换（SERIES 语义） */
    private fun switchEpisodeWithinSeries(offset: Int, player: GSYBaseVideoPlayer): Boolean {
        if (book != null) {
            val stdPlayer = player as? StandardGSYVideoPlayer ?: return false
            return upDurIndex(offset, stdPlayer)
        }
        return upRssEpisodeIndex(offset, player)
    }

    /**
     * R1 多集选择播放：切换集数（上一集/下一集）
     *
     * 参考 upDurIndex 模式：检查边界→更新索引→播放→通知 UI
     */
    fun upRssEpisodeIndex(offset: Int, player: GSYBaseVideoPlayer): Boolean {
        val episodes = rssEpisodes ?: return false
        val index = rssEpisodeIndex + offset
        if (index < 0) {
            appCtx.toastOnUi("已到开头")
            return false
        }
        if (index >= episodes.size) {
            appCtx.toastOnUi("已播放完")
            return false
        }
        rssEpisodeIndex = index
        playRssEpisode(player, episodes[index])
        postEvent(EventBus.UP_VIDEO_INFO, arrayListOf(1)) //更新选集视图
        return true
    }

    fun saveRead(durPos: Int? = null) {
        // AD-06：切换窗口进度短路——initSource 重建期间旧片 currentPosition 不得写入新 book 落库
        if (switchingInProgress) {
            AppLog.put("saveRead: switchingInProgress, skip progress save")
            return
        }
        val book = book
        val rssStar = rssStar
        val rssRecord = rssRecord
        val durPos = durPos ?: videoManager.currentPosition.toInt()
        durChapterPos = durPos
        // AD-04: 同时保存到 PlayHistoryStore（跨会话进度恢复）
        // 4.8b（Z9）：键改用 historyKeyUrl（嗅探前原始 URL，源侧 token 轮换后仍可重嗅）；
        // rssSourceId 填充真实订阅源 ID（原恒空串，同文章多线路来源不可区分）
        historyKeyUrl?.let { url ->
            val articleUrl = rssArticles?.getOrNull(rssArticleIndex)?.link ?: ""
            PlayHistoryStore.save(
                articleUrl = articleUrl,
                videoUrl = url,
                position = durPos.toLong(),
                duration = videoManager.duration,
                rssSourceId = (source as? RssSource)?.sourceUrl ?: ""
            )
        }
        if (book == null && rssStar == null && rssRecord == null) {
            videoUrl?.let { videoUrl ->
                // IF-05：播完（距片尾 <2s）不落库片尾位置，避免下次进入立刻 ENDED
                val savedPos = resumePositionForSave(durPos, videoManager.duration)
                CacheManager.put(VIDEO_POS_NAME + videoUrl, savedPos, VIDEO_POS_SAVE_TIME)
            }
            return
        }
        val durVolumeIndex = durVolumeIndex
        val chapterInVolumeIndex = chapterInVolumeIndex
        val source = source
        val volumes = volumes.toList()
        val durVolume = durVolume
        val toc = toc
        Coroutine.async(executeContext = IO) {
            book?.let { book ->
                book.lastCheckCount = 0
                val durTime = System.currentTimeMillis()
                book.durChapterTime = durTime
                book.durVolumeIndex = durVolumeIndex
                book.chapterInVolumeIndex = chapterInVolumeIndex
                val durChapterIndex = if (volumes.isEmpty()) chapterInVolumeIndex else
                    (durVolume?.index ?: 0) + chapterInVolumeIndex + 1
                book.durChapterIndex = durChapterIndex
                book.durChapterPos = durPos
                val chapter = toc?.getOrNull(durChapterIndex)
                videoTitle = chapter?.title
                book.durChapterTitle = chapter?.title
                SourceCallBack.callBackBook(SourceCallBack.SAVE_READ, source as BookSource?, book, chapter, durTime.toString())
                book.update()
            }
            rssStar?.let {
                it.durPos = durPos
                videoTitle = it.title
                appDb.rssStarDao.update(it)
            }
            rssRecord?.let {
                it.durPos = durPos
                videoTitle = it.title
                appDb.rssReadRecordDao.update(it)
            }
            postEvent(EventBus.VIDEO_SUB_TITLE, videoTitle ?: appCtx.getString(R.string.data_loading))
        }
    }

    fun getDisplayCover(): String? {
        return book?.getDisplayCover() ?: rssStar?.image ?: rssRecord?.image
    }

    // ==================== video-live-favorite-fix：收藏判定与派生（AD-01 / AD-03 / AD-04）====================
    // 唯一权威源：判定/派生逻辑收口到纯函数 VideoFavoriteResolver，本处仅做薄封装，
    // 供 VideoPlayerViewModel / VideoPlayerActivity / VideoFragment 三处共用（消除口径漂移）。

    /**
     * 当前可收藏条目（收藏实体 > 阅读记录 > 文章列表当前项）。
     * 直播/视频源「首次点入无记录」场景由第三级兜底保证可用。
     */
    fun currentRssArticle(): RssArticle? = VideoFavoriteResolver.pickArticle(
        star = rssStar,
        record = rssRecord,
        articles = rssArticles,
        index = rssArticleIndex
    )

    /**
     * 收藏按钮是否可见/可用（订阅源视频模式且拿到当前条目恒为 true）。
     * 书源视频（收藏语义走书架）与单 URL 直连恒为 false，保持既有语义不变。
     */
    fun canFavoriteCurrent(): Boolean = VideoFavoriteResolver.canFavorite(
        singleUrl = singleUrl,
        hasBook = book != null,
        isRssSource = source is RssSource,
        article = currentRssArticle()
    )

    /** 由当前条目构造收藏实体（标题=文章标题、分组=默认分组）；无上下文时返回 null。 */
    fun buildCurrentStar(): RssStar? = VideoFavoriteResolver.buildStar(currentRssArticle())

    /**
     * AD-04：阅读记录链兜底——**先查后插**（不依赖入口是否已写记录、不依赖写入时序）。
     *
     * 触发点：`initSource` 记录解析后、`switchToArticle` 查询后。
     * 语义：仅在「既无收藏、又无阅读记录」且能拿到当前条目时补一条记录，
     *       与既有 `ReadRss`「点击阅读即留历史记录」完全一致；冲突（同 link 异源）时如实为空，
     *       不阻断播放主链路（失败静默 + AppLog）。
     */
    private suspend fun ensureReadRecord() {
        if (rssStar != null || rssRecord != null) return
        val article = currentRssArticle() ?: return
        val link = article.link
        val origin = article.origin
        if (link.isBlank() || origin.isBlank()) return
        // 先查：命中原记录（可能是他人写入/上次会话写入）直接复用
        appDb.rssReadRecordDao.getRecord(link, origin)?.let {
            rssRecord = it
            return
        }
        // 未命中才插（OnConflictStrategy.IGNORE 容忍同 link 异源冲突）
        val record = VideoFavoriteResolver.buildRecord(article) ?: return
        kotlin.runCatching {
            appDb.rssReadRecordDao.insertRecord(record)
        }.onFailure {
            AppLog.put("ensureReadRecord: 插入阅读记录失败", it)
        }
        rssRecord = appDb.rssReadRecordDao.getRecord(link, origin)
        AppLog.put("ensureReadRecord: 兜底写入阅读记录, recordNotNull=${rssRecord != null}")
    }
}

/**
 * P0-7：视频「是否已在书架」身份判定（单源）
 *
 * 判定口径：**只有库中存在该书、且未打「未入架」（`BookType.notShelf`）位**才算已在书架。
 * - 库中无记录（纯搜索书 / 纯 URL 直连）⇒ 返回 false（未入架）
 * - 与 `VideoBookPreloader` 内 `stored?.isNotShelf == false` 同口径（该书源双轨判定先例）
 *
 * 为什么要收口为函数：`inBookshelf` 决定退出播放器时是否走「加入书架」询问链路
 * （`VideoPlayerActivity.finish()`），历史上由 intent 缺省 `true` 与 singleUrl 分支硬编码 `true`
 * 决定 ⇒ **仅搜索过、未入架的临时书被当成已入架**，退出时不再询问、也不做临时书清理。
 *
 * @param storedBook 从 `bookDao` 读到的库中身份（非 `searchBookDao` 派生的临时对象）
 */
internal fun resolveVideoBookshelfState(storedBook: Book?): Boolean = storedBook?.isNotShelf == false
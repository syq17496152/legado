package io.legado.app.ui.video

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.content.Context
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.WindowManager
import android.view.textclassifier.TextClassifier
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Login
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.viewpager2.widget.ViewPager2
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import com.shuyu.gsyvideoplayer.GSYVideoManager
import com.shuyu.gsyvideoplayer.listener.GSYSampleCallBack
import com.shuyu.gsyvideoplayer.video.StandardGSYVideoPlayer
import com.shuyu.gsyvideoplayer.video.base.GSYVideoView
import io.legado.app.R
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.CachedChapterResolver
import io.legado.app.help.book.getBookSource
import io.legado.app.help.book.isVideo
import io.legado.app.help.source.isVideoSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppConst
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.PlayHistoryStore
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssEpisode
import io.legado.app.data.entities.RssRoute
import io.legado.app.data.entities.RssSource
import io.legado.app.databinding.ActivityVideoPlayerBinding
import io.legado.app.help.GlideImageGetter
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.WebCacheManager
import io.legado.app.help.book.removeType
import io.legado.app.help.config.AppConfig
import io.legado.app.help.player.PlaybackDiagnostics
import io.legado.app.help.player.PlaybackErrorPolicy
// add-dlna-cast：DLNA/UPnP 投屏（菜单入口 + 本地播放器控制通道 + 会话状态）
import io.legado.app.help.dlna.CastPhase
import io.legado.app.help.dlna.DlnaCastManager
import io.legado.app.help.dlna.PlayerControl
import io.legado.app.help.exoplayer.FirstFramePreloader
import io.legado.app.help.gsyVideo.ChoiceEpisodeDialog
import io.legado.app.help.gsyVideo.EpisodePanelBinder
import io.legado.app.help.gsyVideo.Exo2MediaPlayer
import io.legado.app.help.gsyVideo.ExoPlayerManager
import io.legado.app.help.gsyVideo.VideoPlayer
import io.legado.app.help.player.ErrorMapper
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.SilentSslWebViewClient
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.getInjectionString
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebViewPool
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.backgroundColor
import io.legado.app.lib.theme.themeUiPalette
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.UiCorner
import io.legado.app.model.VideoPlay
import io.legado.app.model.VideoPlaybackQueue
import io.legado.app.help.video.NextEpisodeResolver
import io.legado.app.help.video.PlaybackMode
import io.legado.app.help.video.UnsupportedEpisodesStore
import io.legado.app.help.video.VideoPlaylistHolder
import io.legado.app.help.video.VideoTrace
import io.legado.app.service.VideoPlayService
import io.legado.app.service.DlnaCastService
import io.legado.app.ui.video.cast.DlnaCastDialog
import io.legado.app.ui.widget.compose.AppUiTokens
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.rss.favorites.RssFavoritesDialog
import io.legado.app.ui.rss.search.ChangeRssArticleSourceDialog
import io.legado.app.ui.rss.search.RssSearchSourceHolder
import io.legado.app.ui.rss.source.edit.RssSourceEditActivity
import io.legado.app.ui.video.config.SettingsDialog
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.UiStyleSpacing
import io.legado.app.ui.theme.UiStyleStore
import io.legado.app.ui.widget.components.AppDropdownMenu
import io.legado.app.ui.widget.components.GlassTopAppBar
import io.legado.app.ui.widget.components.MenuAction
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.text.ScrollTextView
import com.google.android.material.snackbar.Snackbar
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.dpToPx
import io.legado.app.utils.gone
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.invisible
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.openUrl
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setHtml
import io.legado.app.utils.setMarkdown
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.toggleSystemBar
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 直连 URL 播放（Intent 带 videoUrl）不携带 CENC 声明 ⇒ 必须清除上一会话残留。
 * 抽成纯函数用于单测锁定该契约（避免「上一集 CENC 状态串到直连播放」）。
 */
internal fun shouldClearCencForDirectUrl(videoUrlExtra: String?): Boolean =
    !videoUrlExtra.isNullOrBlank()

/**
 * 传统布局副信息行（tvAuthor）该显示哪种位置计数。
 *
 * 关键边界（2026-10-28 审计发现）：订阅源「单篇文章 + 多集」时，集数已由
 * `tvEpisodeLabel` 单独承载；若副信息行再走 episodes 分支会重复显示集数。
 * 故：文章总数 > 1 → 篇；无文章上下文（集数模式）→ 集；单篇文章 → 不显示。
 */
internal enum class LegacyRssSubInfo { ARTICLE, EPISODE, NONE }

internal fun resolveLegacyRssSubInfo(articleCount: Int, episodeCount: Int): LegacyRssSubInfo = when {
    articleCount > 1 -> LegacyRssSubInfo.ARTICLE
    articleCount == 0 && episodeCount > 0 -> LegacyRssSubInfo.EPISODE
    else -> LegacyRssSubInfo.NONE
}

/**
 * `UP_VIDEO_INFO` 刷新信息区时是否应走订阅源绑定。
 *
 * 书源会话必须走 `showBook`（作者 + 播放列表篇数）；若无条件调用订阅源绑定，
 * 会把书源的 tvAuthor 覆盖成 rssEpisodes 的集数（2026-10-28 真机实证）。
 */
internal fun shouldBindRssLegacyInfo(hasBook: Boolean): Boolean = !hasBook

class VideoPlayerActivity : VMBaseActivity<ActivityVideoPlayerBinding, VideoPlayerViewModel>(),
    SettingsDialog.CallBack, RssFavoritesDialog.Callback, VideoSettingsPanel.SettingsPanelCallback {

    companion object {
        const val EXTRA_PREPARE_BOOK_INFO = "prepareBookInfo"

        /** §12.5：入口显式播放模式（值取 [PlaybackMode] 名称；缺省按列表上下文推导） */
        const val EXTRA_MODE_HINT = "modeHint"

        /**
         * F182：布局切换提示的保持时长。
         *
         * 切换本身的同步段（释放旧容器 + 挂新容器）只有几百 ms，但**新容器起播是异步的**：
         * `restorePlayHistory` 内含 2s 延迟 seek，且真实源多为网络流（prepare 时长随源波动）。
         * 取 4s 覆盖「无画面 + 旧画面已释放」的整个窗口（过短用户来不及看清，等于没提示）；
         * 代价是新画面已回来后提示还会滞留 1~2s——顶栏第二行属非侵入位，可接受。
         */
        private const val LAYOUT_SWITCH_NOTICE_MS = 4000L

        /** R10 / V6：听视频模式 CPU 唤醒锁（仅保持 CPU，不亮屏） */
        private const val LISTEN_WAKE_LOCK_TAG = "legado:videoListen"
        private const val LISTEN_WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L

        /** onResume 补跑初始化的最大次数（防 pause/resume 抖动无限重试） */
        private const val MAX_INIT_RETRY = 3

        /**
         * 是否需要在 onResume 补跑初始化（纯策略，单测锁定）。
         *
         * @param isNew 是否为新会话语义（悬浮窗恢复会话不补跑，由原会话继续）
         * @param sessionReady 会话初始化是否已完成
         * @param initJobActive 初始化协程是否仍在跑（在跑说明只是瞬态 pause，无需重复启动）
         * @param retryCount 已补跑次数
         */
        internal fun shouldRetryInit(
            isNew: Boolean,
            sessionReady: Boolean,
            initJobActive: Boolean,
            retryCount: Int
        ): Boolean = isNew && !sessionReady && !initJobActive && retryCount < MAX_INIT_RETRY

        /**
         * 刷新入口可见性（纯策略，单测锁定）：
         * 订阅源文章会话与书源章节会话都具备"重新采集"能力，均可刷新；
         * 单 URL 直链会话无采集链，不显示。
         */
        internal fun shouldShowRefresh(
            sourceIsRss: Boolean,
            sourceIsBookSource: Boolean,
            hasBook: Boolean,
        ): Boolean = sourceIsRss || (sourceIsBookSource && hasBook)

        /**
         * 选集弹框入口可见性（纯策略，单测锁定）：
         * 书源目录与订阅源集数任一超过 1 集时可选集；单集不显示入口（无信息量）。
         */
        internal fun shouldOfferEpisodePicker(
            bookEpisodeCount: Int,
            rssEpisodeCount: Int,
        ): Boolean = bookEpisodeCount > 1 || rssEpisodeCount > 1
    }

    override val binding by viewBinding(ActivityVideoPlayerBinding::inflate)
    override val viewModel by viewModels<VideoPlayerViewModel>()

    // 主题架构 v2：沉浸播放页不随主题事件重建（避免打断播放），Compose 侧经 ThemeSync 刷新
    override val recreateOnThemeChange: Boolean
        get() = false
    // P0-1: playerView 从 legacyContainer 获取（legacyContainer 已隐藏但 XML 保留避免编译错误）
    // ViewPager2 模式下使用 currentFragment?.playerView，此字段仅供 Legacy 代码路径引用
    private val playerView: VideoPlayer by lazy { binding.playerView }

    // Compose 顶栏（L-D9 S5 改造）状态
    private var composeTitle by mutableStateOf("")
    private var menuExpanded by mutableStateOf(false)
    private var starChecked by mutableStateOf(false)
    private var starVisible by mutableStateOf(false)
    private var showCustomBtn by mutableStateOf(false)
    // F182（2026-09-21）：布局切换过渡反馈状态（顶栏第二行「正在切换布局…」）
    private var layoutSwitching by mutableStateOf(false)
    private var showRefresh by mutableStateOf(false)
    /** R10 / V6：听视频模式 CPU 唤醒锁（开=持有，关/销毁=释放） */
    private var listenWakeLock: PowerManager.WakeLock? = null
    private var showLogin by mutableStateOf(false)
    private var showChangeSource by mutableStateOf(false)

    // R3 沉浸竖滑风格：ViewPager2 相关
    // video-player-dual-layout D1：初值由持久化 layoutMode 决定（0=沉浸式 ViewPager，1=传统 legacy）
    private var useViewPagerMode = VideoPlay.layoutMode == 0

    /**
     * 播放器锁定态（由当前 VideoFragment 的锁按钮回调同步）。
     * 锁定后必须同时关闭竖滑翻页与手势切集/换片，否则「锁定」只挡住了控件层，仍可上下滑动换内容。
     */
    private var isPlayerLocked = false
    private var videoPagerAdapter: VideoPagerAdapter? = null
    private var currentFragment: VideoFragment? = null
    internal var settingsPanel: VideoSettingsPanel? = null  // 阶段5：当前打开的设置面板引用

    /** R-NS-46 播放统计浮层（只读，默认关闭；懒创建后挂到内容根视图）。 */
    private var statsOverlay: PlayerStatisticsOverlay? = null

    /**
     * 传统布局内嵌选集面板绑定器（2026-10-25）：跨多次 rebind 复用同一实例，
     * 保证「正序/倒序」的用户选择在切集/刷新信息区后不丢失；分组与网格渲染与弹框共用同一实现。
     */
    private var episodePanelBinder: EpisodePanelBinder? = null

    /**
     * 2026-11-26 竞品式分屏：用户手动拖动过手柄后置 true，`onPrepared` 不再按视频比例覆盖高度。
     */
    private var userAdjustedSplit = false
    /** 播放区占满时信息头/选集区是否已收起（拖动越过阈值才切换，供全屏返回时恢复）。 */
    private var splitContentCollapsed = false
    private var splitDragStartHeight = 0
    private var splitDragStartRawY = 0f

    /** 2026-11-26 简介折叠：默认 [introCollapsedLines] 行，点击展开全文。 */
    private var introExpanded = false
    private val introCollapsedLines = 3
    // P0-1.4: 视频播放错误对话框引用（防止重复弹窗）
    private var errorDialog: AlertDialog? = null
    private var initIntroView = false
    private val introTextView by lazy {
        initIntroView = true
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.view_book_intro, binding.tvIntroContainer, false) as ScrollTextView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            view.revealOnFocusHint = false
        }
        // 2026-11-26 竞品式简介折叠：默认 3 行省略，点击切换展开/收起。
        // 关掉文本选择，否则点击会被选词手势吞掉（复制简介让位于展开/收起）。
        view.maxLines = introCollapsedLines
        view.ellipsize = TextUtils.TruncateAt.END
        view.setTextIsSelectable(false)
        view.isLongClickable = false
        view.setOnClickListener { toggleIntroExpanded() }
        view
    }
    private var pooledWebView: PooledWebView? = null
    private val imgAvailableWidth by lazy {
        val textView = introTextView
        textView.width - textView.paddingLeft - textView.paddingRight - 8.dpToPx()
    }
    private var initGetter = false
    private val glideImageGetter by lazy {
        initGetter = true
        GlideImageGetter(
            this,
            introTextView,
            lifecycle,
            imgAvailableWidth,
            VideoPlay.source?.getKey()
        )
    }

    private val textViewTagHandler by lazy {
        TextViewTagHandler(object : TextViewTagHandler.OnButtonClickListener {
            override fun onButtonClick(name: String, click: String) {
                viewModel.onButtonClick(this@VideoPlayerActivity, "info button $name" , click)
            }
        })
    }
    private var isNew = true
    internal var isFullScreen = false
    private var orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    /**
     * singleTask 复用：ViewPager2 页面切换回调引用（onNewIntent 重置时需 unregister，防止重复注册）
     */
    private var pageChangeCallback: ViewPager2.OnPageChangeCallback? = null

    // video-playlist-continuity：快速滑动防错乱——滑动中只记录落点页，停稳（IDLE）后统一处理
    private var vpScrollState: Int = ViewPager2.SCROLL_STATE_IDLE
    private var pendingPosition: Int = -1

    /** initView 幂等守卫：onNewIntent 重初始化时避免重复注册 ViewModel 观察者 */
    private var isViewInitialized = false

    /**
     * T2.8: initSource 协程 Job 引用（onPause 时取消，解决 Bug-25：onPause 后 initSource 仍运行导致资源泄漏）
     */
    private var initSourceJob: Job? = null

    /** 选集补播重试世代号：连续切集时旧的重试协程自动失效 */
    private var pickerResumeGeneration = 0

    /**
     * 会话初始化是否已完成（含 dispatchLayoutMode/upView/restorePlayHistory）。
     *
     * 2026-10-24 真机铁证：onPause 会取消 initSourceJob，而 singleTask 复用 + 窗口切换
     * 存在「onResume → 3ms 后 onPause → onResume」的瞬态，协程刚起就被取消且不再补跑 ⇒
     * 播放器始终未挂载，界面停在只有顶栏的白屏（用户感知「播放不了」）。
     * 该标记供 onResume 判定是否需要补跑初始化。
     */
    private var sessionReady = false

    /** 初始化补跑次数（防 pause/resume 抖动导致的无限重试） */
    private var initRetryCount = 0

    /**
     * AD-04: 播放历史定时保存 Job（每10s保存一次，onPause取消）
     */
    private var historySaveJob: Job? = null

    /**
     * AD-04: 获取当前文章URL（用于PlayHistory复合主键）
     * 订阅源模式返回当前文章link，单URL模式返回空字符串
     */
    private fun getCurrentArticleUrl(): String {
        return VideoPlay.rssArticles?.getOrNull(VideoPlay.rssArticleIndex)?.link ?: ""
    }

    /**
     * AD-04: 保存当前播放进度到PlayHistoryStore
     * 失败不影响主播放链路（PlayHistoryStore内部runCatching包裹）
     * video-player-dual-layout AD-05：switchLayoutMode 场景支持 force+positionOverride
     * （切换窗口绕过互斥标记强制落库精确位置，供恢复链使用）
     */
    private fun savePlayHistory(force: Boolean = false, positionOverride: Long = -1L) {
        // AD-06：切换窗口短路——旧片进度不得写入新影片历史键（historyKeyUrl 已随 initSource 变更）
        // video-player-dual-layout AD-05：布局切换重建窗口同样短路
        if (!force && (VideoPlay.switchingInProgress || VideoPlay.layoutSwitchInProgress)) return
        // 4.8b（Z9）：键改用 historyKeyUrl（嗅探前原始 URL，源侧 token 轮换后仍可重嗅）；
        // rssSourceId 填充真实订阅源 ID（原恒空串）
        val videoUrl = VideoPlay.historyKeyUrl ?: return
        if (videoUrl.isBlank()) return
        val position = if (positionOverride > 0) positionOverride else VideoPlay.videoManager.currentPosition
        val duration = VideoPlay.videoManager.duration
        if (position <= 0) return
        PlayHistoryStore.save(
            articleUrl = getCurrentArticleUrl(),
            videoUrl = videoUrl,
            position = position,
            duration = duration,
            rssSourceId = (VideoPlay.source as? RssSource)?.sourceUrl ?: ""
        )
    }

    /**
     * AD-04: 恢复播放进度（initSource成功后调用）
     * 异步加载PlayHistory，若position>10s则延迟2s后seekTo+Toast提示
     * 失败不影响主播放链路
     */
    private fun restorePlayHistory() {
        // 4.8b（Z9）：恢复键与保存键一致（嗅探前原始 URL）
        val videoUrl = VideoPlay.historyKeyUrl ?: return
        if (videoUrl.isBlank()) return
        val articleUrl = getCurrentArticleUrl()
        lifecycleScope.launch {
            val history = PlayHistoryStore.load(articleUrl, videoUrl)
            if (history != null && history.position > 10_000) {
                // 延迟2s给ExoPlayer prepare时间
                delay(2_000)
                withContext(Main) {
                    try {
                        val player = playerView.getCurrentPlayer()
                        player.seekTo(history.position)
                        val minutes = history.position / 60_000
                        val seconds = (history.position % 60_000) / 1_000
                        toastOnUi(String.format(getString(R.string.player_history_resume), minutes, seconds))
                        AppLog.put("PlayHistoryStore: resume to ${history.position}ms")
                    } catch (e: Exception) {
                        AppLog.put("PlayHistoryStore: resume failed, error=${e.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    /**
     * T1.13 方案B: VideoPlay 状态快照（解决 Bug-14 + Bug-24 + Bug-6：8 实例快速切换状态串扰）
     *
     * 思路：onActivityCreated 时保存 VideoPlay 单例的关键状态快照到 Activity 字段，
     * 后续此 Activity 内部优先使用快照字段，避免被其他 Activity 实例修改 VideoPlay 单例后状态串扰。
     *
     * 注：本方案为"状态快照"（方案B），保留 VideoPlay object 单例不变，风险最低。
     * 后续如需彻底解决，可升级为方案A（改为 class，每个 Activity 持有独立实例）。
     */
    private var snapshotVideoUrl: String? = null
    private var snapshotVideoTitle: String? = null
    private var snapshotSingleUrl: Boolean = false
    private var snapshotInBookshelf: Boolean = true
    private val bookSourceEditResult =
        registerForActivityResult(StartActivityContract(BookSourceEditActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                viewModel.upSource {
                    showCustomBtn = (VideoPlay.source as? BookSource)?.customButton == true
                }
            }
        }
    private val rssSourceEditResult =
        registerForActivityResult(StartActivityContract(RssSourceEditActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                viewModel.upSource()
            }
        }
    private val tocActivityResult = registerForActivityResult(TocActivityResult()) {
        it?.let {
            if (it[2] as Boolean) {
                VideoPlay.chapterInVolumeIndex = it[0] as Int
                val durChapterPos = it[1] as Int
                VideoPlay.durVolumeIndex = it[3] as Int
                VideoPlay.chapterInVolumeIndex = it[4] as Int
                VideoPlay.upEpisodes()
                VideoPlay.saveRead(durChapterPos)
                // AD-01：平铺列表已移除，目录返回后只同步选集计数
                binding.chapters.gone()
                upEpisodeLabelPosition(
                    VideoPlay.chapterInVolumeIndex,
                    VideoPlay.episodes?.size ?: 0
                )
                upView()
                VideoPlay.startPlay(playerView)
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        initFromIntent(intent)
        initComposeTopBar()
        onBackPressedDispatcher.addCallback(this) {
            if (isFullScreen) {
                toggleFullScreen()
                return@addCallback
            }
            finish()
        }
    }

    /**
     * singleTask 复用：旧播放会话 Teardown + 按新 Intent 重建会话
     *
     * 根因（用户2026-08-26反馈）：VideoPlayerActivity 为 singleTask 启动模式，
     * 已存在实例时新 Intent 走 onNewIntent，若不复用处理，新播放请求被静默忽略，
     * VideoPlay 单例残留上一次播放状态（如下载视频的 videoUrl/singleUrl），
     * 导致"下载管理播放完下载视频后，再从订阅源在线播放"仍播放旧视频，
     * 破坏内置播放器的订阅源嗅探播放功能。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newIntent = intent
        val isNewPlayRequest = intent.getBooleanExtra("isNew", true)
        if (!isNewPlayRequest) {
            // 悬浮窗/PiP 恢复会话（VideoPlayService 传 isNew=false）：继续原视频，禁止重置
            AppLog.put("VideoPlayerActivity onNewIntent: isNew=false 悬浮窗恢复, skip reset")
            return
        }
        AppLog.put("VideoPlayerActivity onNewIntent: singleTask 收到新播放意图, reset old session")
        // 1. 取消进行中的 initSource 协程
        if (initSourceJob?.isActive == true) {
            initSourceJob?.cancel()
            AppLog.put("VideoPlayerActivity onNewIntent: old initSourceJob cancelled")
        }
        // 2. 释放旧会话播放器（video-player-dual-layout D4：按当前布局模式拆卸，防 GSY 全屏窗口残留）
        if (useViewPagerMode) {
            currentFragment?.deactivatePlayer()
            currentFragment?.releasePlayer()
            currentFragment = null
            pageChangeCallback?.let { binding.viewPager.unregisterOnPageChangeCallback(it) }
            pageChangeCallback = null
            binding.viewPager.adapter = null
            videoPagerAdapter = null
            // 显式 FragmentTransaction API（不依赖 fragment-ktx 的顶层扩展）
            supportFragmentManager.beginTransaction().apply {
                supportFragmentManager.fragments.filterIsInstance<VideoFragment>()
                    .forEach { remove(it) }
                commitAllowingStateLoss()
            }
            supportFragmentManager.executePendingTransactions()
        } else {
            // 传统布局拆卸：先退 GSY 全屏窗口（backFromFull），再释放播放器
            runCatching { playerView.backFromFull(this) }
            runCatching { playerView.getCurrentPlayer().release() }
        }
        // 旧会话若处于全屏态，复位为常规态（新视频从常态开始播放）
        if (isFullScreen) {
            isFullScreen = false
            binding.composeTopBar.visible()
            requestedOrientation = orientation
        }
        // 3. 重置 VideoPlay 单会话状态（订阅源文章列表上下文由 ReadRss 在 startActivity 前写入）
        // 仅当新意图的 record 命中当前 VideoPlay.rssArticles 列表时才保留文章场景上下文；
        // 否则（如历史记录单篇播放：同传 sourceKey+record 却不带文章列表）清空，
        // 防止上一会话残留列表导致 ViewPager2 文章模式数据错配
        val rssRecord = newIntent.getStringExtra("record")
        val rssList = VideoPlay.rssArticles
        val isRssArticleIntent = !rssList.isNullOrEmpty() && !rssRecord.isNullOrBlank() &&
            rssList.any { it.link == rssRecord }
        VideoPlay.resetForNewIntent(preserveRssArticlesContext = isRssArticleIntent)
        // 4. 重新走初始化流程（与首次启动一致）
        initFromIntent(newIntent)
        initComposeTopBar()
    }

    /**
     * 按 Intent 初始化播放会话（onActivityCreated 与 onNewIntent 共用）
     */
    private fun initFromIntent(intent: Intent) {
        isNew = intent.getBooleanExtra("isNew", true)
        if (isNew) {
            // 每次新会话说起都从「未就绪」开始：被 onPause 取消时 onResume 依此补跑
            sessionReady = false
            // P5：新会话按「起播静音」设置重新起算（清会话内记忆 + 清旧版落盘记忆键）
            VideoPlay.sessionMutedOrNull = null
            VideoPlay.migrateLegacyMuteMemory()
            intent.getStringExtra("videoUrl")?.let {
                // CENC（AD-05）：直连 URL 播放不带 DRM 声明，先清上一会话残留
                if (shouldClearCencForDirectUrl(it)) VideoPlay.clearCenc()
                VideoPlay.videoUrl = it
                VideoPlay.singleUrl = true
            } ?: run {
                // 修复（用户2026-08-26 真机日志铁证）：新播放请求未带 videoUrl（订阅源/书源嗅探场景）时，
                // 若上一会话残留单URL状态（如下载管理播放完下载视频后 Activity 销毁退出，VideoPlay 单例
                // 未清理 singleUrl=true + videoUrl=file://），startPlay 会误进 singleUrl 分支播放旧下载视频。
                // 此处清残留，让 startPlay 走 source（RssSource/BookSource）嗅探分支播放新内容。
                if (VideoPlay.singleUrl || VideoPlay.videoUrl != null) {
                    AppLog.put("VideoPlayerActivity initFromIntent: clear stale singleUrl state, singleUrl=${VideoPlay.singleUrl}, videoUrl=${VideoPlay.videoUrl?.take(2)}")
                    VideoPlay.clearCenc()
                    VideoPlay.singleUrl = false
                    VideoPlay.videoUrl = null
                }
            }
            intent.getStringExtra("videoTitle")?.let {
                VideoPlay.videoTitle = it
            }
            val sourceKey = intent.getStringExtra("sourceKey")
            val sourceType = intent.getIntExtra("sourceType", 0)
            val bookUrl = intent.getStringExtra("bookUrl")
            val record = intent.getStringExtra("record")
            // P0-7：真实书架身份改由 VideoPlay.initSource 按**库中 notShelf 位**解析
            // （resolveVideoBookshelfState），此处只给结构性缺省：
            // - 无 bookUrl（纯 URL 直连/下载播放）没有书籍身份 ⇒ 恒「已入架」，退出不弹加入书架
            // - 有 bookUrl ⇒ 先取传入值，随后的 initSource 会用库中身份纠正（旧行为恒 true 会误判临时书）
            VideoPlay.inBookshelf = if (bookUrl.isNullOrBlank()) {
                true
            } else {
                intent.getBooleanExtra("inBookshelf", true)
            }
            // T1.13 方案B: 保存 VideoPlay 状态快照到 Activity 字段（解决 8 实例快速切换状态串扰）
            snapshotVideoUrl = VideoPlay.videoUrl
            snapshotVideoTitle = VideoPlay.videoTitle
            snapshotSingleUrl = VideoPlay.singleUrl
            snapshotInBookshelf = VideoPlay.inBookshelf
            AppLog.put("VideoPlayerActivity state snapshot saved: singleUrl=$snapshotSingleUrl, inBookshelf=$snapshotInBookshelf")
            // T2.8: 保存 initSource 协程 Job 引用，onPause 时取消
            // §12.5：入口可显式注入播放模式（FEED/SERIES/SINGLE）；未注入时由 initSource 按列表上下文推导。
            // 必须在 initSource 之前写入 —— initSource 末尾会消费并清空 VideoPlay.modeHint。
            intent.getStringExtra(EXTRA_MODE_HINT)?.let { hint ->
                VideoPlay.modeHint = parsePlaybackModeHint(hint)
                AppLog.put("VideoPlayerActivity modeHint=${VideoPlay.modeHint?.name}")
            }
            initSourceJob = lifecycleScope.launch {
                if (!VideoPlay.initSource(sourceKey, sourceType, bookUrl, record)) {
                    // V-004-P0-2: initSource 失败记录日志（VideoPlay.initSource 内部已记录详细原因）
                    // 根因：004 日志 18:48-19:16 期间 9 次 Activity 启动但播放器未初始化，原 finish() 无日志
                    AppLog.put("VideoPlayerActivity initSource failed, finish activity, sourceKey=${sourceKey?.take(2)}***")
                    finish()
                    return@launch
                }
                // P0-1: 统一 ViewPager2 模式（video-player-dual-layout D2 起按持久化 layoutMode 分发：沉浸式走 ViewPager2，传统布局走 legacyContainer）
                // 书源/单URL模式：单 Fragment + 禁用滑动
                // 订阅源模式：多 Fragment + 垂直滑动
                // startPlay 由首个 Fragment 的 activatePlayer() 触发
                // video-player-dual-layout D2：新会话按持久化 layoutMode 分发（沉浸式/传统布局）
                dispatchLayoutMode()
                initView()
                upView()
                // video-live-favorite-fix AD-03：首次进入即刷新收藏按钮状态
                // （修复「顶栏星标此前只在收藏增删改后才刷新 ⇒ 首次进入恒不显示」）
                upStarMenu()
                // AD-04: 恢复播放进度
                restorePlayHistory()
                // video-source-multiline-l0-preload AD-02：进入播放器即步进预取"前方一部"目录
                // （书源场景：使首次上滑切换命中 DB 缓存秒起播；非书源 prefetchNextNeighbor 内部 guard 跳过）
                VideoPlay.prefetchNextNeighbor()
                // 会话就绪：此后 onPause 取消协程也不再需要补跑
                sessionReady = true
                initRetryCount = 0
                AppLog.put("VideoPlayerActivity initSource done: session ready")
            }
        } else {
            // 非新建恢复：从悬浮窗返回，按 layoutMode 分发布局（D3）
            VideoPlay.isResumeFromFloat = true
            // T1.13 方案B: 恢复场景也保存状态快照
            snapshotVideoUrl = VideoPlay.videoUrl
            snapshotVideoTitle = VideoPlay.videoTitle
            snapshotSingleUrl = VideoPlay.singleUrl
            snapshotInBookshelf = VideoPlay.inBookshelf
            // video-player-dual-layout D3：悬浮窗恢复按 layoutMode 分发，布局不漂移（R10）
            dispatchLayoutMode()
            initView()
            upView()
        }
    }

    /**
     * T2.8: onPause 取消 initSource 协程（解决 Bug-25：onPause 后 initSource 仍运行导致资源泄漏）
     *
     * 场景：用户快速切 Activity 时，initSource 协程可能在 onPause 后仍在运行（如等待网络请求），
     * 导致资源泄漏 + 状态污染。onPause 时主动取消。
     */
    /**
     * add-dlna-cast AD-14：向投屏会话暴露**本地播放器控制通道**。
     *
     * 故意不缓存播放器引用：每次调用都经 [currentFragment] 现取句柄，
     * 这样布局切换/Activity 重建后不会指向已销毁的旧实例（避免内存泄漏与空指针）。
     * 全程 runCatching —— 通道是"尽力而为"，失败不该影响投屏主流程。
     */
    private val castPlayerControl = object : PlayerControl {
        override fun pauseLocal() {
            // 本通道由 DlnaCastManager 在 IO 线程调用，而 ExoPlayer 要求主线程访问：
            // 直接调用会抛 "Player is accessed on the wrong thread"（异常被内层吞掉后
            // 本地实际未暂停 → 手机与电视双路播放；2026-09-16 真机日志实证）
            runOnUiThread {
                kotlin.runCatching { currentFragment?.playerView?.currentPlayer?.onVideoPause() }
            }
        }

        override fun resumeLocal() {
            runOnUiThread {
                kotlin.runCatching { currentFragment?.playerView?.currentPlayer?.onVideoResume() }
            }
        }

        override fun currentPositionMs(): Long =
            kotlin.runCatching { VideoPlay.videoManager.currentPosition }.getOrDefault(0L)
    }

    // ==================== §7.1 播完续播倒计时提示（3 秒可取消） ====================

    private var advanceSnackbar: Snackbar? = null

    /** 前台注册 / 离屏注销的幂等协调（纯行为，单测锁定） */
    private val advanceCountdownHost = AdvanceCountdownHost(
        register = { VideoPlay.addAdvanceCountdownListener(advanceCountdownListener) },
        unregister = { VideoPlay.removeAdvanceCountdownListener(advanceCountdownListener) }
    )

    /**
     * 倒计时宿主：Snackbar 文案随剩余秒数刷新，点「取消」终止本次续播。
     * 仅在 Activity 前台注册；悬浮窗/后台播放仍由 VideoPlay 立即续播。
     */
    private val advanceCountdownListener = object : VideoPlay.AdvanceCountdownListener {
        override fun onAdvanceCountdown(secondsLeft: Int) {
            val text = getString(R.string.video_advance_countdown, secondsLeft)
            val bar = advanceSnackbar ?: Snackbar.make(
                binding.root,
                text,
                Snackbar.LENGTH_INDEFINITE
            ).apply {
                setAction(R.string.video_advance_cancel) {
                    VideoPlay.cancelPendingAdvance("user")
                }
                show()
            }.also { advanceSnackbar = it }
            bar.setText(text)
        }

        override fun onAdvanceCountdownFinished() {
            advanceSnackbar?.dismiss()
            advanceSnackbar = null
        }
    }

    override fun onPause() {
        super.onPause()
        // §7.1：离开前台时注销倒计时宿主（悬浮窗/后台无提示载体 ⇒ VideoPlay 恢复立即续播）
        advanceCountdownHost.onPause()
        advanceSnackbar?.dismiss()
        advanceSnackbar = null
        // add-dlna-cast AD-14：Activity 离开前台即注销通道，防止单例持有 Activity
        DlnaCastManager.playerControl = null
        if (initSourceJob?.isActive == true) {
            initSourceJob?.cancel()
            AppLog.put("VideoPlayerActivity onPause: initSourceJob cancelled")
        }
        // AD-04: 取消定时保存 + 保存最后一次播放进度
        historySaveJob?.cancel()
        savePlayHistory()
        // A3 修复：onPause 延迟清理预加载缓存（30s 后清理，避免快速切回时缓存失效）
        FirstFramePreloader.delayedClearCache()
    }

    /**
     * A3 修复：onResume 取消延迟清理（保留预加载缓存）
     *
     * 场景：用户快速切回时取消延迟清理，缓存命中首帧秒开。
     */
    override fun onResume() {
        super.onResume()
        // §7.1：注册播完续播倒计时宿主（有宿主才延迟；见 AdvanceCountdown.plan）
        advanceCountdownHost.onResume()
        FirstFramePreloader.cancelDelayedClear()
        // 兜底补跑：onPause 取消 initSourceJob 后若会话仍未就绪（含「onResume→onPause→onResume」
        // 瞬态把刚起的协程打断），必须重新初始化，否则界面停在无播放器的白屏（播放不了）。
        if (shouldRetryInit(isNew, sessionReady, initSourceJob?.isActive == true, initRetryCount)) {
            initRetryCount++
            AppLog.put(
                "VideoPlayerActivity onResume: initSource 未完成，补跑第 ${initRetryCount} 次 " +
                    "(bookUrlNotNull=${intent.getStringExtra("bookUrl") != null})"
            )
            initFromIntent(intent)
        }
        // add-dlna-cast：注册本地播放器控制通道（与 onPause 的注销成对）
        DlnaCastManager.playerControl = castPlayerControl
        // AD-05 兜底：通知曾被系统清理时重建，保证"会话在跑就一定能看到入口"
        if (DlnaCastManager.isCastingActive()) {
            DlnaCastService.start(this)
        }
        // AD-04: 启动定时保存播放进度（每10s）
        historySaveJob = lifecycleScope.launch {
            while (true) {
                delay(10_000)
                savePlayHistory()
            }
        }
    }

    // 修复：重写 onSupportNavigateUp，Toolbar 返回箭头委托给 onBackPressedDispatcher
    // 之前未重写此方法，点击左上角返回箭头时调用默认 NavUtils.navigateUpFromSameTask，
    // 该方法依赖 AndroidManifest 中 PARENT_ACTIVITY 声明，未声明时返回按钮无响应。
    // 现委托给 onBackPressedDispatcher，与系统返回键行为一致（全屏退出全屏，非全屏 finish）
    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    // ==================== R3 沉浸竖滑风格：ViewPager2 模式管理 ====================

    /**
     * R3 沉浸竖滑风格：切换到 ViewPager2 沉浸式模式
     *
     * 隐藏旧模式布局，显示 ViewPager2 容器。
     * 订阅源非单URL时在 initSource 后调用。
     * 首个 Fragment 的播放由 onFragmentViewReady → activatePlayer 触发。
     */
    private fun switchToViewPagerMode() {
        useViewPagerMode = true
        binding.legacyContainer.gone()
        binding.viewPagerContainer.visible()

        // L-D9 S5 改造：顶栏已 Compose 化（GlassTopAppBar），不再绑定 ActionBar，
        // 返回按钮由 initComposeTopBar 的 onNavClick 直接委托 onBackPressedDispatcher。
        // 原 B1 双 TitleBar setSupportActionBar 冲突问题随 ActionBar 移除而消失。
        updateSourceDependentMenu()

        // P0-1: 书源/单URL模式禁用滑动（单 Fragment），订阅源模式保持垂直滑动
        // video-booksource-align-rss AD-01：书源视频单页化——恒 1 页禁滑，集数/线路切换仅经
        // 选择器与详情抽屉；上滑=列表下一影片由手势层驱动（onBookVerticalFling → switchToBookFromList）
        val isSinglePage = VideoPlay.singleUrl || VideoPlay.book != null

        // 配置 ViewPager2
        videoPagerAdapter = VideoPagerAdapter(this)
        binding.viewPager.apply {
            orientation = ViewPager2.ORIENTATION_VERTICAL
            offscreenPageLimit = 1
            // §12.6：SERIES 禁翻页（切集走上滑分派），FEED/降级后 SINGLE 有列表才允许翻页
            isUserInputEnabled = pagerUserInputEnabled(
                mode = VideoPlay.playbackModeState.mode,
                isSinglePage = isSinglePage,
                listSize = VideoPlay.rssArticles?.size ?: 0,
                locked = isPlayerLocked,
            )
            adapter = videoPagerAdapter
            pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
                override fun onPageScrollStateChanged(state: Int) {
                    super.onPageScrollStateChanged(state)
                    vpScrollState = state
                    // 快速滑动防错乱核心：停稳后才统一处理落点页（写索引/标题/触发切换）
                    if (state == ViewPager2.SCROLL_STATE_IDLE && pendingPosition != -1) {
                        val pos = pendingPosition
                        pendingPosition = -1
                        handlePageSelected(pos)
                    }
                }

                override fun onPageSelected(position: Int) {
                    super.onPageSelected(position)
                    // 滑动中（DRAGGING/SETTLING）只记录落点，不写索引不改标题，防止快速滑动时中间页污染状态
                    if (vpScrollState != ViewPager2.SCROLL_STATE_IDLE) {
                        pendingPosition = position
                        return
                    }
                    handlePageSelected(position)
                }
            }
            registerOnPageChangeCallback(pageChangeCallback!!)
        }

        // 文章列表模式：定位到用户点击的文章索引（非0时需设置）
        // 索引钳制：rssArticles 可能被替换为更短列表而 rssArticleIndex 未同步复位，
        // 直接 setCurrentItem 越界会触发预取帧校验崩溃（IndexOutOfBoundsException）
        VideoPlay.rssArticles?.takeIf { it.isNotEmpty() }?.let { articles ->
            if (VideoPlay.rssArticleIndex > 0) {
                val target = VideoPlay.rssArticleIndex.coerceAtMost(articles.size - 1)
                binding.viewPager.setCurrentItem(target, false)
            }
        }
        // video-booksource-align-rss AD-01：书源单页恒 0，历史集数定位由
        // startPlay 内 chapterInVolumeIndex 章节解析承担，无需 ViewPager 定位

        // 设置标题
        composeTitle = VideoPlay.videoTitle ?: ""
    }

    // ==================== video-player-dual-layout：布局分发与传统布局 ====================

    /**
     * D1/D2/D3 统一分发入口：按持久化 layoutMode 挂载对应容器（AD-01 四分发点路由）
     */
    private fun dispatchLayoutMode() {
        if (VideoPlay.layoutMode == 1) {
            setupLegacyMode()
        } else {
            switchToViewPagerMode()
        }
    }

    /**
     * 传统布局挂载（K1-K7 骨架复活）：
     * 顶栏已在根布局共用（AD-10）；播放器槽位本就在 legacyContainer（无实例迁移）；
     * setupPlayerView 复活接线（16:9/全屏按钮/返回监听/onPrepared 校准）；
     * 起播由 startLegacyPlayback 显式触发（K3，不依赖 Fragment.activatePlayer）；
     * 信息区经 bindLegacyInfo 双源绑定（K7）。
     */
    private fun setupLegacyMode() {
        useViewPagerMode = false
        binding.viewPagerContainer.gone()
        binding.legacyContainer.visible()
        updateSourceDependentMenu()
        setupPlayerView()
        // P3（2026-11-25）：传统布局选集只保留页内内嵌分组面板，
        // GSY 控制条的「选集/下一集」是重复入口 —— 实例级抑制，不影响沉浸式
        binding.playerView.episodesUiSuppressed = true
        binding.playerView.applyEpisodeUiSuppression()
        bindLegacyActions()
        bindLegacyInfo()
        composeTitle = VideoPlay.videoTitle ?: ""
        startLegacyPlayback()
    }

    /**
     * video-player-dual-layout W2-B2（用户反馈②）：传统布局功能按钮区
     * 对齐沉浸式核心能力——下载/收藏/悬浮窗/设置（收藏与设置复用沉浸式同一调用链）
     */
    private fun bindLegacyActions() {
        // 下载：与 VideoFragment.btn_download 同链（videoUrl 非空且非 file:// 直连才可下载）
        binding.actionDownload.setOnClickListener {
            val url = VideoPlay.videoUrl
            if (url.isNullOrBlank() || url.startsWith("file://")) {
                toastOnUi(getString(R.string.video_no_play_url))
                return@setOnClickListener
            }
            // 下载类型交下载层按 URL 自动判定：m3u8 常带 query/token 且可能大写扩展名，
            // 旧 endsWith(".m3u8") 会误判为直链 ⇒ 下载到的是清单文本（与 VideoFragment 的 contains 口径一致）
            io.legado.app.model.Download.start(
                this, url, VideoPlay.videoTitle ?: "", null, VideoPlay.currentPlayHeaders
            )
            toastOnUi(getString(R.string.action_download))
        }
        // 收藏：复用沉浸式同一链（已收藏弹编辑框，未收藏先收藏）
        binding.actionStar.setOnClickListener { onFragmentStarClicked() }
        // W3（用户反馈①②）：上一部/下一部——书源队列 → 订阅源文章列表（等价沉浸式上滑/下滑语义）
        binding.actionPrev.setOnClickListener { switchLegacyFilm(-1) }
        binding.actionNext.setOnClickListener { switchLegacyFilm(+1) }
        // 悬浮窗：复用既有双分支实现（legacy 自动取 playerView）
        binding.actionFloat.setOnClickListener { startFloatingWindow() }
        // 设置：AD-22 传统布局只保留单一设置入口——齿轮直接开配置弹框（与更多菜单原项同源）
        binding.actionSettings.setOnClickListener { openSettingsDialog() }
        // add-dlna-cast AD-05 兜底②：投屏中状态条 —— 面板被关/通知被清后用户仍能看到并回到面板
        lifecycleScope.launch {
            DlnaCastManager.state.collect { st ->
                if (st.phase == CastPhase.CASTING) {
                    binding.dlnaCastBanner.text =
                        getString(R.string.dlna_casting_banner, st.currentDevice?.friendlyName ?: "")
                    binding.dlnaCastBanner.visible()
                } else {
                    binding.dlnaCastBanner.gone()
                }
            }
        }
        binding.dlnaCastBanner.setOnClickListener { openCastPanel() }
    }

    /** AD-22：传统布局唯一设置入口——配置弹框（含布局/播放设置，切换布局即时重建续播）。 */
    private fun openSettingsDialog() {
        showDialogFragment(SettingsDialog(this).apply {
            onLayoutModeSelected = { target -> requestLayoutModeSwitch(target) }
            onSrRebuildRequested = { onSrRebuildRequested() }
        })
    }

    /**
     * 传统布局收藏按钮同步（video-live-favorite-fix AD-03 接线：此前从未被调用）。
     *
     * 可见性口径与 Compose 顶栏完全一致（`VideoPlay.canFavoriteCurrent()`）——
     * 书源视频/单 URL 直连不出现收藏入口；订阅源视频恒出现。
     * 用 INVISIBLE 而非 GONE：该按钮与其它动作按钮均分权重，GONE 会让其余按钮变宽（布局跳动）。
     */
    private fun upLegacyStarState() {
        binding.ivActionStar.setImageResource(
            if (VideoPlay.rssStar != null) R.drawable.ic_star else R.drawable.ic_star_border
        )
        binding.actionStar.visibility =
            if (VideoPlay.canFavoriteCurrent()) View.VISIBLE else View.INVISIBLE
    }

    /**
     * K3 传统布局起播：镜像 VideoFragment.activatePlayer 的分支逻辑
     * （悬浮窗恢复走 clonePlayState 链；书源/文章/集数三分支与沉浸式一致）
     */
    private fun startLegacyPlayback() {
        val pv = playerView
        if (VideoPlay.isResumeFromFloat) {
            // D3：悬浮窗恢复——clonePlayState 链与 VideoPlayService 同构（R10）
            VideoPlay.isResumeFromFloat = false
            VideoPlay.clonePlayState(pv)
            pv.setSurfaceToPlay()
            pv.startAfterPrepared()
        } else {
            when {
                VideoPlay.book != null -> VideoPlay.startPlay(pv)
                !VideoPlay.rssArticles.isNullOrEmpty() ->
                    VideoPlay.switchToArticle(VideoPlay.rssArticleIndex, pv)
                else -> {
                    val episode = VideoPlay.rssEpisodes?.getOrNull(VideoPlay.rssEpisodeIndex)
                    if (episode != null) {
                        VideoPlay.playRssEpisode(pv, episode)
                    } else {
                        VideoPlay.startPlay(pv)
                    }
                }
            }
        }
    }

    /**
     * K7 传统布局信息区双源绑定：书源分支复用现有渲染链（showCover/showBook/showToc/showVolumes），
     * 订阅源分支由 UP_VIDEO_INFO legacy 分支接管（showRssRoutes/showRssEpisodes）；
     * 缺失区块优雅隐藏；「下一部」入口仅书源列表队列场景可见（R5）。
     * 注：rssEpisode.cover/duration 为预留字段（当前恒空），封面回退 rssArticle.image、时长隐藏。
     */
    private fun bindLegacyInfo() {
        // video-source-dual-track AD-04：线路/集数列表已并入 legacy_scroll 整体滚动（wrap_content），
        // 关闭其自身嵌套滚动，避免与外层 NestedScrollView 争抢手势。
        // 注意：该属性只能在视图构造完成后于运行时设置——若写在 XML 的 android:nestedScrollingEnabled 上，
        // 会在 View.<init> 阶段回调 setNestedScrollingEnabled()，而 NestedScrollView/RecyclerView 的
        // NestedScrollingChildHelper 此时尚未创建，直接抛 NPE（2026-09-18 真机崩溃实证）。
        binding.volumes.isNestedScrollingEnabled = false
        binding.chapters.isNestedScrollingEnabled = false
        val book = VideoPlay.book
        // W3 诊断日志：确认分支走向与数据状态（图片/按钮问题定位）
        AppLog.put("bindLegacyInfo: book=${if (book != null) book.name.take(4) else "null"}, routes=${VideoPlay.rssRoutes?.size}, episodes=${VideoPlay.rssEpisodes?.size}, articles=${VideoPlay.rssArticles?.size}, articleIdx=${VideoPlay.rssArticleIndex}, articleImg=${VideoPlay.rssArticles?.getOrNull(VideoPlay.rssArticleIndex)?.image?.isNotBlank()}")
        when {
            book != null -> {
                binding.data.visible()
                showBook(book)
                val volumes = VideoPlay.volumes
                if (volumes.isNotEmpty()) {
                    binding.chaptersContainer.visible()
                    showVolumes(volumes)
                } else {
                    binding.volumes.gone()
                    binding.tvRouteLabel.gone()
                }
                if (!VideoPlay.episodes.isNullOrEmpty()) {
                    binding.chaptersContainer.visible()
                    binding.chapters.gone()
                    showToc(VideoPlay.episodes!!)
                } else {
                    binding.chapters.gone()
                    binding.tvEpisodeLabel.gone()
                    binding.episodePanel.root.gone()
                }
                upNextFilmVisible()
            }
            !VideoPlay.rssRoutes.isNullOrEmpty() || !VideoPlay.rssEpisodes.isNullOrEmpty() -> {
                // 订阅源：封面/简介为文章或集数据（rssArticle.image 回退 rssEpisode.cover 预留字段）
                binding.data.visible()
                showRssLegacyInfo()
                binding.chaptersContainer.visible()
                val routes = VideoPlay.rssRoutes
                if (!routes.isNullOrEmpty() && routes.size > 1) {
                    showRssRoutes(routes)
                } else {
                    binding.volumes.gone()
                    val episodes = VideoPlay.rssEpisodes
                    if (!episodes.isNullOrEmpty()) {
                        binding.chapters.gone()
                        showRssEpisodes(episodes)
                    } else {
                        binding.chapters.gone()
                        binding.tvEpisodeLabel.gone()
                        binding.episodePanel.root.gone()
                    }
                }
                upNextFilmVisible()
            }
            else -> {
                // 单URL 直链：仅标题（W2-B4 列表信息自动对接——无列表上下文则优雅降级）
                binding.data.visible()
                binding.tvName.text = VideoPlay.videoTitle ?: ""
                binding.tvAuthor.gone()
                binding.tvRouteLabel.gone()
                binding.tvEpisodeLabel.gone()
                binding.episodePanel.root.gone()
                upNextFilmVisible()
            }
        }
    }

    /**
     * K7 订阅源信息区绑定（W2-B4 用户反馈⑤：列表信息自动对接，零新增字段）
     * - 名称：videoTitle ←（回退）rssArticle.title
     * - 副信息行：播放列表上下文计数（第N篇/共M篇 或 第N集/共M集）
     * - 简介：rssArticle.description ←（兜底）content 去 HTML 标签纯文本
     * - 封面：rssArticle.image ←（兜底）rssEpisode.cover[预留字段恒空] → 默认图
     */
    private fun showRssLegacyInfo() {
        // W3（用户反馈④）：article 兜底链补全——集数模式（rssArticles 空）接 rssStar/rssRecord.toRssArticle()，
        //   封面/简介从阅读记录/收藏实体带过来，不再空白
        val article = VideoPlay.rssArticles?.getOrNull(VideoPlay.rssArticleIndex)
            ?: VideoPlay.rssStar?.toRssArticle()
            ?: VideoPlay.rssRecord?.toRssArticle()
        binding.tvName.text = VideoPlay.videoTitle ?: article?.title ?: ""
        // 副信息行：列表计数
        val articles = VideoPlay.rssArticles
        val episodes = VideoPlay.rssEpisodes
        val subInfo = when (
            resolveLegacyRssSubInfo(articles?.size ?: 0, episodes?.size ?: 0)
        ) {
            LegacyRssSubInfo.ARTICLE ->
                getString(R.string.video_playlist_position_article, VideoPlay.rssArticleIndex + 1, articles!!.size)
            LegacyRssSubInfo.EPISODE ->
                getString(R.string.video_playlist_position_episode, VideoPlay.rssEpisodeIndex + 1, episodes!!.size)
            LegacyRssSubInfo.NONE -> ""
        }
        if (subInfo.isNotBlank()) {
            binding.tvAuthor.visible()
            binding.tvAuthor.text = subInfo
        } else {
            binding.tvAuthor.gone()
        }
        // 简介：description → content 去标签兜底（订阅源常无 description）
        val rawIntro = article?.description?.takeIf { it.isNotBlank() }
            ?: article?.content?.takeIf { it.isNotBlank() }?.let { html ->
                Regex("<[^>]*>").replace(html, " ").replace(Regex("\\s+"), " ").trim().take(300)
            }
        if (!rawIntro.isNullOrBlank()) {
            binding.tvAuthor.visible()
            showPlainIntro(rawIntro)
        } else {
            // 无简介：清空容器，隐藏占位
            binding.tvIntroContainer.removeAllViews()
        }
        // 封面：article.image → rssEpisode.cover（预留字段恒空，保留兜底链）
        val coverUrl = article?.image
            ?: VideoPlay.rssEpisodes?.getOrNull(VideoPlay.rssEpisodeIndex)?.cover
        binding.ivCover.visible()
        if (!coverUrl.isNullOrBlank()) {
            binding.ivCover.load(coverUrl)
        }
        // coverUrl 空时保留 XML 默认占位图
    }

    /** W2-B4：纯文本简介渲染（无 usehtml/useweb 特性，直接 TextView 展示） */
    private fun showPlainIntro(text: String) {
        if (!initIntroView || pooledWebView != null) {
            destroyWeb()
            binding.tvIntroContainer.removeAllViews()
            binding.tvIntroContainer.addView(introTextView)
        }
        introTextView.text = text
    }

    /**
     * 播放页内即时切换布局（AD-05 六步时序契约）：
     * 1 直读当前位置 → 2 互斥标记短路 saveRead/定时保存 → 3 主线程串行释放旧容器 →
     * 4 新容器 setUp → 5 PlayHistoryStore 权威恢复（双恢复点去重）→ 6 清标记
     *
     * @return true = 实际执行了切换；false = 目标模式与当前一致，未做任何事
     *（供 F182 过渡反馈判断是否要亮提示，避免同模式点击也闪一条提示）
     */
    internal fun switchLayoutMode(targetMode: Int): Boolean {
        val normalized = if (targetMode == 1) 1 else 0
        val currentMode = if (useViewPagerMode) 0 else 1
        if (normalized == currentMode) return false
        VideoPlay.layoutMode = normalized
        AppLog.put("VideoPlayerActivity switchLayoutMode: $currentMode -> $normalized")
        // 2：互斥标记（savePlayHistory/内部链短路，防切换窗口串写）
        VideoPlay.layoutSwitchInProgress = true
        try {
            // 1：直读当前位置（不等 10s 定时落库）
            val position = runCatching { VideoPlay.videoManager.currentPosition }.getOrDefault(0L)
            // 3：主线程串行释放旧容器
            if (useViewPagerMode) {
                currentFragment?.deactivatePlayer()
                currentFragment?.releasePlayer()
                currentFragment = null
                pageChangeCallback?.let { binding.viewPager.unregisterOnPageChangeCallback(it) }
                pageChangeCallback = null
                binding.viewPager.adapter = null
                videoPagerAdapter = null
                supportFragmentManager.beginTransaction().apply {
                    supportFragmentManager.fragments.filterIsInstance<VideoFragment>()
                        .forEach { remove(it) }
                    commitAllowingStateLoss()
                }
                supportFragmentManager.executePendingTransactions()
            } else {
                runCatching { playerView.getCurrentPlayer().release() }
            }
            if (isFullScreen) {
                isFullScreen = false
                requestedOrientation = orientation
            }
            binding.composeTopBar.visible()
            runCatching { playerView.backFromFull(this) }
            // 保存精确位置到 PlayHistoryStore（绕过互斥标记的强制保存）
            savePlayHistory(force = true, positionOverride = position)
            // 4：挂载新容器并起播
            if (normalized == 1) {
                setupLegacyMode()
            } else {
                switchToViewPagerMode()
            }
            // 5：PlayHistoryStore 权威恢复（延迟 2s seek，双恢复点去重）
            restorePlayHistory()
        } finally {
            // 6：清互斥标记
            VideoPlay.layoutSwitchInProgress = false
        }
        return true
    }

    /**
     * F182（2026-09-21）：带过渡反馈的布局切换入口。
     *
     * 布局切换是**重代价操作**（旧容器释放 + 新容器挂载 + 续播恢复，期间播放器区无画面），
     * 原先无任何提示，用户会把 1~2 秒空窗误判为「黑屏/坏了」并重复点击。
     *
     * 时序：置位提示 → **让出一帧**（`post`，否则「提示刚提交就被同步切换覆盖」等于没显示）
     * → 执行切换 → 保持 [LAYOUT_SWITCH_NOTICE_MS] 后自动消退（新容器起播是异步的：
     * `restorePlayHistory` 内含 2s 延迟 seek，用上界时长覆盖该窗口）。
     */
    private fun requestLayoutModeSwitch(targetMode: Int) {
        layoutSwitching = true
        binding.root.post {
            val switched = switchLayoutMode(targetMode)
            if (!switched) {
                layoutSwitching = false
                return@post
            }
            binding.root.postDelayed({ layoutSwitching = false }, LAYOUT_SWITCH_NOTICE_MS)
        }
    }

    /**
     * K6/W3：跨影片切换上一部/下一部（用户反馈①②）
     * 优先级：①书源播放列表队列（switchToBookFromList，内部含边界 toast）
     *        ②订阅源文章列表（switchToArticle，文章数据已切换 → 立即 bindLegacyInfo 刷新信息区）
     *        ③订阅源集数模式（rssArticles 空）→ 无跨文章上下文，按钮已隐藏
     */
    private fun switchLegacyFilm(offset: Int) {
        // add-dlna-cast REQ-08：投屏中切"上一部/下一部"先终止会话再放行
        endCastForLocalSwitch()
        val current = VideoPlay.book?.bookUrl
        val articles = VideoPlay.rssArticles
        if (current != null && VideoPlaylistHolder.containsBookUrl(current)
            && VideoPlaylistHolder.neighborOf(current, offset) != null
        ) {
            VideoPlay.switchToBookFromList(offset, playerView.getCurrentPlayer())
            return
        }
        // video-regression-fix-0906 AD-04 修订（整体考虑）：书源无跨影片邻居时降级集内切换
        // （上/下一集），与沉浸式上滑降级语义一致；越界由 upDurIndex 内部 toast
        if (VideoPlay.book != null) {
            val eps = VideoPlay.episodes
            val targetIdx = VideoPlay.chapterInVolumeIndex + offset
            if (!eps.isNullOrEmpty() && targetIdx >= 0 && targetIdx < eps.size) {
                val stdPlayer = playerView.getCurrentPlayer() as? StandardGSYVideoPlayer
                if (stdPlayer != null) {
                    VideoPlay.upDurIndex(offset, stdPlayer)
                    return
                }
            }
            toastOnUi(if (offset > 0) "已是最后一个视频" else "已到开头")
            return
        }
        if (!articles.isNullOrEmpty()) {
            val target = VideoPlay.rssArticleIndex + offset
            if (target in articles.indices) {
                VideoPlay.switchToArticle(target, playerView)
                // 文章元数据（title/image/description）已同步切换，立即刷新信息区
                bindLegacyInfo()
            } else {
                toastOnUi(if (offset > 0) "已是最后一个" else "已是第一个")
            }
        } else {
            toastOnUi(if (offset > 0) "暂无下一部" else "暂无上一部")
        }
    }

    /**
     * K6/W3：「上一部/下一部」入口可见性（用户反馈①②）
     * - 书源：VideoPlaylistHolder 队列有邻居才显示
     * - 订阅源文章模式：列表索引范围内显示
     * - 订阅源集数模式/单URL：隐藏
     */
    private fun upNextFilmVisible() {
        if (useViewPagerMode) {
            binding.actionPrev.gone()
            binding.actionNext.gone()
            return
        }
        val current = VideoPlay.book?.bookUrl
        val hasPrev: Boolean
        val hasNext: Boolean
        if (VideoPlay.book != null || VideoPlaylistHolder.containsBookUrl(current)) {
            // video-regression-fix-0906 AD-04 修订（整体考虑）：书源跨影片邻居或集内邻居任一存在即显示
            // （集内邻居=上一集/下一集，与沉浸式上滑降级语义一致）
            val crossPrev = VideoPlaylistHolder.neighborOf(current, -1) != null
            val crossNext = VideoPlaylistHolder.neighborOf(current, +1) != null
            val eps = VideoPlay.episodes
            val inPrev = !eps.isNullOrEmpty() && VideoPlay.chapterInVolumeIndex - 1 >= 0
            val inNext = !eps.isNullOrEmpty() && VideoPlay.chapterInVolumeIndex + 1 < eps.size
            hasPrev = crossPrev || inPrev
            hasNext = crossNext || inNext
        } else if (!VideoPlay.rssArticles.isNullOrEmpty()) {
            hasPrev = VideoPlay.rssArticleIndex > 0
            hasNext = VideoPlay.rssArticleIndex < VideoPlay.rssArticles!!.size - 1
        } else {
            hasPrev = false
            hasNext = false
        }
        binding.actionPrev.visibility = if (hasPrev) View.VISIBLE else View.GONE
        binding.actionNext.visibility = if (hasNext) View.VISIBLE else View.GONE
    }

    /**
     * video-playlist-continuity：页面落点统一处理（仅在 SCROLL_STATE_IDLE 时调用）
     *
     * 快速滑动防错乱：滑动过程中 onPageSelected 的中间页不再立即写索引/改标题/触发切换，
     * 防止 1) 中间页污染 VideoPlay 索引与标题；2) 快速越过末集时占位页提前触发跨影片切换，
     * 数据集崩缩导致 ViewPager 页面被强拽、标题与内容错乱。
     */
    private fun handlePageSelected(position: Int) {
        // add-dlna-cast REQ-08：投屏中滑动切文章/切集先终止会话再放行
        endCastForLocalSwitch()
        // 旧 Fragment 暂停
        currentFragment?.deactivatePlayer()
        // video-booksource-align-rss AD-01：书源占位页/集数索引映射分支删除（单页化后
        // ViewPager 恒 1 页无滑动，跨影片切换走手势层 switchToBookFromList + 显式激活链）
        // 根据数据源更新索引（文章模式 vs 集数模式），
        // 并同步底部集数/线路列表选中态（停稳后落点集必须高亮跟随）
        when {
            !VideoPlay.rssArticles.isNullOrEmpty() -> {
                VideoPlay.rssArticleIndex = position
                // 文章模式集数/线路选择器由 UP_VIDEO_INFO 事件整体重建，此处无需刷新
            }
            VideoPlay.book != null -> {
                // 书源单页：position 恒 0，集索引权威链为 initSource/playBookEpisode，不映射
                upEpisodesView()
            }
            else -> {
                VideoPlay.rssEpisodeIndex = position
                upRssEpisodesView()
            }
        }
        // 获取新 Fragment
        val fragment = getVideoFragment(position)
        currentFragment = fragment
        // 激活播放（playerView 可能未就绪，由 onFragmentViewReady 兜底）
        if (fragment?.playerView != null) {
            fragment.activatePlayer()
        }
        // 更新标题（适配文章模式/集数模式/书源单页模式）
        composeTitle = when {
            !VideoPlay.rssArticles.isNullOrEmpty() ->
                VideoPlay.rssArticles?.getOrNull(position)?.title ?: ""
            VideoPlay.book != null ->
                VideoPlay.displayEpisodeTitle(VideoPlay.episodes?.getOrNull(VideoPlay.chapterInVolumeIndex)?.title)
            !VideoPlay.rssEpisodes.isNullOrEmpty() ->
                VideoPlay.rssEpisodes?.getOrNull(position)?.title ?: VideoPlay.videoTitle ?: ""
            else -> VideoPlay.videoTitle ?: ""
        }
        // 左下角标题同步：滑动停稳后当前 Fragment 的 tv_video_title 必须与头部标题一致
        currentFragment?.updateVideoTitle(composeTitle)
        // 阶段8 F9：滑到最后一个文章时触发分页加载
        val articles = VideoPlay.rssArticles
        if (!articles.isNullOrEmpty() && position == articles.size - 1) {
            VideoPlay.loadMoreArticles()
        }
    }

    /**
     * R3 沉浸竖滑风格：Fragment 视图就绪回调
     *
     * VideoFragment.onViewCreated 中调用，确保 playerView 已初始化后再激活播放。
     * 解决 ViewPager2 创建 Fragment 异步时序问题：onPageSelected 可能在 Fragment 视图创建前触发。
     */
    fun onFragmentViewReady(fragment: VideoFragment, position: Int) {
        if (!useViewPagerMode) return
        if (position == binding.viewPager.currentItem && currentFragment == null) {
            // 首次就绪：激活播放
            currentFragment = fragment
            fragment.activatePlayer()
        } else if (position == binding.viewPager.currentItem) {
            // 当前页 Fragment 重建（如回收后恢复）：也需要激活播放
            // Bug修复：原代码只设置 currentFragment 不调用 activatePlayer，
            // 导致 onPageSelected 在 Fragment 视图创建前触发时（playerView=null 跳过 activatePlayer），
            // onFragmentViewReady 兜底也不激活播放，视频永远不播放
            currentFragment = fragment
            fragment.activatePlayer()
        }
        // 非当前页 Fragment 就绪：不做操作，等 onPageSelected 触发
    }

    /**
     * R3 沉浸竖滑风格：获取指定位置的 VideoFragment
     */
    private fun getVideoFragment(position: Int): VideoFragment? {
        return supportFragmentManager.findFragmentByTag("f$position") as? VideoFragment
    }

    /**
     * video-booksource-align-rss AD-02/AD-05：垂直滑动统一入口（书源 + §12.6 RSS SERIES）
     *
     * VideoFragment 手势层检测到垂直 fling 时回调（ViewPager 已禁滑的场景）。
     * 上滑(velocityY<0)=下一集/下一影片，下滑=上一集/上一影片；具体语义由
     * `VideoPlay.dispatchVerticalSwitch` 按会话模式分派（FEED=换作品 / SERIES=切本剧集数）。
     */
    fun onBookVerticalFling(velocityY: Float) {
        // 锁定态不响应上下滑切集/换片（P-01 的补强：手势层与 ViewPager 两条路都要挡住）
        if (isPlayerLocked) return
        if (!useViewPagerMode) return
        // 书源与「有集数上下文的订阅源」都可能走到这里；两者都没有则无事可做
        if (VideoPlay.book == null && VideoPlay.rssArticles.isNullOrEmpty() &&
            VideoPlay.rssEpisodes.isNullOrEmpty()
        ) return
        // add-dlna-cast REQ-08：投屏中竖滑切影片先终止会话再放行
        endCastForLocalSwitch()
        // video-regression-fix-0906 AD-04：播放器未就绪时 toast 明示，不再静默无反应
        val player = currentFragment?.playerView?.currentPlayer ?: run {
            splitties.init.appCtx.toastOnUi("播放器尚未就绪，请稍候再滑动")
            return
        }
        if (velocityY < 0) {
            // §12.3：按会话模式分派（FEED=下一部 / SERIES=下一集 / SINGLE=提示）
            VideoPlay.dispatchVerticalSwitch(+1, player)
        } else {
            VideoPlay.dispatchVerticalSwitch(-1, player)
        }
    }

    /**
     * R3 沉浸竖滑风格：线路切换后更新 ViewPager2
     */
    fun onRssRouteChangedForViewPager() {
        // 先归位到 0 再 notify：若先 notify，ViewPager2 同步期间 currentItem 可能仍指向
        // 已收缩数据之外的旧位置，预取帧校验越界（与 ARTICLES_LOADED 越界插入同类风险）
        binding.viewPager.setCurrentItem(0, false)
        videoPagerAdapter?.notifyDataSetChanged()
    }

    private fun initView() {
        if (isViewInitialized) {
            // onNewIntent 重初始化时已初始化过，避免重复注册 ViewModel 观察者
            return
        }
        isViewInitialized = true
        viewModel.upStarMenuData.observe(this) { upStarMenu() }
        binding.root.setBackgroundColor(backgroundColor)
        applyInfoCardStyle()
        initLegacySplitUI()
        // P0-1: 统一 ViewPager2 模式，旧版 UI 初始化全部移除
        // Fragment 自行管理播放器和控件，设置面板由 VideoSettingsPanel 提供
        // 返回按钮由 Compose 顶栏 initComposeTopBar 的 onNavClick 直接委托 onBackPressedDispatcher
    }

    /**
     * 2026-11-26 竞品式重做：信息区**不再套卡片圆角框**（用户反馈"顶部图片区域非要包一个框"）。
     *
     * 背景保持页面底色，仅靠 `data` / `chapters_container` 各自的 16dp 外边距形成留白；
     * 历史版本在此处给两块加卡片底色与内边距，既造成双层边距、又让选集贴边，故移除。
     * 同时清理可能残留的旧背景/内边距（切布局、换主题后重入）。
     */
    private fun applyInfoCardStyle() {
        binding.legacyHeader.background = null
        binding.legacyHeader.setPadding(0, 0, 0, 0)
        binding.data.background = null
        binding.data.setPadding(0, 0, 0, 0)
        binding.chaptersContainer.background = null
        binding.chaptersContainer.setPadding(0, 0, 0, 0)
    }

    /**
     * 2026-11-26 竞品式上下分屏：
     * - 18dp 手柄按住上下拖动，实时改播放区高度（可用高 22%~50%，下限另保 96dp）
     * - 信息头设限高，保证下方 weight=1 的选集网格永远留有空间
     */
    private fun initLegacySplitUI() {
        val density = resources.displayMetrics.density
        // 短杠配色取主题主文字色（K1 token，不写字面色值）：白底黑杠 / 夜间白杠都可见
        val barColor = ThemeStore.textColorPrimary(this)
        binding.splitHandleBar.background = UiCorner.opaqueRounded(barColor, 2.5f * density)
        binding.splitHandle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    splitDragStartHeight = binding.playerSlot.height
                    splitDragStartRawY = event.rawY
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    applyPlayerSlotHeight(
                        splitDragStartHeight + (event.rawY - splitDragStartRawY).toInt()
                    )
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // 用户手动调过比例：之后 onPrepared 不再按视频比例覆盖（切集沿用用户高度）
                    if (binding.playerSlot.height != splitDragStartHeight) {
                        userAdjustedSplit = true
                    }
                    true
                }

                else -> false
            }
        }
        binding.legacyContainer.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            updateHeaderMaxHeight()
            // 可用高变化（顶栏/投屏条显隐、全屏返回）时，未被用户调整过则按新可用高重新夹取
            if (!userAdjustedSplit && bottom != oldBottom) {
                applyPlayerSlotHeight(binding.playerSlot.height)
            }
        }
    }

    /**
     * 把播放区高度夹到 [可用高 22%, 上限] 后应用（下限另保 96dp）。
     *
     * 2026-11-26 用户诉求：手柄要能一路拖到「最下方按钮区上方」，把详情/选集整块遮掉，
     * 因此上限不再是 50%，而是 `可用高 - 手柄 - 底部按钮区`；到达该区间后信息头与选集区
     * 一并收起（只留手柄与按钮），拖回去再恢复。
     */
    private fun applyPlayerSlotHeight(target: Int) {
        if (target <= 0) return
        val density = resources.displayMetrics.density
        val available = binding.legacyContainer.height.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val handleHeight = binding.splitHandle.height.takeIf { it > 0 } ?: (28 * density).toInt()
        val actionsHeight = binding.legacyActions.height.takeIf { it > 0 } ?: (52 * density).toInt()
        val maxPlayer = (available - handleHeight - actionsHeight).coerceAtLeast(0)
        var height = clampDragPlayerHeight(
            targetHeight = target,
            availableHeight = available,
            minAbsolutePx = (96 * density).toInt(),
            maxLimitPx = maxPlayer,
        )
        // 剩余空间放不下「选集头 + 两行格子」时收起信息区，并把画面补满到按钮区上方（不留空白）；
        // 恢复阈值额外 +48dp 形成滞回，避免在临界点反复闪烁。
        val barHeight = binding.legacyEpisodeBar.height.takeIf { it > 0 } ?: (34 * density).toInt()
        val minGridPx = (84 * density).toInt()
        val collapseThreshold = barHeight + minGridPx
        val expandThreshold = collapseThreshold + (48 * density).toInt()
        val remaining = available - height - handleHeight - actionsHeight
        val collapse = if (splitContentCollapsed) {
            remaining < expandThreshold
        } else {
            remaining < collapseThreshold
        }
        if (collapse) height = maxPlayer.coerceAtLeast(height)
        val lp = binding.playerSlot.layoutParams
        if (lp.height != height) {
            lp.height = height
            binding.playerSlot.layoutParams = lp
        }
        // 播放器本体同步高度：player_slot 固定高后若子视图仍是旧高度，缩小时画面会被裁、放大时留黑块。
        // 这里只改容器高度，画面仍由 GSY 按片源比例居中/适配渲染，不做拉伸。
        val playerLp = binding.playerView.layoutParams
        if (playerLp.height != height) {
            playerLp.height = height
            binding.playerView.layoutParams = playerLp
        }
        if (collapse != splitContentCollapsed) {
            splitContentCollapsed = collapse
            val visibility = if (collapse) View.GONE else View.VISIBLE
            binding.headerScroll.visibility = visibility
            binding.legacyEpisodeBar.visibility = visibility
            binding.legacyEpisodeHost.visibility = visibility
        }
        // 播放区变化后剩余高变了，信息头限高同步刷新
        updateHeaderMaxHeight()
    }

    /**
     * 信息头限高：min(45% 可用高, 可用高 - 播放区 - 手柄 - 选集头 - 底部操作栏 - 两行格子 84dp)。
     *
     * 必须扣除播放区与各固定块：否则播放区 + 头部会超过可用高，把选集网格压成 0。
     * 播放区已占满（信息区被收起）时限高归 0。
     */
    private fun updateHeaderMaxHeight() {
        val available = binding.legacyContainer.height
        if (available <= 0) return
        val density = resources.displayMetrics.density
        val playerHeight = binding.playerSlot.height
        val handleHeight = binding.splitHandle.height.takeIf { it > 0 } ?: (28 * density).toInt()
        val barHeight = binding.legacyEpisodeBar.height.takeIf { it > 0 } ?: (34 * density).toInt()
        val actionsHeight = binding.legacyActions.height.takeIf { it > 0 } ?: (52 * density).toInt()
        val minGridPx = (84 * density).toInt()
        val max = if (splitContentCollapsed) {
            0
        } else {
            minOf(
                (available * 0.45f).toInt(),
                available - playerHeight - handleHeight - barHeight - actionsHeight - minGridPx
            )
        }
        binding.headerScroll.maxHeight = max.coerceAtLeast(0)
    }

    /** 2026-11-26 简介展开/收起（默认 [introCollapsedLines] 行省略，点击切换）。 */
    private fun toggleIntroExpanded() {
        if (introTextView.text.isNullOrBlank()) return
        introExpanded = !introExpanded
        introTextView.maxLines = if (introExpanded) Int.MAX_VALUE else introCollapsedLines
        introTextView.ellipsize = if (introExpanded) null else TextUtils.TruncateAt.END
        introTextView.scrollTo(0, 0)
        binding.tvIntroContainer.requestLayout()
    }

    /**
     * Compose 顶栏（L-D9 S5 改造）：GlassTopAppBar + 自定义/刷新/收藏图标按钮 + MoreVert 下拉菜单
     *
     * - 标题：composeTitle 状态驱动（VIDEO_SUB_TITLE / UP_VIDEO_INFO / onPageSelected 更新）
     * - 全屏显隐：toggleFullScreen() 通过 binding.composeTopBar.gone()/visible() 控制
     * - 返回按钮：直接委托 onBackPressedDispatcher（全屏退出全屏，非全屏 finish）
     */
    private fun initComposeTopBar() {
        composeTitle = VideoPlay.videoTitle ?: ""
        updateSourceDependentMenu()
        binding.composeTopBar.setContent {
            LegadoTheme {
                GlassTopAppBar(
                    title = composeTitle,
                    navIcon = Icons.AutoMirrored.Filled.ArrowBack,
                    onNavClick = { onBackPressedDispatcher.onBackPressed() },
                    actions = {
                        if (showCustomBtn) {
                            IconButton(onClick = { clickCustomButton() }) {
                                Icon(
                                    imageVector = Icons.Filled.Tune,
                                    contentDescription = getString(R.string.custom_button)
                                )
                            }
                        }
                        if (showRefresh) {
                            IconButton(onClick = {
                                // CT-02：先失效当前集解析缓存，再重建页面（否则仍复用失效地址）
                                VideoPlay.invalidateChapterSource()
                                recreate()
                            }) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = getString(R.string.refresh)
                                )
                            }
                        }
                        if (starVisible) {
                            IconButton(onClick = { onFragmentStarClicked() }) {
                                Icon(
                                    imageVector = if (starChecked) Icons.Filled.Star else Icons.Filled.StarBorder,
                                    contentDescription = getString(R.string.favorite)
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Filled.MoreVert,
                                    contentDescription = getString(R.string.more)
                                )
                            }
                            AppDropdownMenu(
                                expanded = menuExpanded,
                                onDismiss = { menuExpanded = false },
                                actions = buildMenuActions()
                            )
                        }
                    },
                    // F182（2026-09-21）：布局切换过渡反馈——状态类第二行必须走 secondRow
                    //（F317：subtitle 槽在固定栏高下会被裁掉不可见）
                    secondRow = when {
                        layoutSwitching -> {
                            {
                                Text(
                                    text = getString(R.string.video_layout_switching),
                                    color = AppUiTokens.settingPalette().accent,
                                    fontSize = MaterialTheme.typography.labelMedium.fontSize,
                                    // 第二行无内建内边距（GlassTopAppBar 只给标题行加），
                                    // 留 16dp 与标题左缘对齐，否则文字会贴屏边
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp)
                                )
                            }
                        }

                        else -> null
                    }
                )
            }
        }
    }

    /**
     * 源相关菜单项可见性（源初始化完成/编辑返回后刷新）
     */
    private fun updateSourceDependentMenu() {
        showCustomBtn = (VideoPlay.source as? BookSource)?.customButton == true
        // video-cache-and-multiep AD-08：刷新按"能力"而非源类型——订阅源文章会话与
        // 书源章节会话都能重新采集，故两者均显示刷新
        showRefresh = shouldShowRefresh(
            sourceIsRss = VideoPlay.source is RssSource,
            sourceIsBookSource = VideoPlay.source is BookSource,
            hasBook = VideoPlay.book != null,
        )
        showLogin = !VideoPlay.source?.loginUrl.isNullOrBlank()
        showChangeSource = (RssSearchSourceHolder.articles?.size ?: 0) > 1
    }

    /**
     * 下拉菜单数据驱动（迁移自 video_play.xml + onCompatOptionsItemSelected）
     */
    private fun buildMenuActions(): List<MenuAction> {
        val actions = mutableListOf<MenuAction>()
        // 浮窗播放
        actions += MenuAction(
            icon = Icons.Filled.PictureInPicture,
            title = getString(R.string.float_window),
            onClick = { startFloatingWindow() }
        )
        // 投屏（add-dlna-cast REQ-01）：受「启用投屏功能」与"有播放地址"双重门控
        if (DlnaCastManager.isEntryAvailable()) {
            actions += MenuAction(
                icon = Icons.Filled.Cast,
                title = getString(R.string.dlna_cast),
                onClick = { openCastPanel() }
            )
        }
        // 登录（源配置了登录地址才显示）
        if (showLogin) {
            actions += MenuAction(
                icon = Icons.Filled.Login,
                title = getString(R.string.login),
                onClick = { openSourceLogin() }
            )
        }
        // 复制播放地址
        actions += MenuAction(
            icon = Icons.Filled.ContentCopy,
            title = getString(R.string.copy_play_url),
            onClick = { copyVideoUrl() }
        )
        // 浏览器打开
        actions += MenuAction(
            icon = Icons.Filled.OpenInBrowser,
            title = getString(R.string.open_in_browser),
            onClick = { openVideoInBrowser() }
        )
        // 其他播放器打开
        actions += MenuAction(
            icon = Icons.Filled.Movie,
            title = getString(R.string.open_other_video_player),
            onClick = { openInOtherPlayer() }
        )
        // 换源（搜索结果多源场景显示）
        if (showChangeSource) {
            actions += MenuAction(
                icon = Icons.Filled.SwapVert,
                title = getString(R.string.change_source),
                onClick = { showDialogFragment(ChangeRssArticleSourceDialog()) }
            )
        }
        // 编辑书源
        actions += MenuAction(
            icon = Icons.Filled.Edit,
            title = getString(R.string.edit_book_source),
            onClick = { editSource() }
        )
        // 播放统计（R-NS-46，只读浮层，默认关）
        actions += MenuAction(
            icon = Icons.Filled.Speed,
            title = "播放统计",
            onClick = { toggleStatsOverlay() }
        )
        // 日志
        actions += MenuAction(
            icon = Icons.Filled.Info,
            title = getString(R.string.log),
            onClick = { showDialogFragment<AppLogDialog>() }
        )
        return actions
    }

    /**
     * R-NS-46：切换播放统计浮层（只读，默认关）。
     *
     * 懒创建后挂到 Activity 内容根视图（`android.R.id.content` 恒为 FrameLayout，不依赖 `activity_video_player.xml` 结构，
     * 满足「禁止重排布局」约束）。切集/换播放器由浮层内 `sessionToken` 代次自动作废旧帧。
     */
    private fun toggleStatsOverlay() {
        val host = findViewById<FrameLayout>(android.R.id.content) ?: return
        val overlay = statsOverlay ?: PlayerStatisticsOverlay(this).also {
            host.addView(
                it,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            statsOverlay = it
        }
        if (overlay.isShowing) {
            overlay.hide()
            return
        }
        overlay.bind(binding.playerView, PlayerStatsSource { readCurrentPlayerStats() })
        overlay.show()
    }

    /**
     * 读取当前播放器只读快照（R3.1）。
     *
     * 数据链：`VideoPlayer` → `ExoVideoManager` → `Exo2MediaPlayer.exoPlayerInstance`（internal，同模块可访问）→
     * ExoPlayer 公共 API。渲染帧/丢帧当前链路未导出（`Exo2MediaPlayer` 无公开访问器，追加访问器属跨窗口范围）⇒
     * 返回 -1 由浮层显示「—」，不伪造数据。全程 runCatching，任何异常都不影响播放。
     */
    private fun readCurrentPlayerStats(): PlayerStats {
        val exo = runCatching {
            // 访问链（GSY 11.3.0 实测）：ExoVideoManager.player 是 IPlayerManager → ExoPlayerManager.getMediaPlayer()
            // → Exo2MediaPlayer.exoPlayerInstance。不能直接强转 manager.player（那是 IPlayerManager，非 MediaPlayer）。
            val manager = binding.playerView.getGSYVideoManager()
            val playerManager = manager.player as? ExoPlayerManager
            (playerManager?.getMediaPlayer() as? Exo2MediaPlayer)?.exoPlayerInstance
        }.getOrNull() ?: return PlayerStats(available = false)
        val token = System.identityHashCode(exo)
        return runCatching {
            val stateText = when (exo.playbackState) {
                Player.STATE_IDLE -> "空闲"
                Player.STATE_BUFFERING -> "缓冲中"
                Player.STATE_READY -> if (exo.isPlaying) "播放中" else "暂停"
                Player.STATE_ENDED -> "已结束"
                else -> "未知"
            }
            var decoder = ""
            var bitrateKbps = 0
            var width = 0
            var height = 0
            exo.currentTracks.groups.forEach { group ->
                if (group.type == C.TRACK_TYPE_VIDEO && group.isSupported) {
                    val format = group.getTrackFormat(0)
                    decoder = format.codecs ?: format.sampleMimeType ?: ""
                    bitrateKbps = if (format.bitrate > 0) format.bitrate / 1000 else 0
                    if (format.width > 0 && format.height > 0) {
                        width = format.width
                        height = format.height
                    }
                }
            }
            val size = exo.videoSize
            if (size.width > 0 && size.height > 0) {
                width = size.width
                height = size.height
            }
            val bufferMs = (exo.bufferedPosition - exo.currentPosition).coerceAtLeast(0L)
            PlayerStats(
                sessionToken = token,
                available = true,
                state = stateText,
                decoder = decoder,
                bitrateKbps = bitrateKbps,
                bufferMs = bufferMs,
                renderedFrames = -1L,
                droppedFrames = -1L,
                videoWidth = width,
                videoHeight = height
            )
        }.getOrElse { PlayerStats(sessionToken = token, available = false) }
    }

    // ==================== 下拉菜单动作实现（迁移自 onCompatOptionsItemSelected） ====================

    private fun clickCustomButton() {
        (VideoPlay.source as? BookSource)?.let { source ->
            VideoPlay.book?.let { book ->
                SourceCallBack.callBackBtn(
                    this,
                    SourceCallBack.CLICK_CUSTOM_BUTTON,
                    source,
                    book,
                    VideoPlay.chapter,
                    BookType.video
                )
            }
        }
    }

    private fun openSourceLogin() {
        VideoPlay.source?.let { s ->
            when (s) {
                is BookSource -> startActivity<SourceLoginActivity> {
                    putExtra("bookType", BookType.video)
                }
                is RssSource -> startActivity<SourceLoginActivity> {
                    putExtra("type", "rssSource")
                    putExtra("key", s.getKey())
                }
            }
        }
    }

    /**
     * add-dlna-cast REQ-01 / REQ-03：打开投屏面板。
     *
     * 顺序：先拉起投屏前台服务（承载发现 / 代理 / 轮询的保活），再展示设备面板。
     * 若已有会话在跑，面板因"状态唯一来源"（[DlnaCastManager.state]）会直接落到控制态，
     * 而不是重新发现设备（REQ-03 Scenario「投屏中重新打开面板」）。
     */
    private fun openCastPanel() {
        if (VideoPlay.videoUrl.isNullOrBlank()) {
            toastOnUi(getString(R.string.video_no_play_url))
            return
        }
        DlnaCastService.start(this)
        showDialogFragment(DlnaCastDialog())
    }

    /**
     * add-dlna-cast REQ-08 / AD-07：切集/换线路/换文章等本地切换的前置拦截。
     *
     * 投屏会话存活（CASTING 或 CONNECTING）时：先终止会话（Stop 下发 + 代理注销 +
     * 服务停止），再放行本地切换，并回到投屏面板供用户重新点投屏（不做静默续投）。
     *
     * @return true 表示终止了一个投屏会话
     */
    private fun endCastForLocalSwitch(): Boolean {
        if (!DlnaCastManager.isSessionBusy()) return false
        DlnaCastManager.stopByUser()
        toastOnUi(getString(R.string.dlna_stopped_local_paused))
        openCastPanel()
        return true
    }

    private fun copyVideoUrl() {
        val url = VideoPlay.videoUrl
        if (url.isNullOrBlank()) {
            this.toastOnUi(getString(R.string.video_no_play_url))
            return
        }
        VideoPlay.book?.let {
            SourceCallBack.callBackBtn(
                this,
                SourceCallBack.CLICK_COPY_PLAY_URL,
                VideoPlay.source as? BookSource,
                it,
                VideoPlay.chapter,
                BookType.video,
                url
            ) {
                sendToClip(url)
            }
        }
    }

    private fun openVideoInBrowser() {
        // 浏览器打开：优先用视频URL，其次用 RSS 文章链接
        val url = VideoPlay.videoUrl
            ?: VideoPlay.rssArticles?.getOrNull(VideoPlay.rssArticleIndex)?.link
        if (url.isNullOrBlank()) {
            this.toastOnUi(getString(R.string.video_no_available_url))
        } else {
            openUrl(url)
        }
    }

    private fun openInOtherPlayer() {
        val url = VideoPlay.videoUrl
        if (url.isNullOrBlank()) {
            this.toastOnUi(getString(R.string.video_no_play_url))
            return
        }
        // Android 7+ 禁止把 `file://` 经 Intent 外发（StrictMode ⇒ FileUriExposedException 崩溃，
        // 2026-10-22 真机铁证）。本地文件一律换 FileProvider 的 content:// + 读权限授予；
        // 转换失败（路径不在 file_paths 声明范围等）时明确提示，而不是以崩溃收场。
        val localFile = VideoExternalOpenPolicy.localFileOf(url)
        val data = if (localFile != null) {
            kotlin.runCatching {
                FileProvider.getUriForFile(this, AppConst.authority, localFile)
            }.onFailure {
                AppLog.put("本地视频外部播放失败：无法转为 content URI", it)
            }.getOrNull() ?: run {
                toastOnUi(getString(R.string.video_no_play_url))
                return
            }
        } else {
            url.toUri()
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(data, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        kotlin.runCatching { startActivity(intent) }
            .onFailure {
                AppLog.put("本地视频外部播放失败：未找到可用的播放器", it)
                toastOnUi(getString(R.string.video_no_play_url))
            }
    }

    private fun editSource() {
        VideoPlay.source?.let { s ->
            when (s) {
                is BookSource -> bookSourceEditResult.launch {
                    putExtra("sourceUrl", s.getKey())
                }
                is RssSource -> rssSourceEditResult.launch {
                    putExtra("sourceUrl", s.getKey())
                }
            }
        }
    }

    private fun showBook(book: Book) {
        binding.run {
            showCover(book)
            tvName.text = book.name
            // 篇数公共显示（2026-10-27）：书源播放列表位置与作者同行，避免新增信息区
            val meta = listOfNotNull(
                book.getRealAuthor().takeIf { it.isNotEmpty() },
                bookPlaylistPositionText(book),
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                tvAuthor.visible()
                tvAuthor.text = meta
            } else {
                tvAuthor.gone()
            }
            showBookIntro(book)
        }
    }

    /** 书源播放列表位置「第X篇 · 共Y篇」；无注入列表/单条/未命中时返回 null。 */
    private fun bookPlaylistPositionText(book: Book?): String? {
        val position = VideoPlaylistHolder.positionOf(book?.bookUrl) ?: return null
        return getString(
            R.string.video_playlist_position_article,
            position.first + 1,
            position.second,
        )
    }

    inner class CustomWebViewClient : SilentSslWebViewClient() {
        private val jsStr = getInjectionString
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
        ): Boolean {
            request?.let {
                val uri = it.url
                return when (uri.scheme) {
                    "http", "https" -> false
                    "legado", "yuedu" -> {
                        startActivity<OnLineImportActivity> {
                            data = uri
                        }
                        true
                    }

                    else -> {
                        binding.root.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                            openUrl(uri)
                        }
                        true
                    }
                }
            }
            return true
        }
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            view?.evaluateJavascript(jsStr, null)
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            view?.post {
                binding.tvIntroContainer.requestLayout()
            }
        }
    }

    private fun showBookIntro(book: Book) {
        val intro = book.getDisplayIntro()
        if (intro?.startsWith("<useweb>") == true) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 8) {
                introTextView.text = intro
                return
            }
            val html = intro.substring(8, lastIndex)
            val pooledWebView = this.pooledWebView ?: let{
                val pooledWebView = WebViewPool.acquire(this)
                // crash-hardening AD-02：播放页的嗅探/解析 WebView 属关键会话，CRITICAL 压力下也不回收
                WebViewPool.protect(pooledWebView.id, true)
                val webView = pooledWebView.realWebView
                webView.onResume()
                webView.webViewClient = CustomWebViewClient()
                webView.addJavascriptInterface(WebCacheManager, nameCache)
                VideoPlay.source?.let {
                    webView.addJavascriptInterface(it, nameSource)
                    val webJsExtensions = WebJsExtensions(it, null, webView)
                    webView.addJavascriptInterface(webJsExtensions, nameJava)
                }
                pooledWebView
            }
            val webView = pooledWebView.realWebView
            if (initIntroView || this.pooledWebView == null) {
                initIntroView = false
                this.pooledWebView = pooledWebView
                binding.tvIntroContainer.removeAllViews()
                binding.tvIntroContainer.addView(webView)
            }
            val bookUrl = VideoPlay.book?.bookUrl
                ?.takeIf { it.startsWith("http", true) }
                ?.substringBefore(",")
            webView.loadDataWithBaseURL(bookUrl, html, "text/html", "utf-8", bookUrl)
            return
        }
        if (!initIntroView || pooledWebView != null) {
            destroyWeb()
            binding.tvIntroContainer.removeAllViews()
            binding.tvIntroContainer.addView(introTextView)
        }
        if (intro.isNullOrBlank()) {
            return
        }
        val tvIntro = introTextView
        if (intro.startsWith("<usehtml>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 9) {
                tvIntro.text = intro
                return
            }
            val html = intro.substring(9, lastIndex)
            tvIntro.setHtml(
                html,
                glideImageGetter,
                textViewTagHandler,
                imgOnLongClickListener = {
                    showDialogFragment(PhotoDialog(it, VideoPlay.source?.getKey()))
                },
                imgOnClickListener = {
                    viewModel.onButtonClick(this@VideoPlayerActivity, "info image" , it)
                }
            )
        } else if (intro.startsWith("<md>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 4) {
                tvIntro.text = intro
                return
            }
            val mark = intro.substring(4, lastIndex)
            lifecycleScope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tvIntro.setTextClassifier(TextClassifier.NO_OP)
                }
                val context = this@VideoPlayerActivity
                val markwon: Markwon
                val markdown = withContext(IO) {
                    markwon = Markwon.builder(context)
                        .usePlugin(
                            GlideImagesPlugin.create(
                                Glide.with(context)
                                    .applyDefaultRequestOptions(
                                        RequestOptions()
                                            .override(imgAvailableWidth)
                                            .encodeQuality(88)
                                    )
                            )
                        )
                        .usePlugin(HtmlPlugin.create())
                        .usePlugin(TablePlugin.create(context))
                        .build()
                    markwon.toMarkdown(mark)
                }
                tvIntro.setMarkdown(
                    markwon,
                    markdown,
                    imgOnLongClickListener = { source ->
                        showDialogFragment(PhotoDialog(source, VideoPlay.source?.getKey()))
                    }
                )
            }
        } else {
            tvIntro.text = intro
        }
    }

    private fun showCover(book: Book) {
        binding.ivCover.load(book, false)
    }

    private fun showToc(toc: List<BookChapter>) {
        // 2026-10-25 用户需求（episode-switch-loading-and-legacy-inline）：传统模式选集**直接展开**。
        // 原 AD-01「停用平铺列表、只留『选集 ▾』弹框入口」被本条 MODIFIED 取代：
        // 分组行 + 当前组网格直接内嵌渲染（与弹框共用 EpisodePanelBinder）。
        binding.chaptersContainer.visible()
        binding.chapters.gone()
        upEpisodeLabelPosition(VideoPlay.chapterInVolumeIndex, toc.size)
        bindInlineEpisodePanel(
            titles = toc.map { it.title },
            current = VideoPlay.chapterInVolumeIndex,
            bookEpisodes = toc,
        )
    }

    /**
     * R3 多线路支持：显示线路选择器
     *
     * 复用 binding.volumes（RecyclerView）显示线路列表，与书源卷选择器 UI 一致。
     * 线路数>1时显示线路选择器；线路数==1时隐藏线路选择器只显示集数。
     */
    private fun showRssRoutes(routes: List<RssRoute>) {
        binding.chaptersContainer.visible()
        if (routes.size > 1) {
            // 多线路：显示线路选择器
            binding.volumes.visible()
            val layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
            binding.volumes.layoutManager = layoutManager
            val routeNames = routes.map { it.name }
            val adapter = RssRouteAdapter(routeNames, VideoPlay.rssRouteIndex) { _, index ->
                if (index != VideoPlay.rssRouteIndex) {
                    // add-dlna-cast REQ-08：投屏中换线路先终止会话再放行
                    endCastForLocalSwitch()
                    if (VideoPlay.isNewRoutesMode()) {
                        // 新模式：异步按需采集（switchToRoute 内部处理播放+UI更新）
                        VideoPlay.switchToRoute(index, playerView)
                        upRssRoutesView()
                    } else {
                        // 旧模式：内存切换
                        val episode = VideoPlay.switchRssRoute(index)
                        if (episode != null) {
                            upRssRoutesView()
                            VideoPlay.playRssEpisode(playerView, episode)
                            upRssEpisodesView()
                        }
                    }
                }
            }
            binding.volumes.adapter = adapter
            scrollToDurChapter(binding.volumes, VideoPlay.rssRouteIndex)
        } else {
            // 单线路：隐藏线路选择器
            binding.volumes.gone()
        }
        // 显示当前线路的集数列表
        val episodes = routes.getOrNull(VideoPlay.rssRouteIndex)?.episodes
        if (!episodes.isNullOrEmpty()) {
            binding.chapters.visible()
            showRssEpisodes(episodes)
        } else {
            binding.chapters.gone()
        }
    }

    /**
     * R3 多线路支持：更新线路选择器选中位置
     */
    private fun upRssRoutesView() {
        val routes = VideoPlay.rssRoutes
        if (!routes.isNullOrEmpty() && routes.size > 1) {
            val adapter = binding.volumes.adapter as? RssRouteAdapter
            adapter?.updateSelectedPosition(VideoPlay.rssRouteIndex)
            scrollToDurChapter(binding.volumes, VideoPlay.rssRouteIndex)
            // 更新集数列表
            val episodes = routes.getOrNull(VideoPlay.rssRouteIndex)?.episodes
            if (!episodes.isNullOrEmpty()) {
                showRssEpisodes(episodes)
            }
        }
    }

    /**
     * R1 多集选择播放：显示订阅源多集列表
     *
     * 复用 binding.chapters（RecyclerView），与书源集数列表 UI 一致
     */
    private fun showRssEpisodes(episodes: List<RssEpisode>) {
        binding.tvEpisodeLabel.visible()
        // video-legacy-parity-hls AD-01：订阅源多集同样改分组弹框（与书源同一组件），
        // 停用 RssEpisodeAdapter 平铺渲染（原为 GridLayoutManager 平铺"一大片"）。
        binding.chapters.gone()
        // F183：区块标题补位置计数（与信息区 video_playlist_position_episode 同源同串）
        upEpisodeLabelPosition(VideoPlay.rssEpisodeIndex, episodes.size)
        // 2026-10-25 MODIFIED：订阅源选集同样直接展开（与书源同构，同一个 binder）
        bindInlineEpisodePanel(
            titles = episodes.map { it.title },
            current = VideoPlay.rssEpisodeIndex,
            bookEpisodes = null,
        )
    }

    /**
     * 传统布局内嵌选集面板（2026-10-25 episode-switch-loading-and-legacy-inline C3）。
     *
     * 与选集弹框共用 [EpisodePanelBinder]：分组行 / 5 列网格 / 正序倒序 / 当前集高亮 / 已缓存角标。
     * 单集或无集时不渲染空面板（避免信息区出现无意义空白）。
     *
     * @param bookEpisodes 书源章节（用于异步计算已缓存集角标）；订阅源传 null（无缓存产物）
     */
    private fun bindInlineEpisodePanel(
        titles: List<String>,
        current: Int,
        bookEpisodes: List<BookChapter>?,
    ) {
        if (titles.size <= 1) {
            binding.episodePanel.root.gone()
            return
        }
        binding.episodePanel.root.visible()
        val panel = episodePanelBinder
            ?: EpisodePanelBinder(
                context = this,
                container = binding.episodePanel.root,
                maxGridHeightPx = null, // 内嵌：网格独占剩余高度，由 RecyclerView 自身滚动
                orderToggleOverride = binding.tvEpisodeOrder, // 倒序固定在「选集」标题行
                onSelect = { position -> selectEpisodeAt(position) },
            ).also { episodePanelBinder = it }
        panel.bind(
            titles = titles,
            initialSelection = current,
            showHeader = false, // 外层已有「选集 · 第X集 · 共Y集」标题
            groupRowTopPaddingDp = 4,
            // P-04 / 9.6.4：已知不可播集置灰（订阅源 book 为空 ⇒ 空集，不置灰）
            unsupportedIndexes = UnsupportedEpisodesStore.unsupportedIndexes(
                VideoPlay.book?.bookUrl ?: ""
            ),
        )
        if (bookEpisodes != null) {
            // 缓存角标是 IO 任务（列举缓存目录 + .mp4 名比对），完成后再回主线程刷新
            lifecycleScope.launch {
                val cached = withContext(Dispatchers.IO) {
                    computeCachedEpisodeIndexes(bookEpisodes)
                }
                panel.updateCachedIndexes(cached)
            }
        }
    }

    /**
     * 选集点击统一入口（内嵌面板与弹框共用）。
     *
     * 书源走章节切换 + 重新采集；订阅源走 `playRssEpisode`。投屏中先终止会话再放行。
     */
    private fun selectEpisodeAt(position: Int) {
        val bookEpisodes = VideoPlay.episodes
        if (!bookEpisodes.isNullOrEmpty()) {
            if (position == VideoPlay.chapterInVolumeIndex) return
            endCastForLocalSwitch()
            VideoPlay.chapterInVolumeIndex = position
            VideoPlay.saveRead(0)
            upEpisodesView()
            if (currentFragment?.restartCurrentEpisode() != true) {
                VideoPlay.startPlay(playerView)
            }
            schedulePickerResume()
        } else {
            val episodes = VideoPlay.rssEpisodes ?: return
            if (position == VideoPlay.rssEpisodeIndex) return
            endCastForLocalSwitch()
            VideoPlay.rssEpisodeIndex = position
            if (currentFragment?.restartCurrentEpisode() != true) {
                VideoPlay.playRssEpisode(playerView, episodes[position])
            }
            upRssEpisodesView()
            schedulePickerResume()
        }
    }

    /**
     * 选集切集补播：弹框关闭的焦点丢失会暂停刚起播的播放器（真机：黑屏 + 播放键）。
     * 沉浸式布局的活跃播放器在 [VideoFragment] 内（Activity 的 `playerView` 不是它），
     * 故优先委托 `currentFragment.resumeIfPaused()`；传统布局再走本页 playerView。
     * 短窗口内最多检查 3 次，一旦在播放立即结束；连续切集时旧协程因世代号失效。
     */
    private fun schedulePickerResume() {
        val generation = ++pickerResumeGeneration
        lifecycleScope.launch {
            repeat(3) { attempt ->
                delay(if (attempt == 0) 1_200L else 1_000L)
                if (generation != pickerResumeGeneration || isFinishing || isDestroyed) return@launch
                val playing = runCatching {
                    GSYVideoManager.instance()?.isPlaying() == true
                }.getOrDefault(false)
                if (!needResumeAfterPickerSwitch(switched = true, playerPlaying = playing)) {
                    return@launch
                }
                val fragmentHandled = currentFragment?.ensurePlaying() == true
                if (!fragmentHandled && playerView.currentState == GSYVideoView.CURRENT_STATE_PAUSE) {
                    playerView.startAfterPrepared()
                }
                AppLog.put(
                    "VideoPickerResume: attempt=${attempt + 1} playing=$playing " +
                        "fragmentHandled=$fragmentHandled"
                )
            }
        }
    }

    /**
     * F183（2026-09-21）：选集区块标题的位置计数（「选集 · 第3集 · 共36集」）。
     * 索引越界钳制后再拼串，避免异步列表变更期间出现「第 0 集 / 超出总数」的失真文案。
     *
     * P3（2026-11-25 用户反馈）：标题改为**纯展示**——传统布局选集入口已收敛到页内
     * 内嵌分组面板（[bindInlineEpisodePanel]），点击标题再弹一层列表属重复入口，故去掉点击与箭头。
     * 沉浸式左下角的选集入口不受影响（走 `VideoFragment` 自己的点击链）。
     */
    private fun upEpisodeLabelPosition(episodeIndex: Int, total: Int) {
        if (total <= 0) return
        val safeIndex = episodeIndex.coerceIn(0, total - 1)
        // 2026-11-26：优先用当前集标题里的真实集号（目录可能非 1 起始，如 4..60），取不到回退序号制
        val realNo = VideoPlay.episodes?.getOrNull(safeIndex)?.title
            ?.let { Regex("(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
        val indicator = getString(R.string.video_playlist_position_episode, realNo ?: (safeIndex + 1), total)
        // 2026-11-26：固定选集头右侧进度（原「选集 · …」标题改由 XML 静态「选集」承担）
        binding.tvEpisodeProgress.text = indicator
        binding.tvEpisodeLabel.isClickable = false
        binding.tvEpisodeLabel.setOnClickListener(null)
    }

    /**
     * 当前播放页索引（诊断用：区分 ViewPager2 邻页销毁与当前页销毁）。
     */
    internal fun currentEpisodeIndex(): Int =
        if (useViewPagerMode) binding.viewPager.currentItem else -1

    /**
     * 垂直手势层是否应接管（design §12.6：与 ViewPager2 输入能力严格互补）。
     *
     * VideoFragment 的 onFling / 触摸拦截都以此为准，避免「ViewPager 已禁滑、手势层又放行」
     * 的双重空档导致上滑无任何响应。
     */
    internal fun shouldHandleVerticalFling(): Boolean =
        !isPlayerLocked && useViewPagerMode && !binding.viewPager.isUserInputEnabled

    /**
     * 锁按钮状态同步（VideoFragment.setVideoLocked 回调）。
     *
     * 锁定：竖滑翻页立刻关闭，ViewPager 不再消费上下滑；
     * 解锁：按当前播放模式恢复（SERIES/单页仍禁翻页，FEED 有列表才允许）。
     */
    internal fun onPlayerLockChanged(locked: Boolean) {
        if (isPlayerLocked == locked) return
        isPlayerLocked = locked
        applyPagerInputState()
    }

    /** 按当前模式 + 锁定态刷新 ViewPager 竖滑开关（唯一口径） */
    private fun applyPagerInputState() {
        binding.viewPager.isUserInputEnabled = pagerUserInputEnabled(
            mode = VideoPlay.playbackModeState.mode,
            isSinglePage = VideoPlay.singleUrl || VideoPlay.book != null,
            listSize = VideoPlay.rssArticles?.size ?: 0,
            locked = isPlayerLocked,
        )
    }

    /**
     * 多集选集弹框（video-cache-and-multiep R7 / AD-03）。
     *
     * 书源（目录 `episodes`）与订阅源（`rssEpisodes`）**共用**同一弹框：
     * 顶部第一行分组（1-10 / 11-20 …）+ 组内集数网格，打开即定位当前集。
     * 选择后书源走目录切换、订阅源走 `playRssEpisode`，并刷新页内选集高亮。
     */
    internal fun showEpisodePicker() {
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
        if (!shouldOfferEpisodePicker(bookEpisodes?.size ?: 0, rssEpisodes?.size ?: 0)) return
        // 自动连播推进时高亮必须跟随（真机实证：标题到第 81 集，弹框仍高亮第 74 集）
        val liveIndex = {
            if (!bookEpisodes.isNullOrEmpty()) VideoPlay.chapterInVolumeIndex
            else VideoPlay.rssEpisodeIndex
        }
        // AD-05：已缓存集集合在 IO 线程计算（列举缓存目录 + .mp4 名比对），算完再弹框
        lifecycleScope.launch {
            val cached = withContext(Dispatchers.IO) {
                computeCachedEpisodeIndexes(bookEpisodes)
            }
            showEpisodePickerDialog(titles, currentIndex, liveIndex, cached)
        }
    }

    /**
     * 已缓存集下标（全集下标语义）：书源章节按 `.mp4` 双名比对，订阅源集数不参与（无章节缓存产物）。
     */
    private suspend fun computeCachedEpisodeIndexes(
        bookEpisodes: List<BookChapter>?
    ): Set<Int> = withContext(Dispatchers.IO) {
        val book = VideoPlay.book
        if (book == null || bookEpisodes.isNullOrEmpty()) return@withContext emptySet()
        val sourceVideo = !book.isVideo &&
            (book.getBookSource()?.isVideoSource(book.type) == true)
        val names = BookHelp.getChapterFiles(book)
        CachedChapterResolver.cachedIndexes(
            book = book,
            chapters = bookEpisodes,
            cacheFileNames = names,
            sourceIsVideo = sourceVideo,
        )
    }

    private fun showEpisodePickerDialog(
        titles: List<String>,
        currentIndex: Int,
        liveIndex: () -> Int,
        cachedIndexes: Set<Int>,
    ) {
        val dialog = ChoiceEpisodeDialog(this)
        dialog.initListByTitles(
            titles,
            object : ChoiceEpisodeDialog.OnListItemClickListener {
                override fun onItemClick(position: Int) {
                    // 与内嵌面板共用同一选集入口（书源/订阅源分支与投屏终止逻辑单源）
                    selectEpisodeAt(position)
                }

                override fun finishDialog() = Unit
            },
            currentIndex,
            liveIndex,
            cachedIndexes,
            // P-04 / 9.6.4：弹框与内嵌面板共用同一置灰口径
            UnsupportedEpisodesStore.unsupportedIndexes(VideoPlay.book?.bookUrl ?: ""),
        )
        dialog.show()
    }

    /**
     * R1 多集选择播放：更新订阅源多集列表选中位置
     */
    private fun upRssEpisodesView() {
        val episodes = VideoPlay.rssEpisodes
        if (!episodes.isNullOrEmpty()) {
            // video-legacy-parity-hls AD-01：平铺列表已移除（选集走分组弹框），此处只刷新位置计数
            upEpisodeLabelPosition(VideoPlay.rssEpisodeIndex, episodes.size)
            // 2026-10-25：内嵌面板高亮跟随（切线路/切集后同步）
            episodePanelBinder?.updateSelection(VideoPlay.rssEpisodeIndex)
        }
        // §12.6/§12.9：模式可能已降级（SERIES→SINGLE），翻页能力随之刷新（锁定态同样生效）
        applyPagerInputState()
    }

    private fun showVolumes(volumes: List<BookChapter>) {
        // 书源卷结构 = 线路（video-booksource-multiroute），W2-B3 区块标题
        binding.tvRouteLabel.visible()
        val recyclerView = binding.volumes
        val layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        recyclerView.layoutManager = layoutManager
        val adapter = ChapterAdapter(volumes,VideoPlay.durVolumeIndex, true) { chapter, index ->
            if (index != VideoPlay.durVolumeIndex) {
                // add-dlna-cast REQ-08：投屏中切线路（卷）先终止会话再放行
                endCastForLocalSwitch()
                VideoPlay.durVolumeIndex = index
                VideoPlay.chapterInVolumeIndex = 0
                VideoPlay.upEpisodes()
                // AD-01：平铺列表已移除，切卷后只同步「选集 · 第X集 · 共Y集」计数
                binding.chapters.gone()
                upEpisodeLabelPosition(
                    VideoPlay.chapterInVolumeIndex,
                    VideoPlay.episodes?.size ?: 0
                )
                // 2026-10-25：切卷后集数整体变化 ⇒ 内嵌面板必须重绑（标题/分组/角标全部刷新）
                bindInlineEpisodePanel(
                    titles = VideoPlay.episodes?.map { it.title }.orEmpty(),
                    current = VideoPlay.chapterInVolumeIndex,
                    bookEpisodes = VideoPlay.episodes,
                )
                VideoPlay.saveRead(0)
                upVolumesView()
                VideoPlay.startPlay(playerView)
            }
        }
        recyclerView.adapter = adapter
        scrollToDurChapter(recyclerView, VideoPlay.durVolumeIndex)
    }

    private fun scrollToDurChapter(recyclerView: RecyclerView, index: Int) {
        recyclerView.postDelayed({
            val adapter = recyclerView.adapter as? ChapterAdapter
            adapter?.updateSelectedPosition(index)
            // 2026-11-26：集数定位改在限高信息头内滚动（原 legacy_scroll 已拆分为 header_scroll + 独立网格）
            val scrollContainer = binding.headerScroll
            val targetChild = recyclerView.layoutManager?.findViewByPosition(index)
            if (targetChild != null) {
                scrollContainer.smoothScrollTo(0, offsetInAncestor(targetChild, scrollContainer))
            }
        }, 200)
    }

    /**
     * 计算 [child] 相对于祖先 [ancestor] 的纵向偏移（逐级累加 top 直至命中祖先），
     * 供集数定位时滚动父容器使用（video-source-dual-track AD-04）。
     */
    private fun offsetInAncestor(child: View, ancestor: View): Int {
        var offset = 0
        var current: View? = child
        while (current != null && current !== ancestor) {
            offset += current.top
            current = current.parent as? View
        }
        return offset
    }

    private fun upView() {
        upEpisodesView()
        upVolumesView()
    }

    private fun upEpisodesView() {
        // AD-01：选集平铺已移除 ⇒ 不再滚动列表，仅刷新位置计数
        if (!VideoPlay.episodes.isNullOrEmpty()) {
            upEpisodeLabelPosition(
                VideoPlay.chapterInVolumeIndex,
                VideoPlay.episodes?.size ?: 0
            )
            // 2026-10-25：内嵌面板高亮跟随（切卷/切集后同步）
            episodePanelBinder?.updateSelection(VideoPlay.chapterInVolumeIndex)
        }
    }

    private fun upVolumesView() {
        if (!VideoPlay.volumes.isEmpty()) {
            scrollToDurChapter(binding.volumes, VideoPlay.durVolumeIndex)
        }
    }

    internal fun toggleFullScreen() {
        isFullScreen = !isFullScreen
        toggleSystemBar(!isFullScreen)
        if (isFullScreen) {
            orientation = requestedOrientation
            if (useViewPagerMode) {
                // R3 阶段4：ViewPager2 模式直接旋转 Activity，不使用 GSY startWindowFullscreen
                // 用户需求：根据视频方向选择全屏方向（竖屏视频→竖屏全屏，横屏视频→横屏全屏）
                requestedOrientation = if (VideoPlay.isPortraitVideo) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                // F1 真全屏修复：用 composeTopBar.gone() 替代 supportActionBar?.hide()
                // 根因：supportActionBar?.hide() 只隐藏 ActionBar 内容显示，但顶栏仍占据布局空间，
                // 导致 ViewPager2 高度 = 屏幕高度 - 顶栏高度，playerView 无法铺满全屏。
                // gone() 释放布局空间，ViewPager2 可铺满整个屏幕实现真全屏。
                binding.composeTopBar.gone()
                currentFragment?.onFullScreenChanged(true)
            } else {
                requestedOrientation = if (VideoPlay.isPortraitVideo) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT //竖屏
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE //横屏
                }
                // video-player-dual-layout W2-B1：传统布局全屏同步隐藏 Compose 顶栏（与沉浸式 F1 真全屏一致）
                binding.composeTopBar.gone()
                supportActionBar?.hide()
                // 2026-11-26：隐藏限高信息头 + 分屏手柄 + 固定选集头/网格（GSY 全屏会把播放器移入全屏窗口）
                binding.headerScroll.gone()
                binding.splitHandle.gone()
                binding.legacyEpisodeBar.gone()
                binding.legacyEpisodeHost.gone()
                binding.legacyActions?.gone()
                playerView.startWindowFullscreen(this, false, false)
            }
        } else {
            if (useViewPagerMode) {
                // R3 阶段4：ViewPager2 模式恢复竖屏
                requestedOrientation = orientation
                // F1 真全屏修复：恢复顶栏显示（与 entering 的 gone() 对应）
                binding.composeTopBar.visible()
                supportActionBar?.show()
                currentFragment?.onFullScreenChanged(false)
            } else {
                requestedOrientation = orientation
                // video-player-dual-layout W2-B1：退出全屏恢复顶栏与信息区
                binding.composeTopBar.visible()
                supportActionBar?.show()
                // video-player-dual-layout W3（用户反馈③）：所有源类型统一恢复 data+按钮区
                // （原 book 分支才恢复 data，订阅源全屏返回后信息区/按钮区丢失）
                // 2026-11-26：信息头/分屏手柄/固定选集头与网格同步恢复；播放区占满时保持收起态
                binding.splitHandle.visible()
                if (!splitContentCollapsed) {
                    binding.headerScroll.visible()
                    binding.legacyEpisodeBar.visible()
                    binding.legacyEpisodeHost.visible()
                }
                binding.legacyActions.visible()
                if (VideoPlay.book != null) {
                    binding.chaptersContainer.visible()
                } else {
                    if (!VideoPlay.rssRoutes.isNullOrEmpty() || !VideoPlay.rssEpisodes.isNullOrEmpty()) {
                        // R3 多线路 / R1 多集：退出全屏恢复线路+集数列表
                        binding.chaptersContainer.visible()
                        val routes = VideoPlay.rssRoutes
                        if (!routes.isNullOrEmpty() && routes.size > 1) {
                            binding.volumes.visible()
                        }
                    }
                }
                playerView.postDelayed({
                    playerView.backFromFull(this)
                }, if (VideoPlay.isPortraitVideo) 300 else 0)
                upView()
            }
        }
    }


    @Suppress("DEPRECATION")
    @SuppressLint("SwitchIntDef")
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // video-player-theme-unify：配置变化兜底刷新播放器主题高亮
        applyVideoThemeColors()
        if (isFullScreen) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
            // R3 阶段4：ViewPager2 模式下不自动触发全屏
            // 全屏由用户主动点击全屏按钮或双指拉伸触发，避免设备旋转后反复进入/退出全屏
            if (useViewPagerMode) return
            when (newConfig.orientation) {
                Configuration.ORIENTATION_LANDSCAPE -> {
                    if (!VideoPlay.isPortraitVideo) {
                        toggleFullScreen()
                    }
                }
                Configuration.ORIENTATION_PORTRAIT -> {
                    if (VideoPlay.isPortraitVideo) {
                        toggleFullScreen()
                    }
                }
            }
        }
    }

    /**
     * video-player-theme-unify：刷新所有播放器实例的 View 侧主题高亮。
     * 小屏（Fragment 持有）+ 大屏（lazy playerView）+ 全屏实例全量刷新。
     */
    private fun applyVideoThemeColors() {
        playerView.applyThemeColors()
        currentFragment?.playerView?.applyThemeColors()
        playerView.getFullWindowPlayer()?.applyThemeColors()
    }

    private fun setupPlayerView() {
        val displayMetrics = resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels
        val screenHeight = displayMetrics.heightPixels
        val layoutParams = playerView.layoutParams
        layoutParams.width = screenWidth
        val videoWidth = playerView.currentVideoWidth
        val videoHeight = playerView.currentVideoHeight
        val height = if (videoWidth > 0 && videoHeight > 0) (screenWidth * videoHeight / videoWidth) else (screenWidth * 9 / 16) //默认16:9
        // 8F.4.10：竖屏视频 22%~50% 屏高、横屏保持 16:9（仅 50% 上界）—— 与 onPrepared 回填同口径
        // 2026-11-26：用户拖动过分屏手柄后不再覆盖其高度
        if (!userAdjustedSplit) {
            layoutParams.height = clampPlayerHeight(height, screenHeight, VideoPlay.isPortraitVideo)
        }
        playerView.layoutParams = layoutParams
        playerView.isNeedOrientationUtils = false //关闭自带的屏幕方向控制
        // video-player-dual-layout W2-B1（用户反馈①）：全屏按钮常显并移到倍速按钮之前（底部控制栏右下区域）
        // 仅传统布局的 playerView 实例生效（沉浸式 Fragment 实例不受影响，其全屏走覆盖层 btn_fullscreen）
        runCatching {
            val fsButton: View = playerView.fullscreenButton
            fsButton.visibility = View.VISIBLE
            val bar = fsButton.parent as ViewGroup?
            if (bar != null) {
                val speedBtn: View? = bar.findViewById(R.id.playback_speed)
                if (speedBtn != null) {
                    val speedIndex = bar.indexOfChild(speedBtn)
                    val fsIndex = bar.indexOfChild(fsButton)
                    if (speedIndex in 0 until fsIndex) {
                        bar.removeView(fsButton)
                        bar.addView(fsButton, speedIndex)
                    }
                }
            }
        }
        playerView.fullscreenButton.setOnClickListener { toggleFullScreen() }
        playerView.setBackFromFullScreenListener { toggleFullScreen() }
        // 2026-11-26：播放器高度落定后刷新信息头限高（首次布局时 player_slot 高度还是 0，
        // 若只在容器 bottom 变化时刷新，会把头部上限算大、压掉选集网格）
        playerView.post { updateHeaderMaxHeight() }
        playerView.setVideoAllCallBack(object : GSYSampleCallBack() {
            @SuppressLint("SourceLockedOrientationActivity")
            override fun onPrepared(url: String?, vararg objects: Any?) {
                super.onPrepared(url, *objects)
                playerView.post {
                    val player = playerView.getCurrentPlayer()
                    if (VideoPlay.lockCurScreen &&  !player.getLockCurScreen()) {
                        player.lockTouchLogic()
                    }
                    //根据实际视频比例再次调整
                    val videoWidth = playerView.currentVideoWidth
                    val videoHeight = playerView.currentVideoHeight
                    if (videoWidth > 0 && videoHeight > 0) {
                        val layoutParams = playerView.layoutParams
                        val parentWidth = playerView.width
                        val aspectRatio = videoHeight.toFloat() / videoWidth.toFloat()
                        val isPortraitVideo = if (aspectRatio > 1.2) true else false
                        VideoPlay.isPortraitVideo = isPortraitVideo
                        if (isFullScreen && isPortraitVideo) {
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT //提前进入了全屏，并且默认横屏了，纠正回来
                            return@post
                        }
                        if (VideoPlay.startFull && VideoPlay.autoPlay && !isFullScreen) {
                            toggleFullScreen()
                            return@post
                        }
                        val height = (parentWidth * aspectRatio).toInt()
                        val displayMetrics = resources.displayMetrics
                        val screenHeight = displayMetrics.heightPixels
                        // 8F.4.10：竖屏 22%~50% 屏高；横屏 16:9 仅设 50% 上界（防超高视频顶掉信息区）
                        // 2026-11-26：用户手动拖动过分屏手柄时保持其高度
                        if (!userAdjustedSplit) {
                            layoutParams.height = clampPlayerHeight(height, screenHeight, isPortraitVideo)
                            playerView.layoutParams = layoutParams
                        }
                    }
                }
            }

            override fun onAutoComplete(url: String?, vararg objects: Any?) {
                super.onAutoComplete(url, *objects)
                VideoTrace.event(
                    stage = "ended",
                    "entry" to "activity",
                    "isBook" to (VideoPlay.book != null),
                    "rssIndex" to VideoPlay.rssEpisodeIndex,
                    "chapterInVolumeIndex" to VideoPlay.chapterInVolumeIndex
                )
                // §3.4：统一续播入口（原「书源 upDurIndex / 订阅源手动顺延」双分支已收敛）
                if (VideoPlay.advanceEpisode(playerView, "activity")) {
                    upRssEpisodesView()
                }
            }
        })
    }

    /**
     * L-D9 S5 改造：菜单已迁移至 Compose AppDropdownMenu，原 ActionBar 菜单体系（video_play.xml）
     * 及 onCompatCreateOptionsMenu/onPrepareOptionsMenu/onMenuOpened/onCompatOptionsItemSelected
     * 均已移除。收藏按钮状态改为 Compose 状态驱动（starVisible/starChecked）。
     */
    private fun upStarMenu() {
        val isStarred = VideoPlay.rssStar != null
        // AD-03：可见性单源化——订阅源视频模式恒可见（不再依赖「是否已有记录/收藏」，
        // 修复「首次进入顶栏永不显示收藏按钮」）；书源/单 URL 保持不可见。
        starVisible = VideoPlay.canFavoriteCurrent()
        starChecked = isStarred
        // 三处状态同步：沉浸式悬浮星标 + 传统布局动作区图标
        currentFragment?.updateStarState(isStarred)
        upLegacyStarState()
    }

    /**
     * R3 阶段2：Fragment 收藏按钮点击委托
     *
     * 已收藏 → 弹出 RssFavoritesDialog 编辑
     * 未收藏 → 调用 viewModel.addFavorite 收藏
     */
    fun onFragmentStarClicked() {
        if (VideoPlay.rssStar != null) {
            VideoPlay.rssStar?.let { showDialogFragment(RssFavoritesDialog(it)) }
        } else {
            viewModel.addFavorite {
                VideoPlay.rssStar?.let { showDialogFragment(RssFavoritesDialog(it)) }
            }
        }
    }

    private fun startFloatingWindow() {
        // add-dlna-cast REQ-08 / AD-07：**禁止第二路播放**。
        // 悬浮窗会让本地播放恢复，与正在投屏的那一路叠加 → 流量翻倍 + 声音重叠。
        // 因此先终止投屏会话（含向设备下发 Stop 与代理注销），再走本地播放。
        if (DlnaCastManager.isCastingActive()) {
            DlnaCastManager.stopByUser()
            toastOnUi(getString(R.string.dlna_stopped_local_paused))
        }
        val activePlayer = if (useViewPagerMode) {
            currentFragment?.playerView ?: return
        } else {
            playerView
        }
        // 悬浮窗Bug修复：在启动服务之前先检查 overlay 权限
        // 之前在 VideoPlayService.onStartCommand() 中检查权限，
        // 发现没权限时 stopSelf() 导致服务立即销毁，悬浮窗压根没展示
        if (!Settings.canDrawOverlays(this)) {
            PermissionsCompat.Builder()
                .addPermissions(Permissions.SYSTEM_ALERT_WINDOW)
                .rationale(R.string.float_permission_rationale)
                .onGranted {
                    // 授权成功后重新启动悬浮窗
                    startFloatingWindow()
                }
                .request()
            return
        }
        VideoPlay.savePlayState(activePlayer)
        // 启动悬浮窗服务
        val intent = Intent(this, VideoPlayService::class.java).apply {
            putExtra("isNew", false)
        }
        ContextCompat.startForegroundService(this, intent)
        activePlayer.needDestroy = false
        finish()
    }

    // ==================== R3 阶段5：VideoSettingsPanel 回调实现 ====================

    override fun onRouteChanged(episode: RssEpisode) {
        if (useViewPagerMode) {
            // ViewPager2 模式：重新播放新集
            val pv = currentFragment?.playerView ?: return
            VideoPlay.playRssEpisode(pv, episode)
            if (VideoPlay.rssArticles.isNullOrEmpty()) {
                // 集数模式：更新 adapter + 重置到第一页（旧逻辑）
                onRssRouteChangedForViewPager()
            } else {
                // 文章模式：线路切换不影响 ViewPager2（文章数量不变），只更新当前 Fragment 的集数选择器
                currentFragment?.updateEpisodeSelector()
            }
        } else {
            // Legacy 模式：走旧逻辑
            upRssRoutesView()
            VideoPlay.playRssEpisode(playerView, episode)
            upRssEpisodesView()
        }
    }

    override fun onFloatWindow() {
        startFloatingWindow()
    }

    override fun onEditSource() {
        VideoPlay.source?.let { s ->
            when (s) {
                is BookSource -> bookSourceEditResult.launch {
                    putExtra("sourceUrl", s.getKey())
                }
                is RssSource -> rssSourceEditResult.launch {
                    putExtra("sourceUrl", s.getKey())
                }
            }
        }
    }

    override fun onLog() {
        showDialogFragment<AppLogDialog>()
    }

    /**
     * video-player-dual-layout R7：设置面板（BottomSheet）内切换布局模式 → 容器重建续播（AD-05）
     *
     * F182（2026-09-21）：必须与「更多菜单 → 配置设置（SettingsDialog）」走**同一个**入口
     * `requestLayoutModeSwitch`——本页有两个布局切换入口（浮动⌘设置 BottomSheet / 溢出菜单弹框），
     * 只改一处会导致「一个入口有过渡反馈、另一个没有」的双入口不一致（首轮 s26 假失败真因）。
     */
    override fun onLayoutModeSelected(target: Int) {
        requestLayoutModeSwitch(target)
    }

    /**
     * video-super-resolution B-04：关闭超分 → 重建实例彻底移除 GL 效果链。
     *
     * media3 1.10.1 无 clearVideoEffects；空列表注入同样会保留/激活 GL VideoGraph。
     * 因此按设计先保存进度，再重建 Activity（播放器实例随之重建，效果链自然清空），
     * 新实例按 `VideoPlay` 进度续播。
     */
    override fun onSrRebuildRequested() {
        VideoPlay.saveRead()
        recreate()
    }

    override fun observeLiveBus() {

        // video-player-theme-unify：主题切换不重建（recreateOnThemeChange=false），
        // 主动刷新播放器 View 侧主题高亮（进度条/缓冲/缩略图取 accentColor）
        observeEvent<String>(EventBus.RECREATE) {
            applyVideoThemeColors()
        }

        observeEventSticky<String>(EventBus.VIDEO_SUB_TITLE) {
            // displayEpisodeTitle：书源无语义集名（"正片"/"全集完结"等）回退影片名，订阅源恒等
            val title = VideoPlay.displayEpisodeTitle(it)
            if (useViewPagerMode) {
                composeTitle = title
                // R3 阶段2：同步更新当前 Fragment 的视频标题
                currentFragment?.updateVideoTitle(title)
            } else {
                composeTitle = title
                // video-player-dual-layout W3（用户反馈④）：传统布局信息区随播放就绪刷新
                // （订阅源 title/image/description 分阶段到达：嗅探 setUp → VIDEO_SUB_TITLE，此时刷新信息区）
                if (VideoPlay.book == null) {
                    showRssLegacyInfo()
                    upNextFilmVisible()
                }
            }
        }

        observeEvent<ArrayList<Int>>(EventBus.UP_VIDEO_INFO) {
            AppLog.put("VideoRoutesDiag UP_VIDEO_INFO: viewPager=$useViewPagerMode, articles=${VideoPlay.rssArticles?.size}, routes=${VideoPlay.rssRoutes?.size}, episodes=${VideoPlay.rssEpisodes?.size}, book=${if (VideoPlay.book != null) 1 else 0}")
            // video-live-favorite-fix AD-03：切文章/切线路/切集后收藏状态同步刷新
            // （保证上滑到下一篇直播后星标可见性与实心态立即正确，而非等到下次收藏动作）
            upStarMenu()
            if (useViewPagerMode) {
                // 文章列表模式：文章数量不变，只需更新当前 Fragment 的集数/线路选择器
                if (!VideoPlay.rssArticles.isNullOrEmpty()) {
                    currentFragment?.updateEpisodeSelector()
                    composeTitle = VideoPlay.videoTitle ?: ""
                    return@observeEvent
                }
                // 集数列表模式：增量更新 adapter 数量（避免 notifyDataSetChanged 重建首个 Fragment）
                val newCount = if (VideoPlay.book != null) 1
                    else (VideoPlay.rssEpisodes?.size ?: 1)
                val oldCount = videoPagerAdapter?.itemCount ?: 0
                if (newCount > oldCount) {
                    videoPagerAdapter?.notifyItemRangeInserted(oldCount, newCount - oldCount)
                } else if (newCount < oldCount) {
                    videoPagerAdapter?.notifyItemRangeRemoved(newCount, oldCount - newCount)
                }
                composeTitle = VideoPlay.displayEpisodeTitle(
                    VideoPlay.rssEpisodes?.getOrNull(VideoPlay.rssEpisodeIndex)?.title
                )
                // 集数模式下也更新选择器（集数列表可能变化）
                currentFragment?.updateEpisodeSelector()
                return@observeEvent
            }
            // Legacy 模式：现有逻辑不变
            it.forEach { value ->
                when (value) {
                    1 -> {
                        // R3 多线路支持：优先处理订阅源多线路列表
                        val rssRoutes = VideoPlay.rssRoutes
                        if (!rssRoutes.isNullOrEmpty()) {
                            if (binding.volumes.adapter !is RssRouteAdapter && rssRoutes.size > 1) {
                                showRssRoutes(rssRoutes)
                            } else {
                                upRssRoutesView()
                            }
                        }
                        // R1 多集选择播放：处理订阅源多集（AD-01：选集走分组弹框，平铺容器恒 gone）
                        val rssEpisodes = VideoPlay.rssEpisodes
                        if (VideoPlay.book != null) {
                            // 2026-10-25：书源集数已内嵌展示 ⇒ 自动连播/上下集只同步高亮与计数，
                            // 不再每集重建分组与网格（重绑会在长剧上产生可见卡顿）
                            binding.chaptersContainer.visible()
                            upEpisodesView()
                        } else if (rssEpisodes != null && rssEpisodes.isNotEmpty()) {
                            binding.chaptersContainer.visible()
                            binding.chapters.gone()
                            showRssEpisodes(rssEpisodes)
                        } else {
                            upEpisodesView()
                        }
                        // video-player-dual-layout W3（用户反馈①④）：线路/集数数据异步到达后
                        // 刷新信息区（封面/简介/计数行）与「上一部/下一部」按钮可见性
                        // 2026-10-28 真机修复：书源会话必须走 showBook（作者+篇数），
                        // 否则会被订阅源绑定的集数覆盖 tvAuthor
                        val currentBook = VideoPlay.book
                        if (shouldBindRssLegacyInfo(currentBook != null)) {
                            showRssLegacyInfo()
                        } else {
                            currentBook?.let { showBook(it) }
                        }
                        upNextFilmVisible()
                    }
                }
            }
        }

        // 阶段8 F9：分页加载完成通知，刷新 adapter
        observeEvent<Int>(EventBus.ARTICLES_LOADED) { addedCount ->
            // 修复 IndexOutOfBoundsException（崩溃 20260906 position=40）：
            // loadMoreArticles 先替换 rssArticles（N→N+M）再发事件，此时 itemCount 已是
            // 追加后的 N+M，直接用作 positionStart 属越界插入，导致 RecyclerView 内部
            // 计数膨胀到 N+2M 与真实 itemCount 脱钩，GapWorker 预取帧校验 position 时崩溃。
            // 正确做法：以真实数据反推插入起点（追加前基数 N = 当前总数 - 新增数）
            val adapter = videoPagerAdapter ?: return@observeEvent
            val positionStart = ((VideoPlay.rssArticles?.size ?: 0) - addedCount).coerceAtLeast(0)
            adapter.notifyItemRangeInserted(positionStart, addedCount)
        }

        // video-booksource-align-rss AD-02：书源列表切换影片完成——episodes 已整体切换（initSource 重建）
        // 显式激活链：setCurrentItem(0) 当 currentItem 已在 0 时不会触发 onPageSelected，
        // 必须显式 deactivate（复位 isActivated）→ activate（重新起播），不依赖页面回调
        observeEvent<Int>(EventBus.VIDEO_BOOK_UNIT_SWITCHED) {
            // video-player-dual-layout：传统布局无 Fragment——刷新信息区与「下一部」可见性（R5）
            if (!useViewPagerMode) {
                bindLegacyInfo()
                upNextFilmVisible()
                composeTitle = VideoPlay.displayEpisodeTitle(
                    VideoPlay.episodes?.getOrNull(VideoPlay.chapterInVolumeIndex)?.title
                )
                // 书源多线路直产修复（2026-09-14 用户真机铁证 17:30:21 段落：传统模式点「下一部」
                // 只刷新信息区未起播，播放器继续播旧章节，且 isLoading 悬挂致布局切换连锁异常）：
                // 切换影片完成后显式走 startLegacyPlayback 用 playerView 起播新章节（book 分支 startPlay）
                startLegacyPlayback()
                return@observeEvent
            }
            currentFragment?.deactivatePlayer()
            // 先归位到 0 再 notify：避免 notify 后 currentItem 仍指向已收缩数据之外的旧位置
            binding.viewPager.setCurrentItem(0, false)
            videoPagerAdapter?.notifyDataSetChanged()
            currentFragment = getVideoFragment(0)
            val fragment = currentFragment
            if (fragment?.playerView != null) {
                fragment.activatePlayer()
            }
            // 书源切换影片：initSource 已重建线路/集数（卷章映射/扁平回退并 postEvent UP_VIDEO_INFO），
            // 此处主动刷新左下角选择器（ViewPager2 复用 Fragment 不重建视图，静态控件需显式刷新；
            // 修复切换影片后选择器残留旧数据或不显示的问题）
            currentFragment?.updateEpisodeSelector()
            AppLog.put("VideoRoutesDiag BOOK_UNIT_SWITCHED: routes=${VideoPlay.rssRoutes?.size}, episodes=${VideoPlay.rssEpisodes?.size}, routeIdx=${VideoPlay.rssRouteIndex}, epIdx=${VideoPlay.rssEpisodeIndex}")
            // 标题单一权威：经 displayEpisodeTitle 归一（无语义集名回退影片名）
            composeTitle = VideoPlay.displayEpisodeTitle(
                VideoPlay.episodes?.getOrNull(VideoPlay.chapterInVolumeIndex)?.title
            )
            currentFragment?.updateVideoTitle(composeTitle)
            upView()
            // video-source-multiline-l0-preload AD-02：切换完成后步进预取新位置"前方一部"目录
            // （保证用户上滑后总滑向已预取的下一部；非书源 guard 跳过）
            VideoPlay.prefetchNextNeighbor()
        }

        observeEvent<Boolean>(EventBus.VIDEO_SWITCH_LOADING) { show ->
            // 2026-10-25：切集异步窗口（采集 + 嗅探 + 准备）的加载反馈。
            // 只在传统布局消费（沉浸式已有自己的加载/标题提示，避免双重遮罩）
            if (VideoPlay.layoutMode == 1) {
                binding.switchLoading.visible(show)
            }
        }

        observeEvent<String>(EventBus.VIDEO_PLAY_TIP) { tip ->
            // video-buffer-prefetch-v2：解码过重等非阻断提示（浮层，不弹错误框）
            kotlin.runCatching {
                currentFragment?.playerView?.currentPlayer?.showOverlayTip(tip, 3_000L)
            }
        }

        observeEvent<String>(EventBus.VIDEO_PLAY_ERROR) {
            // 失败必须收起加载反馈，避免遮罩残留（spec Drawbacks 兜底闭环之一）
            binding.switchLoading.gone()
            // §6.5：播放失败 ⇒ 当前集预解析结果失效（地址/token 过期后不得在下次切集继续命中）
            NextEpisodeResolver.invalidate(
                NextEpisodeResolver.key(
                    VideoPlay.originalPlayUrl.orEmpty(),
                    VideoPlay.source?.getKey(),
                    VideoPlay.rssArticles?.getOrNull(VideoPlay.rssArticleIndex)?.link
                )
            )
            // R3 阶段5：同步更新设置面板的调试日志
            settingsPanel?.appendDebugLog(it)
            // W2 / REQ-13（AD-04）：**首线路失败自动换线** —— 播放器终端点已把错误大类写入
            // `VideoPlay.lastPlaybackErrorKind` 并完成会话记账（上限 3 次 + 冷却 60s）；
            // 此处是线路上下文唯一持有者（多线路列表 + 播放器实例），故换线动作必须落在这里。
            // 成功换线 ⇒ 不弹统一错误提示（用户可见：线路名 toast + 线路/集数列表刷新）。
            if (tryAutoSwitchRouteOnError(it)) return@observeEvent
            // video-sniff-403-and-rss-classic-fix Phase 2 (3.4)：WebView 降级 observe 已删除，
            // 统一走错误对话框"重试/系统浏览器"承接
            showVideoPlayErrorDialog(it)
        }

    }

    /**
     * W2 / REQ-13（AD-04）：播放失败时的**线路级自愈**（换下一条线路），用户可见。
     *
     * 判据（design 3.1 验收 + AD-04，裁决收敛在 `PlaybackErrorPolicy.decideRouteSelfHeal`）：
     * - SELF_HEAL / DEGRADE ⇒ 可换线；ABORT（解码/DRM/未知等**不可自愈类**）⇒ **不换线**，走错误提示；
     * - 无多线路（单线路源）或会话预算耗尽（冷却中）⇒ 不换线；
     * - 换线目标 = 当前线路 +1（末条回卷到首条），与线路选择器语义一致。
     *
     * @param errorInfo 统一错误提示文本（仅用于 WARN 日志长度，不回显内容）
     * @return true = 已换线接管（调用方不再弹错误对话框）
     */
    private fun tryAutoSwitchRouteOnError(errorInfo: String): Boolean {
        val routes = VideoPlay.rssRoutes
        if (routes.isNullOrEmpty()) return false
        // 裁决收敛在 PlaybackErrorPolicy（纯函数，JVM 单测锁定）：不可自愈类/预算耗尽/单线路 ⇒ 不换线
        val decision = PlaybackErrorPolicy.decideRouteSelfHeal(
            kind = VideoPlay.lastPlaybackErrorKind,
            routeCount = routes.size,
            currentIndex = VideoPlay.rssRouteIndex,
            session = VideoPlay.routeSelfHealSession
        )
        if (!decision.allowed) {
            AppLog.putInfo(
                "VideoRouteSelfHeal: 跳过换线, kind=${VideoPlay.lastPlaybackErrorKind}, " +
                    "action=${decision.action}, attempts=${decision.attempts}/" +
                    "${PlaybackErrorPolicy.MAX_ATTEMPTS}, cooling=${decision.coolingDown}, " +
                    "routes=${routes.size}, errLen=${errorInfo.length}"
            )
            return false
        }
        val to = decision.targetIndex
        AppLog.putInfo(
            "VideoRouteSelfHeal: 换线 ${VideoPlay.rssRouteIndex}→$to, " +
                "kind=${VideoPlay.lastPlaybackErrorKind}, action=${decision.action}, " +
                "attempts=${decision.attempts}/${PlaybackErrorPolicy.MAX_ATTEMPTS}"
        )
        val switched = runCatching {
            if (VideoPlay.isNewRoutesMode()) {
                // 新模式：异步按需采集（与线路选择器同一入口）
                VideoPlay.switchToRoute(to, playerView)
                upRssRoutesView()
                true
            } else {
                // 旧模式：内存切换（与线路选择器同一入口）
                val episode = VideoPlay.switchRssRoute(to)
                if (episode != null) {
                    upRssRoutesView()
                    VideoPlay.playRssEpisode(playerView, episode)
                    upRssEpisodesView()
                    true
                } else {
                    false
                }
            }
        }.getOrDefault(false)
        if (!switched) return false
        endCastForLocalSwitch()
        toastOnUi(getString(R.string.video_route_self_heal_toast, routes[to].name))
        return true
    }

    /**
     * P0-1.4 / Phase 2 (3.4+3.7) 收敛: 显示视频播放错误对话框（F2 决策日志保留）
     *
     * video-sniff-403-and-rss-classic-fix Phase 2：WebView 播放器已删除，
     * 失败承接收敛为三通道——①tryNextFallback 降级链+BUFFERING 超时自愈（独立于 UI）；
     * ②本对话框"重试"（retryExoPlayback）；③"系统浏览器"（最终兜底）。
     *
     * playerType 设置语义同步收敛：仅剩 自动(0)/内置播放器(1)，原 WebView(2) 存量值
     * 由 VideoPlay.playerType 一次性迁移落 1（F-06/R-P2-2）。
     *
     * F2 决策日志：每个决策转换点记录 AppLog.put（永久日志）
     * 防重复弹窗：若已有对话框显示中则跳过。
     */
    private fun showVideoPlayErrorDialog(errorInfo: String) {
        if (errorDialog?.isShowing == true) return
        // 无播放地址也必须提示（只保留"重试"）：自动连播失败后 videoUrl 可能已被清空，
        // 此时若直接 return，用户看到的是永久黑屏无反馈（2026-10-24 真机实证）。
        val browserUrl = PlaybackErrorPolicy.browserFallbackUrl(VideoPlay.videoUrl)
        val title = VideoPlay.videoTitle ?: ""
        AppLog.put(
            "PlaybackErrorDialog: show, hasBrowserUrl=${browserUrl != null}, errorLen=${errorInfo.length}"
        )
        // AD-03: 接入 ErrorMapper 获取用户友好错误提示
        val userError = ErrorMapper.map(errorInfo)
        // CT-01：确定性不可解码（ByteVC2/VVC 等）不给「重试」（换线/重试必然复现）
        val unsupportedCodec = io.legado.app.help.video.VideoPlaybackPipeline
            .isUnsupportedCodec(VideoPlay.cencCodec)
        errorDialog = alert(title = getString(userError.titleResId), message = getString(userError.messageResId)) {
            if (!unsupportedCodec) {
                positiveButton(getString(R.string.retry)) {
                    // F2 决策日志：用户手动重试
                    AppLog.put("降级决策: ExoPlayer 重试(user choice), title=$title")
                    retryCurrentPlayback()
                }
            }
            if (browserUrl != null) {
                negativeButton(getString(R.string.open_in_browser)) {
                    AppLog.put("降级决策: ExoPlayer→系统浏览器(user choice), title=$title, urlLen=${browserUrl.length}")
                    openInSystemBrowser(browserUrl)
                }
            }
            // CT-06：导出脱敏诊断（含错误大类/线路/预算/冷却/最近日志；不含完整 URL 与 key）
            neutralButton(getString(R.string.export_playback_diagnostics)) {
                val text = PlaybackDiagnostics.build(
                    PlaybackDiagnostics.Snapshot(
                        playerState = if (VideoPlay.videoUrl.isNullOrBlank()) "no_url" else "error",
                        kind = VideoPlay.lastPlaybackErrorKind,
                        routeIndex = VideoPlay.rssRouteIndex,
                        routeCount = VideoPlay.rssRoutes?.size ?: 0,
                        attempts = VideoPlay.routeSelfHealSession.attempts,
                        coolingDown = VideoPlay.routeSelfHealSession.isCoolingDown(),
                        errorInfo = errorInfo,
                        cencCodec = VideoPlay.cencCodec,
                        hasKey = VideoPlay.cencKeyTransient != null,
                        logs = AppLog.logs.take(PlaybackDiagnostics.MAX_LOG_LINES)
                            .map { "${it.level}: ${it.message}" }
                    )
                )
                sendToClip(text)
                toastOnUi(getString(R.string.copied_to_clipboard))
            }
        }
    }

    /**
     * F1 Level 4: 用系统浏览器打开视频 URL（最终兜底方案）
     *
     * 适用场景：ExoPlayer 播放失败时，交给系统浏览器处理（原 WebView 播放器已删除，见 showVideoPlayErrorDialog 三通道收敛说明）。
     * 注意：系统浏览器不支持自定义 Headers，仅适用于无需防盗链的直链（mp4 等）。
     */
    private fun openInSystemBrowser(url: String) {
        try {
            // P1-B 修复：本地文件不调用系统浏览器（系统浏览器无法播放 .mpd/.m3u8 清单，且 file:// 触发 FileUriExposedException）
            if (url.startsWith("file://")) {
                AppLog.put("系统浏览器不支持本地清单文件: urlLen=${url.length}")
                return
            }
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (e: Exception) {
            AppLog.put("系统浏览器打开失败: urlLen=${url.length}", e)
        }
    }

    /**
     * P0-1.4: 重试当前播放（ExoPlayer）
     *
     * 由错误对话框"重试"按钮调用，重新触发当前 Fragment 的 ExoPlayer 播放。
     */
    private fun retryCurrentPlayback() {
        currentFragment?.retryExoPlayback()
    }

    // video-sniff-403-and-rss-classic-fix Phase 2 (3.4)：switchCurrentToWebView 已删除
    // （WebView 播放器移除，失败承接见 showVideoPlayErrorDialog 三通道注释）

    override fun finish() {
        val book = VideoPlay.book ?: run {
            // 订阅源模式：保存位置记忆 + 清理缓存和文章列表防止内存泄漏
            // 阶段8 F11：保存退出时正在看的文章 link，供 RssArticlesFragment.onResume 滚动定位
            VideoPlay.lastPlayedArticleLink = VideoPlay.rssArticles?.getOrNull(VideoPlay.rssArticleIndex)?.link
            // 阶段8 F10：清理预缓冲缓存
            VideoPlay.clearPreloadCache()
            // 阶段8 F9：清理分页加载上下文
            VideoPlay.rssSortName = null
            VideoPlay.rssSortUrl = null
            VideoPlay.rssNextPageUrl = null
            VideoPlay.rssArticlePage = 1
            VideoPlay.rssArticlesHasMore = true
            VideoPlay.isLoadingMoreArticles = false
            VideoPlay.rssArticles = null
            VideoPlay.rssArticleIndex = 0
            return super.finish()
        }
        if (VideoPlay.inBookshelf) {
            callBackBookEnd()
            return super.finish()
        }
        if (!AppConfig.showAddToShelfAlert) {
            callBackBookEnd()
            viewModel.removeFromBookshelf { super.finish() }
        } else {
            showComposeConfirmDialog(
                title = getString(R.string.add_to_bookshelf),
                message = getString(R.string.check_add_bookshelf, book.name),
                positiveText = getString(android.R.string.ok),
                negativeText = getString(android.R.string.no),
                onPositive = {
                    val book = VideoPlay.book
                    book?.removeType(BookType.notShelf)
                    lifecycleScope.launch(IO) {
                        book?.save()
                        withContext(Main) {
                            VideoPlay.inBookshelf = true
                            setResult(RESULT_OK)
                        }
                    }
                },
                onNegative = {
                    callBackBookEnd()
                    viewModel.removeFromBookshelf { super.finish() }
                }
            )
        }
    }

    private fun callBackBookEnd() {
        SourceCallBack.callBackBook(SourceCallBack.END_READ, VideoPlay.source as BookSource?, VideoPlay.book, VideoPlay.chapter)
    }

    override fun updateFavorite(title: String?, group: String?) {
        viewModel.updateFavorite(title, group)
    }

    override fun deleteFavorite() {
        viewModel.delFavorite()
    }

    override fun onStart() {
        super.onStart()
        if (initGetter) {
            glideImageGetter.start()
        }
    }

    @SuppressLint("InlinedApi")
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // 画中画：仅 Android 8+ 且正在播放时进入
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val currentPlayer = if (useViewPagerMode) {
                    currentFragment?.playerView?.getCurrentPlayer()
                } else {
                    playerView.getCurrentPlayer()
                }
                if (currentPlayer?.currentState == GSYVideoView.CURRENT_STATE_PLAYING) {
                    val params = android.app.PictureInPictureParams.Builder()
                        .setAspectRatio(android.util.Rational(16, 9))
                        .build()
                    enterPictureInPictureMode(params)
                }
            } catch (e: Exception) {
                io.legado.app.constant.AppLog.put("VideoPlayerActivity: enterPiP", e)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // T2.12: Activity 切到后台时暂停视频播放（解决 Bug-26：onStop 后视频仍播放导致资源泄漏+音频泄漏）
        // 注：deactivatePlayer 内部会判断 isActivated，仅在活跃时暂停
        //
        // video-cache-and-multiep R10 / V6：**听视频模式例外**——用户要求锁屏/退后台继续听，
        // 故保留播放；同时持有 PARTIAL_WAKE_LOCK 防止息屏后 CPU 休眠断流。
        if (VideoPlay.shouldContinueInBackground(VideoPlay.listenMode)) {
            acquireListenWakeLock()
        } else {
            currentFragment?.deactivatePlayer()
        }
        if (initGetter) {
            glideImageGetter.stop()
        }
        // 页面停止时收起切集加载反馈（防止返回/切后台后遮罩残留）
        binding.switchLoading.gone()
    }

    /**
     * 听视频模式开关回调（R10 / V6）：开则持锁保证后台不断播，关则立即释放。
     */
    internal fun onListenModeChanged(enable: Boolean) {
        if (enable) acquireListenWakeLock() else releaseListenWakeLock()
        // 听视频画面 alpha=0 仍会解码：立即挂起超分，避免对不可见画面空烧 GPU（design §3.4 规则 6）
        io.legado.app.help.exoplayer.sr.SrSessionRegistry.active()?.setActive(!enable)
    }

    /** PARTIAL_WAKE_LOCK：仅保持 CPU 唤醒（不亮屏），最长 6 小时自动过期兜底 */
    private fun acquireListenWakeLock() {
        if (listenWakeLock?.isHeld == true) return
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        listenWakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            LISTEN_WAKE_LOCK_TAG
        ).apply {
            setReferenceCounted(false)
            acquire(LISTEN_WAKE_LOCK_TIMEOUT_MS)
        }
        AppLog.put("ListenMode: wakeLock acquired")
    }

    private fun releaseListenWakeLock() {
        listenWakeLock?.let {
            if (it.isHeld) it.release()
            AppLog.put("ListenMode: wakeLock released")
        }
        listenWakeLock = null
    }

    override fun onDestroy() {
        VideoTrace.event(
            stage = "destroy",
            "activityId" to System.identityHashCode(this),
            "mode" to if (useViewPagerMode) "viewpager" else "legacy"
        )
        releaseListenWakeLock()
        // R-NS-46：先停掉播放统计浮层轮询并移除视图，避免销毁后 Handler 回调泄漏
        statsOverlay?.detach()
        statsOverlay = null
        // app-stability-round2 P2-2: 先取消抓取协程（含嗅探 WebView），再释放播放器资源
        // 根因：原顺序 destroyWeb 先执行、stopLoading 后置，嗅探协程取消时序混乱，且 runCatching 误捕获 CancellationException
        // 修复：stopLoading 提前到最前，协程取消后 BackstageWebView.invokeOnCancellation 主动销毁嗅探 WebView
        VideoPlay.stopLoading()
        destroyWeb()
        // 进度必须在 super.onDestroy() 之前结算：ViewPager2 模式下 super 会触发 Fragment
        // 释放播放器，此时 currentPosition 已归零，晚存会把断点覆写为 0。
        VideoPlay.saveRead()
        super.onDestroy()
        // P0-1.4: 清理错误对话框，防止窗口泄漏
        errorDialog?.dismiss()
        errorDialog = null
        if (initGetter) {
            glideImageGetter.clear()
        }
        // R3: ViewPager2 模式下旧 playerView 未使用，Fragment 自行管理释放
        if (!useViewPagerMode) {
            playerView.getCurrentPlayer().release()
        }
        // T5.1: Activity 销毁时清空播放器实例池（池生命周期=Activity 生命周期，
        // 避免 App 后台时池内实例占用解码器/缓冲区资源）
        io.legado.app.help.exoplayer.PlayerInstancePool.clear()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // rss-unified-search: 清理换源 Holder，避免内存泄漏与跨文章串数据
        RssSearchSourceHolder.clear()
        // video-playlist-continuity 铁律3：清理播放列表 Holder（防残留列表导致后续单影片错误续播）
        VideoPlaylistHolder.clear()
        VideoPlaybackQueue.clear()
    }

    private fun destroyWeb() {
        pooledWebView?.let { WebViewPool.release(it) }
        pooledWebView = null
    }
}

/**
 * 8F.4.10（P-06c）视频区高度约束：竖屏视频 22%~50% 屏高，横屏视频保持 16:9（仅设 50% 上界）。
 *
 * 抽成顶层纯函数的原因：`setupPlayerView()` 与 `onPrepared`（真实比例回填）两处都要用同一口径，
 * 且该口径可在 JVM 单测直接断言边界值（无需构造 Activity / 播放器）。
 *
 * @param computedHeight 按视频宽高比算出的高度（横屏为 16:9 兜底值）
 * @param screenHeight 当前屏幕高度（px）
 * @param isPortraitVideo 是否竖屏视频（aspectRatio > 1.2，与既有判定同源）
 */
internal fun clampPlayerHeight(
    computedHeight: Int,
    screenHeight: Int,
    isPortraitVideo: Boolean,
): Int {
    if (screenHeight <= 0) return computedHeight
    // 横屏片源保持 16:9 计算值，仅设 50% 上界
    if (!isPortraitVideo) return computedHeight.coerceAtMost(screenHeight / 2)
    // 2026-11-26 竞品口径：竖版片源默认盒高最多 42%（原 50% 会把选集网格挤到几乎不可见），
    // 下界保持 22%；用户仍可用分屏手柄在 22%~50% 之间手动放大
    val min = (screenHeight * 0.22f).toInt()
    val max = (screenHeight * 0.42f).toInt()
    return computedHeight.coerceIn(min, max)
}

/**
 * 2026-11-26 分屏拖拽高度约束（与竞品 `splitTopHeight` 同口径，上限按页面放开）：
 * 播放区高度夹在 `[max(minAbsolutePx, 22%×可用高), maxLimitPx]`；未指定上限时按 50%。
 *
 * @param targetHeight 拖动后的目标高度（px）
 * @param availableHeight 播放页内容区可用高度（px，已扣顶栏/投屏条）
 * @param minAbsolutePx 绝对下限（96dp 换算值），保证画面不被压成一条
 * @param maxLimitPx 页面允许的最大高度（传统播放页传「可用高 - 手柄 - 底部按钮区」，
 *   使用户可把手柄拖到按钮区上方、遮掉详情与选集）；<=0 时回退 50% 口径
 */
internal fun clampDragPlayerHeight(
    targetHeight: Int,
    availableHeight: Int,
    minAbsolutePx: Int,
    maxLimitPx: Int = 0,
): Int {
    if (availableHeight <= 0) return targetHeight.coerceAtLeast(0)
    val max = if (maxLimitPx > 0) {
        maxLimitPx.coerceAtMost(availableHeight)
    } else {
        (availableHeight * 0.5f).toInt()
    }
    val min = maxOf(minAbsolutePx, (availableHeight * 0.22f).toInt()).coerceAtMost(max)
    return targetHeight.coerceIn(min, max)
}
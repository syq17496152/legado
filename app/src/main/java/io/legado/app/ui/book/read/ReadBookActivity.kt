package io.legado.app.ui.book.read

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
import android.text.TextPaint
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.get
import androidx.core.view.isVisible
import androidx.core.view.doOnLayout
import androidx.core.view.size
import androidx.lifecycle.lifecycleScope
import androidx.fragment.app.DialogFragment
import com.jaredrummler.android.colorpicker.ColorPickerDialog
import com.jaredrummler.android.colorpicker.ColorPickerDialogListener
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PageAnim
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookHighlight
import io.legado.app.help.HighlightColors
import io.legado.app.help.HighlightHtmlDecorator
import io.legado.app.help.HighlightPalette
import io.legado.app.help.HighlightStyle
import io.legado.app.ui.font.FontSelectDialog
import io.legado.app.data.entities.BookParagraphRule
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SceneBookmark
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppCloudStorage
import io.legado.app.help.AppWebDav
import io.legado.app.help.review.ChapterReviewService
import io.legado.app.help.IntentData
import io.legado.app.help.TTS
import io.legado.app.help.ai.AiImageGalleryManager
import io.legado.app.help.ai.AiReadAloudRoleState
import io.legado.app.help.book.BookCloudEntryMode
import io.legado.app.help.book.BookCloudEntryModeStore
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.ParagraphRuleProcessor
import io.legado.app.help.book.ReadMenuCustomButtonExecutor
import io.legado.app.help.book.SceneBookmarkHelper
import io.legado.app.help.book.library.LibraryChapterManifestV3
import io.legado.app.help.book.library.LibraryChapterPayloadV3
import io.legado.app.help.book.library.LibraryCloudBackend
import io.legado.app.help.book.library.LibraryCloudChapterVersion
import io.legado.app.help.book.library.LibraryCloudCrypto
import io.legado.app.help.book.library.LibraryCloudKeys
import io.legado.app.help.book.library.LibraryCloudPaths
import io.legado.app.help.book.library.LibraryCloudSession
import io.legado.app.help.book.library.LibraryCloudState
import io.legado.app.help.book.library.LibraryCloudSync
import io.legado.app.help.book.library.LibraryContainerManager
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isPdf
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalTxt
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.removeType
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.EpubLoadingTemplateManager
import io.legado.app.help.config.ReaderMetrics
import io.legado.app.help.config.ReaderTemplateManager
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadTipConfig
import io.legado.app.help.config.ShareNoteTemplateManager
import io.legado.app.model.localBook.epubcore.template.EpubReaderTemplate
import io.legado.app.model.localBook.epubcore.template.ReaderTemplateSeed
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.readaloud.ReadAloudPlaybackState
import io.legado.app.help.readaloud.ReadAloudProgressState
import io.legado.app.help.reader.ScreenCornerApplier
import io.legado.app.help.reader.ParagraphDocument
import io.legado.app.help.source.getSourceType
import io.legado.app.help.storage.Backup
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.lib.dialogs.alert
import io.legado.app.ui.association.ImportBookSourceDialog
import io.legado.app.ui.widget.compose.showComposeChoiceListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.ImageProvider
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.jsSource.JsSourceEngine
import io.legado.app.model.jsSource.shouldDeferImageClick
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isJsonObject
import kotlin.coroutines.CoroutineContext
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.epubcore.facade.EpubCoreProvider
import io.legado.app.help.book.isMarkdown
import io.legado.app.help.md.MdRichRenderInjector
import io.legado.app.model.CacheBook
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.reader.render.BackendSelectionPolicy
import io.legado.app.model.reader.render.BookRenderGovernor
import io.legado.app.model.reader.render.ChapterRef
import io.legado.app.model.reader.render.ReaderRenderBackend
import io.legado.app.model.reader.render.ReaderError
import io.legado.app.model.reader.render.ReadingPosition
import io.legado.app.model.reader.render.RenderConfig
import io.legado.app.model.reader.render.RenderFailure
import io.legado.app.model.reader.render.RenderHost
import io.legado.app.model.reader.render.RenderToken
import io.legado.app.model.reader.render.TextRange
import io.legado.app.ui.book.read.textweb.AssetTextReader
import io.legado.app.ui.book.read.textweb.TextRichContentProbe
import io.legado.app.ui.book.read.textweb.TextRichHtmlComposer
import io.legado.app.ui.book.read.textweb.TemplateRenderBackend
import io.legado.app.ui.book.read.textweb.TemplateTurnMotion
import io.legado.app.ui.book.read.textweb.TextRichRenderBackend
import kotlin.math.roundToInt
import io.legado.app.model.localBook.epubcore.layout.EpubCoreLayoutConfig
import io.legado.app.model.localBook.epubcore.web.EpubWebSelectionAction
import io.legado.app.model.localBook.MobiFile
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.receiver.TimeBatteryReceiver
import io.legado.app.ui.about.ReadRecordWidgetStore
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.book.bookmark.BookmarkDialog
import io.legado.app.help.book.SourceSwitchHistory
import io.legado.app.ui.book.changesource.ChangeBookSourceDialog
import io.legado.app.ui.book.changesource.ChangeChapterSourceDialog
import io.legado.app.ui.book.character.BookCharacterManageActivity
import io.legado.app.ui.book.info.BookInfoStartActivityContract
import io.legado.app.ui.highlight.HighlightRuleActivity
import io.legado.app.ui.scene.SceneBookmarkActivity
import io.legado.app.ui.book.read.config.AiPurifyDialog
import io.legado.app.ui.book.read.config.AutoReadDialog
import io.legado.app.ui.book.read.config.TtsPrebuildDialog
import io.legado.app.ui.book.read.review.ChapterReviewDialog
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.BG_COLOR
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.TEXT_ACCENT_COLOR
import io.legado.app.ui.book.read.config.BgTextConfigDialog.Companion.TEXT_COLOR
import io.legado.app.ui.book.read.config.MoreConfigDialog
import io.legado.app.ui.book.read.config.ParagraphRuleManageActivity
import io.legado.app.ui.book.read.config.ParagraphRuleQuickDialog
import io.legado.app.ui.book.read.config.ReadMenuCustomButtonEditActivity
import io.legado.app.ui.book.read.config.ReadMenuButtonManageActivity
import io.legado.app.ui.book.read.config.ReadAloudDialog
import io.legado.app.ui.book.read.config.ReadStyleDialog
import io.legado.app.ui.book.read.config.TIP_COLOR
import io.legado.app.ui.book.read.config.TIP_DIVIDER_COLOR
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.read.page.LottieImageBitmapCache
import io.legado.app.ui.book.read.page.delegate.ScrollPageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.ReadSelectionPosition
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.ui.book.read.epub.EpubReadView
import io.legado.app.ui.book.read.loading.LoadingTemplateOverlayView
import io.legado.app.ui.book.searchContent.SearchContentActivity
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.book.toc.rule.TxtTocRuleDialog
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.config.BubbleManageActivity
import io.legado.app.ui.config.ShareNoteTemplateManageActivity
import io.legado.app.ui.dict.DictDialog
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.replace.ReplaceRuleActivity
import io.legado.app.ui.replace.edit.ReplaceEditActivity
import io.legado.app.ui.widget.ModernActionPopup
import io.legado.app.ui.widget.PopupAction
import io.legado.app.ui.widget.ThemedOverflowMenu
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.dialog.BottomWebViewDialog
import io.legado.app.ui.widget.dialog.CommentWebViewSession
import io.legado.app.utils.ACache
import io.legado.app.utils.BookIntroUtils
import io.legado.app.utils.Debounce
import io.legado.app.utils.LogUtils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.buildMainHandler
import io.legado.app.utils.dpToPx
import io.legado.app.utils.dismissDialogFragment
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.hexString
import io.legado.app.utils.iconItemOnLongClick
import io.legado.app.utils.invisible
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isTrue
import io.legado.app.utils.launch
import io.legado.app.utils.navigationBarGravity
import io.legado.app.utils.observeEvent
import io.legado.app.utils.postEvent
import io.legado.app.utils.setLightStatusBar
import io.legado.app.utils.share
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.spToPx
import io.legado.app.utils.sysScreenOffTime
import io.legado.app.utils.throttle
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.visible
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import com.script.rhino.runScriptWithContext
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.model.localBook.epubcore.layout.EpubCorePage
import io.legado.app.ui.login.SourceLoginJsExtensions
import java.text.DateFormat
import java.util.Date
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Matcher

/**
 * 阅读界面
 */
class ReadBookActivity : BaseReadBookActivity(),
    View.OnTouchListener,
    ReadView.CallBack,
    TextActionMenu.CallBack,
    ContentTextView.CallBack,
    MenuItem.OnMenuItemClickListener,
    ReadMenu.CallBack,
    SearchMenu.CallBack,
    ReadAloudDialog.CallBack,
    ReadAloudPlayerPanel.CallBack,
    ChangeBookSourceDialog.CallBack,
    ChangeChapterSourceDialog.CallBack,
    ReadBook.CallBack,
    AutoReadDialog.CallBack,
    TxtTocRuleDialog.CallBack,
    ColorPickerDialogListener,
    LayoutProgressListener,
    HighlightStyleDialog.StyleHost,
    FontSelectDialog.CallBack {

    // --- B2.5：手动划线（高亮）样式面板宿主 ---
    /** 当前编辑中的划线（落库后即写入；样式改动通过 [ReadBook.updateHighlight] 同步） */
    private var editingHighlight: BookHighlight? = null
    /** 宿主侧样式真源（弹框经 [HighlightStyleDialog.StyleHost.currentHighlightStyle] 读取） */
    private var editingHighlightStyle: HighlightStyle = HighlightStyle()
    /** 已打开的样式面板（取色/选字写回后驱动其 Compose 镜像重组） */
    private var highlightStyleDialog: HighlightStyleDialog? = null
    /** B2.5：连点去抖（微秒时间戳，避免同一选区重复落库；`time` 为主键会走 REPLACE） */
    private var lastHighlightSubmitUs = 0L

    private var pendingReadAloudPlayerOpen = false
    private var pendingReadAloudPanelIntentOpen = false

    private val tocActivity =
        registerForActivityResult(TocActivityResult()) {
            it?.let {
                val keepReadAloudPanel = BaseReadAloudService.isRun &&
                        binding.readAloudPlayerPanel.isExpanded()
                val chapterIndex = it[0] as Int
                val chapterPos = it[1] as Int
                // W3-4.2：书签源坐标（有则排版后再换算，章节跳转仍为 -1）
                val sourcePos = it.getOrNull(5) as? Int ?: -1
                if (isEpubCoreMode()) {
                    skipToChapter(chapterIndex)
                } else {
                    viewModel.openChapter(chapterIndex, chapterPos, sourcePos)
                }
                if (keepReadAloudPanel) {
                    binding.readAloudPlayerPanel.post {
                        binding.readAloudPlayerPanel.open(force = false)
                        binding.readAloudPlayerPanel.refresh()
                    }
                }
            }
        }
    private val sourceEditActivity =
        registerForActivityResult(StartActivityContract(BookSourceEditActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                viewModel.upBookSource {
                    upMenuView()
                }
            }
        }
    private val replaceActivity =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                viewModel.replaceRuleChanged()
            }
        }
    private val searchContentActivity =
        registerForActivityResult(StartActivityContract(SearchContentActivity::class.java)) {
            val data = it.data ?: return@registerForActivityResult
            val key = data.getLongExtra("key", System.currentTimeMillis())
            val index = data.getIntExtra("index", 0)
            val searchResult = IntentData.get<SearchResult>("searchResult$key")
            val searchResultList = IntentData.get<List<SearchResult>>("searchResultList$key")
            if (searchResult != null && searchResultList != null) {
                viewModel.searchContentQuery = searchResult.query
                binding.searchMenu.upSearchResultList(searchResultList)
                isShowingSearchResult = true
                viewModel.searchResultIndex = index
                binding.searchMenu.updateSearchResultIndex(index)
                binding.searchMenu.selectedSearchResult?.let { currentResult ->
                    ReadBook.saveCurrentBookProgress() //退出全文搜索恢复此时进度
                    skipToSearch(currentResult)
                    showActionMenu()
                }
            }
        }
    private val bookInfoActivity =
        registerForActivityResult(BookInfoStartActivityContract()) {
            if (it.resultCode == RESULT_OK) {
                setResult(RESULT_DELETED)
                super.finish()
            } else {
                ReadBook.loadOrUpContent()
            }
        }
    private var lastTextMenuAnchor: ReadAiFloatingPanel.Anchor? = null
    private val selectImageDir = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ACache.get().put(AppConst.imagePathKey, uri.toString())
            viewModel.saveImage(it.value, uri)
        }
    }
    private var menu: Menu? = null
    private var modernMenuPopup: ModernActionPopup.Handle? = null
    private var backupJob: Job? = null
    private var tts: TTS? = null
    private var commentWebViewSession: CommentWebViewSession? = null
    private var shareNotePreviewOverlay: ShareNotePreviewOverlay? = null

    /** T0-15：本页会话所属书的 bookUrl（内容加载完成时锁定，onDestroy 用它判定是否可清理） */
    private var sessionBookUrl: String? = null
    @Volatile
    private var commentBrowserOpening = false
    @Volatile
    private var commentBrowserShowing = false
    val textActionMenu: TextActionMenu by lazy {
        TextActionMenu(this, this)
    }
    private val popupAction: PopupAction by lazy {
        PopupAction(this)
    }
    override val isInitFinish: Boolean get() = viewModel.isInitFinish
    override val isScroll: Boolean get() = binding.readView.isScroll
    private val isAutoPage get() = binding.readView.isAutoPage
    override var isShowingSearchResult = false
    override var isSelectingSearchResult = false
        set(value) {
            field = value && isShowingSearchResult
        }
    private val timeBatteryReceiver = TimeBatteryReceiver()
    private var screenTimeOut: Long = 0
    private var loadStates: Boolean = false
    override val pageFactory get() = binding.readView.pageFactory
    override val pageDelegate get() = binding.readView.pageDelegate
    override val headerHeight: Int get() = binding.readView.curPage.headerHeight
    override val imgBgPaddingStart: Int get() = binding.readView.curPage.imgBgPaddingStart
    private val nextPageDebounce by lazy { Debounce { keyPage(PageDirection.NEXT) } }
    private val prevPageDebounce by lazy { Debounce { keyPage(PageDirection.PREV) } }
    private var bookChanged = false
    private var pageChanged = false
    private val handler by lazy { buildMainHandler() }
    private val screenOffRunnable by lazy { Runnable { keepScreenOn(false) } }
    private val executor = ReadBook.executor
    private val upSeekBarThrottle = throttle(200) {
        runOnUiThread {
            upSeekBarProgress()
            binding.readMenu.upSeekBar()
        }
    }

    //恢复跳转前进度对话框的交互结果
    private var confirmRestoreProcess: Boolean? = null
    private val networkChangedListener by lazy {
        NetworkChangedListener(this)
    }
    private var justInitData: Boolean = false
    private var syncDialog: AlertDialog? = null
    private data class EpubCoreNavigationRequest(
        val chapterIndex: Int,
        val resetPageOffset: Boolean
    )

    private data class SelectedParagraphForImage(
        val contentIndex: Int,
        val text: String
    )

    private enum class EpubCorePageEdge {
        Start,
        End,
        Keep
    }

    private enum class EpubCoreNavigationMode {
        Sequential,
        ExplicitReplace
    }

    private enum class EpubCoreScheduleMode(
        val key: String,
        val titleRes: Int,
        val pageBudget: Int,
        val workerCount: Int
    ) {
        Light("light", R.string.epub_core_schedule_mode_light, pageBudget = 10, workerCount = 1),
        Normal("normal", R.string.epub_core_schedule_mode_normal, pageBudget = 15, workerCount = 2),
        Performance("performance", R.string.epub_core_schedule_mode_performance, pageBudget = 20, workerCount = 5);

        companion object {
            fun fromKey(key: String?): EpubCoreScheduleMode {
                return values().firstOrNull { it.key == key } ?: Normal
            }
        }
    }

    /**
     * 书级渲染治理（S6 / AD-28② 接线）：一次「引擎不可用」即**整书**切 canvas，
     * 避免后续每一章都重试崩溃的 WebView（那会导致逐章抖动 + 反复崩溃）。
     */
    private val renderGovernor = BookRenderGovernor()

    private var epubCoreActive = false
    /** R25.5：TalkBack 悬浮翻页 overlay（仅在读屏开启且用户未关闭时注入） */
    private var a11yNavOverlay: ReaderA11yOverlay? = null
    private var a11yManager: AccessibilityManager? = null
    private val touchExplorationListener =
        AccessibilityManager.TouchExplorationStateChangeListener { syncA11yFloatingNav() }
    /**
     * R-01：段落阅读模式是否激活。
     *
     * 与 EPUB / 富渲染面互斥；进度语义与分页模式一致（章节内字符偏移），可随时互切不丢进度。
     */
    private var paragraphActive = false
    private var epubCorePageCount = 0
    private var epubCoreLoading = false
    private var epubCoreLoadingChapterIndex: Int? = null
    private var epubCorePendingNavigation: EpubCoreNavigationRequest? = null
    private var epubCoreRequestSeq = 0L
    private var epubCoreLoadJob: Job? = null
    private val epubCorePrefetchJobs = mutableListOf<Job>()
    private var epubCoreWaitingForLayout = false
    private var epubCoreSuppressProgressSync = false
    private var epubCoreBoundaryTransition = false
    private var epubCoreForegroundTarget: EpubCoreNavigationRequest? = null
    private var epubCoreCommittedChapterIndex: Int? = null
    private val epubCoreEstimatedPages = ConcurrentHashMap<Int, Int>()
    private var epubCoreBoundaryTransactionId = 0L
    private var epubCoreBoundaryDirection = 0
    private var epubCoreBoundaryTargetEdge = EpubCorePageEdge.Start
    private var libraryCloudSession: LibraryCloudSession? = null
    private var libraryCloudState: LibraryCloudState = LibraryCloudState.DISABLED
    private var lastReaderNightMode = AppConfig.isNightTheme

    @SuppressLint("ClickableViewAccessibility")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        // AD-12：阅读页底部导航占位条跟随主题底栏色（原 XML @color/background_menu 为静态面）
        binding.navigationBar.setBackgroundColor(bottomBackground)
        volumeControlStream = AudioManager.STREAM_MUSIC
        binding.cursorLeft.setColorFilter(accentColor)
        binding.cursorRight.setColorFilter(accentColor)
        binding.cursorLeft.setOnTouchListener(this)
        binding.cursorRight.setOnTouchListener(this)
        binding.readAiPanel.attach(this)
        binding.readAiSummaryPanel.attach(this)
        binding.readAloudPlayerPanel.attach(this, this)
        ReadAloudAppCapsuleHost.updateReadBookPanelActive(binding.readAloudPlayerPanel.isFullPanelActive())
        binding.readAloudPlayerPanel.post {
            consumeGlobalReadAloudPanelOpen()
        }
        binding.epubReadView.setListener(object : EpubReadView.Listener {
            override fun onCenterTap(x: Float, y: Float) {
                showActionMenu()
            }

            override fun onTapAction(action: Int, x: Float, y: Float) {
                handleEpubTapAction(action, x, y)
            }

            override fun onPreviousPage() {
                previousEpubPage()
            }

            override fun onNextPage() {
                nextEpubPage()
            }

            override fun onPageChanged(pageIndex: Int, pageCount: Int) {
                if (binding.epubReadView.currentPage()?.chapterHref?.startsWith("loading:") == true) {
                    binding.epubReadView.post {
                        consumePendingEpubCoreNavigation()
                    }
                    return
                }
                syncEpubCoreProgress(pageIndex, pageCount)
                if (epubCoreBoundaryTransition &&
                    epubCoreLoadingChapterIndex == null &&
                    epubCoreForegroundTarget == null &&
                    epubCoreLoading.not()
                ) {
                    epubCoreBoundaryTransition = false
                    val currentChapterIndex = binding.epubReadView.currentPage()?.chapterIndex ?: return
                    commitEpubCoreDisplayedChapter(currentChapterIndex, pageIndex, epubCoreRequestSeq)
                }
            }

            override fun onPageBoundary(direction: Int) {
                requestEpubCoreChapterByDirection(direction, boundaryTransition = true)
            }

            override fun onTextSelected(startX: Float, topY: Float, endX: Float, bottomY: Float, startBottomY: Float, endBottomY: Float) {
                showEpubTextActionMenu(startX, topY, endX, bottomY, startBottomY, endBottomY)
            }

            override fun onSelectionCleared() {
                hideEpubSelectionUi()
            }

            override fun onWebTextSelectionRequested(
                page: EpubCorePage,
                pageIndex: Int,
                action: EpubWebSelectionAction,
                x: Float,
                y: Float,
                generation: Long,
                pageKey: String
            ): Boolean {
                requestEpubWebSelection(page, pageIndex, action, x, y, generation, pageKey)
                return true
            }
        })
        window.setBackgroundDrawable(null)
        upScreenTimeOut()
        ReadBook.register(this)
        Backup.autoBack(this)
        onBackPressedDispatcher.addCallback(this) {
            if (binding.readAloudPlayerPanel.isExpanded()) {
                binding.readAloudPlayerPanel.close()
                return@addCallback
            }
            if (binding.readAiPanel.isVisible) {
                if (!binding.readAiPanel.exitFullscreenIfNeeded()) {
                    binding.readAiPanel.close()
                }
                return@addCallback
            }
            if (isShowingSearchResult) {
                exitSearchMenu()
                restoreLastBookProcess()
                return@addCallback
            }
            //拦截返回供恢复阅读进度
            if (ReadBook.lastBookProgress != null && confirmRestoreProcess != false) {
                restoreLastBookProcess()
                return@addCallback
            }
            if (isAutoPage) {
                autoPageStop()
                return@addCallback
            }
            if (getPrefBoolean("disableReturnKey") && !menuLayoutIsVisible) {
                return@addCallback
            }
            finish()
        }
    }

    private fun handleEpubTapAction(action: Int, x: Float, y: Float) {
        when (action) {
            -1 -> Unit
            0 -> showActionMenu()
            1 -> nextEpubPage()
            2 -> previousEpubPage()
            3 -> requestEpubCoreChapterByDirection(1)
            4 -> requestEpubCoreChapterByDirection(-1)
            5 -> ReadAloud.prevParagraph(this)
            6 -> ReadAloud.nextParagraph(this)
            7 -> addBookmark()
            8 -> openContentEditDialog()
            9 -> changeReplaceRuleState()
            10 -> openChapterList()
            11 -> openSearchActivity(null)
            12 -> ReadBook.syncProgress(
                { progress -> sureNewProgress(progress) },
                { toastOnUi(R.string.upload_book_success) },
                { toastOnUi(R.string.sync_book_progress_success) }
            )
            13 -> {
                if (BaseReadAloudService.isPlay()) {
                    ReadAloud.pause(this)
                } else {
                    ReadAloud.resume(this)
                }
            }
            else -> showActionMenu()
        }
    }

    private fun requestEpubWebSelection(
        page: EpubCorePage,
        pageIndex: Int,
        action: EpubWebSelectionAction,
        x: Float,
        y: Float,
        generation: Long,
        pageKey: String
    ) {
        val book = ReadBook.book?.takeIf { it.isEpub } ?: return
        val config = binding.epubReadView.layoutConfig ?: return
        val requestSeq = epubCoreRequestSeq
        val chapterIndex = page.chapterIndex
        lifecycleScope.launch(IO) {
            val payload = runCatching {
                EpubCoreProvider.selectText(
                    book = book,
                    page = page,
                    chapterIndex = chapterIndex,
                    pageIndex = pageIndex,
                    config = config,
                    action = action,
                    x = x,
                    y = y
                )
            }.onFailure {
                AppLog.putDebug("EPUB Web selection failed: ${it.localizedMessage}", it)
            }.getOrNull()
            withContext(Main.immediate) {
                if (requestSeq != epubCoreRequestSeq || !epubCoreActive) return@withContext
                if (!binding.epubReadView.isSelectionRequestCurrent(generation, pageKey, chapterIndex, pageIndex)) {
                    AppLog.putDebug(
                        "EPUB Web selection stale: action=$action chapter=$chapterIndex page=$pageIndex generation=$generation"
                    )
                    return@withContext
                }
                val anchor = payload?.let { binding.epubReadView.applyWebSelectionPayload(it) }
                if (payload != null) {
                    AppLog.putDebug(
                        "EPUB Web selection apply: action=$action chapter=$chapterIndex page=$pageIndex " +
                            "generation=$generation text=${payload.selectedText.length} rects=${payload.rects.size} " +
                            "hit=${payload.hitX},${payload.hitY} applied=${anchor != null}"
                    )
                }
                if (anchor != null) {
                    binding.epubReadView.deferOrShowSelectionMenu(anchor)
                } else if (action == EpubWebSelectionAction.SelectWord) {
                    AppLog.putDebug("EPUB Web selection empty: chapter=$chapterIndex page=$pageIndex")
                    binding.epubReadView.selectTextAtCanvasFallback(x, y)?.let { fallbackAnchor ->
                        binding.epubReadView.deferOrShowSelectionMenu(fallbackAnchor)
                    }
                }
            }
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        viewModel.initReadBookConfig(intent)
        // 3.13：**本次"进入阅读页"**武装首屏模板轮次（每进入一次展示一次；翻页/切章不重开）
        armTextLoadingRound()
        binding.root.post {
            AppLog.put("read-init: schedule, source=postCreate")
            // NF-06：窗口四角跟随屏幕圆角（直角屏 / 平板 / 分屏下策略自动不裁切，保持现状）
            ScreenCornerApplier.applyIfPossible(this, AppConfig.readScreenCorner)
            // R-01：段落面点击/滚动回调（滚动停止即写回字符偏移，与分页模式同语义）
            binding.paragraphReadView.onTap = ::onParagraphTap
            binding.paragraphReadView.onOffsetChanged = { offset ->
                if (paragraphActive) {
                    ReadBook.durChapterPos = offset
                    ReadBook.saveRead()
                }
            }
            viewModel.initData(intent)
        }
        justInitData = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val openReadAloudPanel = requestOpenReadAloudPanelFromIntent(intent)
        if (openReadAloudPanel &&
            BaseReadAloudService.isRun &&
            intent.getStringExtra("bookUrl") == ReadBook.book?.bookUrl
        ) {
            openPendingReadAloudPanel()
            return
        }
        if (consumeGlobalReadAloudPanelOpen()) {
            return
        }
        // 3.13：`singleTask` 下"再次打开这本书"走本回调（复用实例）⇒ 同属"进入阅读页"，须重新武装轮次
        armTextLoadingRound()
        viewModel.initData(intent) {
            if (openReadAloudPanel) {
                openPendingReadAloudPanel()
            }
            consumeGlobalReadAloudPanelOpen()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        upSystemUiVisibility()
        if (hasFocus) {
            binding.readMenu.upBrightnessState()
        } else if (!menuLayoutIsVisible) {
            ReadBook.cancelPreDownloadTask()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val readerNightMode = if (AppConfig.themeMode == "0") {
            newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        } else {
            AppConfig.isNightTheme
        }
        val readerNightModeChanged = readerNightMode != lastReaderNightMode
        lastReaderNightMode = readerNightMode
        upSystemUiVisibility()
        binding.readView.upStatusBar()
        if (epubCoreActive) {
            refreshEpubCoreAfterConfigurationChange()
        } else if (readerNightModeChanged) {
            binding.readView.refreshVisualStyle()
        }
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        if (!isTopResumedActivity) {
            ReadBook.cancelPreDownloadTask()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onResume() {
        super.onResume()
        ReadBook.readStartTime = System.currentTimeMillis()
        if (bookChanged) {
            bookChanged = false
            ReadBook.callBack = WeakReference(this)
            viewModel.initData(intent)
            justInitData = true
        } else {
            //web端阅读时，app处于阅读界面，本地记录会覆盖web保存的进度，在此处恢复
            ReadBook.webBookProgress?.let {
                ReadBook.setProgress(it)
                ReadBook.webBookProgress = null
            }
        }
        upSystemUiVisibility()
        registerReceiver(timeBatteryReceiver, timeBatteryReceiver.filter)
        binding.readView.upTime()
        screenOffTimerStart()
        // 网络监听，当从无网切换到网络环境时同步进度（注意注册的同时就会收到监听，因此界面激活时无需重复执行同步操作）
        networkChangedListener.register()
        networkChangedListener.onNetworkChanged = {
            // 当网络是可用状态且无需初始化时同步进度（初始化中已有同步进度逻辑）
            if (AppConfig.syncBookProgressPlus && NetworkUtils.isAvailable() && !justInitData && ReadBook.inBookshelf) {
                ReadBook.syncProgress({ progress -> sureNewProgress(progress) })
            }
        }
        binding.readAloudPlayerPanel.setForegroundActive(true)
        if (pendingReadAloudPanelIntentOpen && BaseReadAloudService.isRun) {
            binding.readAloudPlayerPanel.post {
                openPendingReadAloudPanel()
            }
        }
        binding.readAloudPlayerPanel.post {
            consumeGlobalReadAloudPanelOpen()
        }
        // 动效生命周期（4.15 C6）：回到前台恢复装饰动效（离页时已停）
        templateBackend?.setMotionPaused(false)
        // 「设置完立刻看到变化」：从模板管理页/主题设置返回时按契约键比对，变化即重载当前章
        refreshReadSurfaceIfContractChanged()
        // R25.5：读屏开启时挂载悬浮翻页按钮，并监听读屏开关变化
        a11yManager = getSystemService(AccessibilityManager::class.java)
        a11yManager?.addTouchExplorationStateChangeListener(touchExplorationListener)
        syncA11yFloatingNav()
    }

    /** R25.5：根据读屏开关与用户偏好同步悬浮翻页 overlay（不改 activity_book_read 层级） */
    private fun syncA11yFloatingNav() {
        val touchExplorationEnabled =
            a11yManager?.isTouchExplorationEnabled == true ||
                getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        val overlay = a11yNavOverlay ?: ReaderA11yOverlay(
            activity = this,
            root = binding.root,
            onPrev = { keyPage(PageDirection.PREV) },
            onNext = { keyPage(PageDirection.NEXT) },
        ).also { a11yNavOverlay = it }
        overlay.update(
            touchExplorationEnabled = touchExplorationEnabled,
            userEnabled = getPrefBoolean(PreferKey.readerA11yFloatingNavEnabled, true),
        )
    }

    /**
     * 触摸期间停装饰动效（4.15 C6：拖动/长按跟手 + 省电）。
     *
     * 为什么放在 Activity 的派发口：沙箱**看不到**宿主的手势；而"用户此刻在拖"只有宿主知道。
     * 只在 DOWN/UP/CANCEL 三点下发（每次一条白名单消息，不是每帧），代价可忽略。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (templateActive) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> templateBackend?.setMotionPaused(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    templateBackend?.setMotionPaused(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        a11yManager?.removeTouchExplorationStateChangeListener(touchExplorationListener)
        binding.readAloudPlayerPanel.setForegroundActive(false)
        autoPageStop()
        backupJob?.cancel()
        // 动效生命周期（4.15 C6）：离页即停装饰动效（省电降温；回前台 onResume 恢复）
        templateBackend?.setMotionPaused(true)
        if (templateActive) {
            saveTemplatePosition()
        } else if (textRichActive) {
            saveTextRichPosition()
        }
        ReadBook.upReadTime(forceWidgetUpdate = true)
        if (isFinishing) {
            ImageProvider.clear()
        } else {
            ImageProvider.trimMemory()
        }
        ReadBook.saveRead()
        // CT-05：离页必须立刻落盘（saveRead 已改为 800ms 合并，不 flush 会丢最后一页进度）
        ReadBook.flushReadProgress()
        ReadBook.cancelPreDownloadTask()
        unregisterReceiver(timeBatteryReceiver)
        upSystemUiVisibility()
        if (ReadBook.inBookshelf) {
            if (AppConfig.syncBookProgressPlus) {
                ReadBook.syncProgress()
            } else {
                ReadBook.uploadProgress()
            }
        }
        justInitData = false
        networkChangedListener.unRegister()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.book_read, menu)
        menu.iconItemOnLongClick(R.id.menu_change_source) {
            modernMenuPopup = ModernActionPopup.showFromMenu(
                it,
                R.menu.book_read_change_source,
                modernMenuPopup,
                onClick = ::onMenuItemClick
            )
        }
        menu.iconItemOnLongClick(R.id.menu_refresh) {
            modernMenuPopup = ModernActionPopup.showFromMenu(
                it,
                R.menu.book_read_refresh,
                modernMenuPopup,
                onClick = ::onMenuItemClick
            )
        }
        binding.readMenu.refreshMenuColorFilter()
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        this.menu = menu
        upMenu()
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onMenuOpened(featureId: Int, menu: Menu): Boolean {
        menu.findItem(R.id.menu_same_title_removed)?.isChecked =
            ReadBook.curTextChapter?.sameTitleRemoved == true
        return super.onMenuOpened(featureId, menu)
    }

    /**
     * 更新菜单
     */
    private fun upMenu() {
        val menu = menu ?: return
        // AD-06：先恢复上轮被主题化桥接收起的项，让下面的可见性判定照常生效
        ThemedOverflowMenu.reset(menu)
        val book = ReadBook.book ?: return
        val onLine = !book.isLocal
        // AD-26：「正文处理」改为子菜单后需递归遍历，否则子项可见性/勾选态不会刷新
        fun applyItemState(menuItem: MenuItem) {
            when (menuItem.groupId) {
                R.id.menu_group_on_line -> menuItem.isVisible = onLine
                R.id.menu_group_local -> menuItem.isVisible = !onLine
                R.id.menu_group_text -> menuItem.isVisible = book.isLocalTxt
                R.id.menu_group_epub -> {
                    menuItem.isVisible = book.isEpub
                    when (menuItem.itemId) {
                        R.id.menu_epub_schedule_mode -> {
                            menuItem.isVisible = isEpubCoreMode()
                            menuItem.title =
                                "${getString(R.string.epub_core_schedule_mode)} (${getString(currentEpubCoreSchedule().titleRes)})"
                        }
                    }
                }
                else -> when (menuItem.itemId) {
                    R.id.menu_enable_replace -> menuItem.isChecked = book.getUseReplaceRule()
                    R.id.menu_same_title_removed ->
                        menuItem.isChecked = ReadBook.curTextChapter?.sameTitleRemoved == true
                    R.id.menu_re_segment -> menuItem.isChecked = book.getReSegment()
                    // 原 menu_group_epub 组内两项已移入「正文处理」子菜单（组 ID 不再生效，按 itemId 判定）
                    R.id.menu_del_ruby_tag -> {
                        menuItem.isVisible = book.isEpub
                        menuItem.isChecked = book.getDelTag(Book.rubyTag)
                    }
                    R.id.menu_del_h_tag -> {
                        menuItem.isVisible = book.isEpub
                        menuItem.isChecked = book.getDelTag(Book.hTag)
                    }
                    // R-01：段落模式（EPUB 走独立阅读面，不提供该开关）
                    R.id.menu_paragraph_mode -> {
                        menuItem.isVisible = !book.isEpub
                        menuItem.isChecked = paragraphActive
                    }
                    // T1-35：段评开关改为正式偏好（原被 BUILD_DEBUG 锁死 ⇒ 正式包永远看不到）
                    R.id.menu_enable_review -> {
                        menuItem.isVisible = true
                        menuItem.isChecked = AppConfig.enableReview
                    }

                    // CT-11：段评入口只在「开关开 + 书源有段评规则」时出现
                    R.id.menu_chapter_review -> {
                        menuItem.isVisible = AppConfig.enableReview &&
                            ChapterReviewService.hasReviewRule(ReadBook.bookSource)
                    }

                    R.id.menu_reverse_content -> menuItem.isVisible = onLine
                    R.id.menu_paragraph_rule_manage -> menuItem.isVisible = !book.isEpub
                }
            }
        }
        fun walk(menu: Menu) {
            for (i in 0 until menu.size()) {
                val item = menu.getItem(i) ?: continue
                applyItemState(item)
                item.subMenu?.let { walk(it) }
            }
        }
        walk(menu)
        // AD-06：框架 Toolbar 溢出用静态色（不随装扮主题/日夜），收口到 ModernActionPopup
        ThemedOverflowMenu.sync(this, menu, ::onMenuItemClick)
        lifecycleScope.launch {
            val show = ReadBook.inBookshelf && withContext(IO) {
                AppWebDav.isOk
            }
            menu.findItem(R.id.menu_get_progress)?.isVisible = show
            menu.findItem(R.id.menu_cover_progress)?.isVisible = show
            // 异步可见性落定后再同步一次，避免漏项回落到框架溢出
            ThemedOverflowMenu.sync(this@ReadBookActivity, menu, ::onMenuItemClick)
        }
    }

    /**
     * 菜单
     */
    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_change_source,
            R.id.menu_book_change_source -> {
                binding.readMenu.runMenuOut()
                ReadBook.book?.let {
                    showDialogFragment(ChangeBookSourceDialog(it.name, it.author))
                }
            }

            R.id.menu_chapter_change_source -> lifecycleScope.launch {
                val book = ReadBook.book ?: return@launch
                val chapter =
                    appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                        ?: return@launch
                binding.readMenu.runMenuOut()
                showDialogFragment(
                    ChangeChapterSourceDialog(book.name, book.author, chapter.index, chapter.title)
                )
            }

            // S-16：以当前书的 origin 重导入该书源。
            // 复用既有导入弹框（comparisonSource 对同 origin 已存在源走"更新态"，
            // SourceHelp.insertBookSource 为 REPLACE ⇒ 不会产生重复源）。
            R.id.menu_reimport_source -> {
                binding.readMenu.runMenuOut()
                ReadBook.book?.origin?.takeIf { it.isNotBlank() }?.let { origin ->
                    showDialogFragment(ImportBookSourceDialog(origin))
                }
            }

            R.id.menu_refresh,
            R.id.menu_refresh_dur -> {
                if (ReadBook.bookSource == null) {
                    upContent()
                } else {
                    ReadBook.book?.let {
                        ReadBook.curTextChapter = null
                        binding.readView.upContent()
                        viewModel.refreshContentDur(it)
                    }
                }
            }

            R.id.menu_refresh_after -> {
                if (ReadBook.bookSource == null) {
                    upContent()
                } else {
                    ReadBook.book?.let {
                        ReadBook.clearTextChapter()
                        binding.readView.upContent()
                        viewModel.refreshContentAfter(it)
                    }
                }
            }

            R.id.menu_refresh_all -> {
                if (ReadBook.bookSource == null) {
                    upContent()
                } else {
                    ReadBook.book?.let {
                        refreshContentAll(it)
                    }
                }
            }

            R.id.menu_download -> showDownloadDialog()
            R.id.menu_tts_prebuild -> showTtsPrebuildDialog()
            R.id.menu_add_bookmark -> addBookmark()
            R.id.menu_add_scene_bookmark -> addSceneBookmarkFromReadMenu()
            R.id.menu_scene_bookmark_list -> openSceneBookmarkLibrary()
            R.id.menu_highlight_rule -> startActivity<HighlightRuleActivity>()
            R.id.menu_clear_chapter_highlights -> confirmClearChapterHighlights()
            R.id.menu_simulated_reading -> showSimulatedReading()
            R.id.menu_edit_content -> openContentEditDialog()
            R.id.menu_update_toc -> ReadBook.book?.let {
                if (it.isEpub) {
                    BookHelp.clearCache(it)
                    EpubFile.clear()
                    // 同名替换/重导入后核心引擎的内存 holder + 磁盘布局缓存必须一起失效，
                    // 否则目录已刷新但分页仍取旧章节（索引错位/越界）
                    EpubCoreProvider.clearBookCache(it)
                }
                if (it.isMobi) {
                    MobiFile.clear()
                }
                loadChapterList(it)
            }

            R.id.menu_enable_replace -> changeReplaceRuleState()
            R.id.menu_re_segment -> ReadBook.book?.let {
                it.setReSegment(!it.getReSegment())
                item.isChecked = it.getReSegment()
                ReadBook.saveRead(fullUpdate = true)
                ReadBook.reloadCurrentContent("re-segment")
            }

            // R-01：段落阅读模式开关（与分页模式互切，进度同源）
            R.id.menu_paragraph_mode -> {
                item.isChecked = !item.isChecked
                switchParagraphMode(item.isChecked)
                item.isChecked = paragraphActive
            }

            // T1-35：切换后重排当前章节（标题段评图参与标题行排版）
            R.id.menu_enable_review -> {
                AppConfig.enableReview = !AppConfig.enableReview
                item.isChecked = AppConfig.enableReview
                ReadBook.loadContent(false)
            }

            // CT-11：打开本章段评
            R.id.menu_chapter_review -> showDialogFragment(ChapterReviewDialog())

            R.id.menu_del_ruby_tag -> {
                item.isChecked = !item.isChecked
                toggleDelTag(Book.rubyTag, "delete-ruby-tag")
            }

            R.id.menu_del_h_tag -> {
                item.isChecked = !item.isChecked
                toggleDelTag(Book.hTag, "delete-h-tag")
            }

            R.id.menu_epub_schedule_mode -> showEpubCoreScheduleModeDialog()
            R.id.menu_read_menu_edit -> startActivity<ReadMenuButtonManageActivity>()

            R.id.menu_page_anim -> showPageAnimConfig {
                binding.readView.upPageAnim()
                if (epubCoreActive) {
                    ReadBook.book?.takeIf { it.isEpub }?.let { book ->
                        cancelEpubCoreForegroundHard(book)
                        cancelEpubCorePrefetchHard(book)
                    }
                    loadEpubCoreContent(resetPageOffset = false, keepCurrentPageUntilReady = true)
                } else {
                    ReadBook.relayoutCurrentContent("page-anim")
                }
            }

            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_toc_regex -> showDialogFragment(
                TxtTocRuleDialog(ReadBook.book?.tocUrl)
            )

            R.id.menu_reverse_content -> ReadBook.book?.let {
                viewModel.reverseContent(it)
            }

            R.id.menu_set_charset -> showCharsetConfig()
            R.id.menu_image_style -> {
                val imgStyles =
                    arrayListOf(
                        Book.imgStyleDefault, Book.imgStyleFull, Book.imgStyleText,
                        Book.imgStyleSingle
                    )
                showComposeChoiceListDialog(
                    getString(R.string.image_style),
                    imgStyles
                ) { index ->
                    val imageStyle = imgStyles[index]
                    ReadBook.book?.setImageStyle(imageStyle)
                    if (imageStyle == Book.imgStyleSingle) {
                        ReadBook.book?.setPageAnim(0)  // 切换图片样式single后，自动切换为覆盖
                        binding.readView.upPageAnim()
                    }
                    ReadBook.saveRead(fullUpdate = true)
                    ReadBook.reloadCurrentContent("image-style")
                }
            }

            R.id.menu_get_progress -> ReadBook.book?.let {
                viewModel.syncBookProgress(it) { progress ->
                    sureSyncProgress(progress)
                }
            }

            R.id.menu_cover_progress -> ReadBook.book?.let {
                ReadBook.uploadProgress(true) { toastOnUi(R.string.upload_book_success) }
            }

            R.id.menu_same_title_removed -> {
                ReadBook.book?.let {
                    val contentProcessor = ContentProcessor.get(it)
                    val textChapter = ReadBook.curTextChapter
                    if (textChapter != null
                        && !textChapter.sameTitleRemoved
                        && !BookHelp.getChapterCacheFileNames(it, textChapter.chapter, "nr")
                            .any(contentProcessor.removeSameTitleCache::contains)
                    ) {
                        toastOnUi("未找到可移除的重复标题")
                    }
                }
                viewModel.reverseRemoveSameTitle()
            }

            R.id.menu_effective_replaces -> showDialogFragment<EffectiveReplacesDialog>()

            R.id.menu_paragraph_rule_manage -> ReadBook.book?.let {
                startActivity<ParagraphRuleManageActivity> {
                    putExtra("bookUrl", it.bookUrl)
                }
            }

            R.id.menu_help -> showHelp()
        }
        return super.onCompatOptionsItemSelected(item)
    }

    private fun refreshContentAll(book: Book) {
        viewModel.refreshContentAll(book)
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        return onCompatOptionsItemSelected(item)
    }

    /**
     * 按键拦截,显示菜单
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val action = event.action
        val isDown = action == 0

        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (isDown && !binding.readMenu.canShowMenu) {
                binding.readMenu.runMenuIn()
                return true
            }
            if (!isDown && !binding.readMenu.canShowMenu) {
                binding.readMenu.canShowMenu = true
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 鼠标滚轮事件
     */
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (0 != (event.source and InputDevice.SOURCE_CLASS_POINTER)) {
            if (event.action == MotionEvent.ACTION_SCROLL) {
                val axisValue = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                LogUtils.d("onGenericMotionEvent", "axisValue = $axisValue")
                // 获得垂直坐标上的滚动方向
                if (axisValue < 0.0f) { // 滚轮向下滚
                    mouseWheelPage(PageDirection.NEXT, axisValue)
                } else { // 滚轮向上滚
                    mouseWheelPage(PageDirection.PREV, axisValue)
                }
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    /**
     * 按键事件
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuLayoutIsVisible) {
            return super.onKeyDown(keyCode, event)
        }
        val longPress = event.repeatCount > 0
        when {
            isPrevKey(keyCode) -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            isNextKey(keyCode) -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeyPage(PageDirection.PREV, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeyPage(PageDirection.NEXT, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_PAGE_UP -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            KeyEvent.KEYCODE_PAGE_DOWN -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }

            KeyEvent.KEYCODE_SPACE -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    /**
     * 松开按键事件
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (volumeKeyPage(PageDirection.NONE, false)) {
                    return true
                }
            }

        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * view触摸,文字选择
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean = binding.run {
        if (!binding.readView.isTextSelected && !(epubCoreActive && binding.epubReadView.isTextSelected)) {
            return false
        }
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                textActionMenu.dismiss()
                if (epubCoreActive) {
                    binding.epubReadView.beginSelectionHandleDrag()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (v.id) {
                    R.id.cursor_left -> {
                        if (epubCoreActive) {
                            binding.epubReadView.selectStartMoveOnScreen(event.rawX, event.rawY - cursorLeft.height / 2f)
                        } else if (!readView.curPage.getReverseStartCursor()) {
                            readView.curPage.selectStartMove(
                                event.rawX + cursorLeft.width,
                                event.rawY - cursorLeft.height
                            )
                        } else {
                            readView.curPage.selectEndMove(
                                event.rawX - cursorRight.width,
                                event.rawY - cursorRight.height
                            )
                        }
                    }

                    R.id.cursor_right -> {
                        if (epubCoreActive) {
                            binding.epubReadView.selectEndMoveOnScreen(event.rawX, event.rawY - cursorRight.height / 2f)
                        } else if (readView.curPage.getReverseEndCursor()) {
                            readView.curPage.selectStartMove(
                                event.rawX + cursorLeft.width,
                                event.rawY - cursorLeft.height
                            )
                        } else {
                            readView.curPage.selectEndMove(
                                event.rawX - cursorRight.width,
                                event.rawY - cursorRight.height
                            )
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                readView.curPage.resetReverseCursor()
                if (epubCoreActive) {
                    binding.epubReadView.endSelectionHandleDrag()
                } else {
                    showTextActionMenu()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (epubCoreActive) {
                    binding.epubReadView.cancelSelectionHandleDrag()
                }
            }
        }
        return true
    }

    /**
     * 更新文字选择开始位置
     */
    override fun upSelectedStart(x: Float, y: Float, top: Float) = binding.run {
        cursorLeft.x = x - cursorLeft.width
        cursorLeft.y = y
        cursorLeft.visible(true)
        textMenuPosition.x = x
        textMenuPosition.y = top
    }

    /**
     * 更新文字选择结束位置
     */
    override fun upSelectedEnd(x: Float, y: Float) = binding.run {
        cursorRight.x = x
        cursorRight.y = y
        cursorRight.visible(true)
    }

    /**
     * 取消文字选择
     */
    override fun onCancelSelect() = binding.run {
        if (epubCoreActive) {
            clearEpubSelectionUi()
        } else {
            cursorLeft.invisible()
            cursorRight.invisible()
            textActionMenu.dismiss()
        }
    }

    private fun hideEpubSelectionUi() = binding.run {
        cursorLeft.invisible()
        cursorRight.invisible()
        textActionMenu.dismiss()
    }

    private fun clearEpubSelectionUi() = binding.run {
        textActionMenu.dismiss()
        cursorLeft.invisible()
        cursorRight.invisible()
        epubReadView.clearSelection(notify = false)
    }

    override fun onLongScreenshotTouchEvent(event: MotionEvent): Boolean {
        return binding.readView.onTouchEvent(event)
    }

    /**
     * 显示文本操作菜单
     */
    override fun showTextActionMenu() {
        val navigationBarHeight =
            if (!ReadBookConfig.hideNavigationBar && navigationBarGravity == Gravity.BOTTOM)
                binding.navigationBar.height else 0
        val startX = binding.textMenuPosition.x.toInt()
        val topY = binding.textMenuPosition.y.toInt()
        val endX = binding.cursorRight.x.toInt()
        val startBottomY = binding.cursorLeft.y.toInt() + binding.cursorLeft.height
        val endBottomY = binding.cursorRight.y.toInt() + binding.cursorRight.height
        val centerX = ((startX + endX) / 2f).toInt()
        val bottomY = maxOf(startBottomY, endBottomY)
        lastTextMenuAnchor = ReadAiFloatingPanel.Anchor(
            centerX = centerX,
            topY = topY,
            bottomY = bottomY
        )
        textActionMenu.show(
            binding.root,
            binding.root.height + navigationBarHeight,
            startX,
            topY,
            startBottomY,
            endX,
            endBottomY,
            navigationBarHeight
        )
    }

    private fun showEpubTextActionMenu(
        startX: Float,
        topY: Float,
        endX: Float,
        bottomY: Float,
        startBottomY: Float = bottomY,
        endBottomY: Float = bottomY
    ) = binding.run {
        val navigationBarHeight =
            if (!ReadBookConfig.hideNavigationBar && navigationBarGravity == Gravity.BOTTOM)
                binding.navigationBar.height else 0
        val start = startX.toInt()
        val top = topY.toInt()
        val end = endX.toInt()
        val bottom = endBottomY.toInt()
        cursorLeft.x = startX - cursorLeft.width
        cursorLeft.y = startBottomY
        cursorRight.x = endX
        cursorRight.y = endBottomY
        cursorLeft.visible(true)
        cursorRight.visible(true)
        textMenuPosition.x = (startX + endX) / 2f
        textMenuPosition.y = topY
        lastTextMenuAnchor = ReadAiFloatingPanel.Anchor(
            centerX = ((startX + endX) / 2f).toInt(),
            topY = top,
            bottomY = bottom
        )
        textActionMenu.show(
            root,
            root.height + navigationBarHeight,
            start,
            top,
            endBottomY.toInt(),
            end,
            endBottomY.toInt(),
            navigationBarHeight
        )
    }

    /**
     * 当前选择的文本
     */
    override val selectedText: String
        get() = if (epubCoreActive) {
            binding.epubReadView.getSelectedText()
        } else {
            binding.readView.getSelectText()
        }

    /**
     * 文本选择菜单操作
     */
    override fun onMenuItemSelected(itemId: Int): Boolean {
        when (itemId) {
            R.id.menu_web_search -> {
                showDialogFragment(SelectionWebSearchDialog(selectedText))
                return true
            }

            R.id.menu_aloud -> {
                handleSelectedTextReadAloud()
                return true
            }

            R.id.menu_bookmark -> binding.readView.curPage.let {
                val bookmark = it.createBookmark()
                if (bookmark == null) {
                    toastOnUi(R.string.create_bookmark_error)
                } else {
                    showDialogFragment(BookmarkDialog(bookmark))
                }
                return true
            }

            R.id.menu_replace -> {
                val scopes = arrayListOf<String>()
                ReadBook.book?.name?.let {
                    scopes.add(it)
                }
                ReadBook.bookSource?.bookSourceUrl?.let {
                    scopes.add(it)
                }
                val text = selectedText.lineSequence().map { it.trim() }.joinToString("\n")
                replaceActivity.launch(
                    ReplaceEditActivity.startIntent(
                        this,
                        pattern = text,
                        scope = scopes.joinToString(";")
                    )
                )
                return true
            }

            R.id.menu_dict -> {
                showDialogFragment(DictDialog(selectedText))
                return true
            }
            R.id.menu_ask_ai -> {
                askAiBySelection()
                return true
            }
            R.id.menu_generate_image -> {
                generateImageBySelection()
                return true
            }
            R.id.menu_share_image -> {
                showShareNotePreviewOverlay(selectedText)
                return true
            }

            R.id.menu_highlight -> {
                addHighlightFromSelection()
                return true
            }

            R.id.menu_edit_here -> {
                openContentEditDialog(selectedReadPositionOrNull(notifyMissing = true))
                return true
            }

            R.id.menu_ai_purify -> {
                purifyBySelection()
                return true
            }

            R.id.menu_scene_bookmark -> {
                addSceneBookmarkBySelection()
                return true
            }
        }
        return false
    }

    /**
     * Q-N4：选中文字 AI 净化。
     *
     * 选区为空（如过短的点选）时直接返回，避免把空串发给模型；Epub 原生选区同样走该分支。
     */
    private fun purifyBySelection() {
        val text = selectedText
        if (text.isBlank()) return
        purifyText(text)
    }

    /** Q-N4：统一的净化入口（划词菜单与阅读菜单「AI 净化本段」共用） */
    private fun purifyText(text: String) {
        showDialogFragment(AiPurifyDialog.create(text))
    }

    /**
     * R14（B3）：内容编辑器统一入口。
     *
     * - 传入选区位置 ⇒ 编辑器 offset 优先，落点即选中位置；
     * - 传入 null（四个既有入口）⇒ 缺省回退阅读进度，保持既有行为不回归。
     */
    private fun openContentEditDialog(position: ReadSelectionPosition? = null) {
        showDialogFragment(ContentEditDialog.create(position))
    }

    /**
     * R14：取当前选区章内坐标；Epub 原生选区无章内坐标（返回 null）⇒ 由调用方回退进度定位。
     * @param notifyMissing 选中菜单入口为 true，缺定位信息时给出提示（不静默）
     */
    private fun selectedReadPositionOrNull(notifyMissing: Boolean = false): ReadSelectionPosition? {
        val position = if (epubCoreActive) null else binding.readView.getSelectedReadPosition()
        if (position == null && notifyMissing) {
            toastOnUi(R.string.edit_here_unsupported)
        }
        return position
    }

    /**
     * B2.5：由当前选文创建手动划线，并打开样式面板继续调整。
     *
     * - 划线先落库（默认淡黄填充），面板内改动即时写回（[onHighlightStyleChanged]）
     * - Epub 原生选区无章内坐标（[ContentTextView.getSelectedReadPosition] 返回 null）→ 降级提示
     * - 连点去抖：同微秒时间戳直接忽略
     */
    private fun addHighlightFromSelection() {
        val book = ReadBook.book ?: return
        val readView = binding.readView
        val pos = readView.getSelectedReadPosition()
        if (pos == null) {
            toastOnUi(R.string.highlight_not_supported_here)
            return
        }
        val text = selectedText
        if (text.isBlank()) return
        val nowUs = System.currentTimeMillis() * 1000
        if (nowUs == lastHighlightSubmitUs) return
        lastHighlightSubmitUs = nowUs
        val style = HighlightStyle(fill = 0x66FFEB3B.toInt())
        // W3-4.2：同存源坐标（该章上下文缺失时保持 -1，绘制侧回退渲染坐标）
        val sourceStart = ReadBook.toSourcePositionOrNull(pos.chapterIndex, pos.chapterPosition)
        val sourceEnd = sourceStart?.let {
            ReadBook.toSourcePositionOrNull(pos.chapterIndex, pos.chapterPosition + text.length)
        }
        val highlight = BookHighlight(
            time = nowUs,
            bookName = book.name,
            bookAuthor = book.author,
            chapterIndex = pos.chapterIndex,
            chapterPos = pos.chapterPosition,
            chapterPosEnd = pos.chapterPosition + text.length,
            chapterName = ReadBook.curTextChapter?.chapter?.title.orEmpty(),
            bookText = text,
            // R-04：文本锚快照（不随 bookText 后续编辑变化），供换源/重排后章内重定位
            anchorText = text,
            style = GSON.toJson(style),
            sourcePos = sourceStart ?: -1,
            sourcePosEnd = sourceEnd ?: -1
        )
        ReadBook.addHighlight(highlight)
        editingHighlight = highlight
        editingHighlightStyle = style
        val dialog = HighlightStyleDialog()
        highlightStyleDialog = dialog
        showDialogFragment(dialog)
    }

    // --- W8 9.3（REQ-32）：名场面书签 · 文字路径 ---

    /** 划词菜单入口：以选中文本 + 选区章内坐标创建名场面书签 */
    private fun addSceneBookmarkBySelection() {
        val book = ReadBook.book ?: return
        val pos = binding.readView.getSelectedReadPosition()
        if (pos == null) {
            // 与划线同口径（R.string.highlight_not_supported_here 的兄弟分支）：Epub 原生选区无章内坐标 ⇒ 明确提示，不静默
            toastOnUi(R.string.scene_bookmark_unsupported)
            return
        }
        val text = selectedText
        if (text.isBlank()) return
        saveSceneBookmark(
            book = book,
            chapterIndex = pos.chapterIndex,
            chapterPos = pos.chapterPosition,
            text = text
        )
    }

    /** 阅读菜单入口：以当前阅读位置创建名场面书签（无选中文本，描述走章节名兜底） */
    private fun addSceneBookmarkFromReadMenu() {
        val book = ReadBook.book ?: return
        saveSceneBookmark(
            book = book,
            chapterIndex = ReadBook.durChapterIndex,
            chapterPos = ReadBook.durChapterPos,
            text = ""
        )
    }

    /** 阅读菜单入口：查看本书名场面（库页按书过滤） */
    private fun openSceneBookmarkLibrary() {
        val book = ReadBook.book ?: return
        startActivity(SceneBookmarkActivity.bookIntent(this, book.bookUrl, book.name, book.author))
    }

    private fun saveSceneBookmark(book: Book, chapterIndex: Int, chapterPos: Int, text: String) {
        val bookmark = SceneBookmark(
            bookUrl = book.bookUrl,
            bookName = book.name,
            bookAuthor = book.author,
            chapterIndex = chapterIndex,
            chapterName = sceneChapterName(book.bookUrl, chapterIndex),
            contentKind = SceneBookmarkHelper.KIND_TEXT,
            anchor = SceneBookmarkHelper.textAnchor(chapterPos),
            text = text
        )
        // 落库即反馈（AI 描述异步回写，不阻塞阅读；AI 未配置时 desc 取原文片段）
        SceneBookmarkHelper.addAndDescribe(
            bookmark = bookmark,
            onSaved = { toastOnUi(R.string.scene_bookmark_added) }
        )
    }

    /** 章节名取值：当前章优先用已加载章节，其它章查库（查不到留空，展示端以书名兜底） */
    private fun sceneChapterName(bookUrl: String, chapterIndex: Int): String {
        if (chapterIndex == ReadBook.durChapterIndex) {
            ReadBook.curTextChapter?.chapter?.title?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return kotlin.runCatching {
            appDb.bookChapterDao.getChapter(bookUrl, chapterIndex)?.title.orEmpty()
        }.getOrDefault("")
    }

    // --- HighlightStyleDialog.StyleHost（B2.5 划线样式面板宿主）---
    override fun currentHighlightStyle(): HighlightStyle = editingHighlightStyle

    override fun onHighlightStyleChanged(style: HighlightStyle) {
        editingHighlightStyle = style
        // 划线已落库 → 同步 JSON 列并更新（内部触发重绘）
        editingHighlight?.let { highlight ->
            highlight.applyStyle(style)
            ReadBook.updateHighlight(highlight)
        }
    }

    override fun pickHighlightColor(dialogId: Int, initial: Int, withAlpha: Boolean) {
        // 与 D1 同源兜底：墨水屏态下预设可能为空数组 → 取另一组，仍为空则回退 0
        val primary = if (withAlpha) HighlightColors.bg else HighlightColors.text
        val secondary = if (withAlpha) HighlightColors.text else HighlightColors.bg
        val presets = if (primary.isEmpty()) secondary else primary
        val seed = if (initial != 0) initial else presets.firstOrNull() ?: 0
        val dialog = ColorPickerDialog.newBuilder()
            .setColor(seed)
            .setShowAlphaSlider(withAlpha)
            .setDialogType(ColorPickerDialog.TYPE_PRESETS)
            .setPresets(presets)
            .setDialogId(dialogId)
            .create()
        dialog.setColorPickerDialogListener(this)
        dialog.setStyle(DialogFragment.STYLE_NO_FRAME, R.style.AppTheme_Light)
        dialog.show(supportFragmentManager, HL_STYLE_PICKER_TAG)
    }

    override fun pickHighlightFont(current: String) {
        showDialogFragment(FontSelectDialog())
    }

    // --- FontSelectDialog.CallBack（划线样式字体通道）---

    override val curFontPath: String get() = editingHighlightStyle.fontPath

    override fun selectFont(path: String) {
        onHighlightStyleChanged(editingHighlightStyle.copy(fontPath = path))
        highlightStyleDialog?.refresh()
    }

    /**
     * B2.5：清除本章划线 —— 一次点击会清空整章划线（破坏性）→ 先二次确认，并显示待删条数。
     */
    private fun confirmClearChapterHighlights() {
        val chapterIndex = ReadBook.curTextChapter?.chapter?.index ?: return
        val count = ReadBook.highlights.count { it.chapterIndex == chapterIndex }
        if (count == 0) {
            toastOnUi(R.string.highlight_clear_chapter_empty)
            return
        }
        // R10.3：原生 AlertDialog → Compose 弹层（只换弹层实现，不动阅读页 XML 层级）
        showComposeConfirmDialog(
            title = getString(R.string.highlight_clear_chapter),
            message = getString(R.string.highlight_clear_chapter_confirm, count),
            positiveText = getString(R.string.ok),
            negativeText = getString(R.string.cancel),
            onPositive = { ReadBook.clearChapterHighlights(chapterIndex) }
        )
    }

    private fun handleSelectedTextReadAloud() {
        val shouldReadContinuously =
            BaseReadAloudService.isRun || AppConfig.contentSelectSpeakMod == 1
        if (epubCoreActive) {
            if (shouldReadContinuously) {
                toastOnUi(R.string.epub_selection_read_aloud_unsupported)
            } else {
                speak(selectedText)
            }
            return
        }
        if (!shouldReadContinuously) {
            speak(selectedText)
            return
        }
        val position = binding.readView.getSelectedReadPosition()
        if (position == null) {
            toastOnUi(R.string.epub_selection_read_aloud_unsupported)
            return
        }
        ReadAloud.playFromPosition(
            context = this,
            bookUrl = position.bookUrl,
            chapterIndex = position.chapterIndex,
            chapterUrl = position.chapterUrl,
            chapterPosition = position.chapterPosition
        )
    }

    private fun askAiBySelection() {
        val prompt = selectedText.trim()
        if (prompt.isEmpty()) return
        openReadAiPanel(prompt)
    }

    private fun generateImageBySelection() {
        if (epubCoreActive) {
            toastOnUi(R.string.ai_image_insert_failed)
            return
        }
        if (AppConfig.aiCurrentImageProvider == null) {
            toastOnUi(R.string.ai_missing_config)
            return
        }
        val paragraph = currentSelectedParagraphForImage()
        if (paragraph == null) {
            toastOnUi(R.string.ai_image_no_selection)
            return
        }
        val prompt = selectedText.trim().ifBlank { paragraph.text.trim() }
        if (prompt.isBlank()) {
            toastOnUi(R.string.ai_image_no_selection)
            return
        }
        showDialogFragment(
            ReadSelectionImageDialog(
                prompt = prompt,
                paragraphIndex = paragraph.contentIndex,
                paragraphText = paragraph.text
            )
        )
    }

    private fun showShareNotePreviewOverlay(selection: String) {
        val text = selection.trim()
        if (text.isBlank()) return
        val payload = buildShareNotePayload(text)
        lifecycleScope.launch {
            val entries = runCatching {
                withContext(IO) {
                    ShareNoteTemplateManager.loadEntries()
                }
            }.getOrElse {
                AppLog.put("摘录分享模板加载失败\n${it.localizedMessage}", it, true)
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
                return@launch
            }
            val entry = entries.firstOrNull { it.dirName == ShareNoteTemplateManager.lastDirName() }
                ?: entries.firstOrNull()
            if (entry == null) {
                toastOnUi(R.string.share_note_no_template)
                return@launch
            }
            shareNotePreviewOverlay?.dismiss()
            shareNotePreviewOverlay = ShareNotePreviewOverlay.show(
                activity = this@ReadBookActivity,
                parent = binding.root,
                entry = entry,
                payload = payload
            )
        }
    }

    private fun buildShareNotePayload(text: String): ShareNoteImageRenderer.Payload {
        val book = ReadBook.book
        val now = Date()
        val goalConfig = ReadRecordWidgetStore.loadGoalConfig()
        val readTimeMs = book?.let { currentShareNoteReadTime(it, now.time) } ?: 0L
        val readTimeText = readTimeMs.takeIf { it > 0L }?.let(::formatShareNoteDuration).orEmpty()
        val progressText = currentShareNoteProgressText()
        val tags = book?.shareNoteTags().orEmpty()
        return ShareNoteImageRenderer.Payload(
            generatedAt = DateFormat.getDateTimeInstance().format(now),
            profile = ShareNoteImageRenderer.Profile(
                name = goalConfig.userName.orEmpty().ifBlank { "读者" },
                avatar = goalConfig.avatar
            ),
            book = ShareNoteImageRenderer.Book(
                title = book?.name.orEmpty().ifBlank { getString(R.string.book_name) },
                author = book?.getRealAuthor().orEmpty(),
                description = BookIntroUtils.listIntro(book?.getDisplayIntro()).orEmpty(),
                cover = book?.getDisplayCover()?.let(::normalizeShareNoteCoverUrl),
                type = tags,
                kind = tags,
                tags = tags,
                wordCountText = book?.wordCount.orEmpty(),
                readTimeText = readTimeText,
                readStatusText = readTimeText.takeIf { it.isNotBlank() }?.let { "阅读 $it" }.orEmpty(),
                readProgressText = progressText,
                readProgressPercent = parseShareNoteProgressPercent(progressText),
                lastReadTime = book?.durChapterTime?.takeIf { it > 0L }?.let {
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
                }.orEmpty()
            ),
            note = ShareNoteImageRenderer.Note(
                createAt = DateFormat.getDateInstance().format(now),
                sectionName = currentShareNoteChapterTitle(),
                description = text
            )
        )
    }

    private fun currentShareNoteReadTime(book: Book, now: Long): Long {
        val saved = appDb.readRecordDao.getReadTime(book.name) ?: 0L
        val live = if (AppConfig.enableReadRecord && ReadBook.book?.bookUrl == book.bookUrl) {
            (now - ReadBook.readStartTime).coerceAtLeast(0L)
        } else {
            0L
        }
        return saved + live
    }

    private fun formatShareNoteDuration(mss: Long): String {
        val days = mss / (1000 * 60 * 60 * 24)
        val hours = mss % (1000 * 60 * 60 * 24) / (1000 * 60 * 60)
        val minutes = mss % (1000 * 60 * 60) / (1000 * 60)
        val seconds = mss % (1000 * 60) / 1000
        val d = if (days > 0) getString(R.string.duration_day, days) else ""
        val h = if (hours > 0) getString(R.string.duration_hour, hours) else ""
        val m = if (minutes > 0) getString(R.string.duration_minute, minutes) else ""
        val s = if (seconds > 0 && days == 0L && hours == 0L) {
            getString(R.string.duration_second, seconds)
        } else {
            ""
        }
        return "$d$h$m$s".ifBlank { getString(R.string.duration_zero) }
    }

    private fun currentShareNoteProgressText(): String {
        return runCatching {
            if (epubCoreActive) {
                val page = binding.epubReadView.currentPage() ?: return@runCatching ""
                val chapterSize = currentShareNoteChapterSize()
                val chapterPageIndex = binding.epubReadView.currentChapterPageIndex()
                val chapterPageCount = binding.epubReadView.currentChapterPageCount()
                shareNoteProgressText(
                    chapterIndex = page.chapterIndex,
                    chapterSize = chapterSize,
                    pageIndex = chapterPageIndex,
                    pageSize = chapterPageCount
                )
            } else {
                currentTextShareNoteProgressText()
            }
        }.getOrDefault("")
    }

    private fun currentTextShareNoteProgressText(): String {
        val chapterSize = currentShareNoteChapterSize()
        if (chapterSize <= 0) return ""
        val textChapter = ReadBook.curTextChapter
        val currentPage = runCatching { binding.readView.curPage.textPage }.getOrNull()
        val chapterIndex = firstValidChapterIndex(
            chapterSize,
            textChapter?.chapter?.index,
            ReadBook.durChapterIndex,
            ReadBook.book?.durChapterIndex,
            currentPage?.takeIf { it.chapterSize > 0 }?.chapterIndex
        )
        val pageSize = textChapter?.pageSize?.takeIf { it > 0 }
            ?: currentPage?.pageSize?.takeIf { it > 0 }
            ?: 0
        val pageIndex = textChapter
            ?.getPageIndexByCharIndex(ReadBook.durChapterPos)
            ?.takeIf { it >= 0 }
            ?: currentPage?.index?.takeIf { it >= 0 }
            ?: 0
        return shareNoteProgressText(chapterIndex, chapterSize, pageIndex, pageSize)
    }

    private fun currentShareNoteChapterSize(): Int {
        return ReadBook.simulatedChapterSize.takeIf { it > 0 }
            ?: ReadBook.chapterSize.takeIf { it > 0 }
            ?: ReadBook.book?.simulatedTotalChapterNum()?.takeIf { it > 0 }
            ?: ReadBook.book?.totalChapterNum?.takeIf { it > 0 }
            ?: 0
    }

    private fun firstValidChapterIndex(chapterSize: Int, vararg candidates: Int?): Int {
        return candidates.firstOrNull { it != null && it in 0 until chapterSize } ?: 0
    }

    private fun parseShareNoteProgressPercent(progressText: String): Float? {
        val valueText = shareNoteProgressPercentRegex.find(progressText)
            ?.groupValues
            ?.getOrNull(1)
            ?: progressText.trim()
        return valueText.replace(',', '.')
            .toFloatOrNull()
            ?.div(100f)
            ?.coerceIn(0f, 1f)
    }

    private fun shareNoteProgressText(
        chapterIndex: Int,
        chapterSize: Int,
        pageIndex: Int,
        pageSize: Int
    ): String {
        if (chapterSize <= 0) return ""
        val safeChapterIndex = chapterIndex.coerceIn(0, chapterSize - 1)
        val safePageSize = pageSize.coerceAtLeast(0)
        val safePageIndex = if (safePageSize > 0) {
            pageIndex.coerceIn(0, safePageSize - 1)
        } else {
            0
        }
        val progress = if (safePageSize <= 0) {
            (safeChapterIndex + 1.0) / chapterSize.toDouble()
        } else {
            safeChapterIndex.toDouble() / chapterSize.toDouble() +
                (safePageIndex + 1.0) / safePageSize.toDouble() / chapterSize.toDouble()
        }.coerceIn(0.0, 1.0)
        return java.text.DecimalFormat("0.0%").format(progress)
    }

    private fun Book.shareNoteTags(): String {
        return customTag?.trim()?.takeIf { it.isNotBlank() }
            ?: kind?.trim()?.takeIf { it.isNotBlank() }
            ?: when {
                isAudio -> "音频"
                isEpub -> "EPUB"
                isMobi -> "MOBI"
                isLocalTxt -> "TXT"
                isLocal -> getString(R.string.local)
                else -> ""
            }
    }

    private fun currentShareNoteChapterTitle(): String {
        if (epubCoreActive) {
            epubCoreChapterTitle()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return ReadBook.curTextChapter?.chapter?.title
            ?: ReadBook.book?.durChapterTitle
            ?: ""
    }

    private fun normalizeShareNoteCoverUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isBlank()) return null
        if (value.startsWith("http", ignoreCase = true) ||
            value.startsWith("file:", ignoreCase = true) ||
            value.startsWith("content:", ignoreCase = true) ||
            value.startsWith("data:", ignoreCase = true)
        ) {
            return value
        }
        return runCatching {
            File(value).takeIf { it.exists() }?.toURI()?.toString()
        }.getOrNull() ?: value
    }

    private fun currentSelectedParagraphForImage(): SelectedParagraphForImage? {
        val textChapter = ReadBook.curTextChapter ?: return null
        val selectStartPos = binding.readView.curPage.selectStartPos
        if (!selectStartPos.isSelected()) return null
        val page = binding.readView.curPage.relativePage(selectStartPos.relativePagePos)
        val line = page.getLine(selectStartPos.lineIndex)
        if (line.paragraphNum <= 0 || line.isTitle) return null
        val paragraphs = textChapter.getParagraphs(pageSplit = false)
        val paragraph = paragraphs.firstOrNull { it.realNum == line.paragraphNum }
            ?: return null
        if (paragraph.firstLine.isTitle) return null
        val contentIndex = paragraph.sourceIndex.takeIf { it >= 0 } ?: return null
        return SelectedParagraphForImage(
            contentIndex = contentIndex,
            text = paragraph.text
        )
    }

    override fun openReadAssistant() {
        openReadAiPanel("")
    }

    override fun openReadAiSummary() {
        val modelConfig = AppConfig.aiSummaryModelConfig
        if (AppConfig.aiProviderForModel(modelConfig)?.baseUrl.isNullOrBlank()) {
            toastOnUi(R.string.ai_missing_config)
            return
        }
        if (!AppConfig.aiAssistantEnabled) {
            toastOnUi(R.string.ai_not_enabled)
            return
        }
        val book = ReadBook.book ?: run {
            toastOnUi(R.string.book_name)
            return
        }
        val textChapter = ReadBook.curTextChapter ?: run {
            toastOnUi(R.string.chapter_list)
            return
        }
        val chapter = textChapter.chapter
        val content = textChapter.getContent().trim()
        if (content.isBlank()) {
            toastOnUi(R.string.content_empty)
            return
        }
        val anchor = lastTextMenuAnchor
            ?: ReadAiFloatingPanel.Anchor(
                centerX = binding.root.width / 2,
                topY = binding.root.height / 4,
                bottomY = binding.root.height / 3
            )
        binding.readAiSummaryPanel.open(book, chapter, content, anchor)
    }

    private fun openReadAiPanel(prompt: String) {
        val modelConfig = AppConfig.aiAskModelConfig
        if (AppConfig.aiProviderForModel(modelConfig)?.baseUrl.isNullOrBlank()) {
            toastOnUi(R.string.ai_missing_config)
            return
        }
        if (!AppConfig.aiAssistantEnabled) {
            toastOnUi(R.string.ai_not_enabled)
            return
        }
        val book = ReadBook.book
        val chapter = ReadBook.curTextChapter?.chapter
        val anchor = lastTextMenuAnchor
            ?: ReadAiFloatingPanel.Anchor(
                centerX = binding.root.width / 2,
                topY = binding.root.height / 3,
                bottomY = binding.root.height / 2
            )
        binding.readAiPanel.open(
            ReadAiFloatingPanel.ReadContext(
                bookUrl = book?.bookUrl.orEmpty().ifBlank { book?.name.orEmpty() },
                bookName = book?.name.orEmpty(),
                author = book?.author.orEmpty(),
                sourceName = ReadBook.bookSource?.bookSourceName.orEmpty(),
                chapterTitle = chapter?.title.orEmpty(),
                chapterIndex = chapter?.index ?: ReadBook.durChapterIndex,
                selectedText = prompt
            ),
            anchor = anchor
        )
    }

    /**
     * 文本选择菜单操作完成
     */
    override fun onMenuActionFinally() = binding.run {
        if (epubCoreActive) {
            clearEpubSelectionUi()
        } else {
            textActionMenu.dismiss()
            readView.cancelSelect()
        }
    }

    private fun speak(text: String) {
        if (tts == null) {
            tts = TTS()
        }
        tts?.speak(text)
    }

    /**
     * 鼠标滚轮翻页
     */
    private fun mouseWheelPage(direction: PageDirection, distance: Float) {
        if (menuLayoutIsVisible || !AppConfig.mouseWheelPage) {
            return
        }
        if (epubCoreActive) {
            keyPage(direction)
            return
        }
        if (binding.readView.isScroll) {
            // 滚动视图时滚动,否则翻页
            (binding.readView.pageDelegate as? ScrollPageDelegate)?.curPage?.scroll((distance * 50).toInt())
        } else {
            keyPageDebounce(direction, mouseWheel = true, longPress = false)
        }
    }

    /**
     * 音量键翻页
     */
    private fun volumeKeyPage(direction: PageDirection, longPress: Boolean): Boolean {
        if (binding.readAloudPlayerPanel.isExpanded()) {
            return false
        }
        if (!AppConfig.volumeKeyPage) {
            return false
        }
        if (!AppConfig.volumeKeyPageOnPlay && BaseReadAloudService.isPlay()) {
            return false
        }
        handleKeyPage(direction, longPress)
        return true
    }

    private fun handleKeyPage(direction: PageDirection, longPress: Boolean) {
        if (AppConfig.keyPageOnLongPress || direction == PageDirection.NONE) {
            keyPage(direction)
        } else {
            keyPageDebounce(direction, longPress = longPress)
        }
    }

    private fun keyPageDebounce(
        direction: PageDirection,
        mouseWheel: Boolean = false,
        longPress: Boolean
    ) {
        if (longPress) {
            return
        }
        nextPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        prevPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        when (direction) {
            PageDirection.NEXT -> nextPageDebounce.invoke()
            PageDirection.PREV -> prevPageDebounce.invoke()
            else -> {}
        }
    }

    /**
     * 模板面**带过渡**地翻一页（4.20；用户报「页面动画呢？」）。
     *
     * 过渡形态由用户档位决定（`TemplateTurnMotion.specOf(ReadBook.pageAnim())` ⇒ `cover`/`slide`/
     * `linkedCover`/无动画），水墨屏档位已由 `ReadBook.pageAnim()` 收敛 ⇒ 此处无需再判 EInk。
     * 容器（`textRichReadView`）负责快照与移出动画；容器不支持（API<24）时内部直接执行 [action]。
     */
    private fun turnTemplatePage(direction: Int, action: () -> Unit) {
        val spec = TemplateTurnMotion.specOf(ReadBook.pageAnim())
        binding.textRichReadView.turnWithSnapshot(direction, spec, action)
    }

    private fun keyPage(direction: PageDirection) {
        if (epubCoreActive) {
            when (direction) {
                PageDirection.NEXT -> nextEpubPage()
                PageDirection.PREV -> previousEpubPage()
                else -> Unit
            }
            return
        }
        if (templateActive) {
            // 模板沙箱跨源 ⇒ 翻页必须下指令给沙箱（宿主改不了它的滚动），边界判据用沙箱回发的页码。
            // ⚠️ 翻页要走**带过渡**的通路（用户报「页面动画呢？」）：模板面只有一层可绘内容，
            // 过渡由"旧页快照移出 + 换页"做出来，形态按用户档位决定（见 `TemplateTurnMotion`）。
            val backend = templateBackend
            when (direction) {
                PageDirection.NEXT ->
                    if (backend == null || backend.edge().atBottom) {
                        ReadBook.moveToNextChapter(true)
                    } else {
                        turnTemplatePage(1) { backend.pageNext() }
                    }

                PageDirection.PREV ->
                    if (backend == null || backend.edge().atTop) {
                        ReadBook.moveToPrevChapter(true)
                    } else {
                        turnTemplatePage(-1) { backend.pagePrev() }
                    }

                else -> Unit
            }
            return
        }
        if (textRichActive) {
            val backend = textRichBackend
            val viewport = binding.readView.height.coerceAtLeast(1)
            when (direction) {
                // 章内还能滚就滚一屏；到章首/章末才切章（避免"到底了却切不了章"）
                PageDirection.NEXT ->
                    if (backend == null || backend.edge().atBottom) {
                        ReadBook.moveToNextChapter(true)
                    } else {
                        backend.scrollByPixels(viewport)
                    }

                PageDirection.PREV ->
                    if (backend == null || backend.edge().atTop) {
                        ReadBook.moveToPrevChapter(true)
                    } else {
                        backend.scrollByPixels(-viewport)
                    }

                else -> Unit
            }
            return
        }
        binding.readView.cancelSelect()
        binding.readView.pageDelegate?.isCancel = false
        // 3.13：canvas 面翻页是"切章"的 Activity 侧入口（章末翻页会经 delegate → `ReadBook.moveToNextChapter`）
        // ⇒ 先同步一次；真正切章时 `curTextChapter` 被置 null 并回调 `upContent`，仍会再同步一次兜底。
        syncTextLoadingOverlay()
        binding.readView.pageDelegate?.keyTurnPage(direction)
    }

    override fun upMenuView() {
        handler.post {
            // 3.13：`ReadBook.upData(book)`（同书重开且保存的章节号变了）**只置空内容、不回调 `upContent`**
            // ⇒ 若只挂 `upContent`/`contentLoadFinish`，该切章路径的加载期覆盖层不会出现（实测缺口）。
            // 而 `upData` 必经 `callBack.upMenuView()` ⇒ 在此补一个同步点即闭合（无需改模型层、无重复加载风险）。
            syncTextLoadingOverlay()
            // R-01：按偏好恢复段落模式（EPUB 走独立阅读面，不启用；内容由 upContent 触发刷新）
            if (AppConfig.paragraphMode && ReadBook.book?.isEpub != true) {
                paragraphActive = true
                updateRenderSurface()
            }
            upMenu()
            binding.readMenu.upBookView()
            binding.readAloudPlayerPanel.onChapterContentChanged()
            if (BookCloudEntryModeStore.get(ReadBook.book?.bookUrl.orEmpty()) == BookCloudEntryMode.LIBRARY_CHAPTER) {
                refreshLibraryCloudSession(refresh = false, silent = true)
            } else {
                libraryCloudSession = null
                libraryCloudState = LibraryCloudState.DISABLED
                binding.readMenu.updateCloudLibraryState(libraryCloudState)
            }
        }
    }

    override fun loadChapterList(book: Book) {
        ReadBook.upMsg(getString(R.string.toc_updateing))
        viewModel.loadChapterList(book)
    }

    /**
     * 内容加载完成
     */
    override fun contentLoadFinish() {
        // T0-15：记录「本页会话所属书」，供 onDestroy 判断是否还能清理临时书记录
        if (sessionBookUrl == null) {
            sessionBookUrl = ReadBook.book?.bookUrl
        }
        // 3.13：加载收尾必同步 —— 内容就绪时 `curTextChapter != null` ⇒ 首屏模板层必隐藏（保证"加载完成即隐藏"）
        syncTextLoadingOverlay()
        if (intent.getBooleanExtra("readAloud", false)) {
            intent.removeExtra("readAloud")
            ReadBook.readAloud()
        }
        consumeOpenReadAloudPanelIntent(intent)
        consumeGlobalReadAloudPanelOpen()
        loadStates = true
    }

    private fun consumeOpenReadAloudPanelIntent(intent: Intent = this.intent): Boolean {
        val requested = requestOpenReadAloudPanelFromIntent(intent) || pendingReadAloudPanelIntentOpen
        if (!requested) return false
        return openPendingReadAloudPanel()
    }

    private fun requestOpenReadAloudPanelFromIntent(intent: Intent): Boolean {
        if (!intent.getBooleanExtra("openReadAloudPanel", false)) return false
        intent.removeExtra("openReadAloudPanel")
        pendingReadAloudPanelIntentOpen = true
        return true
    }

    private fun openPendingReadAloudPanel(): Boolean {
        if (!pendingReadAloudPanelIntentOpen) return false
        pendingReadAloudPanelIntentOpen = false
        return openReadAloudPanelFromExternalRequest()
    }

    private fun consumeGlobalReadAloudPanelOpen(): Boolean {
        if (!BaseReadAloudService.isRun) return false
        val bookUrl = ReadBook.book?.bookUrl ?: return false
        if (!ReadAloudAppCapsuleHost.consumeReadAloudPanelOpen(bookUrl)) return false
        return openReadAloudPanelFromExternalRequest()
    }

    fun openReadAloudPanelFromGlobalCapsule(): Boolean {
        return openReadAloudPanelFromExternalRequest()
    }

    private fun openReadAloudPanelFromExternalRequest(): Boolean {
        if (!BaseReadAloudService.isRun) return false
        pendingReadAloudPlayerOpen = false
        binding.readAloudPlayerPanel.post {
            binding.readAloudPlayerPanel.openFromBottom(force = true)
            binding.readAloudPlayerPanel.refresh()
        }
        return true
    }

    /**
     * 更新内容
     */
    override fun upContent(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        // S4 产品指标：内容首次加载即记一次"打开"。⚠️ 不能挂在 `onResume` 的契约键函数上——
        // 首帧 onResume 时 `ReadBook.book` 可能尚未就绪 ⇒ 该函数早退、此后不再有 onResume ⇒ **恒漏计**
        // （本轮真机实测：bookOpen 0→0，而同批 templateOpen 正常 +1）。
        reportBookOpenedOnce()
        // 3.13：文本面首屏模板随"内容更新"同步（切章时 `curTextChapter` 会被置 null 后回调本函数 ⇒ 正是加载起始点）
        syncTextLoadingOverlay()
        lifecycleScope.launch {
            if (isTextRichMode()) {
                // 阶段 4.14：启用页面模板时走模板沙箱面（同一 WebView 承载位），否则走文本富渲染面
                if (ensureTemplateAwait() != null) {
                    loadTemplateContentAwait(relativePosition, resetPageOffset, success)
                } else {
                    loadTextRichContentAwait(relativePosition, resetPageOffset, success)
                }
                return@launch
            }
            // S6 书级原子降级（AD-28②）：该书已整体降级 ⇒ 一律走 canvas（不再触碰 WebView）
            if (isEpubCoreMode() && epubCoreAllowedForCurrentBook()) {
                if (relativePosition != 0) {
                    success?.invoke()
                    return@launch
                }
                loadEpubCoreContent(
                    relativePosition = relativePosition,
                    resetPageOffset = resetPageOffset,
                    fallback = {
                        binding.readView.upContent(relativePosition, resetPageOffset)
                    },
                    onFinish = {
                        if (relativePosition == 0) {
                            upSeekBarProgress()
                        }
                        loadStates = false
                        success?.invoke()
                    }
                )
                return@launch
            } else {
                // 2026-10-12 真机铁证：关闭「页面模板」（或内容不在作用域）后走 canvas 分支时，
                // 必须**显式退役 WebView 面**。否则残留 `templateActive` / `templateBackend` /
                // `textRichPreparedIndex` 会让"重新开启"命中 [loadTemplateContentAwait] 的同章早退闸
                // （`templateActive && textRichPreparedIndex == index && templateBackend != null`）
                // ⇒ 面不重渲染（用户可感知症状：「关掉再打开没反应」）。真机实测：面板内 关→开 后
                // `ReaderTemplate` 标签渲染日志 0 条，canvas 还渲染进了不可见的 readView。
                if (templateActive) switchTemplate(false)
                if (textRichActive) switchTextRich(false)
                switchEpubCore(false)
                binding.readView.upContent(relativePosition, resetPageOffset)
                // R-01：段落面与 canvas 同步刷新（进度同源 durChapterPos）
                if (paragraphActive) showParagraphChapter()
            }
            if (relativePosition == 0) {
                upSeekBarProgress()
            }
            loadStates = false
            success?.invoke()
        }
    }

    override suspend fun upContentAwait(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) = withContext(Main.immediate) {
        // 3.13：与 [upContent] 同口径（挂起版本同样在"内容更新"时同步文本面首屏模板）
        syncTextLoadingOverlay()
        if (isTextRichMode()) {
            if (ensureTemplateAwait() != null) {
                loadTemplateContentAwait(relativePosition, resetPageOffset, success)
            } else {
                loadTextRichContentAwait(relativePosition, resetPageOffset, success)
            }
            return@withContext
        }
        // S6 书级原子降级（AD-28②）：该书已整体降级 ⇒ 一律走 canvas（不再触碰 WebView）
        if (isEpubCoreMode() && epubCoreAllowedForCurrentBook()) {
            if (relativePosition != 0) {
                success?.invoke()
                return@withContext
            }
            loadEpubCoreContent(
                relativePosition = relativePosition,
                resetPageOffset = resetPageOffset,
                fallback = {
                    binding.readView.upContent(relativePosition, resetPageOffset)
                },
                onFinish = {
                    if (relativePosition == 0) {
                        upSeekBarProgress()
                    }
                    loadStates = false
                    success?.invoke()
                }
            )
            return@withContext
        } else {
            // 同 [upContent]：走 canvas 前显式退役 WebView 面，避免模板残留导致"重开无反应"
            if (templateActive) switchTemplate(false)
            if (textRichActive) switchTextRich(false)
            switchEpubCore(false)
            binding.readView.upContent(relativePosition, resetPageOffset)
            // R-01：段落面与 canvas 同步刷新
            if (paragraphActive) showParagraphChapter()
        }
        if (relativePosition == 0) {
            upSeekBarProgress()
        }
        loadStates = false
    }

    override fun upPageAnim(upRecorder: Boolean) {
        if (templateActive) {
            // 样式/主题变更：模板面重载当前章（日夜切换会换生效模板，故需重解析）
            reloadTemplateCurrent()
            return
        }
        if (textRichActive) {
            // 样式/主题变更：富渲染面重载当前章（字号/行高/昼夜经主题变量重新注入）
            reloadTextRichCurrent()
            return
        }
        lifecycleScope.launch {
            binding.readView.upPageAnim(upRecorder)
        }
        // R-01：样式/主题变更同步刷新段落面（字号/字色/行距/背景均在绑定期读取）
        if (paragraphActive) showParagraphChapter()
    }

    private fun isEpubCoreMode(): Boolean {
        return ReadBook.book?.isEpub == true && AppConfig.useExperimentalEpubCore
    }

    /**
     * 该书是否已被 [renderGovernor] **整体**降级到 canvas/text（AD-28② 书级原子切换）。
     *
     * 未开局（`backendFor` 返回 null）⇒ false：**首章仍按默认后端尝试**，降级只可能发生在
     * 真实失败之后（不在"还没试过"时就先降级）。
     */
    private fun isBookRenderDegradedToCanvas(bookKey: String?): Boolean {
        val key = bookKey ?: return false
        val backend = renderGovernor.backendFor(key) ?: return false
        return backend != BackendSelectionPolicy.Backend.DIRECT_WEB
    }

    /**
     * EPUB core 是否对**当前书**放行（S6 / AD-28② 书级原子降级）。
     *
     * 降级后**不再尝试 WebView**：否则每翻一章都会重撞一次崩溃的引擎（逐章抖动 + 反复闪回）。
     * 这里顺带留痕（真机 L2 的**正面**证据：证明"后续章节确实走了 canvas"）。
     */
    private fun epubCoreAllowedForCurrentBook(): Boolean {
        if (!isBookRenderDegradedToCanvas(ReadBook.book?.bookUrl)) return true
        AppLog.putDebug("EPUB 书级降级 ⇒ 本章走 canvas（不再尝试 WebView）")
        return false
    }

    /**
     * 模板/富渲染面是否对**当前书**放行（S11 / AD-28② 书级原子降级 + 熔断）。
     *
     * 与 [epubCoreAllowedForCurrentBook] 同一治理层（[renderGovernor]）：一次模板失败即**整书**切换，
     * 之后**所有章节**都不再尝试模板面 —— 否则每翻一章都会重撞同一个坏模板（逐章闪回 = "降级反复"）。
     * 这里顺带留痕（真机 L2 的**正面**证据：证明"降级后后续章节确实没走模板面"）。
     */
    private fun templateAllowedForCurrentBook(): Boolean {
        if (!isBookRenderDegradedToCanvas(ReadBook.book?.bookUrl)) return true
        AppLog.putDebugWithTag(
            AppLog.TAG_READER_TEMPLATE,
            "模板面书级降级 ⇒ 本章走文本富渲染/canvas（不再尝试模板）"
        )
        return false
    }

    private fun switchEpubCore(active: Boolean) = binding.run {
        epubCoreActive = active
        if (active) {
            switchTextRich(false)
            switchTemplate(false)
        }
        updateRenderSurface()
        if (!active) {
            epubCorePageCount = 0
            epubCoreCommittedChapterIndex = null
        }
        if (active) {
            readView.cancelSelect(true)
        }
    }

    // === 文本富渲染（epub-md-rich-rendering 阶段 3.1/3.2 的宿主接线）===

    private var textRichActive = false
    private var textRichBackend: TextRichRenderBackend? = null
    private var textRichPrepared: TextRichContentProbe.RichContent? = null
    private var textRichPreparedIndex = -1
    /**
     * 模板面"已装饰内容"对应的**高亮规则版本**（R7）。
     *
     * 高亮规则变化（增删改/启停）后必须**重新装饰并重渲染**：`upHighlightRules()` 走的是
     * `upContent(resetPageOffset = false)`，而 [loadTemplateContentAwait] 有"同章且后端在场即跳过"
     * 的早退闸 ⇒ 不带上版本号就会被闸住（用户观感＝"改完规则没反应"）。
     */
    private var templateHighlightVersion = -1
    /**
     * 本次模板正文是按哪一版**手动划线**装饰的（与 [templateHighlightVersion] 同理）。
     *
     * 划线是用户数据、与规则是两条独立变更源：不单列版本 ⇒ 划一条线后早退闸把重渲染挡掉，
     * 用户看到"划了没反应"（模板面此前更是压根不消费手动划线，见 HL-3）。
     */
    private var templateManualVersion = -1
    /** 本次模板正文实际被高亮装饰的规则条数（仅诊断/自证用；0 = 无规则或无命中）。 */
    private var templateDecoratedRules = 0
    /** 本次模板正文实际被装饰的**手动划线**条数（仅诊断/自证用）。 */
    private var templateDecoratedManual = 0
    private var textRichChapterRef: ChapterRef? = null
    private var textRichChapterStart: Long? = null
    private var textRichChapterEnd: Long? = null
    private var textRichRestorePending = false
    private var textRichLoading = false
    private val textRichAssets by lazy { AssetTextReader(this) }

    /**
     * 是否走文本富渲染面 / 阅读页模板面。
     *
     * - **本地 Markdown**：`AppConfig.mdRichRender`（默认 true）。md 是我方新增格式，无"旧行为被改"的回归面。
     * - **其它文本类（本地 txt / 在线正文 / UMD / MOBI）**：随「阅读页模板」总开关一并开放
     *   （`templatesEnabled()`；**默认关 ⇒ 零回归**）。
     *
     * **为什么必须放开（用户反馈驱动）**：设计文档 AD-15/§1.3 要求模板作用于**文本类内容
     * （在线正文 / txt / md）**，archive v15 亦同口径（非 EPUB 的普通正文）；此前只放开 md，
     * 加上内容探测只认 `<usehtml>`（md 独有形态）与内容源只读本地文件 ⇒ 用户在 **本地 txt /
     * 在线缓存书**上开启模板后**看不到任何变化**（"设置完没效果 / 不好用"）。
     * 出版 EPUB 不适用（此处直接排除；模板入口也不显示）；音视频 / 图片 / PDF 亦排除（无正文可排）。
     */
    private fun isTextRichMode(): Boolean {
        val book = ReadBook.book ?: return false
        // 适用格式（与 archive v15「阅读页模板」的 `isOrdinaryText` 同口径）：**非 EPUB、非音视频/图片/PDF**。
        // 该判据已收口为**单源** `ReaderTemplateManager.isTextLikeContent` → `ReaderTemplateAvailabilityPolicy`
        // （`ReadStyleDialog.templateInScope()` 共用同一单源，防两处口径分裂；EPUB 走自身内置排版，
        // archive 亦以 `book?.isEpub == false` 直接排除；音视频 / 图片 / PDF 无正文可排）。
        if (!ReaderTemplateManager.isTextLikeContent(book)) return false
        if (book.isMarkdown) return AppConfig.mdRichRender
        // 其它文本类（本地 txt / **在线正文** / UMD / MOBI）随「阅读页模板」总开关一并开放
        // （默认关 ⇒ 零回归）。正文来源见 [richTextRawContent]。
        return ReaderTemplateManager.templatesEnabled()
    }

    /**
     * 模板/富渲染面的**正文来源**（与 archive 同位置口径一致）。
     *
     * - **本地**（md / txt / UMD / MOBI）：`LocalBook.getContent`（md 由此产出 `<usehtml>` 归一化 HTML
     *   + 同目录图片内联）；
     * - **非本地**（在线正文）：`BookHelp.getContent` 读**已下载的章节内容缓存**。
     *
     * ⚠️ 此前两处统一用 `LocalBook.getContent`：在线书会落到 `TextFile` 去读**本地文件** ⇒ 失败、
     * 拿不到正文 —— 这正是"在线缓存书开启模板后看不到任何变化"的另一半根因（archive 同位置走
     * `BookHelp.getContent` / `CacheBook.downloadAwait`）。
     */
    private suspend fun richTextRawContent(book: Book, chapter: BookChapter): String? {
        if (book.isLocal) return LocalBook.getContent(book, chapter)
        // 在线：先读**内容缓存**；未缓存则**按需下载**（与 archive 同口径 —— 它在同一位置就是
        // `BookHelp.getContent(...) ?: CacheBook.getOrCreate(source, book).downloadAwait(chapter)`）。
        // 冷启时该章尚未下载，只读缓存必然为空 ⇒ 模板面拿不到正文而回落 canvas
        // （真机实证：在线书开模板时模板面未被驱动、htmlLen 样本为空）。
        BookHelp.getContent(book, chapter)?.let { return it }
        val source = appDb.bookSourceDao.getBookSource(book.origin) ?: return null
        return runCatching {
            CacheBook.getOrCreate(source, book).downloadAwait(chapter)
        }.onFailure {
            AppLog.putDebug("在线章节按需下载失败（模板面回落 canvas）：${it.localizedMessage}")
        }.getOrNull()
    }

    /** 非 `<usehtml>` 的文本类内容是否允许归一化后进富渲染/模板面（md 自带 `<usehtml>`，无需放开）。 */
    private fun richTextAllowsPlainText(): Boolean = ReadBook.book?.isMarkdown == false

    /** 四个渲染面（canvas / EPUB WebView / 文本富渲染 WebView / 段落流）互斥可见。 */
    private fun updateRenderSurface() = binding.run {
        epubReadView.isVisible = epubCoreActive
        textRichReadView.isVisible = textRichActive || templateActive
        paragraphReadView.isVisible = paragraphActive
        readView.isVisible =
            !epubCoreActive && !textRichActive && !templateActive && !paragraphActive
    }

    /**
     * R-01：切换段落阅读模式。
     *
     * 打开：构建段落块并定位到当前字符偏移（`ReadBook.durChapterPos`）；
     * 关闭：回到分页面，`ReadBook.upContent` 会按同一偏移重新定位。
     */
    internal fun switchParagraphMode(active: Boolean) {
        if (paragraphActive == active) return
        paragraphActive = active
        AppConfig.paragraphMode = active
        if (active) {
            // 段落面与其它渲染面互斥：先退役 WebView / EPUB 面
            if (templateActive) switchTemplate(false)
            if (textRichActive) switchTextRich(false)
            switchEpubCore(false)
            showParagraphChapter()
        } else {
            // 回到分页面：按当前字符偏移重新定位（durChapterPos 未变，二者同语义）
            binding.readView.upContent(0, false)
        }
        updateRenderSurface()
    }

    /** AD-26：阅读菜单「正文处理 · 段落阅读模式」切换入口（供 Compose / XML 两条入口共用） */
    internal fun toggleParagraphMode() {
        switchParagraphMode(!paragraphActive)
    }

    /** 构建并展示当前章的段落流（进度取 `ReadBook.durChapterPos`）。 */
    private fun showParagraphChapter() {
        val chapter = ReadBook.curTextChapter ?: return
        val blocks = ParagraphDocument.split(paragraphPlainText(chapter))
        if (blocks.isEmpty()) return
        val width = binding.paragraphReadView.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val height = binding.paragraphReadView.height.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        binding.paragraphReadView.applyTheme(
            ReadBookConfig.durConfig.curBgDrawable(width, height),
            ReadBookConfig.paddingLeft.dpToPx(),
            ReadBookConfig.paddingTop.dpToPx()
        )
        binding.paragraphReadView.show(blocks, ReadBook.durChapterPos)
    }

    /**
     * 把已排版的章节按行拼回纯文本。
     *
     * 为什么不用原始 `content`：分页模式的字符偏移（`durChapterPos` / `getReadLength`）建立在
     * **排版后的列文本**上（已应用替换规则、净化、图片列剔除）⇒ 段落面必须用同一文本源，
     * 否则两种模式互切时进度会漂移。
     */
    private fun paragraphPlainText(chapter: TextChapter): String {
        val sb = StringBuilder(chapter.lastReadLength.coerceAtLeast(0))
        for (page in chapter.pages) {
            for (line in page.lines) {
                for (col in line.columns) {
                    if (col is TextColumn) sb.append(col.charData)
                }
                if (line.isParagraphEnd) sb.append('\n')
            }
        }
        return sb.toString()
    }

    /** 段落面点击分区：左 1/3 上一屏、右 1/3 下一屏、中间切换菜单（与 canvas 九宫格同构）。 */
    private fun onParagraphTap(x: Float, y: Float, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        when {
            x < width * 0.33f -> binding.paragraphReadView.scrollByScreen(false)
            x > width * 0.66f -> binding.paragraphReadView.scrollByScreen(true)
            binding.readMenu.isVisible -> binding.readMenu.runMenuOut()
            else -> showActionMenu()
        }
    }

    /**
     * 文本面首屏模板的"轮次"状态：**本轮是否已展示过** + 开轮时刻（最短展示时长用）。
     *
     * ⚠️ 判据收窄（2026-10-20 用户第三轮裁定）：首屏模板的语义是"**进入阅读页的第一屏**"，
     * 故**只在"打开这本书 / 重新进入阅读页"时开一轮**（由 [armTextLoadingRound] 在
     * `onPostCreate` / `onNewIntent` 里武装）——**翻页与切章都不得再开新轮**。
     * 此前按 `ReadBook.durChapterIndex` 变化开轮 ⇒ 用户原话：「只有打开一本书看书的时候，
     * 第一次才展示，为什么现在翻页到这个内置主题一个轮次后再次出现？」（翻页/切章重复弹遮罩）。
     */
    private var textLoadingRoundOpened = false
    private var textLoadingRoundAt = 0L

    /**
     * 为**新的"进入阅读页"**重新武装首屏模板轮次（`onPostCreate` 与 `onNewIntent` 各调一次）。
     *
     * 为什么必须显式"武装"而不是按章节序号推断：`ReadBookActivity` 是 `launchMode="singleTask"`，
     * 从书架/外链再次打开同一本书会走 `onNewIntent`（**复用实例**）⇒ 只有在这两个真正的"入口点"
     * 复位，才能既保证"每次进入都展示一次"（用户第二轮要求），又不会在**阅读途中翻页/切章**时重复弹出。
     *
     * `textLoadingRoundAt` 归零：上一轮若还有 pending 的"延迟收尾"定时器，其戳值随之失配
     * ⇒ 旧定时器不会把新轮收掉（收尾守卫见 [syncTextLoadingOverlay]）。
     */
    private fun armTextLoadingRound() {
        textLoadingRoundOpened = false
        textLoadingRoundAt = 0L
    }

    /**
     * 文本面首屏加载模板覆盖层的**唯一同步点**（reader-theme-family 3.13）。
     *
     * 口径（2026-10-20 按用户实测修订）：**只有文本面**（非 EPUB 书、非图片书、且未启用 EPUB 内核）才有文本首屏；
     * **"进入阅读页 / 切到新章"即开一轮** —— `ReadBook` 是常驻单例，不能再用"`curTextChapter == null`"当判据
     * （否则「退出阅读再进」时内容已就绪 ⇒ 模板**永不出现**）；并保证**最短展示时长** `TEXT_LOADING_MIN_MS`
     * （否则一闪而过）。内容就绪且已满足最短时长 ⇒ `hide()`（"加载完成即隐藏"）。
     * EPUB 书与 EPUB 内核面一律 `hide()`（其首屏由 `EpubReadView` 自管，**不得改动**）。
     *
     * 模板取 `EpubLoadingTemplateManager.selected(...)`（与 EPUB 侧、设置页摘要**同源** ⇒ 三处必然一致），
     * 文案回落 `ReadBook.msg ?: R.string.loading`（在线章节正常加载时 `msg` 多为 null）。
     */
    private fun syncTextLoadingOverlay() {
        // ⚠️ 线程守门：本函数的调用点包含 `ReadBook.upMsg(...)` → `callBack.upContent()` 这条链，而
        // 该链由 `BaseViewModel.execute{}`（body 跑在 `Dispatchers.IO`）触发 ⇒ **并非总在主线程**。
        // View 操作必须在主线程，否则真机崩溃；非主线程一律转投主线程再执行。
        if (Looper.myLooper() != Looper.getMainLooper()) {
            binding.root.post { syncTextLoadingOverlay() }
            return
        }
        // ⚠️ 排除图片书/漫画（`isImage`）：漫画内容不进 `curTextChapter`（走 `ReadManga`）⇒ 若纳入，
        // 该条件恒为"无内容页"⇒ 覆盖层会**常驻不消失**（真实回归风险）。`book == null` 同样判不显示。
        val textSurface = ReadBook.book?.let { !it.isEpub && !it.isImage } == true && !epubCoreActive
        if (!textSurface) {
            binding.loadingTemplateOverlay.hide()
            return
        }
        // ⚠️ 开轮判据（2026-10-20 用户第三轮裁定——**只在"进入阅读页"开一轮**）：
        //   `ReadBook` 是**常驻单例** ⇒ 「退出阅读再进」时 `curTextChapter` **已就绪**（内存/缓存命中），
        //   旧实现"只在无内容页时显示"会让首屏模板**永远看不到**（用户第二轮原话：「只有第一次才有……
        //   退出阅读再进就没有了」）。故改为**按"进入阅读页"开一轮**（对齐 Archive：它每次进入都真正重载
        //   章节 ⇒ 遮罩必然出现），并加**最短展示时长**避免一闪而过（用户原话：「时间太短了」）。
        //   **轮次由 [armTextLoadingRound] 在 `onPostCreate` / `onNewIntent` 武装** ⇒ 阅读途中
        //   **翻页 / 切章不再重复弹遮罩**（用户第三轮原话：「为什么现在翻页到这个内置主题一个轮次后再次出现？」）。
        if (!textLoadingRoundOpened) {
            textLoadingRoundOpened = true
            textLoadingRoundAt = SystemClock.elapsedRealtime()
            // R39.2：用户关闭「首屏效果」开关（默认 true）时传 null ⇒ 回落无模板首屏，不播放模板
            val loadingTemplate = if (AppConfig.epubLoadingEnabled) {
                runCatching { EpubLoadingTemplateManager.selected(this) }.getOrNull()
            } else {
                null
            }
            binding.loadingTemplateOverlay.show(
                loadingTemplate,
                AppConfig.isNightTheme,
                ReadBook.msg ?: getString(R.string.loading)
            )
        }
        // 内容就绪后按"最短展示时长"收尾：没到时长 ⇒ 延迟收尾；**轮次戳守卫**（新轮已开则不收尾）。
        if (ReadBook.curTextChapter != null) {
            val stamp = textLoadingRoundAt
            val remain = TEXT_LOADING_MIN_MS - (SystemClock.elapsedRealtime() - stamp)
            if (remain <= 0) {
                binding.loadingTemplateOverlay.hide()
            } else {
                binding.root.postDelayed({
                    if (textLoadingRoundAt == stamp) binding.loadingTemplateOverlay.hide()
                }, remain)
            }
        }
    }

    /** 模板面与文本富渲染面**共用同一个 WebView 承载位**，二者互斥（同屏只允许一个面）。 */
    private fun switchTemplate(active: Boolean) {
        if (templateActive == active) return
        templateActive = active
        if (active) {
            if (textRichActive) switchTextRich(false)
            binding.readView.cancelSelect(true)
            // S4 产品指标：模板面**真正被用上**（同书只记一次，供"模板启用率"分子）
            val bookKey = ReadBook.book?.bookUrl
            if (bookKey != null && metricsTemplateBookKey != bookKey) {
                metricsTemplateBookKey = bookKey
                ReaderMetrics.app.templateSurfaceUsed()
            }
        } else {
            templateBackend?.dispose()
            templateBackend = null
            templateRestorePending = false
            templatePendingRestoreRatio = null
            binding.textRichReadView.removeAllViews()
        }
        updateRenderSurface()
    }

    private fun switchTextRich(active: Boolean) {
        if (textRichActive == active) return
        textRichActive = active
        if (active) {
            // 两面共用同一 WebView 承载位 ⇒ 互斥（否则两个 WebView 会同时挂在同一容器里）
            if (templateActive) switchTemplate(false)
            binding.readView.cancelSelect(true)
        } else {
            textRichBackend?.dispose()
            textRichBackend = null
            textRichPrepared = null
            textRichPreparedIndex = -1
            textRichChapterRef = null
            textRichRestorePending = false
            binding.textRichReadView.removeAllViews()
        }
        updateRenderSurface()
    }

    private fun ensureTextRichBackend(): TextRichRenderBackend {
        textRichBackend?.let { return it }
        val backend = TextRichRenderBackend(
            context = this,
            readerCssProvider = { textRichAssets.read(MdRichRenderInjector.MdReaderCssAsset).orEmpty() },
            chapterProvider = { ref ->
                textRichPrepared
                    ?.takeIf { ref.chapterIndex == textRichPreparedIndex }
                    ?.let { TextRichRenderBackend.RichChapter(it.html, it.hasMermaid, it.hasMath) }
            },
            themeProvider = ::textRichTheme,
            container = { view ->
                // 只在未挂载时添加：重复 remove/add 会让 WebView detach→attach，
                // 可能中断正在进行的页面加载
                if (view.parent == null) {
                    binding.textRichReadView.addView(view)
                }
            }
        )
        backend.attach(object : RenderHost {
            override fun onRendered(token: RenderToken, chapterIndex: Int, pageCount: Int) {
                onTextRichRendered(chapterIndex, pageCount)
            }

            override fun onReMeasured(token: RenderToken, chapterIndex: Int, pageCount: Int) {
                applyPendingTextRichRestore(pageCount)
                upSeekBarProgress()
            }

            override fun onSelection(range: TextRange?) = Unit

            override fun onProgress(position: ReadingPosition) = Unit

            override fun onError(token: RenderToken?, failure: RenderFailure, error: Throwable?) {
                // 引擎不可用 / 渲染失败 ⇒ 回落 canvas，绝不把用户留在白屏
                AppLog.putDebug("text rich render error: $failure")
                switchTextRich(false)
                binding.readView.upContent(0, true)
            }
        })
        binding.textRichReadView.onTap = ::onTextRichTap
        textRichBackend = backend
        return backend
    }

    /** 点击分区：左 1/3 上一屏、右 1/3 下一屏、中间切换菜单（与 canvas 九宫格同构）。 */
    private fun onTextRichTap(x: Float, y: Float, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        when {
            x < width * 0.33f -> keyPage(PageDirection.PREV)
            x > width * 0.66f -> keyPage(PageDirection.NEXT)
            binding.readMenu.isVisible -> binding.readMenu.runMenuOut()
            else -> showActionMenu()
        }
    }

    private fun textRichTheme(): TextRichHtmlComposer.Theme {
        val sizePx = ReadBookConfig.textSize.toFloat().spToPx()
        val lineHeight = if (sizePx > 0f) (sizePx + ReadBookConfig.lineSpacingExtra) / sizePx else null
        return TextRichHtmlComposer.Theme(
            dark = AppConfig.isNightTheme,
            fontSizePx = sizePx,
            lineHeight = lineHeight
        )
    }

    private fun textRichRenderConfig(): RenderConfig {
        val width = binding.readView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val height = binding.readView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val sizePx = ReadBookConfig.textSize.toFloat().spToPx()
        return RenderConfig(
            pageWidthPx = width.coerceAtLeast(1),
            pageHeightPx = height.coerceAtLeast(1),
            fontSizePx = sizePx.coerceAtLeast(1f),
            lineHeightPx = (sizePx + ReadBookConfig.lineSpacingExtra).coerceAtLeast(1f),
            textColor = ReadBookConfig.textColor,
            scrollMode = true,
            styleKey = "text-rich"
        )
    }

    /**
     * 载入并渲染文本富渲染章节。
     *
     * 非 `<usehtml>` 内容（或章节缺失）⇒ **回落 canvas**，保持既有路径可用（不硬切后端）。
     */
    private suspend fun loadTextRichContentAwait(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        val book = ReadBook.book
        if (book == null) {
            success?.invoke()
            return
        }
        val index = ReadBook.durChapterIndex
        // 同章重复请求 / 正在载入中（回调重入）⇒ 不再重建 WebView：
        // 重复 render 会推进代际令牌，把上一笔尚未完成的轮询一并作废
        // （实测症状：图表已渲染但完成回调丢失）。
        if (textRichLoading ||
            (textRichActive && textRichPreparedIndex == index && textRichBackend != null)
        ) {
            if (relativePosition == 0) upSeekBarProgress()
            loadStates = false
            success?.invoke()
            return
        }
        textRichLoading = true
        try {
            val chapter = withContext(IO) { appDb.bookChapterDao.getChapter(book.bookUrl, index) }
            var rawLen = 0
            val prepared = chapter?.let {
                withContext(IO) {
                    val raw = richTextRawContent(book, it)
                    rawLen = raw?.length ?: 0
                    runCatching {
                        TextRichContentProbe.prepare(
                            raw,
                            allowPlainText = richTextAllowsPlainText()
                        )
                    }.getOrNull()
                }
            }
            if (chapter == null || prepared == null) {
                AppLog.putDebug(
                    "text rich prepare unavailable: chapter=${chapter != null}, prepared=${prepared != null}, " +
                            "rawLen=$rawLen（回落 canvas；有界文档超限 2Mi 字符 / 20k 块亦在此拒）"
                )
                switchTextRich(false)
                binding.readView.upContent(relativePosition, resetPageOffset)
                if (relativePosition == 0) upSeekBarProgress()
                loadStates = false
                success?.invoke()
                return
            }
            // 诊断留痕（L2 证据）：富渲染标注与正文体量
            AppLog.putDebug(
                "text rich prepare: chapter=$index, mermaid=${prepared.hasMermaid}, " +
                        "math=${prepared.hasMath}, htmlLen=${prepared.html.length}"
            )
            textRichPrepared = prepared
            textRichPreparedIndex = index
            textRichChapterRef = ChapterRef(index, chapter.url, chapter.title)
            textRichChapterStart = chapter.start
            textRichChapterEnd = chapter.end
            // 与模板面同口径：**始终**由 `durChapterPos` 折算恢复位置（`resetPageOffset` 只表示
            // "不复用内存页偏移"，不等于忽略已落盘进度；此前冷启 `scrollToTop()` ⇒ 进度退回页首）
            textRichRestorePending = true
            switchTextRich(true)
            val backend = ensureTextRichBackend()
            backend.render(textRichChapterRef!!, null, textRichRenderConfig())
            if (relativePosition == 0) upSeekBarProgress()
            loadStates = false
            success?.invoke()
        } finally {
            textRichLoading = false
        }
    }

    private fun onTextRichRendered(chapterIndex: Int, pageCount: Int) {
        applyPendingTextRichRestore(pageCount)
        upSeekBarProgress()
    }

    /**
     * 应用「待恢复的文本富渲染位置」——与 [applyTemplatePendingRestore] 同口径：
     * **页数 <= 1 时不消费**（首次结算页数可能尚未定型 ⇒ `(ratio * 1)` 恒 0 会把进度退回页首）。
     */
    private fun applyPendingTextRichRestore(pageCount: Int) {
        if (!textRichRestorePending || pageCount <= 1) return
        textRichRestorePending = false
        val start = textRichChapterStart
        val end = textRichChapterEnd
        val ratio = if (start != null && end != null && end > start) {
            ((ReadBook.durChapterPos - start).toFloat() / (end - start)).coerceIn(0f, 1f)
        } else {
            0f
        }
        // 与模板面同口径：用**内容比例**定位（与"页数何时定型/如何估算"无关 ⇒ 恢复精确）
        textRichBackend?.scrollToRatio(ratio)
    }

    /** 位置保存：把当前滚动比例折算回字符偏移，交由既有进度/阅读记录机制持久化。 */
    private fun saveTextRichPosition() {
        val backend = textRichBackend ?: return
        val start = textRichChapterStart ?: return
        val end = textRichChapterEnd ?: return
        if (end <= start) return
        val position = backend.exportPosition() as? ReadingPosition.Page ?: return
        val pageCount = backend.currentPageCount().coerceAtLeast(1)
        val ratio = ((position.pageIndex + position.inPageRatio) / pageCount).coerceIn(0f, 1f)
        ReadBook.durChapterPos = (start + ratio * (end - start)).toInt()
    }

    /** 样式/主题变更后重载当前章（字号/行高/昼夜经主题变量重新注入）。 */
    private fun reloadTextRichCurrent() {
        if (!textRichActive) return
        val backend = textRichBackend ?: return
        val ref = textRichChapterRef ?: return
        saveTextRichPosition()
        textRichRestorePending = true
        backend.render(ref, null, textRichRenderConfig())
    }

    // === 阅读页模板（epub-md-rich-rendering 阶段 4.14 收口）===

    private var templateActive = false
    private var templateBackend: TemplateRenderBackend? = null
    private var templateResolved: EpubReaderTemplate? = null
    private var templateResolvedKey: String? = null
    private var templateRestorePending = false

    /** 待恢复的章内比例（页数未定型时不消费；换章/关模板即作废）。 */
    private var templatePendingRestoreRatio: Float? = null
    private var templateLoading = false

    /** 阅读面契约键（模板总开关 + 选中模板 + 日夜）最近一次已应用的值；用于返回前台时判定是否需重载。 */
    private var lastReadSurfaceKey: String? = null

    /** S4：模板启用率的**去重键**（同一本书只记一次"用上模板面"）。 */
    private var metricsTemplateBookKey: String? = null

    /** S4：md 使用率的**去重键**（同一本书只记一次"打开"）。 */
    private var metricsBookKey: String? = null

    /** S4：记一次"打开"（同书去重；内容首次加载时调用，见 [upContent] 内的铁证注释）。 */
    private fun reportBookOpenedOnce() {
        val book = ReadBook.book ?: return
        if (metricsBookKey == book.bookUrl) return
        metricsBookKey = book.bookUrl
        ReaderMetrics.app.bookOpened(isMarkdown = book.isMarkdown)
    }

    /**
     * 解析当前书该用哪套模板（含内容本身）。
     *
     * **必须与"开关 + 日夜 + 库内容"同批判定**：三者任一变化都会换模板 ⇒ 缓存键含日夜；
     * 开关关闭或无可用模板一律返回 null（⇒ 完全走既有路径，无残留）（4.9 语义）。
     */
    private suspend fun ensureTemplateAwait(): EpubReaderTemplate? {
        val book = ReadBook.book ?: return null
        if (!ReaderTemplateManager.templatesEnabled()) {
            templateResolvedKey = null
            templateResolved = null
            return null
        }
        val night = AppConfig.isNightTheme
        // 契约键必须含「选中模板 + 日夜」：任一变化都要换模板 ⇒ 用户改完设置（换模板/切日夜）
        // 回到阅读页立刻命中新键，**立即换模板**（这就是"设置后立马看到变化"）。
        // 此前键只有 `bookUrl|night` ⇒ 换选中模板时键不变、复用旧解析结果 ⇒ 看起来"设置没生效"。
        val key = "${book.bookUrl}|$night|${ReaderTemplateManager.effectiveId(night).orEmpty()}"
        if (templateResolvedKey == key) return templateResolved
        val resolved = withContext(IO) {
            runCatching { ReaderTemplateManager.effectiveTemplate(night) }.getOrNull()
        }
        templateResolvedKey = key
        templateResolved = resolved
        AppLog.putDebugWithTag(
            AppLog.TAG_READER_TEMPLATE,
            "resolve: effective=${resolved?.id ?: "none"}, night=${AppConfig.isNightTheme}, " +
                    "decor=${ReaderTemplateManager.decorationCssValue(isSystemReduceMotion())}, " +
                    "motion=${ReaderTemplateManager.decorationMotionEnabled(isSystemReduceMotion())}, " +
                    "focus=${ReaderTemplateManager.focusMode()}"
        )
        return resolved
    }

    private fun templateValues(): TemplateRenderBackend.ReaderValues {
        val chapterSize = ReadBook.chapterSize.coerceAtLeast(1)
        val progress = (((ReadBook.durChapterIndex + 1) * 100) / chapterSize).coerceIn(0, 100)
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val reduceMotion = isSystemReduceMotion()
        val bookName = ReadBook.book?.name.orEmpty()
        val chapterTitle = textRichChapterRef?.title.orEmpty()
        return TemplateRenderBackend.ReaderValues(
            dark = AppConfig.isNightTheme,
            // 三态之三（水墨屏）：优先级高于日夜（与 HighlightPalette.Tone.EINK 的判序一致），
            // 由沙箱写成 `data-reader-theme="eink"` / `data-md-theme="eink"`，模板与基线同时取态。
            eink = AppConfig.isEInkMode,
            bookName = bookName,
            chapterTitle = chapterTitle,
            progressPercent = progress,
            hour = hour,
            // 装饰强度/动效（4.8d）：与设置弹层共用 `ReaderTemplateManager.decorationDecision` 单源，
            // 且**每次渲染都重算**（设置变更后无需重启阅读页，reloadTemplateCurrent 会带上新值）
            decoration = ReaderTemplateManager.decorationCssValue(reduceMotion),
            decorationMotion = ReaderTemplateManager.decorationMotionEnabled(reduceMotion),
            // 稳定随机（4.15 C4）：同章任何时候同值 ⇒ 装饰"看似随机"但可复现（重排/回首页不重抽）
            seed = ReaderTemplateSeed.of(bookName, chapterTitle),
            // 页根安全区（archive 同口径）：archive 用它填 `--reader-safe-*`，我方此前恒 0
            // ⇒ 同屏对照时页眉比 archive 少一条系统栏占位（真机 mStable top=36 物理 = 24 CSS，
            // 逐带吻合）。值取"窗口 insets 的忽略可见性"口径，见 [safeInsets]。
            safeLeftPx = safeInsets[0],
            safeTopPx = safeInsets[1],
            safeRightPx = safeInsets[2],
            safeBottomPx = safeInsets[3]
        )
    }

    /**
     * 页根安全区（CSS px；顺序 = left, top, right, bottom），**archive 同口径**。
     *
     * 口径 = 窗口 insets 的**忽略可见性**取值（等价于 WindowManager 的"稳定区"，沉浸态同样成立）：
     * 真机 `mStable=[0,36]` ⇒ top=36 物理 = 24 CSS、bottom=0，与 archive 页眉带逐带吻合
     * （196 物理 ↔ 196 物理）。
     *
     * ⚠️ **不能用** `android.R.dimen.status_bar_height` / `navigation_bar_height` 这类**资源**（真机反例）：
     * 资源是 framework 默认值（`navigation_bar_height` 恒 48dp），而本设备底部**根本没有导航栏占位**
     * ⇒ 用资源会凭空多出 48 CSS，页脚被推高、下方露主题底色（正是"下面展示不全"的复现形态）。
     * insets 取不到时按全 0 处理（不臆造值）。
     */
    private val safeInsets: IntArray
        get() = runCatching {
            val insets = ViewCompat.getRootWindowInsets(binding.root) ?: return IntArray(4)
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val density = resources.displayMetrics.density
            if (density <= 0f) return IntArray(4)
            intArrayOf(
                (bars.left / density).roundToInt(),
                (bars.top / density).roundToInt(),
                (bars.right / density).roundToInt(),
                (bars.bottom / density).roundToInt()
            )
        }.getOrDefault(IntArray(4))

    /**
     * 系统"减少动效"（无障碍/开发者选项）：动画缩放为 0 ⇒ 视为 reduce-motion。
     *
     * 与 CSS `prefers-reduced-motion` **同一系统判据**（WebView 也按此映射），
     * 但装饰策略需要的是宿主侧布尔值（决定是否下发 `data-reader-motion="paused"`）。
     * 读系统设置属容错路径：取不到即按"未开启"处理（不因一次读取失败把动效永久关掉）。
     */
    private fun isSystemReduceMotion(): Boolean = runCatching {
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    private fun ensureTemplateBackend(): TemplateRenderBackend {
        templateBackend?.let { return it }
        val backend = TemplateRenderBackend(
            context = this,
            templateProvider = { templateResolved },
            chapterProvider = { ref ->
                textRichPrepared
                    ?.takeIf { ref.chapterIndex == textRichPreparedIndex }
                    ?.let { TemplateRenderBackend.Chapter(it.html, it.hasMermaid, it.hasMath) }
            },
            valuesProvider = ::templateValues,
            container = { view ->
                // 与文本富渲染面同一挂载位；只在未挂载时 add（重复 remove/add 会中断页面加载）
                if (view.parent == null) {
                    binding.textRichReadView.addView(view)
                }
            }
        )
        backend.attach(object : RenderHost {
            override fun onRendered(token: RenderToken, chapterIndex: Int, pageCount: Int) {
                onTemplateRendered(chapterIndex, pageCount)
            }

            override fun onReMeasured(token: RenderToken, chapterIndex: Int, pageCount: Int) {
                applyTemplatePendingRestore(pageCount)
                upSeekBarProgress()
            }

            override fun onSelection(range: TextRange?) = Unit

            override fun onProgress(position: ReadingPosition) = Unit

            override fun onError(token: RenderToken?, failure: RenderFailure, error: Throwable?) {
                // 模板异常/超时/引擎不可用 ⇒ 回落既有渲染（绝不把用户留在白屏或空页）。
                // S11 / AD-28②：同时上报治理层做**书级原子降级 + 同章熔断**（15s 内同章只降一级），
                // 之后所有章节由 [templateAllowedForCurrentBook] 拦下 ⇒ "降级不反复"。
                val bookKey = ReadBook.book?.bookUrl
                val outcome = if (bookKey != null) {
                    renderGovernor.onChapterFailure(
                        bookKey, textRichPreparedIndex.coerceAtLeast(0), failure
                    )
                } else null
                AppLog.putDebugWithTag(
                    AppLog.TAG_READER_TEMPLATE,
                    "template render error: $failure, degraded=${outcome?.degraded}, " +
                            "backend=${outcome?.backend}"
                )
                // S4 产品指标：只在**真的发生降级**时计数（被熔断拒绝的不重复计 ⇒ 与"降级不反复"同口径）
                if (outcome?.degraded == true) ReaderMetrics.app.templateDegraded()
                switchTemplate(false)
                binding.readView.upContent(0, true)
            }
        })
        binding.textRichReadView.onTap = ::onTextRichTap
        templateBackend = backend
        return backend
    }

    /**
     * 「设置完立刻看到变化」：模板管理页 / 主题设置是**另一个页面**，返回阅读页时若
     * 「模板总开关 / 选中模板 / 日夜」契约键发生变化 ⇒ **强制重建渲染面并重载当前章**。
     *
     * 必须**同时清掉"面已加载"的状态**：`loadTemplateContentAwait`/`loadTextRichContentAwait`
     * 有"同章且后端在场即跳过"的防重入闸（避免重复 render 推进代际令牌、作废在途轮询）；
     * 不先关面就会被闸住 ⇒ 界面仍是旧模板（用户观感就是"设置没生效"）。
     */
    private fun refreshReadSurfaceIfContractChanged() {
        val book = ReadBook.book ?: return
        val night = AppConfig.isNightTheme
        val key = "${book.bookUrl}|$night|${ReaderTemplateManager.templatesEnabled()}|" +
                ReaderTemplateManager.effectiveId(night).orEmpty()
        val firstRecord = lastReadSurfaceKey == null
        if (lastReadSurfaceKey == key) return
        lastReadSurfaceKey = key
        // 首次记录（进入阅读页）不触发重载：此时内容会首次加载、本就按新契约走
        if (firstRecord) return
        // S11：契约（总开关/选中模板/日夜/书）变了 ⇒ 清掉书级降级状态，按**新契约**重新尝试模板面。
        // 否则"上一个模板失败降级到 canvas"会粘住 ⇒ 用户换了模板也回不到模板面（看起来像"换模板没用"）。
        renderGovernor.dispose()
        templateResolvedKey = null
        templateResolved = null
        if (templateActive) switchTemplate(false)
        if (textRichActive) switchTextRich(false)
        textRichPreparedIndex = -1
        upContent(resetPageOffset = false)
    }

    /**
     * 载入并渲染模板章节。
     *
     * 正文仍取"归一化文本渲染文档"（`<usehtml>` 内层正文 + 富渲染标注），
     * 但**排版与外观交给模板**：正文进模板的 `data-reader-flow="body"` 槽位，
     * mermaid/公式由沙箱内的注入器渲染。
     */
    private suspend fun loadTemplateContentAwait(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        val book = ReadBook.book
        if (book == null) {
            success?.invoke()
            return
        }
        val index = ReadBook.durChapterIndex
        // S11 / AD-28②：该书已因模板失败被**书级原子降级** ⇒ 本章直接走文本富渲染面，
        // 不再尝试模板（"降级不反复"）。闸门必须在"同章且后端在场即跳过"之前。
        if (!templateAllowedForCurrentBook()) {
            switchTemplate(false)
            loadTextRichContentAwait(relativePosition, resetPageOffset, success)
            return
        }
        if (templateLoading ||
            // R7 + HL-3：规则与**手动划线**是两条独立变更源，两者版本都必须参与闸门
            // （判据抽出为纯函数，见 `TemplateReuseGate`，可单测）
            TemplateReuseGate.shouldReuse(
                templateActive = templateActive,
                preparedIndex = textRichPreparedIndex,
                chapterIndex = index,
                backendPresent = templateBackend != null,
                decoratedRulesVersion = templateHighlightVersion,
                currentRulesVersion = ReadBook.highlightRulesVersion,
                decoratedManualVersion = templateManualVersion,
                currentManualVersion = ReadBook.highlightsVersion
            )
        ) {
            if (relativePosition == 0) upSeekBarProgress()
            loadStates = false
            success?.invoke()
            return
        }
        templateLoading = true
        try {
            val chapter = withContext(IO) { appDb.bookChapterDao.getChapter(book.bookUrl, index) }
            var rawLen = 0
            val prepared = chapter?.let {
                withContext(IO) {
                    val raw = richTextRawContent(book, it)
                    rawLen = raw?.length ?: 0
                    runCatching {
                        TextRichContentProbe.prepare(
                            raw,
                            allowPlainText = richTextAllowsPlainText()
                        )
                    }.getOrNull()?.let { content ->
                        // R7 高亮接线：在宿主侧把启用规则装饰进正文 HTML。
                        // 必须在**交给沙箱之前**完成 —— archive 官方口径是"高亮加入正文后再测量布局"，
                        // 沙箱的分页/换壳以装饰后的版式为准（晚一步会先按无高亮版式分页再跳变）。
                        // HL-3：**手动划线**同样在这里进正文（此前模板面只吃规则 ⇒ 用户划的线一条都看不见）；
                        // 其偏移口径与 canvas 不同 ⇒ 装饰器按 `bookText` 做空白无关文本定位（老数据无文本则跳过）。
                        val decorated = HighlightHtmlDecorator.decorate(
                            content.html,
                            ReadBook.highlightMatcherRules(),
                            // 阅读器三态（日/夜/水墨屏）与整章匹配预算均与 canvas 路径同源
                            tone = HighlightPalette.currentTone(),
                            budgetMs = AppConfig.highlightMatchBudgetMs.toLong(),
                            manual = ReadBook.renderedHighlightRanges(index)
                                .filter { it.highlight.bookText.isNotBlank() }
                                .map { range ->
                                    HighlightHtmlDecorator.ManualHighlight(
                                        text = range.highlight.bookText,
                                        start = range.start,
                                        end = range.end,
                                        style = range.highlight.styleObj()
                                    )
                                }
                        )
                        templateDecoratedRules = decorated.matchedRules
                        templateDecoratedManual = decorated.matchedManual
                        content.copy(html = decorated.html)
                    }
                }
            }
            if (chapter == null || prepared == null) {
                AppLog.putDebugWithTag(
                    AppLog.TAG_READER_TEMPLATE,
                    "prepare unavailable (chapter=${chapter != null}, prepared=${prepared != null}, " +
                            "rawLen=$rawLen) ⇒ 回落文本富渲染；有界文档超限 2Mi 字符 / 20k 块亦在此拒"
                )
                switchTemplate(false)
                loadTextRichContentAwait(relativePosition, resetPageOffset, success)
                return
            }
            AppLog.putDebugWithTag(
                AppLog.TAG_READER_TEMPLATE,
                "prepare: chapter=$index, mermaid=${prepared.hasMermaid}, math=${prepared.hasMath}, " +
                        "htmlLen=${prepared.html.length}, hl=${templateDecoratedRules}, " +
                        "manual=${templateDecoratedManual}, template=${templateResolved?.id}"
            )
            textRichPrepared = prepared
            textRichPreparedIndex = index
            textRichChapterRef = ChapterRef(index, chapter.url, chapter.title)
            textRichChapterStart = chapter.start
            textRichChapterEnd = chapter.end
            // 恢复口径：**始终**由 `durChapterPos`（落盘进度）折算章内比例。
            // ⚠️ 冷启时 `upContent()` 的默认参数是 `resetPageOffset = true`（见 ReadBook.Callback），
            // 但那**只**表示"不复用内存里的页偏移"，**不等于**"忽略已保存的阅读进度"；此前按该标记
            // 直接 `gotoPage(0)` ⇒ 每次冷启都回到章首页（用户真机报「进度直接没有了，每次从头开始」）。
            templateRestorePending = true
            // 换章 ⇒ 作废上一章的比例（由 durChapterPos 重算）
            templatePendingRestoreRatio = null
            switchTemplate(true)
            // R7：记录本次正文是按哪一版高亮规则装饰的（闸门据此判断"规则变了要不要重渲染"）
            templateHighlightVersion = ReadBook.highlightRulesVersion
            // HL-3：划线版本一并记录（闸门据此判断"划线增删改要不要重渲染"）
            templateManualVersion = ReadBook.highlightsVersion
            // S11：模板面开局（书级后端 DIRECT_WEB）⇒ 后续失败经治理层**整书**降级；
            // 同书重复调用保持书级粘性（不会把已降级的书又拉回模板面）。
            renderGovernor.startBook(book.bookUrl, BackendSelectionPolicy.Backend.DIRECT_WEB)
            val backend = ensureTemplateBackend()
            val ref = textRichChapterRef
                ?: run {
                    switchTemplate(false)
                    binding.readView.upContent(relativePosition, resetPageOffset)
                    return
                }
            backend.render(ref, null, textRichRenderConfig())
            if (relativePosition == 0) upSeekBarProgress()
            loadStates = false
            success?.invoke()
        } finally {
            templateLoading = false
        }
    }

    private fun onTemplateRendered(chapterIndex: Int, pageCount: Int) {
        val backend = templateBackend ?: return
        if (templateRestorePending) {
            templateRestorePending = false
            val start = textRichChapterStart
            val end = textRichChapterEnd
            templatePendingRestoreRatio = if (start != null && end != null && end > start) {
                ((ReadBook.durChapterPos - start).toFloat() / (end - start)).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
        applyTemplatePendingRestore(pageCount)
        upSeekBarProgress()
    }

    /**
     * 应用「待恢复的章内比例」。
     *
     * ⚠️ **页数 <= 1 时不消费**（2026-10-12 真机铁证）：首次 `stable` 的页数可能尚未定型（=1），
     * 此时 `(ratio * 1).toInt()` 恒为 0 ⇒ 进度被**退回首页**（用户症状："每次进去都是从头开始看"）。
     * 保留待恢复比例，等后续结算/重测（`onReMeasured`）给出真实页数再落位。
     */
    private fun applyTemplatePendingRestore(pageCount: Int) {
        val ratio = templatePendingRestoreRatio ?: return
        if (pageCount <= 1) return
        templatePendingRestoreRatio = null
        AppLog.putDebugWithTag(
            AppLog.TAG_READER_TEMPLATE,
            "restore: pageCount=$pageCount, ratio=$ratio"
        )
        // 用**内容比例**定位（不是页号）：模板面双壳页数不同（实测 17 / 12）⇒ 按页号折算会偏 ≤2 页；
        // 比例口径在沙箱内 `bodyOffset = ratio × (内容高 − 页高)`，与壳无关 ⇒ 恢复精确（2026-10-12）
        templateBackend?.gotoRatio(ratio)
    }

    /** 位置保存：同上（章内相对比例 ⇒ 字符偏移，不做像素级假换算）。 */
    private fun saveTemplatePosition() {
        val backend = templateBackend ?: return
        val start = textRichChapterStart ?: return
        val end = textRichChapterEnd ?: return
        if (end <= start) return
        // ⚠️ 必须用**内容比例**（沙箱自报，`正文偏移 / (内容高 − 页高)`）：与恢复侧的
        // `ratio × (内容高 − 页高)` **同一归一化**。此前用「页号 / 页数」折算，与恢复侧不一致
        // （分页网格末页是部分页 ⇒ `页数 × 页高 > 内容高`）⇒ 往返偏 1~2 页（2026-10-12 真机铁证）。
        val ratio = backend.currentContentRatio().coerceIn(0f, 1f)
        ReadBook.durChapterPos = (start + ratio * (end - start)).toInt()
    }

    /** 样式/主题变更后重载当前章（日夜切换会换生效模板 ⇒ 先重解析）。 */
    private fun reloadTemplateCurrent() {
        if (!templateActive) return
        val backend = templateBackend ?: return
        val ref = textRichChapterRef ?: return
        saveTemplatePosition()
        templateRestorePending = true
        // 比例在 `onTemplateRendered` 由刚落盘的 durChapterPos 重算 ⇒ 先作废旧值
        templatePendingRestoreRatio = null
        lifecycleScope.launch {
            templateResolvedKey = null
            ensureTemplateAwait()
            backend.render(ref, null, textRichRenderConfig())
        }
    }

    private fun loadEpubCoreContent(
        relativePosition: Int = 0,
        targetChapterIndex: Int? = null,
        resetPageOffset: Boolean = true,
        navigationMode: EpubCoreNavigationMode = EpubCoreNavigationMode.ExplicitReplace,
        boundaryTransition: Boolean = false,
        keepCurrentPageUntilReady: Boolean = false,
        fallback: (() -> Unit)? = null,
        onFinish: (() -> Unit)? = null
    ) {
        val book = ReadBook.book
        if (book?.isEpub != true) {
            switchEpubCore(false)
            fallback?.invoke()
            onFinish?.invoke()
            return
        }
        // S6 书级原子降级（AD-28② 接线）：该书已整体降级到 canvas ⇒ **不再触碰 WebView**。
        // 覆盖不经 upContent 漏斗的入口（字号/页面动画等重排）：有 fallback 交给调用方，
        // 否则请 ReadBook 触发一次重载（其回调 upContent 已被同一书级闸门拦到 canvas ⇒ 无递归）。
        if (isBookRenderDegradedToCanvas(book.bookUrl)) {
            AppLog.putDebug("EPUB 书级降级生效 ⇒ 走 canvas: book=${book.name}")
            switchEpubCore(false)
            val canvasFallback = fallback
            if (canvasFallback != null) canvasFallback() else ReadBook.relayoutCurrentContent("governor-canvas")
            onFinish?.invoke()
            return
        }
        // 开局/换书：书级后端粘性由 governor 维护（换书自动重置）
        renderGovernor.startBook(
            book.bookUrl,
            if (book.isEpub) BackendSelectionPolicy.Backend.DIRECT_WEB
            else BackendSelectionPolicy.Backend.CANVAS
        )
        val chapterIndex = (targetChapterIndex ?: (ReadBook.durChapterIndex + relativePosition)).coerceIn(
            0,
            (ReadBook.chapterSize - 1).coerceAtLeast(0)
        )
        if (binding.epubReadView.width <= 0 || binding.epubReadView.height <= 0) {
            prepareEpubCoreLayout {
                loadEpubCoreContent(
                    relativePosition,
                    targetChapterIndex,
                    resetPageOffset,
                    navigationMode,
                    boundaryTransition,
                    keepCurrentPageUntilReady,
                    fallback,
                    onFinish
                )
            }
            return
        }
        epubCoreLoading = true
        epubCoreLoadingChapterIndex = chapterIndex
        epubCoreForegroundTarget = EpubCoreNavigationRequest(chapterIndex, resetPageOffset)
        binding.readMenu.upBookView()
        val requestSeq = ++epubCoreRequestSeq
        val requestBookUrl = book.bookUrl
        val config = buildEpubCoreLayoutConfig()
        if (applyEpubCoreCachedPages(book, chapterIndex, config, resetPageOffset, navigationMode, boundaryTransition)) {
            contentLoadFinish()
            onFinish?.invoke()
            return
        }
        ReadBook.msg = null
        epubCoreLoadJob?.cancel()
        if (keepCurrentPageUntilReady && epubCoreActive) {
            upEpubRendererStyle()
        } else {
            showEpubCoreLoadingPage(chapterIndex, config)
        }
        epubCoreLoadJob = lifecycleScope.launch(IO) {
            val result = try {
                AppLog.putDebug(
                    "EPUB core load start: book=${book.name}, index=$chapterIndex, " +
                            "page=${config.pageWidthPx}x${config.pageHeightPx}, " +
                            "content=${config.contentWidthPx}x${config.contentHeightPx}"
                )
                Result.success(loadEpubCorePagesWithRetry(book, chapterIndex, config))
            } catch (e: CancellationException) {
                throw e
            } catch (throwable: Throwable) {
                Result.failure(throwable)
            }
            withContext(Main.immediate) {
                val currentBook = ReadBook.book
                if (requestSeq != epubCoreRequestSeq ||
                    currentBook?.bookUrl != requestBookUrl ||
                    currentBook?.isEpub != true
                ) {
                    if (requestSeq == epubCoreRequestSeq) {
                        epubCoreLoading = false
                        epubCoreLoadingChapterIndex = null
                        epubCoreForegroundTarget = null
                        binding.epubReadView.clearLoading()
                        binding.epubReadView.clearBoundaryLoadingTurn()
                    }
                    return@withContext
                }
                result.onSuccess { pages ->
                    val fragmentCount = pages.map { it.fragments.size }.sum()
                    AppLog.putDebug(
                        "EPUB core load finish: index=$chapterIndex, pages=${pages.size}, " +
                                "fragments=$fragmentCount"
                    )
                    upEpubRendererStyle()
                    binding.epubReadView.layoutConfig = config
                    switchEpubCore(true)
                    val targetEdge = epubCoreTargetEdge(resetPageOffset, boundaryTransition)
                    val initialPage = epubCoreInitialPageIndex(
                        pages = pages,
                        chapterIndex = chapterIndex,
                        targetEdge = targetEdge
                    )
                    if (boundaryTransition && navigationMode == EpubCoreNavigationMode.Sequential) {
                        epubCoreSuppressProgressSync = true
                        epubCoreBoundaryTransition = false
                        epubCorePendingNavigation = null
                        epubCoreLoading = false
                        epubCoreLoadingChapterIndex = null
                        epubCoreForegroundTarget = null
                        binding.epubReadView.clearLoading()
                        val replaced = binding.epubReadView.replaceBoundaryLoadingPage(
                                transactionId = epubCoreBoundaryTransactionId,
                                direction = epubCoreBoundaryDirection,
                                targetChapterIndex = chapterIndex,
                                targetPages = pages,
                                resetPageOffset = targetEdge != EpubCorePageEdge.End
                            )
                        if (!replaced) {
                            binding.epubReadView.clearBoundaryLoadingTurn()
                            epubCoreSuppressProgressSync = true
                            binding.epubReadView.setPages(pages, initialPage)
                        }
                        commitEpubCoreDisplayedChapter(
                            chapterIndex = chapterIndex,
                            chapterPageIndex = initialPage,
                            requestSeq = requestSeq
                        )
                        contentLoadFinish()
                        onFinish?.invoke()
                        return@withContext
                    } else {
                        epubCoreSuppressProgressSync = true
                        binding.epubReadView.setPages(pages, initialPage)
                        commitEpubCoreDisplayedChapter(
                            chapterIndex = chapterIndex,
                            chapterPageIndex = binding.epubReadView.currentChapterPageIndex(),
                            requestSeq = requestSeq
                        )
                    }
                    contentLoadFinish()
                }.onFailure {
                    epubCoreLoading = false
                    epubCoreLoadingChapterIndex = null
                    epubCorePendingNavigation = null
                    epubCoreBoundaryTransition = false
                    epubCoreForegroundTarget = null
                    epubCoreSuppressProgressSync = false
                    binding.epubReadView.clearLoading()
                    binding.epubReadView.clearBoundaryLoadingTurn()
                    AppLog.putDebug("EPUB core render failed: ${it.localizedMessage}", it)
                    if (it is ReaderError.BackendUnavailable) {
                        // 阶段 2.8 / AD-16：渲染进程崩溃（引擎不可用）⇒ **回落 canvas 标准排版并提示**，
                        // 而不是把用户丢在「本章渲染失败」页（此前该路径只静默降级，属缺口）。
                        // S6 接线（AD-28②）：上报治理层 ⇒ **整书**原子降级，后续章节不再重试 WebView
                        //（否则每章都撞一次崩溃的引擎 = 逐章抖动 + 反复闪回）。
                        val outcome = renderGovernor.onChapterFailure(
                            book.bookUrl, chapterIndex, RenderFailure.ENGINE_UNAVAILABLE
                        )
                        AppLog.putDebug(
                            "EPUB 引擎不可用 ⇒ 书级降级: degraded=${outcome.degraded}, " +
                                    "backend=${outcome.backend}, chapter=$chapterIndex"
                        )
                        switchEpubCore(false)
                        toastOnUi(getString(R.string.epub_render_engine_fallback))
                        fallback?.invoke()
                    } else if (keepCurrentPageUntilReady && epubCoreActive) {
                        toastOnUi((it.localizedMessage ?: it.toString()).take(120))
                    } else {
                        binding.epubReadView.layoutConfig = config
                        switchEpubCore(true)
                        binding.epubReadView.setError(
                            getString(R.string.error) + "\n" + (it.localizedMessage ?: it.toString())
                        )
                    }
                    contentLoadFinish()
                }
                onFinish?.invoke()
            }
        }
    }

    private suspend fun loadEpubCorePagesWithRetry(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig
    ): List<EpubCorePage> {
        return try {
            loadEpubCorePagesOnce(book, chapterIndex, config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReaderError.BackendUnavailable) {
            // 阶段 2.8：渲染进程崩溃（引擎不可用）⇒ 同参数重试无意义（与
            // EpubRenderFallbackPolicy「ENGINE_UNAVAILABLE 跳过 WEB_LAYOUT」同口径），直接上抛由宿主回落
            throw e
        } catch (throwable: Throwable) {
            AppLog.putDebug(
                "EPUB core foreground retry: index=$chapterIndex, ${throwable.localizedMessage}",
                throwable
            )
            EpubCoreProvider.cancelForegroundLayout(book)
            loadEpubCorePagesOnce(book, chapterIndex, config)
        }
    }

    private suspend fun loadEpubCorePagesOnce(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig
    ): List<EpubCorePage> {
        return EpubCoreProvider.paginate(book, chapterIndex, config)
            .takeIf { it.isNotEmpty() }
            ?: error("empty page")
    }

    private fun prepareEpubCoreLayout(onReady: () -> Unit) {
        binding.run {
            if (!epubCoreWaitingForLayout) {
                epubCoreWaitingForLayout = true
                epubReadView.visibility = View.INVISIBLE
                readView.isVisible = !epubCoreActive
                epubReadView.requestLayout()
            }
            epubReadView.visibility = View.INVISIBLE
            epubReadView.doOnLayout {
                epubCoreWaitingForLayout = false
                onReady()
            }
        }
    }

    private fun refreshEpubCoreAfterConfigurationChange() {
        binding.epubReadView.doOnLayout {
            val currentConfig = binding.epubReadView.layoutConfig
            val nextConfig = buildEpubCoreLayoutConfig()
            if (currentConfig == null || !currentConfig.sameEpubLayoutAs(nextConfig)) {
                loadEpubCoreContent(resetPageOffset = false)
            } else {
                upEpubRendererStyle()
                binding.epubReadView.invalidateRendererStyle()
            }
        }
    }

    private fun applyEpubRendererStyleOnly() {
        upEpubRendererStyle()
        binding.epubReadView.invalidateRendererStyle()
    }

    private fun showEpubCoreLoadingPage(chapterIndex: Int, config: EpubCoreLayoutConfig) {
        upEpubRendererStyle()
        binding.epubReadView.layoutConfig = config
        switchEpubCore(true)
        epubCoreSuppressProgressSync = true
        // 首屏加载模板（reader-theme-family 3.12）：**只在整章切换**这条路径注入 ——
        // 边界加载（章末续取）不注入 ⇒ 保持既有底部徽标（见 EpubReadView.setLoadingTemplate 的说明）。
        // 读取失败/未选 ⇒ 传 null ⇒ 回落既有遮罩（模板机制**永不阻断**开书）。
        // R39.2：关闭「首屏效果」开关时传 null ⇒ 回落既有遮罩（与文本面同口径）
        binding.epubReadView.setLoadingTemplate(
            if (AppConfig.epubLoadingEnabled) {
                runCatching { EpubLoadingTemplateManager.selected(this) }.getOrNull()
            } else {
                null
            },
            AppConfig.isNightTheme
        )
        binding.epubReadView.showLoading(chapterIndex, getString(R.string.loading))
        upSeekBarProgress()
    }

    private fun syncEpubCoreProgress(pageIndex: Int, pageCount: Int) {
        val page = binding.epubReadView.currentPage()
        if (page?.chapterHref?.startsWith("loading:") == true) return
        val oldChapterIndex = ReadBook.durChapterIndex
        val chapterIndex = page?.chapterIndex ?: oldChapterIndex
        val chapterPageIndex = page?.pageIndex ?: pageIndex
        epubCorePageCount = page?.totalPagesInChapter ?: pageCount
        if (epubCoreSuppressProgressSync) return
        ReadBook.durChapterIndex = chapterIndex
        ReadBook.durChapterPos = chapterPageIndex.coerceAtLeast(0)
        ReadBook.saveRead(true)
        if (chapterIndex != oldChapterIndex) {
            upMenuView()
            scheduleEpubCorePrefetchWindow(chapterIndex)
        } else {
            maybeAdvanceEpubCorePrefetch(chapterIndex, chapterPageIndex, epubCorePageCount)
        }
        pageChanged()
    }

    private fun epubCoreTargetEdge(
        resetPageOffset: Boolean,
        boundaryTransition: Boolean
    ): EpubCorePageEdge {
        return when {
            boundaryTransition -> epubCoreBoundaryTargetEdge
            resetPageOffset -> EpubCorePageEdge.Start
            else -> EpubCorePageEdge.Keep
        }
    }

    private fun epubCoreInitialPageIndex(
        pages: List<EpubCorePage>,
        chapterIndex: Int,
        targetEdge: EpubCorePageEdge
    ): Int {
        if (pages.isEmpty()) return 0
        return when (targetEdge) {
            EpubCorePageEdge.Start -> 0
            EpubCorePageEdge.End -> pages.lastIndex
            EpubCorePageEdge.Keep -> binding.epubReadView
                .preferredPageIndexForReload(chapterIndex, ReadBook.durChapterPos)
                .coerceIn(0, pages.lastIndex)
        }
    }

    private fun maybeAdvanceEpubCorePrefetch(chapterIndex: Int, chapterPageIndex: Int, chapterPageCount: Int) {
        if (!epubCoreActive || epubCoreLoading || epubCorePendingNavigation != null) return
        if (chapterPageCount <= 0) return
        val remaining = chapterPageCount - 1 - chapterPageIndex
        if (remaining > 1) return
        val nextIndex = chapterIndex + 1
        if (nextIndex !in 0 until ReadBook.chapterSize) return
        scheduleEpubCorePrefetchWindow(nextIndex, epubCoreRequestSeq)
    }

    private fun cancelActiveEpubCoreNavigation(
        clearBoundary: Boolean = true,
        advanceRequestSeq: Boolean = true
    ) {
        if (advanceRequestSeq) {
            epubCoreRequestSeq++
        }
        epubCoreLoadJob?.cancel()
        epubCoreLoadJob = null
        epubCoreLoading = false
        epubCoreLoadingChapterIndex = null
        epubCorePendingNavigation = null
        epubCoreBoundaryTransition = false
        epubCoreForegroundTarget = null
        epubCoreSuppressProgressSync = false
        binding.epubReadView.clearLoading()
        if (clearBoundary) {
            binding.epubReadView.clearBoundaryLoadingTurn()
            epubCoreBoundaryDirection = 0
            epubCoreBoundaryTargetEdge = EpubCorePageEdge.Start
        }
    }

    private fun commitEpubCoreDisplayedChapter(
        chapterIndex: Int,
        chapterPageIndex: Int = binding.epubReadView.currentChapterPageIndex(),
        requestSeq: Long = ++epubCoreRequestSeq,
        schedulePrefetch: Boolean = true
    ) {
        epubCoreSuppressProgressSync = false
        epubCorePendingNavigation = null
        epubCoreLoading = false
        epubCoreLoadingChapterIndex = null
        epubCoreForegroundTarget = null
        binding.epubReadView.clearLoading()
        epubCorePageCount = binding.epubReadView.currentChapterPageCount()
        if (epubCorePageCount > 0) {
            epubCoreEstimatedPages[chapterIndex] = epubCorePageCount
        }
        ReadBook.durChapterIndex = chapterIndex
        ReadBook.durChapterPos = chapterPageIndex.coerceAtLeast(0)
        epubCoreCommittedChapterIndex = chapterIndex
        ReadBook.saveRead(true)
        binding.readMenu.upBookView()
        upSeekBarProgress()
        pageChanged()
        if (schedulePrefetch) {
            scheduleEpubCorePrefetchWindow(chapterIndex, requestSeq)
        }
        AppLog.putDebug(
            "EPUB core commit: chapter=$chapterIndex, page=$chapterPageIndex, " +
                    "pages=$epubCorePageCount, seq=$requestSeq"
        )
    }

    private fun handleEpubCoreConfigUpdate(values: List<Int>) {
        if (values.contains(13)) {
            reloadAfterEpubEngineChanged()
            return
        }
        if (values.contains(0)) {
            upSystemUiVisibility()
        }
        if (values.any { it == 8 || it == 10 }) {
            ChapterProvider.upStyle()
        }
        val needsLayout = values.any { it == 1 || it == 2 || it == 5 || it == 6 || it == 8 || it == 10 }
        if (needsLayout) {
            ReadBook.book?.takeIf { it.isEpub }?.let { book ->
                cancelEpubCoreForegroundHard(book)
                cancelEpubCorePrefetchHard(book)
            }
            loadEpubCoreContent(resetPageOffset = false, keepCurrentPageUntilReady = true)
            return
        }
        if (values.contains(0)) {
            refreshEpubCoreAfterConfigurationChange()
        } else {
            applyEpubRendererStyleOnly()
        }
    }

    private fun handleReadConfigUpdate(values: List<Int>) = binding.run {
        if (values.contains(13)) {
            reloadAfterEpubEngineChanged()
            return@run
        }
        val needSystemUi = values.contains(0)
        val needBackground = values.contains(1)
        val needStyle = values.any { it == 2 || it == 8 || it == 10 }
        val needReload = values.any { it == 5 || it == 6 || it == 8 || it == 10 }
        val needInvalidate = values.contains(9)
        val needSubmitRender = values.contains(11)
        var textRenderInvalidated = false
        if (needSystemUi) {
            upSystemUiVisibility()
        }
        if (values.contains(4)) {
            readView.upPageSlopSquare()
        }
        if (values.contains(12)) {
            readView.upPageTouchClick()
        }
        if (epubCoreActive) {
            handleEpubCoreConfigUpdate(values)
            return@run
        }
        if (needBackground) {
            readView.upBg()
        }
        if (values.contains(3)) {
            readView.upBgAlpha()
        }
        if (needStyle) {
            readView.upStyle()
            if (!needReload) {
                readView.invalidateTextPage()
                readView.submitRenderTask()
                textRenderInvalidated = true
            }
        }
        if (needReload && isInitFinish) {
            ReadBook.relayoutCurrentContent("read-config")
        } else {
            if (needInvalidate && !textRenderInvalidated) {
                readView.invalidateTextPage()
            }
            if (needSubmitRender && !textRenderInvalidated) {
                readView.submitRenderTask()
            }
        }
    }

    private fun reloadAfterEpubEngineChanged() {
        val book = ReadBook.book ?: return
        if (!book.isEpub) return
        // 引擎开关变更 ⇒ 清掉书级降级状态：用户显式切换引擎后应重新按新引擎尝试
        //（否则"上次崩溃降级到 canvas"会粘住，切换引擎也不生效 —— 看起来像引擎开关没用）
        renderGovernor.dispose()
        cancelEpubCoreForegroundHard(book)
        cancelEpubCorePrefetchHard(book)
        EpubCoreProvider.clearBookCache(book)
        EpubFile.clearBook(book)
        BookHelp.clearCache(book)
        ReadBook.clearTextChapter()
        ReadBook.msg = null
        if (isEpubCoreMode()) {
            switchEpubCore(true)
            loadEpubCoreContent(resetPageOffset = false, keepCurrentPageUntilReady = false)
        } else {
            switchEpubCore(false)
            ChapterProvider.upStyle()
            // 3.13：上面刚 `clearTextChapter()` ⇒ 文本面此时无内容页 ⇒ 立刻挂上首屏模板，再发起加载
            syncTextLoadingOverlay()
            ReadBook.loadContent(resetPageOffset = false)
        }
        binding.readMenu.upBookView()
        upSeekBarProgress()
    }

    private fun EpubCoreLayoutConfig.sameEpubLayoutAs(other: EpubCoreLayoutConfig): Boolean {
        return pageWidthPx == other.pageWidthPx &&
            pageHeightPx == other.pageHeightPx &&
            paddingLeftPx == other.paddingLeftPx &&
            paddingTopPx == other.paddingTopPx &&
            paddingRightPx == other.paddingRightPx &&
            paddingBottomPx == other.paddingBottomPx &&
            readerPaddingLeftPx == other.readerPaddingLeftPx &&
            readerPaddingTopPx == other.readerPaddingTopPx &&
            readerPaddingRightPx == other.readerPaddingRightPx &&
            readerPaddingBottomPx == other.readerPaddingBottomPx &&
            paragraphSpacingPx == other.paragraphSpacingPx &&
            alignment == other.alignment &&
            textFullJustify == other.textFullJustify &&
            lineSpacingMultiplier == other.lineSpacingMultiplier &&
            lineSpacingExtraPx == other.lineSpacingExtraPx &&
            textPaint.textSize == other.textPaint.textSize &&
            textPaint.letterSpacing == other.textPaint.letterSpacing &&
            textPaint.color == other.textPaint.color &&
            textPaint.typeface?.style == other.textPaint.typeface?.style &&
            readerFontFamily == other.readerFontFamily &&
            readerFontUrl == other.readerFontUrl &&
            readerFontPath == other.readerFontPath &&
            scrollMode == other.scrollMode
    }

    private fun prefetchAdjacentEpubCoreChapters(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig,
        requestSeq: Long
    ) {
        cancelEpubCorePrefetch()
        val mode = currentEpubCoreSchedule()
        val candidates = epubCorePrefetchCandidatesByPageBudget(book, chapterIndex, config, mode)
        if (candidates.isEmpty()) return
        val workerCount = mode.workerCount.coerceAtLeast(1).coerceAtMost(candidates.size)
        AppLog.putDebug(
            "EPUB core prefetch schedule: mode=${mode.key}, budget=${mode.pageBudget}, center=$chapterIndex, " +
                    "workers=$workerCount, targets=${candidates.joinToString()}"
        )
        repeat(workerCount) { slot ->
            val targets = candidates.filterIndexed { index, _ -> index % workerCount == slot }
            if (targets.isEmpty()) return@repeat
            val job = lifecycleScope.launch(IO) {
                targets.forEach { index ->
                    ensureActive()
                    if (requestSeq != epubCoreRequestSeq || ReadBook.book?.bookUrl != book.bookUrl) return@launch
                    val cachedPages = EpubCoreProvider.peekPages(book, index, config)
                    if (cachedPages != null) {
                        epubCoreEstimatedPages[index] = cachedPages.size.coerceAtLeast(1)
                        AppLog.putDebug("EPUB core prefetch skip cache: index=$index")
                        if (config.scrollMode) {
                            withContext(Main.immediate) {
                                mergeEpubCoreScrollPrefetch(
                                    book = book,
                                    requestSeq = requestSeq,
                                    mode = mode,
                                    chapterIndex = index,
                                    pages = cachedPages
                                )
                            }
                        }
                        return@forEach
                    }
                    runCatching {
                        EpubCoreProvider.paginate(book, index, config, backgroundSlot = slot)
                    }.onFailure {
                        if (it is CancellationException) throw it
                        AppLog.putDebug("EPUB core prefetch failed: index=$index, ${it.localizedMessage}", it)
                    }.onSuccess { pages ->
                        if (pages.isEmpty()) return@onSuccess
                        withContext(Main.immediate) {
                            val currentBook = ReadBook.book
                            if (requestSeq != epubCoreRequestSeq ||
                                currentBook?.bookUrl != book.bookUrl ||
                                currentBook?.isEpub != true ||
                                !epubCoreActive ||
                                epubCoreLoading ||
                                epubCorePendingNavigation != null ||
                                currentEpubCoreSchedule().key != mode.key
                            ) {
                                return@withContext
                            }
                            epubCoreEstimatedPages[index] = pages.size.coerceAtLeast(1)
                            AppLog.putDebug("EPUB core prefetch ready: index=$index, pages=${pages.size}")
                            if (config.scrollMode) {
                                mergeEpubCoreScrollPrefetch(
                                    book = book,
                                    requestSeq = requestSeq,
                                    mode = mode,
                                    chapterIndex = index,
                                    pages = pages
                                )
                            }
                        }
                    }
                }
            }
            epubCorePrefetchJobs += job
        }
    }

    private fun mergeEpubCoreScrollPrefetch(
        book: Book,
        requestSeq: Long,
        mode: EpubCoreScheduleMode,
        chapterIndex: Int,
        pages: List<EpubCorePage>
    ) {
        val currentBook = ReadBook.book
        if (requestSeq != epubCoreRequestSeq ||
            currentBook?.bookUrl != book.bookUrl ||
            currentBook?.isEpub != true ||
            !epubCoreActive ||
            epubCoreLoading ||
            epubCorePendingNavigation != null ||
            currentEpubCoreSchedule().key != mode.key ||
            ReadBook.pageAnim() != PageAnim.scrollPageAnim
        ) {
            return
        }
        if (binding.epubReadView.mergeAdjacentPages(pages)) {
            AppLog.putDebug("EPUB core scroll prefetch merged: index=$chapterIndex, pages=${pages.size}")
        }
    }

    private fun cancelEpubCorePrefetch() {
        epubCorePrefetchJobs.forEach { it.cancel() }
        epubCorePrefetchJobs.clear()
    }

    private fun cancelEpubCorePrefetchHard(book: Book? = ReadBook.book?.takeIf { it.isEpub }) {
        cancelEpubCorePrefetch()
        epubCoreEstimatedPages.clear()
        EpubCoreProvider.cancelBackgroundLayouts(book)
    }

    private fun cancelEpubCoreForegroundHard(book: Book? = ReadBook.book?.takeIf { it.isEpub }) {
        EpubCoreProvider.cancelForegroundLayout(book)
    }

    private fun scheduleEpubCorePrefetchWindow(
        chapterIndex: Int = binding.epubReadView.currentPage()?.chapterIndex ?: ReadBook.durChapterIndex,
        requestSeq: Long = epubCoreRequestSeq
    ) {
        val book = ReadBook.book?.takeIf { it.isEpub } ?: return
        if (!epubCoreActive || epubCoreLoading || epubCorePendingNavigation != null) return
        prefetchAdjacentEpubCoreChapters(
            book = book,
            chapterIndex = chapterIndex,
            config = buildEpubCoreLayoutConfig(),
            requestSeq = requestSeq
        )
    }

    private fun epubCorePrefetchCandidatesByPageBudget(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig,
        mode: EpubCoreScheduleMode
    ): List<Int> {
        val candidates = arrayListOf<Int>()
        var pages = 0
        fun estimate(index: Int): Int {
            epubCoreEstimatedPages[index]?.let { return it.coerceAtLeast(1) }
            EpubCoreProvider.peekPages(book, index, config)?.let {
                val size = it.size.coerceAtLeast(1)
                epubCoreEstimatedPages[index] = size
                return size
            }
            return epubCoreFallbackEstimatedPages()
        }
        fun add(index: Int): Boolean {
            if (index !in 0 until ReadBook.chapterSize || index in candidates) return false
            val estimated = estimate(index)
            candidates += index
            pages += estimated
            return pages < mode.pageBudget
        }
        val minForwardChapters = when (mode) {
            EpubCoreScheduleMode.Light -> 2
            EpubCoreScheduleMode.Normal -> 4
            EpubCoreScheduleMode.Performance -> 6
        }
        for (distance in 1..minForwardChapters) {
            add(chapterIndex + distance)
        }
        var distance = 1
        while (pages < mode.pageBudget && distance <= ReadBook.chapterSize) {
            val forward = chapterIndex + distance
            val backward = chapterIndex - distance
            val canForward = add(forward)
            if (pages >= mode.pageBudget) break
            val canBackward = add(backward)
            if (!canForward && !canBackward) {
                distance++
                continue
            }
            distance++
        }
        return candidates
    }

    private fun epubCoreFallbackEstimatedPages(): Int {
        val known = epubCoreEstimatedPages.values.filter { it > 0 }
        if (known.isNotEmpty()) {
            return (known.sum() / known.size).coerceIn(1, 5)
        }
        return epubCorePageCount.takeIf { it > 0 }?.coerceIn(1, 5) ?: 1
    }

    private fun currentEpubCoreSchedule(): EpubCoreScheduleMode {
        return EpubCoreScheduleMode.fromKey(AppConfig.epubCoreScheduleMode)
    }

    private fun showEpubCoreScheduleModeDialog() {
        val modes = EpubCoreScheduleMode.values()
        showComposeChoiceListDialog(
            getString(R.string.epub_core_schedule_mode),
            modes.map { getString(it.titleRes) }
        ) { index ->
            val mode = modes.getOrNull(index) ?: return@showComposeChoiceListDialog
            if (AppConfig.epubCoreScheduleMode == mode.key) return@showComposeChoiceListDialog
            AppConfig.epubCoreScheduleMode = mode.key
            menu?.findItem(R.id.menu_epub_schedule_mode)?.title =
                "${getString(R.string.epub_core_schedule_mode)} (${getString(mode.titleRes)})"
            val book = ReadBook.book?.takeIf { it.isEpub } ?: return@showComposeChoiceListDialog
            cancelEpubCorePrefetchHard(book)
            if (!epubCoreActive || epubCoreLoading) return@showComposeChoiceListDialog
            val chapterIndex = binding.epubReadView.currentPage()?.chapterIndex ?: ReadBook.durChapterIndex
            scheduleEpubCorePrefetchWindow(chapterIndex)
        }
    }

    private fun buildEpubCoreLayoutConfig(): EpubCoreLayoutConfig {
        val view = binding.epubReadView
        val scrollMode = ReadBook.pageAnim() == PageAnim.scrollPageAnim
        val textPaint = TextPaint().apply {
            isAntiAlias = true
            color = ReadBookConfig.textColor
            textSize = ReadBookConfig.textSize.toFloat().spToPx()
            letterSpacing = ReadBookConfig.letterSpacing
            typeface = ChapterProvider.contentPaint.typeface
        }
        val readerFontName = epubCoreReaderFontName()
        return EpubCoreLayoutConfig(
            pageWidthPx = view.width,
            pageHeightPx = view.height,
            paddingLeftPx = 0,
            paddingTopPx = 0,
            paddingRightPx = 0,
            paddingBottomPx = 0,
            readerPaddingLeftPx = ReadBookConfig.paddingLeft.dpToPx(),
            readerPaddingTopPx = if (scrollMode) 0 else ReadBookConfig.paddingTop.dpToPx(),
            readerPaddingRightPx = ReadBookConfig.paddingRight.dpToPx(),
            readerPaddingBottomPx = if (scrollMode) 0 else ReadBookConfig.paddingBottom.dpToPx(),
            paragraphSpacingPx = (ReadBookConfig.paragraphSpacing.dpToPx() / 2).coerceAtLeast(8),
            textPaint = textPaint,
            readerFontFamily = readerFontName,
            readerFontUrl = epubCoreReaderFontUrl(),
            readerFontPath = ReadBookConfig.textFont.takeIf { it.isNotBlank() },
            textFullJustify = ReadBookConfig.textFullJustify,
            lineSpacingExtraPx = ReadBookConfig.lineSpacingExtra.toFloat(),
            scrollMode = scrollMode
        )
    }

    private fun upEpubRendererStyle() {
        val config = ReadBookConfig.durConfig
        val bgColor = runCatching {
            if (config.curBgType() == 0) {
                android.graphics.Color.parseColor(config.curBgStr())
            } else {
                android.graphics.Color.rgb(250, 248, 241)
            }
        }.getOrDefault(android.graphics.Color.rgb(250, 248, 241))
        binding.epubReadView.renderer.backgroundColor = bgColor
        binding.epubReadView.renderer.textColor = ReadBookConfig.textColor
        binding.epubReadView.renderer.imageResolver = ReadBook.book
            ?.takeIf { it.isEpub }
            ?.let { EpubCoreProvider.imageResolverOrNull(it) }
        binding.epubReadView.renderer.typefaceResolver = ReadBook.book
            ?.takeIf { it.isEpub }
            ?.let { EpubCoreProvider.typefaceResolverOrNull(it) }
        binding.epubReadView.renderer.textPaint = TextPaint().apply {
            isAntiAlias = true
            color = ReadBookConfig.textColor
            textSize = ReadBookConfig.textSize.toFloat().spToPx()
            letterSpacing = ReadBookConfig.letterSpacing
            typeface = ChapterProvider.contentPaint.typeface
        }
        binding.epubReadView.renderer.lineSpacingExtra = ReadBookConfig.lineSpacingExtra.toFloat()
        binding.epubReadView.invalidate()
    }

    private fun epubCoreReaderFontName(): String? {
        return if (ReadBookConfig.textFont.isBlank()) {
            when (AppConfig.systemTypefaces) {
                1 -> "serif"
                2 -> "monospace"
                else -> "sans-serif"
            }
        } else {
            "legado-reader-font"
        }
    }

    private fun epubCoreReaderFontUrl(): String? {
        return ReadBookConfig.textFont
            .takeIf { it.isNotBlank() }
            ?.let { "https://epub.local/__legado_reader_font__" }
    }

    private fun nextEpubPage() {
        if (!epubCoreActive && !epubCoreLoading) return
        if (epubCoreLoading) {
            requestEpubCoreChapterByDirection(1)
            return
        }
        if (binding.epubReadView.nextPage()) return
        requestEpubCoreChapterByDirection(1)
    }

    private fun previousEpubPage() {
        if (!epubCoreActive && !epubCoreLoading) return
        if (epubCoreLoading) {
            requestEpubCoreChapterByDirection(-1)
            return
        }
        if (binding.epubReadView.previousPage()) return
        requestEpubCoreChapterByDirection(-1)
    }

    private fun openEpubCoreChapter(
        index: Int,
        resetPageOffset: Boolean,
        navigationMode: EpubCoreNavigationMode = EpubCoreNavigationMode.ExplicitReplace,
        boundaryTransition: Boolean = false
    ) {
        val chapterIndex = index.coerceIn(0, (ReadBook.chapterSize - 1).coerceAtLeast(0))
        ReadBook.durChapterPos = if (resetPageOffset) 0 else ReadBook.durChapterPos
        loadEpubCoreContent(
            targetChapterIndex = chapterIndex,
            resetPageOffset = resetPageOffset,
            navigationMode = navigationMode,
            boundaryTransition = boundaryTransition
        )
    }

    override fun openNextEpubCoreChapter() {
        requestEpubCoreChapterByDirection(1)
    }

    override fun openPreviousEpubCoreChapter() {
        requestEpubCoreChapterByDirection(-1)
    }

    private fun requestEpubCoreChapterByDirection(
        direction: Int,
        boundaryTransition: Boolean = false
    ) {
        if (direction == 0 || ReadBook.chapterSize <= 0) return
        val baseIndex = binding.epubReadView.currentPage()
            ?.takeIf { !it.chapterHref.startsWith("loading:") }
            ?.chapterIndex
            ?: epubCoreCommittedChapterIndex
            ?: ReadBook.durChapterIndex
        val targetIndex = baseIndex + direction
        if (targetIndex !in 0 until ReadBook.chapterSize) return
        epubCoreBoundaryTransition = boundaryTransition
        if (boundaryTransition) {
            cancelEpubCorePrefetch()
            epubCoreBoundaryTransactionId++
            epubCoreBoundaryDirection = direction
            epubCoreBoundaryTargetEdge = if (direction > 0) {
                EpubCorePageEdge.Start
            } else {
                EpubCorePageEdge.End
            }
            epubCorePendingNavigation = EpubCoreNavigationRequest(targetIndex, direction > 0)
            val book = ReadBook.book?.takeIf { it.isEpub }
            val config = book?.let { buildEpubCoreLayoutConfig() }
            if (book != null && config != null &&
                startCachedEpubCoreBoundaryTurn(
                    book = book,
                    chapterIndex = targetIndex,
                    config = config,
                    direction = direction,
                    resetPageOffset = direction > 0
                )
            ) {
                return
            }
            val currentPage = binding.epubReadView.currentPage()
                ?.takeIf { !it.chapterHref.startsWith("loading:") }
            if (currentPage != null) {
                val started = binding.epubReadView.startBoundaryLoadingTurn(
                    transactionId = epubCoreBoundaryTransactionId,
                    direction = direction,
                    targetChapterIndex = targetIndex,
                    message = getString(R.string.loading)
                )
                if (started) {
                    AppLog.putDebug(
                        "EPUB core boundary deferred: from=$baseIndex to=$targetIndex, direction=$direction"
                    )
                    return
                }
            }
            epubCorePendingNavigation = null
        }
        requestEpubCoreChapter(
            index = targetIndex,
            resetPageOffset = direction > 0,
            navigationMode = EpubCoreNavigationMode.Sequential,
            boundaryTransition = boundaryTransition
        )
    }

    private fun requestEpubCoreChapter(
        index: Int,
        resetPageOffset: Boolean,
        navigationMode: EpubCoreNavigationMode,
        boundaryTransition: Boolean = false
    ) {
        if (ReadBook.chapterSize <= 0) return
        val chapterIndex = index.coerceIn(0, ReadBook.chapterSize - 1)
        val currentRealPage = binding.epubReadView.currentPage()
            ?.takeIf { !it.chapterHref.startsWith("loading:") }
        if (!boundaryTransition &&
            chapterIndex == currentRealPage?.chapterIndex &&
            !epubCoreLoading
        ) {
            binding.epubReadView.setChapterPageEdge(chapterIndex, toLastPage = !resetPageOffset)
            return
        }
        if (!boundaryTransition &&
            navigationMode == EpubCoreNavigationMode.Sequential &&
            epubCoreActive &&
            currentRealPage != null &&
            binding.epubReadView.setChapterPageEdge(chapterIndex, toLastPage = !resetPageOffset)
        ) {
            finishEpubCoreInstantNavigation(chapterIndex)
            return
        }
        if (epubCoreLoading) {
            val previous = epubCoreForegroundTarget
            AppLog.putDebug(
                "EPUB core navigation preempt: from=${previous?.chapterIndex} to=$chapterIndex reset=$resetPageOffset"
            )
            cancelActiveEpubCoreNavigation(clearBoundary = !boundaryTransition)
        }
        val book = ReadBook.book?.takeIf { it.isEpub }
        val config = buildEpubCoreLayoutConfig()
        if (book != null && applyEpubCoreCachedPages(book, chapterIndex, config, resetPageOffset, navigationMode, boundaryTransition)) {
            return
        }
        openEpubCoreChapter(chapterIndex, resetPageOffset, navigationMode)
    }

    private fun startCachedEpubCoreBoundaryTurn(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig,
        direction: Int,
        resetPageOffset: Boolean
    ): Boolean {
        val cachedPages = EpubCoreProvider.peekPages(book, chapterIndex, config) ?: return false
        if (cachedPages.isEmpty()) return false
        AppLog.putDebug(
            "EPUB core boundary cache hit: index=$chapterIndex, pages=${cachedPages.size}, direction=$direction"
        )
        upEpubRendererStyle()
        binding.epubReadView.layoutConfig = config
        switchEpubCore(true)
        epubCoreSuppressProgressSync = false
        epubCoreBoundaryTransition = false
        epubCorePendingNavigation = null
        epubCoreLoading = false
        epubCoreLoadingChapterIndex = null
        epubCoreForegroundTarget = null
        binding.epubReadView.clearLoading()
        epubCoreEstimatedPages[chapterIndex] = cachedPages.size.coerceAtLeast(1)
        if (!binding.epubReadView.mergeAdjacentPages(cachedPages)) {
            binding.epubReadView.setPages(cachedPages, if (resetPageOffset) 0 else cachedPages.lastIndex)
            finishEpubCoreInstantNavigation(chapterIndex)
            return true
        }
        val turned = if (direction > 0) {
            binding.epubReadView.nextPage()
        } else {
            binding.epubReadView.previousPage()
        }
        if (!turned) {
            binding.epubReadView.setChapterPageEdge(chapterIndex, toLastPage = !resetPageOffset)
            finishEpubCoreInstantNavigation(chapterIndex)
        }
        return true
    }

    private fun applyEpubCoreCachedPages(
        book: Book,
        chapterIndex: Int,
        config: EpubCoreLayoutConfig,
        resetPageOffset: Boolean,
        navigationMode: EpubCoreNavigationMode,
        boundaryTransition: Boolean = false
    ): Boolean {
        val cachedPages = EpubCoreProvider.peekPages(book, chapterIndex, config) ?: return false
        if (cachedPages.isEmpty()) return false
        AppLog.putDebug("EPUB core navigation cache hit: index=$chapterIndex, pages=${cachedPages.size}")
        upEpubRendererStyle()
        binding.epubReadView.layoutConfig = config
        switchEpubCore(true)
        if (boundaryTransition && navigationMode == EpubCoreNavigationMode.Sequential) {
            epubCoreSuppressProgressSync = true
            epubCoreBoundaryTransition = false
            epubCorePendingNavigation = null
            epubCoreLoading = false
            epubCoreLoadingChapterIndex = null
            epubCoreForegroundTarget = null
            binding.epubReadView.clearLoading()
            val replaced = binding.epubReadView.replaceBoundaryLoadingPage(
                transactionId = epubCoreBoundaryTransactionId,
                direction = epubCoreBoundaryDirection,
                targetChapterIndex = chapterIndex,
                targetPages = cachedPages,
                resetPageOffset = epubCoreBoundaryTargetEdge != EpubCorePageEdge.End
            )
            if (!replaced) {
                binding.epubReadView.clearBoundaryLoadingTurn()
                if (!binding.epubReadView.mergeAdjacentPages(cachedPages)) {
                    binding.epubReadView.setPages(cachedPages, if (resetPageOffset) 0 else cachedPages.lastIndex)
                }
            }
            commitEpubCoreDisplayedChapter(
                chapterIndex = chapterIndex,
                chapterPageIndex = if (epubCoreBoundaryTargetEdge == EpubCorePageEdge.End) {
                    cachedPages.lastIndex
                } else {
                    0
                },
                requestSeq = epubCoreRequestSeq
            )
            return true
        } else {
            epubCoreSuppressProgressSync = true
            if (navigationMode == EpubCoreNavigationMode.ExplicitReplace ||
                !binding.epubReadView.mergeAdjacentPages(cachedPages)
            ) {
                binding.epubReadView.setPages(cachedPages, if (resetPageOffset) 0 else cachedPages.lastIndex)
            }
            binding.epubReadView.setChapterPageEdge(chapterIndex, toLastPage = !resetPageOffset)
            finishEpubCoreInstantNavigation(chapterIndex)
        }
        epubCoreBoundaryTransition = false
        return true
    }

    private fun finishEpubCoreInstantNavigation(chapterIndex: Int) {
        epubCoreSuppressProgressSync = false
        epubCorePendingNavigation = null
        val requestSeq = epubCoreRequestSeq
        epubCoreLoadJob?.cancel()
        epubCoreLoadJob = null
        epubCoreLoading = false
        epubCoreLoadingChapterIndex = null
        epubCoreForegroundTarget = null
        binding.epubReadView.clearLoading()
        epubCorePageCount = binding.epubReadView.currentChapterPageCount()
        if (epubCorePageCount > 0) {
            epubCoreEstimatedPages[chapterIndex] = epubCorePageCount
        }
        ReadBook.durChapterIndex = chapterIndex
        ReadBook.durChapterPos = binding.epubReadView.currentChapterPageIndex().coerceAtLeast(0)
        epubCoreCommittedChapterIndex = chapterIndex
        ReadBook.saveRead(true)
        binding.readMenu.upBookView()
        upSeekBarProgress()
        scheduleEpubCorePrefetchWindow(chapterIndex, requestSeq)
    }

    private fun consumePendingEpubCoreNavigation() {
        if (epubCoreLoading) return
        val pending = epubCorePendingNavigation ?: return
        epubCorePendingNavigation = null
        epubCoreBoundaryTransition = false
        AppLog.putDebug(
            "EPUB core boundary load after animation: index=${pending.chapterIndex}, reset=${pending.resetPageOffset}"
        )
        if (ReadBook.book?.isEpub != true) return
        requestEpubCoreChapter(
            pending.chapterIndex,
            pending.resetPageOffset,
            EpubCoreNavigationMode.ExplicitReplace,
            boundaryTransition = false
        )
    }

    override fun notifyBookChanged() {
        bookChanged = true
        if (!ReadBook.inBookshelf) {
            viewModel.removeFromBookshelf { super.finish() }
        }
    }

    override fun cancelSelect() {
        runOnUiThread {
            binding.readView.cancelSelect()
            binding.epubReadView.cancelSelect()
        }
    }

    /**
     * 页面改变
     */
    override fun pageChanged() {
        pageChanged = true
        if (!epubCoreActive) {
            binding.readView.onPageChange()
        }
        handler.post {
            upSeekBarProgress()
        }
        executor.execute {
            startBackupJob()
        }
    }

    /**
     * 更新进度条位置
     */
    private fun upSeekBarProgress() {
        // 文本富渲染/模板面没有 canvas 页索引 ⇒ 按章进度呈现，避免显示过期页号
        if (textRichActive || templateActive) {
            binding.readMenu.setSeekPage(ReadBook.durChapterIndex)
            return
        }
        val progress = when (AppConfig.progressBarBehavior) {
            "page" -> if (epubCoreActive) binding.epubReadView.currentChapterPageIndex() else ReadBook.durPageIndex
            else /* chapter */ -> ReadBook.durChapterIndex
        }
        binding.readMenu.setSeekPage(progress)
    }

    /**
     * 显示菜单
     */
    override fun showMenuBar() {
        binding.readMenu.runMenuIn()
    }

    override val oldBook: Book?
        get() = ReadBook.book

    override fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        if (!book.isAudio) {
            viewModel.changeTo(book, toc)
        } else {
            ReadAloud.stop(this)
            lifecycleScope.launch {
                withContext(IO) {
                    ReadBook.book?.migrateTo(book, toc)
                    book.removeType(BookType.updateError)
                    ReadBook.book?.delete()
                    appDb.bookDao.insert(book)
                }
                startActivityForBook(book)
                finish()
            }
        }
    }

    override fun replaceContent(content: String) {
        ReadBook.book?.let {
            viewModel.saveContent(it, content)
        }
    }

    override fun showActionMenu() {
        when {
            isAutoPage -> showDialogFragment<AutoReadDialog>()
            isShowingSearchResult -> binding.searchMenu.runMenuIn()
            else -> binding.readMenu.runMenuIn()
        }
    }

    /**
     * 显示朗读菜单
     */
    override fun showReadAloudDialog() {
        fun openPlayerPanel() {
            binding.readAloudPlayerPanel.openFromBottom(force = true)
        }
        fun startOrOpenPlayerPanel() {
            when {
                !BaseReadAloudService.isRun -> {
                    pendingReadAloudPlayerOpen = true
                    onClickReadAloud()
                }
                BaseReadAloudService.pause -> {
                    ReadAloud.resume(this)
                    openPlayerPanel()
                }
                else -> openPlayerPanel()
            }
        }
        if (binding.readMenu.isVisible) {
            binding.readMenu.runMenuOut {
                startOrOpenPlayerPanel()
            }
        } else {
            startOrOpenPlayerPanel()
        }
    }

    override fun onReadAloudPlayerVisibilityChanged(visible: Boolean) {
        ReadAloudAppCapsuleHost.updateReadBookPanelActive(visible)
        upSystemUiVisibility()
    }

    /**
     * 自动翻页
     */
    override fun autoPage() {
        ReadAloud.stop(this)
        if (isAutoPage) {
            autoPageStop()
        } else {
            binding.readView.autoPager.start()
            binding.readMenu.setAutoPage(true)
            screenTimeOut = -1L
            screenOffTimerStart()
        }
    }

    override fun autoPageStop() {
        if (isAutoPage) {
            binding.readView.autoPager.stop()
            binding.readMenu.setAutoPage(false)
            dismissDialogFragment<AutoReadDialog>()
            upScreenTimeOut()
        }
    }

    override fun openSourceEditActivity() {
        ReadBook.bookSource?.let {
            sourceEditActivity.launch {
                putExtra("sourceUrl", it.bookSourceUrl)
            }
        }
    }

    override fun openBookInfoActivity() {
        ReadBook.book?.let {
            bookInfoActivity.launch {
                putExtra("name", it.name)
                putExtra("author", it.author)
            }
        }
    }

    override fun returnToBookshelf() {
        finish()
    }

    override fun openReplaceRule() {
        replaceActivity.launch(Intent(this, ReplaceRuleActivity::class.java))
    }

    /**
     * 打开目录
     */
    override fun openChapterList() {
        ReadBook.book?.let {
            tocActivity.launch(it.bookUrl)
        }
    }

    /**
     * 打开搜索界面
     */
    override fun openSearchActivity(searchWord: String?) {
        val book = ReadBook.book ?: return
        searchContentActivity.launch {
            putExtra("bookUrl", book.bookUrl)
            putExtra("searchWord", searchWord ?: viewModel.searchContentQuery)
            putExtra("searchResultIndex", viewModel.searchResultIndex)
            viewModel.searchResultList?.first()?.let {
                if (it.query == viewModel.searchContentQuery) {
                    IntentData.put("searchResultList", viewModel.searchResultList)
                }
            }
        }
    }

    /**
     * 禁用书源
     */
    override fun disableSource() {
        viewModel.disableSource()
    }

    /**
     * 显示阅读样式配置
     */
    override fun showReadStyle() {
        showDialogFragment<ReadStyleDialog>()
    }

    /**
     * 显示更多设置
     */
    override fun showMoreSetting() {
        showDialogFragment<MoreConfigDialog>()
    }

    override fun showParagraphRuleQuickDialog() {
        val book = ReadBook.book ?: run {
            toastOnUi(R.string.paragraph_rule_no_book_hint)
            return
        }
        lifecycleScope.launch {
            val isEmpty = withContext(IO) {
                appDb.paragraphRuleDao.all().isEmpty()
            }
            if (isEmpty) {
                toastOnUi(R.string.paragraph_rule_empty)
                return@launch
            }
            ParagraphRuleQuickDialog.create(book.bookUrl)
                .show(supportFragmentManager, "paragraphRuleQuick")
        }
    }

    override fun showBubbleQuickSwitch() {
        showDialogFragment(
            BubbleQuickSwitchDialog.create(
                onSelected = { entry -> applyBubblePackageFromReadMenu(entry) },
                onManage = { startActivity<BubbleManageActivity>() }
            )
        )
    }

    private fun applyBubblePackageFromReadMenu(entry: BubblePackageManager.Entry) {
        lifecycleScope.launch {
            kotlin.runCatching {
                withContext(IO) {
                    BubblePackageManager.apply(entry)
                    ImageProvider.clear()
                }
            }.onSuccess {
                postEvent(EventBus.UP_CONFIG, arrayListOf(5))
                toastOnUi(R.string.success)
            }.onFailure {
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    override fun runCustomReadMenuButton(id: Long) {
        val book = ReadBook.book ?: run {
            toastOnUi(R.string.paragraph_rule_no_book_hint)
            return
        }
        val chapter = ReadBook.curTextChapter?.chapter ?: run {
            toastOnUi(R.string.read_menu_no_current_chapter)
            return
        }
        lifecycleScope.launch {
            val button = withContext(IO) { appDb.readMenuCustomButtonDao.get(id) }
            if (button == null) {
                toastOnUi(R.string.read_menu_custom_button_missing)
                return@launch
            }
            kotlin.runCatching {
                withContext(IO) {
                    val content = BookHelp.getContent(book, chapter).orEmpty()
                    ReadMenuCustomButtonExecutor.execute(
                        this@ReadBookActivity,
                        button,
                        book,
                        chapter,
                        content,
                        ReadBook.bookSource
                    )
                }
            }.onFailure {
                AppLog.put("阅读菜单自定义按键执行失败: ${button.displayName()}\n${it.localizedMessage}", it, true)
                toastOnUi(it.localizedMessage ?: getString(R.string.error))
            }
        }
    }

    override fun editCustomReadMenuButton(id: Long) {
        startActivity<ReadMenuCustomButtonEditActivity> {
            putExtra("id", id)
        }
    }

    override fun loginCustomReadMenuButton(id: Long) {
        lifecycleScope.launch {
            val button = withContext(IO) { appDb.readMenuCustomButtonDao.get(id) }
            if (button == null) {
                toastOnUi(R.string.read_menu_custom_button_missing)
                return@launch
            }
            if (button.loginUrl.isBlank() && button.loginUi.isBlank()) {
                toastOnUi(R.string.source_no_login)
                return@launch
            }
            startActivity<SourceLoginActivity> {
                putExtra("bookType", -1)
                putExtra("type", "readMenuCustomButton")
                putExtra("key", id.toString())
                ReadBook.book?.bookUrl?.let { putExtra("bookUrl", it) }
                putExtra("chapterIndex", ReadBook.durChapterIndex)
            }
        }
    }

    internal fun refreshParagraphRuleLayout() {
        if (ReadBook.book == null) return
        ReadBook.invalidateParagraphRuleLayout()
        ReadBook.callBack?.get()?.upContent(resetPageOffset = false)
        ReadBook.loadContent(resetPageOffset = false)
    }

    override fun openBookCharacters() {
        val book = ReadBook.book ?: run {
            toastOnUi("当前书籍不存在")
            return
        }
        startActivity<BookCharacterManageActivity> {
            putExtra(BookCharacterManageActivity.EXTRA_BOOK_URL, book.bookUrl)
        }
    }

    override fun showSearchSetting() {
        showDialogFragment<MoreConfigDialog>()
    }

    override fun isLibraryCloudEnabled(): Boolean {
        val book = ReadBook.book ?: return false
        if (book.isLocal) return false
        return when (BookCloudEntryModeStore.get(book.bookUrl)) {
            BookCloudEntryMode.CACHE_PACKAGE -> false
            BookCloudEntryMode.LIBRARY_CHAPTER ->
                LibraryContainerManager.readContainer() != null
        }
    }

    override fun libraryCloudState(): LibraryCloudState = libraryCloudState

    override fun showLibraryCloudChapters(refresh: Boolean) {
        val book = ReadBook.book ?: return
        if (BookCloudEntryModeStore.get(book.bookUrl) == BookCloudEntryMode.CACHE_PACKAGE) {
            return
        }
        val chapterIndex = ReadBook.durChapterIndex
        lifecycleScope.launch {
            val session = withContext(IO) {
                if (refresh) {
                    LibraryCloudSync.refreshSession(book)
                } else {
                    currentLibraryCloudSession() ?: LibraryCloudSync.openSession(book)
                }
            }
            libraryCloudSession = session
            libraryCloudState = session.state
            binding.readMenu.updateCloudLibraryState(session.state)
            if (session.state != LibraryCloudState.READY) {
                toastOnUi(libraryCloudStateMessage(session))
                return@launch
            }
            val currentChapter = withContext(IO) {
                appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
            } ?: run {
                toastOnUi("未找到当前章节")
                return@launch
            }
            val versions = withContext(IO) {
                session.listChapterVersions(currentChapter)
            }
            if (versions.isEmpty()) {
                toastOnUi("云端没有匹配当前章节的缓存")
                return@launch
            }
            showLibraryCloudChapterDialog(book, session, currentChapter, versions)
        }
    }

    override fun showLibraryCloudDebug() {
        if (!BuildConfig.BUILD_DEBUG) return
        val book = ReadBook.book ?: return
        val chapterIndex = ReadBook.durChapterIndex
        lifecycleScope.launch {
            val chapter = withContext(IO) {
                appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
            }
            val container = LibraryContainerManager.readContainer()
            val v3Debug = if (chapter != null && container != null) {
                withContext(IO) {
                    val v3SharedBookKey = LibraryCloudKeys.sharedBookKey(book)
                    val v3ExactBookKey = LibraryCloudKeys.bookKey(book)
                    val v3ChapterKey = LibraryCloudKeys.libraryChapterKey(chapter)
                    val currentPaths = listOf(
                        LibraryCloudPaths.v3CurrentPath(v3SharedBookKey, v3ChapterKey),
                        LibraryCloudPaths.v3CurrentPath(v3ExactBookKey, v3ChapterKey)
                    ).distinct()
                    val manifestPaths = listOf(
                        LibraryCloudPaths.v3ManifestPath(v3ExactBookKey, v3ChapterKey),
                        LibraryCloudPaths.v3ManifestPath(v3SharedBookKey, v3ChapterKey)
                    ).distinct()
                    val backend = LibraryCloudBackend(container)
                    suspend fun currentState(path: String): String {
                        return runCatching {
                            val bytes = backend.downloadOrNull(path)
                                ?: return@runCatching "$path = missing"
                            val json = LibraryCloudCrypto.decodeString(bytes, container.password)
                            val payload = GSON.fromJsonObject<LibraryChapterPayloadV3>(json).getOrThrow()
                            "$path = exists source=${payload.sourceName.ifBlank { payload.sourceUrl }} hash=${payload.contentHash}"
                        }.getOrElse {
                            "$path = error ${it.localizedMessage}"
                        }
                    }
                    suspend fun manifestState(path: String): String {
                        return runCatching {
                            val bytes = backend.downloadOrNull(path)
                                ?: return@runCatching "$path = missing"
                            val json = LibraryCloudCrypto.decodeString(bytes, container.password)
                            val manifest = GSON.fromJsonObject<LibraryChapterManifestV3>(json).getOrThrow()
                            "$path = exists variants=${manifest.variants.size}"
                        }.getOrElse {
                            "$path = error ${it.localizedMessage}"
                        }
                    }
                    runCatching {
                        val currentLines = currentPaths.map { currentState(it) }
                        val manifestLines = manifestPaths.map { manifestState(it) }
                        buildString {
                            appendLine("v3CurrentState:")
                            currentLines.forEach { appendLine(it) }
                            appendLine("v3ManifestState:")
                            manifestLines.forEach { appendLine(it) }
                        }.trimEnd()
                    }.getOrElse {
                        "v3State=error ${it.localizedMessage}"
                    }
                }
            } else {
                "v3State=not_checked"
            }
            val message = buildString {
                appendLine("book.name=${book.name}")
                appendLine("book.author=${book.getRealAuthor()}")
                appendLine("book.bookUrl=${book.bookUrl}")
                appendLine("book.origin=${book.origin}")
                appendLine("book.originName=${book.originName}")
                appendLine()
                appendLine("exactBookKey=${LibraryCloudKeys.bookKey(book)}")
                appendLine("sharedBookKey=${LibraryCloudKeys.sharedBookKey(book)}")
                appendLine("allBookKeys=${LibraryCloudKeys.bookKeys(book).joinToString()}")
                appendLine("normalizedBookName=${LibraryCloudKeys.normalizeBookName(book.name)}")
                appendLine()
                appendLine("container=${LibraryContainerManager.displayLabel(container)}")
                appendLine("containerId=${container?.id.orEmpty()}")
                appendLine("containerPrefix=${container?.container?.prefix.orEmpty()}")
                appendLine()
                if (chapter == null) {
                    appendLine("chapter=null")
                } else {
                    appendLine("chapter.index=${chapter.index}")
                    appendLine("chapter.title=${chapter.title}")
                    appendLine("chapter.url=${chapter.url}")
                    appendLine("chapter.identity=${chapter.contentCacheIdentity()}")
                    appendLine("canonicalTitle=${LibraryCloudKeys.canonicalTextForKey(chapter.title)}")
                    appendLine("titleCodePoints=${LibraryCloudKeys.debugCodePoints(chapter.title)}")
                    appendLine("chapterKey=${LibraryCloudKeys.chapterKey(chapter)}")
                    appendLine("titleKey=${LibraryCloudKeys.titleKey(chapter)}")
                    appendLine("relaxedTitle=${LibraryCloudKeys.relaxedTitle(chapter.title)}")
                    appendLine("relaxedTitleKey=${LibraryCloudKeys.relaxedTitleKey(chapter)}")
                    appendLine("ordinalTitle=${LibraryCloudKeys.chapterOrdinal(chapter.title).orEmpty()}")
                    appendLine("ordinalTitleKey=${LibraryCloudKeys.ordinalTitleKey(chapter).orEmpty()}")
                    appendLine("matchKeys=${LibraryCloudKeys.matchKeys(chapter).joinToString { "${it.kind}:${it.key}" }}")
                    appendLine("sourceKey=${LibraryCloudKeys.sourceKey(book.origin)}")
                    appendLine()
                    val v3SharedBookKey = LibraryCloudKeys.sharedBookKey(book)
                    val v3ExactBookKey = LibraryCloudKeys.bookKey(book)
                    val v3ChapterKey = LibraryCloudKeys.libraryChapterKey(chapter)
                    val sourceKey = LibraryCloudKeys.sourceKey(book.origin)
                    appendLine("v3SharedBookKey=$v3SharedBookKey")
                    appendLine("v3ExactBookKey=$v3ExactBookKey")
                    appendLine("v3ChapterKey=$v3ChapterKey")
                    appendLine("v3SharedCurrentPath=${LibraryCloudPaths.v3CurrentPath(v3SharedBookKey, v3ChapterKey)}")
                    appendLine("v3ExactCurrentPath=${LibraryCloudPaths.v3CurrentPath(v3ExactBookKey, v3ChapterKey)}")
                    appendLine("v3LegacyManifestPath=${LibraryCloudPaths.v3ManifestPath(v3ExactBookKey, v3ChapterKey)}")
                    appendLine("v3LegacyPayloadPath=${LibraryCloudPaths.v3PayloadPath(v3ExactBookKey, v3ChapterKey, sourceKey)}")
                    appendLine(v3Debug)
                    appendLine("v3RequestEstimate.uploadNew=1B+1A")
                    appendLine("v3RequestEstimate.uploadDuplicate=1B")
                    appendLine("v3RequestEstimate.readHit=1B")
                    appendLine("v3RequestEstimate.readLegacyFallback<=4B")
                    appendLine("v3RequestEstimate.listVersions<=4B")
                    appendLine()
                    appendLine("listPrefixes:")
                    LibraryCloudKeys.bookKeys(book).forEach { bookKey ->
                        LibraryCloudKeys.matchKeys(chapter).forEach { matchKey ->
                            appendLine(LibraryCloudPaths.variantsPrefix(bookKey, matchKey))
                        }
                    }
                    appendLine()
                    appendLine("currentPaths:")
                    LibraryCloudKeys.bookKeys(book).forEach { bookKey ->
                        LibraryCloudKeys.matchKeys(chapter).forEach { matchKey ->
                            appendLine(LibraryCloudPaths.currentChapterPath(bookKey, matchKey))
                        }
                    }
                }
            }
            // 简化说明：D2 批收敛为 Compose 只读文本弹框（原 ScrollView+TextView customView）；已知上限：readOnly 文本框非滚动视图，超长调试文本显示受限（完整内容可经「复制」按钮获取）；升级路径：专用只读滚动弹框组件
            showComposeTextInputDialog(
                title = "书库调试",
                initialValue = message,
                readOnly = true,
                minLines = 8,
                maxLines = 30,
                negativeText = "取消",
                neutralText = "复制",
                onNeutral = {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("书库调试", message))
                    toastOnUi("已复制")
                },
                onPositive = { }
            )
        }
    }

    private fun refreshLibraryCloudSession(refresh: Boolean, silent: Boolean) {
        val book = ReadBook.book
        if (book == null || !isLibraryCloudEnabled()) {
            libraryCloudSession = null
            libraryCloudState = LibraryCloudState.DISABLED
            binding.readMenu.updateCloudLibraryState(libraryCloudState)
            return
        }
        lifecycleScope.launch {
            val session = withContext(IO) {
                if (refresh) {
                    LibraryCloudSync.refreshSession(book)
                } else {
                    currentLibraryCloudSession() ?: LibraryCloudSync.openSession(book)
                }
            }
            if (ReadBook.book?.bookUrl != book.bookUrl) return@launch
            libraryCloudSession = session
            libraryCloudState = session.state
            binding.readMenu.updateCloudLibraryState(session.state)
            if (!silent && session.state != LibraryCloudState.READY) {
                toastOnUi(libraryCloudStateMessage(session))
            }
        }
    }

    private fun currentLibraryCloudSession(): LibraryCloudSession? {
        val currentContainerId = LibraryContainerManager.readContainer()?.id
        return libraryCloudSession?.takeIf { it.config?.id == currentContainerId }
    }

    private fun downloadLibraryCloudChapter(
        book: Book,
        session: LibraryCloudSession,
        localChapter: BookChapter,
        item: LibraryCloudChapterVersion
    ) {
        lifecycleScope.launch {
            ReadBook.upMsg("读取云端章节")
            val result = withContext(IO) {
                runCatching {
                    val content = session.downloadChapter(item, localChapter)
                        ?: throw NoStackTraceException("云端章节内容不存在")
                    BookHelp.saveText(book, localChapter, content)
                    localChapter
                }
            }
            ReadBook.upMsg(null)
            result.onSuccess { chapter ->
                if (ReadBook.book?.bookUrl != book.bookUrl) return@onSuccess
                LibraryCloudSync.setCloudReadingActive(book, true)
                libraryCloudState = LibraryCloudState.READY
                binding.readMenu.updateCloudLibraryState(libraryCloudState)
                if (isEpubCoreMode()) {
                    skipToChapter(chapter.index)
                } else {
                    viewModel.openChapter(chapter.index)
                }
            }.onFailure {
                toastOnUi("读取云端章节失败\n${it.localizedMessage}")
            }
        }
    }

    private fun showLibraryCloudChapterDialog(
        book: Book,
        session: LibraryCloudSession,
        currentChapter: BookChapter,
        items: List<LibraryCloudChapterVersion>
    ) {
        val groups = items.groupBy { libraryCloudSourceGroupKey(it) }.map { (_, sourceItems) ->
            LibraryCloudChapterGroup(
                label = libraryCloudSourceLabel(sourceItems.first()),
                rows = sourceItems.map { version ->
                    LibraryCloudChapterRow(
                        item = version,
                        title = libraryCloudChapterTitle(version),
                        time = libraryCloudChapterTime(version)
                    )
                }
            )
        }
        var dialogRef: LibraryCloudChapterDialog? = null
        val dialog = LibraryCloudChapterDialog(
            currentChapterTitle = currentChapter.title,
            groups = groups,
            onRead = { version ->
                downloadLibraryCloudChapter(book, session, currentChapter, version)
            },
            onDelete = { version ->
                confirmDeleteLibraryCloudChapter(book, session, currentChapter, version) {
                    dialogRef?.dismissAllowingStateLoss()
                }
            }
        )
        dialogRef = dialog
        showDialogFragment(dialog)
    }

    private fun confirmDeleteLibraryCloudChapter(
        book: Book,
        session: LibraryCloudSession,
        currentChapter: BookChapter,
        item: LibraryCloudChapterVersion,
        dismissParent: () -> Unit
    ) {
        showComposeTextInputDialog(
            title = "删除云端章节",
            message = "将删除云端章节：${item.payload.title.ifBlank { currentChapter.title }}\n请输入“删除”确认。",
            hint = "请输入 删除",
            positiveText = "删除",
            validateInput = { it.trim() == "删除" },
            onPositive = {
                dismissParent()
                deleteLibraryCloudChapter(book, session, currentChapter, item)
            }
        )
    }

    private fun deleteLibraryCloudChapter(
        book: Book,
        session: LibraryCloudSession,
        currentChapter: BookChapter,
        item: LibraryCloudChapterVersion
    ) {
        lifecycleScope.launch {
            ReadBook.upMsg("删除云端章节")
            val result = withContext(IO) {
                runCatching {
                    if (!session.deleteChapter(item)) {
                        throw NoStackTraceException("云端章节不存在或删除失败")
                    }
                    LibraryCloudSync.refreshSession(book)
                }
            }
            ReadBook.upMsg(null)
            val refreshedSession = result.getOrNull()
            if (refreshedSession != null) {
                if (ReadBook.book?.bookUrl != book.bookUrl) return@launch
                libraryCloudSession = refreshedSession
                libraryCloudState = refreshedSession.state
                binding.readMenu.updateCloudLibraryState(refreshedSession.state)
                toastOnUi("已删除云端章节")
                showLibraryCloudChapters(refresh = false)
            } else {
                toastOnUi("删除云端章节失败\n${result.exceptionOrNull()?.localizedMessage.orEmpty()}")
            }
        }
    }

    private fun libraryCloudSourceGroupKey(item: LibraryCloudChapterVersion): String {
        val payload = item.payload
        return listOf(payload.sourceUrl, payload.sourceBookUrl, payload.sourceName).joinToString("\u001F")
    }

    private fun libraryCloudSourceLabel(item: LibraryCloudChapterVersion): String {
        return item.payload.sourceName
            .ifBlank { item.payload.sourceUrl }
            .ifBlank { "旧缓存/未知来源" }
    }

    private fun libraryCloudChapterTitle(item: LibraryCloudChapterVersion): String {
        val payload = item.payload
        val title = payload.title.ifBlank { payload.normalizedTitle.ifBlank { payload.chapterKey } }
        val prefix = if (payload.chapterIndex >= 0) "${payload.chapterIndex + 1}. " else ""
        return "$prefix$title"
    }

    private fun libraryCloudChapterTime(item: LibraryCloudChapterVersion): String? {
        return item.payload.updatedAt.takeIf { it > 0L }?.let {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
        }
    }

    private fun libraryCloudStateMessage(session: LibraryCloudSession): String {
        return when (session.state) {
            LibraryCloudState.DISABLED -> "未配置书库容器"
            LibraryCloudState.READY -> "云端书库可用"
            LibraryCloudState.ERROR -> session.errorMessage?.let { "云端书库读取失败\n$it" }
                ?: "云端书库读取失败"
        }
    }

    /**
     * 更新状态栏,导航栏
     */
    override fun upSystemUiVisibility() {
        if (binding.readAloudPlayerPanel.isFullPanelActive()) {
            applyReadAloudPlayerSystemBars()
        } else {
            WindowCompat.setDecorFitsSystemWindows(window, true)
            upSystemUiVisibility(isInMultiWindow, !menuLayoutIsVisible, bottomDialog > 0)
            upNavigationBarColor()
        }
    }

    @Suppress("DEPRECATION")
    private fun applyReadAloudPlayerSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding.navigationBar.visibility = View.GONE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowCompat.getInsetsController(window, binding.root)?.run {
                if (ReadBookConfig.hideNavigationBar) {
                    hide(WindowInsetsCompat.Type.navigationBars())
                } else {
                    show(WindowInsetsCompat.Type.navigationBars())
                }
                if (ReadBookConfig.hideStatusBar) {
                    hide(WindowInsetsCompat.Type.statusBars())
                } else {
                    show(WindowInsetsCompat.Type.statusBars())
                }
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        var flag = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        if (ReadBookConfig.hideNavigationBar) {
            flag = flag or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }
        if (ReadBookConfig.hideStatusBar) {
            flag = flag or View.SYSTEM_UI_FLAG_FULLSCREEN
        }
        window.decorView.systemUiVisibility = flag
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        setLightStatusBar(false)
    }

    override fun onNightThemeChanged() = binding.run {
        ThemeConfig.applyTheme(this@ReadBookActivity)
        readMenu.reset()
        if (epubCoreActive) {
            if (epubReadView.width > 0 && epubReadView.height > 0) {
                ReadBookConfig.upBg(epubReadView.width, epubReadView.height)
            }
            epubReadView.clearSelection()
            ReadBook.book?.takeIf { it.isEpub }?.let { book ->
                cancelEpubCoreForegroundHard(book)
                cancelEpubCorePrefetchHard(book)
            }
            refreshEpubCoreAfterConfigurationChange()
        } else {
            readView.refreshVisualStyle()
        }
        upSystemUiVisibility()
    }

    // 退出全文搜索
    override fun exitSearchMenu() {
        if (isShowingSearchResult) {
            isShowingSearchResult = false
            binding.searchMenu.invalidate()
            binding.searchMenu.invisible()
            ReadBook.clearSearchResult()
            binding.readView.cancelSelect(true)
        }
    }

    /* 恢复到 全文搜索/进度条跳转前的位置 */
    private fun restoreLastBookProcess() {
        if (confirmRestoreProcess == true) {
            ReadBook.restoreLastBookProgress()
        } else if (confirmRestoreProcess == null) {
            showComposeConfirmDialog(
                title = getString(R.string.draw),
                message = getString(R.string.restore_last_book_process),
                positiveText = getString(R.string.yes),
                negativeText = getString(R.string.no),
                dangerPositive = true,
                onPositive = {
                    confirmRestoreProcess = true
                    ReadBook.restoreLastBookProgress() //恢复启动全文搜索前的进度
                },
                onNegative = {
                    ReadBook.clearLastBookProgress()
                    confirmRestoreProcess = false
                },
                onDismissAction = {
                    ReadBook.clearLastBookProgress()
                    confirmRestoreProcess = false
                }
            )
        }
    }

    private fun clearRestoreProcessState() {
        confirmRestoreProcess = null
        ReadBook.clearLastBookProgress()
    }

    override fun showLogin() {
        ReadBook.bookSource?.let {
            startActivity<SourceLoginActivity> {
                putExtra("bookType", BookType.text)
            }
        }
    }

    override fun payAction() {
        val book = ReadBook.book ?: return
        if (book.isLocal) return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
        if (chapter == null) {
            toastOnUi("no chapter")
            return
        }
        alert(R.string.chapter_pay) {
            setMessage(chapter.title)
            yesButton {
                Coroutine.async(lifecycleScope) {
                    val source =
                        ReadBook.bookSource ?: throw NoStackTraceException("no book source")
                    val payAction = source.getContentRule().payAction
                    if (payAction.isNullOrBlank()) {
                        throw NoStackTraceException("no pay action")
                    }
                    val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
                    runScriptWithContext {
                        source.evalJS(payAction) {
                            put("java", java)
                            put("book", book)
                            put("chapter", chapter)
                            put("title", chapter.title)
                            put("baseUrl", chapter.url)
                            put("result", null)
                            put("src", null)
                        }.toString()
                    }
                }.onSuccess(IO) {
                    if (it.isAbsUrl()) {
                        startActivity<WebViewActivity> {
                            val bookSource = ReadBook.bookSource
                            putExtra("title", getString(R.string.chapter_pay))
                            putExtra("url", it)
                            putExtra("sourceOrigin", bookSource?.bookSourceUrl)
                            putExtra("sourceName", bookSource?.bookSourceName)
                            putExtra("sourceType", bookSource?.getSourceType())
                        }
                    } else if (it.isTrue()) {
                        //购买成功后刷新目录
                        ReadBook.book?.let {
                            ReadBook.curTextChapter = null
                            BookHelp.delContent(book, chapter)
                            loadChapterList(book)
                        }
                    }
                }.onError {
                    AppLog.put("执行购买操作出错\n${it.localizedMessage}", it, true)
                }
            }
            noButton()
        }
    }

    /**
     * 点击图片
     */
    private fun evalParagraphRuleClick(click: String?, src: String): Boolean {
        if (!ParagraphRuleProcessor.isParagraphClick(click)) return false
        if (commentBrowserOpening || commentBrowserShowing) return true
        val clickValue = click ?: return false
        commentBrowserOpening = true
        getCommentWebViewSession().prepare(applicationContext)
        Coroutine.async(lifecycleScope, IO) {
            val book = ReadBook.book ?: return@async
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?: throw Exception("no find chapter")
            ParagraphRuleProcessor.evalClick(
                book,
                chapter,
                clickValue,
                src,
                paragraphRuleBrowserCallback(),
                coroutineContext
            )
        }.onError {
            AppLog.put("ParagraphRule pclick error: ${it.localizedMessage}", it, true)
        }.onFinally {
            if (!commentBrowserShowing) {
                commentBrowserOpening = false
            }
        }
        return true
    }
    private fun getCommentWebViewSession(): CommentWebViewSession {
        return commentWebViewSession ?: CommentWebViewSession.shared.also { commentWebViewSession = it }
    }

    private fun ensureCurrentChapterCacheForClick(book: Book, chapter: BookChapter) {
        val current = ReadBook.curTextChapter
            ?.takeIf { it.chapter.index == chapter.index }
            ?.getContent()
            ?.takeIf { it.isNotBlank() }
        if (!BookHelp.hasContent(book, chapter) && current != null) {
            BookHelp.saveText(book, chapter, current)
        }
        BookHelp.ensureLegacyContentAlias(book, chapter, current)
    }

    private fun paragraphRuleBrowserCallback(): ParagraphRuleProcessor.BrowserCallback {
        return object : ParagraphRuleProcessor.BrowserCallback {
            override fun showBrowser(
                url: String,
                html: String?,
                preloadJs: String?,
                config: String?,
                sourceKey: String?
            ): Boolean {
                val browserSourceKey = sourceKey ?: ReadBook.bookSource?.getKey() ?: return false
                commentBrowserShowing = true
                runOnUiThread {
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        commentBrowserShowing = false
                        commentBrowserOpening = false
                        return@runOnUiThread
                    }
                    showDialogFragment(
                        BottomWebViewDialog(
                            browserSourceKey,
                            BookType.text,
                            url,
                            html,
                            preloadJs,
                            config,
                            getCommentWebViewSession(),
                            onDismiss = {
                                commentBrowserShowing = false
                                commentBrowserOpening = false
                            },
                            // W4-5.14（R-MD3-04）：段评气泡只保留文本与站内锚点
                            sanitizeBubbleHtml = true
                        )
                    )
                }
                return true
            }
        }
    }

    override fun oldClickImg(src: String): Boolean {
        val urlMatcher = paramPattern.matcher(src)
        if (urlMatcher.find()) {
            val urlOptionStr = src.substring(urlMatcher.end())
            val urlOptionMap = GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()
            val pclick = urlOptionMap?.get("pclick")
            if (!pclick.isNullOrBlank() && evalParagraphRuleClick(pclick, src)) return true
            val click = urlOptionMap?.get("click")
                ?.takeUnless { ParagraphRuleProcessor.isParagraphClick(it) }
            if (!click.isNullOrBlank()) {
                Coroutine.async(lifecycleScope,IO) {
                    val source = ReadBook.bookSource ?: return@async
                    val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
                    val book = ReadBook.book ?: return@async
                    val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
                    ensureCurrentChapterCacheForClick(book, chapter)
                    runScriptWithContext {
                        evalImageClick(source, java, book, chapter, click, src, coroutineContext)
                    }
                }.onError {
                    AppLog.put("执行图片链接click键值出错\n${it.localizedMessage}", it, true)
                }
                return true
            }
            val jsStr = urlOptionMap?.get("js") ?: return false
            Coroutine.async(lifecycleScope, IO) {
                val source = ReadBook.bookSource ?: return@async
                val book = ReadBook.book ?: return@async
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
                val urlNoOption = src.take(urlMatcher.start())
                AnalyzeRule(book, source).apply {
                    setCoroutineContext(coroutineContext)
                    setBaseUrl(chapter.url)
                    setChapter(chapter)
                    evalJS(jsStr, urlNoOption)
                }
            }.onError {
                AppLog.put("执行图片链接js键值出错\n${it.localizedMessage}", it, true)
            }
            return true
        }
        return false
    }

    override fun clickImg(click: String, src: String) {
        if (evalParagraphRuleClick(click, src)) return
        Coroutine.async(lifecycleScope,IO) {
            val source = ReadBook.bookSource ?: return@async
            val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
            val book = ReadBook.book ?: return@async
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
            ensureCurrentChapterCacheForClick(book, chapter)
            runScriptWithContext {
                evalImageClick(source, java, book, chapter, click, src, coroutineContext)
            }
        }.onError {
            AppLog.put("执行图片链接click键值出错\n${it.localizedMessage}", it, true)
        }
    }

    /**
     * 图片点击脚本执行：普通 JS 结果原样返回；返回 [MAIN_JS_IMAGE_CLICK_DEFERRED] 时
     * 交给单文件 JS 源顶层 `onImageClick(click, result, book, chapter, uiJava)` 处理。
     * 老书源（无 mainJs）行为与改造前完全一致（哨兵值不会被返回）。
     */
    private fun evalImageClick(
        source: BookSource,
        java: SourceLoginJsExtensions,
        book: Book,
        chapter: BookChapter,
        click: String,
        src: String,
        coroutineContext: CoroutineContext,
    ): Any? {
        val result = source.evalJS(click) {
            put("java", java)
            put("book", book)
            put("chapter", chapter)
            put("result", src)
        }
        if (source.shouldDeferImageClick(result)) {
            val handled = JsSourceEngine(source, coroutineContext).callFunctionIfExists(
                "onImageClick",
                listOf(
                    "click" to click,
                    "result" to src,
                    "book" to book,
                    "chapter" to chapter,
                    "uiJava" to java,
                ),
            ).toString().trim() == "true"
            if (!handled) {
                throw NoStackTraceException("单文件JS源未处理延迟图片点击")
            }
        }
        return result
    }


    /**
     * 朗读按钮
     */
    override fun onClickReadAloud() {
        autoPageStop()
        // P1/B1-③：首次朗读起点偏好 = 页首/段首（startPos=0 → 命中既有"段首对齐"分支，行为可控）
        if (!BaseReadAloudService.isRun && AppConfig.readAloudStartAtPageTop) {
            ReadAloud.upReadAloudClass()
            ReadBook.readAloud()
            return
        }
        when {
            !BaseReadAloudService.isRun -> {
                ReadAloud.upReadAloudClass()
                val scrollPageAnim = ReadBook.pageAnim() == 3
                if (scrollPageAnim) {
                    val pos = binding.readView.getReadAloudPos()
                    if (pos != null) {
                        val (index, line) = pos
                        if (ReadBook.durChapterIndex != index) {
                            ReadBook.openChapter(index, line.chapterPosition, false) {
                                ReadBook.readAloud(startPos = line.pagePosition)
                            }
                        } else {
                            ReadBook.durChapterPos = line.chapterPosition
                            ReadBook.readAloud(startPos = line.pagePosition)
                        }
                    } else {
                        ReadBook.readAloud()
                    }
                } else {
                    ReadBook.readAloud()
                }
            }

            BaseReadAloudService.pause -> {
                val scrollPageAnim = ReadBook.pageAnim() == 3
                if (scrollPageAnim && pageChanged) {
                    pageChanged = false
                    val pos = binding.readView.getReadAloudPos()
                    if (pos != null) {
                        val (index, line) = pos
                        if (ReadBook.durChapterIndex != index) {
                            ReadBook.openChapter(index, line.chapterPosition, false) {
                                ReadBook.readAloud(startPos = line.pagePosition)
                            }
                        } else {
                            ReadBook.durChapterPos = line.chapterPosition
                            ReadBook.readAloud(startPos = line.pagePosition)
                        }
                    } else {
                        ReadBook.readAloud()
                    }
                } else {
                    ReadAloud.resume(this)
                }
            }

            else -> ReadAloud.pause(this)
        }
    }

    override fun showHelp() {
        showHelp("readMenuHelp")
    }

    /**
     * 长按图片
     */
    @SuppressLint("RtlHardcoded")
    override fun onImageLongPress(
        x: Float,
        y: Float,
        src: String,
        paragraphNum: Int,
        imageIndexInParagraph: Int
    ) {
        val aiImageId = AiImageGalleryManager.imageIdFromUri(src)
        val items = mutableListOf(
            SelectItem(getString(R.string.show), "show"),
            SelectItem(getString(R.string.refresh), "refresh"),
            SelectItem(getString(R.string.action_save), "save"),
            SelectItem(getString(R.string.menu), "menu"),
            SelectItem(getString(R.string.select_folder), "selectFolder")
        )
        if (aiImageId != null) {
            items += SelectItem(getString(R.string.ai_image_delete_insert), "deleteAiImage")
        }
        popupAction.setItems(
            items
        )
        popupAction.onActionClick = {
            when (it) {
                "show" -> showDialogFragment(PhotoDialog(src, isBook = true))
                "refresh" -> viewModel.refreshImage(src)
                "save" -> {
                    val path = ACache.get().getAsString(AppConst.imagePathKey)
                    if (path.isNullOrEmpty()) {
                        selectImageDir.launch {
                            value = src
                        }
                    } else {
                        viewModel.saveImage(src, path.toUri())
                    }
                }

                "menu" -> showActionMenu()
                "selectFolder" -> selectImageDir.launch()
                "deleteAiImage" -> confirmDeleteAiInsertedImage(src, paragraphNum, imageIndexInParagraph)
            }
            popupAction.dismiss()
        }
        val navigationBarHeight =
            if (!ReadBookConfig.hideNavigationBar && navigationBarGravity == Gravity.BOTTOM)
                binding.navigationBar.height else 0
        popupAction.showAtLocation(
            binding.readView, Gravity.BOTTOM or Gravity.LEFT, x.toInt(),
            binding.root.height + navigationBarHeight - y.toInt()
        )
    }

    private fun confirmDeleteAiInsertedImage(
        src: String,
        paragraphNum: Int,
        imageIndexInParagraph: Int
    ) {
        alert(titleResource = R.string.delete, messageResource = R.string.ai_image_delete_insert_confirm) {
            okButton {
                deleteAiInsertedImage(src, paragraphNum, imageIndexInParagraph)
            }
            cancelButton()
        }
    }

    private fun deleteAiInsertedImage(
        src: String,
        paragraphNum: Int,
        imageIndexInParagraph: Int
    ) {
        lifecycleScope.launch {
            val deleted = withContext(IO) {
                removeAiInsertedImageFromCurrentChapter(src, paragraphNum, imageIndexInParagraph)
            }
            if (deleted) {
                ReadBook.clearTextChapter()
                postEvent(EventBus.UP_CONFIG, arrayListOf(5))
                toastOnUi(R.string.ai_image_insert_deleted)
            } else {
                toastOnUi(R.string.ai_image_insert_not_found)
            }
        }
    }

    private fun removeAiInsertedImageFromCurrentChapter(
        src: String,
        paragraphNum: Int,
        imageIndexInParagraph: Int
    ): Boolean {
        val imageId = AiImageGalleryManager.imageIdFromUri(src) ?: return false
        val book = ReadBook.book ?: return false
        val chapter = ReadBook.curTextChapter?.chapter ?: return false
        val rawContent = BookHelp.getContent(book, chapter).orEmpty()
        if (rawContent.isBlank()) return false
        val contentProcessor = ContentProcessor.get(book)
        val lines = contentProcessor.getContent(book, chapter, rawContent, includeTitle = false)
            .textList
            .toMutableList()
        val targetIndex = currentChapterContentIndex(paragraphNum).takeIf { it in lines.indices }
            ?: return false
        val newLine = removeAiImageTag(lines[targetIndex], imageId, imageIndexInParagraph)
            ?: return false
        lines[targetIndex] = newLine
        BookHelp.saveText(book, chapter, lines.joinToString("\n"))
        return true
    }

    private fun currentChapterContentIndex(paragraphNum: Int): Int {
        val textChapter = ReadBook.curTextChapter ?: return -1
        val paragraphs = textChapter.getParagraphs(pageSplit = false)
        val targetParagraph = paragraphs.firstOrNull { it.realNum == paragraphNum }
            ?: return -1
        return targetParagraph.sourceIndex
    }

    private fun removeAiImageTag(
        line: String,
        imageId: String,
        imageIndexInParagraph: Int
    ): String? {
        val matcher = AppPattern.imgPattern.matcher(line)
        val result = StringBuffer()
        var sameImageIndex = 0
        var removed = false
        while (matcher.find()) {
            val matchedSrc = matcher.group(1)
            if (
                AiImageGalleryManager.imageIdFromUri(matchedSrc) == imageId &&
                sameImageIndex++ == imageIndexInParagraph
            ) {
                matcher.appendReplacement(result, "")
                removed = true
            } else {
                matcher.appendReplacement(result, Matcher.quoteReplacement(matcher.group(0).orEmpty()))
            }
        }
        if (!removed) return null
        matcher.appendTail(result)
        return result.toString()
    }

    /**
     * colorSelectDialog
     */
    override fun onColorSelected(dialogId: Int, color: Int) {
        // B2.5：划线样式面板的通道取色（dialogId 用 HighlightActionMenu.HL_*，区间 8101..8107）
        if (dialogId in HighlightActionMenu.HL_FILL..HighlightActionMenu.HL_SHADOW) {
            onHighlightStyleChanged(
                HighlightStyleDialog.applyChannelColor(currentHighlightStyle(), dialogId, color)
            )
            highlightStyleDialog?.refresh()
            return
        }
        onReadConfigColorSelected(dialogId, color)
    }

    private fun onReadConfigColorSelected(dialogId: Int, color: Int) = ReadBookConfig.durConfig.run {
        when (dialogId) {
            TEXT_COLOR -> {
                setCurTextColor(color)
                postEvent(EventBus.UP_CONFIG, arrayListOf(2, 6, 9, 11))
                if (AppConfig.readBarStyleFollowPage) {
                    postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
                }
            }

            TEXT_ACCENT_COLOR -> {
                setCurTextAccentColor(color)
                postEvent(EventBus.UP_CONFIG, arrayListOf(2, 6, 9, 11))
                if (AppConfig.readBarStyleFollowPage) {
                    postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
                }
            }

            BG_COLOR -> {
                setCurBg(0, "#${color.hexString}")
                postEvent(EventBus.UP_CONFIG, arrayListOf(1))
                if (AppConfig.readBarStyleFollowPage) {
                    postEvent(EventBus.UPDATE_READ_ACTION_BAR, true)
                }
            }

            TIP_COLOR -> {
                ReadTipConfig.tipColor = color
                postEvent(EventBus.TIP_COLOR, "")
                postEvent(EventBus.UP_CONFIG, arrayListOf(2))
            }

            TIP_DIVIDER_COLOR -> {
                ReadTipConfig.tipDividerColor = color
                postEvent(EventBus.TIP_COLOR, "")
                postEvent(EventBus.UP_CONFIG, arrayListOf(2))
            }
        }
    }

    /**
     * colorSelectDialog
     */
    override fun onDialogDismissed(dialogId: Int) = Unit

    override fun onTocRegexDialogResult(tocRegex: String) {
        ReadBook.book?.let {
            it.tocUrl = tocRegex
            loadChapterList(it)
        }
    }

    private fun sureSyncProgress(progress: BookProgress) {
        alert(R.string.get_book_progress) {
            setMessage(R.string.current_progress_exceeds_cloud)
            okButton {
                ReadBook.setProgress(progress)
            }
            noButton()
        }
    }

    /* 进度条跳转到指定章节 */
    override fun skipToChapter(index: Int) {
        ReadBook.saveCurrentBookProgress() //退出章节跳转恢复此时进度
        if (isEpubCoreMode()) {
            openEpubCoreChapter(index, resetPageOffset = true)
            return
        }
        viewModel.openChapter(index)
    }

    /* 全文搜索跳转 */
    override fun navigateToSearch(searchResult: SearchResult, index: Int) {
        if (isEpubCoreMode()) {
            skipToChapter(searchResult.chapterIndex)
            return
        }
        viewModel.searchResultIndex = index
        skipToSearch(searchResult)
    }

    override fun onMenuShow() {
        binding.readAloudPlayerPanel.setReadMenuVisible(true)
        binding.readMenu.post { syncReadMenuAvoidBounds() }
        binding.readMenu.doOnLayout { syncReadMenuAvoidBounds() }
        if (epubCoreActive) return
        binding.readView.autoPager.pause()
    }

    override fun onMenuHide() {
        binding.readAloudPlayerPanel.setReadMenuAvoidBounds(null)
        if (epubCoreActive) return
        binding.readView.autoPager.resume()
    }

    private fun syncReadMenuAvoidBounds() {
        val bounds = binding.readMenu.bottomMenuBoundsIn(binding.readAloudPlayerPanel)
        binding.readAloudPlayerPanel.setReadMenuAvoidBounds(bounds)
    }

    override fun epubCorePageCount(): Int {
        return if (epubCoreActive) binding.epubReadView.currentChapterPageCount() else 0
    }

    override fun epubCorePageIndex(): Int {
        return if (epubCoreActive) binding.epubReadView.currentChapterPageIndex() else 0
    }

    override fun isEpubCoreBook(): Boolean {
        return isEpubCoreMode()
    }

    override fun epubCoreChapterTitle(): String? {
        val book = ReadBook.book?.takeIf { it.isEpub } ?: return null
        val chapterIndex = epubCoreForegroundTarget?.chapterIndex
            ?: epubCoreLoadingChapterIndex
            ?: binding.epubReadView.currentPage()?.chapterIndex
            ?: ReadBook.durChapterIndex
        return appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)?.title
            ?: book.durChapterTitle?.takeIf { it.isNotBlank() }
    }

    override fun epubCoreChapterUrl(): String? {
        val book = ReadBook.book?.takeIf { it.isEpub } ?: return null
        val chapterIndex = epubCoreForegroundTarget?.chapterIndex
            ?: epubCoreLoadingChapterIndex
            ?: binding.epubReadView.currentPage()?.chapterIndex
            ?: ReadBook.durChapterIndex
        return appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)?.url
    }

    override fun skipToEpubCorePage(index: Int): Boolean {
        if (!epubCoreActive) return false
        if (epubCoreLoading || epubCorePageCount <= 0) return true
        val pageCount = binding.epubReadView.currentChapterPageCount().coerceAtLeast(1)
        val pageIndex = index.coerceIn(0, pageCount - 1)
        val changed = binding.epubReadView.setChapterPageIndex(ReadBook.durChapterIndex, pageIndex)
        if (!changed) {
            ReadBook.durChapterPos = pageIndex
            ReadBook.saveRead(true)
            upSeekBarProgress()
        }
        return true
    }

    override fun onLayoutPageCompleted(index: Int, page: TextPage) {
        upSeekBarThrottle.invoke()
        if (!epubCoreActive) {
            binding.readView.onLayoutPageCompleted(index, page)
        }
    }

    /* 全文搜索跳转 */
    private fun skipToSearch(searchResult: SearchResult) {
        if (searchResult.chapterIndex != ReadBook.durChapterIndex) {
            viewModel.openChapter(searchResult.chapterIndex) {
                jumpToPosition(searchResult)
            }
        } else {
            jumpToPosition(searchResult)
        }
    }

    private fun jumpToPosition(searchResult: SearchResult) {
        val curTextChapter = ReadBook.curTextChapter ?: return
        binding.searchMenu.updateSearchInfo()
        val searchResultPositions =
            viewModel.searchResultPositions(curTextChapter, searchResult)
        val (pageIndex, lineIndex, charIndex, addLine, charIndex2) = searchResultPositions
        ReadBook.skipToPage(pageIndex) {
            isSelectingSearchResult = true
            binding.readView.curPage.selectStartMoveIndex(0, lineIndex, charIndex)
            when (addLine) {
                0 -> binding.readView.curPage.selectEndMoveIndex(
                    0,
                    lineIndex,
                    charIndex + searchResultPositions[5] - 1
                )

                1 -> binding.readView.curPage.selectEndMoveIndex(
                    0, lineIndex + 1, charIndex2
                )
                //consider change page, jump to scroll position
                -1 -> binding.readView.curPage.selectEndMoveIndex(1, 0, charIndex2)
            }
            binding.readView.isTextSelected = true
            isSelectingSearchResult = false
        }
    }

    /** 批量预合成发起（P2-7）：门控三条件预检在 Dialog 内执行 */
    private fun showTtsPrebuildDialog() {
        showDialogFragment(TtsPrebuildDialog.newInstance())
    }

    override fun addBookmark() {
        val book = ReadBook.book
        val page = ReadBook.curTextChapter?.getPage(ReadBook.durPageIndex)
        if (book != null && page != null) {
            val bookmark = book.createBookMark().apply {
                chapterIndex = ReadBook.durChapterIndex
                chapterPos = ReadBook.durChapterPos
                // W3-4.2：同时记录源坐标；排版上下文缺失时保持 -1（消费侧回退 chapterPos）
                sourcePos = ReadBook.toSourcePositionOrNull(ReadBook.durChapterIndex, ReadBook.durChapterPos)
                    ?: -1
                chapterName = page.title
                bookText = page.text.trim()
            }
            AppLog.putDebug(
                "bookmark-save: chapterIndex=${bookmark.chapterIndex} " +
                    "rendered=${bookmark.chapterPos} source=${bookmark.sourcePos}"
            )
            showDialogFragment(BookmarkDialog(bookmark))
        }
    }

    override fun changeReplaceRuleState() {
        ReadBook.book?.let {
            it.setUseReplaceRule(!it.getUseReplaceRule())
            ReadBook.saveRead(fullUpdate = true)
            menu?.findItem(R.id.menu_enable_replace)?.isChecked = it.getUseReplaceRule()
            viewModel.replaceRuleChanged()
        }
    }

    override fun refreshContent() {
        if (ReadBook.bookSource == null) {
            upContent()
        } else {
            ReadBook.book?.let {
                ReadBook.curTextChapter = null
                binding.readView.upContent()
                viewModel.refreshContentDur(it)
            }
        }
    }

    override fun changeSource() {
        binding.readMenu.runMenuOut()
        ReadBook.book?.let {
            showDialogFragment(ChangeBookSourceDialog(it.name, it.author))
        }
    }

    override fun changeSourceSingle() {
        lifecycleScope.launch {
            val book = ReadBook.book ?: return@launch
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: return@launch
            binding.readMenu.runMenuOut()
            showDialogFragment(
                ChangeChapterSourceDialog(book.name, book.author, chapter.index, chapter.title)
            )
        }
    }

    /**
     * R11：回滚上一书源（复用换源同一链路：取旧源目录 → changeTo 迁移进度）。
     * 失败保留快照，可再次尝试；成功后清空（单次有效）。
     */
    override fun rollbackSource() {
        binding.readMenu.runMenuOut()
        val target = SourceSwitchHistory.peek()
        if (target == null) {
            toastOnUi("暂无可回滚的换源记录（换源成功后才会记录）")
            return
        }
        showComposeConfirmDialog(
            title = "回滚上一书源",
            message = "将换回「${target.originName}」，并迁移当前阅读进度。",
            positiveText = "回滚",
            onPositive = {
                lifecycleScope.launch {
                    ReadBook.upMsg(getString(R.string.loading))
                    val result = viewModel.fetchTocForRollback(target)
                    ReadBook.upMsg(null)
                    val toc = result.getOrNull()?.first
                    if (toc == null) {
                        toastOnUi("回滚失败：${result.exceptionOrNull()?.localizedMessage ?: "目录获取失败"}")
                        return@launch
                    }
                    viewModel.changeTo(target, toc, rememberPrevious = false)
                    SourceSwitchHistory.clear()
                }
            }
        )
    }

    override fun showRefreshOptions() {
        val labels = listOf(
            getString(R.string.menu_refresh_dur),
            getString(R.string.menu_refresh_after),
            getString(R.string.menu_refresh_all)
        )
        binding.readMenu.runMenuOut()
        showComposeChoiceListDialog(getString(R.string.refresh), labels) { index ->
            if (ReadBook.bookSource == null) {
                upContent()
                return@showComposeChoiceListDialog
            }
            ReadBook.book?.let { book ->
                when (index) {
                    0 -> {
                        ReadBook.curTextChapter = null
                        binding.readView.upContent()
                        viewModel.refreshContentDur(book)
                    }
                    1 -> {
                        ReadBook.clearTextChapter()
                        binding.readView.upContent()
                        viewModel.refreshContentAfter(book)
                    }
                    2 -> refreshContentAll(book)
                }
            }
        }
    }

    override fun showCacheDialog() {
        showDownloadDialog()
    }

    override fun editContent() {
        openContentEditDialog()
    }

    override fun showPageAnim() {
        showPageAnimConfig {
            binding.readView.upPageAnim()
            ReadBook.relayoutCurrentContent("page-anim")
        }
    }

    override fun editMenu() {
        startActivity<ReadMenuButtonManageActivity>()
    }

    override fun updateToc() {
        ReadBook.book?.let {
            if (it.isEpub) {
                BookHelp.clearCache(it)
                EpubFile.clear()
                // 与菜单入口同口径：核心引擎缓存必须一起失效，避免旧章节/旧 zip 句柄残留
                EpubCoreProvider.clearBookCache(it)
            }
            if (it.isMobi) {
                MobiFile.clear()
            }
            loadChapterList(it)
        }
    }

    override fun reverseContent() {
        ReadBook.book?.let {
            viewModel.reverseContent(it)
        }
    }

    override fun showReSegment() {
        ReadBook.book?.let {
            it.setReSegment(!it.getReSegment())
            ReadBook.saveRead(fullUpdate = true)
            ReadBook.reloadCurrentContent("re-segment")
        }
    }

    /** Q-N4：阅读菜单（替换净化旁）入口 —— 对当前选中文字发起 AI 净化 */
    override fun purifySelection() {
        val text = selectedText
        if (text.isBlank()) {
            toastOnUi(R.string.ai_purify_no_selection)
            return
        }
        purifyText(text)
    }

    override fun showSameTitleRemoved() {
        ReadBook.book?.let {
            val contentProcessor = ContentProcessor.get(it)
            val textChapter = ReadBook.curTextChapter
            if (textChapter != null
                && !textChapter.sameTitleRemoved
                && !BookHelp.getChapterCacheFileNames(it, textChapter.chapter, "nr")
                    .any(contentProcessor.removeSameTitleCache::contains)
            ) {
                toastOnUi("未找到可移除的重复标题")
            }
        }
        viewModel.reverseRemoveSameTitle()
    }

    override fun showImageStyle() {
        val imgStyles = arrayListOf(
            Book.imgStyleDefault,
            Book.imgStyleFull,
            Book.imgStyleText,
            Book.imgStyleSingle
        )
        showComposeChoiceListDialog(getString(R.string.image_style), imgStyles) { index ->
            val imageStyle = imgStyles[index]
            ReadBook.book?.setImageStyle(imageStyle)
            if (imageStyle == Book.imgStyleSingle) {
                ReadBook.book?.setPageAnim(0)
                binding.readView.upPageAnim()
            }
            ReadBook.saveRead(fullUpdate = true)
            ReadBook.reloadCurrentContent("image-style")
        }
    }

    override fun showParagraphRuleManage() {
        ReadBook.book?.let {
            startActivity<ParagraphRuleManageActivity> {
                putExtra("bookUrl", it.bookUrl)
            }
        }
    }

    override fun showEffectiveReplaces() {
        showDialogFragment<EffectiveReplacesDialog>()
    }

    override fun showLog() {
        showDialogFragment<AppLogDialog>()
    }

    override fun showGetProgress() {
        ReadBook.book?.let {
            viewModel.syncBookProgress(it) { progress ->
                sureSyncProgress(progress)
            }
        }
    }

    override fun showCoverProgress() {
        ReadBook.book?.let {
            ReadBook.uploadProgress(true) { toastOnUi(R.string.upload_book_success) }
        }
    }

    override fun showHighlightRuleManage() {
        startActivity<HighlightRuleActivity>()
    }

    override fun showTocRegex() {
        showDialogFragment(TxtTocRuleDialog(ReadBook.book?.tocUrl))
    }

    override fun toggleRubyTag() {
        toggleDelTag(Book.rubyTag, "delete-ruby-tag")
    }

    override fun toggleHTag() {
        toggleDelTag(Book.hTag, "delete-h-tag")
    }

    override fun showEpubCoreScheduleMode() {
        showEpubCoreScheduleModeDialog()
    }

    private fun toggleDelTag(tag: Long, reason: String) {
        ReadBook.book?.let {
            if (it.getDelTag(tag)) {
                it.removeDelTag(tag)
            } else {
                it.addDelTag(tag)
            }
            ReadBook.saveRead(fullUpdate = true)
            ReadBook.reloadCurrentContent(reason)
        }
    }

    private fun startBackupJob() {
        backupJob?.cancel()
        backupJob = lifecycleScope.launch(IO) {
            delay(300000)
            ReadBook.book?.let {
                AppCloudStorage.uploadBookProgress(it)
                ensureActive()
                it.update()
            }
        }
    }

    override fun sureNewProgress(progress: BookProgress) {
        syncDialog?.dismiss()
        syncDialog = alert(R.string.get_book_progress) {
            setMessage(R.string.cloud_progress_exceeds_current)
            okButton {
                ReadBook.setProgress(progress)
            }
            noButton()
        }
    }

    override fun finish() {
        val book = ReadBook.book ?: return super.finish()
        if (ReadBook.inBookshelf) {
            callBackBookEnd()
            return super.finish()
        }
        if (!AppConfig.showAddToShelfAlert) {
            callBackBookEnd()
            viewModel.removeFromBookshelf { super.finish() }
        } else {
            alert(title = getString(R.string.add_to_bookshelf)) {
                setMessage(getString(R.string.check_add_bookshelf, book.name))
                okButton {
                    ReadBook.book?.removeType(BookType.notShelf)
                    ReadBook.book?.save()
                    SourceCallBack.callBackBook(SourceCallBack.ADD_BOOK_SHELF, ReadBook.bookSource, ReadBook.book)
                    ReadBook.inBookshelf = true
                    setResult(RESULT_OK)
                    callBackBookEnd()
                    super.finish()
                }
                noButton {
                    callBackBookEnd()
                    viewModel.removeFromBookshelf { super.finish() }
                }
            }
        }
    }

    private fun callBackBookEnd() {
        SourceCallBack.callBackBook(SourceCallBack.END_READ, ReadBook.bookSource, ReadBook.book, ReadBook.curTextChapter?.chapter)
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            ReadAloudAppCapsuleHost.updateReadBookPanelActive(false)
        }
        clearRestoreProcessState()
        switchTextRich(false)
        switchTemplate(false)
        renderGovernor.dispose()
        // S4 产品指标：离页时输出一次**只读摘要**（仅计数与比率，不含书名/链接/正文等任何业务数据）
        runCatching {
            val m = ReaderMetrics.app.snapshot()
            AppLog.putDebug(
                "阅读指标摘要：打开=${m.bookOpens}, md=${m.mdOpens}, 模板=${m.templateOpens}, " +
                        "降级=${m.templateDegrades}, 富渲染请求=${m.richAttempts}, 富渲染失败=${m.richFailures}, " +
                        "md率=${"%.2f".format(m.mdUsageRate)}, 模板率=${"%.2f".format(m.templateUsageRate)}"
            )
        }
        super.onDestroy()
        epubCoreRequestSeq++
        epubCoreLoadJob?.cancel()
        epubCoreLoadJob = null
        cancelEpubCorePrefetch()
        epubCoreLoading = false
        epubCoreLoadingChapterIndex = null
        epubCorePendingNavigation = null
        epubCoreForegroundTarget = null
        epubCoreCommittedChapterIndex = null
        epubCoreBoundaryTargetEdge = EpubCorePageEdge.Start
        val releasedReadSession = ReadBook.unregister(this)
        if (releasedReadSession) {
            EpubCoreProvider.clear()
        }
        tts?.clearTts()
        textActionMenu.dismiss()
        popupAction.dismiss()
        shareNotePreviewOverlay?.dismiss()
        shareNotePreviewOverlay = null
        binding.readView.onDestroy()
        commentWebViewSession?.destroy()
        commentWebViewSession = null
        commentBrowserOpening = false
        commentBrowserShowing = false
        handler.removeCallbacksAndMessages(null) // 清理Handler消息
        // T0-15：只有「本次会话属于自己 + 非配置变更 + 未入架 + 全局书仍是本页书」才清理，
        // 避免快速切书时旧页销毁按新书删临时记录（双保险：布尔 + bookUrl 相等）
        if (TempBookCleanupPolicy.shouldRemove(
                releasedReadSession = releasedReadSession,
                isChangingConfigurations = isChangingConfigurations,
                inBookshelf = ReadBook.inBookshelf,
                sessionBookUrl = sessionBookUrl,
                currentBookUrl = ReadBook.book?.bookUrl
            )
        ) {
            viewModel.removeFromBookshelfByUrl(sessionBookUrl, null)
        }
    }


    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        commentWebViewSession?.trimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                    level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                ImageProvider.clear()
                LottieImageBitmapCache.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                ImageProvider.trimMemory()
                LottieImageBitmapCache.trimMemory()
            }
        }
    }

    private fun isCurrentReadAloudProgress(progress: ReadAloudProgressState): Boolean {
        val book = ReadBook.book ?: return false
        val chapter = ReadBook.curTextChapter ?: return false
        if (progress.bookUrl.isNotBlank() && progress.bookUrl != book.bookUrl) return false
        if (progress.chapterIndex >= 0 && progress.chapterIndex != chapter.chapter.index) return false
        if (progress.chapterUrl.isNotBlank() &&
            chapter.chapter.url.isNotBlank() &&
            progress.chapterUrl != chapter.chapter.url
        ) {
            return false
        }
        return true
    }

    /**
     * T7（theme-arch-gap）：阅读器豁免 recreate（兑现 BaseActivity 注释承诺的沉浸页豁免），
     * 主题切换不打断阅读/朗读；Compose 面板经 ThemeSync 即时换肤，View 链由 [upThemeInPlace] 原位刷新
     */
    override val recreateOnThemeChange: Boolean
        get() = false

    /** 阅读器主题原位刷新：系统栏沉浸 + 阅读区背景/样式/重绘 + View 菜单配色 */
    private fun upThemeInPlace() = binding.run {
        upSystemUiVisibility()
        ChapterProvider.upStyle()
        readView.upBg()
        readView.upStyle()
        readView.invalidateTextPage()
        readView.submitRenderTask()
        readMenu.refreshMenuColorFilter()
        readMenu.upBookView()
    }

    override fun observeLiveBus() = binding.run {
        // T7（theme-arch-gap）：RECREATE 走基类豁免分支（不 recreate），View 链原位刷新
        observeEvent<String>(EventBus.RECREATE) {
            upThemeInPlace()
        }
        observeEvent<String>(EventBus.TIME_CHANGED) { readView.upTime() }
        observeEvent<Int>(EventBus.BATTERY_CHANGED) { readView.upBattery(it) }
        observeEvent<Boolean>(EventBus.MEDIA_BUTTON) {
            if (it) {
                onClickReadAloud()
            } else {
                ReadBook.readAloud(!BaseReadAloudService.pause)
            }
        }
        observeEvent<ArrayList<Int>>(EventBus.UP_CONFIG) {
            handleReadConfigUpdate(it)
        }
        observeEvent<Boolean>(EventBus.LIBRARY_CONTAINER_CHANGED) {
            val bookUrl = ReadBook.book?.bookUrl.orEmpty()
            if (BookCloudEntryModeStore.get(bookUrl) == BookCloudEntryMode.LIBRARY_CHAPTER) {
                libraryCloudSession = null
                refreshLibraryCloudSession(refresh = true, silent = true)
            } else {
                libraryCloudSession = null
                libraryCloudState = LibraryCloudState.DISABLED
                readMenu.updateCloudLibraryState(libraryCloudState)
            }
        }
        observeEvent<Bundle>(EventBus.READ_ALOUD_CONFIG_CHANGED) {
            readAloudPlayerPanel.onReadAloudConfigChanged(
                it.getString(EventBus.READ_ALOUD_CONFIG_SCOPE)
            )
        }
        observeEvent<Int>(EventBus.ALOUD_STATE) {
            val shouldOpenPendingPanel = pendingReadAloudPlayerOpen && it == Status.PLAY
            readAloudPlayerPanel.onAloudState(it, autoExpand = !shouldOpenPendingPanel)
            if (shouldOpenPendingPanel) {
                pendingReadAloudPlayerOpen = false
                readAloudPlayerPanel.openFromBottom(force = true)
            } else if (it == Status.STOP) {
                pendingReadAloudPlayerOpen = false
            }
            if (it == Status.STOP || it == Status.PAUSE) {
                ReadBook.curTextChapter?.let { textChapter ->
                    val page = textChapter.getPageByReadPos(ReadBook.durChapterPos)
                    if (page != null) {
                        page.removePageAloudSpan()
                        readView.upContent(resetPageOffset = false)
                    }
                }
            }
        }
        observeEvent<Int>(EventBus.READ_ALOUD_DS) {
            readAloudPlayerPanel.onTimerChanged(it)
        }
        observeEvent<ReadAloudPlaybackState>(EventBus.READ_ALOUD_PLAYBACK_STATE) {
            readAloudPlayerPanel.onPlaybackState(it)
        }
        observeEvent<AiReadAloudRoleState>(EventBus.AI_READ_ALOUD_ROLE_STATE) {
            readAloudPlayerPanel.onAiRoleState(it)
            if (pendingReadAloudPlayerOpen &&
                it.stage == AiReadAloudRoleState.STAGE_CURRENT &&
                it.bookUrl == ReadBook.book?.bookUrl
            ) {
                pendingReadAloudPlayerOpen = false
                readAloudPlayerPanel.openFromBottom(force = true)
            }
        }
        observeEvent<ReadAloudProgressState>(EventBus.READ_ALOUD_PROGRESS) { progress ->
            if (!isCurrentReadAloudProgress(progress)) return@observeEvent
            val chapterStart = progress.chapterPosition
            readAloudPlayerPanel.onTtsProgress(chapterStart)
            // R4：消费点迁移到跟随状态机（服务未播放 → 恒定 false，禁止「已停止仍写可视页」）
            if (ReadBook.shouldApplySpeechProgressToVisibleReader() &&
                isCurrentReadAloudProgress(progress)
            ) {
                ReadBook.curTextChapter?.let { textChapter ->
                    val previousPageIndex = ReadBook.durPageIndex
                    ReadBook.durChapterPos = chapterStart
                    val pageIndex = ReadBook.durPageIndex
                    val aloudSpanStart = chapterStart - textChapter.getReadLength(pageIndex)
                    textChapter.getPage(pageIndex)?.upPageAloudSpan(aloudSpanStart)
                    if (pageIndex != previousPageIndex) {
                        upContent()
                    } else {
                        readView.curPage.invalidateContentView()
                    }
                }
            }
        }
        observeEvent<Boolean>(PreferKey.keepLight) {
            upScreenTimeOut()
        }
        observeEvent<Boolean>(PreferKey.textSelectAble) {
            readView.curPage.upSelectAble(it)
        }
        observeEvent<String>(PreferKey.showBrightnessView) {
            readMenu.upBrightnessState()
        }
        observeEvent<List<SearchResult>>(EventBus.SEARCH_RESULT) {
            viewModel.searchResultList = it
        }
        observeEvent<Boolean>(EventBus.UPDATE_READ_ACTION_BAR) {
            readMenu.reset()
        }
        observeEvent<Boolean>(EventBus.READ_MENU_BUTTON_CHANGED) {
            readMenu.reset()
        }
        observeEvent<Boolean>(EventBus.CONTENT_SELECT_MENU_CONFIG_CHANGED) {
            textActionMenu.upMenu()
        }
        observeEvent<Boolean>(EventBus.UP_SEEK_BAR) {
            readMenu.upSeekBar()
        }
        observeEvent<Boolean>(EventBus.REFRESH_BOOK_CONTENT) { //书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ReadBook.book?.let {
                    viewModel.refreshContentDur(it)
                }
            }
        }
        observeEvent<Boolean>(EventBus.REFRESH_BOOK_TOC) { //书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ReadBook.book?.let {
                    loadChapterList(it)
                }
            }
        }
    }

    private fun upScreenTimeOut() {
        val keepLightPrefer = getPrefString(PreferKey.keepLight)?.toInt() ?: 0
        screenTimeOut = keepLightPrefer * 1000L
        screenOffTimerStart()
    }

    /**
     * 重置黑屏时间
     */
    override fun screenOffTimerStart() {
        handler.post {
            if (screenTimeOut < 0) {
                keepScreenOn(true)
                return@post
            }
            val t = screenTimeOut - sysScreenOffTime
            if (t > 0) {
                keepScreenOn(true)
                handler.removeCallbacks(screenOffRunnable)
                handler.postDelayed(screenOffRunnable, screenTimeOut)
            } else {
                keepScreenOn(false)
            }
        }
    }

    companion object {
        const val RESULT_DELETED = 100

        /**
         * 文本面首屏加载模板的**最短展示时长**（毫秒）。
         *
         * 为什么必须有（2026-10-20 用户实测）：文本/在线书的章节常在内存或缓存命中（尤其"退出阅读再进"）
         * ⇒ 内容就绪几乎是瞬时的 ⇒ 若"内容一到就隐藏"，模板只会**闪一下**（用户原话「时间太短了」）。
         * 取值 900：足以看清一帧完整构图（插画 + 题记 + 标题 + 副文案 + 状态行），又不至于让开书显得迟钝。
         */
        private const val TEXT_LOADING_MIN_MS = 900L

        /** B2.5：划线样式面板取色器 Fragment tag */
        private const val HL_STYLE_PICKER_TAG = "hl_style_picker"
        private val shareNoteProgressPercentRegex = Regex("""(\d+(?:[,.]\d+)?)\s*%""")
    }

}

package io.legado.app.ui.main.rss

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import io.legado.app.R
import io.legado.app.base.VMBaseFragment
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.constant.EventBus
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssSourceFolderItem
import io.legado.app.data.entities.SourceGroupCover
import io.legado.app.databinding.FragmentRssBinding
import io.legado.app.databinding.ItemRssBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.source.getAbsoluteIcon
import io.legado.app.help.source.sortUrls
import io.legado.app.help.webView.WebViewPool
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.ui.widget.compose.FolderCoverSpecifiedPicker
import io.legado.app.ui.widget.compose.showComposeActionListDialog
import io.legado.app.ui.widget.compose.showComposeConfirmDialog
import io.legado.app.ui.widget.compose.showComposeTextInputDialog
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.applyUiTitleTypeface
import io.legado.app.lib.theme.primaryColor
import io.legado.app.lib.theme.primaryTextColor
import io.legado.app.lib.theme.secondaryTextColor
import io.legado.app.ui.adapter.FolderItem
import io.legado.app.ui.adapter.SourceFolderAdapter
import io.legado.app.ui.feature.folderdesktop.FolderBubbleAction
import io.legado.app.ui.feature.folderdesktop.FolderDesktopGrid
import io.legado.app.ui.feature.folderdesktop.FolderDesktopItem
import io.legado.app.ui.feature.folderdesktop.FolderDesktopSearch
import io.legado.app.ui.feature.folderdesktop.FolderDropOperation
import io.legado.app.ui.feature.folderdesktop.FolderGrouping
import io.legado.app.ui.feature.folderdesktop.FolderMemberStyle
import io.legado.app.ui.feature.folderdesktop.FolderMosaicItem
import io.legado.app.ui.feature.folderdesktop.FolderReorderRequest
import io.legado.app.ui.feature.folderdesktop.FolderSearchScopes
import io.legado.app.ui.feature.folderdesktop.FolderDesktopSnapshot
import io.legado.app.ui.feature.folderdesktop.FolderDesktopSnapshotStore
import io.legado.app.ui.feature.folderdesktop.reorderByKey
import io.legado.app.ui.adapter.SourceFolderConfigDialog
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.rss.article.ReadRecordDialog
import io.legado.app.ui.rss.article.RssArticlesFragment
import io.legado.app.ui.rss.article.RssSortActivity
import io.legado.app.ui.rss.article.RssSortViewModel
import io.legado.app.ui.rss.favorites.RssFavoritesActivity
import io.legado.app.ui.rss.read.ReadRssActivity
import io.legado.app.ui.rss.search.RssSearchActivity
import io.legado.app.ui.rss.source.edit.RssSourceEditActivity
import io.legado.app.ui.rss.source.manage.RssSourceActivity
import io.legado.app.ui.rss.subscription.RuleSubActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppEmptyState
import io.legado.app.ui.widget.components.AppSearchBarSpec
import io.legado.app.ui.widget.components.EmptyKind
import io.legado.app.ui.widget.MainTopBarView
import io.legado.app.ui.widget.ModernActionPopup
import io.legado.app.ui.widget.RoundedTagBarView
import io.legado.app.ui.widget.SourceSelectDialog
import io.legado.app.ui.widget.recycler.GridSpacingItemDecoration
import io.legado.app.utils.applyMainBottomBarPadding
import io.legado.app.utils.applyStatusBarPadding
import io.legado.app.utils.applyTint
import io.legado.app.utils.cnCompare
import io.legado.app.utils.dpToPx
import io.legado.app.utils.flowWithLifecycleAndDatabaseChange
import io.legado.app.utils.gone
import io.legado.app.utils.navigationBarHeight
import io.legado.app.utils.observeEvent
import io.legado.app.utils.openUrl
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.splitNotBlank
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.transaction
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 订阅界面
 */
class RssFragment() : VMBaseFragment<RssViewModel>(R.layout.fragment_rss), MainFragmentInterface,
    RssAdapter.CallBack,
    SourceFolderAdapter.CallBack {

    constructor(position: Int) : this() {
        val bundle = Bundle()
        bundle.putInt("position", position)
        arguments = bundle
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentRssBinding::bind)
    override val viewModel by viewModels<RssViewModel>()
    // 现代形态（新版订阅）：内嵌 RssArticlesFragment 共享的分类/文章宿主 ViewModel（对齐 Archive）
    private val sortHostViewModel by viewModels<RssSortViewModel>()
    // 现代形态（新版订阅）运行时状态（对齐 Archive RssFragment L100-111）
    private var usingModernRss = false
    private var rssWebView: WebView? = null
    private var selectedRssSource: RssSource? = null
    private val rssSources = mutableListOf<RssSource>()
    // R18.4：顶栏胶囊就地过滤（源名/分组，150ms 防抖，纯内存）+ 无匹配空态 + 经典列表基表缓存
    private var rssFilterQuery: String = ""
    private var rssFilterEmpty by mutableStateOf(false)
    private var rssSearchJob: Job? = null
    private var rssSearchBackCallback: OnBackPressedCallback? = null
    private var classicBaseSources: List<RssSource> = emptyList()
    private var displayedRssSources: List<RssSource> = emptyList()
    private val currentSorts = mutableListOf<Pair<String, String>>()
    private var selectedTagIndex = 0
    private var currentSearchKey: String? = null
    private var webSourceVersion = 0L
    private var lastRenderedWebSourceUrl: String? = null
    private var rssTopOverlaySpace = 0
    private var rssTopOverlayEnabled = false
    private var pendingRenderCurrentSort = false
    // 切换逻辑修复：经典形态一次性初始化标记（防 modern↔classic 反复切换重复添加 header/注册 tab 监听）
    private var classicHeaderReady = false
    // 切换逻辑修复：源切换版本号（防 sortUrls 慢返回用过期 currentSorts 覆盖当前源内容）
    private var rssSourceVersion = 0L
    // S1: modern 顶栏布局监听引用（classic 模式需移除，防标题宽度被钳制）
    private var updateSourceNameWidthListener: View.OnLayoutChangeListener? = null
    private val adapter by lazy {
        RssAdapter(requireContext(), this, this, viewLifecycleOwner.lifecycle)
    }
    // folder-compose-refactor: Compose 文件夹目录数据（渲染层 100% Compose，View 版 folderAdapter 已清理）
    private val gridSpacingDecoration = GridSpacingItemDecoration()
    private var folderComposeCovers by mutableStateOf(mapOf<String, String?>())
    // 经典订阅桌面文件夹：文件夹 + 未分组源混排数据（按类型时仅作样式，禁止拖拽）
    private var folderDesktopItems by mutableStateOf(listOf<FolderDesktopItem>())
    // R17 同款主数据/展示分离：全量主数据不动，folderDesktopItems 只承载过滤后的展示集合
    private var folderDesktopItemsAll: List<FolderDesktopItem> = emptyList()
    private var folderDesktopSources by mutableStateOf(listOf<RssSourceFolderItem>())
    /** 首次加载（无数据且无快照）期间为 true，用于骨架占位与空态门控。 */
    private val folderLoading = mutableStateOf(false)
    private var folderLoadJob: Job? = null
    /** 编辑/登录页返回后待刷新文件夹（onResume 消费），避免返回后成员名称/规则/顺序陈旧。 */
    private var folderRefreshPending = false
    /** 文件夹轻量投影 → 完整订阅源实体按需缓存（打开/菜单动作使用，刷新后清空防陈旧）。 */
    private val folderFullSourceCache = HashMap<String, RssSource>()
    /** 分组流首次发射只建立基线，跳过与初始 upFolderView 重复的全量重建（Rev3）。 */
    private var groupsFlowSeeded = false
    // rss-classic-layout-align：margin/列数以 Compose State 持有，配置变更经 upFolderView 重写即触发重组
    // （原 setContent 闭包静态捕获 AppConfig 值，需"切走再切回"重建 ComposeView 才生效）
    private var folderComposeMargin by mutableStateOf(AppConfig.sourceMargin)
    private var folderComposeSpanCount by mutableStateOf(2)
    // U77：拼图档位同属 Compose 参数，必须以 State 承载（原直读 AppConfig 导致改档位不立即生效）
    private var folderComposeMosaicSize by mutableStateOf(AppConfig.folderMosaicSize)
    // 更多菜单弹窗句柄（ModernActionPopup，生命周期由弹窗自身管理）
    private var moreMenuPopup: ModernActionPopup.Handle? = null
    // D1: 分组模式（sourceGroupStyle!=0 && sourceGroupMode==1）→ 文件夹视图
    private val isFolderViewMode: Boolean
        get() = AppConfig.sourceGroupStyle != 0 && AppConfig.sourceGroupMode == 1
    // D1: 标签模式（sourceGroupStyle!=0 && sourceGroupMode==0）→ TabLayout + 列表
    private val isTagMode: Boolean
        get() = AppConfig.sourceGroupStyle != 0 && AppConfig.sourceGroupMode == 0
    // F-P1-8 当前是否显示文件夹视图（运行时状态）
    // 点击文件夹进入分组列表时设为 false，但不修改 isFolderViewMode
    // 用户主动点击菜单"切换视图模式"时才同步修改 isFolderViewMode
    private var isShowingFolder: Boolean = false
    // v1.1：文件夹展开面板是否可见（宿主据此隐藏/恢复顶栏，隔离全局搜索）
    private var folderPanelExpanded: Boolean = false
    // F-01 修复：当前选中的分组（解耦搜索框，避免回填 "group:xxx" 污染搜索词）
    // null=全部, getString(R.string.no_group)=未分组, 其他字符串=指定分组名
    private var currentGroup: String? = null
    // D2 修复：当前选中的类型（按类型分组时使用，sourceGroupStyle==1）
    // -1=全部, 0=网页, 1=图片, 2=视频（RssSource.type）
    private var currentType: Int = -1
    // D2-补丁2：子目录状态判断（文件夹模式下，只要不在文件夹视图就是子目录）
    // 修复：点击"全部分组"文件夹后 currentType=-1/currentGroup=null 但 isShowingFolder=false，应判定为子目录
    private val inSubDirectory: Boolean
        get() = isFolderViewMode && !isShowingFolder
    // D1: 标签模式 分组/类型胶囊（复用 top_bar.primaryBar，与书架/发现同套、受主题管理）
    private val groupTagItems = mutableListOf<RoundedTagBarView.Item>()
    // D1: 二级源标签项（tagsBar，点击过滤到该源；首项"全部"=null）
    private val rssTags = mutableListOf<RoundedTagBarView.Item>()
    // D1: 当前二级源标签选中（null=全部）
    private var selectedRssTag: String? = null
    private var groupsFlowJob: Job? = null
    private var rssFlowJob: Job? = null
    // 分组集合（Compose 菜单数据驱动，mutableStateOf 保证分组变化时菜单重组）
    private var groups by mutableStateOf(linkedSetOf<String>())
    // D1: 一级胶囊点击：按 index 映射回 类型(tag=Int)/分组(tag=String)，重设选中并刷新（对齐书架 primaryBar）
    private val tagSelectedListener = { index: Int ->
        run {
            val item = groupTagItems.getOrNull(index) ?: return@run
            @Suppress("UNCHECKED_CAST")
            val tag = item.tag
            if (AppConfig.sourceGroupStyle == 1) {
                currentType = (tag as? Int) ?: -1
                currentGroup = null
            } else {
                currentGroup = tag as? String
                currentType = -1
            }
            selectedRssTag = null
            upTabLayout()
            upRssFlowJob()
        }
    }
    // D1: 二级源标签点击：定位过滤到该源（首项"全部"=null）
    private val tagsSelectedListener = { index: Int ->
        run {
            val item = rssTags.getOrNull(index) ?: return@run
            @Suppress("UNCHECKED_CAST")
            selectedRssTag = item.tag as? String
            upRssFlowJob()
        }
    }

    private var contentInitialized = false

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        // R20.2②：首屏 4 Tab 懒加载 —— 重初始化（Compose 内容挂载/模式应用/数据订阅）延后到
        // 本页首次 onResume：BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT 下只有当前 Tab 会被 resume，
        // 非当前 Tab 不再参与冷启动首帧前的组合与加载。
        if (isResumed) initContentOnce()
    }

    private fun initContentOnce() {
        if (contentInitialized) return
        contentInitialized = true
        initRssContent()
    }

    private fun initRssContent() {
        // R22.4：订阅空态统一走共享 AppEmptyState(SOURCE)（原 XML 三要素替换为 ComposeView 承载）
        binding.emptyState.setContent {
            io.legado.app.help.perf.StartupTrace.mark("compose.rss.empty")
            LegadoTheme {
                // R18.4/R18.11：过滤无命中 ≠ 没有订阅源（避免误判数据丢失）
                if (rssFilterEmpty) {
                    AppEmptyState(kind = EmptyKind.RESULT)
                } else {
                    AppEmptyState(
                        kind = EmptyKind.SOURCE,
                        title = stringResource(R.string.rss_source_empty),
                        description = stringResource(R.string.rss_source_empty_hint)
                    )
                }
            }
        }
        applyRssMode()
        // S2: 订阅页模式切换即时生效（对齐 MainActivity NOTIFY_MAIN 消费；onResume 保留为兜底）
        observeEvent<Boolean>(EventBus.NOTIFY_MAIN) {
            if (usingModernRss != AppConfig.modernRssPage) {
                applyRssMode()
            }
        }
        // 跨页同步（rss-classic-layout-align S3）：书架布局弹框改 showBookname 等结构偏好后，
        // 经典订阅文件夹/标签渲染同步刷新（AppConfig 直读，重组即生效；幂等无副作用）
        observeEvent<String>(EventBus.BOOKSHELF_STRUCTURE_CHANGED) {
            if (!usingModernRss) {
                applyView()
            }
        }
        // D2-补丁：返回键处理——子目录内按返回键回文件夹列表/全部
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!usingModernRss && inSubDirectory) {
                        currentType = -1
                        currentGroup = null
                        if (isFolderViewMode) {
                            isShowingFolder = true
                            applyView()
                            upFolderView()
                        } else {
                            applyView()
                            upRssFlowJob()
                        }
                        requireActivity().invalidateOptionsMenu()
                    } else {
                        isEnabled = false
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        )
    }

    override fun onResume() {
        super.onResume()
        initContentOnce()
        syncRssModeIfChanged()
        if (folderRefreshPending) {
            folderRefreshPending = false
            refreshFolderAfterMutation()
        }
        if (pendingRenderCurrentSort && usingModernRss) {
            binding.root.post {
                if (pendingRenderCurrentSort) {
                    renderCurrentSort()
                }
            }
        }
    }

    /**
     * 幂等同步订阅双形态（config-needs-restart-fix 真机兜底）：
     * 供 onResume / MainActivity 页面切换回调多锚点调用
     *
     * 终极兜底（真机多轮修复仍复现）：检测到配置与当前形态不一致时，直接 Activity 重建收敛——
     * 等价"重启生效"的进程内复刻（重建后 onFragmentCreated 必读新配置），不依赖任何
     * 事件/生命周期/渲染竞态链路；订阅模式切换为低频操作，闪屏可接受。
     * 重建后 usingModernRss 以新配置初始化，needSwitch=false 不会循环重建。
     * 模式一致时的残留自愈保留（异模式容器可见即重建当前模式）。
     */
    fun syncRssModeIfChanged() {
        // R20.2②：懒加载未完成前不做模式比对（默认值与真实配置不同会误触发 recreate）
        if (!contentInitialized) return
        if (usingModernRss != AppConfig.modernRssPage) {
            activity?.recreate()
            return
        }
        if (view == null) return
        if (!usingModernRss) {
            // 经典态自愈：modern 文章/WebView 容器仍可见 = 残留，重建经典
            if (binding.rssFragmentContainer.isVisible || binding.rssWebContainer.isVisible) {
                applyClassicRssMode()
            }
        } else {
            // 新版态自愈：经典网格/文件夹目录仍可见 = 残留，重建新版
            if (binding.recyclerView.isVisible || binding.folderComposeView.isVisible) {
                applyModernRssMode()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        WebViewPool.scheduleDestroyScope(WebViewPool.Scope.RSS)
    }

    override fun onDestroyView() {
        groupsFlowJob?.cancel()
        groupsFlowJob = null
        groupsFlowSeeded = false
        folderLoadJob?.cancel()
        folderLoadJob = null
        folderFullSourceCache.clear()
        folderLoading.value = false
        rssFlowJob?.cancel()
        rssFlowJob = null
        pendingRenderCurrentSort = false
        rssWebView?.let { webView ->
            binding.rssWebContainer.removeView(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        rssWebView = null
        WebViewPool.destroyScope(WebViewPool.Scope.RSS)
        folderPanelExpanded = false
        super.onDestroyView()
    }

    // F-4/6.x: 新版/经典订阅双形态分派（读 AppConfig.modernRssPage）
    private fun applyRssMode() {
        usingModernRss = AppConfig.modernRssPage
        // S3/S4/S6: 模式切换统一重置运行时状态（防跨模式残留：分组/类型/源标签/overlay/sortHostViewModel）
        resetRssModeState()
        if (usingModernRss) {
            applyModernRssMode()
        } else {
            applyClassicRssMode()
        }
        syncRssTopBarForFolderPanel()
        activity?.invalidateOptionsMenu()
    }

    // S3/S4/S5/S6: 切换时重置经典/现代运行时状态（初次进入为默认值，无副作用；onResume 同模式不触发）
    private fun resetRssModeState() {
        // P0 根因修复：无条件取消跨模式 collector。classic 路径原仅在 upRssFlowJob 时机取消，
        // 文件夹视图路径完全不取消 → modern observeRssSources collector 存活，
        // 返回 RESUMED 时 flowWithLifecycleAndDatabaseChange 重发，renderRssSourceSelector/selectSource
        // 把 modern 源标签重新覆盖经典顶栏（"新版切经典顶栏残留"根因）
        groupsFlowJob?.cancel()
        groupsFlowJob = null
        rssFlowJob?.cancel()
        rssFlowJob = null
        currentGroup = null
        currentType = -1
        selectedRssTag = null
        rssTopOverlaySpace = 0
        rssTopOverlayEnabled = false
        pendingRenderCurrentSort = false
        // S6: sortHostViewModel 跨模式隔离（切回 modern 前不残留旧源）
        if (sortHostViewModel.url != null) {
            sortHostViewModel.url = null
            sortHostViewModel.sortUrl = null
            sortHostViewModel.rssSource = null
            sortHostViewModel.sourceName = null
            sortHostViewModel.searchKey = null
        }
        // S5: per-mode 释放（adapter 复用，getHeaderCount 幂等兜底防重复挂载）
        classicHeaderReady = false
        // R18.4：切回经典形态时清空过滤词/空态标记，避免残留
        rssSearchJob?.cancel()
        rssFilterQuery = ""
        rssFilterEmpty = false
        rssSearchBackCallback?.isEnabled = false
    }

    // 经典形态（对齐本项目增强：文件夹/标签/排序/内联搜索 + 更多菜单）
    private fun applyClassicRssMode() {
        // S1: 移除 modern 顶栏 layout 监听（classic 下标题宽度不再被钳制 96~190dp）
        updateSourceNameWidthListener?.let { binding.topBar.removeOnLayoutChangeListener(it) }
        updateSourceNameWidthListener = null
        destroyModernRssChildren()
        // video-sniff-403-and-rss-classic-fix R2: 回经典模式必须显式恢复经典布局基线。
        // 根因：updateModernRssTopBarOverlay 在 modern 模式向 recyclerView 写入 topPadding=topBar.height
        // （含展开标签条可达数百 px），切回经典时无重置路径 → 头部标签与列表间出现大块空白，
        // 杀进程重启后 View 树重建 padding 归零才恢复（真机实锤 2026-08-31）。
        // XML 基线：recycler_view/folder_compose_view 均无 padding、clipToPadding 默认 false。
        binding.recyclerView.clipToPadding = false
        binding.recyclerView.setPadding(0, 0, 0, 0)
        // CP-1：先归零消除 modern 模式污染，再叠加「底栏安全区」底部留白
        // （单源 = main_content_bottom_bar_padding 90dp + 导航栏 inset，见 applyMainBottomBarPadding）。
        // 不加这一步时 classic 列表底部 padding 为 0 ⇒ 滚到底最后一项被底栏遮挡（用户 2026-09-24 报障）。
        binding.recyclerView.applyMainBottomBarPadding()
        // 防御性重置：folderComposeView 当前未被 modern 写 padding，此处归零防同类污染链路
        binding.folderComposeView.setPadding(0, 0, 0, 0)
        binding.folderComposeView.clipToPadding = false
        // 双保险隐藏 modern 容器（rss_fragment_container/rss_web_container 为全屏 z 序最高，
        // applyModernRssMode 置 visible 后 classic 不隐藏会盖住经典列表——真机实锤 2026-08-28）
        binding.rssFragmentContainer.isGone = true
        binding.rssWebContainer.isGone = true
        binding.pbRssLoading.gone()
        binding.recyclerView.isVisible = true
        binding.emptyState.isGone = true
        initComposeTopBar()
        initTabLayout()  // D1: 初始化分组胶囊标签
        // F29（ui-subpage-optimization）：经典订阅是「一级分组/类型 → 二级源标签」两级导航，
        // 二级源标签降为小号 accent 描边弱底 chip，与一级实心胶囊形成层级差（一级样式零改动）
        binding.topBar.tagsBar.setTagLevel(RoundedTagBarView.TagLevel.SECONDARY)
        initFolderComposeView()  // folder-compose-refactor: 初始化 Compose 文件夹目录
        // F-P1-8 初始化运行时状态：跟随用户偏好
        isShowingFolder = isFolderViewMode
        initRecyclerView()
        initGroupData()
        if (isShowingFolder) {
            upFolderView()
        } else {
            upRssFlowJob()
        }
        syncRssTopBarForFolderPanel()
        // 二次收敛（rss-classic-layout-align 守卫补强）：延迟校验 modern 容器/胶囊是否被
        // 日志静默区竞态重新渲染；是则强制再次清空。真机实锤"经典顶栏+modern 内容"混合态。
        binding.root.postDelayed({
            if (view == null || usingModernRss) return@postDelayed
            if (binding.rssFragmentContainer.isVisible || binding.rssWebContainer.isVisible) {
                binding.rssFragmentContainer.isGone = true
                binding.rssWebContainer.isGone = true
                destroyModernRssChildren()
                binding.topBar.setPrimaryItems(emptyList(), 0)
                binding.topBar.showTags(false)
            }
        }, 500)
    }

    // 现代形态（对齐 Archive：源标签 + 分类标签 + 内嵌文章预览 / WebView 单源渲染）
    private fun applyModernRssMode() {
        groupsFlowJob?.cancel()
        rssFlowJob?.cancel()
        // R18.4：切模式时收起搜索态并清空过滤词，避免旧词污染另一形态列表
        rssSearchJob?.cancel()
        rssFilterQuery = ""
        rssFilterEmpty = false
        rssSearchBackCallback?.isEnabled = false
        binding.recyclerView.gone()
        binding.emptyState.gone()
        binding.rssFragmentContainer.isGone = true
        binding.rssWebContainer.isGone = true
        binding.pbRssLoading.gone()
        // bugfix-0908 T2：经典模式"文件夹"展示样式的视图随模式切换一并隐藏，
        // 否则切新版订阅后残留并叠在加载完的订阅页下面（回归自 e706bae53 只修了反向残留）
        binding.folderComposeView.gone()
        // F29：新版订阅的 tagsBar 承载当前源的分类标签（该形态下即顶层导航，无上一级），恢复一级样式
        binding.topBar.tagsBar.setTagLevel(RoundedTagBarView.TagLevel.PRIMARY)
        initModernRssView()
        observeRssSources()
    }

    private fun destroyModernRssChildren() {
        rssWebView?.let { webView ->
            binding.rssWebContainer.removeView(webView)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        rssWebView = null
        // commitNow 同步移除（commit 异步存在窗口期，文章列表会残留覆盖经典列表）
        childFragmentManager.findFragmentById(R.id.rss_fragment_container)?.let {
            childFragmentManager.commitNow { remove(it) }
        }
    }

    // ===== 现代形态（新版订阅，对齐 Archive RssFragment L241-297）=====
    // 顶栏：源选择（titleSelect/primaryBar）+ 分类标签（tagsBar）+ 搜索/登录/星标/刷新
    // 内容：内嵌 RssArticlesFragment（ruleArticles 源）或 WebView 单源渲染（无 ruleArticles 源）
    @SuppressLint("SetJavaScriptEnabled")
    private fun initModernRssView() {
        binding.topBar.setMode(MainTopBarView.Mode.RSS)
        // R18.4：统一顶栏搜索胶囊（就地过滤订阅源 + 回车进订阅搜索页）
        setupRssSearchEntry()
        binding.topBar.titleText.applyUiTitleTypeface(requireContext())
        binding.topBar.applyStatusBarPadding(withInitialPadding = true)
        binding.topBar.doOnLayout {
            updateModernRssTopBarOverlay()
        }
        updateModernRssTopBarOverlay()
        // S1: 保存引用（classic 模式需移除）
        updateSourceNameWidthListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateRssSourceNameWidth()
        }
        binding.topBar.addOnLayoutChangeListener(updateSourceNameWidthListener)
        binding.topBar.post(::updateRssSourceNameWidth)
        // 源选择：点击标题 → 弹 SourceSelectDialog
        binding.topBar.titleSelect.setOnClickListener {
            showSourceSelector()
        }
        // 源标签（primaryBar）点击 → 切换源（无法现代渲染的单源走旧打开方式）
        binding.topBar.primaryBar.setOnTagClickListener { index ->
            // R18.4：index 对应过滤后的展示列表（displayedRssSources）
            val source = displayedRssSources.getOrNull(index) ?: return@setOnTagClickListener
            if (source.canRenderInModernPage()) {
                selectSource(source, reload = true)
            } else {
                openRssLegacy(source)
            }
        }
        binding.topBar.loginButton.setOnClickListener {
            selectedRssSource?.let(::openRssLogin)
        }
        binding.topBar.starButton.setOnClickListener {
            startActivity<RssFavoritesActivity>()
        }
        binding.topBar.refreshButton.setOnClickListener {
            refreshCurrentRssContent(forceWebRefresh = true)
        }
        // 分类标签（tagsBar）点击 → 渲染对应分类
        binding.topBar.tagsBar.setOnTagClickListener { index ->
            val targetIndex = validRssSortIndex(index) ?: return@setOnTagClickListener
            if (targetIndex == selectedTagIndex) return@setOnTagClickListener
            selectedTagIndex = targetIndex
            binding.topBar.tagsBar.setSelectedIndex(targetIndex)
            renderCurrentSort()
        }
        binding.topBar.setOnHeightChangedListener {
            updateModernRssTopBarOverlay()
        }
    }

    // 顶栏高度变化 → 内容区顶部 padding 同步（覆盖式顶栏：列表/WebView 需留出顶栏占位）
    private fun updateModernRssTopBarOverlay() {
        if (!usingModernRss || view == null) return
        val topSpace = binding.topBar.height
        val overlay = binding.topBar.isOverlayMode()
        rssTopOverlaySpace = topSpace
        rssTopOverlayEnabled = overlay
        binding.recyclerView.clipToPadding = true
        binding.recyclerView.setPadding(
            binding.recyclerView.paddingLeft,
            topSpace,
            binding.recyclerView.paddingRight,
            binding.recyclerView.paddingBottom
        )
        rssWebView?.let { webView ->
            applyModernRssWebViewTopSpace(webView)
        }
        (childFragmentManager.findFragmentById(R.id.rss_fragment_container) as? RssArticlesFragment)
            ?.setTopOverlaySpace(topSpace, overlay)
        binding.topBar.bringToFront()
    }

    private fun scheduleModernRssTopBarOverlayUpdate() {
        if (!usingModernRss || view == null) return
        binding.topBar.post {
            updateModernRssTopBarOverlay()
        }
    }

    // 源名称最大宽度：减去右侧操作按钮宽度，避免标题挤压
    private fun updateRssSourceNameWidth() {
        // S1: 经典形态不执行标题宽度钳制（防止切回 classic 后标题被截断）
        if (!usingModernRss) return
        val rowWidth = binding.topBar.width
        if (rowWidth <= 0) return
        val actionsWidth = listOf(
            binding.topBar.searchButton,
            binding.topBar.starButton,
            binding.topBar.refreshButton,
            binding.topBar.loginButton
        ).filter { it.isVisible }.sumOf { it.measuredWidth.takeIf { width -> width > 0 } ?: it.layoutParams.width }
        val spacing = 36.dpToPx()
        val maxWidth = (rowWidth - actionsWidth - spacing).coerceIn(96.dpToPx(), 190.dpToPx())
        binding.topBar.titleText.maxWidth = maxWidth
    }

    // 下拉刷新/滚动目标（本项目无 swipeRefreshLayout，仅用于 gotoTop 定位）
    private fun currentRssScrollTarget(): View? {
        return when {
            usingModernRss && binding.rssWebContainer.isVisible -> rssWebView
            usingModernRss && binding.rssFragmentContainer.isVisible ->
                childFragmentManager.findFragmentById(R.id.rss_fragment_container)
                    ?.view
                    ?.findViewById<View>(R.id.recycler_view)
            else -> binding.recyclerView
        }
    }

    // 现代形态源列表观察（对齐 Archive L396-434）
    private fun observeRssSources(searchKey: String? = currentSearchKey) {
        currentSearchKey = searchKey
        rssFlowJob?.cancel()
        rssFlowJob = viewLifecycleOwner.lifecycleScope.launch {
            when {
                searchKey.isNullOrEmpty() -> appDb.rssSourceDao.flowEnabled()
                searchKey.startsWith("group:") ->
                    appDb.rssSourceDao.flowEnabledByGroup(searchKey.substringAfter("group:"))
                else -> appDb.rssSourceDao.flowEnabled(searchKey)
            }.flowWithLifecycleAndDatabaseChange(
                viewLifecycleOwner.lifecycle,
                Lifecycle.State.RESUMED,
                AppDatabase.RSS_SOURCE_TABLE_NAME
            ).catch {
                AppLog.put("订阅页面更新数据出错\n${it.localizedMessage}", it)
            }.flowOn(IO).collect { sources ->
                rssSources.clear()
                rssSources.addAll(sources)
                renderRssSourceSelector()
                // R18.4：过滤中时新数据到达直接按当前过滤词应用（不重置回全量选择）
                if (rssFilterQuery.isNotBlank()) {
                    applyRssFilter()
                    return@collect
                }
                val keep = selectedRssSource?.sourceUrl?.let { key ->
                    sources.firstOrNull { it.sourceUrl == key && it.canRenderInModernPage() }
                }
                val remembered = if (keep == null && searchKey.isNullOrEmpty()) {
                    AppConfig.modernRssSourceUrl?.let { key ->
                        sources.firstOrNull { it.sourceUrl == key && it.canRenderInModernPage() }
                    }
                } else {
                    null
                }
                when {
                    keep != null -> selectSource(keep, reload = false)
                    remembered != null -> selectSource(remembered, reload = true)
                    sources.any { it.canRenderInModernPage() } ->
                        selectSource(sources.first { it.canRenderInModernPage() }, reload = true)
                    else -> renderEmptyState()
                }
            }
        }
    }

    // 选中源（对齐 Archive L436-460）
    private fun selectSource(source: RssSource, reload: Boolean) {
        // 守卫（rss-classic-layout-align）：classic 态下任何 modern 渲染调用一律拒绝
        if (!usingModernRss) return
        val changed = selectedRssSource?.sourceUrl != source.sourceUrl
        selectedRssSource = source
        AppConfig.modernRssSourceUrl = source.sourceUrl
        val hasSearch = !source.searchUrl.isNullOrBlank()
        // topbar-search-entry-align：不再重开 searchEntry 胶囊（初始化/空状态已关闭），
        // 形态统一为纯搜索按钮（对齐发现/书架/我的）；titleSelect 源选择入口随胶囊关闭自动回归
        binding.topBar.setTitle(
            if (binding.topBar.isRegularStyle() && hasSearch) getString(R.string.rss) else source.sourceName
        )
        binding.topBar.setSearchHint(getString(R.string.search_rss_source))
        binding.topBar.loginButton.isVisible = !source.loginUrl.isNullOrBlank()
        // R18.4：订阅页搜索入口统一为顶栏胶囊（旧独立搜索按钮收口隐藏）
        binding.topBar.setActionsVisible(search = false)
        binding.topBar.refreshButton.isVisible = source.ruleArticles.isNullOrBlank()
        renderRssSourceSelector()
        binding.topBar.post(::updateRssSourceNameWidth)
        scheduleModernRssTopBarOverlayUpdate()
        if (changed) {
            selectedTagIndex = 0
        }
        if (changed || reload) {
            // 切换逻辑修复：源切换版本号递增，presentSource 校验版本丢弃过期源结果
            rssSourceVersion += 1
            val sourceVersion = rssSourceVersion
            viewLifecycleOwner.lifecycleScope.launch {
                presentSource(source, sourceVersion)
            }
        }
    }

    // 渲染源：ruleArticles 源 → 分类标签 + 内嵌文章列表；无 ruleArticles 源 → WebView 单源（对齐 Archive L462-516）
    // sourceVersion 由 selectSource 传入，用于切换逻辑修复（丢弃过期源渲染结果）
    private suspend fun presentSource(source: RssSource, sourceVersion: Long = rssSourceVersion) {
        // 守卫：classic 态拒绝 modern 渲染
        if (!usingModernRss) return
        if (binding.pbRssLoading.isVisible) {
            binding.pbRssLoading.gone()
        } else {
            binding.pbRssLoading.visible()
        }
        if (!source.canRenderInModernPage()) {
            binding.pbRssLoading.gone()
            renderEmptyState()
            return
        }
        binding.emptyState.gone()
        sortHostViewModel.url = source.sourceUrl
        sortHostViewModel.rssSource = source
        sortHostViewModel.sourceName = source.sourceName
        sortHostViewModel.searchKey = null

        if (source.ruleArticles.isNullOrBlank()) {
            currentSorts.clear()
            binding.topBar.showTags(false)
            scheduleModernRssTopBarOverlayUpdate()
            // 切换逻辑修复：期间用户已切换源则丢弃过期 WebView 渲染
            if (sourceVersion != rssSourceVersion || selectedRssSource?.sourceUrl != source.sourceUrl) {
                return
            }
            renderWebSource(source)
            return
        }

        val sorts = kotlin.runCatching { source.sortUrls() }
            .getOrElse {
                AppLog.put("订阅页面加载分类失败\n${it.localizedMessage}", it)
                listOf(Pair("", source.sourceUrl))
            }.ifEmpty {
                listOf(Pair("", source.sourceUrl))
            }
        // 切换逻辑修复：sortUrls 可能含 30s JS 执行，期间用户已切换源则丢弃本次结果（防旧 currentSorts 覆盖当前源）
        if (sourceVersion != rssSourceVersion || selectedRssSource?.sourceUrl != source.sourceUrl) {
            return
        }
        currentSorts.clear()
        currentSorts.addAll(sorts.filter { it.first.isNotBlank() }.ifEmpty { sorts })
        selectedTagIndex = validRssSortIndex(selectedTagIndex) ?: currentSorts.indexOfFirst { it.second.isNotBlank() }
            .takeIf { it >= 0 }
            ?: 0
        val visibleTags = currentSorts.filter { it.first.isNotBlank() }
        if (visibleTags.size > 1 || (currentSorts.size == 1 && currentSorts.first().first.isNotBlank())) {
            binding.topBar.showTags(true)
            binding.topBar.tagsBar.submitItems(
                currentSorts.map {
                    RoundedTagBarView.Item(
                        it.first,
                        if (it.second.isBlank()) 0.55f else 1f
                    )
                },
                selectedTagIndex.coerceIn(0, currentSorts.lastIndex)
            )
        } else {
            binding.topBar.showTags(false)
        }
        scheduleModernRssTopBarOverlayUpdate()
        renderCurrentSort()
    }

    // 渲染当前分类（内嵌 RssArticlesFragment 到 rss_fragment_container，对齐 Archive L518-553）
    private fun renderCurrentSort() {
        // 守卫：classic 态拒绝 modern 渲染
        if (!usingModernRss) return
        val source = selectedRssSource ?: return
        if (currentSorts.isEmpty()) {
            binding.pbRssLoading.gone()
            renderEmptyState()
            return
        }
        if (!canCommitRssChildFragment()) {
            pendingRenderCurrentSort = true
            return
        }
        pendingRenderCurrentSort = false
        selectedTagIndex = selectedTagIndex.coerceIn(0, currentSorts.lastIndex)
        selectedTagIndex = validRssSortIndex(selectedTagIndex) ?: return
        binding.topBar.tagsBar.setSelectedIndex(selectedTagIndex, smooth = false)
        val sort = currentSorts[selectedTagIndex]
        binding.recyclerView.gone()
        binding.rssWebContainer.gone()
        binding.rssFragmentContainer.visible()
        binding.pbRssLoading.gone()
        childFragmentManager.commit {
            replace(
                R.id.rss_fragment_container,
                RssArticlesFragment(sort.first, sort.second, null),
                "rss_articles_${source.sourceUrl}_${selectedTagIndex}"
            )
            runOnCommit {
                (childFragmentManager.findFragmentById(R.id.rss_fragment_container) as? RssArticlesFragment)
                    ?.setTopOverlaySpace(rssTopOverlaySpace, rssTopOverlayEnabled)
                binding.root.post {
                    updateModernRssTopBarOverlay()
                }
            }
        }
    }

    private fun canCommitRssChildFragment(): Boolean {
        return isAdded &&
                view != null &&
                !childFragmentManager.isStateSaved &&
                viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    // WebView 单源渲染（无 ruleArticles 源，对齐 Archive L563-623）
    @SuppressLint("SetJavaScriptEnabled")
    private fun renderWebSource(source: RssSource) {
        // 守卫：classic 态拒绝 modern 渲染
        if (!usingModernRss) return
        if (!source.canRenderInModernPage()) {
            renderEmptyState()
            return
        }
        webSourceVersion += 1
        val currentVersion = webSourceVersion
        binding.recyclerView.gone()
        binding.rssFragmentContainer.gone()
        binding.rssWebContainer.visible()
        val webView = rssWebView ?: WebView(requireContext()).also { created ->
            created.layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
            created.overScrollMode = View.OVER_SCROLL_NEVER
            created.settings.javaScriptEnabled = true
            created.settings.domStorageEnabled = true
            created.settings.cacheMode = WebSettings.LOAD_DEFAULT
            created.settings.loadsImagesAutomatically = true
            created.settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            created.webViewClient = WebViewClient()
            created.webChromeClient = WebChromeClient()
            binding.rssWebContainer.addView(created)
            rssWebView = created
        }
        applyModernRssWebViewTopSpace(webView)
        webView.settings.javaScriptEnabled = source.enableJs
        webView.settings.loadWithOverviewMode = true
        webView.settings.useWideViewPort = true
        webView.stopLoading()
        if (lastRenderedWebSourceUrl != source.sourceUrl) {
            webView.clearHistory()
            webView.loadUrl("about:blank")
        }
        viewModel.launchRssWithHtml(source, {
            if (currentVersion != webSourceVersion || selectedRssSource?.sourceUrl != source.sourceUrl) {
                return@launchRssWithHtml
            }
            binding.pbRssLoading.gone()
            lastRenderedWebSourceUrl = source.sourceUrl
            webView.loadUrl(source.sourceUrl)
        }) { html ->
            if (currentVersion != webSourceVersion || selectedRssSource?.sourceUrl != source.sourceUrl) {
                return@launchRssWithHtml
            }
            binding.pbRssLoading.gone()
            lastRenderedWebSourceUrl = source.sourceUrl
            webView.loadDataWithBaseURL(
                source.sourceUrl,
                html,
                "text/html",
                "utf-8",
                source.sourceUrl
            )
        }
    }

    // 刷新当前内容（对齐 Archive L625-645，本项目无 swipeRefreshLayout，下拉刷新由 refresh 按钮触发）
    private fun refreshCurrentRssContent(forceWebRefresh: Boolean = false) {
        if (!usingModernRss) {
            upRssFlowJob()
            return
        }
        selectedRssSource?.let { source ->
            if (source.ruleArticles.isNullOrBlank()) {
                if (forceWebRefresh) {
                    lastRenderedWebSourceUrl = null
                }
                renderWebSource(source)
            } else {
                viewLifecycleOwner.lifecycleScope.launch {
                    presentSource(source)
                }
            }
        }
    }

    // 空状态（对齐 Archive L647-664）
    private fun renderEmptyState() {
        selectedRssSource = null
        currentSorts.clear()
        binding.topBar.setTitle(getString(R.string.rss))
        binding.topBar.setSearchHint(getString(R.string.search_rss_source))
        // R18.4：空态也保留顶栏胶囊（可直接过滤订阅源）
        binding.topBar.setSearchEntryVisible(true)
        renderRssSourceSelector()
        binding.topBar.loginButton.gone()
        binding.topBar.searchButton.gone()
        binding.topBar.refreshButton.gone()
        binding.topBar.showTags(false)
        binding.recyclerView.gone()
        binding.rssFragmentContainer.gone()
        binding.rssWebContainer.gone()
        binding.pbRssLoading.gone()
        binding.emptyState.visible()
    }

    // 源选择弹窗（对齐 Archive L683-702）
    private fun showSourceSelector() {
        if (rssSources.isEmpty()) return
        SourceSelectDialog.show(
            context = requireContext(),
            title = getString(R.string.rss),
            items = rssSources,
            selectedKey = selectedRssSource?.sourceUrl,
            displayName = { it.getDisplayNameGroup() },
            searchTexts = {
                listOfNotNull(it.sourceName, it.sourceUrl, it.sourceGroup)
            },
            itemKey = { it.sourceUrl }
        ) {
            if (it.canRenderInModernPage()) {
                selectSource(it, reload = true)
            } else {
                openRssLegacy(it)
            }
        }
    }

    // WebView 顶部覆盖占位（对齐 Archive L704-712）
    private fun applyModernRssWebViewTopSpace(webView: WebView) {
        webView.clipToPadding = true
        webView.setPadding(
            webView.paddingLeft,
            rssTopOverlaySpace,
            webView.paddingRight,
            webView.paddingBottom
        )
    }

    // 分类索引合法性（跳过空 sortUrl 分类，对齐 Archive L714-724）
    private fun validRssSortIndex(index: Int): Int? {
        if (index !in currentSorts.indices) return null
        if (currentSorts[index].second.isNotBlank()) return index
        for (next in index + 1 until currentSorts.size) {
            if (currentSorts[next].second.isNotBlank()) return next
        }
        for (previous in index - 1 downTo 0) {
            if (currentSorts[previous].second.isNotBlank()) return previous
        }
        return null
    }

    /** R18.4：当前过滤词下的订阅源（纯内存，不查库） */
    private fun currentFilteredRssSources(): List<RssSource> =
        RssSourceLocalFilter.filter(rssSources, rssFilterQuery)

    // 源标签条（primaryBar）渲染（对齐 Archive L726-731）
    private fun renderRssSourceSelector(
        sources: List<RssSource> = currentFilteredRssSources()
    ) {
        // 守卫：classic 态拒绝 modern 源名胶囊提交
        if (!usingModernRss) return
        displayedRssSources = sources
        binding.topBar.setPrimaryItems(
            sources.map { RoundedTagBarView.Item(it.sourceName) },
            sources.indexOfFirst { it.sourceUrl == selectedRssSource?.sourceUrl }
        )
    }

    /** R18.4：统一订阅搜索胶囊接线（经典/现代两形态共用）。 */
    private fun setupRssSearchEntry() {
        binding.topBar.setSearchHint(getString(R.string.search_rss_source))
        binding.topBar.setSearchEntryVisible(true)
        binding.topBar.setSearchEntryExpandable(true)
        binding.topBar.setActionsVisible(search = false)
        binding.topBar.searchEntry.setOnClickListener {
            binding.topBar.setSearchExpanded(true)
            rssSearchBackCallback?.isEnabled = true
        }
        binding.topBar.onSearchQueryChanged = ::scheduleRssSearch
        // 回车 = 全量订阅搜索页（就地过滤只负责当前内存源列表），并把当前胶囊输入词带过去直接搜索；空白保持原行为
        binding.topBar.onSearchSubmit = { query ->
            RssSearchActivity.start(
                requireContext(),
                query.trim().ifEmpty { null },
                buildSearchScope(),
                currentSearchLayoutMode()
            )
        }
        binding.topBar.onSearchCollapsed = { clearRssSearch() }
        if (rssSearchBackCallback == null) {
            val callback = object : OnBackPressedCallback(false) {
                override fun handleOnBackPressed() {
                    // 展开态先收起搜索（收起回调会清词并恢复全量）
                    binding.topBar.setSearchExpanded(false)
                }
            }
            rssSearchBackCallback = callback
            requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, callback)
        }
    }

    /** R18.4：150ms 防抖写过滤词并触发就地过滤。 */
    private fun scheduleRssSearch(raw: String) {
        rssSearchJob?.cancel()
        if (raw.isBlank()) {
            if (rssFilterQuery.isNotEmpty()) {
                rssFilterQuery = ""
                applyRssFilter()
            }
            return
        }
        rssSearchJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(AppSearchBarSpec.DEBOUNCE_MS)
            rssFilterQuery = raw
            applyRssFilter()
        }
    }

    /** R18.4：收起胶囊：清空过滤词并恢复全量。 */
    private fun clearRssSearch() {
        rssSearchJob?.cancel()
        rssSearchJob = null
        rssFilterQuery = ""
        applyRssFilter()
        rssSearchBackCallback?.isEnabled = false
    }

    /** R18.4：按当前形态应用就地过滤（现代=源芯片+当前源联动；经典=列表/二级标签联动）。 */
    private fun applyRssFilter() {
        if (!usingModernRss) {
            applyClassicRssFilter()
            return
        }
        val query = rssFilterQuery
        if (query.isBlank()) {
            renderRssSourceSelector()
            if (rssFilterEmpty) {
                rssFilterEmpty = false
                binding.emptyState.gone()
                val source = selectedRssSource
                if (source != null) {
                    viewLifecycleOwner.lifecycleScope.launch {
                        presentSource(source, rssSourceVersion)
                    }
                } else {
                    renderEmptyState()
                }
            }
            return
        }
        val filtered = currentFilteredRssSources()
        renderRssSourceSelector(filtered)
        if (filtered.isEmpty()) {
            rssFilterEmpty = true
            binding.emptyState.visible()
            binding.rssFragmentContainer.gone()
            binding.rssWebContainer.gone()
            binding.topBar.showTags(false)
            return
        }
        rssFilterEmpty = false
        binding.emptyState.gone()
        val selected = selectedRssSource
        if (selected == null || filtered.none { it.sourceUrl == selected.sourceUrl }) {
            val first = filtered.firstOrNull { it.canRenderInModernPage() }
            if (first != null) {
                selectSource(first, reload = true)
            } else {
                renderEmptyState()
            }
        } else if (binding.rssFragmentContainer.isGone && binding.rssWebContainer.isGone) {
            // 从「无匹配」空态恢复到当前源
            viewLifecycleOwner.lifecycleScope.launch {
                presentSource(selected, rssSourceVersion)
            }
        }
    }

    /**
     * R17 订阅文件夹搜索：主数据 [folderDesktopItemsAll] 不动，只写展示集合 [folderDesktopItems]。
     * 无结果复用订阅现有空态容器（`rssFilterEmpty` → AppEmptyState(RESULT)），避免误报「没有订阅源」。
     */
    private fun applyFolderSearch(query: String) {
        if (!isShowingFolder) return
        folderDesktopItems = FolderDesktopSearch.filter(folderDesktopItemsAll, query)
        val noMatch = query.isNotBlank() && folderDesktopItems.isEmpty()
        rssFilterEmpty = noMatch
        binding.folderComposeView.isVisible = !noMatch
        binding.emptyState.isVisible = noMatch
    }

    /**
     * v1.1：顶栏可见性单一同步入口：文件夹展开面板期间隐藏顶栏（全局搜索不可用）；
     * 现代形态自身用 topBar 作顶栏，切换后必须恢复可见。
     */
    private fun syncRssTopBarForFolderPanel() {
        if (view == null) return
        binding.topBar.isGone = folderPanelExpanded && isShowingFolder && !usingModernRss
    }

    /** v1.1：面板展开/收起回调（隐藏/恢复顶栏；进入文件夹时隔离并清空顶栏全局搜索）。 */
    private fun setRssFolderPanelExpanded(expanded: Boolean) {
        if (folderPanelExpanded == expanded) return
        folderPanelExpanded = expanded
        // Compose 销毁兜底回调可能晚于视图解绑：仅标志复位，不触碰 binding
        if (view == null) return
        if (expanded) {
            // 进入文件夹：顶栏搜索只作用于看板 ⇒ 收起展开态并清空过滤词，看板回到全量
            if (binding.topBar.isSearchExpanded) {
                binding.topBar.setSearchExpanded(false)
            }
            if (rssFilterQuery.isNotBlank()) {
                clearRssSearch()
            }
        }
        syncRssTopBarForFolderPanel()
    }

    /** v1.1：面板搜索条回车 → 携带文件夹作用域（分组名 / @type:N）打开订阅搜索页。 */
    private fun submitRssFolderSearch(folder: FolderDesktopItem.Folder, query: String) {
        val byType = AppConfig.sourceGroupStyle == 1
        RssSearchActivity.start(
            requireContext(),
            query.trim().ifEmpty { null },
            FolderSearchScopes.rssScope(byType, folder.groupKey),
            currentSearchLayoutMode(),
        )
    }

    /** R18.4：经典形态本地过滤（基表缓存 classicBaseSources，不重查 DB）。 */
    private fun applyClassicRssFilter() {
        if (usingModernRss) return
        if (isShowingFolder) {
            applyFolderSearch(rssFilterQuery)
            return
        }
        val filtered = RssSourceLocalFilter.filter(classicBaseSources, rssFilterQuery)
        val items = if (selectedRssTag.isNullOrBlank()) filtered
        else filtered.filter { it.sourceName == selectedRssTag }
        adapter.setItems(items)
        renderRssSecondaryTags(filtered)
        val queryActive = rssFilterQuery.isNotBlank()
        if (queryActive && items.isEmpty()) {
            rssFilterEmpty = true
            binding.recyclerView.gone()
            binding.emptyState.visible()
        } else if (queryActive) {
            if (rssFilterEmpty) {
                rssFilterEmpty = false
                binding.emptyState.gone()
                binding.recyclerView.visible()
            }
        } else if (rssFilterEmpty) {
            rssFilterEmpty = false
            binding.emptyState.gone()
            binding.recyclerView.visible()
        }
    }

    // fix-rss-search-scope: 按当前浏览上下文计算搜索范围（分组/类型/未分组），全部时 null 保持全局
    // 判定以 currentGroup 优先（与 upRssFlowJob 列表查询分支一致；原更多菜单分组跳转入口已随 ui-batch-fix-0905 头部收口删除，currentGroup 现仅经顶栏胶囊/文件夹点击变更）
    private fun buildSearchScope(): String? {
        return kotlin.runCatching {
            when {
                currentGroup == getString(R.string.no_group) -> "@no_group"
                !currentGroup.isNullOrBlank() -> currentGroup
                currentType >= 0 -> "@type:$currentType"
                else -> null
            }
        }.getOrNull()
    }

    // AD-09 / 5.2：订阅搜索范围维度 = 当前订阅布局（按类型 1 → 类型维度，其它 → 分组维度）
    private fun currentSearchLayoutMode(): Int =
        if (AppConfig.sourceGroupStyle == 1) RssSearchActivity.LAYOUT_TYPE
        else RssSearchActivity.LAYOUT_GROUP

    private fun openRssLogin(rssSource: RssSource) {
        startActivity<SourceLoginActivity> {
            putExtra("type", "rssSource")
            putExtra("key", rssSource.sourceUrl)
        }
    }

    // 现代形态仅对非单源源内嵌渲染，单源走旧打开方式（对齐 Archive L782-784）
    private fun RssSource.canRenderInModernPage(): Boolean {
        return !singleUrl
    }

    // 顶栏对齐 Archive MainTopBarView（RSS 模式）：标题 + 全局搜索 + 更多菜单
    // 搜索按钮直接弹 RssSearchActivity 全屏搜索页（对齐发现页 SearchActivity 交互，无就地过滤 overlay）
    // ui-batch-fix-0905 头部收口：搜索留在外面，其余操作（阅读记录/星标/刷新/订阅源管理/布局设置/分组管理）
    // 全部收口到 moreButton 三点菜单；分组信息列举删除（不再展示所有分组跳转）
    private fun initComposeTopBar() {
        binding.topBar.applyStatusBarPadding(withInitialPadding = true)
        binding.topBar.setMode(MainTopBarView.Mode.RSS)
        binding.topBar.setTitle(getString(R.string.rss))
        // R18.4：统一顶栏搜索胶囊（就地过滤订阅源 + 回车进订阅搜索页，范围沿用当前分组/类型）
        setupRssSearchEntry()
        // 登录为每源入口（列表长按菜单），不在订阅页顶栏显示
        // ui-batch-fix-0905：星标/刷新等一级按钮收口到三点菜单（setMode(Mode.RSS) 默认隐藏 moreButton，
        // 此处经典路径手动启用；modern 形态走 initModernRssView → setMode 自动隐藏，互不影响）
        binding.topBar.setActionsVisible(star = false, refresh = false, login = false)
        binding.topBar.moreButton.isVisible = true
        binding.topBar.moreButton.setOnClickListener { anchor ->
            val actions = buildList {
                add(ModernActionPopup.Action(getString(R.string.history)) {
                    showDialogFragment<ReadRecordDialog>()
                })
                add(ModernActionPopup.Action(getString(R.string.favorite)) {
                    startActivity<RssFavoritesActivity>()
                })
                add(ModernActionPopup.Action(getString(R.string.refresh)) {
                    upRssFlowJob()
                })
                add(ModernActionPopup.Action(getString(R.string.setting)) {
                    startActivity<RssSourceActivity>()
                })
                add(ModernActionPopup.Action(getString(R.string.source_folder_config)) {
                    showFolderConfig()
                })
                add(ModernActionPopup.Action(getString(R.string.group_manage)) {
                    showDialogFragment<io.legado.app.ui.rss.source.manage.GroupManageDialog>()
                })
            }
            moreMenuPopup = ModernActionPopup.show(anchor, actions, moreMenuPopup)
        }
    }

    fun gotoTop() {
        // F-4/6.x: 现代形态定位到内嵌文章列表/WebView 顶部，经典形态定位到订阅源网格
        when (val target = currentRssScrollTarget()) {
            is WebView -> target.scrollTo(0, 0)
            is androidx.recyclerview.widget.RecyclerView -> target.scrollToPosition(0)
        }
    }

    private fun initRecyclerView() {
        binding.recyclerView.setEdgeEffectColor(primaryColor)
        // S5 (per-mode)：仅经典形态需要 header；classicHeaderReady 随模式释放 + getHeaderCount() 幂等兜底，
        // 防 modern↔classic 反复切换重复堆积（adapter 复用，重复 addHeaderView 不去重）
        if (!classicHeaderReady && adapter.getHeaderCount() == 0) {
            classicHeaderReady = true
            adapter.addHeaderView {
                ItemRssBinding.inflate(layoutInflater, it, false).apply {
                    tvName.setText(R.string.rule_subscription)
                    ivIcon.setImageResource(R.drawable.image_legado)
                    root.setOnClickListener {
                        startActivity<RuleSubActivity>()
                    }
                }
            }
        }
        applyView()  // D1: 统一应用视图（列表/标签/文件夹）
    }

    // F-P1-8 应用列表视图（订阅源固定卡片网格展示：用户决策"订阅源默认卡片，无列表展示"，
    // 列数经 effectiveSpanCount 读取 sourceLayout（Grid2-6 显式生效），0/1 回退屏幕宽度自适应）
    private fun applyListView() {
        binding.recyclerView.removeItemDecoration(gridSpacingDecoration)
        val marginDp = AppConfig.sourceMargin
        gridSpacingDecoration.spacing = SourceFolderAdapter.spacingPx(requireContext(), marginDp)
        binding.recyclerView.addItemDecoration(gridSpacingDecoration)
        // 间距变更后必须触发 decoration 重算，否则视觉恒为初次值（"间距滑条不生效"根因）
        binding.recyclerView.invalidateItemDecorations()
        val spanCount = effectiveSpanCount()
        binding.recyclerView.layoutManager = GridLayoutManager(context, spanCount)
        binding.recyclerView.adapter = adapter
    }

    /** 分组配置弹框拖动边距滑条的实时预览（对齐书架 previewBookshelfMargin） */
    private fun previewRssMargin(margin: Int) {
        val normalized = margin.coerceIn(0, 60)
        if (AppConfig.sourceMargin == normalized) return
        AppConfig.sourceMargin = normalized
        gridSpacingDecoration.spacing = SourceFolderAdapter.spacingPx(requireContext(), normalized)
        binding.recyclerView.invalidateItemDecorations()
        if (isShowingFolder) {
            upFolderView()  // 文件夹视图 margin 由 Compose 重组读取
        }
    }

    // bugfix ④: 订阅源网格列数读取 sourceLayout（Grid2-6 显式生效）；0/1（列表/紧凑，订阅源无此语义）回退屏幕自适应
    private fun effectiveSpanCount(): Int {
        val layout = AppConfig.sourceLayout
        return if (layout in 2..6) layout
        else SourceFolderAdapter.calculateSpanCount(requireContext(), AppConfig.sourceMargin)
    }

    // folder-compose-refactor: 初始化 Compose 文件夹目录（对齐书架文件夹 FolderGroupGridContent 样式；
    // margin 单源驱动——sourceMargin 变更经 onConfigChanged→applyView→upFolderView 重组重读）
    private fun initFolderComposeView() {
        binding.folderComposeView.setContent {
            io.legado.app.help.perf.StartupTrace.mark("compose.rss.folder")
            LegadoTheme {
                // 按类型（sourceGroupStyle==1）只是文件夹样式的视觉变化：类型不是用户分组，
                // 因此**禁用长按拖拽合并**（用户 2026-12-01 裁定）；按分组时才允许拖拽。
                val groupingByType = AppConfig.sourceGroupStyle == 1
                val editFolder: (FolderDesktopItem.Folder) -> Unit =
                    if (groupingByType) {
                        { _ -> }
                    } else {
                        { folder -> showFolderEdit(folder) }
                    }
                val drop: (FolderDropOperation, (undo: (() -> Unit)?) -> Unit) -> Unit =
                    if (groupingByType) {
                        { _, onUndo -> onUndo(null) }
                    } else {
                        { operation, onUndo -> onFolderDrop(operation, onUndo) }
                    }
                FolderDesktopGrid(
                    items = folderDesktopItems,
                    gridSize = folderComposeMosaicSize,
                    columns = folderComposeSpanCount,
                    spacing = folderComposeMargin.dp,
                    folderKeyPrefix = "rss",
                    // 类型分组是虚拟分组：文件夹自身不可拖（避免误合并）；搜索中结果非固定序也禁用
                    dragEnabled = !groupingByType && currentSearchKey.isNullOrBlank() && rssFilterQuery.isBlank(),
                    reorderEnabled = !groupingByType && currentSearchKey.isNullOrBlank() && rssFilterQuery.isBlank(),
                    reorderFolders = !groupingByType,
                    // 成员排序：按类型分组也开放（用户 2026-12-05 要求）；搜索中禁用
                    reorderMembers = currentSearchKey.isNullOrBlank() && rssFilterQuery.isBlank(),
                    // 类型分组点开原地展开面板（成员可拖拽）；不再跳回旧列表
                    expandInPlace = true,
                    onReorder = if (currentSearchKey.isNullOrBlank() && rssFilterQuery.isBlank()) {
                        ::handleRssReorder
                    } else {
                        null
                    },
                    onOpenSource = { source ->
                        folderDesktopSources.firstOrNull { it.sourceUrl == source.id }
                            ?.let { item -> resolveFolderFullSource(item) { openRss(it) } }
                    },
                    // 长按订阅源（网格条目与文件夹面板成员）恢复原源列表菜单（编辑/置顶/登录/删除/禁用）
                    onLongPressSource = { source ->
                        folderDesktopSources.firstOrNull { it.sourceUrl == source.id }
                            ?.let(::showFolderRssSourceMenu)
                    },
                    // 长按即时气泡：长按立刻出现操作项，移动超过 slop 自动收起转拖拽
                    longPressActions = { item ->
                        when (item) {
                            is FolderDesktopItem.Folder -> {
                                if (groupingByType) {
                                    emptyList()
                                } else {
                                    listOf(
                                        FolderBubbleAction(getString(R.string.edit)) {
                                            showFolderEdit(item)
                                        },
                                        FolderBubbleAction(getString(R.string.folder_dissolve)) {
                                            dissolveRssFolder(item)
                                        }
                                    ) + if (FolderCoverSpecifiedPicker.canSpecify(AppConfig.isNightTheme)) {
                                        listOf(
                                            FolderBubbleAction(getString(R.string.folder_cover_specified_for_folder)) {
                                                FolderCoverSpecifiedPicker.show(
                                                    context = requireContext(),
                                                    isNight = AppConfig.isNightTheme,
                                                    folderKey = "rss:${item.groupKey}"
                                                ) { upFolderView() }
                                            }
                                        )
                                    } else {
                                        emptyList()
                                    } + listOf(
                                        FolderBubbleAction(getString(R.string.disable_source)) {
                                            batchDisableRssFolder(item)
                                        },
                                        FolderBubbleAction(getString(R.string.move_to_recycle_bin)) {
                                            batchRecycleRssFolder(item)
                                        },
                                        FolderBubbleAction(getString(R.string.delete), danger = true) {
                                            batchDeleteRssFolder(item)
                                        }
                                    )
                                }
                            }

                            is FolderDesktopItem.Source ->
                                folderDesktopSources.firstOrNull { it.sourceUrl == item.id }
                                    ?.let { buildFolderRssBubbleActions(it) }
                                    .orEmpty()
                        }
                    },
                    // 展开面板成员：携带父文件夹 key，用于在成员气泡首项追加「移出」；按类型虚拟分组不注入
                    folderMemberLongPressActions = { folderKey, source ->
                        folderDesktopSources.firstOrNull { it.sourceUrl == source.id }
                            ?.let { buildFolderRssBubbleActions(it, folderKey.takeIf { !groupingByType }) }
                            .orEmpty()
                    },
                    onEditFolder = editFolder,
                    onDrop = drop,
                    // 类型分组已改为原地展开面板（成员可排序）；此处仅保留旧列表入口作兜底，不再触发
                    onOpenFolder = if (groupingByType) {
                        { folder ->
                            onFolderClick(FolderItem(folder.groupKey, folder.label, true))
                        }
                    } else {
                        null
                    },
                    // 展开面板内保持源列表的 50dp 图标尺寸（不再放大成整格封面）
                    expandMemberStyle = FolderMemberStyle.Icon,
                    loading = folderLoading.value,
                    onPanelExpandedChange = ::setRssFolderPanelExpanded,
                    onFolderSearchSubmit = ::submitRssFolderSearch,
                    folderSearchHint = getString(R.string.search_rss_source),
                )
            }
        }
    }

    // D1: 初始化分组胶囊标签（复用 top_bar.primaryBar/tagsBar，走主题管理，无需手动配色）。
    // 每次进入经典形态重绑监听：classic/modern 共用顶栏 bar，需用当前模式监听覆盖，防 modern↔classic 切换后监听仍指向旧模式
    private fun initTabLayout() {
        binding.topBar.primaryBar.setOnTagClickListener(tagSelectedListener)
        binding.topBar.tagsBar.setOnTagClickListener(tagsSelectedListener)
    }

    // D1: 填充标签。D2: 按类型时显示类型标签，按分组时显示分组标签（tag 存类型/分组标识）
    private fun upTabLayout() {
        groupTagItems.clear()
        if (AppConfig.sourceGroupStyle == 1) {
            // D2: 按类型分组，标签显示类型名，tag 存类型索引
            groupTagItems.add(RoundedTagBarView.Item(getString(R.string.all_groups), tag = -1))
            groupTagItems.add(RoundedTagBarView.Item(getString(R.string.type_web), tag = 0))
            groupTagItems.add(RoundedTagBarView.Item(getString(R.string.type_image), tag = 1))
            groupTagItems.add(RoundedTagBarView.Item(getString(R.string.type_video), tag = 2))
            val selectedIndex = (currentType + 1).coerceIn(0, 3)
            binding.topBar.setPrimaryItems(groupTagItems, selectedIndex)
        } else {
            // 按分组
            groupTagItems.add(RoundedTagBarView.Item(getString(R.string.all_groups), tag = null))
            val noGroup = getString(R.string.no_group)
            groupTagItems.add(RoundedTagBarView.Item(noGroup, tag = noGroup))
            groups.forEach { group ->
                groupTagItems.add(RoundedTagBarView.Item(group, tag = group))
            }
            val selectedIndex = when (currentGroup) {
                null -> 0
                noGroup -> 1
                else -> 2 + groups.indexOf(currentGroup).coerceAtLeast(0)
            }
            binding.topBar.setPrimaryItems(groupTagItems, selectedIndex.coerceAtMost(groupTagItems.lastIndex))
        }
    }

    // D1: 统一应用视图（根据 isShowingFolder / isTagMode 控制显示）
    private fun applyView() {
        if (isShowingFolder) {
            // 分组模式：显示 Compose 文件夹目录（对齐书架文件夹样式），隐藏列表与顶栏标签
            binding.topBar.showTags(false)
            binding.topBar.setPrimaryItems(emptyList(), 0)
            binding.recyclerView.isGone = true
            // R17 订阅文件夹搜索：先清掉列表/现代形态残留的空态，再按当前过滤词重放
            binding.emptyState.gone()
            binding.folderComposeView.isVisible = true
            upFolderView()
            applyFolderSearch(rssFilterQuery)
        } else {
            // 列表视图（标签模式 或 列表平铺 或 文件夹点击后）
            binding.folderComposeView.isGone = true
            binding.recyclerView.isVisible = true
            if (isTagMode) {
                upTabLayout()
            } else {
                binding.topBar.showTags(false)
                binding.topBar.setPrimaryItems(emptyList(), 0)
            }
            applyListView()
            if (rssFilterQuery.isNotBlank() && classicBaseSources.isNotEmpty()) {
                applyClassicRssFilter()
            }
        }
        syncRssTopBarForFolderPanel()
    }

    // source-layout-deep-refactor 文件夹视图配置对话框（Compose 版，对齐书架布局弹框样式）
    private fun showFolderConfig() {
        val oldStyle = AppConfig.sourceGroupStyle
        showDialogFragment(
            SourceFolderConfigDialog.create(
                isBookSource = false,  // C-01 修复：订阅源用 rssSort
                onPreviewMarginChange = ::previewRssMargin,  // 滑条实时预览（rss-classic-layout-align）
                onConfigChanged = {
                    // D1: 配置变更后根据新配置重新应用视图
                    // D2: 分组样式变更时重置 currentType 和 currentGroup，避免旧状态残留
                    if (AppConfig.sourceGroupStyle != oldStyle) {
                        currentGroup = null
                        currentType = -1
                    }
                    val newIsFolder = isFolderViewMode  // sourceGroupStyle!=0 && sourceGroupMode==1
                    if (newIsFolder != isShowingFolder) {
                        isShowingFolder = newIsFolder
                    }
                    applyView()
                    if (isShowingFolder) {
                        upFolderView()
                    } else {
                        upRssFlowJob()
                    }
                    requireActivity().invalidateOptionsMenu()
                }
            )
        )
    }

    // F-P1-8 更新文件夹视图数据。D2: 按类型时显示类型文件夹
    private fun upFolderView() {
        // folder-compose-refactor: 同步更新 Compose 文件夹目录数据（View 版 folderAdapter 已清理）
        // rss-classic-layout-align：margin/列数同为 Compose State，此处重写才触发重组
        // （"文件夹间距不立即生效"根因：只写 AppConfig 不写 State，Compose 读到的仍是旧值）
        folderComposeMargin = AppConfig.sourceMargin
        folderComposeSpanCount = effectiveSpanCount()
        folderComposeMosaicSize = AppConfig.folderMosaicSize
        folderLoadJob?.cancel()
        folderLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val currentJob = coroutineContext[Job]
            // Rev3：进程内快照首帧——热返回/视图重建先用上一帧渲染（不出骨架），后台静默刷新覆盖
            if (folderDesktopItems.isEmpty()) {
                FolderDesktopSnapshotStore.get<RssSourceFolderItem>(
                    FolderDesktopSnapshotStore.KEY_RSS
                )?.takeIf { it.items.isNotEmpty() }?.let { snapshot ->
                    folderComposeCovers = snapshot.covers
                    folderDesktopSources = snapshot.sources
                    folderDesktopItemsAll = snapshot.items
                    applyFolderSearch(rssFilterQuery)
                    folderLoading.value = false
                }
            }
            // 仅无数据且无快照时展示骨架；已有数据刷新不闪骨架
            if (folderDesktopItems.isEmpty()) {
                folderLoading.value = true
            }
            try {
                // 轻量投影 + 分组封面并行拉取；分组/映射/图标绝对化下沉 Default（Rev3）
                val (covers, allSources) = coroutineScope {
                    val coversDeferred = async {
                        kotlin.runCatching { RssSourceKernel.groupCovers() }
                            .getOrDefault(emptyMap())
                    }
                    val sourcesDeferred = async {
                        kotlin.runCatching { RssSourceKernel.enabledFolderParts() }
                            .getOrDefault(emptyList())
                    }
                    coversDeferred.await() to sourcesDeferred.await()
                }
                val folderOrder = readRssFolderOrder()
                val byType = AppConfig.sourceGroupStyle == 1
                val typeLabels = Triple(
                    getString(R.string.type_web),
                    getString(R.string.type_image),
                    getString(R.string.type_video),
                )
                val built = withContext(Dispatchers.Default) {
                    buildFolderDesktopData(allSources, covers, byType, folderOrder, typeLabels)
                }
                if (!isAdded) return@launch
                folderComposeCovers = covers
                folderDesktopSources = allSources
                folderDesktopItemsAll = built
                folderFullSourceCache.clear()
                FolderDesktopSnapshotStore.put(
                    FolderDesktopSnapshotStore.KEY_RSS,
                    FolderDesktopSnapshot(built, allSources, covers),
                )
                applyFolderSearch(rssFilterQuery)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("订阅文件夹加载失败", e)
            } finally {
                // 仅最新任务可结束 loading，防止旧任务取消时把新任务的骨架关掉
                if (folderLoadJob === currentJob) {
                    folderLoading.value = false
                }
            }
        }
    }

    private fun initGroupData() {
        groupsFlowJob?.cancel()
        groupsFlowJob = viewLifecycleOwner.lifecycleScope.launch {
            appDb.rssSourceDao.flowEnabledGroups().catch {
                AppLog.put("订阅界面获取分组数据失败\n${it.localizedMessage}", it)
            }.flowWithLifecycleAndDatabaseChange(
                viewLifecycleOwner.lifecycle,
                Lifecycle.State.RESUMED,
                AppDatabase.RSS_SOURCE_TABLE_NAME
            ).conflate().collect { incoming ->
                val nextGroups = incoming.toCollection(linkedSetOf())
                val changed = nextGroups != groups
                groups = nextGroups
                // Rev3：首次发射仅建立基线，避免与初始 upFolderView 重复全量重建；
                // 后续真实分组变化仍刷新文件夹（不再用 drop(1) 以免生命周期重启丢首帧）
                if (!groupsFlowSeeded) {
                    groupsFlowSeeded = true
                    if (isTagMode) upTabLayout()
                } else if (isShowingFolder) {
                    if (changed) upFolderView()
                } else if (isTagMode) {
                    upTabLayout()  // D1: 标签模式下刷新 Tab
                }
            }
        }
    }

    private fun upRssFlowJob(searchKey: String? = null) {
        if (isShowingFolder) return
        rssFlowJob?.cancel()
        rssFlowJob = viewLifecycleOwner.lifecycleScope.launch {
            // F-01 修复：currentGroup + searchKey 组合查询（6 分支，解耦搜索框回填）
            val noGroup = getString(R.string.no_group)
            when {
                // D2: 按类型 + 有搜索词
                currentType >= 0 && !searchKey.isNullOrBlank() ->
                    appDb.rssSourceDao.flowByTypeSearch(currentType, searchKey)
                // D2: 按类型 + 无搜索词
                currentType >= 0 ->
                    appDb.rssSourceDao.flowByType(currentType)
                // 分支1: 未分组 + 无搜索词
                currentGroup == noGroup && searchKey.isNullOrBlank() ->
                    appDb.rssSourceDao.flowEnabledNoGroup()
                // 分支2: 未分组 + 有搜索词
                currentGroup == noGroup && !searchKey.isNullOrBlank() ->
                    appDb.rssSourceDao.flowNoGroupSearch(searchKey)
                // 分支3: 指定分组 + 有搜索词
                currentGroup != null && currentGroup != noGroup && !searchKey.isNullOrBlank() ->
                    appDb.rssSourceDao.flowGroupSearchExact(currentGroup!!, searchKey)
                // 分支4: 指定分组 + 无搜索词
                currentGroup != null && currentGroup != noGroup && searchKey.isNullOrBlank() ->
                    appDb.rssSourceDao.flowEnabledByGroup(currentGroup!!)
                // 分支5: 无分组 + 有搜索词
                currentGroup == null && !searchKey.isNullOrBlank() ->
                    appDb.rssSourceDao.flowEnabled(searchKey)
                // 分支6: 无分组 + 无搜索词（默认全部）
                else -> appDb.rssSourceDao.flowEnabled()
            }.flowWithLifecycleAndDatabaseChange(
                viewLifecycleOwner.lifecycle,
                Lifecycle.State.RESUMED,
                AppDatabase.RSS_SOURCE_TABLE_NAME
            ).catch {
                AppLog.put("订阅界面更新数据出错", it)
            }.flowOn(IO).collect { list ->
                val sorted = sortSources(list)
                // F28：源卡未读标记集合（一次性查询，避免逐项查询）；失败按「无未读」降级不阻断列表
                val unreadOrigins = kotlin.runCatching { appDb.rssArticleDao.getUnreadOrigins() }
                    .onFailure { AppLog.put("订阅源未读标记查询失败", it) }
                    .getOrDefault(emptyList()).toHashSet()
                adapter.unreadOrigins = unreadOrigins
                // R18.4：缓存排序后基表，过滤/标签切换均在此内存表上做，不再查库
                classicBaseSources = sorted
                applyClassicRssFilter()
            }
        }
    }

    // D1: 刷新二级源标签（当前分组的源快捷标签，对齐书架 tagsBar）；showTags(true) 使右侧向下箭头出现，点击箭头展开二级源标签
    // rss-folder-subtag-fix: 二级源标签仅在标签样式(isTagMode)下展示；文件夹样式点进文件夹后的列表视图不显示标签栏与右侧向下箭头
    private fun renderRssSecondaryTags(sources: List<RssSource>) {
        if (!isTagMode) {
            binding.topBar.showTags(false)
            return
        }
        rssTags.clear()
        if (sources.isEmpty()) {
            binding.topBar.showTags(false)
            return
        }
        rssTags.add(
            // F29：一级「全部」胶囊带当前筛选范围内的源数（规模信息前置到标签本身）
            RoundedTagBarView.Item(getString(R.string.rss_tag_all_count, sources.size), tag = null)
        )
        sources.forEach { src ->
            rssTags.add(RoundedTagBarView.Item(src.sourceName, tag = src.sourceName))
        }
        val selectedIdx = if (selectedRssTag == null) 0
        else sources.indexOfFirst { it.sourceName == selectedRssTag }
            .let { if (it < 0) 0 else it + 1 }
        binding.topBar.showTags(true)
        binding.topBar.tagsBar.submitItems(rssTags, selectedIdx.coerceAtMost(rssTags.lastIndex))
    }

    // D-2 修复：rssSort 配置驱动排序（0=手动/1=名称/2=启用/3=类型/4=分组/5=URL/6=更新时间），与管理页 RssSourceActivity 一致
    private fun sortSources(data: List<RssSource>): List<RssSource> {
        val sorted = when (AppConfig.rssSort) {
            1 -> data.sortedWith { o1, o2 -> o1.sourceName.cnCompare(o2.sourceName) }
            2 -> data.sortedByDescending { it.enabled }
            3 -> data.sortedBy { it.type }
            4 -> data.sortedBy { it.sourceGroup ?: "" }
            5 -> data.sortedBy { it.sourceUrl }
            6 -> data.sortedByDescending { it.lastUpdateTime }
            else -> data  // 0=手动，用 customOrder
        }
        return if (AppConfig.rssSortAscending) sorted else sorted.reversed()
    }

    // F-P1-8 文件夹点击回调：点击文件夹 → 临时切换到列表视图并按分组筛选
    // 注意：不持久化本次切换（保持用户偏好的视图模式），仅修改 isShowingFolder（运行时状态）
    // 这样再次进入或用户点击菜单"文件夹视图"时，仍会显示文件夹视图
    override fun onFolderClick(folder: FolderItem) {
        isShowingFolder = false
        applyView()  // D1: 统一应用视图（分组模式点击文件夹后进入列表）
        requireActivity().invalidateOptionsMenu()
        // D2: 按类型时设置 currentType，按分组时设置 currentGroup
        if (AppConfig.sourceGroupStyle == 1) {
            currentType = when (folder.groupKey) {
                SourceGroupCover.KEY_TYPE_WEB -> 0
                SourceGroupCover.KEY_TYPE_IMAGE -> 1
                SourceGroupCover.KEY_TYPE_VIDEO -> 2
                else -> -1  // all_groups
            }
            currentGroup = null
        } else {
            currentType = -1
            currentGroup = when (folder.groupKey) {
                SourceGroupCover.KEY_ALL_GROUPS -> null
                SourceGroupCover.KEY_NO_GROUP -> getString(R.string.no_group)
                else -> folder.groupKey
            }
        }
        upRssFlowJob()  // 直接触发查询
    }

    override fun onFolderSelectImage(folder: FolderItem) {
        // 经典订阅桌面：长按文件夹不动松手 → 编辑弹框（封面 + 名称 + 删除）。
        // 虚拟分组（全部/未分组/按类型）不进入编辑。
        if (folder.isSpecial) return
        showFolderEdit(
            FolderDesktopItem.Folder(
                groupKey = folder.groupKey,
                label = folder.groupLabel,
                members = emptyList(),
                customCover = folderComposeCovers[folder.groupKey],
            )
        )
    }

    /**
     * 纯数据构建（可在 Default 线程调用）：只读入参、产出新列表，不写 Fragment 状态。
     * Rev3：主线程只负责取文案标签与写状态，避免 5000+ 源分组/排序阻塞 UI。
     */
    private fun buildFolderDesktopData(
        allSources: List<RssSourceFolderItem>,
        covers: Map<String, String?>,
        byType: Boolean,
        folderOrder: List<String>,
        typeLabels: Triple<String, String, String>,
    ): List<FolderDesktopItem> {
        if (byType) {
            // 按类型：类型不是用户分组 ⇒ 仅作视觉文件夹，禁止拖拽/编辑（见 initFolderComposeView）
            return listOf(
                Triple(SourceGroupCover.KEY_TYPE_WEB, typeLabels.first, 0),
                Triple(SourceGroupCover.KEY_TYPE_IMAGE, typeLabels.second, 1),
                Triple(SourceGroupCover.KEY_TYPE_VIDEO, typeLabels.third, 2),
            ).map { (key, label, type) ->
                FolderDesktopItem.Folder(
                    groupKey = key,
                    label = label,
                    members = allSources.filter { it.type == type }.map { source ->
                        FolderMosaicItem(
                            key = source.sourceUrl,
                            icon = source.getAbsoluteIcon(),
                            tileText = source.sourceName,
                        )
                    },
                    customCover = covers[key],
                )
            }
        }
        val grouped = LinkedHashMap<String, MutableList<RssSourceFolderItem>>()
        val ungrouped = mutableListOf<RssSourceFolderItem>()
        allSources.forEach { source ->
            // 组标签去重：避免历史重复标签让同一源在同一文件夹出现两次（LazyGrid 重复 key 崩溃）
            val tags = source.sourceGroup?.splitNotBlank(",")?.filter { it.isNotBlank() }?.distinct()
                .orEmpty()
            if (tags.isEmpty()) {
                ungrouped.add(source)
            } else {
                tags.forEach { tag -> grouped.getOrPut(tag) { mutableListOf() }.add(source) }
            }
        }
        val folders = grouped.map { (group, list) ->
            FolderDesktopItem.Folder(
                groupKey = group,
                label = group,
                members = list.distinctBy { it.sourceUrl }.map { source ->
                    FolderMosaicItem(
                        key = source.sourceUrl,
                        icon = source.getAbsoluteIcon(),
                        tileText = source.sourceName,
                    )
                },
                customCover = covers[group],
            )
        }
        val scattered = ungrouped.distinctBy { it.sourceUrl }.map { source ->
            FolderDesktopItem.Source(
                id = source.sourceUrl,
                label = source.sourceName,
                icon = source.getAbsoluteIcon(),
                tileText = source.sourceName,
            )
        }
        // 文件夹自身顺序：按存储顺序排列，未记录的新分组追加末尾（保持首现顺序）
        val orderedFolders = if (folderOrder.isEmpty()) folders else {
            val indexMap = folderOrder.withIndex().associate { it.value to it.index }
            folders.sortedBy { indexMap[it.groupKey] ?: Int.MAX_VALUE }
        }
        return orderedFolders + scattered
    }

    /**
     * 读取订阅文件夹自身顺序（groupKey 列表）；无记录返回空表。
     *
     * 经 `AppSettingsKernel.folderOrderGet` 读取内部偏好：排序键不在 Web/MCP 白名单，
     * 不能走 `prefsGet`（会被静默忽略）；UI 也不直连偏好（门禁 G-77）。
     */
    private fun readRssFolderOrder(): List<String> =
        io.legado.app.service.kernel.AppSettingsKernel.folderOrderGet(PreferKey.rssFolderOrder)

    /** 文件夹换位：更新顺序存储后重建网格。 */
    private fun reorderRssFolder(
        request: FolderReorderRequest,
        onUndoReady: (undo: (() -> Unit)?) -> Unit,
    ) {
        val fromKey = request.fromKey.removePrefix("folder:")
        val toKey = request.toKey.removePrefix("folder:")
        viewLifecycleOwner.lifecycleScope.launch {
            // 现存文件夹顺序 + 已存储顺序合并：新建分组尚未记录时也能参与换位
            val displayed = folderDesktopItems.filterIsInstance<FolderDesktopItem.Folder>()
                .map { it.groupKey }
            val previousStored = readRssFolderOrder()
            val stored = previousStored.filter { it in displayed }
            val current = stored + displayed.filter { it !in stored }
            val moved = reorderByKey(current, fromKey, toKey, request.after) { it }
            if (moved == null) {
                onUndoReady(null)
                return@launch
            }
            io.legado.app.service.kernel.AppSettingsKernel.folderOrderSave(
                PreferKey.rssFolderOrder,
                moved,
            )
            onUndoReady {
                viewLifecycleOwner.lifecycleScope.launch {
                    // 全量还原：写回换位前的顺序（原本无记录则还原为空 = 首现顺序）
                    io.legado.app.service.kernel.AppSettingsKernel.folderOrderSave(
                        PreferKey.rssFolderOrder,
                        previousStored,
                    )
                    upFolderView()
                }
            }
            upFolderView()
        }
    }

    /** 顶层级条目排序（散落源）：重排 customOrder 后重建网格；写入前快照旧顺序用于撤销。 */
    private fun handleRssReorder(
        request: FolderReorderRequest,
        onUndoReady: (undo: (() -> Unit)?) -> Unit,
    ) {
        if (request.isFolder) {
            reorderRssFolder(request, onUndoReady)
            return
        }
        val fromId = request.fromKey.removePrefix("source:")
        val toId = request.toKey.removePrefix("source:")
        viewLifecycleOwner.lifecycleScope.launch {
            // 用全量源（含禁用）重排，避免只重排可见源导致序号冲突
            val ordered = kotlin.runCatching { RssSourceKernel.sources() }
                .getOrDefault(emptyList())
                .sortedBy { it.customOrder }
            val previous = ordered.associate { it.sourceUrl to it.customOrder }
            val moved = reorderByKey(ordered, fromId, toId, request.after) { it.sourceUrl }
            if (moved == null) {
                onUndoReady(null)
                return@launch
            }
            kotlin.runCatching { RssSourceKernel.upOrderSources(moved) }
            onUndoReady {
                viewLifecycleOwner.lifecycleScope.launch {
                    RssSourceKernel.restoreSourceOrders(previous)
                    upFolderView()
                }
            }
            if (!isAdded) return@launch
            upFolderView()
        }
    }

    private fun showFolderEdit(folder: FolderDesktopItem.Folder) {
        val dialog = RssFolderEditDialog(
            FolderItem(folder.groupKey, folder.label, false),
            folder.customCover,
        )
        dialog.onSave = { newName, coverPath ->
            viewLifecycleOwner.lifecycleScope.launch {
                val renamed = newName != folder.groupKey
                if (renamed) {
                    RssSourceKernel.renameGroupWithCover(folder.groupKey, newName)
                }
                val finalKey = if (renamed) newName else folder.groupKey
                RssSourceKernel.setGroupCover(finalKey, coverPath)
                upFolderView()
            }
        }
        dialog.onDelete = {
            viewLifecycleOwner.lifecycleScope.launch {
                RssSourceKernel.dissolveGroup(folder.groupKey)
                upFolderView()
            }
        }
        showDialogFragment(dialog)
    }

    /** 文件夹长按「解散」：二次确认后把当前分组从全部成员的分组字段中精确移除（保留其它分组，源保留）。 */
    private fun dissolveRssFolder(folder: FolderDesktopItem.Folder) {
        viewLifecycleOwner.lifecycleScope.launch {
            val members = kotlin.runCatching {
                RssSourceKernel.exactSourcesInGroup(folder.groupKey)
            }.getOrDefault(emptyList())
            if (members.isEmpty()) return@launch
            showComposeConfirmDialog(
                title = getString(R.string.folder_dissolve),
                message = getString(R.string.folder_dissolve_msg, folder.label, members.size),
                positiveText = getString(R.string.yes),
                negativeText = getString(R.string.no),
                onPositive = {
                    viewLifecycleOwner.lifecycleScope.launch {
                        kotlin.runCatching { RssSourceKernel.dissolveGroup(folder.groupKey) }
                        refreshFolderAfterMutation()
                        toastOnUi(getString(R.string.folder_dissolve_done, folder.label))
                    }
                }
            )
        }
    }

    /** 批量/成员动作后刷新文件夹数据（文件夹仅在分组集合变化时自动重建，写源动作必须显式刷新兜底）。 */
    private fun refreshFolderAfterMutation() {
        if (isShowingFolder) upFolderView()
    }

    /** 文件夹长按「禁用」：把精确归属该分组的全部源置为禁用，成功 Toast 计数。 */
    private fun batchDisableRssFolder(folder: FolderDesktopItem.Folder) {
        viewLifecycleOwner.lifecycleScope.launch {
            val members = kotlin.runCatching {
                RssSourceKernel.exactSourcesInGroup(folder.groupKey)
            }.getOrDefault(emptyList())
            if (members.isEmpty()) return@launch
            val count = RssSourceKernel.setEnabled(members.map { it.sourceUrl }, false)
            refreshFolderAfterMutation()
            toastOnUi(getString(R.string.folder_batch_disabled, count))
        }
    }

    /** 文件夹长按「移入回收站」：二次确认后强制回收精确归属的全部源。 */
    private fun batchRecycleRssFolder(folder: FolderDesktopItem.Folder) {
        viewLifecycleOwner.lifecycleScope.launch {
            val members = kotlin.runCatching {
                RssSourceKernel.exactSourcesInGroup(folder.groupKey)
            }.getOrDefault(emptyList())
            if (members.isEmpty()) return@launch
            showComposeConfirmDialog(
                title = getString(R.string.draw),
                message = getString(R.string.folder_batch_recycle_msg, folder.label, members.size),
                positiveText = getString(R.string.yes),
                negativeText = getString(R.string.no),
                onPositive = {
                    viewLifecycleOwner.lifecycleScope.launch {
                        RssSourceKernel.moveSourcesToRecycleBin(members)
                        refreshFolderAfterMutation()
                    }
                }
            )
        }
    }

    /** 文件夹长按「删除」：二次确认后批量删除精确归属的全部源（遵循全局回收站开关）。 */
    private fun batchDeleteRssFolder(folder: FolderDesktopItem.Folder) {
        viewLifecycleOwner.lifecycleScope.launch {
            val members = kotlin.runCatching {
                RssSourceKernel.exactSourcesInGroup(folder.groupKey)
            }.getOrDefault(emptyList())
            if (members.isEmpty()) return@launch
            showComposeConfirmDialog(
                title = getString(R.string.draw),
                message = getString(R.string.folder_batch_delete_msg, folder.label, members.size),
                positiveText = getString(R.string.yes),
                negativeText = getString(R.string.no),
                dangerPositive = true,
                onPositive = {
                    viewLifecycleOwner.lifecycleScope.launch {
                        RssSourceKernel.deleteSources(members)
                        refreshFolderAfterMutation()
                    }
                }
            )
        }
    }

    /**
     * 文件夹内订阅源长按菜单：复刻原源列表长按（R.menu.rss_main_item）——
     * 编辑 / 置顶 / 登录（有登录 URL 时）/ 删除 / 禁用。
     */
    private fun showFolderRssSourceMenu(item: RssSourceFolderItem) {
        // Compose 网格没有 anchor View，复用原菜单资源的文案 + 项目统一的 Compose 动作列表。
        // 菜单标签用轻量投影即时渲染，具体动作按需异步取完整实体（ADR-09）。
        val entries = folderRssMenuEntries(item.loginUrl)
        showComposeActionListDialog(
            title = item.sourceName,
            labels = entries.map { it.title.toString() },
            dangerIndices = entries.indices
                .filter { entries[it].itemId == R.id.menu_del }
                .toSet(),
            onSelected = { index ->
                val itemId = entries.getOrNull(index)?.itemId
                resolveFolderFullSource(item) { full -> dispatchFolderRssMenu(full, itemId) }
            },
        )
    }

    /**
     * 长按即时气泡：与 [showFolderRssSourceMenu] 同源动作（编辑/置顶/登录/删除/禁用）。
     * 文件夹展开面板内的成员传入 [folderKey] 时，在首项追加「移出」（仅退出当前文件夹分组）。
     */
    private fun buildFolderRssBubbleActions(
        item: RssSourceFolderItem,
        folderKey: String? = null,
    ): List<FolderBubbleAction> = buildList {
        if (folderKey != null) {
            add(
                FolderBubbleAction(getString(R.string.folder_remove_from_folder)) {
                    removeSourceFromFolder(item.sourceUrl, folderKey)
                }
            )
        }
        folderRssMenuEntries(item.loginUrl).forEach { entry ->
            add(
                FolderBubbleAction(
                    label = entry.title.toString(),
                    danger = entry.itemId == R.id.menu_del,
                ) { resolveFolderFullSource(item) { full -> dispatchFolderRssMenu(full, entry.itemId) } }
            )
        }
    }

    /** 文件夹成员长按「移出」：仅移除当前文件夹分组标签，保留其它分组。 */
    private fun removeSourceFromFolder(sourceUrl: String, folderKey: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = kotlin.runCatching {
                RssSourceKernel.removeSourceFromGroup(sourceUrl, folderKey)
            }.getOrDefault(false)
            if (!ok) return@launch
            refreshFolderAfterMutation()
            toastOnUi(getString(R.string.folder_remove_from_folder_done, folderKey))
        }
    }

    private fun folderRssMenuEntries(loginUrl: String?): List<android.view.MenuItem> {
        val menu = android.widget.PopupMenu(requireContext(), null)
        menu.menuInflater.inflate(R.menu.rss_main_item, menu.menu)
        return (0 until menu.menu.size())
            .map { menu.menu.getItem(it) }
            .filter { it.itemId != R.id.menu_login || !loginUrl.isNullOrBlank() }
    }

    /** 轻量投影按需解析完整订阅源实体（会话级缓存；文件夹刷新后清空防陈旧）。 */
    private fun resolveFolderFullSource(item: RssSourceFolderItem, action: (RssSource) -> Unit) {
        folderFullSourceCache[item.sourceUrl]?.let {
            action(it)
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val full = kotlin.runCatching { RssSourceKernel.source(item.sourceUrl) }
                .getOrNull() ?: return@launch
            folderFullSourceCache[item.sourceUrl] = full
            action(full)
        }
    }

    private fun dispatchFolderRssMenu(rssSource: RssSource, itemId: Int?) {
        when (itemId) {
            R.id.menu_edit -> edit(rssSource)
            R.id.menu_top -> toTop(rssSource)
            R.id.menu_login -> login(rssSource)
            R.id.menu_move_recycle -> moveToRecycleBin(rssSource)
            R.id.menu_del -> del(rssSource)
            R.id.menu_disable -> disable(rssSource)
            else -> Unit
        }
    }

    private fun onFolderDrop(
        operation: FolderDropOperation,
        onUndoReady: (undo: (() -> Unit)?) -> Unit,
    ) {
        val sources = folderDesktopSources
        val covers = folderComposeCovers
        viewLifecycleOwner.lifecycleScope.launch {
            // 写库前快照原始分组串（撤销按原样回滚，保留多分组事实；合并取库内全量含禁用源）
            val preGroups: Map<String, String?> = when (operation) {
                is FolderDropOperation.Move ->
                    mapOf(operation.sourceId to sources.firstOrNull {
                        it.sourceUrl == operation.sourceId
                    }?.sourceGroup)
                is FolderDropOperation.CreateFolder ->
                    mapOf(
                        operation.aId to sources.firstOrNull {
                            it.sourceUrl == operation.aId
                        }?.sourceGroup,
                        operation.bId to sources.firstOrNull {
                            it.sourceUrl == operation.bId
                        }?.sourceGroup,
                    )
                is FolderDropOperation.Merge ->
                    RssSourceKernel.sourcesByGroup(operation.fromKey)
                        .associate { it.sourceUrl to it.sourceGroup }
            }
            var createdName: String? = null
            val ok = when (operation) {
                is FolderDropOperation.Move ->
                    RssSourceKernel.moveSourceToGroup(operation.sourceId, operation.targetFolderKey)
                is FolderDropOperation.CreateFolder -> {
                    val name = FolderGrouping.uniqueFolderName(
                        groups.toList(),
                        getString(R.string.folder_auto_name_prefix),
                    )
                    createdName = name
                    RssSourceKernel.createGroupWithSources(name, operation.aId, operation.bId)
                }
                is FolderDropOperation.Merge ->
                    RssSourceKernel.mergeGroupInto(operation.fromKey, operation.toKey)
            }
            if (ok) {
                val undo: (() -> Unit)? = {
                    viewLifecycleOwner.lifecycleScope.launch {
                        RssSourceKernel.restoreSourceGroups(preGroups)
                        when (operation) {
                            is FolderDropOperation.CreateFolder -> {
                                createdName?.let { RssSourceKernel.deleteGroup(it) }
                            }
                            is FolderDropOperation.Merge -> {
                                RssSourceKernel.setGroupCover(
                                    operation.fromKey, covers[operation.fromKey]
                                )
                                RssSourceKernel.setGroupCover(
                                    operation.toKey, covers[operation.toKey]
                                )
                            }
                            is FolderDropOperation.Move -> Unit
                        }
                        upFolderView()
                    }
                }
                onUndoReady(undo)
                upFolderView()
            } else {
                onUndoReady(null)
                toastOnUi(getString(R.string.folder_drag_hint))
            }
        }
    }

    override fun onFolderRestoreCover(folder: FolderItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            kotlin.runCatching {
                RssSourceKernel.setGroupCover(folder.groupKey, null)
                folderComposeCovers = folderComposeCovers + (folder.groupKey to null)
            }.onFailure {
                appCtx.toastOnUi(it.localizedMessage)
            }
        }
    }

    override fun openRss(rssSource: RssSource) {
        openRssLegacy(rssSource)
    }

    // 旧打开方式：单源 → getSingleUrl 直读/外链；多源 → RssSortActivity 分类列表 或 ReadRssActivity 直读
    private fun openRssLegacy(rssSource: RssSource) {
        if (rssSource.singleUrl) {
            viewModel.getSingleUrl(rssSource) { url ->
                if (url.startsWith("http", true)) {
                    ReadRssActivity.start(
                        requireContext(),
                        true,
                        rssSource.sourceUrl,
                        rssSource.sourceName,
                        url
                    )
                } else {
                    context?.openUrl(url)
                }
            }
        } else {
            viewModel.launchRssWithHtml(rssSource, {
                startActivity<RssSortActivity> {
                    putExtra("sourceUrl", rssSource.sourceUrl)
                }
            }) { html ->
                ReadRssActivity.start(
                    requireContext(),
                    true,
                    rssSource.sourceUrl,
                    rssSource.sourceName,
                    startHtml = html
                )
            }
        }
    }

    override fun toTop(rssSource: RssSource) {
        viewLifecycleOwner.lifecycleScope.launch {
            // 置顶会改 customOrder（文件夹成员按 customOrder 升序），写库完成后刷新才能看到新顺序
            kotlin.runCatching { RssSourceKernel.moveToTop(rssSource.sourceUrl) }
                .onFailure { toastOnUi(it.localizedMessage ?: "") }
            refreshFolderAfterMutation()
        }
    }

    override fun login(rssSource: RssSource) {
        // 登录可能改变登录态/分组字段，返回时刷新文件夹
        folderRefreshPending = true
        startActivity<SourceLoginActivity> {
            putExtra("type", "rssSource")
            putExtra("key", rssSource.sourceUrl)
        }
    }

    override fun edit(rssSource: RssSource) {
        // 编辑保存可能改名称/图标/分组，返回时刷新文件夹
        folderRefreshPending = true
        startActivity<RssSourceEditActivity> {
            putExtra("sourceUrl", rssSource.sourceUrl)
        }
    }

    override fun del(rssSource: RssSource) {
        showComposeConfirmDialog(
            title = getString(R.string.draw),
            message = getString(R.string.sure_del) + "\n" + rssSource.sourceName,
            positiveText = getString(R.string.yes),
            negativeText = getString(R.string.no),
            dangerPositive = true,
            onPositive = {
                viewLifecycleOwner.lifecycleScope.launch {
                    // 删除=彻底删除（不入回收站）；挂起完成后再刷新，避免读到写前旧数据
                    kotlin.runCatching {
                        RssSourceKernel.deleteSources(listOf(rssSource))
                    }.onFailure { toastOnUi(it.localizedMessage ?: "") }
                    refreshFolderAfterMutation()
                }
            }
        )
    }

    override fun moveToRecycleBin(rssSource: RssSource) {
        showComposeConfirmDialog(
            title = getString(R.string.draw),
            message = getString(R.string.move_to_recycle_bin_msg) + "\n" + rssSource.sourceName,
            positiveText = getString(R.string.yes),
            negativeText = getString(R.string.no),
            onPositive = {
                viewLifecycleOwner.lifecycleScope.launch {
                    // 显式移入：强制入库后删除主表；挂起完成后再刷新文件夹
                    kotlin.runCatching {
                        RssSourceKernel.moveSourcesToRecycleBin(listOf(rssSource))
                    }.onFailure { toastOnUi(it.localizedMessage ?: "") }
                    refreshFolderAfterMutation()
                }
            }
        )
    }

    override fun disable(rssSource: RssSource) {
        viewLifecycleOwner.lifecycleScope.launch {
            kotlin.runCatching {
                RssSourceKernel.setEnabled(listOf(rssSource.sourceUrl), false)
            }.onFailure { toastOnUi(it.localizedMessage ?: "") }
            refreshFolderAfterMutation()
        }
    }
}

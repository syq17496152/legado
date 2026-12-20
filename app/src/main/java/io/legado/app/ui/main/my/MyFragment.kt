package io.legado.app.ui.main.my

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material.icons.Icons
import androidx.core.view.isVisible
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.lifecycleScope
import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.base.BaseFragment
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.databinding.FragmentMyConfigBinding
import io.legado.app.service.WebService
import io.legado.app.ui.about.ReadRecordStatsActivity
import io.legado.app.ui.book.source.manage.BookSourceActivity
import io.legado.app.ui.main.MainActivity
import io.legado.app.ui.main.MainFragmentInterface
import io.legado.app.ui.rss.source.manage.RssSourceActivity
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.data.appDb
import io.legado.app.help.source.SourceRecycleBinHelp
import io.legado.app.ui.widget.MainTopBarView
import io.legado.app.utils.applyStatusBarPadding
import io.legado.app.ui.widget.components.MetricItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.LogUtils

class MyFragment() : BaseFragment(R.layout.fragment_my_config),
    MainFragmentInterface,
    SharedPreferences.OnSharedPreferenceChangeListener {

    constructor(position: Int) : this() {
        arguments = Bundle().apply {
            putInt("position", position)
        }
    }

    override val position: Int? get() = arguments?.getInt("position")

    private val binding by viewBinding(FragmentMyConfigBinding::bind)
    private val webServiceState = mutableStateOf(
        MyWebServiceUiState(checked = false, summary = "")
    )
    private val metricItemsState = mutableStateOf(emptyList<MetricItem>())
    private val sections by lazy(LazyThreadSafetyMode.NONE) { buildSettingsSections(requireContext()) }
    /** Rev3：子搜索项含偏好 XML 解析，改为后台预构建 State，避免首帧组合阻塞主线程。 */
    private var subSearchItems by mutableStateOf<List<MySettingsSubSearchItem>>(emptyList())

    private var contentInitialized = false

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        requireContext().putPrefBoolean(PreferKey.webService, WebService.isRun)
        initTopBar()
        // R20.2②：首屏 4 Tab 懒加载 —— Compose 内容挂载延后到本页首次 onResume，
        // 非当前 Tab 不参与冷启动首帧前的组合。
        if (isResumed) initContentOnce()
    }

    private fun initContentOnce() {
        if (contentInitialized) return
        contentInitialized = true
        // Rev3：首帧即用 `--` 占位指标渲染头部，数据回填原地替换数字，避免布局跳动
        if (metricItemsState.value.isEmpty()) {
            metricItemsState.value = buildPlaceholderItems(requireContext())
        }
        installComposeContent()
        updateSettingsState()
        // 子搜索项（含偏好 XML 解析）后台预构建，不阻塞首帧组合
        viewLifecycleOwner.lifecycleScope.launch {
            val context = requireContext()
            val built = withContext(Dispatchers.Default) {
                buildSettingsSubSearchItems(context)
            }
            if (isAdded) subSearchItems = built
        }
    }

    // 顶栏组件归一（用户裁决）：与其他三大栏同一 MainTopBarView 组件（Mode.MY），替换 W2.4 的
    // GlassTopAppBar Compose 顶栏——单源尺寸对齐只统一了观感参数，组件与行为（壁纸层/标题交互/
    // 布局结构）仍双轨，现回同一组件彻底归一
    private fun initTopBar() {
        binding.topBar.applyStatusBarPadding(withInitialPadding = true)
        binding.topBar.setMode(MainTopBarView.Mode.MY)
        binding.topBar.setTitle(getString(R.string.my))
        binding.topBar.setSearchEntryVisible(false)
        binding.topBar.searchButton.setOnClickListener {
            SettingsSearchActivity.start(requireContext())
        }
        // topbar-icon-semantics-fix 3.4：帮助为一级问号图标（走 actionsBar 插槽统一染色与风格）
        // AD-15：改为打开「帮助索引」（22 篇目录），不再只开 appHelp 单篇
        binding.topBar.addActionButton(R.drawable.ic_help, R.string.help) { HelpIndexDialog.show(this) }
        binding.topBar.moreButton.isVisible = false
    }

    override fun observeLiveBus() {
        observeEventSticky<String>(EventBus.WEB_SERVICE) {
            updateWebServiceState()
        }
    }

    override fun onResume() {
        super.onResume()
        initContentOnce()
        requireContext().defaultSharedPreferences.registerOnSharedPreferenceChangeListener(this)
        updateSettingsState()
        // F26（M4 我的页优化）：恢复头部资产概览——2026-08-22 用户反馈隐藏的四框统计现按
        // 「头像 + 名称/版本 + ≤4 枚指标胶囊」形态回归；每次可见时刷新，随书源/订阅源增删自然更新
        loadMetrics()
    }

    override fun onPause() {
        requireContext().defaultSharedPreferences.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            PreferKey.webService -> {
                if (requireContext().getPrefBoolean(PreferKey.webService)) {
                    WebService.start(requireContext())
                } else {
                    WebService.stop(requireContext())
                }
                updateWebServiceState()
            }

            PreferKey.themeMode -> Unit

            "recordLog" -> LogUtils.upLevel()
        }
    }

    // my-compose-full W2.4 演进：顶栏已归还 MainTopBarView（与其他三大栏同组件），本宿主仅承载
    // 内容区 MySettingsScreen；路由逻辑零改动：onRowClick → handleSettingsRowClick
    private fun installComposeContent() {
        binding.composeHost.setContent {
            io.legado.app.help.perf.StartupTrace.mark("compose.my")
            // 宿主主题作用域前置（G-37 / 铁律 S1）：内容根必须包 `LegadoTheme`
            LegadoTheme {
                // 回收站条目数：Room Flow 订阅（查询在 IO 线程，不在主线程查库），增删回收项自动刷新
                val recycleBinCount by remember { SourceRecycleBinHelp.countFlow() }
                    .collectAsState(initial = 0)
                MySettingsScreen(
                    sections = sections,
                    subSearchItems = subSearchItems,
                    searchQuery = "",
                    metrics = metricItemsState.value,
                    recycleBinCount = recycleBinCount,
                    // F26：身份行用真实品牌名 + 版本号（本地账户无登录态，不写「已登录设备」类不实文案）
                    profileName = getString(R.string.app_name),
                    profileSubtitle = "${getString(R.string.version)} ${AppConst.appInfo.versionName}",
                    webServiceState = webServiceState.value,
                    onWebServiceCheckedChange = {
                        (activity as? AppCompatActivity)?.setWebServiceEnabled(it) { webServiceState.value = it }
                    },
                    onWebServiceClick = {
                        (activity as? AppCompatActivity)?.handleWebServiceClick { webServiceState.value = it }
                    },
                    onRowClick = { key, searchTarget ->
                        activity?.handleSettingsRowClick(key, searchTarget)
                    }
                )
            }
        }
    }

    private fun updateSettingsState() {
        updateWebServiceState()
    }

    private fun updateWebServiceState() {
        webServiceState.value = requireContext().webServiceUiState()
    }

    private fun loadMetrics() {
        viewLifecycleOwner.lifecycleScope.launch {
            val context = requireContext()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val shelfCount = io.legado.app.service.kernel.BookshelfKernel.shelfCount()
                    val sourceCount = appDb.bookSourceDao.allCount()
                    val rssCount = appDb.rssSourceDao.size
                    val totalReadMs = appDb.readRecordDao.allTime
                    buildMetricItems(context, shelfCount, sourceCount, rssCount, totalReadMs)
                }
            }
            // 头部指标为空会让「资产概览」整块消失（静默降级），失败原因必须可回溯
            result.exceptionOrNull()?.let {
                AppLog.putDebugWithTag(
                    "MyProfileHeader",
                    "头部指标加载失败: ${it.javaClass.name} / ${it.localizedMessage}",
                    it,
                    AppLog.Level.ERROR
                )
            }
            // AD-02（1.6）：失败时显示 "--" 占位，不再整块静默消失（占位仍保留跳转 onClick）
            metricItemsState.value = result.getOrNull() ?: buildPlaceholderItems(context)
        }
    }

    private fun buildMetricItems(
        context: Context,
        shelfCount: Int,
        sourceCount: Int,
        rssCount: Int,
        totalReadMs: Long
    ): List<MetricItem> {
        val readHours = if (totalReadMs > 0) {
            "%.1f".format(totalReadMs / 3600_000f).trimEnd('0').trimEnd('.')
        } else {
            "0"
        }
        return listOf(
            MetricItem(
                label = context.getString(R.string.my_metric_shelf),
                value = shelfCount.toString(),
                icon = Icons.Filled.MenuBook,
                onClick = { openMetric(context, MetricNavKey.SHELF) }
            ),
            MetricItem(
                label = context.getString(R.string.my_metric_book_source),
                value = sourceCount.toString(),
                icon = Icons.Filled.Collections,
                onClick = { openMetric(context, MetricNavKey.BOOK_SOURCE) }
            ),
            MetricItem(
                label = context.getString(R.string.my_metric_rss_source),
                value = rssCount.toString(),
                icon = Icons.Filled.Subscriptions,
                onClick = { openMetric(context, MetricNavKey.RSS_SOURCE) }
            ),
            MetricItem(
                label = context.getString(R.string.my_metric_read_time),
                value = "$readHours${context.getString(R.string.unit_hour)}",
                icon = Icons.Filled.Schedule,
                onClick = { openMetric(context, MetricNavKey.READ_RECORD) }
            )
        )
    }

    /** 指标点击分发：与 [metricTargetClassName] 共享同一组 [MetricNavKey] 常量，防止 key 漂移。 */
    private fun openMetric(context: Context, key: String) {
        when (key) {
            MetricNavKey.SHELF -> MainActivity.openBookshelf(context)
            MetricNavKey.BOOK_SOURCE -> context.startActivity<BookSourceActivity>()
            MetricNavKey.RSS_SOURCE -> context.startActivity<RssSourceActivity>()
            MetricNavKey.READ_RECORD -> context.startActivity<ReadRecordStatsActivity>()
        }
    }

    /** 指标加载失败占位：保留四枚指标壳（"--"）与跳转，避免「资产概览」整块消失。 */
    private fun buildPlaceholderItems(context: Context): List<MetricItem> {
        return listOf(
            placeholderItem(context, R.string.my_metric_shelf, Icons.Filled.MenuBook, MetricNavKey.SHELF),
            placeholderItem(context, R.string.my_metric_book_source, Icons.Filled.Collections, MetricNavKey.BOOK_SOURCE),
            placeholderItem(context, R.string.my_metric_rss_source, Icons.Filled.Subscriptions, MetricNavKey.RSS_SOURCE),
            placeholderItem(context, R.string.my_metric_read_time, Icons.Filled.Schedule, MetricNavKey.READ_RECORD)
        )
    }

    private fun placeholderItem(
        context: Context,
        @StringRes labelRes: Int,
        icon: ImageVector,
        key: String
    ): MetricItem {
        return MetricItem(
            label = context.getString(labelRes),
            value = "--",
            icon = icon,
            onClick = { openMetric(context, key) }
        )
    }
}

/** 我的页四指标 key（与 buildMetricItems 注入顺序一致）。 */
internal object MetricNavKey {
    const val SHELF = "shelf"
    const val BOOK_SOURCE = "book_source"
    const val RSS_SOURCE = "rss_source"
    const val READ_RECORD = "read_record"
}

/**
 * 指标 key → 跳转目标类名的纯映射（供 MetricNavigationTest 锁定四个目标；非法 key 返回 null）。
 * 目标：书架 / 书源管理 / 订阅源管理 / 阅读统计（累计阅读指标与「阅读记录」入口一致）。
 */
internal fun metricTargetClassName(key: String): String? = when (key) {
    MetricNavKey.SHELF -> MainActivity::class.java.name
    MetricNavKey.BOOK_SOURCE -> BookSourceActivity::class.java.name
    MetricNavKey.RSS_SOURCE -> RssSourceActivity::class.java.name
    MetricNavKey.READ_RECORD -> ReadRecordStatsActivity::class.java.name
    else -> null
}
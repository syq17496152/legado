package io.legado.app.tv.ui

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.tv.TvChannel
import io.legado.app.model.tv.TvChannelStore
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.service.WebService
import io.legado.app.service.kernel.BookSourceKernel
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.tv.data.TvBookDetail
import io.legado.app.tv.data.TvDetailKernel
import io.legado.app.tv.data.TvEpisode
import io.legado.app.tv.data.TvHomeKernel
import io.legado.app.tv.data.TvSourceKernel
import io.legado.app.tv.search.TvSearchHistory
import io.legado.app.tv.search.TvSearchKernel
import io.legado.app.tv.search.TvSearchSessionHub
import io.legado.app.tv.ui.category.TvCategoryPage
import io.legado.app.tv.ui.category.TvCategoryQuery
import io.legado.app.tv.ui.detail.TvDetailPage
import io.legado.app.tv.ui.home.TvHomePage
import io.legado.app.tv.ui.search.TvSearchPage
import io.legado.app.tv.ui.settings.TvSettingItem
import io.legado.app.tv.ui.settings.TvSettingsState
import io.legado.app.ui.video.VideoPlayerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * TV 版唯一入口（V1 Phase 2：骨架 + 导航 + 焦点 + 遥控语义）。
 *
 * 职责边界：
 * - 页面栈/返回语义：[TvNavigator]（纯 Kotlin，已有单测）
 * - 按键语义：[TvKeyRouter]（纯 Kotlin，已有单测）
 * - 焦点记忆：[TvFocusMemory]（纯 Kotlin，已有单测）
 * 本类只做 View 装配与事件转发，业务内容在后续 Phase 以独立页面接入。
 */
class TvMainActivity : AppCompatActivity() {

    private val navigator = TvNavigator()
    private val focusMemory = TvFocusMemory()
    private lateinit var tabViews: List<TextView>
    private lateinit var contentHost: FrameLayout
    private lateinit var hintBar: TextView
    private lateinit var prefs: SharedPreferences
    private lateinit var settings: TvSettingsState
    private var lastBackAt = 0L
    private var searchSessionId: String? = null
    private var categoryLimit = CATEGORY_PAGE_SIZE
    private val searchHistory by lazy {
        TvSearchHistory(
            load = {
                prefs.getString(PREF_SEARCH_HISTORY, "").orEmpty()
                    .split('\n').map { it.trim() }.filter { it.isNotBlank() }
            },
            save = { list -> prefs.edit().putString(PREF_SEARCH_HISTORY, list.joinToString("\n")).apply() }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREF_FILE, MODE_PRIVATE)
        settings = TvSettingsState(prefs.getBoolean(PREF_PUSH_ENABLED, true))
        buildUi()
        render(navigator.current())
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.tv_bg_base))
            setPadding(dp(48), dp(32), dp(48), dp(24))
        }

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabViews = TvPage.TABS.map { page ->
            TextView(this).apply {
                text = page.title
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColorStateList(context, R.color.tv_tab_text))
                background = ContextCompat.getDrawable(context, R.drawable.tv_tab_bg)
                isFocusable = true
                isFocusableInTouchMode = true
                tag = "tab:${page.name}"
                setPadding(dp(24), dp(10), dp(24), dp(10))
                setOnClickListener { switchTab(page) }
            }.also { view ->
                tabRow.addView(
                    view,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(12) }
                )
            }
        }

        contentHost = FrameLayout(this)
        hintBar = TextView(this).apply {
            textSize = 14f
            setTextColor(color(R.color.tv_text_tertiary))
            setPadding(0, dp(12), 0, 0)
        }

        root.addView(tabRow)
        root.addView(
            contentHost,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        root.addView(hintBar)
        setContentView(root)
        tabViews.first().requestFocus()
    }

    /** 切换 Tab：先记住当前焦点，再重置栈并渲染目标页。 */
    private fun switchTab(page: TvPage) {
        // 离开搜索页即关闭手机输入会话（避免后台长轮询悬挂）
        searchSessionId?.let { TvSearchSessionHub.close(it) }
        searchSessionId = null
        currentFocus?.let { focus ->
            (focus.tag as? String)?.let { focusMemory.remember(navigator.current(), it) }
        }
        navigator.toTab(page)
        render(page)
        tabViews.getOrNull(TvPage.TABS.indexOf(page))?.requestFocus()
    }

    /** 渲染页面骨架（Phase 5/6/7 在此挂真实内容页）。 */
    private fun render(page: TvPage) {
        tabViews.forEachIndexed { index, view ->
            view.isSelected = TvPage.TABS.getOrNull(index) == page
        }
        contentHost.removeAllViews()
        val defaultFocus: View = when (page) {
            TvPage.HOME -> buildHome()
            TvPage.SETTINGS -> buildSettingsList()
            TvPage.SEARCH -> buildSearch()
            TvPage.CATEGORY -> buildCategory()
            else -> {
                val placeholder = TextView(this).apply {
                    text = "${page.title}页"
                    textSize = 24f
                    gravity = Gravity.CENTER
                    setTextColor(color(R.color.tv_text_secondary))
                    tag = "page:${page.name}"
                    isFocusable = true
                }
                contentHost.addView(
                    placeholder,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                placeholder
            }
        }
        hintBar.text = HINTS[page] ?: ""
        // 焦点恢复：优先回到该页上次焦点，否则落到默认可聚焦元素
        val tag = focusMemory.recall(page)
        val target = tag?.let { contentHost.findViewWithTag<View>(it) } ?: defaultFocus
        target.requestFocus()
    }

    /** 首页（Phase 5）：读取频道配置；有频道则并发聚合内容流，无频道展示手机推送引导。 */
    private fun buildHome(): View {
        val home = TvHomePage(this).apply {
            tag = "page:HOME"
            isFocusable = true
            isFocusableInTouchMode = true
            showEmpty("正在读取频道…")
        }
        contentHost.addView(
            home,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        loadHome(home)
        return home
    }

    private fun loadHome(home: TvHomePage) {
        lifecycleScope.launch {
            val config = TvChannelStore(File(filesDir, "tv/channels.json")).load()
            val channel = config.channels.firstOrNull { it.enabled }
            if (channel == null) {
                home.showEmpty("请在你的手机上推送书源与频道")
                return@launch
            }
            val result = kotlin.runCatching {
                withContext(Dispatchers.IO) { TvHomeKernel(TvSourceKernel()).load(channel) }
            }.getOrNull()
            if (result == null) {
                home.showEmpty("内容加载失败，按返回后重试")
            } else {
                home.show(result) { item -> openDetail(item) }
            }
        }
    }

    /** 详情页（Phase 6.1）：异步加载详情与选集，失败给出可返回的重试提示。 */
    private fun openDetail(item: TvMediaItem) {
        navigator.push(TvPage.DETAIL)
        val page = TvDetailPage(this)
        contentHost.removeAllViews()
        contentHost.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        page.showLoading(item.title)
        page.requestFocus()
        lifecycleScope.launch {
            val detail = kotlin.runCatching {
                withContext(Dispatchers.IO) {
                    TvDetailKernel().load(item.sourceKey, item.detailUrl, item.title, item.coverUrl)
                }
            }.getOrNull()
            if (detail == null) {
                page.showError("详情加载失败（源不可用或规则异常）")
            } else {
                page.show(detail) { episode -> playEpisode(detail, episode) }
            }
        }
    }

    /** 播放（Phase 6.3/L1）：复用现有 VideoPlayerActivity（内部即 Exo2MediaPlayer 链）。 */
    private fun playEpisode(detail: TvBookDetail, episode: TvEpisode) {
        startActivity(
            Intent(this, VideoPlayerActivity::class.java).apply {
                putExtra("bookUrl", detail.bookUrl)
                putExtra("videoTitle", detail.name)
            }
        )
    }

    /**
     * 分类页（Phase 5.5）：取第一个启用频道，聚合其源分类作为筛选条；
     * 选中分类后按「每源 limit/weight + 合并策略」重新取数，「加载更多」逐级提高上限。
     */
    private fun buildCategory(): View {
        val page = TvCategoryPage(this).apply {
            tag = "page:CATEGORY"
            isFocusable = true
            isFocusableInTouchMode = true
            showLoading("正在读取频道…")
        }
        contentHost.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        lifecycleScope.launch {
            val channel = kotlin.runCatching {
                TvChannelStore(File(filesDir, "tv/channels.json")).load()
            }.getOrNull()?.channels?.firstOrNull { it.enabled }
            if (channel == null) {
                page.bindFilters(listOf(TvCategoryPage.FILTER_ALL))
                page.showEmpty("请在你的手机上推送频道后再试")
                return@launch
            }
            val kinds = discoverKinds(channel)
            page.bindFilters(listOf(TvCategoryPage.FILTER_ALL) + kinds, TvCategoryPage.FILTER_ALL) {
                categoryLimit = CATEGORY_PAGE_SIZE
                loadCategory(page, channel, it)
            }
            categoryLimit = CATEGORY_PAGE_SIZE
            loadCategory(page, channel, TvCategoryPage.FILTER_ALL)
        }
        return page
    }

    /** 合并频道内所有源的分类（书源走 exploreKinds；订阅源无分类概念）。 */
    private suspend fun discoverKinds(channel: TvChannel): List<String> = withContext(Dispatchers.IO) {
        val titles = LinkedHashSet<String>()
        channel.sources.forEach { source ->
            if (source.kinds.isNotEmpty()) {
                titles.addAll(source.kinds)
            } else {
                kotlin.runCatching {
                    appDb.bookSourceDao.getBookSource(source.sourceKey)?.exploreKinds()
                        ?.forEach { titles.add(it.title) }
                }
            }
        }
        titles.toList()
    }

    private fun loadCategory(page: TvCategoryPage, channel: TvChannel, filter: String) {
        val scopedSources = TvCategoryQuery.scopeSources(channel.sources, filter)
        if (scopedSources.isEmpty()) {
            page.showEmpty("该分类没有可用源")
            return
        }
        // 缓存键区分筛选与分页（TvHomeKernel 缓存按 channel.id）
        val scoped = channel.copy(
            id = "${channel.id}#$filter#$categoryLimit",
            limit = categoryLimit,
            sources = scopedSources
        )
        page.showLoading()
        lifecycleScope.launch {
            val result = kotlin.runCatching {
                withContext(Dispatchers.IO) { TvHomeKernel(TvSourceKernel()).load(scoped, forceRefresh = true) }
            }.getOrNull()
            if (result == null) {
                page.showError("分类加载失败，按返回重试")
                return@launch
            }
            page.showResult(
                result = result,
                canLoadMore = categoryLimit < CATEGORY_MAX_SIZE,
                onItemClick = { item -> openDetail(item) },
                onLoadMore = {
                    categoryLimit = (categoryLimit + CATEGORY_PAGE_SIZE).coerceAtMost(CATEGORY_MAX_SIZE)
                    loadCategory(page, channel, filter)
                }
            )
            page.requestFocus()
        }
    }

    /**
     * 搜索页（Phase 7.2/7.3）：生成手机输入会话，展示访问地址，并长轮询取回关键词后执行搜索。
     *
     * 传输为 HTTP 回退（`/tv/search/session|submit|poll`）；HttpServer 未接 NanoWSD，
     * 故不宣称 `/ws/tv-search` 已实现（见 tasks 7.2 现状）。
     */
    private fun buildSearch(): View {
        val page = TvSearchPage(this).apply {
            tag = "page:SEARCH"
            isFocusable = true
            isFocusableInTouchMode = true
        }
        contentHost.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val sid = TvSearchSessionHub.issue()
        searchSessionId = sid
        val base = if (WebService.isRun) WebService.hostAddress.trimEnd('/') else ""
        val url = if (base.isNotBlank()) "$base/tv/search/session?sid=$sid" else ""
        page.showIdle(history = searchHistory.list(), inputUrl = url)
        pollSearchInput(page, sid)
        return page
    }

    private fun pollSearchInput(page: TvSearchPage, sid: String) {
        lifecycleScope.launch {
            while (isActive && navigator.current() == TvPage.SEARCH && searchSessionId == sid) {
                val keyword = withContext(Dispatchers.IO) { TvSearchSessionHub.await(sid, 25_000) }
                if (keyword.isNullOrBlank()) continue
                page.showLoading(keyword)
                searchHistory.add(keyword)
                val sources = withContext(Dispatchers.IO) { enabledSourceKeys() }
                val result = kotlin.runCatching {
                    withContext(Dispatchers.IO) {
                        TvSearchKernel(TvSourceKernel()).search(keyword, sources, 10)
                    }
                }.getOrNull()
                if (result == null) {
                    page.showError("搜索失败，请重新输入")
                } else {
                    page.showResult(result) { item -> openDetail(item) }
                }
                page.requestFocus()
            }
        }
    }

    /** 搜索范围：全部启用的书源 + 订阅源（与手机端「全部源」口径一致）。 */
    private suspend fun enabledSourceKeys(): List<String> {
        val books = kotlin.runCatching { BookSourceKernel.enabledSourcesPart() }.getOrDefault(emptyList())
        val rss = kotlin.runCatching { RssSourceKernel.sources() }.getOrDefault(emptyList())
        return TvSearchSourceScope.merge(
            books.map { it.bookSourceUrl },
            rss.filter { it.enabled }.map { it.sourceUrl }
        )
    }

    /** 设置页最小集（Phase 2.6）：5 行列表，仅「接收推送」持久化开关。 */
    private fun buildSettingsList(): View {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var first: View? = null
        TvSettingItem.values().forEach { item ->
            val row = TextView(this).apply {
                tag = "setting:${item.name}"
                isFocusable = true
                isFocusableInTouchMode = true
                textSize = 22f
                setPadding(dp(24), dp(18), dp(24), dp(18))
                background = ContextCompat.getDrawable(context, R.drawable.tv_tab_bg)
                setTextColor(ContextCompat.getColorStateList(context, R.color.tv_tab_text))
                text = settingText(item)
                setOnClickListener { onSettingClicked(item, this) }
            }
            list.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            )
            if (first == null) first = row
        }
        contentHost.addView(
            list,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return first ?: list
    }

    private fun onSettingClicked(item: TvSettingItem, row: TextView) {
        when (item) {
            TvSettingItem.PUSH -> {
                if (settings.toggle(item)) {
                    prefs.edit().putBoolean(PREF_PUSH_ENABLED, settings.pushEnabled).apply()
                    row.text = settingText(item)
                    hintBar.text = if (settings.pushEnabled) "接收推送已开启" else "接收推送已关闭"
                }
            }
            TvSettingItem.EXIT -> finish()
            else -> hintBar.text = item.description
        }
        (row.tag as? String)?.let { focusMemory.remember(TvPage.SETTINGS, it) }
    }

    private fun settingText(item: TvSettingItem): String =
        "${item.title}    ${settings.describe(item)}"

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            // 搜索页：数字 0 = 清空本地搜索历史（Phase 7.4 一键清空）
            if (event.keyCode == KeyEvent.KEYCODE_0 && navigator.current() == TvPage.SEARCH) {
                searchHistory.clear()
                render(TvPage.SEARCH)
                hintBar.text = "搜索历史已清空"
                return true
            }
            val longPress = event.isLongPress || event.repeatCount > 0
            val result = TvKeyRouter.route(event.keyCode, longPress)
            when (result.action) {
                TvKeyAction.SWITCH_TAB -> {
                    TvPage.TABS.getOrNull(result.tabIndex)?.let { switchTab(it) }
                    return true
                }
                TvKeyAction.LONG_BACK -> {
                    if (navigator.backToHome()) render(TvPage.HOME)
                    tabViews.first().requestFocus()
                    return true
                }
                TvKeyAction.BACK -> {
                    handleBack()
                    return true
                }
                else -> Unit
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** 短按返回：栈内返回 → 非首页回首页 → 首页 2s 内二次退出。 */
    private fun handleBack() {
        if (navigator.pop()) {
            render(navigator.current())
            return
        }
        if (navigator.current() != TvPage.HOME) {
            navigateHome()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastBackAt <= DOUBLE_BACK_WINDOW_MS) {
            finish()
        } else {
            lastBackAt = now
            hintBar.text = "再按一次返回退出"
        }
    }

    private fun navigateHome() {
        navigator.toTab(TvPage.HOME)
        render(TvPage.HOME)
        tabViews.firstOrNull()?.requestFocus()
    }

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val DOUBLE_BACK_WINDOW_MS = 2000L
        const val CATEGORY_PAGE_SIZE = 24
        const val CATEGORY_MAX_SIZE = 60
        const val PREF_FILE = "tv_prefs"
        const val PREF_PUSH_ENABLED = "push_enabled"
        const val PREF_SEARCH_HISTORY = "search_history"

        val HINTS = mapOf(
            TvPage.HOME to "方向键移动 · OK 进入 · 数字键 1-4 切页 · 长按返回回首页",
            TvPage.CATEGORY to "方向键选择筛选条件 · OK 确认 · 返回上一级",
            TvPage.SEARCH to "手机扫码输入（Phase 7）· 返回关闭",
            TvPage.SETTINGS to "上下选择设置项 · OK 确认 · 左右切换开关",
        )
    }
}

/**
 * 搜索源作用域（纯函数，便于单测）：书源 + 启用订阅源合并去重。
 *
 * 从 Activity 内联表达式抽出，避免 UI 层逻辑无法被单测覆盖（G-01/G-42）。
 */
internal object TvSearchSourceScope {
    fun merge(bookUrls: List<String>, rssUrls: List<String>): List<String> =
        (bookUrls + rssUrls).distinct()
}

package io.legado.app.tv.ui.category

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.tv.data.TvChannelResult
import io.legado.app.tv.ui.home.TvCardView

/**
 * 分类页组件（Phase 5.5）：顶部筛选条 + 网格 + 加载更多。
 *
 * 输入只接收归一化 [TvMediaItem]；筛选/加载由宿主 Activity 调 Kernel，本类纯 View。
 */
class TvCategoryPage(context: Context) : LinearLayout(context) {

    private val filterScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
    }
    private val filterRow = LinearLayout(context).apply { orientation = HORIZONTAL }
    private val grid = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(0, dp(10), 0, 0)
    }
    private val status = TextView(context).apply {
        textSize = 15f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
        setPadding(0, dp(8), 0, 0)
    }
    private val moreButton = TextView(context).apply {
        textSize = 16f
        gravity = Gravity.CENTER
        isFocusable = true
        isFocusableInTouchMode = true
        setPadding(dp(20), dp(10), dp(20), dp(10))
        setTextColor(ContextCompat.getColorStateList(context, R.color.tv_tab_text))
        background = ContextCompat.getDrawable(context, R.drawable.tv_tab_bg)
        visibility = GONE
    }

    private var filterViews: List<TextView> = emptyList()
    private var selectedFilter: String = FILTER_ALL

    init {
        orientation = VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        filterScroll.addView(filterRow)
        addView(filterScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(moreButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })
    }

    /** 绑定筛选条（首个必须是「全部」）；[onSelect] 在 OK 时回调。 */
    fun bindFilters(
        titles: List<String>,
        selected: String = FILTER_ALL,
        onSelect: (String) -> Unit = {}
    ) {
        selectedFilter = selected
        filterRow.removeAllViews()
        filterViews = titles.map { title ->
            TextView(context).apply {
                text = title
                textSize = 16f
                isFocusable = true
                isFocusableInTouchMode = true
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(8), dp(18), dp(8))
                setTextColor(ContextCompat.getColorStateList(context, R.color.tv_tab_text))
                background = filterBackground(title == selected)
                tag = "filter:$title"
                setOnClickListener {
                    if (selectedFilter == title) return@setOnClickListener
                    selectedFilter = title
                    refreshFilterBackground()
                    onSelect(title)
                }
                setOnFocusChangeListener { view, hasFocus ->
                    view.animate().scaleX(if (hasFocus) 1.06f else 1f)
                        .scaleY(if (hasFocus) 1.06f else 1f).setDuration(120).start()
                }
            }.also { view ->
                filterRow.addView(
                    view,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                )
            }
        }
        filterViews.firstOrNull { it.tag == "filter:$selected" }?.let { focusView ->
            focusView.post { focusView.requestFocus() }
        }
    }

    fun showLoading(message: String = "加载中…") {
        status.text = message
        grid.removeAllViews()
        moreButton.visibility = GONE
    }

    fun showEmpty(message: String) {
        status.text = message
        grid.removeAllViews()
        moreButton.visibility = GONE
    }

    fun showError(message: String) {
        status.text = message
        grid.removeAllViews()
        moreButton.visibility = GONE
    }

    /** 网格展示 + 可选「加载更多」。 */
    fun showResult(
        result: TvChannelResult,
        canLoadMore: Boolean,
        onItemClick: (TvMediaItem) -> Unit,
        onLoadMore: () -> Unit
    ) {
        grid.removeAllViews()
        if (result.items.isEmpty()) {
            status.text = if (result.failedSources.isEmpty()) "该分类暂无内容" else "该分类源不可用，按返回重试"
            moreButton.visibility = GONE
            return
        }
        status.text = buildString {
            append("共 ${result.items.size} 条")
            if (result.failedSources.isNotEmpty()) append(" · ${result.failedSources.size} 个源不可用")
        }
        // 每行 4 张卡片（1080p 3 米基线），纵向堆叠；焦点用系统默认上下左右
        result.items.chunked(COLUMNS).forEach { rowItems ->
            val row = LinearLayout(context).apply { orientation = HORIZONTAL }
            rowItems.forEach { item ->
                val card = TvCardView(context).apply {
                    bind(item)
                    setOnClickListener { onItemClick(item) }
                }
                row.addView(
                    card,
                    LayoutParams(0, dp(190), 1f).apply { marginEnd = dp(8) }
                )
            }
            // 补齐占位，保证每行等宽
            repeat(COLUMNS - rowItems.size) {
                row.addView(android.view.View(context), LayoutParams(0, 1, 1f))
            }
            grid.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
        moreButton.visibility = if (canLoadMore) VISIBLE else GONE
        moreButton.text = "加载更多"
        moreButton.setOnClickListener { onLoadMore() }
    }

    private fun refreshFilterBackground() {
        filterViews.forEach { view ->
            view.background = filterBackground(view.tag == "filter:$selectedFilter")
        }
    }

    private fun filterBackground(selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(ContextCompat.getColor(context, if (selected) R.color.tv_accent else R.color.tv_bg_elevated))
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val FILTER_ALL = "全部"
        private const val COLUMNS = 4
    }
}

/**
 * 分类筛选的源作用域（纯函数，便于单测）：
 * - 「全部」= 频道原始源配置；
 * - 具体分类 = 只保留声明了该分类（或未限定分类）的源，并把命中源限定为该分类。
 */
internal object TvCategoryQuery {
    fun scopeSources(
        sources: List<io.legado.app.model.tv.TvChannelSource>,
        filter: String
    ): List<io.legado.app.model.tv.TvChannelSource> =
        if (filter == TvCategoryPage.FILTER_ALL) {
            sources
        } else {
            sources
                .filter { it.kinds.isEmpty() || it.kinds.contains(filter) }
                .map { it.copy(kinds = listOf(filter)) }
        }
}

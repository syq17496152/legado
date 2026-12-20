package io.legado.app.tv.ui.search

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.tv.search.TvSearchResult
import io.legado.app.tv.ui.home.TvRailView

/**
 * 搜索页（Phase 7.3）：手机扫码输入为主路径（TV 无中文输入法）。
 *
 * 状态机：IDLE（提示扫码 + 历史/热门占位）→ LOADING → RESULT（按源分组）/ ERROR。
 * 输入来源：TV Web 页 `/tv/remote/search`（Phase 7.2）通过 WS 回传关键词，本页只负责展示。
 */
class TvSearchPage(context: Context) : LinearLayout(context) {

    private val titleView = TextView(context).apply {
        textSize = 24f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
    }
    private val statusView = TextView(context).apply {
        textSize = 15f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
        setPadding(0, dp(6), 0, dp(10))
    }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        orientation = LinearLayout.VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        addView(titleView)
        addView(statusView)
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun showIdle(
        history: List<String> = emptyList(),
        hot: List<String> = emptyList(),
        inputUrl: String = ""
    ) {
        tag = "page:SEARCH"
        titleView.text = "搜索"
        statusView.text = "请用手机扫码输入（同一 Wi-Fi）"
        body.removeAllViews()
        body.addView(
            TextView(context).apply {
                text = TvSearchIdleText.build(history, inputUrl)
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.tv_text_tertiary))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    fun showLoading(keyword: String) {
        tag = "page:SEARCH"
        titleView.text = "搜索：$keyword"
        statusView.text = "搜索中…"
        body.removeAllViews()
    }

    fun showResult(result: TvSearchResult, onClick: (TvMediaItem) -> Unit) {
        tag = "page:SEARCH"
        titleView.text = "搜索：${result.keyword}"
        statusView.text = when {
            result.totalCount == 0 -> "没有找到相关内容"
            result.failedSources.isEmpty() -> "共 ${result.totalCount} 条 · ${result.groups.size} 个源"
            else -> "共 ${result.totalCount} 条 · ${result.failedSources.size} 个源失败"
        }
        body.removeAllViews()
        if (result.totalCount == 0) {
            body.addView(emptyHint("换个关键词试试，或检查源是否可用"))
            return
        }
        result.groups.forEach { group ->
            val rail = TvRailView(context)
            rail.bind("源：${group.sourceKey}", group.items, onClick)
            body.addView(rail)
        }
    }

    fun showError(message: String) {
        tag = "page:SEARCH"
        statusView.text = message
        body.removeAllViews()
        body.addView(emptyHint("按返回键重新搜索"))
    }

    private fun emptyHint(text: String) = TextView(context).apply {
        this.text = text
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_tertiary))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

/** 搜索空闲态文案（纯函数，便于单测）：手机入口地址 + 最近搜索 + 清空提示。 */
internal object TvSearchIdleText {
    fun build(history: List<String>, inputUrl: String): String = buildString {
        if (inputUrl.isNotBlank()) {
            append("手机浏览器访问：\n$inputUrl\n\n")
        } else {
            append("请在设置中启动 Web 服务后重试\n\n")
        }
        if (history.isNotEmpty()) {
            append("最近搜索：${history.take(5).joinToString(" · ")}\n")
        }
        append("历史 ${history.size} 条 · 数字键 0 清空 · 热门待接入")
    }
}

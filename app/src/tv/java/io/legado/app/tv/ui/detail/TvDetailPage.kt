package io.legado.app.tv.ui.detail

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.tv.data.TvBookDetail
import io.legado.app.tv.data.TvEpisode

/**
 * 详情页（Phase 6.1）：标题/作者/简介 + 选集网格。
 *
 * 空态：简介空则隐藏；选集空显示「暂无目录」；加载失败显示重试提示（遥控返回重进）。
 * 仅接收归一化模型，换源/收藏入口在 Phase 6.1 后续批次接入。
 */
class TvDetailPage(context: Context) : LinearLayout(context) {

    private val titleView = TextView(context).apply {
        textSize = 32f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
    }
    private val metaView = TextView(context).apply {
        textSize = 16f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
        setPadding(0, dp(6), 0, dp(10))
    }
    private val introView = TextView(context).apply {
        textSize = 15f
        maxLines = 3
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_tertiary))
        setPadding(0, 0, 0, dp(12))
    }
    private val gridHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        orientation = LinearLayout.VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        addView(titleView)
        addView(metaView)
        addView(introView)
        addView(gridHost)
    }

    fun showLoading(name: String) {
        tag = "page:DETAIL"
        titleView.text = name
        metaView.text = "加载中…"
        introView.visibility = GONE
        gridHost.removeAllViews()
    }

    fun showError(message: String) {
        tag = "page:DETAIL"
        metaView.text = message
        introView.visibility = GONE
        gridHost.removeAllViews()
        gridHost.addView(
            TextView(context).apply {
                text = "按返回键重试或选择其他内容"
                textSize = 16f
                setTextColor(ContextCompat.getColor(context, R.color.tv_state_error))
            }
        )
    }

    fun show(detail: TvBookDetail, onEpisode: (TvEpisode) -> Unit) {
        tag = "page:DETAIL"
        titleView.text = detail.name
        metaView.text = listOfNotNull(
            detail.author,
            detail.kind,
            "${detail.episodes.size} 集"
        ).joinToString(" · ")
        introView.text = detail.intro.orEmpty()
        introView.visibility = if (detail.intro.isNullOrBlank()) GONE else VISIBLE
        gridHost.removeAllViews()
        if (detail.episodes.isEmpty()) {
            gridHost.addView(emptyHint("暂无目录，可返回换源"))
            return
        }
        detail.episodes.chunked(COLUMNS).forEach { row ->
            val rowView = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEach { episode ->
                rowView.addView(
                    TextView(context).apply {
                        text = episode.name
                        textSize = 15f
                        gravity = Gravity.CENTER
                        isFocusable = true
                        isFocusableInTouchMode = true
                        setPadding(dp(14), dp(10), dp(14), dp(10))
                        background = ContextCompat.getDrawable(context, R.drawable.tv_tab_bg)
                        setTextColor(ContextCompat.getColorStateList(context, R.color.tv_tab_text))
                        tag = "ep:${episode.index}"
                        setOnClickListener { onEpisode(episode) }
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                        .apply { marginEnd = dp(10); bottomMargin = dp(10) }
                )
            }
            gridHost.addView(rowView)
        }
    }

    private fun emptyHint(text: String) = TextView(context).apply {
        this.text = text
        textSize = 16f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val COLUMNS = 6
    }
}

package io.legado.app.tv.ui.live

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R

/** 直播频道条目（Phase 6.4）。 */
data class TvLiveChannelItem(
    val no: String,
    val name: String,
    val now: String? = null,
    val streamUrl: String = ""
)

/**
 * 直播页（Phase 6.4）：频道号 + 名称 + 当前节目占位。
 *
 * 交互（tv-remote-interaction 唯一权威）：上下换台、OK 播放、左右移动焦点；
 * EPG 缺失时显示「正在直播」，不伪造节目单。
 */
class TvLivePage(context: Context) : LinearLayout(context) {

    private val titleView = TextView(context).apply {
        textSize = 24f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
        setPadding(0, 0, 0, dp(10))
    }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        orientation = LinearLayout.VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        addView(titleView)
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun show(channels: List<TvLiveChannelItem>, onPlay: (TvLiveChannelItem) -> Unit) {
        tag = "page:LIVE"
        titleView.text = "直播 · ${channels.size} 个频道"
        body.removeAllViews()
        if (channels.isEmpty()) {
            showEmpty()
            return
        }
        channels.forEach { channel ->
            body.addView(
                TextView(context).apply {
                    text = "${channel.no}  ${channel.name}    ${channel.now ?: "正在直播"}"
                    textSize = 18f
                    isFocusable = true
                    isFocusableInTouchMode = true
                    setPadding(dp(18), dp(12), dp(18), dp(12))
                    background = ContextCompat.getDrawable(context, R.drawable.tv_tab_bg)
                    setTextColor(ContextCompat.getColorStateList(context, R.color.tv_tab_text))
                    tag = "live:${channel.no}"
                    setOnClickListener { onPlay(channel) }
                },
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(8) }
            )
        }
        body.getChildAt(0)?.requestFocus()
    }

    fun showEmpty() {
        tag = "page:LIVE"
        titleView.text = "直播"
        body.removeAllViews()
        body.addView(
            TextView(context).apply {
                text = "暂无直播频道，请在手机上推送订阅源频道"
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

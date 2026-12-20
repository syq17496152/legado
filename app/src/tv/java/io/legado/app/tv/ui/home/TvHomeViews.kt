package io.legado.app.tv.ui.home

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.model.tv.TvMediaItem
import io.legado.app.tv.data.TvChannelResult

/**
 * TV 首页组件族（Phase 5.4）：卡片 / 横向内容行 / 首页容器。
 *
 * 输入只接收归一化模型（[TvMediaItem]），不接触任何 `ruleXxx` 字段；
 * 封面为空时用首字渐变占位（契约 §4 空态）。
 */
class TvCardView(context: Context) : FrameLayout(context) {

    private val cover = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
    }
    private val title = TextView(context).apply {
        textSize = 16f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
        setPadding(dp(8), dp(6), dp(8), dp(2))
    }
    private val subtitle = TextView(context).apply {
        textSize = 13f
        maxLines = 1
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_tertiary))
        setPadding(dp(8), 0, dp(8), dp(6))
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        background = ringBackground(focused = false, selected = false)
        addView(cover, LayoutParams(LayoutParams.MATCH_PARENT, dp(150)))
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(subtitle)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )
        setPadding(dp(4), dp(4), dp(4), dp(4))
        setOnFocusChangeListener { view, hasFocus ->
            view.animate().scaleX(if (hasFocus) 1.05f else 1f)
                .scaleY(if (hasFocus) 1.05f else 1f).setDuration(120).start()
            view.background = ringBackground(focused = hasFocus, selected = false)
        }
    }

    fun bind(item: TvMediaItem) {
        tag = item
        title.text = item.title
        subtitle.text = item.subtitle ?: item.sourceKey
        // 封面：Phase 6 接 Glide；当前用标题首字渐变占位，保证无网络也可读
        cover.setBackgroundColor(placeholderColor(item.id))
        cover.contentDescription = item.title
    }

    private fun placeholderColor(seed: String): Int {
        val palette = intArrayOf(
            ContextCompat.getColor(context, R.color.tv_bg_elevated),
            ContextCompat.getColor(context, R.color.tv_bg_surface),
            ContextCompat.getColor(context, R.color.tv_accent)
        )
        return palette[(seed.hashCode() and Int.MAX_VALUE) % palette.size]
    }

    private fun ringBackground(focused: Boolean, selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(
                ContextCompat.getColor(
                    context,
                    if (focused) R.color.tv_bg_elevated else R.color.tv_bg_surface
                )
            )
            if (focused) {
                setStroke(dp(4), ContextCompat.getColor(context, R.color.tv_focus_ring))
            } else if (selected) {
                setStroke(dp(2), ContextCompat.getColor(context, R.color.tv_accent))
            }
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

/** 横向内容行：标题 + 可横向滚动的卡片列表（焦点移动时自动滚动）。 */
class TvRailView(context: Context) : LinearLayout(context) {

    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    init {
        orientation = LinearLayout.VERTICAL
        addView(
            TextView(context).apply {
                textSize = 20f
                setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
                setPadding(0, dp(10), 0, dp(8))
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        )
        addView(
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
    }

    fun bind(title: String, items: List<TvMediaItem>, onClick: (TvMediaItem) -> Unit) {
        (getChildAt(0) as TextView).text = title
        row.removeAllViews()
        items.forEach { item ->
            val card = TvCardView(context).apply {
                bind(item)
                setOnClickListener { onClick(item) }
            }
            row.addView(
                card,
                LayoutParams(dp(180), LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(16) }
            )
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

/** 首页容器：Hero 文案 + 多行内容流；无数据时展示手机推送引导。 */
class TvHomePage(context: Context) : LinearLayout(context) {

    private val heroTitle = TextView(context).apply {
        textSize = 34f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_primary))
        setPadding(0, dp(20), 0, dp(6))
    }
    private val heroSubtitle = TextView(context).apply {
        textSize = 16f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
        setPadding(0, 0, 0, dp(16))
    }
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    init {
        orientation = LinearLayout.VERTICAL
        addView(heroTitle)
        addView(heroSubtitle)
        addView(
            body,
            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        )
    }

    fun show(result: TvChannelResult, onItemClick: (TvMediaItem) -> Unit) {
        heroTitle.text = "推荐"
        heroSubtitle.text = if (result.fromCache) "缓存内容" else "为你精选"
        body.removeAllViews()
        val items = result.items
        if (items.isEmpty()) {
            showEmpty("暂无内容，请在手机上推送书源与频道")
            return
        }
        // 首行取前 12 条作为 Hero 行，其余按每行 12 条切分（Phase 5 细化行策略）
        items.chunked(12).forEachIndexed { index, chunk ->
            val rail = TvRailView(context)
            rail.bind(if (index == 0) "热门推荐" else "更多 · 第${index + 1}行", chunk, onItemClick)
            body.addView(rail)
        }
    }

    fun showEmpty(message: String) {
        heroTitle.text = "阅读M TV"
        heroSubtitle.text = "尚未收到频道配置"
        body.removeAllViews()
        body.addView(
            TextView(context).apply {
                text = message
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

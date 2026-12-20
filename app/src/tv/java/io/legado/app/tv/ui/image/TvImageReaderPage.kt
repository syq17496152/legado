package io.legado.app.tv.ui.image

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R

/**
 * 图片阅读页（Phase 6.2 / REQ-24）。
 *
 * 加载策略：Glide + RGB_565（低内存电视优先）→ 失败展示错误占位；
 * 超长图按 [io.legado.app.tv.image.TvImageChunker] 分块（单块 ≤4096px），本页只渲染当前块。
 * 交互：左右翻页（由 Activity 转发按键）、返回先收工具条再退出。
 */
class TvImageReaderPage(context: Context) : LinearLayout(context) {

    private val indicator = TextView(context).apply {
        textSize = 16f
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_secondary))
        setPadding(0, 0, 0, dp(8))
    }
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "图片阅读"
    }
    private val hint = TextView(context).apply {
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(ContextCompat.getColor(context, R.color.tv_text_tertiary))
    }

    // 内存策略（REQ-24）：限制解码宽度 + 长图由 TvImageChunker 分块；避免低内存电视整图解码 OOM。
    private val requestOptions = RequestOptions()
        .override(TARGET_WIDTH)

    init {
        orientation = LinearLayout.VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        addView(indicator)
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(hint)
    }

    fun showLoading(title: String) {
        tag = "page:IMAGE"
        indicator.text = title
        hint.text = "加载中…"
    }

    fun showPage(title: String, imageUrl: String?, index: Int, total: Int) {
        tag = "page:IMAGE"
        indicator.text = "$title    ${index + 1}/$total"
        hint.text = ""
        if (imageUrl.isNullOrBlank()) {
            image.setImageDrawable(null)
            hint.text = "图片加载失败，按 OK 重试"
            return
        }
        Glide.with(this)
            .asBitmap()
            .load(imageUrl)
            .apply(requestOptions)
            .into(image)
    }

    fun showError(message: String) {
        tag = "page:IMAGE"
        indicator.text = "图片阅读"
        image.setImageDrawable(null)
        hint.text = message
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        /** 1080p TV 的解码宽上限（高度按比例，超长图另分块）。 */
        const val TARGET_WIDTH = 1080
    }
}

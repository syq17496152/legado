package io.legado.app.ui.book.read

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import io.legado.app.R
import io.legado.app.help.reader.ReaderA11yNav
import io.legado.app.service.kernel.AppSettingsKernel

/**
 * R25.5 TalkBack 悬浮翻页 overlay（独立注入 `binding.root`，不改 `activity_book_read` 层级）。
 *
 * 仅读屏（touch exploration）开启且用户未关闭时显示「上一页 / 下一页 / 关闭」三个 ≥48dp 按钮；
 * 关闭按钮写偏好后经 [update] 自动移除。按钮配色全部继承宿主主题（零硬编码取色）。
 */
internal class ReaderA11yOverlay(
    private val activity: AppCompatActivity,
    private val root: ViewGroup,
    private val onPrev: () -> Unit,
    private val onNext: () -> Unit,
) {
    private var view: View? = null

    fun update(touchExplorationEnabled: Boolean, userEnabled: Boolean) {
        val show = ReaderA11yNav.shouldShowFloatingNav(touchExplorationEnabled, userEnabled)
        if (!show) {
            view?.let { root.removeView(it) }
            view = null
            return
        }
        if (view != null) return
        val overlay = build()
        root.addView(overlay)
        view = overlay
    }

    private fun build(): View {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            ).apply { marginEnd = dp(8) }
            elevation = dp(4).toFloat()
        }
        fun addButton(textRes: Int, bottomMarginDp: Int = 6, onClick: () -> Unit) {
            val label = activity.getString(textRes)
            val button = AppCompatButton(activity).apply {
                text = label
                contentDescription = label
                // 读屏按钮语义明确：可聚焦且非装饰
                isFocusable = true
                ViewCompat.setImportantForAccessibility(
                    this,
                    ViewCompat.IMPORTANT_FOR_ACCESSIBILITY_YES
                )
                minHeight = dp(48)
                minWidth = dp(72)
                setOnClickListener { onClick() }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(bottomMarginDp) }
            }
            column.addView(button)
        }
        addButton(R.string.reader_a11y_prev_page) { onPrev() }
        addButton(R.string.reader_a11y_next_page) { onNext() }
        addButton(R.string.reader_a11y_hide_nav, bottomMarginDp = 0) {
            // G-77：写偏好经内核唯一入口；写 false 后立即移除 overlay
            AppSettingsKernel.readerA11yFloatingNavEnabledSave(false)
            update(touchExplorationEnabled = true, userEnabled = false)
        }
        return column
    }
}

package io.legado.app.lib.theme.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.legado.app.databinding.ViewNavigationBadgeBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.Selector
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getSecondaryTextColor
import io.legado.app.lib.theme.transparentNavBar
import io.legado.app.ui.widget.text.BadgeView
import io.legado.app.utils.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import io.legado.app.lib.theme.elevation

class ThemeBottomNavigationVIew(context: Context, attrs: AttributeSet) :
    BottomNavigationView(context, attrs) {

    init {
        val transparentNavBar = context.transparentNavBar
        val bgColor = context.bottomBackground
        if (transparentNavBar) {
            setBackgroundColor(Color.TRANSPARENT)
        } else {
            setBackgroundColor(bgColor)
            elevation = context.elevation
        }
        val textIsDark = ColorUtils.isColorLight(bgColor)
        val textColor = context.getSecondaryTextColor(textIsDark)
        val colorStateList = Selector.colorBuild()
            .setDefaultColor(textColor)
            .setSelectedColor(ThemeStore.accentColor(context))
            .create()
        itemIconTintList = colorStateList
        itemTextColor = colorStateList
        applyIndicatorPolicy()

        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        // U71：底栏仅各 Tab 可点；菜单容器本身不参与点击/焦点，避免与 Tab 热区重叠造成
        // 读屏重复焦点与 Tab 间空白误触（容器 importantForAccessibility=NO 不隐藏子项）
        post {
            (getChildAt(0) as? ViewGroup)?.apply {
                isClickable = false
                isFocusable = false
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
    }

    fun createThemeColorStateList(): ColorStateList {
        val bgColor = context.bottomBackground
        val textColor = context.getSecondaryTextColor(ColorUtils.isColorLight(bgColor))
        return Selector.colorBuild()
            .setDefaultColor(textColor)
            .setSelectedColor(ThemeStore.accentColor(context))
            .create()
    }

    fun restoreThemeIconTint() {
        val colorStateList = createThemeColorStateList()
        itemIconTintList = colorStateList
        itemTextColor = colorStateList
        applyIndicatorPolicy()
    }

    /**
     * 选中指示器策略（2026-12-13 用户裁定「点击动画和原来不重合，特别丑」后修正）。
     *
     * **彻底关闭 Material3 自带的 itemActiveIndicator**：底栏选中胶囊由主壳
     * `bottomNavigationIndicatorContainer`（液态/实色玻璃胶囊）统一绘制并做位移+回弹动画；
     * 若同时存在 M3 指示器，会出现「M3 胶囊常驻 + 主壳胶囊闪现」两套形状/时序 ⇒ 观感打架。
     *
     * 三重兜底（只关 `isItemActiveIndicatorEnabled` 在本仓 Material 版本下仍会随 labeled 模式复现）：
     * ①enabled=false ②宽高归零 ③填充色透明。任一残留也不会画出形状。
     */
    fun applyIndicatorPolicy() {
        isItemActiveIndicatorEnabled = false
        itemActiveIndicatorWidth = 0
        itemActiveIndicatorHeight = 0
        itemActiveIndicatorColor = ColorStateList.valueOf(Color.TRANSPARENT)
        if (AppConfig.isEInkMode || context.transparentNavBar) {
            isItemHorizontalTranslationEnabled = false
            itemBackground = Color.TRANSPARENT.toDrawable()
        }
    }

    fun addBadgeView(index: Int): BadgeView {
        //获取底部菜单view
        val menuView = getChildAt(0) as ViewGroup
        //获取第index个itemView
        val itemView = menuView.getChildAt(index) as ViewGroup
        val badgeBinding = ViewNavigationBadgeBinding.inflate(LayoutInflater.from(context))
        itemView.addView(badgeBinding.root)
        return badgeBinding.viewBadge
    }

}
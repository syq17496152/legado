package io.legado.app.ui.book.source.edit

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatSpinner
import androidx.appcompat.widget.AppCompatTextView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.ui.widget.components.AppTabStrip
import io.legado.app.R
import io.legado.app.lib.theme.view.ThemeCheckBox
import io.legado.app.utils.dpToPx

/**
 * 「书源编辑」页的程序化等价物（CE-a，2026-09-26）。
 *
 * 原 `activity_book_source_edit.xml` 已退役 ⇒ 本类是该布局的**唯一装配来源**（单宿主，但装配仍下沉，
 * 与同批的 `ParagraphRuleEditShellViews` / 既有 `RssSourceEditActivity` 换装口径保持一致）。
 *
 * 装配口径（三不影响；与同类页 `RssSourceEditActivity` 逐项同构）：
 *  · 原 XML 六段结构逐项复刻：ComposeView（规则帮助引导条）→ 多选框行 →
 *    参数行（书源类型标签 + Spinner + 三个勾选）→ 事件/自定义按键行 → `TabLayout`(36dp + 3dp 阴影) →
 *    `RecyclerView`（`clipToPadding=false`；布局管理器与 adapter 由宿主 `initView` 装配）。
 *  · `RecyclerView` / `TabLayout` 在宿主 `onActivityCreated` 就要被配置（adapter / tab 监听 / insets）
 *    ⇒ 必须由本类**提前建好**、宿主以字段持有，`AndroidView` 工厂只返回实例（组合晚于 `onActivityCreated`）。
 *  · 原 `android:entries="@array/book_type"` + `android:theme="@style/Spinner"` ⇒ 程序化走
 *    `ContextThemeWrapper(context, R.style.Spinner)` + `ArrayAdapter`（同 `RssSourceEditActivity` 口径）。
 *  · `android:visibility="gone"` 的 `cb_is_enable_review` 逐字保留（既有语义：暂不展示的评分配置）。
 */
class BookSourceEditShellViews(private val context: Context) {

    // ==================== 顶栏后的 Compose 槽（F：一次性规则帮助引导条） ====================

    /** 原 `cv_rule_help_guide`：引导条显隐由宿主状态驱动（恒在场 ⇒ 未消费时零高度，同 XML 语义）。 */
    val cvRuleHelpGuide: ComposeView = ComposeView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        // 合成策略与迁移前 XML 内 ComposeView 口径一致；宿主只负责 setContent {}
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    // ==================== 基础信息行（原 HorizontalScrollView#1） ====================

    val spType: AppCompatSpinner = AppCompatSpinner(ContextThemeWrapper(context, R.style.Spinner)).apply {
        adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            context.resources.getStringArray(R.array.book_type)
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    /** 原 `cb_is_enable`（默认勾选）。 */
    val cbIsEnable: ThemeCheckBox = checkBox(R.string.is_enable, checked = true)

    /** 原 `cb_is_enable_explore`（默认勾选）。 */
    val cbIsEnableExplore: ThemeCheckBox = checkBox(R.string.discovery, checked = true)

    /** 原 `cb_is_enable_cookie`（默认勾选）。 */
    val cbIsEnableCookie: ThemeCheckBox = checkBox(R.string.auto_save_cookie, checked = true)

    /** 原 `cb_is_enable_review`（默认不勾 + `visibility=gone`，逐字保留）。 */
    val cbIsEnableReview: ThemeCheckBox = checkBox(R.string.review, checked = false).apply {
        visibility = android.view.View.GONE
    }

    // ==================== 开关行（原 HorizontalScrollView#2） ====================

    /** 原 `cb_is_event_listener`。 */
    val cbIsEventListener: ThemeCheckBox = checkBox(R.string.is_event_listener, checked = false)

    /** 原 `cb_is_custom_button`。 */
    val cbIsCustomButton: ThemeCheckBox = checkBox(R.string.custom_button, checked = false)

    // ==================== 容器与后半段 ====================

    /** 原 `HorizontalScrollView#1`（`scrollbars=none`）：书源类型标签 + Spinner + 三个勾选 + 隐藏勾选。 */
    val basicRow: HorizontalScrollView = horizontalRow { row ->
        row.addView(label(R.string.book_type))
        row.addView(spType)
        row.addView(cbIsEnable)
        row.addView(cbIsEnableExplore)
        row.addView(cbIsEnableCookie)
        row.addView(cbIsEnableReview)
    }

    /** 原 `HorizontalScrollView#2`：事件监听 / 自定义按键两个勾选。 */
    val switchRow: HorizontalScrollView = horizontalRow { row ->
        row.addView(cbIsEventListener)
        row.addView(cbIsCustomButton)
    }

    /**
     * 原 `tab_layout`（36dp 高 + elevation 3dp）。
     *
     * R14 归一（2026-12-14）：改用 [AppTabStrip]（内部渲染唯一 Tab 实现 `AppTabRow`），
     * 高度/圆角/字号全部由 `AppTabSpec` 决定，宿主不再覆写底色与指示器色
     * （旧 `setSelectedTabIndicatorColor` 已无意义：选中即实心胶囊）。
     */
    val tabLayout: AppTabStrip = AppTabStrip(context).apply {
        // 36dp 视觉高 + 上下各 6dp 热区 = 48dp，故用 wrap_content 而非固定 36dp（否则热区被裁）
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /** 原 `recycler_view`（`clipToPadding=false`；布局管理器与 adapter 由宿主装配）。 */
    val recyclerView: RecyclerView = RecyclerView(context).apply {
        clipToPadding = false
    }

    /**
     * RecyclerView 的外层裁剪容器（CE-a 换装回归修复，2026-10-02）。
     *
     * 现象：列表上滑时，滚出顶部的 item 内容溢出绘制到上方 `TabLayout`/参数行区域，与 Tab 标签重叠成重影。
     * 根因（实测 dumpsys + 截图 + 像素取证）：①`RecyclerView` 因 `clipToPadding=false` 不在自身
     * `dispatchDraw` 中设置 canvas 裁剪，子 View 的负坐标部分不被自身裁剪；②换装 Compose 后，
     * 其承载层 `AndroidViewsHandler` 不按 `elevation` 排序兄弟 View，原 XML 时代负责遮挡的
     * `TabLayout`(3dp elevation) 不再浮在列表之上。
     *
     * 修复：外层 `FrameLayout`（`clipToPadding` 默认 true）在 `dispatchDraw` 中裁剪到自身边界，
     * 堵住溢出；容器无 padding ⇒ RecyclerView 自身的底部 inset 留白语义不变。
     */
    val recyclerViewContainer: FrameLayout = FrameLayout(context).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        addView(
            recyclerView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
    }

    // ==================== 构造助手 ====================

    /** 原参数行标签（`match_parent` 高 + `gravity=center` ⇒ 随行高垂直居中）。 */
    private fun label(textRes: Int): AppCompatTextView = AppCompatTextView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT
        )
        gravity = Gravity.CENTER
        setText(textRes)
    }

    /** 原 `ThemeCheckBox`（文案/勾选态由代码给，其余取主题默认 ⇒ 与 XML 同口径）。 */
    private fun checkBox(textRes: Int, checked: Boolean): ThemeCheckBox =
        ThemeCheckBox(context).apply {
            setText(textRes)
            isChecked = checked
        }

    /** 原 `HorizontalScrollView`（`scrollbars=none` + 内层 `LinearLayout(paddingHorizontal=8dp)`）。 */
    private fun horizontalRow(block: (LinearLayout) -> Unit): HorizontalScrollView {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8.dpToPx(), 0, 8.dpToPx(), 0)
        }
        block(row)
        return HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }
}
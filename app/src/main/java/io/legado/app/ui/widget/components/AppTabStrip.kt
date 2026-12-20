package io.legado.app.ui.widget.components

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.ui.theme.LegadoTheme

/**
 * R14：全站 **唯一一套** Tab 的 View 侧宿主（平替 Material `TabLayout`）。
 *
 * 关键取向（用户 2026-12-14 裁定「不能归一么」）：这里**不自绘第二套 Tab**，
 * 只是把 [AppTabRow] 包进 `ComposeView`，外观仍由 [AppTabSpec] 单源决定 ——
 * 无论页面是 XML/View 还是 Compose，画出来都是同一份代码。
 *
 * 契约与 `TabLayout` 对齐，业务侧改动面最小：
 * - [setItems] 设置标签列表（等价 `TabLayout` 逐个 `newTab().setText()`）
 * - [setSelectedIndex] / [selectedIndex] 读写选中下标
 * - [onSelected] 点击回调（只回传下标；单选/多选语义由调用方决定）
 *
 * 越界保护：下标经由 [AppTabSpec.safeSelectedIndex] 归一（空列表 → -1，越界回落边界）。
 */
class AppTabStrip @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val itemsState = mutableStateOf<List<String>>(emptyList())
    private val selectedIndexState = mutableIntStateOf(0)
    private val scrollableState = mutableStateOf(true)

    /**
     * 点击回调。只回传下标，不区分单选/多选——
     * 多选筛选由调用方自己在 [setSelectedIndex] 里维护多个选中项。
     */
    var onSelected: ((Int) -> Unit)? = null

    /** 当前选中下标（越界时已归一）。 */
    val selectedIndex: Int
        get() = AppTabSpec.safeSelectedIndex(selectedIndexState.intValue, itemsState.value.size)

    private val composeView = ComposeView(context).apply {
        // 跟随宿主 View 生命周期销毁组合，避免 Fragment 复用残留
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            LegadoTheme {
                AppTabRow(
                    items = itemsState.value,
                    selectedIndex = selectedIndexState.intValue,
                    onSelected = { index ->
                        // 先落自身选中态（与 TabLayout「点击即选中」一致），再通知业务
                        selectedIndexState.intValue = index
                        onSelected?.invoke(index)
                    },
                    scrollable = scrollableState.value
                )
            }
        }
    }

    init {
        addView(
            composeView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        )
    }

    /** 设置标签列表；列表变化后把越界下标归一，避免选中项丢失或指向不存在项。 */
    fun setItems(items: List<String>) {
        itemsState.value = items
        selectedIndexState.intValue =
            AppTabSpec.safeSelectedIndex(selectedIndexState.intValue, items.size)
    }

    /** 设置选中下标（越界自动归一）。 */
    fun setSelectedIndex(index: Int) {
        selectedIndexState.intValue = AppTabSpec.safeSelectedIndex(index, itemsState.value.size)
    }

    /** 是否允许横向滚动（行为参数，不改变外观）；标签较少时可关掉以省一层滚动容器。 */
    fun setScrollable(scrollable: Boolean) {
        scrollableState.value = scrollable
    }
}

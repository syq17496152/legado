package io.legado.app.ui.widget

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ImageButton
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.help.config.TopBarConfig
import io.legado.app.lib.theme.primaryTextColor
import java.util.WeakHashMap

/**
 * 框架 Toolbar 溢出菜单 → [ModernActionPopup] 桥（AD-06）。
 *
 * 背景：`Toolbar` 的 overflow 由 `Style.PopupMenu` 承载——`android:popupBackground=@drawable/bg_popup_menu`
 * （`<solid @color/background_menu>`）+ `android:itemTextAppearance=@style/Style.MenuItemText`
 * （`@color/menu_color_default`）。这些是 **XML 静态资源**，只随 `values/` 与 `values-night/` 切两档固定灰，
 * 不读 `ThemeStore`，因此装扮中心换主题包/换日夜后颜色不变（用户实证）。
 *
 * 做法：菜单仍照旧 inflate 到宿主 Toolbar（保留 `alwaysShow` 一级图标与
 * `onCompatOptionsItemSelected` 分发不变）；在 `onPrepareOptionsMenu` 里：
 * 1. [reset] —— 恢复上一轮被本桥收起的项，让宿主 `upMenu()` 的可见性判定重新生效；
 * 2. 宿主 `upMenu()` 刷新 isVisible/isChecked/isEnabled；
 * 3. [sync] —— 把「将进入框架溢出」的可见项从 Toolbar 收起，注入一个 alwaysShow 的「更多」桥接项
 *    （`actionView` 作锚点），点击弹主题化 [ModernActionPopup]；条目快照来自被收起的 `MenuItem`，
 *    点击仍回调宿主（由宿主转 `onCompatOptionsItemSelected`），二级子菜单以二级弹层呈现。
 *
 * 不使用「覆盖框架 overflow 按钮点击」的做法：overflow 按钮由 `ActionMenuView` 内部创建/重建，
 * 结构不稳定；收起条目 + 自建锚点只依赖公开 `Menu` API。
 */
object ThemedOverflowMenu {

    /** 桥接项 id：资源 id 在 0x7fxxxxxx 段，取一个不会碰撞的常量 */
    private const val BRIDGE_ITEM_ID = 0x0F0F_0001

    /**
     * 桥接项排序值（**不可用 `Int.MAX_VALUE`**）。
     *
     * AppCompat `MenuBuilder` 把 order 编码为「category 高位(第 16–31 位) + 同级序号(低 16 位)」，
     * `getOrdering()` 要求 `order ushr 16 ∈ [0, sCategoryToOrder.length)`（1.7.1 实测长度 6 ⇒ 0..5），
     * 越界即抛 `IllegalArgumentException: order does not contain a valid category.`
     * （真机铁证 2026-12-14：漫画/图片阅读页 `upMenu → sync → menu.add(…, Int.MAX_VALUE, …)` 必崩，
     * `Int.MAX_VALUE ushr 16 = 32767` 远超上界）。
     * 取 category=3（SECONDARY：权重 3，排在无 category 的常规条目之后）+ 低 16 位全 1 ⇒ 稳定排最后。
     */
    internal const val BRIDGE_ORDER = 0x3_FFFF

    /** 上一轮被本桥收起的项（reset 时恢复） */
    private val hiddenItems = WeakHashMap<Menu, MutableList<MenuItem>>()

    /** 每个菜单当前的弹层句柄（关闭上一次，避免叠加） */
    private val handles = WeakHashMap<Menu, ModernActionPopup.Handle?>()

    /** 在读 `upMenu()` 之前调用：把上一轮收起的项恢复为可见，交由宿主重新判定 */
    fun reset(menu: Menu) {
        hiddenItems.remove(menu)?.forEach { it.isVisible = true }
        menu.findItem(BRIDGE_ITEM_ID)?.let { menu.removeItem(it.itemId) }
    }

    /**
     * 在 `upMenu()` 之后调用：收起将进入框架溢出的可见项，注入主题化「更多」桥接项。
     * 无溢出项时只清理桥接项（如经典发现页只有 1 个 always 项）。
     */
    @SuppressLint("RestrictedApi")
    fun sync(context: Context, menu: Menu, onItemClick: (MenuItem) -> Boolean) {
        val candidates = ArrayList<MenuItem>()
        for (index in 0 until menu.size()) {
            val item = menu.getItem(index)
            if (item.itemId == BRIDGE_ITEM_ID) continue
            // requiresOverflow：非 alwaysShow 且 actionView 未展开 ⇒ 框架会塞进溢出菜单
            val requiresOverflow = (item as? MenuItemImpl)?.requiresOverflow() == true
            if (!isOverflowCandidate(item.isVisible, requiresOverflow)) continue
            candidates.add(item)
        }
        menu.findItem(BRIDGE_ITEM_ID)?.let { menu.removeItem(it.itemId) }
        if (candidates.isEmpty()) {
            hiddenItems.remove(menu)
            return
        }
        candidates.forEach { it.isVisible = false }
        hiddenItems[menu] = candidates

        val bridge = menu.add(Menu.NONE, BRIDGE_ITEM_ID, BRIDGE_ORDER, context.getString(R.string.more))
        bridge.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        val anchor = LayoutInflater.from(context)
            .inflate(R.layout.view_action_button, null, false) as ImageButton
        anchor.contentDescription = context.getString(R.string.more)
        anchor.setImageDrawable(
            ContextCompat.getDrawable(context, TopBarConfig.Icons.more)
                ?.mutate()
                ?.apply { setTint(context.primaryTextColor) }
        )
        bridge.actionView = anchor
        anchor.setOnClickListener {
            // 快照在被收起后仍持有最新状态（upMenu 已刷新），点击直接回调宿主
            handles[menu] = ModernActionPopup.show(
                anchor,
                buildActions(candidates, menu, anchor, onItemClick),
                handles[menu]
            )
        }
    }

    /** 页面销毁时清理，避免 WeakHashMap 里残留旧菜单快照 */
    fun clear(menu: Menu) {
        hiddenItems.remove(menu)
        handles.remove(menu)
    }

    private fun buildActions(
        items: List<MenuItem>,
        menu: Menu,
        anchor: View,
        onItemClick: (MenuItem) -> Boolean
    ): List<ModernActionPopup.Action> = items.map { item ->
        ModernActionPopup.Action(
            title = item.title?.toString().orEmpty(),
            checked = item.isChecked,
            enabled = item.isEnabled
        ) {
            val children = item.subMenu?.let { sub ->
                (0 until sub.size()).map { sub.getItem(it) }
            }.orEmpty()
            if (children.isNotEmpty()) {
                // 二级子菜单（如阅读页「正文处理」）：弹二级层，避免误执行父项动作
                handles[menu] = ModernActionPopup.show(
                    anchor,
                    buildActions(children, menu, anchor, onItemClick),
                    handles[menu]
                )
            } else {
                onItemClick(item)
            }
        }
    }
}

/**
 * 溢出候选判定（纯函数，便于单测）：只有**可见**且**框架会塞进溢出菜单**的项才需要桥接收起；
 * 不可见项（`upMenu()` 判定为当前场景不适用）既不该在框架溢出出现，也不该在主题化弹层出现。
 */
internal fun isOverflowCandidate(isVisible: Boolean, requiresOverflow: Boolean): Boolean =
    isVisible && requiresOverflow

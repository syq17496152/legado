package io.legado.app.ui.main.rss

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.RssSource
import io.legado.app.databinding.ItemRssBinding
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.source.getAbsoluteIcon
import io.legado.app.lib.theme.UiCorner
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.titleTypeface
import splitties.views.onLongClick
import io.legado.app.ui.widget.ModernActionPopup

class RssAdapter(
    context: Context,
    private val fragment: Fragment,
    private val callBack: CallBack,
    private val lifecycle: Lifecycle
) : RecyclerAdapter<RssSource, ItemRssBinding>(context) {

    private var menuPopup: ModernActionPopup.Handle? = null

    /** F28：存在未读文章的源 URL 集合（由 RssFragment 统一查询后注入，避免逐项查询） */
    var unreadOrigins: Set<String> = emptySet()

    override fun getViewBinding(parent: ViewGroup): ItemRssBinding {
        return ItemRssBinding.inflate(inflater, parent, false).apply {
            // F28：未读圆点底色（accent 单源 + 半径=尺寸一半，尺寸与布局同源 dimen）
            val dotSize = context.resources.getDimensionPixelSize(R.dimen.rss_unread_dot_size)
            dotUnread.background =
                UiCorner.opaqueRounded(context.accentColor, dotSize / 2f)
        }
    }

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemRssBinding,
        item: RssSource,
        payloads: MutableList<Any>
    ) {
        binding.apply {
            // rss-classic-layout-align S4：视效对齐书架基线——主题圆角（替代 XML 硬编码 12dp）+ 主题标题字体
            ivIcon.setCornerRadius(UiCorner.actionRadius(context).toInt())
            tvName.typeface = context.titleTypeface()
            tvName.text = item.sourceName
            // F28：未读圆点（该源存在未读文章时显示；contentDescription 提供无障碍语义与真机可断言锚点）
            dotUnread.visibility =
                if (unreadOrigins.contains(item.sourceUrl)) View.VISIBLE else View.GONE
            val options = RequestOptions()
                .set(OkHttpModelLoader.sourceOriginOption, item.sourceUrl)
            ImageLoader.load(fragment, lifecycle, item.getAbsoluteIcon())
                .apply(options)
                .centerCrop()
                .placeholder(R.drawable.image_rss)
                .error(R.drawable.image_rss)
                .into(ivIcon)
        }
    }

    override fun registerListener(holder: ItemViewHolder, binding: ItemRssBinding) {
        binding.apply {
            root.setOnClickListener {
                getItemByLayoutPosition(holder.layoutPosition)?.let {
                    callBack.openRss(it)
                }
            }
            root.onLongClick {
                getItemByLayoutPosition(holder.layoutPosition)?.let {
                    showMenu(ivIcon, it)
                }
            }
        }
    }

    private fun showMenu(view: View, rssSource: RssSource) {
        menuPopup = ModernActionPopup.showFromMenu(
            anchor = view,
            menuRes = R.menu.rss_main_item,
            previousPopup = menuPopup,
            prepare = {
                findItem(R.id.menu_login)?.isVisible = !rssSource.loginUrl.isNullOrBlank()
            }
        ) {
            when (it.itemId) {
                R.id.menu_edit -> callBack.edit(rssSource)
                R.id.menu_top -> callBack.toTop(rssSource)
                R.id.menu_login -> callBack.login(rssSource)
                R.id.menu_move_recycle -> callBack.moveToRecycleBin(rssSource)
                R.id.menu_del -> callBack.del(rssSource)
                R.id.menu_disable -> callBack.disable(rssSource)
            }
            true
        }
    }

    interface CallBack {
        fun openRss(rssSource: RssSource)
        fun edit(rssSource: RssSource)
        fun toTop(rssSource: RssSource)
        fun login(rssSource: RssSource)
        fun del(rssSource: RssSource)
        fun moveToRecycleBin(rssSource: RssSource)
        fun disable(rssSource: RssSource)
    }
}

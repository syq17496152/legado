package io.legado.app.ui.book.read.paragraph

import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.reader.ParagraphDocument
import io.legado.app.ui.book.read.paragraph.ParagraphReadView.Companion.PAYLOAD_STYLE
import io.legado.app.utils.dpToPx

/**
 * R-01：段落流 Adapter（段落 TextView / 图片 ImageView 两类 item）。
 *
 * 样式全部从 [ReadBookConfig] 实时读取（字号/字色/行距/段距/内边距），
 * 主题变化只需 `notifyItemRangeChanged(PAYLOAD_STYLE)`，不重建数据。
 */
class ParagraphAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var blocks: List<ParagraphDocument.Block> = emptyList()

    fun submit(newBlocks: List<ParagraphDocument.Block>) {
        blocks = newBlocks
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = blocks.size

    override fun getItemViewType(position: Int): Int =
        if (blocks[position].isImage) TYPE_IMAGE else TYPE_TEXT

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return if (viewType == TYPE_IMAGE) {
            val imageView = ImageView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            ImageHolder(imageView)
        } else {
            val textView = TextView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                gravity = Gravity.START
                setTextIsSelectable(false)
            }
            TextHolder(textView)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        bind(holder, blocks[position])
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_STYLE)) {
            bind(holder, blocks[position])
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private fun bind(holder: RecyclerView.ViewHolder, block: ParagraphDocument.Block) {
        val textSize = ReadBookConfig.textSize
        val textColor = ReadBookConfig.textColor
        val lineSpacing = ReadBookConfig.lineSpacingExtra
        when (holder) {
            is TextHolder -> {
                val view = holder.view
                view.textSize = textSize.toFloat()
                view.setTextColor(textColor)
                view.setLineSpacing(lineSpacing.toFloat(), 1f)
                // 段首缩进两个全角空格（与分页模式正文观感一致）
                view.text = INDENT + block.text
                view.setPadding(0, 0, 0, lineSpacing)
                view.setTextIsSelectable(false)
                view.includeFontPadding = false
            }

            is ImageHolder -> {
                val view = holder.view
                view.setPadding(0, dp(4), 0, dp(4))
                // 只对"宽高都未测量"的复用位设置，避免每次绑定都重置大图
                if (view.tag != block.imageUrl) {
                    view.tag = block.imageUrl
                    ImageLoader.load(view.context, block.imageUrl)
                        .placeholder(Color.TRANSPARENT)
                        .into(view)
                }
            }
        }
    }

    private fun dp(value: Int): Int = value.dpToPx()

    private class TextHolder(val view: TextView) : RecyclerView.ViewHolder(view)
    private class ImageHolder(val view: ImageView) : RecyclerView.ViewHolder(view)

    companion object {
        private const val TYPE_TEXT = 0
        private const val TYPE_IMAGE = 1

        /** 段首缩进（两个全角空格） */
        private const val INDENT = "\u3000\u3000"
    }
}

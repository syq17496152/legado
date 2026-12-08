package io.legado.app.ui.video

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.video.UnsupportedEpisodesStore
import io.legado.app.help.video.WatchedEpisodesStore
import io.legado.app.lib.theme.ThemeStore.Companion.accentColor
import io.legado.app.model.VideoPlay

class ChapterAdapter(
    private var chapters: List<BookChapter>,
    private var selectedPosition: Int = -1,
    private val isVolume: Boolean = false,
    private val chapterLayoutRes: Int = R.layout.item_video_chapter,
    private val onChapterClick: (BookChapter, Int) -> Unit
) : RecyclerView.Adapter<ChapterAdapter.ChapterViewHolder>() {

    private companion object {
        /** CT-10：已看集文字色（70% 白，弱于未看的纯白、又不抢选中态 accent） */
        val WATCHED_COLOR = 0xB3FFFFFF.toInt()
        /** P-04：已知不可播集文字色（40% 白，比已看更弱，视觉上「置灰」） */
        val UNSUPPORTED_COLOR = 0x66FFFFFF
    }

    /**
     * CT-10：已看集缓存（解码一次，标记/换书时刷新）。
     * 逐项 bind 时不再反复解析 JSON。
     */
    private var watchedMap: Map<String, List<Int>> =
        WatchedEpisodesStore.decode(VideoPlay.watchedEpisodesJson)

    /** P-04 / 9.6.4：已知不可播集缓存（同 watchedMap 生命周期刷新） */
    private var unsupportedMap: Map<String, List<Int>> =
        UnsupportedEpisodesStore.decode(VideoPlay.unsupportedEpisodesJson)

    private fun refreshWatched() {
        watchedMap = WatchedEpisodesStore.decode(VideoPlay.watchedEpisodesJson)
        unsupportedMap = UnsupportedEpisodesStore.decode(VideoPlay.unsupportedEpisodesJson)
    }

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int
    ): ChapterViewHolder {
        val resourceId = if (isVolume) {
            R.layout.item_video_chapter_volume
        } else {
            chapterLayoutRes
        }
        val view = LayoutInflater.from(parent.context)
            .inflate(resourceId, parent, false)
        return ChapterViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChapterViewHolder, position: Int) {
        if (position >= 0 && position < chapters.size) {
            holder.bind(chapters[position], position == selectedPosition)
        }
    }

    override fun getItemCount(): Int = chapters.size

    fun updateSelectedPosition(newPosition: Int) {
        if (newPosition < 0 || newPosition >= chapters.size) {
            return
        }
        // CT-10：打开某集即记为已看（与续播点分离）
        chapters[newPosition].let {
            WatchedEpisodesStore.markWatched(it.bookUrl, it.index)
        }
        refreshWatched()
        val oldPosition = selectedPosition
        selectedPosition = newPosition
        if (oldPosition >= 0 && oldPosition < chapters.size) {
            notifyItemChanged(oldPosition)
        }
        notifyItemChanged(newPosition)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun updateData(newToc: List<BookChapter>?) {
        this.chapters = newToc ?: return
        refreshWatched() // CT-10：换书/换目录后重算已看标记
        notifyDataSetChanged() //全量更新
    }

    inner class ChapterViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvChapterName: TextView = itemView.findViewById(R.id.tvChapterName)

        fun bind(chapter: BookChapter, isSelected: Boolean) {
            tvChapterName.text = chapter.title
            // video-player-image-enhance 样式专项：章节列表为播放页悬浮控件，对齐悬浮层例外体系（同 RssEpisodeAdapter）
            if (isSelected) {
                tvChapterName.setTextColor(accentColor)
                val accent = accentColor
                tvChapterName.background = GradientDrawable().apply {
                    cornerRadius = 12f * itemView.resources.displayMetrics.density
                    setColor(Color.argb(0x33, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }
            } else {
                // CT-10：已看集用低饱和色区分（与选中态 accent 不冲突）
                val watched = WatchedEpisodesStore.isWatched(watchedMap, chapter.bookUrl, chapter.index)
                // P-04：已知不可播集优先置灰（比已看更弱），仍可点击（换线路可能恢复）
                val unsupported = UnsupportedEpisodesStore.isUnsupported(
                    unsupportedMap, chapter.bookUrl, chapter.index
                )
                tvChapterName.setTextColor(
                    when {
                        unsupported -> UNSUPPORTED_COLOR
                        watched -> WATCHED_COLOR
                        else -> Color.WHITE
                    }
                )
                tvChapterName.setBackgroundResource(R.drawable.bg_overlay_button)
            }
            itemView.setOnClickListener {
                val previousPosition = selectedPosition
                selectedPosition = bindingAdapterPosition
                if (previousPosition >= 0) {
                    notifyItemChanged(previousPosition) //更新之前的
                }
                if (selectedPosition >= 0) {
                    notifyItemChanged(selectedPosition) //更新当前选中的
                }
                onChapterClick(chapter, selectedPosition)
            }
        }
    }
}
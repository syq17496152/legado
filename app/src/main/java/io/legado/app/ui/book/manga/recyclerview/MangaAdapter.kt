package io.legado.app.ui.book.manga.recyclerview

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.util.SparseArray
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.annotation.IntRange
import androidx.core.util.size
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.AsyncListDiffer
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.Glide
import com.bumptech.glide.ListPreloader.PreloadModelProvider
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter.Companion.TYPE_FOOTER_VIEW
import io.legado.app.databinding.ItemBookMangaEdgeBinding
import io.legado.app.databinding.ItemBookMangaPageBinding
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.help.manga.MangaTilePlanner
import io.legado.app.model.BookCover
import io.legado.app.model.ReadManga
import io.legado.app.ui.book.manga.config.MangaColorFilterConfig
import io.legado.app.ui.book.manga.entities.EpaperTransformation
import io.legado.app.ui.book.manga.entities.GrayscaleTransformation
import io.legado.app.ui.book.manga.entities.MangaPage
import io.legado.app.ui.book.manga.entities.ReaderLoading
import io.legado.app.utils.dpToPx


class MangaAdapter(private val context: Context) :
    RecyclerView.Adapter<RecyclerView.ViewHolder>(), PreloadModelProvider<Any> {

    private val inflater: LayoutInflater = LayoutInflater.from(context)
    private lateinit var mConfig: MangaColorFilterConfig
    private var mTransformation: BitmapTransformation? = null
    private var currentMangaEInkThreshold = 0

    companion object {
        private const val LOADING_VIEW = 0
        private const val CONTENT_VIEW = 1

        /** T1-36：切条规划表上限（超出后清理，防极端会话膨胀） */
        private const val MAX_TILE_PLAN_ENTRIES = 64
    }

    var isHorizontal = false

    private val mDiffCallback: DiffUtil.ItemCallback<Any> = object : DiffUtil.ItemCallback<Any>() {
        override fun areItemsTheSame(oldItem: Any, newItem: Any): Boolean {
            return if (oldItem is ReaderLoading && newItem is ReaderLoading) {
                newItem.mMessage == oldItem.mMessage
            } else if (oldItem is MangaPage && newItem is MangaPage) {
                // T1-36：同一页切条后 URL 相同，必须叠加条序号才能区分（否则各条被判定为同一项）
                oldItem.mImageUrl == newItem.mImageUrl &&
                        oldItem.chapterIndex == newItem.chapterIndex &&
                        oldItem.index == newItem.index &&
                        oldItem.tileIndex == newItem.tileIndex
            } else false
        }

        override fun areContentsTheSame(oldItem: Any, newItem: Any): Boolean {
            return if (oldItem is ReaderLoading && newItem is ReaderLoading) {
                oldItem == newItem
            } else if (oldItem is MangaPage && newItem is MangaPage) {
                oldItem == newItem
            } else false
        }
    }

    private val mDiffer = AsyncListDiffer(this, mDiffCallback)

    fun getItem(@IntRange(from = 0) position: Int) = mDiffer.currentList.getOrNull(position)

    fun getItems() = mDiffer.currentList

    fun isEmpty() = mDiffer.currentList.isEmpty()

    fun isNotEmpty() = !isEmpty()

    //全部替换数据
    fun submitList(contents: List<Any>, runnable: Runnable? = null) {
        // T1-36：只保留「当前章节」的长图切条规划（跨章保留会让 pos→列表位置换算失真，导致跳页）
        pruneTilePlans()
        mDiffer.submitList(applyTiles(contents), runnable)
    }

    /** T1-36 长图切条规划：key=(chapterIndex|index|url) → 各条区域 */
    private val tilePlans = HashMap<String, List<MangaTilePlanner.TileRegion>>()

    private fun tileKey(item: MangaPage): String =
        "${item.chapterIndex}|${item.index}|${item.mImageUrl}"

    /** 只保留当前章节的规划（其它章节的项已不在当前阅读位置附近） */
    private fun pruneTilePlans() {
        val chapterIndex = ReadManga.durChapterIndex
        val iterator = tilePlans.keys.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (!key.startsWith("$chapterIndex|")) iterator.remove()
        }
    }

    /**
     * 探测到长图：登记切条规划并把 1 页展开为 N 条（回调来自 MangaVH）。
     */
    /** OOM v6.6：最近一次切条预算对应的压力档；档位变化时清空旧规划并按新预算重算。 */
    private var tilePlanLevel: io.legado.app.help.MemoryPressure.PressureLevel? = null

    internal fun onLongImageDetected(item: MangaPage, imgWidth: Int, imgHeight: Int) {
        val level = io.legado.app.help.MemoryPressure.currentLevel
        if (level != tilePlanLevel) {
            tilePlanLevel = level
            tilePlans.clear()
        }
        val key = tileKey(item)
        if (tilePlans.containsKey(key)) return
        val metrics = context.resources.displayMetrics
        // 弹性预算：宽裕 6MB / 正常 4MB / 紧张 2.2MB / 危急 1.2MB（下限 512KB）。
        val tileBudget = io.legado.app.help.memory.MemoryBudget.scaleBytesInt(
            MangaTilePlanner.DEFAULT_MAX_TILE_BYTES,
            level
        ).coerceAtLeast(512 * 1024)
        val plan = MangaTilePlanner.plan(
            imgWidth = imgWidth,
            imgHeight = imgHeight,
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            maxTileBytes = tileBudget,
        )
        if (plan.size <= 1) return
        tilePlans[key] = plan
        if (tilePlans.size > MAX_TILE_PLAN_ENTRIES) {
            // 极端会话兜底：规划表不无限增长
            pruneTilePlans()
            if (tilePlans.size > MAX_TILE_PLAN_ENTRIES) tilePlans.clear()
        }
        mDiffer.submitList(applyTiles(mDiffer.currentList))
    }

    /** 关闭长图分条：清空规划并折叠回整图 */
    fun clearLongImageSplit() {
        if (tilePlans.isEmpty()) return
        tilePlans.clear()
        mDiffer.submitList(applyTiles(mDiffer.currentList))
    }

    /** 按规划展开长图页（保持页码 index 不变，仅增加条项） */
    private fun applyTiles(list: List<Any>): List<Any> = list.flatMap { item ->
        if (item !is MangaPage || item.tileCount > 1) {
            listOf(item)
        } else {
            val plan = tilePlans[tileKey(item)]
            if (plan == null || plan.size <= 1) {
                listOf(item)
            } else {
                plan.mapIndexed { index, region ->
                    item.copy(
                        tileIndex = index,
                        tileCount = plan.size,
                        tileTop = region.top,
                        tileHeight = region.height,
                    )
                }
            }
        }
    }

    inner class PageViewHolder(binding: ItemBookMangaPageBinding) :
        MangaVH<ItemBookMangaPageBinding>(binding, context) {

        init {
            initComponent(
                binding.loading,
                binding.image,
                binding.progress,
                binding.retry,
                binding.flProgress
            )
            binding.retry.setOnClickListener {
                val item = mDiffer.currentList[layoutPosition]
                if (item is MangaPage) {
                    val isLastImage = item.imageCount > 0 && item.index == item.imageCount - 1
                    if (item.tileCount > 1) {
                        loadTile(item, isLastImage, mTransformation)
                    } else {
                        loadImageWithRetry(
                            item.mImageUrl, isHorizontal, isLastImage, mTransformation
                        )
                    }
                }
            }
        }

        fun onBind(item: MangaPage) {
            setImageColorFilter()
            val isLastImage = item.imageCount > 0 && item.index == item.imageCount - 1
            if (item.tileCount > 1) {
                // T1-36：长图分条（区域解码 + 离屏回收）
                loadTile(item, isLastImage, mTransformation)
            } else {
                loadImageWithRetry(item.mImageUrl, isHorizontal, isLastImage, mTransformation)
                // 与整图加载并行探测：确为长图时由 adapter 展开为 N 条
                probeLongImageIfNeeded(item, isHorizontal)
            }
        }

        fun setImageColorFilter() {
            require(
                mConfig.r in 0..255 &&
                        mConfig.g in 0..255 &&
                        mConfig.b in 0..255 &&
                        mConfig.a in 0..255
            ) {
                "ARGB values must be between 0-255"
            }
            val matrix = floatArrayOf(
                (255 - mConfig.r) / 255f, 0f, 0f, 0f, 0f,
                0f, (255 - mConfig.g) / 255f, 0f, 0f, 0f,
                0f, 0f, (255 - mConfig.b) / 255f, 0f, 0f,
                0f, 0f, 0f, (255 - mConfig.a) / 255f, 0f
            )
            binding.image.colorFilter = ColorMatrixColorFilter(ColorMatrix(matrix))
        }
    }

    inner class PageMoreViewHolder(val binding: ItemBookMangaEdgeBinding) :
        RecyclerView.ViewHolder(binding.root) {
        fun onBind(item: ReaderLoading) {
            val message = item.mMessage
            binding.text.text = message
            itemView.updateLayoutParams {
                height = if (item.isVolume) {
                    MATCH_PARENT
                } else {
                    96.dpToPx()
                }
            }
        }
    }


    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when {
            viewType >= TYPE_FOOTER_VIEW -> {
                ItemViewHolder(footerItems.get(viewType).invoke(parent))
            }

            viewType == LOADING_VIEW -> {
                PageMoreViewHolder(ItemBookMangaEdgeBinding.inflate(inflater, parent, false))
            }

            viewType == CONTENT_VIEW -> {
                PageViewHolder(ItemBookMangaPageBinding.inflate(inflater, parent, false)).also { vh ->
                    // T1-36：探测到长图后展开为多条（回调发生在主线程）
                    vh.onLongImageDetected = { page, imgWidth, imgHeight ->
                        onLongImageDetected(page, imgWidth, imgHeight)
                    }
                }
            }

            else -> error("Unknown view type!")
        }
    }

    override fun getItemCount(): Int = getActualItemCount() + getFooterCount()

    override fun getItemViewType(position: Int): Int {
        return when {
            isFooter(position) -> TYPE_FOOTER_VIEW + position - getActualItemCount()
            getItem(position) is MangaPage -> CONTENT_VIEW
            getItem(position) is ReaderLoading -> LOADING_VIEW
            else -> error("Unknown view type!")
        }
    }

    fun getFooterCount() = footerItems.size

    private fun isFooter(position: Int) = position >= getActualItemCount()

    override fun onViewRecycled(vh: RecyclerView.ViewHolder) {
        super.onViewRecycled(vh)
        when (vh) {
            is PageViewHolder -> {
                vh.cancelLoad()
                vh.itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = MATCH_PARENT
                }
                Glide.with(context).clear(vh.binding.image)
                if (vh.binding.image.tag is String) {
                    ProgressManager.removeListener(vh.binding.image.tag as String)
                }
            }
        }
    }

    override fun onBindViewHolder(vh: RecyclerView.ViewHolder, position: Int) {
        when (vh) {
            is PageViewHolder -> vh.onBind(getItem(position) as MangaPage)
            is PageMoreViewHolder -> vh.onBind(getItem(position) as ReaderLoading)
        }
    }


    private val footerItems: SparseArray<(parent: ViewGroup) -> ViewBinding> by lazy { SparseArray() }

    @Synchronized
    fun addFooterView(footer: ((parent: ViewGroup) -> ViewBinding)) {
        kotlin.runCatching {
            val index = getActualItemCount() + footerItems.size
            footerItems.put(TYPE_FOOTER_VIEW + footerItems.size, footer)
            notifyItemInserted(index)
        }
    }

    /**
     * 除去header和footer
     */
    fun getActualItemCount() = getItems().size

    @Synchronized
    fun removeFooterView(footer: ((parent: ViewGroup) -> ViewBinding)) {
        kotlin.runCatching {
            val index = footerItems.indexOfValue(footer)
            if (index >= 0) {
                footerItems.remove(index)
                notifyItemRemoved(getActualItemCount() + index - 2)
            }
        }
    }

    override fun getPreloadItems(position: Int): List<Any> {
        if (isEmpty() || position >= getItems().size) {
            return emptyList()
        }
        val item = getItems()[position]
        // T1-36：长图分条的整图预载会重新全量解码（正是要消除的内存峰值），跳过
        if (item is MangaPage && item.tileCount > 1) return emptyList()
        return listOf(item)
    }

    override fun getPreloadRequestBuilder(item: Any): RequestBuilder<*>? {
        if (item is MangaPage) {
            return BookCover.preloadManga(
                context,
                item.mImageUrl,
                sourceOrigin = ReadManga.book?.origin,
            )
        }
        return null
    }

    fun setMangaImageColorFilter(config: MangaColorFilterConfig) {
        mConfig = config
        notifyItemRangeChanged(0, itemCount)
    }

    fun enableMangaEInk(enable: Boolean, value: Int) {
        if (enable) {
            currentMangaEInkThreshold = value
            mTransformation = EpaperTransformation(currentMangaEInkThreshold)
        } else {
            mTransformation = null
        }
        notifyItemRangeChanged(0, itemCount)
    }

    fun updateThreshold(mangaEInkThreshold: Int) {
        if (currentMangaEInkThreshold != mangaEInkThreshold) {
            currentMangaEInkThreshold = mangaEInkThreshold
            mTransformation = EpaperTransformation(currentMangaEInkThreshold)
            notifyItemRangeChanged(0, itemCount)
        }
    }

    //开启灰色图片
    fun enableGray(enable: Boolean) {
        mTransformation = if (enable) {
            GrayscaleTransformation()
        } else {
            null
        }
        notifyItemRangeChanged(0, itemCount)
    }
}
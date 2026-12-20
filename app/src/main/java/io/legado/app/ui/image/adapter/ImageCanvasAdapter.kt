package io.legado.app.ui.image.adapter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.graphics.toArgb
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.ListPreloader
import com.bumptech.glide.Priority
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.databinding.ItemImageCanvasBinding
import io.legado.app.databinding.ItemImageCanvasDividerBinding
import io.legado.app.databinding.ItemImageCanvasFooterBinding
import io.legado.app.help.MemoryPressure
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.help.image.ImageSizeCache
import io.legado.app.help.manga.MangaTileDecoder
import io.legado.app.help.manga.MangaTilePlanner
import io.legado.app.help.memory.MemoryBudget
import io.legado.app.ui.image.ImageCanvasItem
import io.legado.app.ui.image.ImagePlay
import io.legado.app.ui.image.ImagePyramidLoader
import io.legado.app.ui.widget.compose.AppSemanticColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 图片垂直画布适配器（rss-image-canvas-rehab-20261214 重构）。
 *
 * 架构（对齐书源漫画 `MangaAdapter`/`MangaVH`，业界成熟范式）：
 * - 图片项为**静态 `ImageView`**，列表项不承载任何可消费拖拽手势的交互视图 ⇒ 垂直滚动由外层 RecyclerView 独占；
 * - 正常图走 Glide 采样解码 + `thumbnail` 渐进 + `crossfade` 淡入，边下边显示；
 * - 长图在**显示行**层面按 `MangaTilePlanner` 分片、`MangaTileDecoder` 区域解码（只解码可见分片，防 OOM）；
 * - 缩放/旋转统一在全屏大图模式（`ImageDetailAdapter`）内完成，画布内单击进入。
 *
 * 显示行 vs 快照（关键）：
 * `ImagePlay.allImageUrls` 保持「一张图一个条目」不变（横向查看器/保存/分享依赖它）；
 * 本适配器维护**派生显示行** `rows`：长图展开为 N 个分片行，其余一图一行 + 文章分隔行。
 * 因此**列表位置 ≠ 快照位置**，插入通知必须用适配器自身旧行数作起点（见 `onItemsAppended`）。
 */
class ImageCanvasAdapter(
    private val onItemClick: (listPosition: Int, sharedView: View) -> Unit,
    private val onItemLongClick: (url: String) -> Unit = {},
    private val onRetryClick: () -> Unit,
    private val onBackToTop: () -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>(), ListPreloader.PreloadModelProvider<Any> {

    companion object {
        const val TYPE_IMAGE = 0
        const val TYPE_LOADING = 1
        const val TYPE_ERROR = 2
        const val TYPE_NO_MORE = 3
        const val TYPE_ARTICLE_DIVIDER = 4

        /** 分页加载触发阈值（剩余未可见项数 ≤ 3 时触发下一篇加载） */
        const val PAGINATION_THRESHOLD = 3

        private const val TAG = AppLog.TAG_IMAGE_CANVAS
    }

    /** F179：footer 失败原因分类（footer 与逐项失败共用） */
    enum class ErrorCategory { NETWORK, PARSE, SOURCE }

    /** 加载状态（footer 显示） */
    sealed class LoadState {
        object IDLE : LoadState()
        object LOADING : LoadState()
        object SUCCESS : LoadState()
        data class ERROR(val error: Throwable) : LoadState()
        object NO_MORE : LoadState()
    }

    @Volatile
    private var currentLoadState: LoadState = LoadState.IDLE

    // ==================== 显示行模型 ====================

    private sealed interface Row
    private class ImageRow(
        val item: ImageCanvasItem.ImageItem,
        /** 分片区域（非长图为 null） */
        val region: MangaTilePlanner.TileRegion?
    ) : Row

    private class DividerRow(val item: ImageCanvasItem.ArticleDivider) : Row

    private data class TilePlan(
        val imgWidth: Int,
        val imgHeight: Int,
        val regions: List<MangaTilePlanner.TileRegion>
    )

    /** 长图分片规划：key = articleIndex|imageIndex|url */
    private val tilePlans = HashMap<String, TilePlan>()

    /** 派生显示行缓存（rowsDirty=true 时重建） */
    private var rows: List<Row> = emptyList()
    private var rowsDirty = true

    private fun tileKey(item: ImageCanvasItem.ImageItem) =
        "${item.articleIndex}|${item.imageIndex}|${item.url}"

    private fun rebuildRowsIfNeeded(): List<Row> {
        if (!rowsDirty) return rows
        val list = ArrayList<Row>(ImagePlay.allImageUrls.value.size)
        for (item in ImagePlay.allImageUrls.value) {
            when (item) {
                is ImageCanvasItem.ImageItem -> {
                    val plan = tilePlans[tileKey(item)]
                    if (plan != null && plan.regions.size > 1) {
                        plan.regions.forEach { region ->
                            list.add(ImageRow(item, region))
                        }
                    } else {
                        list.add(ImageRow(item, null))
                    }
                }

                is ImageCanvasItem.ArticleDivider -> list.add(DividerRow(item))
            }
        }
        rows = list
        rowsDirty = false
        return rows
    }

    // ==================== 防盗链头（与 ImagePlay 全局态解耦） ====================

    private var explicitSourceOrigin: String? = null
    private var explicitArticleLinks: Map<Int, String>? = null

    fun setAntiLeechHeaders(sourceOrigin: String?, articleLinks: Map<Int, String>?) {
        explicitSourceOrigin = sourceOrigin
        explicitArticleLinks = articleLinks
        AppLog.putDebugWithTag(
            TAG,
            "setAntiLeechHeaders: hasOrigin=${sourceOrigin != null} linkCount=${articleLinks?.size ?: 0}",
            level = AppLog.Level.INFO
        )
    }

    private fun resolveSourceOrigin(): String? =
        explicitSourceOrigin ?: ImagePlay.rssSource?.sourceUrl

    private fun resolveArticleLink(articleIndex: Int): String? =
        explicitArticleLinks?.get(articleIndex)
            ?: ImagePlay.rssArticles?.getOrNull(articleIndex)?.link

    private fun buildOptions(origin: String?, referer: String?): RequestOptions =
        RequestOptions().apply {
            origin?.let { set(OkHttpModelLoader.sourceOriginOption, it) }
            referer?.let { set(OkHttpModelLoader.refererOption, it) }
        }

    // ==================== 长图展开（适配器级协程，回收 ViewHolder 不丢结果） ====================

    private val probeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var recyclerViewRef: java.lang.ref.WeakReference<RecyclerView>? = null

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        recyclerViewRef = java.lang.ref.WeakReference(recyclerView)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        recyclerViewRef = null
        probeScope.cancel()
    }

    /**
     * UI 数据追加后调用（主线程）：以适配器**自身旧行数**为插入起点通知，避免长图分片后位置错位。
     */
    fun onItemsAppended() {
        val old = rows.size
        rowsDirty = true
        val new = rebuildRowsIfNeeded().size
        if (new > old) notifyItemRangeInserted(old, new - old)
    }

    /** 数据源被清空/重置后调用（刷新）：重建显示行并整表刷新。 */
    fun onDataReset() {
        tilePlans.clear()
        rowsDirty = true
        rebuildRowsIfNeeded()
        notifyDataSetChanged()
    }

    private fun expandToTiles(
        item: ImageCanvasItem.ImageItem,
        imgWidth: Int,
        imgHeight: Int,
        regions: List<MangaTilePlanner.TileRegion>
    ) {
        val key = tileKey(item)
        if (tilePlans.containsKey(key)) return
        tilePlans[key] = TilePlan(imgWidth, imgHeight, regions)
        rowsDirty = true
        val rv = recyclerViewRef?.get() ?: return
        val lm = rv.layoutManager as? LinearLayoutManager
        val first = lm?.findFirstVisibleItemPosition() ?: -1
        val firstView = if (first >= 0) lm?.findViewByPosition(first) else null
        val offset = firstView?.top ?: 0
        notifyDataSetChanged()
        if (first >= 0) {
            rv.post { lm?.scrollToPositionWithOffset(first, offset) }
        }
        AppLog.putDebugWithTag(
            TAG,
            "LongImage: expanded tiles=${regions.size} imgH=$imgHeight pos=${item.imageIndex}",
            level = AppLog.Level.INFO
        )
    }

    // ==================== Footer 状态 ====================

    fun setLoadState(state: LoadState) {
        currentLoadState = state
        val footerPos = rebuildRowsIfNeeded().size
        if (footerPos >= 0) notifyItemChanged(footerPos)
        AppLog.putDebugWithTag(TAG, "LoadState: ${state.javaClass.simpleName}", level = AppLog.Level.INFO)
    }

    fun classifyError(error: Throwable): ErrorCategory {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 8) {
            when (cur) {
                is java.net.UnknownHostException,
                is java.net.ConnectException,
                is java.net.SocketTimeoutException,
                is java.net.NoRouteToHostException,
                is javax.net.ssl.SSLException,
                is com.bumptech.glide.load.HttpException -> return ErrorCategory.NETWORK
            }
            cur = cur.cause
            depth++
        }
        val msg = error.message.orEmpty()
        if (msg.contains("empty list", ignoreCase = true) || msg.contains("解析")) {
            return ErrorCategory.PARSE
        }
        return ErrorCategory.SOURCE
    }

    // ==================== RecyclerView.Adapter ====================

    override fun getItemCount(): Int = rebuildRowsIfNeeded().size + 1

    override fun getItemViewType(position: Int): Int {
        val rows = rebuildRowsIfNeeded()
        if (position >= rows.size) {
            return when (currentLoadState) {
                is LoadState.LOADING -> TYPE_LOADING
                is LoadState.ERROR -> TYPE_ERROR
                is LoadState.NO_MORE -> TYPE_NO_MORE
                else -> TYPE_LOADING
            }
        }
        return when (rows[position]) {
            is ImageRow -> TYPE_IMAGE
            is DividerRow -> TYPE_ARTICLE_DIVIDER
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_IMAGE -> ImageViewHolder(ItemImageCanvasBinding.inflate(inflater, parent, false))
            TYPE_ARTICLE_DIVIDER -> ArticleDividerViewHolder(
                ItemImageCanvasDividerBinding.inflate(inflater, parent, false)
            )

            else -> FooterViewHolder(
                ItemImageCanvasFooterBinding.inflate(inflater, parent, false),
                onRetryClick,
                onBackToTop,
                ::classifyError
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val rows = rebuildRowsIfNeeded()
        when (holder) {
            is ImageViewHolder -> (rows.getOrNull(position) as? ImageRow)?.let {
                holder.bind(it.item, it.region)
            }
            is ArticleDividerViewHolder ->
                (rows.getOrNull(position) as? DividerRow)?.let { holder.bind(it.item) }

            is FooterViewHolder -> holder.bind(currentLoadState)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        if (holder is ImageViewHolder) holder.onRecycled()
    }

    // ==================== PreloadModelProvider（视口预取） ====================

    override fun getPreloadItems(position: Int): List<Any> {
        val rows = rebuildRowsIfNeeded()
        val row = rows.getOrNull(position) as? ImageRow ?: return emptyList()
        // 长图分片行不预取（避免把整张超长图拉入缓存/内存）
        if (row.region != null) return emptyList()
        return listOf(row.item.url)
    }

    override fun getPreloadRequestBuilder(item: Any): RequestBuilder<*>? {
        val url = item as? String ?: return null
        val ctx = recyclerViewRef?.get()?.context ?: return null
        val articleIndex = ImagePlay.allImageUrls.value
            .firstOrNull { it is ImageCanvasItem.ImageItem && it.url == url }
            ?.let { (it as ImageCanvasItem.ImageItem).articleIndex }
        return ImageLoader.load(ctx, url)
            .apply(buildOptions(resolveSourceOrigin(), articleIndex?.let { resolveArticleLink(it) }))
            .override(screenWidthOf(ctx), maxDecodeHeightOf(ctx))
            .downsample(DownsampleStrategy.FIT_CENTER)
            .dontTransform()
            .diskCacheStrategy(DiskCacheStrategy.ALL)
    }

    // ==================== 位置映射（显示行 ↔ 图片索引） ====================

    /**
     * 显示行 position → 纯图片索引（0 起，忽略分片与分隔符）；-1 表示不是图片行。
     */
    fun listPositionToImageIndex(listPos: Int): Int {
        val rows = rebuildRowsIfNeeded()
        if (listPos !in rows.indices) return -1
        if (rows[listPos] !is ImageRow) return -1
        var imageIdx = -1
        val seen = HashSet<String>()
        for (i in 0..listPos) {
            val r = rows[i] as? ImageRow ?: continue
            if (seen.add(tileKey(r.item))) imageIdx++
        }
        return imageIdx
    }

    /**
     * 纯图片索引 → 显示行 position（该图第一行）；-1 表示未找到。
     */
    fun imageIndexToListPosition(imageIdx: Int): Int {
        val rows = rebuildRowsIfNeeded()
        var idx = -1
        val seen = HashSet<String>()
        for (i in rows.indices) {
            val r = rows[i] as? ImageRow ?: continue
            if (seen.add(tileKey(r.item))) idx++
            if (idx == imageIdx) return i
        }
        return -1
    }

    /** 画布页码元数据：当前文章内图片序号 + 总数。 */
    data class PageMeta(val articleIndex: Int, val indexInArticle: Int, val totalInArticle: Int)

    fun pageMetaAtRow(rowPos: Int): PageMeta? {
        val rows = rebuildRowsIfNeeded()
        val row = rows.getOrNull(rowPos) as? ImageRow ?: return null
        val articleIndex = row.item.articleIndex
        val total = ImagePlay.allImageUrls.value.count {
            it is ImageCanvasItem.ImageItem && it.articleIndex == articleIndex
        }
        return PageMeta(articleIndex, row.item.imageIndex, total)
    }

    // ==================== 尺寸辅助 ====================

    private fun screenWidthOf(ctx: Context): Int = ctx.resources.displayMetrics.widthPixels

    private fun maxDecodeHeightOf(ctx: Context): Int {
        val screenH = ctx.resources.displayMetrics.heightPixels
        val multiplier = MemoryBudget.upscaleOnly(
            ImagePyramidLoader.NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER,
            MemoryPressure.currentLevel
        )
        return screenH * multiplier
    }

    // ==================== 图片项 ViewHolder ====================

    inner class ImageViewHolder(
        val binding: ItemImageCanvasBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        private var currentUrl: String? = null
        private var currentItem: ImageCanvasItem.ImageItem? = null
        private var currentRegion: MangaTilePlanner.TileRegion? = null
        private var tileBitmap: Bitmap? = null
        private var loadJob: Job? = null
        private var progressTag: String? = null

        init {
            binding.btnItemRetry.setOnClickListener { retryCurrent() }
        }

        fun bind(item: ImageCanvasItem.ImageItem, region: MangaTilePlanner.TileRegion?) {
            currentUrl = item.url
            currentItem = item
            currentRegion = region

            // 复位复用残留
            loadJob?.cancel()
            loadJob = null
            recycleTileBitmap()
            hideItemError()
            hideItemLoading()
            hideProgress()
            if (isGlideUsable()) Glide.with(itemView.context).clear(binding.imageView)
            binding.imageView.setImageDrawable(null)

            val sourceOrigin = resolveSourceOrigin()
            val referer = resolveArticleLink(item.articleIndex)

            if (region != null) {
                // 长图分片行：高度由规划折算，区域解码
                val plan = tilePlans[tileKey(item)]
                val h = if (plan != null) {
                    MangaTilePlanner.displayHeight(region, plan.imgWidth, screenWidth())
                } else {
                    defaultHeight()
                }
                setItemHeight(h)
                showItemLoading()
                decodeTile(item, region, sourceOrigin, referer)
            } else {
                // 正常图：已知比例直接占位（防跳动），未知用默认高度待就绪校正
                val aspect = ImageSizeCache.getAspect(item.url)
                val h = if (aspect != null && aspect > 0f) {
                    clampHeight((screenWidth() * aspect).toInt())
                } else {
                    defaultHeight()
                }
                setItemHeight(h)
                showItemLoading()
                loadNormal(item, sourceOrigin, referer)
            }

            itemView.setOnClickListener { onItemClick(bindingAdapterPosition, binding.imageView) }
            itemView.setOnLongClickListener {
                currentUrl?.let { onItemLongClick(it) }
                true
            }
        }

        private fun loadNormal(
            item: ImageCanvasItem.ImageItem,
            sourceOrigin: String?,
            referer: String?
        ) {
            if (!isGlideUsable()) return
            showProgress(item.url)
            ImageLoader.load(itemView.context, item.url)
                .apply(buildOptions(sourceOrigin, referer))
                .override(screenWidth(), maxDecodeHeight())
                .downsample(DownsampleStrategy.FIT_CENTER)
                .dontTransform()
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .transition(DrawableTransitionOptions.withCrossFade(200))
                .priority(if (bindingAdapterPosition <= 1) Priority.HIGH else Priority.NORMAL)
                .thumbnail(0.1f)
                .listener(object : RequestListener<Drawable> {
                    override fun onResourceReady(
                        resource: Drawable,
                        model: Any,
                        target: Target<Drawable>?,
                        dataSource: DataSource,
                        isFirstResource: Boolean
                    ): Boolean {
                        if (currentUrl != item.url) return false
                        itemView.post {
                            if (currentUrl != item.url) return@post
                            // 分片行/已换绑：行高由分片规划决定，普通图比例不得覆盖
                            if (currentRegion != null) return@post
                            // 以真实渲染位图比例为准（Glide 已应用 EXIF 旋转）：始终校正行高并回写缓存纠错。
                            // setItemHeight 内部按值相等短路，因此已准确时不会触发布局。
                            val iw = resource.intrinsicWidth
                            val ih = resource.intrinsicHeight
                            if (iw > 0 && ih > 0) {
                                val realAspect = ih.toFloat() / iw.toFloat()
                                setItemHeight(clampHeight((screenWidth() * realAspect).toInt()))
                                ImageSizeCache.put(item.url, iw, ih)
                            }
                            hideItemLoading()
                            hideProgress()
                        }
                        // 显示成功后探测长图（磁盘缓存命中，不产生额外网络）
                        probeLongImage(item, sourceOrigin, referer)
                        return false
                    }

                    override fun onLoadFailed(
                        e: GlideException?,
                        model: Any?,
                        target: Target<Drawable>?,
                        isFirstResource: Boolean
                    ): Boolean {
                        if (currentUrl != item.url) return true
                        itemView.post {
                            if (currentUrl != item.url) return@post
                            hideItemLoading()
                            hideProgress()
                            showItemError(e)
                        }
                        return true
                    }
                })
                .into(binding.imageView)
        }

        /** 长图探测：放在正常图就绪后，`loadFile` 命中已写盘的 DATA 缓存。 */
        private fun probeLongImage(
            item: ImageCanvasItem.ImageItem,
            sourceOrigin: String?,
            referer: String?
        ) {
            if (tilePlans.containsKey(tileKey(item))) return
            val ctx = itemView.context.applicationContext
            val screenH = itemView.resources.displayMetrics.heightPixels
            val screenW = screenWidth()
            probeScope.launch {
                val file = kotlin.runCatching {
                    ImageLoader.loadFile(ctx, item.url)
                        .apply(buildOptions(sourceOrigin, referer))
                        .submit()
                        .get()
                }.getOrNull() ?: return@launch
                val display = ImagePyramidLoader.decodeDisplayBounds(file) ?: return@launch
                // 比例以 onResourceReady 的真实渲染尺寸为唯一权威，这里不得用原始 bounds 覆盖
                // （原始 bounds 未应用 EXIF 旋转，会写出转置比例 → 行高与真实显示不符 → 下方空白）。
                // EXIF 非正常方向：BitmapRegionDecoder 不应用 EXIF，分片会方向/比例错乱 ⇒ 回退整图 Glide 渲染。
                if (!display.exifNormal) {
                    AppLog.putDebugWithTag(
                        TAG,
                        "LongImage: skip split for non-normal EXIF img=${display.width}x${display.height}",
                        level = AppLog.Level.INFO
                    )
                    return@launch
                }
                // 分片判据：原规则（绝对高 > 3 屏）之外，折算高 > 4 屏的窄高图也强制分片，
                // 避免被 clampHeight 截断后压窄/压扁（本次拉伸变形修复）
                val aspectDisplayH = screenW.toLong() * display.height / display.width
                val clampLimit =
                    screenH.toLong() * ImagePyramidLoader.NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER
                val forceSplit = aspectDisplayH > clampLimit
                if (!forceSplit && !MangaTilePlanner.shouldSplit(display.height, screenH)) return@launch
                val budget = MemoryBudget.scaleBytesInt(
                    MangaTilePlanner.DEFAULT_MAX_TILE_BYTES,
                    MemoryPressure.currentLevel
                )
                val plan = MangaTilePlanner.plan(
                    display.width, display.height, screenW, screenH, budget, forceSplit
                )
                if (plan.size <= 1) return@launch
                val rv = recyclerViewRef?.get() ?: return@launch
                rv.post { expandToTiles(item, display.width, display.height, plan) }
            }
        }

        private fun decodeTile(
            item: ImageCanvasItem.ImageItem,
            region: MangaTilePlanner.TileRegion,
            sourceOrigin: String?,
            referer: String?
        ) {
            val ctx = itemView.context.applicationContext
            val targetWidth = screenWidth()
            loadJob = CoroutineScope(Dispatchers.IO).launch {
                val file = kotlin.runCatching {
                    ImageLoader.loadFile(ctx, item.url)
                        .apply(buildOptions(sourceOrigin, referer))
                        .submit()
                        .get()
                }.getOrNull()
                val bitmap = file?.let { MangaTileDecoder.decode(it.absolutePath, region, targetWidth) }
                itemView.post {
                    if (currentUrl != item.url || currentRegion != region) {
                        bitmap?.recycle()
                        return@post
                    }
                    if (bitmap == null) {
                        hideItemLoading()
                        showItemError(null)
                        return@post
                    }
                    recycleTileBitmap()
                    tileBitmap = bitmap
                    binding.imageView.setImageBitmap(bitmap)
                    hideItemLoading()
                    hideProgress()
                }
            }
        }

        private fun retryCurrent() {
            val item = currentItem ?: return
            hideItemError()
            showItemLoading()
            val sourceOrigin = resolveSourceOrigin()
            val referer = resolveArticleLink(item.articleIndex)
            val region = currentRegion
            if (region != null) decodeTile(item, region, sourceOrigin, referer)
            else loadNormal(item, sourceOrigin, referer)
        }

        // ---- 状态辅助 ----

        private fun screenWidth(): Int = itemView.resources.displayMetrics.widthPixels

        private fun defaultHeight(): Int =
            (itemView.resources.displayMetrics.heightPixels * 0.6).toInt()

        private fun clampHeight(h: Int): Int {
            val max = itemView.resources.displayMetrics.heightPixels *
                ImagePyramidLoader.NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER
            return h.coerceIn(1, max)
        }

        private fun maxDecodeHeight(): Int =
            maxDecodeHeightOf(itemView.context)

        private fun setItemHeight(height: Int) {
            val lp = itemView.layoutParams ?: return
            if (lp.height != height) {
                lp.height = height
                itemView.layoutParams = lp
            }
        }

        private fun isGlideUsable(): Boolean {
            val ctx = itemView.context
            return ctx !is android.app.Activity || (!ctx.isDestroyed && !ctx.isFinishing)
        }

        private fun recycleTileBitmap() {
            tileBitmap?.let { if (!it.isRecycled) it.recycle() }
            tileBitmap = null
        }

        private fun showItemLoading() {
            binding.pbItemLoading.visibility = View.VISIBLE
        }

        private fun hideItemLoading() {
            binding.pbItemLoading.visibility = View.GONE
        }

        private fun showProgress(url: String) {
            hideProgress()
            progressTag = url
            binding.tvItemProgress.visibility = View.VISIBLE
            binding.tvItemProgress.text = ""
            kotlin.runCatching {
                ProgressManager.addListener(url) { _, percentage, _, _ ->
                    itemView.post {
                        if (currentUrl == url && binding.tvItemProgress.visibility == View.VISIBLE) {
                            binding.tvItemProgress.text = "$percentage%"
                        }
                    }
                }
            }
        }

        private fun hideProgress() {
            binding.tvItemProgress.visibility = View.GONE
            progressTag?.let { kotlin.runCatching { ProgressManager.removeListener(it) } }
            progressTag = null
        }

        private fun showItemError(e: Throwable?) {
            val ctx = itemView.context
            val category = classifyError(e ?: Throwable("unknown"))
            binding.tvItemError.text = ctx.getString(
                when (category) {
                    ErrorCategory.NETWORK -> R.string.image_load_error_network
                    ErrorCategory.PARSE -> R.string.image_load_error_parse
                    ErrorCategory.SOURCE -> R.string.image_load_error_source
                }
            )
            binding.tvItemError.setTextColor(AppSemanticColors.Danger.toArgb())
            binding.layoutItemError.visibility = View.VISIBLE
        }

        private fun hideItemError() {
            binding.layoutItemError.visibility = View.GONE
        }

        fun onRecycled() {
            loadJob?.cancel()
            loadJob = null
            if (isGlideUsable()) Glide.with(itemView.context).clear(binding.imageView)
            recycleTileBitmap()
            hideProgress()
            currentUrl = null
            currentItem = null
            currentRegion = null
        }
    }

    // ==================== Footer ViewHolder ====================

    class FooterViewHolder(
        val binding: ItemImageCanvasFooterBinding,
        private val onRetryClick: () -> Unit,
        private val onBackToTop: () -> Unit,
        private val classify: (Throwable) -> ErrorCategory
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.btnRetry.setOnClickListener { onRetryClick() }
            binding.btnBackToTop.setOnClickListener { onBackToTop() }
        }

        fun bind(state: LoadState) {
            binding.progressLoading.visibility = View.GONE
            binding.tvError.visibility = View.GONE
            binding.tvErrorHint.visibility = View.GONE
            binding.btnRetry.visibility = View.GONE
            binding.btnBackToTop.visibility = View.GONE
            binding.tvNoMore.visibility = View.GONE

            when (state) {
                is LoadState.LOADING -> binding.progressLoading.visibility = View.VISIBLE
                is LoadState.ERROR -> {
                    val ctx = binding.root.context
                    val category = classify(state.error)
                    binding.tvError.visibility = View.VISIBLE
                    binding.tvError.text = ctx.getString(
                        when (category) {
                            ErrorCategory.NETWORK -> R.string.image_load_error_network
                            ErrorCategory.PARSE -> R.string.image_load_error_parse
                            ErrorCategory.SOURCE -> R.string.image_load_error_source
                        }
                    )
                    binding.tvError.setTextColor(AppSemanticColors.Danger.toArgb())
                    binding.tvErrorHint.text = ctx.getString(
                        when (category) {
                            ErrorCategory.NETWORK -> R.string.image_load_error_hint_network
                            ErrorCategory.PARSE -> R.string.image_load_error_hint_parse
                            ErrorCategory.SOURCE -> R.string.image_load_error_hint_source
                        }
                    )
                    binding.tvErrorHint.visibility = View.VISIBLE
                    binding.btnRetry.visibility = View.VISIBLE
                    binding.btnBackToTop.visibility = View.VISIBLE
                }

                is LoadState.NO_MORE -> binding.tvNoMore.visibility = View.VISIBLE
                else -> Unit
            }
        }
    }

    // ==================== 文章分隔符 ViewHolder ====================

    class ArticleDividerViewHolder(
        val binding: ItemImageCanvasDividerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ImageCanvasItem.ArticleDivider) {
            val title = item.articleTitle
            binding.tvDividerTitle.text = if (title.isNullOrBlank()) {
                "—— 下一篇 ——"
            } else {
                "—— $title ——"
            }
        }
    }
}

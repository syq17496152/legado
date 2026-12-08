package io.legado.app.ui.book.manga.recyclerview

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.BitmapResource
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import io.legado.app.help.config.AppConfig
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.help.manga.MangaTileDecoder
import io.legado.app.help.manga.MangaTilePlanner
import io.legado.app.model.BookCover
import io.legado.app.model.ReadManga
import io.legado.app.ui.book.manga.entities.MangaPage
import io.legado.app.ui.image.ImagePyramidLoader
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

open class MangaVH<VB : ViewBinding>(val binding: VB, private val context: Context) :
    RecyclerView.ViewHolder(binding.root) {

    protected lateinit var mLoading: ProgressBar
    protected lateinit var mImage: AppCompatImageView
    protected lateinit var mProgress: TextView
    protected lateinit var mFlProgress: FrameLayout
    protected var mRetry: Button? = null

    private val minHeight = context.resources.displayMetrics.heightPixels * 2 / 3

    /** 长图探测/分条解码任务（换绑或回收时取消） */
    private var loadJob: Job? = null

    /** 当前由本 VH 持有并显示的分条位图（回收时释放，避免泄漏/误用已回收位图） */
    private var tileBitmap: Bitmap? = null

    /**
     * T1-36：探测到长图时回调（参数：原页、源图宽、源图高）。
     * 由 MangaAdapter 注入，用于把 1 页展开为 N 条。
     */
    var onLongImageDetected: ((MangaPage, Int, Int) -> Unit)? = null

    fun initComponent(
        loading: ProgressBar,
        image: AppCompatImageView,
        progress: TextView,
        button: Button? = null,
        flProgress: FrameLayout,
    ) {
        mLoading = loading
        mImage = image
        mRetry = button
        mProgress = progress
        mFlProgress = flProgress
    }

    /** 取消在途任务并释放本 VH 持有的分条位图（回收/换绑前调用） */
    fun cancelLoad() {
        loadJob?.cancel()
        loadJob = null
        tileBitmap?.let { bitmap ->
            if (::mImage.isInitialized) mImage.setImageDrawable(null)
            if (!bitmap.isRecycled) bitmap.recycle()
        }
        tileBitmap = null
    }

    @SuppressLint("CheckResult")
    fun loadImageWithRetry(
        imageUrl: String,
        isHorizontal: Boolean,
        isLastImage: Boolean,
        transformation: Transformation<Bitmap>?
    ) {
        mFlProgress.isVisible = true
        mLoading.isVisible = true
        mRetry?.isGone = true
        mProgress.isVisible = true
        ProgressManager.removeListener(imageUrl)
        ProgressManager.addListener(imageUrl) { _, percentage, _, _ ->
            @SuppressLint("SetTextI18n")
            mProgress.text = "$percentage%"
        }
        try {
            mImage.tag = imageUrl
            BookCover.loadManga(
                context,
                imageUrl,
                sourceOrigin = ReadManga.book?.origin,
                transformation = transformation,
                maxHeightMultiplier = io.legado.app.help.memory.MemoryBudget.upscaleOnly(
                    io.legado.app.ui.image.ImagePyramidLoader.NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER,
                    io.legado.app.help.MemoryPressure.currentLevel
                )
            ).addListener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    target: Target<Drawable>,
                    isFirstResource: Boolean,
                ): Boolean {
                    mFlProgress.isVisible = true
                    mLoading.isGone = true
                    mRetry?.isVisible = true
                    mProgress.isGone = true
                    itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    return false
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    target: Target<Drawable>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean {
                    mFlProgress.isGone = true
                    if (!isHorizontal) {
                        itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                            gravity = Gravity.NO_GRAVITY
                        }
                        if (isLastImage) {
                            mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                                height = ViewGroup.LayoutParams.WRAP_CONTENT
                            }
                            itemView.minimumHeight = minHeight
                        } else {
                            mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                                height = ViewGroup.LayoutParams.MATCH_PARENT
                            }
                            itemView.minimumHeight = 0
                        }
                        mImage.scaleType = ImageView.ScaleType.FIT_XY
                    } else {
                        itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                            height = ViewGroup.LayoutParams.MATCH_PARENT
                        }
                        itemView.minimumHeight = 0
                        mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                            height = ViewGroup.LayoutParams.MATCH_PARENT
                            gravity = Gravity.CENTER
                        }
                        mImage.scaleType = ImageView.ScaleType.FIT_CENTER
                    }
                    return false
                }
            }).into(mImage)
        } catch (e: Exception) {
            e.printOnDebug()
        }

    }

    /**
     * T1-36：探测该页是否为长图（仅纵向阅读、开关开启、整图项）。
     *
     * 与整图加载**并行**：探测期间整图照常显示，探测到长图后由 adapter 展开为多条。
     * 任何失败都静默放弃（保持整图路径，零行为变化）。
     */
    fun probeLongImageIfNeeded(item: MangaPage, isHorizontal: Boolean) {
        if (isHorizontal || item.tileCount > 1) return
        if (!AppConfig.mangaLongImageSplit) return
        val url = item.mImageUrl
        if (url.isBlank()) return
        val origin = ReadManga.book?.origin
        // Glide 的 RequestManager 需在主线程获取；实际下载在 IO 线程执行
        val request = runCatching { BookCover.preloadManga(context, url, sourceOrigin = origin) }
            .getOrNull() ?: return
        loadJob = CoroutineScope(Dispatchers.IO).launch {
            val file = runCatching { request.submit().get() }.getOrNull() ?: return@launch
            val bounds = ImagePyramidLoader.decodeBounds(file) ?: return@launch
            val metrics = context.resources.displayMetrics
            if (!MangaTilePlanner.shouldSplit(bounds[1], metrics.heightPixels)) return@launch
            itemView.post {
                // 换绑后（tag 变化）丢弃过期探测结果
                if (mImage.tag != url) return@post
                onLongImageDetected?.invoke(item, bounds[0], bounds[1])
            }
        }
    }

    /**
     * T1-36：加载一条长图分条（区域解码 + 离屏回收）。
     *
     * 解码失败（动图 WEBP/SVG/文件损坏）时回退整图加载，保证可读性。
     */
    fun loadTile(
        item: MangaPage,
        isLastImage: Boolean,
        transformation: Transformation<Bitmap>?
    ) {
        if (item.tileHeight <= 0) {
            loadImageWithRetry(item.mImageUrl, false, isLastImage, transformation)
            return
        }
        val tag = "${item.mImageUrl}#${item.tileIndex}"
        mFlProgress.isVisible = true
        mLoading.isVisible = true
        mRetry?.isGone = true
        mProgress.isGone = true
        mImage.tag = tag
        val origin = ReadManga.book?.origin
        val request = runCatching { BookCover.preloadManga(context, item.mImageUrl, sourceOrigin = origin) }
            .getOrNull() ?: run {
                loadImageWithRetry(item.mImageUrl, false, isLastImage, transformation)
                return
            }
        val targetWidth = context.resources.displayMetrics.widthPixels
        loadJob = CoroutineScope(Dispatchers.IO).launch {
            val file = runCatching { request.submit().get() }.getOrNull()
            val region = MangaTilePlanner.TileRegion(item.tileTop, item.tileHeight)
            val decoded = file?.let {
                MangaTileDecoder.decode(it.absolutePath, region, targetWidth)
            }
            if (decoded == null) {
                itemView.post {
                    if (mImage.tag == tag) {
                        loadImageWithRetry(item.mImageUrl, false, isLastImage, transformation)
                    }
                }
                return@launch
            }
            val transformed = runCatching {
                val tf = transformation ?: return@runCatching decoded
                // Glide 5：BitmapTransformation 的入口为 transform(Context, Resource<Bitmap>, w, h)
                val pool = Glide.get(context).bitmapPool
                val resource = BitmapResource.obtain(decoded, pool) ?: return@runCatching decoded
                tf.transform(
                    context,
                    resource,
                    decoded.width,
                    decoded.height,
                ).get()
            }.getOrDefault(decoded)
            // 等比换算显示高度（解码宽可能小于屏宽），避免拉伸变形
            val displayHeight =
                (transformed.height.toLong() * targetWidth / transformed.width).toInt()
                    .coerceAtLeast(1)
            itemView.post {
                if (mImage.tag != tag) {
                    if (!transformed.isRecycled) transformed.recycle()
                    return@post
                }
                tileBitmap?.let { if (!it.isRecycled) it.recycle() }
                tileBitmap = transformed
                mImage.setImageBitmap(transformed)
                mFlProgress.isGone = true
                itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                mImage.updateLayoutParams<FrameLayout.LayoutParams> {
                    gravity = Gravity.NO_GRAVITY
                    height = displayHeight
                }
                itemView.minimumHeight = 0
                mImage.scaleType = ImageView.ScaleType.FIT_XY
            }
        }
    }
}

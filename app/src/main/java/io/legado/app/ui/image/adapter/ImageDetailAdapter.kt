package io.legado.app.ui.image.adapter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.databinding.ItemImagePageBinding
import io.legado.app.help.MemoryPressure
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.memory.MemoryBudget
import io.legado.app.ui.image.ImageCanvasItem
import io.legado.app.ui.image.ImagePlay
import io.legado.app.ui.image.ImagePyramidLoader
import io.legado.app.ui.widget.image.PhotoView

/**
 * 图片大图模式适配器（V4 实施 Phase 1.4）
 *
 * 设计参考：design.md §1.1 架构图 + AD-02 大图模式容器选择
 *
 * 与旧 `ImagePageAdapter`（**已退役**）的区别：
 * 1. 数据源：从 ImagePlay.allImageUrls 过滤 ImageItem（剥离 ArticleDivider）
 * 2. 采样解码：override 按屏幕尺寸采样（rss-image-load-optimization AD-02，与 ImageCanvasAdapter 缩略图模式一致）
 * 3. 长按保存：通过 OnImageDetailCallback 回调 Activity 处理（保存图片到相册）
 * 4. 旋转能力：保留 PhotoView 缩放/旋转/重置能力（迁移自旧 ImagePageAdapter）
 *
 * @param context Activity Context
 * @param sourceOrigin 订阅源 URL（用于 Referer 注入防盗链）
 * @param referer 文章页 URL（用于 Referer 注入）
 */
open class ImageDetailAdapter(
    private val context: Context,
    private val sourceOrigin: String?,
    private val referer: String? = null
) : RecyclerView.Adapter<ImageDetailAdapter.ImageDetailViewHolder>() {

    /** 当前图片 URL 列表（从 ImagePlay.allImageUrls 过滤 ImageItem） */
    private val imageItems: List<ImageCanvasItem.ImageItem> = ImagePlay.allImageUrls.value
        .filterIsInstance<ImageCanvasItem.ImageItem>()

    /** 当前 ViewHolder 引用（供 Activity 调用旋转按钮） */
    private var currentHolder: ImageDetailViewHolder? = null

    /** rss-image-load-optimization（AD-03）：进入大图/横向模式后是否已执行起点并发预下载（adapter 每次重建重置） */
    private var initialPreloadDone = false

    /** 长按/单击/翻页回调 */
    private var callback: OnImageDetailCallback? = null

    fun setCallback(callback: OnImageDetailCallback) {
        this.callback = callback
    }

    /** 获取图片总数 */
    fun getDataSize(): Int = imageItems.size

    /**
     * 获取当前显示的 PhotoView（供 Activity 旋转按钮操作）
     */
    fun getCurrentPhotoView(): PhotoView? = currentHolder?.binding?.photoView

    /**
     * 统一的大图请求参数（rss-image-distortion-fix 迭代2）：
     * 与画布 `ImageCanvasAdapter.loadNormal` 使用**完全一致**的 override/采样/转换/防盗链选项，
     * 使 Glide 的 EngineKey 一致 —— ① `preload` 预热的解码结果能被 `bind` 直接命中内存缓存；
     * ② 从画布点进大图时可直接复用画布已解码的内存缓存（无需重新解码）。
     */
    private fun buildRequest(url: String): RequestBuilder<Drawable> {
        val screen = context.resources.displayMetrics
        val maxDecodeHeight = screen.heightPixels * MemoryBudget.upscaleOnly(
            ImagePyramidLoader.NORMAL_MAX_HEIGHT_SCREEN_MULTIPLIER,
            MemoryPressure.currentLevel
        )
        val options = RequestOptions().apply {
            sourceOrigin?.let { set(OkHttpModelLoader.sourceOriginOption, it) }
            referer?.let { set(OkHttpModelLoader.refererOption, it) }
        }
        return ImageLoader.load(context, url)
            .apply(options)
            .override(screen.widthPixels, maxDecodeHeight)
            .downsample(DownsampleStrategy.FIT_CENTER)
            .dontTransform()
            .diskCacheStrategy(DiskCacheStrategy.ALL)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ImageDetailViewHolder {
        val binding = ItemImagePageBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ImageDetailViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ImageDetailViewHolder, position: Int) {
        holder.bind(imageItems[position], position)
    }

    override fun getItemCount(): Int = imageItems.size

    override fun onViewRecycled(holder: ImageDetailViewHolder) {
        super.onViewRecycled(holder)
        if (currentHolder == holder) {
            currentHolder = null
        }
        // E6: 清理 Glide 资源避免内存泄漏（大图模式左右滑动时旧图片未释放）
        // H4(sniff-regression-rss-image-crash): Activity 销毁后回收 ViewHolder 时
        // Glide.with(activity) 抛 IllegalArgumentException（与 crash-2026-07-26 同型，
        // ImageCanvasAdapter.isGlideUsable 已有同款守卫，此处补齐漏配）
        val ctx = holder.binding.root.context
        if (ctx !is android.app.Activity || (!ctx.isDestroyed && !ctx.isFinishing)) {
            com.bumptech.glide.Glide.with(ctx).clear(holder.binding.photoView)
        }
    }

    /**
     * 大图模式 ViewHolder（迁移自已退役的 ImagePageAdapter）
     *
     * 能力：
     * - PhotoView 双指缩放、双击切换缩放、平移（PhotoView 自带）
     * - 旋转按钮触发 photoView.rotate()（每张图独立 rotationDegree）
     * - 长按图片触发保存/分享/复制URL菜单回调
     * - 单击切换沉浸式工具栏显隐
     * - 采样解码加载：override 按屏幕尺寸 + thumbnail 渐进（rss-image-load-optimization AD-02）
     * - 起点并发预下载 3 张 + 预加载下一张到磁盘缓存（左右滑动秒开，AD-03）
     */
    inner class ImageDetailViewHolder(val binding: ItemImagePageBinding) :
        RecyclerView.ViewHolder(binding.root) {

        /** 当前图片的旋转角度（0/90/180/270），每张图独立（R1b.8） */
        private var rotationDegree: Int = 0

        @SuppressLint("CheckResult")
        fun bind(item: ImageCanvasItem.ImageItem, position: Int) {
            currentHolder = this
            // 重置旋转状态（R1b.8：每张图独立）
            rotationDegree = 0
            binding.photoView.rotation = 0f

            AppLog.putDebugWithTag(
                AppLog.TAG_IMAGE_DETAIL,
                "bind position=$position articleIndex=${item.articleIndex} imageIndex=${item.imageIndex} urlLen=${item.url.length}",
                level = AppLog.Level.INFO
            )

            // 大图模式：按屏幕尺寸采样解码 + 渐进缩略图 + 与画布一致的缓存键（进入即命中/复用内存缓存）
            buildRequest(item.url)
                .error(R.drawable.image_loading_error)
                .thumbnail(0.1f)
                .into(binding.photoView)

            // rss-image-load-optimization（AD-03）：进入大图/横向模式首次 bind 时，
            // 以当前定位为起点并发预下载 [PRELOAD_COUNT] 张到磁盘缓存（当前 + 后 N-1 张），左右滑动秒开
            if (!initialPreloadDone) {
                initialPreloadDone = true
                preloadAroundPosition(position)
            }

            // 预缓存相邻页（与 bind 同参数，真正命中内存缓存；反向滑动同样秒开）
            val nextPosition = position + 1
            if (nextPosition < imageItems.size) {
                val nextUrl = imageItems[nextPosition].url
                AppLog.putDebugWithTag(
                    AppLog.TAG_IMAGE_DETAIL,
                    "preload next image: position=$nextPosition urlLen=${nextUrl.length}",
                    level = AppLog.Level.INFO
                )
                preload(nextUrl)
            }
            val prevPosition = position - 1
            if (prevPosition >= 0) {
                preload(imageItems[prevPosition].url)
            }

            // 长按菜单回调（保存/分享/复制URL）
            binding.photoView.setOnLongClickListener {
                callback?.onImageLongClick(item.url, it)
                true
            }

            // 单击切换沉浸式（隐藏/显示工具栏）
            binding.photoView.setOnClickListener {
                callback?.onImageClick()
            }

            // 通知页码更新（"文章N/M 图片X/Y"）
            callback?.onPageChanged(position, imageItems.size)
        }

        /**
         * rss-image-load-optimization（AD-03）：以 [position] 为起点并发预下载 [PRELOAD_COUNT] 张到磁盘缓存
         *
         * 参考书源 BookHelp.saveImages 的 onEachParallel(concurrency) 并发下载思路，
         * 仅 preload() 不占用内存（Glide 内部线程池调度并发）。
         */
        fun preloadAroundPosition(position: Int) {
            val end = minOf(position + ImageDetailAdapter.PRELOAD_COUNT, imageItems.size)
            for (i in position until end) {
                val url = imageItems[i].url
                AppLog.putDebugWithTag(
                    AppLog.TAG_IMAGE_DETAIL,
                    "preload around position: index=$i urlLen=${url.length}",
                    level = AppLog.Level.INFO
                )
                preload(url)
            }
        }

        /**
         * Glide preload 到内存/磁盘缓存（与 bind 使用同一组请求参数，确保 EngineKey 一致、可被直接命中）
         *
         * 幂等性：相同 URL 的 preload 在 Glide 内部复用 in-flight 请求与缓存，不会重复下载。
         */
        fun preload(url: String) {
            preloadRequest(url).preload()
        }

        private fun preloadRequest(url: String): RequestBuilder<Drawable> = buildRequest(url)

        /**
         * 顺时针旋转 90°（R1b.5）
         */
        fun rotateClockwise() {
            rotationDegree = (rotationDegree + 90) % 360
            binding.photoView.rotation = rotationDegree.toFloat()
        }

        /**
         * 逆时针旋转 90°（R1b.6）
         */
        fun rotateCounterClockwise() {
            rotationDegree = (rotationDegree + 270) % 360
            binding.photoView.rotation = rotationDegree.toFloat()
        }

        /**
         * 重置视图（R1b.7：旋转+缩放恢复默认）
         */
        fun resetView() {
            rotationDegree = 0
            binding.photoView.rotation = 0f
            // 与布局 scaleType="fitCenter" 保持一致（适配性最大尺寸展示）
            binding.photoView.scaleType = ImageView.ScaleType.FIT_CENTER
        }
    }

    /**
     * 旋转当前图片（顺时针）
     */
    fun rotateCurrentClockwise() {
        currentHolder?.rotateClockwise()
    }

    /**
     * 旋转当前图片（逆时针）
     */
    fun rotateCurrentCounterClockwise() {
        currentHolder?.rotateCounterClockwise()
    }

    /**
     * 重置当前图片视图
     */
    fun resetCurrentView() {
        currentHolder?.resetView()
    }

    /**
     * 大图模式回调接口（与已退役的 ImagePageAdapter.OnImagePageCallback 同语义）
     */
    interface OnImageDetailCallback {
        /** 长按图片回调（弹出保存/分享/复制URL菜单） */
        fun onImageLongClick(imageUrl: String, view: View)

        /** 单击图片回调（切换沉浸式工具栏显隐） */
        fun onImageClick()

        /** 页码变化回调（更新 TitleBar 页码 "文章N/M 图片X/Y"） */
        fun onPageChanged(position: Int, total: Int)
    }

    companion object {
        /** rss-image-load-optimization（AD-03）：进入大图/横向模式时起点并发预下载的图片张数（限制带宽消耗） */
        const val PRELOAD_COUNT = 3
    }
}

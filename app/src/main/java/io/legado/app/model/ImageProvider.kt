package io.legado.app.model

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Size
import androidx.collection.LruCache
import io.legado.app.R
import io.legado.app.constant.AppLog.putDebug
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.MemoryPressure
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ImageLoadPolicy
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.isPdf
import io.legado.app.help.config.AppConfig
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.MobiFile
import io.legado.app.model.localBook.PdfFile
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream

object ImageProvider {

    private val errorBitmap: Bitmap by lazy {
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.image_loading_error)
    }

    /**
     * 缓存bitmap LruCache实现
     * filePath bitmap
     */
    val cacheSize: Int
        get() {
            // OOM 审计 v6.6：默认走动态软上限（压力时收缩、解除后回弹）；开关关闭时退回旧口径。
            if (AppConfig.imageDynamicCacheEnabled) {
                return ImageCacheBudget.dynamicSoftCap(
                    userCacheMb(),
                    MemoryPressure.maxMemory,
                    MemoryPressure.currentLevel
                )
            }
            // B13: 缓存上限受堆大小约束，小内存设备避免 OOM
            // W3-4.3：小堆再减半（FairMemoryPolicy 规则 6），下限 4MB
            return io.legado.app.help.memory.FairMemoryPolicy.imageSoftCap(
                userCacheMb(),
                MemoryPressure.maxMemory,
                MemoryPressure.isSmallHeap
            )
        }

    /** T0-16：扩容天花板（用户设置 4 倍 与 堆 1/4 取小），取代原硬编码 256MB。 */
    private val hardCapSize: Int
        get() = ImageCacheBudget.hardCap(userCacheMb(), MemoryPressure.maxMemory)

    /** 读取并兜底用户设置（越界时回落 50MB，与历史行为一致）。 */
    private fun userCacheMb(): Int {
        if (AppConfig.bitmapCacheSize !in 1..1024) {
            AppConfig.bitmapCacheSize = 50
        }
        return AppConfig.bitmapCacheSize
    }

    val bitmapLruCache = BitmapLruCache()

    class BitmapLruCache : LruCache<String, Bitmap>(cacheSize) {

        /**
         * T0-16：真实条目数。原 `putCount + createCount - evictionCount - removeCount`
         * 在覆盖同 key 时会虚高 ⇒ 改由 key 集合维护（put 时登记，entryRemoved 且无新值时移除）。
         */
        private val entryKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        val entryCount: Int get() = entryKeys.size

        /**
         * true 时逐出不 recycle：动态 resize/trim 可能在另一线程/另一帧淘汰“正在绘制”的位图，
         * 立即 recycle 会触发 use-after-free。此时交给 GC；显式 clear/remove 仍按原逻辑回收。
         */
        @Volatile
        var suppressRecycle: Boolean = false

        /** 登记已写入的 key（由 [ImageProvider.put] 在 put 成功后调用）。 */
        fun noteKey(key: String) {
            entryKeys.add(key)
        }

        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount
        }

        override fun entryRemoved(
            evicted: Boolean,
            key: String,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            // newValue == null ⇒ 该 key 已彻底离开缓存（逐出/主动 remove/evictAll/resize 缩容）
            if (newValue == null) {
                entryKeys.remove(key)
            }
            //错误图片不能释放,占位用,防止一直重复获取图片
            if (!suppressRecycle && oldValue != errorBitmap) {
                oldValue.recycle()
                //putDebug("ImageProvider: trigger bitmap recycle. URI: $filePath")
                //putDebug("ImageProvider : cacheUsage ${size()}bytes / ${maxSize()}bytes")
            }
        }

    }

    /**
     * 压力档解码登记：key → 解码时的压力档。
     *
     * 缺陷背景：`PixelBudget` 在 LOW/CRITICAL 会降采样，但内存缓存 key 不含解码档
     * ⇒ 低清位图长期冒充高清（压力解除后仍返回低清）。这里登记解码档，`onRecover`
     * 时失效非 NORMAL 档条目（不 recycle，交 GC），实现「临时降质、解除恢复」。
     */
    private val decodedAtLevel =
        java.util.concurrent.ConcurrentHashMap<String, MemoryPressure.PressureLevel>()

    fun put(key: String, bitmap: Bitmap) {
        // B13: 内存紧张时先执行降级，再写入
        MemoryPressure.trimIfNeeded()
        val hardCap = hardCapSize
        // T0-16：超过硬上限不进缓存 —— 否则 put 后会被立即逐出并 recycle，
        // 调用方随即拿到已回收位图（崩溃）。交给 GC 回收即可。
        if (!ImageCacheBudget.shouldCache(bitmap.byteCount, hardCap)) {
            putDebug("ImageProvider: 跳过超限位图缓存 ${bitmap.byteCount}B > ${hardCap}B")
            return
        }
        ensureLruCacheSize(bitmap, hardCap)
        // 先登记再 put：若这次 put 因容量把自身逐出，entryRemoved 会把 key 移除，计数仍准确
        bitmapLruCache.noteKey(key)
        bitmapLruCache.put(key, bitmap)
    }

    fun get(key: String): Bitmap? {
        return bitmapLruCache[key]
    }

    fun remove(key: String): Bitmap? {
        return bitmapLruCache.remove(key)
    }

    private fun getNotRecycled(key: String): Bitmap? {
        val bitmap = bitmapLruCache[key] ?: return null
        if (bitmap.isRecycled) {
            bitmapLruCache.remove(key)
            return null
        }
        return bitmap
    }

    /**
     * T0-16：写入前确保 LRU 上限能容下这张图。
     * 上限不再硬编码 256MB，统一由 [ImageCacheBudget.hardCap] 收敛（堆感知）；
     * 条目数改用真实的 `entryCount`（原派生 `count` 覆盖同 key 时虚高）。
     */
    private fun ensureLruCacheSize(bitmap: Bitmap, hardCap: Int) {
        val lruMaxSize = bitmapLruCache.maxSize()
        val size = ImageCacheBudget.targetMaxSize(
            currentMax = lruMaxSize,
            currentSize = bitmapLruCache.size(),
            byteCount = bitmap.byteCount,
            entryCount = bitmapLruCache.entryCount,
            hardCap = hardCap
        )
        if (size > lruMaxSize) {
            bitmapLruCache.resize(size)
        }
    }

    /**
     *缓存网络图片和epub图片
     */
    suspend fun cacheImage(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): File {
        return withContext(IO) {
            val vFile = BookHelp.getImage(book, src)
            if (!BookHelp.isImageExist(book, src)) {
                val inputStream = when {
                    book.isEpub -> EpubFile.getImage(book, src)
                    book.isPdf -> PdfFile.getImage(book, src)
                    book.isMobi -> MobiFile.getImage(book, src)
                    else -> {
                        BookHelp.saveImage(bookSource, book, src)
                        null
                    }
                }
                inputStream?.use { input ->
                    val newFile = FileUtils.createFileIfNotExist(vFile.absolutePath)
                    FileOutputStream(newFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
            return@withContext vFile
        }
    }

    fun cacheImageAsync(
        book: Book,
        src: String,
        bookSource: BookSource?,
        width: Int? = null,
        height: Int? = null,
        cacheKeySuffix: String? = null,
        onFinished: (() -> Unit)? = null
    ) {
        CoroutineScope(IO).launch {
            try {
                if (AppConfig.imageLoadPolicyEnabled) {
                    // CT-14：超时 + 单图重试 1 次；两次都失败则放弃（绘制侧保留占位不塌陷）
                    var attempt = 0
                    while (true) {
                        val ok = withTimeoutOrNull(ImageLoadPolicy.timeoutForAttempt(attempt)) {
                            cacheImage(book, src, bookSource)
                            true
                        } == true
                        if (ok) break
                        if (!ImageLoadPolicy.shouldRetry(attempt)) {
                            putDebug("ImageProvider async cache give up after ${attempt + 1} attempts")
                            break
                        }
                        attempt++
                    }
                } else {
                    cacheImage(book, src, bookSource)
                }
                if (width != null && width > 0) {
                    getImage(book, src, width, height, cacheKeySuffix)
                }
            } catch (e: Exception) {
                putDebug("ImageProvider async cache failed: $src\n${e.localizedMessage}")
            } finally {
                onFinished?.invoke()
            }
        }
    }

    /**
     *获取图片宽度高度信息
     */
    suspend fun getImageSize(
        book: Book,
        src: String,
        bookSource: BookSource?
    ): Size {
        // 段评气泡是宿主协议而非文件/网络图片：直接由气泡渲染器给出尺寸，
        // 不能进入 cacheImage（会按 URL 落一个不存在的缓存文件 ⇒ 破图）。
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) {
            return ParagraphBubbleRenderer.getSize(src)
        }
        val file = cacheImage(book, src, bookSource)
        val op = BitmapFactory.Options()
        // inJustDecodeBounds如果设置为true,仅仅返回图片实际的宽和高,宽和高是赋值给opts.outWidth,opts.outHeight;
        op.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, op)
        if (op.outWidth < 1 && op.outHeight < 1) {
            //svg size
            val size = SvgUtils.getSize(file.absolutePath)
            if (size != null) return size
            putDebug("ImageProvider: $src Unsupported image type")
            //file.delete() 重复下载
            return Size(errorBitmap.width, errorBitmap.height)
        }
        return Size(op.outWidth, op.outHeight)
    }

    /**
     *获取bitmap 使用LruCache缓存
     */
    fun getImage(
        book: Book,
        src: String,
        width: Int,
        height: Int? = null,
        cacheKeySuffix: String? = null
    ): Bitmap {
        // 段评气泡：按当前气泡包/夜间色/尺寸渲染，LRU key 由渲染器给出
        // （含包版本、sizeScale、夜间标志 ⇒ 切换主题/气泡包后自动失效重绘）。
        if (ParagraphBubbleRenderer.isBubbleSrc(src)) {
            val bubbleKey = ParagraphBubbleRenderer.cacheKey(src, width, height)
            getNotRecycled(bubbleKey)?.let { return it }
            val bitmap = ParagraphBubbleRenderer.render(src, width, height) ?: return errorBitmap
            put(bubbleKey, bitmap)
            return bitmap
        }
        //src为空白时 可能被净化替换掉了 或者规则失效
        if (book.getUseReplaceRule() && src.isBlank()) {
            book.setUseReplaceRule(false)
            appCtx.toastOnUi(R.string.error_image_url_empty)
        }
        val vFile = BookHelp.getImage(book, src)
        if (!vFile.exists()) return errorBitmap
        //epub文件提供图片链接是相对链接，同时阅读多个epub文件，缓存命中错误
        //bitmapLruCache的key同一改成缓存文件的路径（再拼用途/尺寸后缀，见 imageCacheKey）
        val memoryKey = imageCacheKey(vFile.absolutePath, cacheKeySuffix)
        val cacheBitmap = getNotRecycled(memoryKey)
        if (cacheBitmap != null) return cacheBitmap
        return kotlin.runCatching {
            val bitmap = BitmapUtils.decodeBitmap(vFile.absolutePath, width, height)
                ?: SvgUtils.createBitmap(vFile.absolutePath, width, height)
                ?: throw NoStackTraceException(appCtx.getString(R.string.error_decode_bitmap))
            put(memoryKey, bitmap)
            // 只登记压力期（非 NORMAL）解码的低清条目：NORMAL 解码的是高清，必须撤销旧登记，
            // 否则表会随逐出条目累积且已恢复高清的 key 仍被误判为低清。
            val decodeLevel = MemoryPressure.currentLevel
            if (decodeLevel == MemoryPressure.PressureLevel.NORMAL) {
                decodedAtLevel.remove(memoryKey)
            } else {
                decodedAtLevel[memoryKey] = decodeLevel
            }
            bitmap
        }.onFailure {
            //错误图片占位,防止重复获取
            put(memoryKey, errorBitmap)
        }.getOrDefault(errorBitmap)
    }

    fun getImageOrNull(
        book: Book,
        src: String,
        width: Int,
        height: Int? = null,
        cacheKeySuffix: String? = null
    ): Bitmap? {
        val bitmap = getImage(book, src, width, height, cacheKeySuffix)
        return bitmap.takeUnless { it == errorBitmap }
    }

    fun clear() {
        bitmapLruCache.evictAll()
        decodedAtLevel.clear()
    }

    // ---------------- OOM 审计 v6.6：动态缓存 / 压力回弹（由 MemoryGovernor 调度） ----------------

    /** 当前缓存占用（字节），供 Governor 快照/回收量估算。 */
    fun currentCacheBytes(): Long = bitmapLruCache.size().toLong()

    /**
     * 压力回收：缩到动态软上限并再裁到 80%。缩容时抑制 recycle（可能在绘制中的位图）。
     */
    fun onPressure(level: MemoryPressure.PressureLevel) {
        if (!AppConfig.imageDynamicCacheEnabled) {
            trimMemory(trimLevelOf(level))
            return
        }
        val target = ImageCacheBudget.dynamicSoftCap(
            userCacheMb(),
            MemoryPressure.maxMemory,
            level
        )
        resizeCache(target)
        repeatResize(target * 4 / 5)
    }

    /**
     * 压力解除：**一次到位**回到软上限，并失效压力期解码的低清条目。
     *
     * 缺陷背景：原实现只 `expandStep` 一步且仅在档位跃迁时调用一次 ⇒ 多次压力后容量棘轮式
     * 下探、只有重启才复原；低清位图也会因 key 不含档位而长期复用。
     */
    fun onRecover() {
        if (!AppConfig.imageDynamicCacheEnabled) return
        val soft = ImageCacheBudget.softCap(userCacheMb(), MemoryPressure.maxMemory)
        resizeCache(ImageCacheBudget.recoverTarget(bitmapLruCache.maxSize(), soft))
        dropPressureDecodedEntries()
    }

    /** 移除压力期（非 NORMAL 档）解码的条目；不 recycle（可能仍在绘制），交 GC。 */
    private fun dropPressureDecodedEntries() {
        if (decodedAtLevel.isEmpty()) return
        val stale = decodedAtLevel
            .filterValues { it != MemoryPressure.PressureLevel.NORMAL }
            .keys
            .toList()
        if (stale.isEmpty()) return
        bitmapLruCache.suppressRecycle = true
        try {
            stale.forEach { key ->
                bitmapLruCache.remove(key)
                decodedAtLevel.remove(key)
            }
        } finally {
            bitmapLruCache.suppressRecycle = false
        }
    }

    private fun resizeCache(target: Int) {
        val safe = target.coerceAtLeast(4 * ImageCacheBudget.MB)
        if (safe == bitmapLruCache.maxSize()) return
        bitmapLruCache.suppressRecycle = true
        try {
            bitmapLruCache.resize(safe)
        } finally {
            bitmapLruCache.suppressRecycle = false
        }
    }

    private fun repeatResize(target: Int) {
        val safe = target.coerceAtLeast(4 * ImageCacheBudget.MB)
        bitmapLruCache.suppressRecycle = true
        try {
            bitmapLruCache.trimToSize(safe)
        } finally {
            bitmapLruCache.suppressRecycle = false
        }
    }

    private fun trimLevelOf(level: MemoryPressure.PressureLevel): Int = when (level) {
        MemoryPressure.PressureLevel.NORMAL,
        MemoryPressure.PressureLevel.MODERATE -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE

        MemoryPressure.PressureLevel.LOW -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        MemoryPressure.PressureLevel.CRITICAL -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
    }

    // B13: 系统内存压力时降级图片缓存
    /**
     * 系统/轮询触发的内存回收。
     *
     * **前台可见时不得整清**（回归修复）：原实现对 RUNNING_LOW/CRITICAL 直接 `clear()`，
     * 而 App 主循环每 3s/10s 轮询一次 ⇒ 书架/漫画滚动时整库图片反复重解码（卡顿）。
     * 现在：退后台（UI_HIDDEN/BACKGROUND）仍整清（用户看不见）；前台压力按比例保留
     * （MODERATE/LOW 70%、CRITICAL 50%）。
     *
     * @param allowClear 仅系统 `onLowMemory`（权威 OOM 信号）允许前台整清
     */
    @Suppress("DEPRECATION")
    fun trimMemory(
        level: Int = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
        allowClear: Boolean = false
    ) {
        val background = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        if (background ||
            (allowClear && level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        ) {
            clear()
            return
        }
        val keepRatio = when (level) {
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0.5f
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> 0.7f
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> 0.7f
            else -> return
        }
        repeatResize((bitmapLruCache.maxSize() * keepRatio).toInt())
    }

}

/**
 * 图片内存缓存键：文件路径 + 可选用途/尺寸后缀。
 *
 * 缺陷背景：[ImageProvider.getImage] 一直接收 `cacheKeySuffix`（EPUB 页面背景/标题背景/正文原生图
 * 按目标宽高区分，共 5 处调用方传入），但缓存键始终只用 `vFile.absolutePath` ⇒ 旋转、改字号或分屏后
 * 同一文件的不同尺寸解码互相覆盖（背景图被拉伸/糊），不同用途（页面背景 vs 正文原生图）也会串用
 * 同一张位图。后缀为空时保持原行为（只用路径），对既有调用零影响。
 */
internal fun imageCacheKey(filePath: String, cacheKeySuffix: String?): String =
    if (cacheKeySuffix.isNullOrBlank()) filePath else "$filePath\u0000$cacheKeySuffix"

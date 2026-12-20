package io.legado.app.service

import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.data.appDb
import io.legado.app.help.ConcurrentRateLimiter
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.model.CacheBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.kernel.LongTaskKernel
import io.legado.app.ui.book.cache.CacheActivity
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.postEvent
import io.legado.app.utils.servicePendingIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * 缓存书籍服务
 */
class CacheBookService : BaseService() {

    companion object {
        var isRun = false
            private set

        /** R21.9：统一长任务弹层按此 key 找回缓存全书任务。 */
        const val TASK_KEY_CACHE_BOOK = "cacheBook"
    }

    // R3 钳制：平台线程池每线程预留 ~1MB 栈，256 配置钳到 128 防线程栈膨胀（AD-10）
    private val threadCount = minOf(AppConfig.updateCacheThreadCount, 128)
    private var cachePool =
        Executors.newFixedThreadPool(threadCount).asCoroutineDispatcher()
    private var downloadJob: Job? = null
    /** R21.9：LongTaskKernel 任务 id（onCreate 建、onDestroy 收） */
    private var taskId: String = ""
    private var notificationContent = appCtx.getString(R.string.service_starting)
    private var mutex = Mutex()

    /**
     * 限流注入过的书源 key。并发口径：`addDownloadData`（execute/IO，可多次并发）与
     * `download()` 协程都会 `applyRateToAll` 写入，`restoreAllRates` 在协程里遍历+clear。
     * 原 `mutableListOf` 非线程安全 ⇒ 并发 add 可能丢 key（该源限流记录不被恢复）
     * 或遍历时 CME（restore 抛错 ⇒ stopSelf 不执行，服务残留）。
     */
    private val sourceKeyOrder: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val notificationBuilder by lazy {
        val builder = NotificationCompat.Builder(this, AppConst.channelIdDownload)
            .setSmallIcon(R.drawable.ic_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(getString(R.string.offline_cache))
            .setContentIntent(activityPendingIntent<CacheActivity>("cacheActivity"))
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.cancel),
            servicePendingIntent<CacheBookService>(IntentAction.stop)
        )
        builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }

    override fun onCreate() {
        super.onCreate()
        isRun = true
        // R21.9：缓存全书接入统一长任务模型（页面弹层与通知同源；进度文案含 n/N）
        taskId = LongTaskKernel.start(
            getString(R.string.offline_cache),
            cancellable = true,
            key = TASK_KEY_CACHE_BOOK
        )
        lifecycleScope.launch {
            while (isActive) {
                delay(1000)
                notificationContent = CacheBook.downloadSummary
                LongTaskKernel.update(taskId) { it.copy(stage = notificationContent) }
                upCacheBookNotification()
                postEvent(EventBus.UP_DOWNLOAD, "")
            }
        }
        // 弹层「取消」走 LongTaskKernel 信号（通知侧仍保留 ACTION stop）
        lifecycleScope.launch {
            LongTaskKernel.cancelSignals.collect { id ->
                if (id == taskId) stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                IntentAction.start -> addDownloadData(
                    intent.getStringExtra("bookUrl"),
                    intent.getIntExtra("start", 0),
                    intent.getIntExtra("end", 0)
                )

                IntentAction.remove -> removeDownload(intent.getStringExtra("bookUrl"))
                IntentAction.stop -> stopSelf()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        isRun = false
        restoreAllRates()
        cachePool.close()
        CacheBook.close()
        // R21.9：任务必须收尾，否则统一弹层会常驻
        if (taskId.isNotEmpty()) LongTaskKernel.finish(taskId)
        super.onDestroy()
        postEvent(EventBus.UP_DOWNLOAD, "")
    }

    private fun addDownloadData(bookUrl: String?, start: Int, end: Int) {
        bookUrl ?: return
        execute {
            val cacheBook = CacheBook.getOrCreate(bookUrl) ?: return@execute
            applyRateToAll()
            val chapterCount = appDb.bookChapterDao.getChapterCount(bookUrl)
            val book = cacheBook.book
            if (chapterCount == 0) {
                cacheBook.setLoading()
                mutex.withLock {
                    val name = book.name
                    if (book.tocUrl.isEmpty()) {
                        try {
                            WebBook.getBookInfoAwait(cacheBook.bookSource, book)
                        } catch (e: CancellationException) {
                            // 服务销毁/取消不是业务失败：不得移除缓存任务、不得弹错误提示
                            throw e
                        } catch (e: Exception) {
                            removeDownload(bookUrl)
                            val msg = "《$name》目录为空且加载详情页失败\n${e.localizedMessage}"
                            AppLog.put(msg, e, true)
                            return@execute
                        }
                    }
                    WebBook.getChapterListAwait(cacheBook.bookSource, book).onFailure {
                        if (book.totalChapterNum > 0) {
                            book.totalChapterNum = 0
                            book.update()
                        }
                        removeDownload(bookUrl)
                        val msg = "《$name》目录为空且加载目录失败\n${it.localizedMessage}"
                        AppLog.put(msg, it, true)
                        return@execute
                    }.getOrNull()?.let { toc ->
                        appDb.bookChapterDao.insert(*toc.toTypedArray())
                    }
                    book.update()
                }
            }
            val end2 = if (end < 0) {
                book.lastChapterIndex
            } else {
                min(end, book.lastChapterIndex)
            }
            cacheBook.addDownload(start, end2)
            notificationContent = CacheBook.downloadSummary
            upCacheBookNotification()
        }.onFinally {
            if (downloadJob == null) {
                download()
            }
        }
    }

    private fun removeDownload(bookUrl: String?) {
        // 防御：Intent 缺 bookUrl 时 ConcurrentHashMap[null] 会抛 NPE（服务主线程直接崩）
        if (bookUrl.isNullOrBlank()) return
        CacheBook.cacheBookMap[bookUrl]?.stop()
        postEvent(EventBus.UP_DOWNLOAD, "")
        if (downloadJob == null && CacheBook.isRun) {
            download()
            return
        }
        if (CacheBook.cacheBookMap.isEmpty()) {
            stopSelf()
        }
    }

    private fun download() {
        // 先摘引用再取消旧 Job：否则旧 Job 的 finally 可能在新引用赋值前看到「自己仍是当前」，
        // 误清引用并 stopSelf，把刚入队的新任务连服务一起停掉。
        val previous = downloadJob
        downloadJob = null
        previous?.cancel()
        // LAZY 起跑：先把引用赋给 downloadJob 再启动，确保 finally 里的身份比较始终成立
        val job = lifecycleScope.launch(cachePool, start = CoroutineStart.LAZY) {
            try {
                sourceKeyOrder.clear()
                applyRateToAll()
                CacheBook.startProcessJob(cachePool)
                AppLog.put("缓存任务全部完成")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 非取消异常必须收尾：否则 restoreAllRates/stopSelf 不执行，
                // 并发率注入残留且前台服务+通知常驻
                AppLog.put("缓存任务异常", e)
            } finally {
                // 仅本 Job 仍是当前任务时才收尾：旧 Job 不得恢复新 Job 刚注入的并发率，
                // 也不得踩掉新 Job 的引用或停服
                if (downloadJob === coroutineContext[Job]) {
                    restoreAllRates()
                    downloadJob = null
                    stopSelf()
                }
            }
        }
        downloadJob = job
        job.start()
    }

    /**
     * B12 缓存限流注入：用户设置的缓存并发率与各书源自身并发率取更严格者生效
     */
    private fun applyRateToAll() {
        val userRate = AppConfig.cacheConcurrentRate
        if (userRate.isNullOrBlank()) return
        CacheBook.cacheBookMap.forEach { (_, cacheBook) ->
            val key = cacheBook.bookSource.bookSourceUrl
            if (key !in sourceKeyOrder) {
                sourceKeyOrder.add(key)
            }
            val oldRate = cacheBook.bookSource.concurrentRate
            val effective = ConcurrentRateLimiter.effectiveRate(userRate, oldRate)
            if (effective != null && effective != oldRate) {
                cacheBook.bookSource.concurrentRate = effective
                ConcurrentRateLimiter.updateConcurrentRate(key, effective)
                kotlin.runCatching {
                    AppLog.putDebugWithTag(
                        AppLog.TAG_CACHE_CONCURRENT,
                        "限流注入 source=$key 原=$oldRate 生效=$effective",
                        level = AppLog.Level.INFO
                    )
                }
            }
        }
    }

    /**
     * B12 恢复缓存任务期间注入的限流记录，避免污染书源后续访问
     */
    private fun restoreAllRates() {
        val count = sourceKeyOrder.size
        sourceKeyOrder.forEach { key ->
            ConcurrentRateLimiter.concurrentRecordMap.remove(key)
        }
        sourceKeyOrder.clear()
        kotlin.runCatching {
            AppLog.putDebugWithTag(
                AppLog.TAG_CACHE_CONCURRENT,
                "已恢复 $count 个书源并发率",
                level = AppLog.Level.INFO
            )
        }
    }

    private fun upCacheBookNotification() {
        notificationBuilder.setContentText(notificationContent)
        val notification = notificationBuilder.build()
        notificationManager.notify(NotificationId.CacheBookService, notification)
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        notificationBuilder.setContentText(notificationContent)
        val notification = notificationBuilder.build()
        startForeground(NotificationId.CacheBookService, notification)
    }

}
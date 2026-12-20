package io.legado.app.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import io.legado.app.constant.AppLog
import io.legado.app.service.kernel.RssUpdateKernel
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/**
 * R24.6 订阅后台定时刷新 Worker（WorkManager 周期任务，最小 15 分钟）。
 *
 * - 周期仅 15 分钟触发一次探测；真正是否发请求由 [RssUpdateKernel.runDueSources] 按源
 *   `updateInterval` 到期判定（关闭/未到期 ⇒ 零网络请求）；
 * - 约束：网络可用；失败由 Worker `Result.retry()` + 指数退避（30s 起，上限见
 *   [io.legado.app.service.kernel.RssUpdatePolicy.backoffMs]）重试，不弹错误骚扰；
 * - 与 `CheckRssSourceService`（可用性体检）职责分离：本 Worker 只负责内容更新。
 */
class RssUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {

    override fun doWork(): Result {
        val summary = kotlin.runCatching {
            runBlocking { RssUpdateKernel.runDueSources() }
        }.getOrElse { e ->
            AppLog.put("订阅定时刷新 Worker 异常: ${e.localizedMessage}", e)
            return Result.retry()
        }
        return if (summary.failedCount > 0) Result.retry() else Result.success()
    }
}

object RssUpdateScheduler {

    const val UNIQUE_WORK_NAME = "rss_update"
    const val INTERVAL_MINUTES = 15L

    /** 幂等注册周期任务（KEEP：不重置既有排期；重复调用零副作用）。 */
    fun ensureScheduled(context: Context) {
        kotlin.runCatching {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<RssUpdateWorker>(
                INTERVAL_MINUTES,
                TimeUnit.MINUTES,
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }.onFailure { e ->
            AppLog.put("订阅定时刷新 Worker 注册失败: ${e.localizedMessage}", e)
        }
    }
}

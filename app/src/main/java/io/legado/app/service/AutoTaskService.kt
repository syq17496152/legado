package io.legado.app.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.PreferKey
import io.legado.app.help.http.AutoTaskContext
import io.legado.app.help.http.TaskCookieJar
import io.legado.app.help.quality.QualityAutoCheckRunner
import io.legado.app.model.AutoTask
import io.legado.app.model.AutoTaskCheckpoint
import io.legado.app.model.AutoTaskProtocol
import io.legado.app.model.AutoTaskRule
import io.legado.app.utils.CronSchedule
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.stackTraceStr
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.startService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.init.appCtx
import splitties.systemservices.notificationManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * F-P1-1 自动任务前台服务
 * 借鉴自阅读T (skybbk1001/legadoT)
 *
 * 调度策略：
 * - Android 15+（API 35 / VANILLA_ICE_CREAM）：shortService + AlarmManager 精确闹钟
 * - Android 15 以下：dataSync 前台服务 + 协程循环
 */
class AutoTaskService : BaseService() {

    companion object {
        private const val DATA_SYNC_IDLE_CHECK_MS = 60_000L
        private const val DATA_SYNC_MIN_DELAY_MS = 1_000L
        private const val FIRST_RUN_GRACE_MS = 5 * 60_000L
        /**
         * R6（B2，2026-09-23）：单轮执行预算（毫秒）。
         * 取值必须**明显低于**短时 FGS 的系统上限（`shortService` ≈3 分钟）⇒ 取 150s，
         * 给收尾留出余量（更新通知、释放 taskLock），避免被系统在任务中途掐断。
         * 简化说明：未做用户可配（需新增设置项 UI 与文案）；升级路径：需要时提升为
         * `PreferKey` 配置键 + 设置页开关，复用本常量作为默认值。
         */
        private const val ROUND_BUDGET_MS = 150_000L

        /**
         * W2-3.2.1（U-P0-6）：**启动前**预算（毫秒）。
         *
         * 与 [ROUND_BUDGET_MS] 分工：这里只决定「还要不要再启动新任务」，已启动任务不受影响；
         * 150s 批预算由看门狗 [WATCHDOG_TIMEOUT_MS] 与 WakeLock 上限兜底。
         * 取 90s：给已启动的 2 个并发任务留出收尾时间，避免本轮把 FGS 窗口用满。
         */
        private const val START_BUDGET_MS = 90_000L

        /**
         * W2-3.2.3：看门狗超时（毫秒）= 150s 批预算 + 5s 收尾余量。
         *
         * 与 [AutoTaskWakeLease.MAX_HOLD_MS] 同口径（测试断言两者相等）：到点若本轮仍未结束，
         * 停止服务并记日志；Rhino 阻塞线程无法被取消，停止服务是能保证的边界。
         */
        private const val WATCHDOG_TIMEOUT_MS = ROUND_BUDGET_MS + 5_000L

        var isRun = false
            private set

        /**
         * 进程内正在执行的规则 id（跨服务实例去重）。
         *
         * 背景：`lastRunAt` 只在任务完成时写；Rhino 长脚本可超过看门狗 155s 被 stopSelf，
         * 新实例/下一轮再次判定「到期」会把同一条规则**并发再跑一遍**。
         */
        private val inFlightRuleIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        fun start(context: Context) {
            // 开启服务 = 开启自动任务：全仓原先只有 stop 写入 false，没有任何 true 写入点，
            // 导致 refreshSchedule / AlarmRepair / onStartCommand 全被 false 守卫短路（功能等于不可用）。
            context.putPrefBoolean(PreferKey.autoTaskService, true)
            // W2-3.2.4：开启（或冷启动进入）时补注册闹钟补偿任务；未开启服务时内部直接返回
            AutoTaskAlarmRepairScheduler.ensureScheduled(context)
            dispatchForeground(context, IntentAction.start)
        }

        fun stop(context: Context) {
            context.startService<AutoTaskService> {
                action = IntentAction.stop
            }
        }

        fun refresh(context: Context) {
            // W2-3.2.4：规则变更/开机重排时同样确保补偿任务在册（幂等）
            AutoTaskAlarmRepairScheduler.ensureScheduled(context)
            dispatchForeground(context, IntentAction.refreshSchedule)
        }

        private fun dispatchForeground(
            context: Context,
            action: String
        ) {
            val intent = Intent(context, AutoTaskService::class.java).apply {
                this.action = action
            }
            context.startForegroundServiceCompat(intent)
        }
    }

    private var notificationContent = appCtx.getString(R.string.service_starting)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val maxLogLength = 4000
    private val taskLock = Mutex()

    /** T1-32：并发执行时通知文本与刷新必须成对更新，否则会出现「A 的文案配 B 的刷新」。 */
    private val notificationMutex = Mutex()
    private var dataSyncLoopJob: Job? = null

    private val notificationBuilder by lazy {
        NotificationCompat.Builder(this, AppConst.channelIdAutoTask)
            .setSmallIcon(R.drawable.ic_web_service_noti)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(
                io.legado.app.help.notification.NotificationBehavior.groupKey(
                    appCtx.packageName,
                    io.legado.app.help.notification.NotificationCategory.AUTO_TASK
                )
            )
            .setContentTitle(getString(R.string.auto_task_service))
            .setContentText(notificationContent)
            // R29.6 点击落地：自动任务通知 → 自动任务结果页
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    NotificationId.AutoTaskService,
                    Intent(this, io.legado.app.ui.autoTask.AutoTaskActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .addAction(
                R.drawable.ic_stop_black_24dp,
                getString(R.string.cancel),
                servicePendingIntent<AutoTaskService>(IntentAction.stop)
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == IntentAction.stop) {
            putPrefBoolean(PreferKey.autoTaskService, false)
            dataSyncLoopJob?.cancel()
            dataSyncLoopJob = null
            cancelNextAlarm()
            // 停止时同时撤掉补偿 Worker：否则私有周期任务仍每 15 分钟空转唤醒
            AutoTaskAlarmRepairScheduler.cancel(this)
            stopSelf()
            return START_NOT_STICKY
        }

        val result = super.onStartCommand(intent, flags, startId)
        if (result == START_NOT_STICKY) {
            return result
        }
        if (useAlarmFgsMode()) {
            runDueAndReschedule(startId)
        } else {
            if (!getPrefBoolean(PreferKey.autoTaskService)) {
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            cancelNextAlarm()
            runDueNoReschedule()
            ensureDataSyncLoopRunning()
        }
        return result
    }

    override fun onDestroy() {
        isRun = false
        dataSyncLoopJob?.cancel()
        dataSyncLoopJob = null
        super.onDestroy()
        notificationManager.cancel(NotificationId.AutoTaskService)
    }

    private fun runDueAndReschedule(startId: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            // 异常不得冒泡到 lifecycleScope（未捕获协程异常会直接崩应用），且必须保证
            // stopSelfResult 一定执行（原实现放在 try 之外，任务抛错后服务残留前台）。
            try {
                if (!getPrefBoolean(PreferKey.autoTaskService)) {
                    cancelNextAlarm()
                    return@launch
                }
                taskLock.withLock {
                    isRun = true
                    try {
                        // 先排好下一次闹钟再执行任务。shortService 单次约 3 分钟会触发
                        // onTimeout -> stopSelf，取消 lifecycleScope；若把排程放在任务之后，
                        // 长任务超时就漏排下一次，导致整条定时链中断。提前排程保证链路不断。
                        scheduleNextRunFromRules()
                        processDueTasks()
                    } finally {
                        isRun = false
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppLog.put("自动任务执行失败（本轮已中止）", t)
            } finally {
                stopSelfResult(startId)
            }
        }
    }

    private fun runDueNoReschedule() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!getPrefBoolean(PreferKey.autoTaskService)) {
                    stopSelf()
                    return@launch
                }
                taskLock.withLock {
                    isRun = true
                    try {
                        processDueTasks()
                    } finally {
                        isRun = false
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppLog.put("自动任务执行失败（无重排程轮次）", t)
            }
        }
    }

    private fun ensureDataSyncLoopRunning() {
        if (dataSyncLoopJob?.isActive == true) return
        if (!hasEnabledRule()) {
            stopSelf()
            return
        }
        dataSyncLoopJob = lifecycleScope.launch(Dispatchers.IO) {
            AppLog.put("AutoTask dataSync loop started")
            while (isActive && !useAlarmFgsMode()) {
                if (!getPrefBoolean(PreferKey.autoTaskService)) {
                    break
                }
                val rules = AutoTask.getRules()
                if (!hasEnabledRule(rules)) {
                    break
                }
                val delayMs = computeDataSyncDelayMs(rules)
                delay(delayMs)
                if (!getPrefBoolean(PreferKey.autoTaskService)) {
                    break
                }
                try {
                    taskLock.withLock {
                        isRun = true
                        try {
                            processDueTasks()
                        } finally {
                            isRun = false
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // 单轮失败不得杀死常驻循环（否则后续规则永不执行）
                    AppLog.put("自动任务循环单轮失败，等待下一轮", t)
                }
            }
            AppLog.put("AutoTask dataSync loop stopped")
            dataSyncLoopJob = null
            if (!getPrefBoolean(PreferKey.autoTaskService) || !hasEnabledRule()) {
                stopSelf()
            }
        }
    }

    private fun computeDataSyncDelayMs(rules: List<AutoTaskRule>): Long {
        val now = System.currentTimeMillis()
        // R30.3：定时体检与规则任务同表取最早到期时刻，避免开启体检但无规则时始终按 60s 空转
        val nextRunAt = listOfNotNull(
            computeNextRunAt(rules),
            QualityAutoCheckRunner.nextDueAt(this, now)
        ).minOrNull() ?: return DATA_SYNC_IDLE_CHECK_MS
        val delayMs = nextRunAt - now
        return delayMs.coerceAtLeast(DATA_SYNC_MIN_DELAY_MS)
    }

    private suspend fun processDueTasks() {
        // R30.3：定时体检（每周一次，开关默认关；关闭/未到期由纯函数直接返回零请求）
        kotlin.runCatching {
            QualityAutoCheckRunner.runIfDue(this)
        }.onFailure { AppLog.put("定时体检执行失败", it) }
        val rules = AutoTask.getRules()
        if (rules.isEmpty()) {
            notificationContent = getString(R.string.auto_task_no_task)
            upNotification()
            if (useAlarmFgsMode()) {
                cancelNextAlarm()
            }
            return
        }
        val enabled = rules.filter { it.enable }
        if (enabled.isEmpty()) {
            notificationContent = getString(R.string.auto_task_no_enabled)
            upNotification()
            if (useAlarmFgsMode()) {
                cancelNextAlarm()
            }
            return
        }

        val now = System.currentTimeMillis()
        // T1-32：先筛选到期任务（cron 校验就地解决），再交给并发内核执行。
        // 修复前 forEach 里直接 await runTask ⇒ 严格串行，一条慢任务把后续推出 FGS 窗口。
        val dueTasks = mutableListOf<AutoTaskRule>()
        enabled.forEach { task ->
            val cron = task.cron?.trim().orEmpty()
            if (cron.isBlank()) {
                updateCronError(task, getString(R.string.auto_task_cron_invalid))
                return@forEach
            }
            val schedule = CronSchedule.parse(cron)
            if (schedule == null) {
                updateCronError(task, getString(R.string.auto_task_cron_invalid))
                return@forEach
            }
            val baseTime = resolveBaseTime(task.lastRunAt, now)
            val nextRun = schedule.nextTimeAfter(baseTime)
            if (nextRun == null) {
                updateCronError(task, getString(R.string.auto_task_cron_invalid))
                return@forEach
            }
            if (nextRun <= now) {
                dueTasks.add(task)
            }
        }
        if (dueTasks.isEmpty()) {
            notificationContent = getString(R.string.auto_task_running_state)
            upNotification()
            return
        }

        // R6（B2，2026-09-23）：单轮执行**预算护栏**。
        // 背景：Alarm/短时 FGS 模式下一次执行窗口受系统上限约束（`shortService` 约 3 分钟，
        // 见 :153-155 注释）；修复前对「单条规则耗时」无任何约束，前面的规则一旦卡住，
        // 系统会在**任务中途**掐断服务（:158 的 finally 都来不及跑），既无日志也可能留下半完成状态。
        // 现在：预算用尽后不再启动新任务，并留下「规则 id + 阶段 + 已耗时」日志。
        // 注：阻塞中的 Rhino 脚本无法被墙钟超时打断（本项目无 Rhino 指令计数级 ContextFactory），
        //     故护栏作用于「规则之间」，而不是「规则内部」；跳过的规则本轮不更新 lastRunAt，
        //     下一次调度仍会判定为到期 ⇒ 不会丢任务（仅延后）。
        val roundStartAt = System.currentTimeMillis()
        // W2-3.2：本轮持**有界** WakeLock（≤155s，系统级超时兜底），并起看门狗；
        // 看门狗到点只 stopSelf（Rhino 阻塞线程无法被取消），未完成规则下次仍到期 ⇒ 从断点继续。
        val wakeLease = AutoTaskWakeLease(this)
        wakeLease.acquire()
        val watchdog = AutoTaskWatchdog.start(WATCHDOG_TIMEOUT_MS) {
            AppLog.put(
                "自动任务：单轮超过 ${WATCHDOG_TIMEOUT_MS}ms 未结束，停止服务" +
                    "（未完成规则下轮继续，省电锁随服务释放）"
            )
            stopSelf()
        }
        try {
            // W2-3.2.1：启动前预算 90s（已启动任务不受影响；150s 批预算仍由看门狗/锁上限兜底）
            val skippedByBudget = AutoTaskConcurrency.runDueTasks(
                tasks = dueTasks,
                budgetMs = START_BUDGET_MS,
                startAt = roundStartAt,
                onSkipped = { task ->
                    AppLog.put(
                        "自动任务：本轮启动预算用尽，跳过规则 id=${task.id} 阶段=规则调度前 " +
                            "已耗时=${System.currentTimeMillis() - roundStartAt}ms"
                    )
                }
            ) { task ->
                // W1-2.4：以任务身份执行 —— Cookie 只落任务容器；结束即释放，不回写全局
                val taskId = task.id.toString()
                // 同一规则已在执行 ⇒ 跳过本轮（防长脚本被新实例重复触发）
                if (!inFlightRuleIds.add(taskId)) {
                    AppLog.put("自动任务：规则 id=$taskId 仍在执行，跳过本轮重复触发")
                    return@runDueTasks
                }
                try {
                    AutoTaskContext.runAsTask(taskId) {
                        runTask(task)
                    }
                } finally {
                    TaskCookieJar.clear(taskId)
                    inFlightRuleIds.remove(taskId)
                }
            }
            if (skippedByBudget > 0) {
                notificationContent = getString(R.string.auto_task_round_budget_exceeded, skippedByBudget)
                upNotification()
            }
        } finally {
            watchdog.cancel()
            wakeLease.release()
        }
    }

    private fun scheduleNextRunFromRules() {
        if (!useAlarmFgsMode()) return
        val now = System.currentTimeMillis()
        val nextRunAt = AutoTaskNextAlarm.nextAt(
            AutoTask.getRules(),
            now,
            extraNextAt = QualityAutoCheckRunner.nextAlarmAt(this, now)
        )
        if (nextRunAt == null) {
            cancelNextAlarm()
            return
        }
        scheduleNextAlarm(nextRunAt)
    }

    private fun computeNextRunAt(rules: List<AutoTaskRule>): Long? {
        val enabled = rules.filter { it.enable }
        if (enabled.isEmpty()) return null
        val now = System.currentTimeMillis()
        var nextRunAt: Long? = null
        enabled.forEach { task ->
            val cron = task.cron?.trim().orEmpty()
            if (cron.isBlank()) return@forEach
            val schedule = CronSchedule.parse(cron) ?: return@forEach
            val baseTime = resolveBaseTime(task.lastRunAt, now)
            val next = schedule.nextTimeAfter(baseTime) ?: return@forEach
            val current = nextRunAt
            nextRunAt = if (current == null) next else minOf(current, next)
        }
        return nextRunAt
    }

    private fun scheduleNextAlarm(triggerAt: Long) {
        if (!useAlarmFgsMode()) return
        // W2-3.2.4：与补偿 Worker 共用同一注册实现（同一 PendingIntent 身份、同一日志口径）
        AutoTaskAlarmSchedule.schedule(this, triggerAt)
    }

    private fun cancelNextAlarm() {
        AutoTaskAlarmSchedule.cancel(this)
    }

    private fun useAlarmFgsMode(): Boolean = useAutoTaskAlarmMode()

    private fun hasEnabledRule(rules: List<AutoTaskRule>): Boolean {
        // R30.3：开启定时体检也算有活可做（否则无规则时服务立刻自停，体检永不触发）
        return rules.any { it.enable } || QualityAutoCheckRunner.isEnabled(this)
    }

    private fun hasEnabledRule(): Boolean {
        return hasEnabledRule(AutoTask.getRules())
    }

    private fun resolveBaseTime(lastRunAt: Long, now: Long): Long {
        return if (lastRunAt > 0L) lastRunAt else now - FIRST_RUN_GRACE_MS
    }

    private suspend fun runTask(task: AutoTaskRule) {
        val script = normalizeScript(task.script)
        if (script.isBlank()) {
            val now = System.currentTimeMillis()
            AutoTask.update(task.id) {
                it.copy(
                    lastRunAt = now,
                    lastError = getString(R.string.auto_task_script_empty)
                )
            }
            return
        }
        val source = AutoTask.buildSource(task)
        publishNotification(getString(R.string.auto_task_running, task.name))
        val startAt = System.currentTimeMillis()
        runCatching {
            // W2-3.1：有断点时才注入 __taskCheckpoint（无断点 ⇒ 脚本可见全局变量与改造前一致）
            source.evalJS(script) {
                AutoTaskCheckpoint.bind(this, task.checkpoint)
            }
        }.onSuccess { result ->
            try {
                val cost = System.currentTimeMillis() - startAt
                val logLines = mutableListOf<String>()
                AutoTaskProtocol.handle(result, this, task.name) { msg ->
                    AppLog.put("AutoTask[${task.id}] ${task.name}: $msg")
                    logLines.add(msg)
                }
                // W2-3.1：脚本返回 {"checkpoint": "..."} 才更新断点；不含该键 ⇒ 保留原值
                val checkpointUpdate = AutoTaskCheckpoint.parseUpdate(result)
                val detail = result?.toString()?.take(200)
                val msg = if (detail.isNullOrBlank()) {
                    "AutoTask[${task.id}] ${task.name} done (${cost}ms)."
                } else {
                    "AutoTask[${task.id}] ${task.name} done (${cost}ms): $detail"
                }
                val lastRun = System.currentTimeMillis()
                val lastLog = buildLastLog(logLines, detail, cost, lastRun)
                AutoTask.update(task.id) {
                    it.copy(
                        lastRunAt = lastRun,
                        lastResult = detail,
                        lastError = null,
                        lastLog = lastLog,
                        checkpoint = if (checkpointUpdate.present) {
                            checkpointUpdate.value
                        } else {
                            it.checkpoint
                        }
                    )
                }
                publishNotification(
                    getString(
                        R.string.auto_task_last_run,
                        timeFormat.format(Date(lastRun))
                    )
                )
                AppLog.put(msg)
            } catch (error: Throwable) {
                val msg = error.localizedMessage ?: error.toString()
                val lastLog = buildErrorLog(msg, error, System.currentTimeMillis())
                AutoTask.update(task.id) {
                    it.copy(
                        lastRunAt = System.currentTimeMillis(),
                        lastError = msg,
                        lastLog = lastLog
                    )
                }
                publishNotification(getString(R.string.auto_task_failed, msg))
                AppLog.put("AutoTask[${task.id}] ${task.name} failed: $msg", error)
            }
        }.onFailure { error ->
            val msg = error.localizedMessage ?: error.toString()
            val lastLog = buildErrorLog(msg, error, System.currentTimeMillis())
            AutoTask.update(task.id) {
                it.copy(
                    lastRunAt = System.currentTimeMillis(),
                    lastError = msg,
                    lastLog = lastLog
                )
            }
            publishNotification(getString(R.string.auto_task_failed, msg))
            AppLog.put("AutoTask[${task.id}] ${task.name} failed: $msg", error)
        }
    }

    private fun normalizeScript(script: String): String {
        return AutoTask.normalizeScript(script)
    }

    private fun upNotification() {
        notificationBuilder.setContentText(notificationContent)
        notificationManager.notify(NotificationId.AutoTaskService, notificationBuilder.build())
    }

    /** T1-32：并发路径下的通知更新（文案与刷新原子成对）。 */
    private suspend fun publishNotification(content: String? = null) {
        notificationMutex.withLock {
            if (content != null) {
                notificationContent = content
            }
            upNotification()
        }
    }

    private fun updateCronError(task: AutoTaskRule, message: String) {
        if (task.lastError == message) return
        AutoTask.update(task.id) {
            val now = System.currentTimeMillis()
            it.copy(lastError = message, lastLog = buildErrorLog(message, null, now))
        }
    }

    private fun buildLastLog(
        lines: List<String>,
        detail: String?,
        cost: Long,
        runAt: Long
    ): String {
        val time = formatLogTime(runAt)
        val sb = StringBuilder()
        sb.append("[OK] ").append(time).append('\n')
        sb.append("耗时: ").append(cost).append("ms")
        if (lines.isNotEmpty()) {
            sb.append('\n').append("动作:")
            lines.forEach { line ->
                sb.append('\n').append("- ").append(line)
            }
        }
        if (!detail.isNullOrBlank()) {
            sb.append('\n').append("返回: ").append(detail)
        }
        val text = sb.toString().ifBlank { "执行完成" }
        return if (text.length > maxLogLength) text.take(maxLogLength) else text
    }

    private fun buildErrorLog(msg: String, error: Throwable?, runAt: Long): String {
        val time = formatLogTime(runAt)
        val detail = error?.stackTraceStr.orEmpty()
        val sb = StringBuilder()
        sb.append("[FAIL] ").append(time).append('\n')
        sb.append("错误: ").append(msg)
        if (detail.isNotBlank()) {
            sb.append('\n').append("堆栈:").append('\n').append(detail)
        }
        val text = sb.toString()
        return if (text.length > maxLogLength) text.take(maxLogLength) else text
    }

    private fun formatLogTime(time: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(time))
    }

    override fun startForegroundNotification() {
        notificationBuilder.setContentText(notificationContent)
        val notification = notificationBuilder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceType = if (useAlarmFgsMode()) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            startForeground(NotificationId.AutoTaskService, notification, serviceType)
        } else {
            startForeground(NotificationId.AutoTaskService, notification)
        }
    }
}

package io.legado.app.ui.log

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.AppLog
import androidx.viewbinding.ViewBinding
import io.legado.app.base.attachComposeContent
import io.legado.app.base.composeShell
import io.legado.app.help.CrashHandler
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.log.LogRedactor
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.FileDoc
import io.legado.app.utils.delete
import io.legado.app.utils.find
import io.legado.app.utils.getFile
import io.legado.app.utils.list
import io.legado.app.utils.openInputStream
import io.legado.app.utils.sendToClip
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import splitties.init.appCtx
import java.io.File
import java.io.FileFilter

/**
 * 日志管理中心（log-system-upgrade AD-04）：全屏 4 Tab（应用日志/崩溃日志/文件日志/堆转储）。
 * 状态 owner = LogManageState（本 Activity 持有），Screen 纯展示 + 回调；
 * 文件类扫描/删除/清除走 Coroutine.async IO 线程，应用日志删除为同步内存操作（AppLog.removeLogs）；
 * 查看走尾部截断（AD-05）；文件删除逐文件容错（AD-06）。
 */
class LogActivity : BaseActivity<ViewBinding>() {

    companion object {
        // 跨页跳转直达指定 Tab（ordinal：0 应用/1 崩溃/2 文件/3 堆转储）；原精准管理页「崩溃日志」入口
        // 已随 log-system-upgrade 收口移除，当前暂无调用方，机制保留待复用
        const val EXTRA_INITIAL_TAB = "initialTab"
        const val TAB_CRASH = 1

        // AD-05: 大文件查看尾部截断行数
        private const val TAIL_LINES = 500
    }

    override val binding: ViewBinding by lazy { composeShell(this) }

    private val state = LogManageState()

    /** 管理页背景透明度消费链（R9）：与在册管理族宿主同口径，透出底图/按透明度叠底色 */
    override fun manageBackgroundAlphaEnabled(): Boolean = true

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        state.tab = LogTab.entries[intent.getIntExtra(EXTRA_INITIAL_TAB, 0)
            .coerceIn(0, LogTab.entries.lastIndex)]
        binding.root.attachComposeContent {
            LegadoTheme {
                LogManageScreen(
                    state = state,
                    onBack = { finish() },
                    onRefresh = { refreshAll() },
                    onDeleteAppLogs = { deleteAppLogs(it) },
                    onDeleteFiles = { deleteFiles(it) },
                    onClearAll = { clearAll() },
                    onCreateHeapDump = { createHeapDump() },
                    onExport = { LogExporter.saveLog() },
                    onShareFile = { shareFile(it) },
                    onViewFile = { viewFile(it) },
                    onViewAppLog = { viewAppLog(it) },
                    onCopyAppLog = { copyAppLog(it) }
                )
            }
        }
        refreshAll()
        // W4-5.15（R-NS-04）：应用日志实时刷新（仅 APP Tab；1s 读内存环形缓冲，不触 IO）
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(1000)
                    if (state.tab == LogTab.APP) {
                        state.appLogs = AppLog.logs
                    }
                }
            }
        }
    }

    // ===================== 数据扫描 =====================

    private fun refreshAll() {
        Coroutine.async {
            Triple(scanCrashFiles(), scanDir("logs"), scanDir("heapDump"))
        }.onSuccess { (crash, logs, heap) ->
            state.crashFiles = crash
            state.logFiles = logs
            state.heapFiles = heap
            state.appLogs = AppLog.logs
            state.loading = false
        }.onError {
            state.loading = false
            AppLog.putDebugWithTag(
                AppLog.TAG_DATA, "日志扫描失败: ${it.localizedMessage}", it, AppLog.Level.WARN
            )
        }
    }

    /** 崩溃目录扫描（对齐 CrashLogsDialog：externalCache/crash + 备份目录/crash 副本，按名去重） */
    private fun scanCrashFiles(): List<LogFileItem> {
        val list = arrayListOf<LogFileItem>()
        appCtx.externalCacheDir
            ?.getFile("crash")
            ?.listFiles(FileFilter { it.isFile })
            ?.forEach { list.add(LogFileItem(it.name, it.length(), file = it)) }
        val backupPath = AppConfig.backupPath
        if (!backupPath.isNullOrEmpty()) {
            FileDoc.fromUri(Uri.parse(backupPath), true)
                .find("crash")
                ?.list { !it.isDir }
                ?.forEach { list.add(LogFileItem(it.name, it.size, doc = it)) }
        }
        return list.sortedByDescending { it.name }.distinctBy { it.name }
    }

    private fun scanDir(name: String): List<LogFileItem> =
        appCtx.externalCacheDir
            ?.getFile(name)
            ?.listFiles()
            ?.filter { it.isFile }
            ?.map { LogFileItem(it.name, it.length(), file = it) }
            ?.sortedByDescending { it.name }
            ?: emptyList()

    // ===================== 删除与清除 =====================

    private fun deleteAppLogs(entries: List<AppLog.LogEntry>) {
        AppLog.removeLogs(entries)
        state.selectedAppLogs = emptyList()
        state.selecting = false
        state.appLogs = AppLog.logs
    }

    private fun deleteFiles(items: List<LogFileItem>) {
        Coroutine.async {
            items.forEach { item ->
                // AD-06: 逐文件容错，占用中文件失败不中断（7 天自动清理兜底）
                kotlin.runCatching { item.file?.delete() }
                item.doc?.delete()
            }
        }.onSuccess {
            state.selectedFileKeys = emptySet()
            state.selecting = false
            refreshAll()
        }.onError {
            toastOnUi(it.localizedMessage)
        }
    }

    private fun clearAll() {
        Coroutine.async {
            AppLog.clear()
            var cleared = 0
            var skipped = 0
            fun deleteIn(dir: File?) {
                dir?.listFiles()?.forEach { file ->
                    if (kotlin.runCatching { file.delete() }.getOrDefault(false)) cleared++
                    else skipped++
                }
            }
            // logs 目录（含 .lck 锁文件）/ crash / heapDump（AD-06）
            deleteIn(appCtx.externalCacheDir?.getFile("logs"))
            deleteIn(appCtx.externalCacheDir?.getFile("crash"))
            deleteIn(appCtx.externalCacheDir?.getFile("heapDump"))
            // 备份目录 crash 副本
            AppConfig.backupPath?.let { backupPath ->
                FileDoc.fromUri(Uri.parse(backupPath), true).find("crash")?.delete()
            }
            Pair(cleared, skipped)
        }.onSuccess { (cleared, skipped) ->
            toastOnUi(getString(R.string.log_cleared, cleared, skipped))
            refreshAll()
        }.onError {
            AppLog.put("一键清除日志失败\n${it.localizedMessage}", it)
            toastOnUi(it.localizedMessage)
        }
    }

    // ===================== 查看与分享 =====================

    /**
     * 创建堆转储（log-system-upgrade 用户反馈收口：自 PreciseManageFragment 平移，含交互时序保留完整逻辑）
     * 协程结束时（无论成败）刷新全部 Tab 数据；成功后堆转储副本同时写入备份目录
     */
    private fun createHeapDump() {
        Coroutine.async {
            val backupPath = AppConfig.backupPath ?: let {
                toastOnUi("未设置备份目录")
                return@async
            }
            if (!AppConfig.recordHeapDump) {
                toastOnUi("未开启堆转储记录，请去其他设置里打开记录堆转储")
                delay(3000)
            }
            toastOnUi("开始创建堆转储")
            System.gc()
            CrashHandler.doHeapDump(true)
            val doc = FileDoc.fromUri(Uri.parse(backupPath), true)
            if (!LogExporter.copyHeapDump(doc)) {
                toastOnUi("未找到堆转储文件")
            } else {
                toastOnUi("已保存至备份目录")
            }
        }.onError {
            AppLog.put("保存堆转储失败\n${it.localizedMessage}", it)
        }.onFinally {
            refreshAll()
        }
    }

    /**
     * 应用日志详情：完整消息 + Throwable 堆栈。
     * F191：详情弹窗支持 ‹› 逐条翻阅（位置指示），翻阅范围为**当前筛选结果**（与列表同口径）。
     */
    private fun viewAppLog(entry: AppLog.LogEntry) {
        val list = state.filteredAppLogs()
        val index = list.indexOfFirst { it === entry }.takeIf { it >= 0 } ?: 0
        val current = list.getOrNull(index) ?: entry
        val dialog = TextDialog(current.level.name, formatAppLogContent(current))
        if (list.size > 1) {
            dialog.setPaging(
                total = list.size,
                startIndex = index,
                titleProvider = { list.getOrNull(it)?.level?.name.orEmpty() },
                contentProvider = { list.getOrNull(it)?.let(::formatAppLogContent).orEmpty() }
            )
        }
        showDialogFragment(dialog)
    }

    /** 应用日志正文（消息 + 堆栈文本）：详情与翻阅共用同一构造口径；W4-5.15 默认脱敏 */
    private fun formatAppLogContent(entry: AppLog.LogEntry): String =
        LogRedactor.redact(
            entry.message + (entry.throwable?.let { "\n\n${it.stackTraceToString()}" } ?: "")
        )

    /** 文件查看：尾部 TAIL_LINES 行截断（AD-05），防大文件 OOM */
    private fun viewFile(item: LogFileItem) {
        Coroutine.async {
            val stream = item.file?.inputStream()
                ?: item.doc?.openInputStream()?.getOrNull()
                ?: return@async null
            val lines = stream.bufferedReader().use { it.readLines().takeLast(TAIL_LINES) }
            val content = lines.joinToString("\n")
            if (lines.size >= TAIL_LINES) {
                getString(R.string.log_truncated, TAIL_LINES) + "\n\n" + content
            } else {
                content
            }
        }.onSuccess { content ->
            content?.let { showDialogFragment(TextDialog(item.name, it)) }
        }.onError {
            toastOnUi(it.localizedMessage)
        }
    }

    private fun shareFile(item: LogFileItem) {
        val file = item.file ?: return
        kotlin.runCatching {
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileProvider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.share)))
        }.onFailure {
            toastOnUi(it.localizedMessage)
        }
    }

    private fun copyAppLog(entry: AppLog.LogEntry) {
        sendToClip(LogRedactor.redact(entry.message))
        toastOnUi(getString(R.string.log_copy_done))
    }

}

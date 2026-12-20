package io.legado.app.service.kernel

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.UrlRecord
import io.legado.app.help.CrashHandler
import io.legado.app.utils.FileUtils
import io.legado.app.utils.externalCache
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

/**
 * ⑬ 诊断域（release 5）业务内核（web-mcp-productization 二期 · tasks 2.19 / 2.28）。
 *
 * 契约同 [BookKernel]：只返回结构化 Map、全链挂起、零 `runBlocking`、失败抛异常。
 *
 * 缓存统计/清理（`cache_stats` / `cache_clear`）自 R24 起统一委托 [StorageKernel]：
 * 8 类分项（书籍/视频/音频/WebView/TTS/图片/下载/临时）单一数据源，本类只保留旧四类口径投影
 * （旧 `audio` 曾指 `cacheDir/httpTTS`，现归 TTS；投影时把 `audio + tts` 合并回旧 `audio`）。
 * 删除保护同款口径：视频播放中拒删视频目录、朗读/有声书运行中拒删音频目录。
 *
 * 输出安全：URL / 错误文本里的敏感 query 参数（token/key/secret/…）一律打码为 `***`
 * —— 本内核**不 import `web/utils/AuditSanitizer`**（G-22 禁止 Kernel 依赖 web 层），故自带等价实现。
 */
object DiagKernel {

    const val KIND_BOOKS = "books"
    const val KIND_VIDEO = "video"
    const val KIND_AUDIO = "audio"
    const val KIND_WEBVIEW = "webview"
    const val KIND_ALL = "all"

    private const val CRASH_DIR_NAME = "crash"
    private const val HEAP_DUMP_DIR_NAME = "heapDump"

    /**
     * URL 敏感 query 参数键（打码用；不区分大小写）。
     *
     * ⚠️ 必须与 `web/utils/AuditSanitizer.SECRET_KEYS` **人工保持超集**（G-22 禁止 Kernel 依赖 web 层，
     * 故不能直接 import）。此前本表缺 `access_token` / `refresh_token` / `app_key` / `pwd` / `session*`
     * 等常见 OAuth/会话参数 ⇒ 诊断与 `urlRecordQuery` 会把凭证原样返回给调用方。
     */
    private val SENSITIVE_KEYS = listOf(
        "token", "accesstoken", "access_token", "refreshtoken", "refresh_token",
        "key", "apikey", "api_key", "appkey", "app_key",
        "secret", "client_secret", "clientsecret",
        "password", "passwd", "pwd",
        "auth", "authorization", "credential", "credentials",
        "cookie", "session", "sessionid", "session_id",
        "sign", "signature", "sig"
    )
    private val SENSITIVE_QUERY = Regex(
        "(?i)([?&](?:${SENSITIVE_KEYS.joinToString("|")})=)([^&#\\s]*)"
    )

    /** 打码 URL 中敏感 query 参数（保留路径与结构，便于 AI 判断请求走向）。 */
    fun maskUrl(raw: String?): String? = raw?.replace(SENSITIVE_QUERY, "$1***")

    /**
     * `cache_stats` 的底层数据（⑯ 存储域复用；此处供 ⑬ 的 `cache_clear` 结果对照）。
     *
     * R24 起统计与删除统一收口到 [StorageKernel]（8 类分项单源），本方法只做旧四类口径投影：
     * 旧 `audio` 含义是 `cacheDir/httpTTS`，现归入 TTS 分类 ⇒ 此处把 `audio + tts` 合并回旧 `audio`，
     * 保证既有 MCP/Web 调用方看到的数量与含义不变（书籍/视频/WebView 一一对应）。
     */
    suspend fun cacheStats(): Map<String, Any?> = StorageKernel.cacheStats()

    /**
     * `cache_clear`：清理**可重建缓存**（不触碰用户数据 —— 书架/书源/记录均不在其列）。
     *
     * 播放/朗读中命中对应目录时**跳过并在 `skipped` 里如实回告**（不静默删）。
     * R24 起删除逻辑统一走 [StorageKernel.clearByKind]（与存储管理页同一入口，含 LongTask 接入）。
     */
    suspend fun cacheClear(kind: String = KIND_ALL): Map<String, Any?> =
        StorageKernel.clearByKind(kind)

    private fun UrlRecord.toMasked(): Map<String, Any?> = mapOf(
        "id" to id,
        "url" to maskUrl(url),
        "domain" to domain,
        "method" to method,
        "sourceName" to sourceName,
        "timestamp" to timestamp,
        "responseCode" to responseCode,
        "durationMs" to duration,
        "errorMsg" to maskUrl(errorMsg),
    )

    /**
     * `url_record_query`：查询 URL 访问记录（URL 敏感参数打码）。
     *
     * 口径：库侧按 `keyword/domain` 过滤（`UrlRecordDao` 既有方法），再在**输出侧**打码与截断。
     */
    suspend fun urlRecordQuery(
        keyword: String? = null,
        domain: String? = null,
        limit: Int = 200,
    ): Map<String, Any?> = withContext(IO) {
        val dao = appDb.urlRecordDao
        val raw: List<UrlRecord> = when {
            !keyword.isNullOrBlank() -> dao.search(keyword)
            !domain.isNullOrBlank() -> dao.getByDomain(domain)
            else -> dao.getAll()
        }
        val cap = if (limit > 0) limit else raw.size
        mapOf(
            "total" to dao.getCount(),
            "returned" to minOf(raw.size, cap),
            "records" to raw.take(cap).map { it.toMasked() },
        )
    }

    /** `url_record_clear`：按天数清理历史记录（`days <= 0` 表示清空全部）。 */
    suspend fun urlRecordClear(days: Int = 7): Map<String, Any?> = withContext(IO) {
        val dao = appDb.urlRecordDao
        val before = dao.getCount()
        val removed = if (days <= 0) {
            dao.deleteAll()
        } else {
            val cutoff = System.currentTimeMillis() - days.toLong() * 24 * 60 * 60 * 1000
            dao.deleteOldRecords(cutoff)
        }
        mapOf("before" to before, "removed" to removed, "days" to days)
    }

    /** `log_dump`：建立堆转储（写入 externalCache 下 heapDump 目录的 .hprof 文件，可手动触发）。 */
    suspend fun logDump(): Map<String, Any?> = withContext(IO) {
        val dir = File(appCtx.externalCache, HEAP_DUMP_DIR_NAME)
        val before = listFiles(dir).size
        CrashHandler.doHeapDump(manually = true)
        mapOf(
            "triggered" to true,
            "dir" to dir.absolutePath,
            "before" to before,
            // 堆转储为异步写盘，落盘后 `log_delete(heap)` 可清理
            "note" to "堆转储已触发（异步写盘）",
        )
    }

    private fun listFiles(dir: File): List<File> =
        runCatching { dir.listFiles()?.toList() ?: emptyList() }.getOrDefault(emptyList())

    /**
     * `log_delete`：删除日志。
     *
     * targets 取值：`app`（应用运行日志，`AppLog.clear()`）/ `crash`（崩溃日志文件）/
     * `heap`（堆转储文件）。多项可串联，逐项返回删除条数。
     */
    suspend fun logDelete(targets: List<String>): Map<String, Any?> = withContext(IO) {
        require(targets.isNotEmpty()) { "targets 不能为空" }
        val results = targets.map { target ->
            when (target) {
                "app" -> {
                    val removed = AppLog.logs.size
                    AppLog.clear()
                    mapOf("target" to target, "removed" to removed)
                }

                "crash" -> {
                    val dir = File(appCtx.externalCache, CRASH_DIR_NAME)
                    val removed = listFiles(dir).size
                    FileUtils.delete(dir.absolutePath, deleteRootDir = true)
                    mapOf("target" to target, "removed" to removed, "dir" to dir.absolutePath)
                }

                "heap" -> {
                    val dir = File(appCtx.externalCache, HEAP_DUMP_DIR_NAME)
                    val removed = listFiles(dir).size
                    FileUtils.delete(dir.absolutePath, deleteRootDir = true)
                    mapOf("target" to target, "removed" to removed, "dir" to dir.absolutePath)
                }

                else -> throw IllegalArgumentException("未知日志目标：$target（支持 app/crash/heap）")
            }
        }
        mapOf("deleted" to results)
    }
}
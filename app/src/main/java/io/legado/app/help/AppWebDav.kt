package io.legado.app.help

import android.net.Uri
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookProgress
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.config.AppConfig
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.ProgressSyncPolicy
import io.legado.app.help.storage.Restore
import io.legado.app.lib.webdav.Authorization
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.legado.app.lib.webdav.WebDavFile
import io.legado.app.lib.webdav.WebDavTransportDecision
import io.legado.app.lib.webdav.WebDavTransportPolicy
import io.legado.app.model.remote.RemoteBookWebDav
import io.legado.app.utils.AlphanumComparator
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isJson
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.removePref
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File

/**
 * webDav初始化会访问网络,不要放到主线程
 */
object AppWebDav {
    private const val defaultWebDavUrl = "https://dav.jianguoyun.com/dav/"
    private val bookProgressUrl get() = "${rootWebDavUrl}bookProgress/"
    private val exportsWebDavUrl get() = "${rootWebDavUrl}books/"
    private val bgWebDavUrl get() = "${rootWebDavUrl}background/"

    var authorization: Authorization? = null
        private set

    var defaultBookWebDav: RemoteBookWebDav? = null

    /**
     * R-INK-02：最近一次认证失败原因（`cleartext_requires_opt_in` / `auth_failed` 等）。
     * 只做诊断展示；**凭据不再被自动删除** —— 用户可能只是地址填错或临时断网。
     */
    var lastAuthFailure: String? = null
        private set

    val isOk get() = authorization != null

    val isJianGuoYun get() = rootWebDavUrl.startsWith(defaultWebDavUrl, true)

    init {
        runBlocking {
            upConfig()
        }
    }

    private val rootWebDavUrl: String
        get() {
            val configUrl = appCtx.getPrefString(PreferKey.webDavUrl)?.trim()
            var url = if (configUrl.isNullOrEmpty()) defaultWebDavUrl else configUrl
            if (!url.endsWith("/")) url = "${url}/"
            AppConfig.webDavDir?.trim()?.let {
                if (it.isNotEmpty()) {
                    url = "${url}${it}/"
                }
            }
            return url
        }

    suspend fun upConfig() {
        kotlin.runCatching {
            authorization = null
            defaultBookWebDav = null
            val account = appCtx.getPrefString(PreferKey.webDavAccount)
            val password = appCtx.getPrefString(PreferKey.webDavPassword)
            if (!account.isNullOrEmpty() && !password.isNullOrEmpty()) {
                val mAuthorization = Authorization(account, password)
                checkAuthorization(mAuthorization)
                WebDav(rootWebDavUrl, mAuthorization).makeAsDir()
                WebDav(bookProgressUrl, mAuthorization).makeAsDir()
                WebDav(exportsWebDavUrl, mAuthorization).makeAsDir()
                WebDav(bgWebDavUrl, mAuthorization).makeAsDir()
                val rootBooksUrl = "${rootWebDavUrl}books/"
                defaultBookWebDav = RemoteBookWebDav(rootBooksUrl, mAuthorization)
                authorization = mAuthorization
            }
        }
    }

    @Throws(WebDavException::class)
    private suspend fun checkAuthorization(authorization: Authorization) {
        // R-INK-02：传输安全前置判定（明文地址默认拒绝，用户在设置显式开启后才放行）
        when (val decision = WebDavTransportPolicy.decide(rootWebDavUrl, AppConfig.webDavAllowCleartext)) {
            is WebDavTransportDecision.Deny -> {
                lastAuthFailure = decision.reason
                throw WebDavException("WebDAV 地址不安全：${decision.reason}")
            }

            WebDavTransportDecision.AllowWithWarning ->
                AppLog.put("WebDAV 使用明文传输（用户已显式允许）")

            WebDavTransportDecision.Allow -> Unit
        }
        if (!WebDav(rootWebDavUrl, authorization).check()) {
            // 不再 removePref(webDavPassword)：误填地址/临时断网不应丢凭据，仅记录原因供诊断
            lastAuthFailure = "auth_failed"
            appCtx.toastOnUi(R.string.webdav_application_authorization_error)
            throw WebDavException(appCtx.getString(R.string.webdav_application_authorization_error))
        } else {
            lastAuthFailure = null
        }
    }

    @Throws(Exception::class)
    suspend fun getBackupNames(): ArrayList<String> {
        val names = arrayListOf<String>()
        authorization?.let {
            var files = WebDav(rootWebDavUrl, it).listFiles()
            files = files.sortedWith { o1, o2 ->
                AlphanumComparator.compare(o1.displayName, o2.displayName)
            }.reversed()
            files.forEach { webDav ->
                val name = webDav.displayName
                if (BackupListPolicy.isRestorable(name)) {
                    names.add(name)
                }
            }
        } ?: throw NoStackTraceException("webDav没有配置")
        return names
    }

    @Throws(WebDavException::class)
    suspend fun restoreWebDav(name: String) {
        authorization?.let {
            // R9：下载落点 Backup.zipFilePath 与「清空工作目录 + 解压 + 落库」整体纳入跨流程共享锁，
            // 避免 WebDAV 恢复过程中被并发备份（或另一条恢复）清空工作目录
            Restore.restoreAll {
                val webDav = WebDav(rootWebDavUrl + name, it)
                webDav.downloadTo(Backup.zipFilePath, true)
                kotlin.runCatching {
                    FileUtils.delete(Backup.backupPath)
                    ZipUtils.unZipToPath(File(Backup.zipFilePath), Backup.backupPath)
                }.onFailure { e ->
                    AppLog.put("复制解压文件出错\n${e.localizedMessage}", e)
                }.isSuccess
            }
        }
    }

    suspend fun hasBackUp(backUpName: String): Boolean {
        authorization?.let {
            val url = "$rootWebDavUrl${backUpName}"
            return WebDav(url, it).exists()
        }
        return false
    }

    /**
     * 删除云端备份文件
     */
    suspend fun deleteBackup(name: String): Boolean {
        authorization?.let {
            val webDav = WebDav(rootWebDavUrl + name, it)
            val success = webDav.delete()
            if (success) {
                kotlin.runCatching {
                    AppLog.putDebugWithTag(AppLog.TAG_WEBDAV_BACKUP, "删除备份成功 $name")
                }
            } else {
                kotlin.runCatching {
                    AppLog.putDebugWithTag(AppLog.TAG_WEBDAV_BACKUP, "删除备份失败 $name", level = AppLog.Level.ERROR)
                }
            }
            return success
        }
        return false
    }

    /**
     * R6：按保留数量清理旧备份（上传成功后调用；失败不影响本次备份结果）。
     *
     * 只处理 `backup*`（[getBackupNames] 已过滤），且只删「清理前已存在 ∩ 当前仍在」的尾部，
     * 避免误删其他设备并发上传的新备份。
     */
    suspend fun cleanupOldBackups(retain: Int) {
        if (retain <= 0) return
        kotlin.runCatching {
            val existing = getBackupNames()
            if (existing.size <= retain) return@runCatching
            val targets = io.legado.app.help.storage.WebDavBackupRetention
                .namesToDelete(existing, getBackupNames(), retain)
            var deleted = 0
            targets.forEach { name ->
                kotlin.runCatching {
                    if (deleteBackup(name)) deleted++
                }.onFailure {
                    AppLog.putDebugWithTag(
                        AppLog.TAG_WEBDAV_BACKUP,
                        "清理旧备份失败 $name: ${it.localizedMessage}",
                        it,
                        AppLog.Level.WARN
                    )
                }
            }
            if (deleted > 0) {
                AppLog.putDebugWithTag(
                    AppLog.TAG_WEBDAV_BACKUP,
                    "清理旧备份完成 deleted=$deleted retain=$retain",
                    level = AppLog.Level.INFO
                )
            }
        }.onFailure {
            AppLog.put("WebDAV 备份清理失败: ${it.localizedMessage}", it)
        }
    }

    /**
     * 重命名云端备份文件
     * @throws WebDavException 服务器不支持 MOVE 方法时抛出
     */
    @Throws(WebDavException::class)
    suspend fun renameBackup(oldName: String, newName: String): Boolean {
        authorization?.let {
            val oldUrl = rootWebDavUrl + oldName
            val newUrl = rootWebDavUrl + newName
            val success = WebDav(oldUrl, it).move(newUrl)
            if (success) {
                kotlin.runCatching {
                    AppLog.putDebugWithTag(AppLog.TAG_WEBDAV_BACKUP, "重命名备份成功 $oldName -> $newName")
                }
            }
            return success
        }
        return false
    }

    suspend fun lastBackUp(): Result<WebDavFile?> {
        return kotlin.runCatching {
            authorization?.let {
                var lastBackupFile: WebDavFile? = null
                WebDav(rootWebDavUrl, it).listFiles().reversed().forEach { webDavFile ->
                    if (BackupListPolicy.isRestorable(webDavFile.displayName)) {
                        if (lastBackupFile == null
                            || webDavFile.lastModify > lastBackupFile.lastModify
                        ) {
                            lastBackupFile = webDavFile
                        }
                    }
                }
                lastBackupFile
            }
        }
    }

    /**
     * 获取云端所有背景名称
     */
    private suspend fun getAllBgWebDavFiles(): Result<List<WebDavFile>> {
        return kotlin.runCatching {
            if (!NetworkUtils.isAvailable())
                throw NoStackTraceException("网络未连接")
            authorization.let {
                it ?: throw NoStackTraceException("webDav未配置")
                WebDav(bgWebDavUrl, it).listFiles()
            }
        }
    }

    /**
     * 上传背景图片
     */
    suspend fun upBgs(files: Array<File>) {
        val authorization = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        val bgWebDavFiles = getAllBgWebDavFiles().getOrThrow()
            .map { it.displayName }
            .toSet()
        files.forEach {
            if (!bgWebDavFiles.contains(it.name) && it.exists()) {
                WebDav("$bgWebDavUrl${it.name}", authorization)
                    .upload(it)
            }
        }
    }

    /**
     * 下载背景图片
     */
    suspend fun downBgs() {
        val authorization = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        val bgWebDavFiles = getAllBgWebDavFiles().getOrThrow()
            .map { it.displayName }
            .toSet()
    }

    @Suppress("unused")
    suspend fun exportWebDav(byteArray: ByteArray, fileName: String) {
        if (!NetworkUtils.isAvailable()) return
        try {
            authorization?.let {
                // 如果导出的本地文件存在,开始上传
                val putUrl = exportsWebDavUrl + fileName
                WebDav(putUrl, it).upload(byteArray, "text/plain")
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("WebDav导出失败\n${e.localizedMessage}", e, true)
        }
    }

    suspend fun exportWebDav(uri: Uri, fileName: String) {
        if (!NetworkUtils.isAvailable()) return
        try {
            authorization?.let {
                // 如果导出的本地文件存在,开始上传
                val putUrl = exportsWebDavUrl + fileName
                WebDav(putUrl, it).upload(uri, "text/plain")
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("WebDav导出失败\n${e.localizedMessage}", e, true)
        }
    }

    suspend fun uploadBookProgress(
        book: Book,
        toast: Boolean = false,
        onSuccess: (() -> Unit)? = null
    ) {
        val authorization = authorization ?: return
        if (!AppConfig.syncBookProgress) return
        if (!NetworkUtils.isAvailable()) return
        try {
            val bookProgress = BookProgress(book)
            val json = GSON.toJson(bookProgress)
            val url = getProgressUrl(book.name, book.author)
            WebDav(url, authorization).upload(json.toByteArray(), "application/json")
            book.syncTime = System.currentTimeMillis()
            onSuccess?.invoke()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("上传进度失败\n${e.localizedMessage}", e, toast)
        }
    }

    suspend fun uploadBookProgress(
        bookProgress: BookProgress,
        book: Book? = null,
        onSuccess: (() -> Unit)? = null
    ) {
        try {
            val authorization = authorization ?: return
            if (!AppConfig.syncBookProgress) return
            if (!NetworkUtils.isAvailable()) return
            val json = GSON.toJson(bookProgress)
            val url = getProgressUrl(bookProgress.name, bookProgress.author)
            WebDav(url, authorization).upload(json.toByteArray(), "application/json")
            // T0-11：用带 Book 的重载时推进本地水位（否则 downloadAllBookProgress 每次冷启动全量重拉）
            book?.let {
                it.syncTime = System.currentTimeMillis()
                appDb.bookDao.update(it)
            }
            onSuccess?.invoke()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("上传进度失败\n${e.localizedMessage}", e)
        }
    }

    private fun getProgressUrl(name: String, author: String): String {
        return bookProgressUrl + getProgressFileName(name, author)
    }

    private fun getProgressFileName(name: String, author: String): String {
        return UrlUtil.replaceReservedChar("${name}_${author}".normalizeFileName()) + ".json"
    }

    /**
     * 获取书籍进度
     */
    suspend fun getBookProgress(book: Book): BookProgress? {
        return (getBookProgressResult(book) as? ProgressSyncPolicy.Fetch.Ok)?.progress
    }

    /**
     * T0-09：三态拉取 —— 区分「云端确实没有」(NotFound)、「网络/认证/解析失败」(Failed) 与成功。
     * 调用方据此决定是否允许上传，避免弱网时本地进度反向覆盖云端。
     */
    suspend fun getBookProgressResult(book: Book): ProgressSyncPolicy.Fetch {
        val authorization = authorization
            ?: return ProgressSyncPolicy.Fetch.Failed(IllegalStateException("未配置 WebDAV"))
        val url = getProgressUrl(book.name, book.author)
        return try {
            val byteArray = WebDav(url, authorization).download()
            val json = String(byteArray)
            val progress = if (json.isJson()) {
                GSON.fromJsonObject<BookProgress>(json).getOrNull()
            } else {
                null
            }
            if (progress != null) {
                ProgressSyncPolicy.Fetch.Ok(progress)
            } else {
                ProgressSyncPolicy.Fetch.Failed(IllegalStateException("进度 JSON 解析失败"))
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            AppLog.put("获取书籍进度失败\n${e.localizedMessage}", e)
            ProgressSyncPolicy.classify(null, e)
        }
    }

    suspend fun downloadAllBookProgress() {
        val authorization = authorization ?: return
        if (!NetworkUtils.isAvailable()) return
        val bookProgressFiles = WebDav(bookProgressUrl, authorization).listFiles()
        val map = hashMapOf<String, WebDavFile>()
        bookProgressFiles.forEach {
            map[it.displayName] = it
        }
        withContext(IO) { appDb.bookDao.all }.forEach { book ->
            val progressFileName = getProgressFileName(book.name, book.author)
            // T0-10：列表返回的是**解码名**，而上传键是编码名 ⇒ 双形态查找（空格/#/% 等书名不再恒不命中）
            val webDavFile = map[progressFileName]
                ?: map[ProgressSyncPolicy.decodeKey(progressFileName)]
            webDavFile ?: return@forEach
            if (!ProgressSyncPolicy.shouldPull(webDavFile.lastModify, book.syncTime)) {
                //本地同步时间不小于上传时间不用同步
                return@forEach
            }
            getBookProgress(book)?.let { bookProgress ->
                if (bookProgress.durChapterIndex > book.durChapterIndex
                    || (bookProgress.durChapterIndex == book.durChapterIndex
                            && bookProgress.durChapterPos > book.durChapterPos)
                ) {
                    book.durChapterIndex = bookProgress.durChapterIndex
                    book.durChapterPos = bookProgress.durChapterPos
                    book.durChapterTitle = bookProgress.durChapterTitle
                    book.durChapterTime = bookProgress.durChapterTime
                    book.syncTime = System.currentTimeMillis()
                    withContext(IO) { appDb.bookDao.update(book) }
                }
            }
        }
    }

}
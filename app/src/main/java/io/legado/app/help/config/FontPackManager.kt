package io.legado.app.help.config

import androidx.annotation.Keep
import io.legado.app.constant.AppLog
import io.legado.app.utils.GSON
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * 字体包导入/卸载（Android 侧）。
 *
 * 设计要点（对应 design.md AD-01/03/05）：
 * - 字体平铺到既有 `externalFiles/font/`，与阅读配置、备份恢复共用命名空间；
 * - `fontpacks.json` 只记录「哪个包导入了哪些文件」，用于来源展示与整包卸载；
 * - 导入事务：解压到 `font/temp/import-*` → 校验/探测 → 复制到 `font/.staging-*` →
 *   逐个落地（不覆盖已有文件）→ 最后原子写索引（提交点）；任一步失败删除本次落地文件。
 *
 * 简化说明：
 * - 目标目录是用户字体目录，无法整目录原子替换；落地阶段若进程被杀会残留部分字体文件
 *   （无索引记录，下次导入会被识别为「已存在」）。已知上限：极端情况下会出现未登记字体。
 * - 升级路径：如需强一致，可改为「每次导入使用独立子目录 + 运行时合并扫描」。
 */
object FontPackManager {

    const val MANIFEST_NAME = "fontpack.json"
    private const val INDEX_NAME = "fontpacks.json"
    private const val STAGING_PREFIX = ".staging-"
    private const val TEMP_DIR_NAME = "temp"
    private const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
    private const val MAX_ENTRIES = 512

    private val importMutex = Mutex()

    @Keep
    data class PackRecord(
        val id: String = "",
        val name: String = "",
        val version: String = "",
        val files: List<String> = emptyList(),
        val importedAt: Long = 0L
    )

    @Keep
    data class PackIndex(val packs: List<PackRecord> = emptyList())

    data class ImportResult(
        val packId: String,
        val packName: String,
        val added: List<String>,
        val skipped: List<String>,
        val rejected: List<Pair<String, String>>,
        val unusable: List<Pair<String, String>>
    )

    val fontDir: File
        get() = appCtx.externalFiles.getFile(ReadBookConfig.FONT_DIR)

    private val indexFile: File
        get() = appCtx.externalFiles.getFile(INDEX_NAME)

    fun listPacks(): List<PackRecord> = runCatching {
        indexFile.recoverAtomicWrite()
        if (!indexFile.exists()) return emptyList()
        GSON.fromJsonObject<PackIndex>(indexFile.readText()).getOrThrow().packs
    }.onFailure {
        AppLog.putWarn("读取字体包索引失败：${it.localizedMessage}")
    }.getOrDefault(emptyList())

    suspend fun importZip(
        zipFile: File,
        probe: (File) -> FontUsabilityProbe.Result = FontUsabilityProbe::probe,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): ImportResult = withContext(Dispatchers.IO) {
        importMutex.withLock {
            require(zipFile.isFile && zipFile.length() > 0L) { "字体包文件无效" }
            val tempRoot = File(fontDir, TEMP_DIR_NAME).apply { mkdirs() }
            val workDir = File(tempRoot, "import-${UUID.randomUUID()}")
            val stagingDir = File(fontDir, "$STAGING_PREFIX${UUID.randomUUID()}")
            try {
                workDir.mkdirs()
                ZipUtils.unZipToPath(
                    zipFile,
                    workDir,
                    limits = ZipUtils.UnzipLimits(
                        maxEntryBytes = FontFormatPolicy.MAX_FILE_BYTES,
                        maxTotalBytes = MAX_TOTAL_BYTES,
                        maxEntries = MAX_ENTRIES
                    )
                )
                val manifestFile = File(workDir, MANIFEST_NAME)
                require(manifestFile.isFile) { "字体包缺少 $MANIFEST_NAME" }
                val manifest = FontPackManifestParser.parse(manifestFile.readText())

                val unusable = ArrayList<Pair<String, String>>()
                val incoming = ArrayList<FontPackPlan.Incoming>()
                var totalBytes = 0L
                manifest.fonts.forEach { font ->
                    val src = File(workDir, font.file)
                    if (!src.isFile) {
                        unusable += font.file to "包内文件缺失"
                        return@forEach
                    }
                    val probeResult = probe(src)
                    if (!probeResult.usable) {
                        unusable += font.file to probeResult.reason
                        return@forEach
                    }
                    val sha = sha256(src)
                    incoming += FontPackPlan.Incoming(src.name, src.length(), sha)
                    totalBytes += src.length()
                }
                if (incoming.isEmpty()) {
                    // 全部字体不可用：返回结果让 UI 展示原因，而不是抛异常掩盖细节
                    return@withLock ImportResult(
                        packId = manifest.id,
                        packName = manifest.name,
                        added = emptyList(),
                        skipped = emptyList(),
                        rejected = emptyList(),
                        unusable = unusable
                    )
                }
                // 空间预检：staging + 落地约需 2 倍
                require(fontDir.usableSpace > totalBytes * 2) { "存储空间不足（需要约 ${totalBytes * 2 / (1024 * 1024)}MB）" }

                val existingFiles = fontDir.listFiles()
                    ?.filter { it.isFile && FontFormatPolicy.isReaderFont(it.name) }
                    .orEmpty()
                val incomingLowerNames = incoming.mapTo(hashSetOf()) { it.fileName.lowercase() }
                val existing = existingFiles.map { file ->
                    FontPackPlan.Existing(
                        file.name,
                        if (file.name.lowercase() in incomingLowerNames) sha256(file) else null
                    )
                }
                val plan = FontPackPlan.build(incoming, existing)

                stagingDir.mkdirs()
                plan.addable.forEachIndexed { index, item ->
                    val src = File(workDir, "fonts/${item.incoming.fileName}")
                    require(src.isFile) { "字体文件缺失：${item.incoming.fileName}" }
                    src.copyTo(File(stagingDir, item.targetName), overwrite = true)
                    onProgress(index + 1, plan.addable.size)
                }

                val landed = ArrayList<String>()
                try {
                    plan.addable.forEach { item ->
                        val to = File(fontDir, item.targetName)
                        require(!to.exists()) { "目标已存在：${item.targetName}" }
                        File(stagingDir, item.targetName).copyTo(to, overwrite = false)
                        landed += item.targetName
                    }
                } catch (error: Throwable) {
                    landed.forEach { runCatching { File(fontDir, it).delete() } }
                    throw error
                }

                val record = PackRecord(
                    id = manifest.id,
                    name = manifest.name,
                    version = manifest.version,
                    files = landed,
                    importedAt = System.currentTimeMillis()
                )
                writeIndex(listPacks().filterNot { it.id == record.id } + record)

                ImportResult(
                    packId = manifest.id,
                    packName = manifest.name,
                    added = plan.addable.map { it.targetName },
                    skipped = plan.skipped.map { it.targetName },
                    rejected = plan.rejected.map { it.targetName to it.reason },
                    unusable = unusable
                )
            } finally {
                deleteBestEffort(workDir)
                deleteBestEffort(stagingDir)
            }
        }
    }

    /**
     * 卸载字体包：删除该包导入的文件；若正被阅读配置引用，先回退默认字体。
     *
     * @return true 表示找到并处理；false 表示包不存在
     */
    suspend fun uninstall(packId: String): Boolean = withContext(Dispatchers.IO) {
        importMutex.withLock {
            val packs = listPacks()
            val record = packs.firstOrNull { it.id == packId } ?: return@withLock false
            val names = record.files.toSet()
            runCatching { ReadBookConfig.clearFontReferences(names) }
                .onFailure { AppLog.putWarn("卸载字体包时回退字体引用失败：${it.localizedMessage}") }
            record.files.forEach { name ->
                runCatching { File(fontDir, name).delete() }
            }
            writeIndex(packs.filterNot { it.id == packId })
            true
        }
    }

    /** 清理超过 1 天的导入临时目录与 staging 残留（启动或下次导入前调用）。 */
    fun cleanupStaleTemp(now: Long = System.currentTimeMillis()) {
        runCatching {
            val oneDay = 24L * 60 * 60 * 1000
            fontDir.listFiles()
                ?.filter {
                    it.isDirectory && (
                        it.name.startsWith(STAGING_PREFIX) ||
                            (it.name == TEMP_DIR_NAME)
                        )
                }
                ?.forEach { dir ->
                    if (dir.name == TEMP_DIR_NAME) {
                        dir.listFiles()?.forEach { child ->
                            if (now - child.lastModified() > oneDay) deleteBestEffort(child)
                        }
                    } else if (now - dir.lastModified() > oneDay) {
                        deleteBestEffort(dir)
                    }
                }
        }.onFailure {
            AppLog.putWarn("清理字体临时目录失败：${it.localizedMessage}")
        }
    }

    private fun writeIndex(packs: List<PackRecord>) {
        indexFile.writeTextAtomically(GSON.toJson(PackIndex(packs)))
    }

    private fun deleteBestEffort(file: File) {
        runCatching { if (file.exists()) file.deleteRecursively() }
    }

    internal fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

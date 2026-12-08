package io.legado.app.help.http

import io.legado.app.help.MemoryPressure
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.EncodingDetect
import io.legado.app.utils.Utf8BomUtils
import splitties.init.appCtx
import java.io.File
import java.nio.charset.Charset
import java.util.UUID

/**
 * 大响应落盘仓库（OOM 审计 v6.6 G4）。
 *
 * - 仅存“超过阈值”的文本响应；内存快路径不落盘；
 * - 临时文件按 LRU/总容量清理，避免无限占盘；
 * - 读取时复现 `ResponseBody.text()` 的 BOM/charset/编码探测口径。
 */
object HttpTempFileStore {

    private const val KB = 1024L
    private const val MB = 1024L * 1024L

    /** 测试注入：默认 `cacheDir/http-temp`。 */
    internal var rootProvider: (() -> File)? = null

    fun root(): File {
        val dir = rootProvider?.invoke() ?: File(appCtx.cacheDir, "http-temp")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** 小响应阈值：宽裕时 1MB，紧张时更早落盘（不改变返回内容）。 */
    fun thresholdBytes(): Long {
        val available = MemoryPressure.availableMemory()
        return minOf(1L * MB, maxOf(128L * KB, available / 32))
    }

    /** 临时文件总容量：可用堆的 15%，夹在 16–64MB。 */
    fun capBytes(): Long {
        val available = MemoryPressure.availableMemory()
        return (available * 0.15).toLong().coerceIn(16L * MB, 64L * MB)
    }

    fun newFile(): File {
        val dir = root()
        return File(dir, "${UUID.randomUUID()}.tmp")
    }

    fun touch(file: File?) {
        file?.setLastModified(System.currentTimeMillis())
    }

    fun delete(file: File?) {
        runCatching { file?.delete() }
    }

    fun currentBytes(): Long {
        val dir = rootProvider?.invoke() ?: File(appCtx.cacheDir, "http-temp")
        if (!dir.exists()) return 0L
        return dir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    /** 超过容量按“最旧优先”删除；保留 [keep]（当前正在使用）。 */
    fun trim(maxBytes: Long = capBytes(), keep: File? = null) {
        val dir = rootProvider?.invoke() ?: File(appCtx.cacheDir, "http-temp")
        if (!dir.exists()) return
        val files = dir.listFiles()?.filter { it.isFile && it != keep }?.sortedBy { it.lastModified() }
            ?: return
        var total = files.sumOf { it.length() } + (keep?.length() ?: 0L)
        files.forEach { file ->
            if (total <= maxBytes) return@forEach
            total -= file.length()
            runCatching { file.delete() }
        }
    }

    fun clear() {
        val dir = rootProvider?.invoke() ?: File(appCtx.cacheDir, "http-temp")
        dir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    /** 与 `ResponseBody.text()` 同口径解码（BOM → 指定 charset → Content-Type → 编码探测）。 */
    fun decodeBytes(bytes: ByteArray, charsetName: String? = null): String {
        val clean = Utf8BomUtils.removeUTF8BOM(bytes)
        charsetName?.takeIf { it.isNotBlank() }?.let {
            return String(clean, Charset.forName(it))
        }
        return String(clean, Charset.forName(EncodingDetect.getHtmlEncode(clean)))
    }

    fun readText(file: File, charsetName: String? = null): String? {
        if (!file.isFile) return null
        return runCatching { decodeBytes(file.readBytes(), charsetName) }.getOrNull()
    }

    /** 开关 + 阈值判定（Content-Length 已知时用；未知长度由读取端流式判定）。 */
    fun shouldSpill(contentLength: Long): Boolean {
        if (!AppConfig.httpSpillEnabled) return false
        return contentLength > thresholdBytes()
    }
}

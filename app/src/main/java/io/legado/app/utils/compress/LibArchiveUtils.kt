package io.legado.app.utils.compress

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.OsConstants.S_ISDIR
import io.legado.app.lib.icu4j.CharsetDetector
import io.legado.app.utils.isSameOrSubFileOf
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import okio.Buffer
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets


object LibArchiveUtils {

    /**
     * 单条目直接读入内存的上限（书源 JS `getRar/get7zByteArrayContent` 取文本用）。
     * 防止压缩炸弹把整包条目读进内存导致 OOM。
     */
    private const val MAX_IN_MEMORY_ENTRY_BYTES = 64L * 1024 * 1024

    @Throws(ArchiveException::class)
    fun openArchive(
        inputStream: InputStream,
    ): Long {
        val archive: Long = Archive.readNew()
        var successful = false
        try {
            Archive.setCharset(archive, StandardCharsets.UTF_8.name().toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            Archive.readSetCallbackData(archive, null)
            val buffer = ByteBuffer.allocate(DEFAULT_BUFFER_SIZE)
            Archive.readSetReadCallback<Any?>(archive) { _, _ ->
                buffer.clear()
                val bytesRead = try {
                    inputStream.read(buffer.array())
                } catch (e: IOException) {
                    throw ArchiveException(Archive.ERRNO_FATAL, "InputStream.read", e)
                }
                if (bytesRead != -1) {
                    buffer.limit(bytesRead)
                    buffer
                } else {
                    null
                }
            }
            Archive.readSetSkipCallback<Any?>(archive) { _, _, request ->
                try {
                    inputStream.skip(request)
                } catch (e: IOException) {
                    throw ArchiveException(Archive.ERRNO_FATAL, "InputStream.skip", e)
                }
            }
            Archive.readOpen1(archive)
            successful = true
            return archive
        } finally {
            if (!successful) {
                Archive.free(archive)
            }
        }

    }


    @Throws(ArchiveException::class)
    private fun openArchive(
        channel: SeekableByteChannel,
    ): Long {
        val archive: Long = Archive.readNew()
        var successful = false
        try {
            Archive.setCharset(archive, StandardCharsets.UTF_8.name().toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            Archive.readSetCallbackData(archive, null)
            val buffer = ByteBuffer.allocateDirect(DEFAULT_BUFFER_SIZE)
            Archive.readSetReadCallback<Any?>(archive) { _, _ ->
                buffer.clear()
                val bytesRead = try {
                    channel.read(buffer)
                } catch (e: IOException) {
                    throw ArchiveException(Archive.ERRNO_FATAL, "SeekableByteChannel.read", e)
                }
                if (bytesRead != -1) {
                    buffer.flip()
                    buffer
                } else {
                    null
                }
            }
            Archive.readSetSkipCallback<Any?>(archive) { _, _, request ->
                try {
                    channel.position(channel.position() + request)
                } catch (e: IOException) {
                    throw ArchiveException(Archive.ERRNO_FATAL, "SeekableByteChannel.position", e)
                }
                request
            }
            Archive.readSetSeekCallback<Any?>(archive) { _, _, offset, whence ->
                val newPosition: Long
                try {
                    newPosition = when (whence) {
                        OsConstants.SEEK_SET -> offset
                        OsConstants.SEEK_CUR -> channel.position() + offset
                        OsConstants.SEEK_END -> channel.size() + offset
                        else -> throw ArchiveException(
                            Archive.ERRNO_FATAL,
                            "Unknown whence $whence"
                        )
                    }
                    channel.position(newPosition)
                } catch (e: IOException) {
                    throw ArchiveException(Archive.ERRNO_FATAL, "SeekableByteChannel.position", e)
                }
                newPosition
            }
            Archive.readOpen1(archive)
            successful = true
            return archive


        } finally {
            if (!successful) {
                Archive.free(archive)
            }
        }

    }


    @Throws(ArchiveException::class)
    private fun openArchive(
        pfd: ParcelFileDescriptor,
        useCb: Boolean = true
    ): Long {
        val archive: Long = Archive.readNew()
        var successful = false
        try {
            Archive.setCharset(archive, StandardCharsets.UTF_8.name().toByteArray())
            Archive.readSupportFilterAll(archive)
            Archive.readSupportFormatAll(archive)
            if (useCb) {
                Archive.readSetCallbackData(archive, pfd.fileDescriptor)
                val buffer = ByteBuffer.allocateDirect(DEFAULT_BUFFER_SIZE)
                Archive.readSetReadCallback<Any>(
                    archive
                ) { _: Long, fd: Any? ->
                    buffer.clear()
                    try {
                        Os.read(fd as FileDescriptor?, buffer)
                    } catch (e: ErrnoException) {
                        throw ArchiveException(Archive.ERRNO_FATAL, "Os.read", e)
                    } catch (e: InterruptedIOException) {
                        throw ArchiveException(Archive.ERRNO_FATAL, "Os.read", e)
                    }
                    buffer.flip()
                    buffer
                }
                Archive.readSetSkipCallback<Any>(
                    archive
                ) { _: Long, fd: Any?, request: Long ->
                    try {
                        Os.lseek(
                            fd as FileDescriptor?, request, OsConstants.SEEK_CUR
                        )
                    } catch (e: ErrnoException) {
                        throw ArchiveException(Archive.ERRNO_FATAL, "Os.lseek", e)
                    }
                    request
                }
                Archive.readSetSeekCallback<Any>(
                    archive
                ) { _: Long, fd: Any?, offset: Long, whence: Int ->
                    try {
                        return@readSetSeekCallback Os.lseek(
                            fd as FileDescriptor?, offset, whence
                        )
                    } catch (e: ErrnoException) {
                        throw ArchiveException(Archive.ERRNO_FATAL, "Os.lseek", e)
                    }
                }
                Archive.readOpen1(archive)

            } else {
                Archive.readOpenFd(archive, pfd.fd, DEFAULT_BUFFER_SIZE.toLong())
            }

            successful = true
            return archive


        } finally {
            if (!successful) {
                Archive.free(archive)
            }
        }


    }

    /**
     * 解压文件
     *
     * @param limits 与 [ZipUtils.UnzipLimits] 同口径（条目数/单条目体积/总体积），
     *   rar/7z/tar 打开走同一出口，防止巨型包打满存储。
     */
    @Throws(NullPointerException::class, SecurityException::class)
    fun unArchive(
        pfd: ParcelFileDescriptor,
        destDir: File,
        filter: ((String) -> Boolean)? = null,
        limits: ZipUtils.UnzipLimits = ZipUtils.DEFAULT_UNZIP_LIMITS
    ): List<File> {
        return unArchive(openArchive(pfd), destDir, filter, limits)
    }

    /**
     * 解压
     */
    @Throws(NullPointerException::class, SecurityException::class)
    private fun unArchive(
        archive: Long,
        destDir: File?,
        filter: ((String) -> Boolean)? = null,
        limits: ZipUtils.UnzipLimits = ZipUtils.DEFAULT_UNZIP_LIMITS
    ): List<File> {
        destDir ?: throw NullPointerException("解压路径不能为空")
        val files = arrayListOf<File>()
        var entryCount = 0
        var totalBytes = 0L


        try {
            var entry: Long

            while (Archive.readNextHeader(archive).also { entry = it } != 0L) {
                entryCount++
                if (entryCount > limits.maxEntries) {
                    throw SecurityException("压缩包条目数超过上限（${limits.maxEntries}）")
                }
                val entryName =
                    getEntryString(ArchiveEntry.pathnameUtf8(entry), ArchiveEntry.pathname(entry))
                        ?: continue
                val entryFile = File(destDir, entryName)
                // 与 ZipUtils 同源：startsWith(destDir) 会放行前缀相同的兄弟目录，必须用带分隔符的包含判定
                if (!entryFile.isSameOrSubFileOf(destDir)) {
                    throw SecurityException("压缩文件只能解压到指定路径")
                }
                val entryStat = ArchiveEntry.stat(entry)

                //判断是否是文件夹
                if (entryStat.isDir()) {
                    if (!entryFile.exists()) {
                        entryFile.mkdirs()
                    }
                    continue
                }



                if (entryFile.parentFile?.exists() != true) {
                    entryFile.parentFile?.mkdirs()
                }
                if (filter != null && !filter.invoke(entryName)) continue
                if (!entryFile.exists()) {
                    entryFile.createNewFile()
                    entryFile.setReadable(true)
                    entryFile.setExecutable(true)
                }

                // 必须截断写：目标文件可能已存在（同名条目/复用临时目录），
                // 追加写会保留旧文件尾部 ⇒ 新内容较短时残留旧字节（数据损坏）。
                // 逐块读取并计数（libarchive 的 readDataIntoFd 无法中途限流）。
                FileOutputStream(entryFile).use { out ->
                    val written = copyEntryWithLimit(
                        archive,
                        out,
                        singleLimit = limits.maxEntryBytes,
                        remainingTotal = limits.maxTotalBytes - totalBytes
                    )
                    totalBytes += written
                    files.add(entryFile)
                }


            }
        } finally {
            Archive.free(archive)
        }

        return files

    }

    fun getFilesName(pfd: ParcelFileDescriptor, filter: ((String) -> Boolean)?): List<String> {
        return getFilesName(openArchive(pfd), filter)
    }

    fun getByteArrayContent(inputStream: InputStream, path: String): ByteArray? {
        val archive = openArchive(inputStream)
        try {
            var entry: Long
            while (Archive.readNextHeader(archive).also { entry = it } != 0L) {
                val entryName =
                    getEntryString(ArchiveEntry.pathnameUtf8(entry), ArchiveEntry.pathname(entry))
                        ?: continue

                val entryStat = ArchiveEntry.stat(entry)

                //判断是否是文件夹
                if (entryStat.isDir()) {
                    continue
                }

                if (entryName == path) {
                    val byteBuffer = ByteBuffer.allocateDirect(DEFAULT_BUFFER_SIZE)
                    val buffer = Buffer()
                    var total = 0L
                    while (true) {
                        Archive.readData(archive, byteBuffer)
                        byteBuffer.flip()
                        if (!byteBuffer.hasRemaining()) {
                            return buffer.readByteArray()
                        }
                        total += byteBuffer.remaining()
                        if (total > MAX_IN_MEMORY_ENTRY_BYTES) {
                            throw SecurityException(
                                "压缩包内单文件体积超过内存上限（$MAX_IN_MEMORY_ENTRY_BYTES 字节）"
                            )
                        }
                        buffer.write(byteBuffer)
                        byteBuffer.clear()
                    }
                }


            }
        } finally {
            Archive.free(archive)
        }
        return null
    }

    @Throws(SecurityException::class)
    private fun getFilesName(
        archive: Long,
        filter: ((String) -> Boolean)? = null
    ): List<String> {
        val fileNames = mutableListOf<String>()
        try {


            var entry: Long

            while (Archive.readNextHeader(archive).also { entry = it } != 0L) {
                val fileName =
                    getEntryString(ArchiveEntry.pathnameUtf8(entry), ArchiveEntry.pathname(entry))
                        ?: continue


                val entryStat = ArchiveEntry.stat(entry)

                if (entryStat.isDir()) {
                    continue
                }

                if (acceptsEntry(fileName, filter))
                    fileNames.add(fileName)


            }
        } finally {
            Archive.free(archive)
        }

        return fileNames
    }

    /**
     * 条目过滤判定：`filter == null` 表示「不过滤，接受全部条目」。
     *
     * 修复：原实现为 `if (filter != null && filter.invoke(fileName))`，null 时一条都不加入，
     * 与公开 API 默认参数 `filter = null` 的语义相反 ⇒ 调用方不传 filter 时永远拿到空列表。
     */
    internal fun acceptsEntry(fileName: String, filter: ((String) -> Boolean)?): Boolean =
        filter == null || filter.invoke(fileName)

    private fun ArchiveEntry.StructStat.isDir() = S_ISDIR(this.stMode)

    private fun getEntryString(utf8: String?, bytes: ByteArray?): String? {
        return utf8 ?: newStringFromBytes(bytes)
    }

    private fun newStringFromBytes(bytes: ByteArray?): String? {
        bytes ?: return null
        val cd = CharsetDetector()
        cd.setText(bytes)
        val c = cd.detectAll().first().name
        return String(bytes, Charset.forName(c))

    }

    /**
     * 逐块读出当前条目并写入 [out]，同时执行与 [ZipUtils] 同口径的体积限制。
     *
     * 为什么不继续用 `Archive.readDataIntoFd`：它把整段条目一次性写入 fd，无法中途中止 ⇒
     * 巨型 rar/7z 条目可打满存储（ZipUtils 已有 UnzipLimits，本出口此前裸奔）。
     *
     * @return 实际写入字节数（调用方累加为总体积）
     */
    @Throws(SecurityException::class)
    private fun copyEntryWithLimit(
        archive: Long,
        out: OutputStream,
        singleLimit: Long,
        remainingTotal: Long
    ): Long {
        if (remainingTotal <= 0L) throw SecurityException("压缩包解压总量超过上限")
        var written = 0L
        val byteBuffer = ByteBuffer.allocateDirect(DEFAULT_BUFFER_SIZE)
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            Archive.readData(archive, byteBuffer)
            byteBuffer.flip()
            val size = byteBuffer.remaining()
            if (size <= 0) break
            written += size
            checkArchiveWriteLimit(written, singleLimit, remainingTotal)
            byteBuffer.get(chunk, 0, size)
            out.write(chunk, 0, size)
            byteBuffer.clear()
        }
        return written
    }

    /** 体积限制判据（纯函数，供单测锁定边界语义）。 */
    internal fun checkArchiveWriteLimit(written: Long, singleLimit: Long, remainingTotal: Long) {
        if (written > singleLimit) {
            throw SecurityException("压缩包单条目体积超过上限（$singleLimit 字节）")
        }
        if (written > remainingTotal) {
            throw SecurityException("压缩包解压总量超过上限")
        }
    }

}

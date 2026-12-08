package io.legado.app.help.config

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

internal class AtomicTextFileStore(
    private val target: File,
    private val exchange: FileExchange = NioFileExchange
) {

    private val staging = File(target.parentFile, ".${target.name}.staging")
    private val backup = File(target.parentFile, ".${target.name}.backup")
    private val pathLock = pathLocks.computeIfAbsent(target.canonicalPath) { Any() }

    fun writeVerified(text: String, verify: (String) -> Boolean) {
        synchronized(pathLock) {
            recoverInterruptedCommitUnlocked()
            target.parentFile?.let { parent ->
                check(parent.exists() || parent.mkdirs()) { "failed to create ${parent.absolutePath}" }
            }
            deleteRequired(staging)
            var backupCreated = false
            try {
                writeSynced(staging, text)
                check(verify(staging.readText())) { "failed to verify ${staging.absolutePath}" }
                if (target.exists()) {
                    deleteRequired(backup)
                    exchange.move(target, backup)
                    backupCreated = true
                }
                try {
                    exchange.move(staging, target)
                } catch (installError: Exception) {
                    if (backupCreated) {
                        try {
                            exchange.move(backup, target)
                            backupCreated = false
                        } catch (restoreError: Exception) {
                            installError.addSuppressed(restoreError)
                            throw AtomicFileRestoreException(backup, installError)
                        }
                    }
                    throw installError
                }
                if (backupCreated) {
                    deleteBestEffort(backup)
                }
            } finally {
                deleteBestEffort(staging)
            }
        }
    }

    fun recoverInterruptedCommit() {
        synchronized(pathLock) {
            recoverInterruptedCommitUnlocked()
        }
    }

    /**
     * Removes every file that can participate in this store's atomic state.
     *
     * The backup is deleted before the target so a partial failure cannot leave a backup that a
     * later recovery would resurrect after the user explicitly deleted the configuration.
     *
     * @return the best available size of the previously committed value, for external accounting.
     */
    fun delete(): Long {
        return synchronized(pathLock) {
            val committedSize = when {
                target.isFile -> target.length()
                backup.isFile -> backup.length()
                else -> 0L
            }
            deleteRequired(backup)
            deleteRequired(staging)
            deleteRequired(target)
            committedSize
        }
    }

    private fun recoverInterruptedCommitUnlocked() {
        if (target.exists()) {
            deleteBestEffort(backup)
        } else if (backup.exists()) {
            exchange.move(backup, target)
        }
        deleteBestEffort(staging)
    }

    private fun writeSynced(file: File, text: String) {
        FileOutputStream(file).use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.flush()
            output.fd.sync()
        }
    }

    private fun deleteRequired(file: File) {
        if (file.exists()) {
            exchange.delete(file)
        }
    }

    private fun deleteBestEffort(file: File) {
        runCatching {
            if (file.exists()) exchange.delete(file)
        }
    }

    private companion object {
        val pathLocks = ConcurrentHashMap<String, Any>()
    }
}

internal interface FileExchange {
    fun move(source: File, target: File)
    fun delete(file: File)
}

internal object NioFileExchange : FileExchange {
    override fun move(source: File, target: File) {
        if (target.exists()) {
            throw IOException("target already exists: ${target.absolutePath}")
        }
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath())
        } catch (_: UnsupportedOperationException) {
            Files.move(source.toPath(), target.toPath())
        } catch (_: java.nio.file.AccessDeniedException) {
            // Windows 实测：目录 rename 可能被系统拒绝（ACL/占用），但同卷复制+删除可行。
            // 语义仍是「source 就位到 target 后 source 消失」，只是失去原子性；Android 不会走到这里。
            if (source.isDirectory) {
                source.copyRecursively(target, overwrite = true)
                if (!source.deleteRecursively()) throw IOException("failed to remove ${source.absolutePath}")
            } else {
                source.copyTo(target, overwrite = true)
                if (!source.delete()) throw IOException("failed to remove ${source.absolutePath}")
            }
        }
    }

    override fun delete(file: File) {
        if (file.exists()) {
            Files.delete(file.toPath())
        }
    }
}

internal class AtomicFileRestoreException(
    val backupFile: File,
    cause: Throwable
) : IOException("failed to restore atomic file; backup kept at ${backupFile.absolutePath}", cause)

/**
 * 原子写文本文件（配置索引 / 样式包清单等「启动或列表时整体读取」的小文件）。
 *
 * 为什么不能在配置层直接用 `File.writeText`：这些文件是列表/索引的唯一来源，
 * 半截写会让读取侧静默得到空表或跳过该项（用户视角 = 配置/样式整体消失），
 * 且随后的任意一次保存会把残缺状态固化。本扩展统一走 [AtomicTextFileStore]。
 *
 * 不适用于：临时目录内的打包中间文件、可重建的远端缓存（无持久价值）。
 */
internal fun File.writeTextAtomically(text: String) {
    AtomicTextFileStore(this).writeVerified(text) { it == text }
}

/**
 * 读取前的崩溃恢复：若上次原子写停在「target 已挪到 backup、staging 未安装」之间，
 * 先把 backup 恢复成 target，避免读取侧把「文件不存在」当成空配置。
 */
internal fun File.recoverAtomicWrite() {
    AtomicTextFileStore(this).recoverInterruptedCommit()
}

/** 崩溃恢复后读取文本；文件不存在返回 null（读取异常仍抛出，调用方语义不变）。 */
internal fun File.readTextAfterAtomicRecovery(): String? {
    recoverAtomicWrite()
    return if (isFile) readText() else null
}
package io.legado.app.help.download

import java.io.File

/**
 * 下载产物路径占位表（进程内互斥，纯 JVM 可测）。
 *
 * 缺陷背景：原 `uniqueFile` 只做 `exists()` 判重且不占位 ⇒ 两个不同 URL 的任务若解析出同名文件，
 * 在第一个任务产出最终文件前会拿到**同一路径**，共用同一份 `.part/.seg`；先完成者 rename 成功后，
 * 后者的 RandomAccessFile 仍指向旧 inode 继续写 ⇒ 已完成的成品被写坏。
 *
 * 互斥口径：**登记表是唯一占位真源**（路径 → taskId）。不创建 0 字节占位文件，
 * 避免与「断点续传/完成判定/清理」既有语义互相干扰。
 */
internal class DownloadPathReservoir {

    private val lock = Any()
    private val owners = HashMap<String, Long>()

    /**
     * 为任务分配目标文件路径。
     *
     * @param preferred DB 中已持久化的路径（恢复/重试优先复用，避免重扫产生 "(n)" 孤儿）
     */
    fun reserve(taskId: Long, dir: File, fileName: String, preferred: String? = null): File =
        synchronized(lock) {
            // 同一任务重试/续传：复用已占位路径（原实现文件不存在时同样返回同名）
            owners.entries.firstOrNull { it.value == taskId }?.let { return File(it.key) }
            if (!preferred.isNullOrBlank()) {
                val preferredFile = File(preferred)
                val owner = owners[preferredFile.absolutePath]
                if (owner == null || owner == taskId) {
                    owners[preferredFile.absolutePath] = taskId
                    return preferredFile
                }
            }
            return pick(taskId, dir, fileName)
        }

    /** 分配一个**新的**路径（忽略同任务复用），用于产物改名（如按 Content-Type 纠正扩展名）。 */
    fun reserveNew(taskId: Long, dir: File, fileName: String): File = synchronized(lock) {
        pick(taskId, dir, fileName)
    }

    /** 释放单个路径（仅当仍归该任务所有，避免误放他人占位）。 */
    fun release(path: String, taskId: Long) {
        synchronized(lock) {
            if (owners[path] == taskId) owners.remove(path)
        }
    }

    /** 释放任务的全部占位（任务被删除/产物清理完成后调用）。 */
    fun releaseTask(taskId: Long) {
        synchronized(lock) {
            owners.entries.removeAll { it.value == taskId }
        }
    }

    private fun pick(taskId: Long, dir: File, fileName: String): File {
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "").takeIf { it.isNotBlank() && it != fileName }
        var candidate = File(dir, fileName)
        var n = 1
        while (candidate.exists() || owners.containsKey(candidate.absolutePath)) {
            val renamed = if (ext == null) "($n)" else "($n).$ext"
            candidate = File(dir, "$base$renamed")
            n++
        }
        owners[candidate.absolutePath] = taskId
        return candidate
    }
}

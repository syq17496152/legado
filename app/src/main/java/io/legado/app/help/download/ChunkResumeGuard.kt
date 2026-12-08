package io.legado.app.help.download

/**
 * 断点续传可用性判定（纯函数，便于确定性单测）。
 *
 * 背景缺陷：恢复续传时只信任 `.part.seg` 日志，不校验 `.part` 物理文件。
 * 日志（小文件）可能先于数据块落盘，进程被杀/外部清理后会出现「`.seg` 完好、`.part` 丢失或截断」。
 * 此时 `RandomAccessFile(partFile, "rw")` 会新建空文件并按日志偏移续写，
 * 前缀区间成为零洞，但 `sum==total` 的日志自洽校验仍会通过 ⇒ 损坏文件被当成功品交付。
 *
 * 判定标准：`.part` 必须存在，且长度覆盖所有分段的续写起点（`start + downloaded`）。
 */
internal object ChunkResumeGuard {

    fun canResume(partExists: Boolean, partLength: Long, resumeEnd: Long): Boolean {
        if (!partExists) return false
        return partLength >= resumeEnd
    }
}

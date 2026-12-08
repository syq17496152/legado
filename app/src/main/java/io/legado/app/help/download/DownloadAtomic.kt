package io.legado.app.help.download

import java.io.File

/**
 * 下载产物落盘的原子化辅助（R-NS-51 / AD-08 精神）。
 *
 * 背景：视频缓存链路的分片下载已是「.tmp → rename」原子写，但**最终 mp4 重封装**曾直接写目标文件；
 * 进程在 mux 阶段被杀会留下半截 mp4，而索引/数据库已按「成功」落库，用户点开即花屏。
 *
 * 本对象只做两件事，便于单测覆盖：
 * 1. [isMp4]：以 `ftyp` box 校验产物不是错误页/半截文件；
 * 2. [promote]：校验通过才把 `.part` 提升为正式文件（rename 失败退化为复制），失败保留临时文件供排查。
 */
internal object DownloadAtomic {

    /** mp4 的 `ftyp` box 位于偏移 4..7；半截/错误页不满足。 */
    fun isMp4(file: File): Boolean {
        if (!file.isFile || file.length() < 12L) return false
        return runCatching {
            file.inputStream().use { input ->
                // 单次 read 不保证读满 12 字节（流式/管道源尤甚），读不满即判非法，
                // 否则合法 mp4 会被误判为「无 ftyp」而回退 ts
                val header = ByteArray(12)
                var read = 0
                while (read < header.size) {
                    val n = input.read(header, read, header.size - read)
                    if (n <= 0) return@use false
                    read += n
                }
                header[4] == 'f'.code.toByte() &&
                    header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() &&
                    header[7] == 'p'.code.toByte()
            }
        }.getOrDefault(false)
    }

    /**
     * 把 [part] 提升为 [target]。
     *
     * @return true 表示 target 已是完整文件；false 表示校验失败（target 不被创建/覆盖）
     */
    fun promote(part: File, target: File): Boolean {
        if (!isMp4(part)) return false
        val samePath = runCatching { part.canonicalPath == target.canonicalPath }
            .getOrDefault(false)
        if (samePath) return true
        // 统一走原子安装：同目录 .part + fsync + REPLACE_EXISTING/ATOMIC_MOVE。
        // 旧实现 rename 失败后退化为 copyTo(overwrite=true)，其内部「先删目标再拷贝」
        // 在磁盘写满/被杀时会留下**半截 mp4 冒充成品**（点开即花屏）。
        return runCatching {
            io.legado.app.help.storage.copyFileAtomically(part, target)
            part.delete()
            true
        }.getOrDefault(false)
    }
}

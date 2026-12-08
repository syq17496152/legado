package io.legado.app.help.book

import java.io.File
import java.io.IOException

/**
 * T1-11：章节图片缓存「存在即命中」的修正与原子写（纯 java.io ⇒ JVM 可单测）。
 *
 * 缺陷：原实现用 `File.exists()` 判断命中 —— 写到一半被中断会留下 0 字节/半截文件，
 * 之后永远命中坏图且不会重下；写入也是直写目标文件（覆盖即损坏旧图）。
 *
 * 口径：
 * 1. 「可用」= 存在且长度 > 0（0 字节视为未缓存，触发重下）；
 * 2. 写入 = `<name>.part` → 校验非空 → 旧图改名 `.old` → 原子改名 → 删 `.old`；
 *    异常回滚旧图并清理临时文件。
 */
internal object ImageFileAtomic {

    private const val PART_SUFFIX = ".part"
    private const val OLD_SUFFIX = ".old"

    /**
     * T1-12：写图与删图（`ImageCacheValidator.deleteInvalid`）必须互斥，
     * 否则缓存巡检会把正在写入的目标文件删掉（UI 上「图片闪一下消失」）。
     */
    val lock = Any()

    fun isUsable(file: File): Boolean {
        return file.exists() && file.isFile && file.length() > 0L
    }

    fun write(file: File, bytes: ByteArray) = synchronized(lock) {
        writeLocked(file, bytes)
    }

    private fun writeLocked(file: File, bytes: ByteArray) {
        val dir = file.parentFile ?: throw IOException("图片目录不可用：${file.path}")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("无法创建图片目录：${dir.absolutePath}")
        }
        val part = File(dir, file.name + PART_SUFFIX)
        val old = File(dir, file.name + OLD_SUFFIX)
        part.delete()
        old.delete()
        try {
            part.writeBytes(bytes)
            if (part.length() <= 0L) {
                throw IOException("图片写入为空：${file.name}")
            }
            val hadOld = file.exists()
            if (hadOld && !file.renameTo(old)) {
                throw IOException("无法备份旧图片：${file.name}")
            }
            if (!part.renameTo(file)) {
                if (hadOld) old.renameTo(file)
                throw IOException("图片改名失败：${file.name}")
            }
            if (hadOld) old.delete()
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }
}

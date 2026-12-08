package io.legado.app.help.book

import java.io.File

/**
 * T1-12：图片缓存有效性校验（只读文件头魔数）+ 与写图互斥的安全删除。
 *
 * 原实现 `BookHelp.hasImageContent` 对**每张图**执行 `BitmapFactory.decodeFile(inJustDecodeBounds)`，
 * 200 图章节 = 200 次磁盘 IO + 解码器初始化（批量缓存时明显卡顿）。
 * 现改为只读前 12 字节判定常见格式；**未知格式返回 null**，由调用方回落到原来的 decode 校验，
 * 保证 BMP/AVIF 等无标准头或小众格式不会因误判而反复重下。
 */
internal object ImageCacheValidator {

    private const val HEADER_BYTES = 12

    /**
     * @return true=已知图片格式；false=文件不可用/头部明确不是图片；null=未知格式（调用方自行兜底）
     */
    fun detectKnownImage(file: File): Boolean? {
        if (!ImageFileAtomic.isUsable(file)) return false
        return kotlin.runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(HEADER_BYTES)
                val read = input.read(header)
                if (read < 2) false else isKnownImageHeader(header, read)
            }
        }.getOrNull()
    }

    /** 常见格式魔数判定（PNG/JPEG/GIF/WEBP/BMP）。纯函数，便于单测。 */
    fun isKnownImageHeader(header: ByteArray, length: Int): Boolean? {
        if (length < 2) return false
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (length >= 8 &&
            header[0] == 0x89.toByte() && header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() && header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() && header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() && header[7] == 0x0A.toByte()
        ) {
            return true
        }
        // JPEG: FF D8 FF
        if (length >= 3 &&
            header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()
        ) {
            return true
        }
        // GIF: "GIF8"
        if (length >= 4 &&
            header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == '8'.code.toByte()
        ) {
            return true
        }
        // WEBP: "RIFF" .... "WEBP"
        if (length >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            return true
        }
        // BMP: "BM"
        if (header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) {
            return true
        }
        return null
    }

    /**
     * 删除损坏图片。与 `ImageFileAtomic.write` 共用同一把锁，避免删掉正在写入的目标文件；
     * 删除失败但文件确实不存在时视为已达成目标。
     */
    fun deleteInvalid(file: File): Boolean = synchronized(ImageFileAtomic.lock) {
        kotlin.runCatching { file.delete() }.getOrDefault(false) || !file.exists()
    }
}

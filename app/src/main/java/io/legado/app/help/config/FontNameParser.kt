package io.legado.app.help.config

import java.io.File
import java.io.RandomAccessFile

/**
 * 从字体文件解析家族名（OpenType `name` 表，nameID 16 优先、回退 1）。
 *
 * 为什么自解析：Android 没有从 `Typeface` 读取家族名的公开 API，字体列表此前只能显示文件名
 * （`LXGWNeoXiHeiPlus.ttf` 这类名字对用户不可读）。这里只读文件头 + 表目录 + `name` 表，
 * 不做完整字体解析；任何异常都返回 null，由调用方回退文件名，不影响功能。
 *
 * 支持容器：TrueType(`0x00010000`/`true`)、CFF(`OTTO`)、TTC(`ttcf`，取首个 face)。
 */
object FontNameParser {

    private const val SFNT_TRUETYPE = 0x00010000
    private const val SFNT_TRUE = 0x74727565 // "true"
    private const val SFNT_OTTO = 0x4F54544F // "OTTO"
    private const val TAG_TTCF = 0x74746366 // "ttcf"

    /** 解析字体家族名；失败返回 null。 */
    fun parse(file: File): String? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val fileLength = raf.length()
            if (fileLength < 12) return null
            val header = ByteArray(12).also {
                raf.seek(0)
                raf.readFully(it)
            }
            var sfntOffset = 0L
            if (beInt(header, 0) == TAG_TTCF) {
                // TTC: tag(4) version(4) numFonts(4) offsets...
                val numFonts = beInt(header, 8)
                if (numFonts <= 0) return null
                val offsetBuf = ByteArray(4).also {
                    raf.seek(12)
                    raf.readFully(it)
                }
                sfntOffset = beInt(offsetBuf, 0).toLong() and 0xFFFFFFFFL
            }
            if (sfntOffset + 12 > fileLength) return null
            val sfnt = ByteArray(12).also {
                raf.seek(sfntOffset)
                raf.readFully(it)
            }
            val version = beInt(sfnt, 0)
            if (version != SFNT_TRUETYPE && version != SFNT_TRUE && version != SFNT_OTTO) {
                return null
            }
            val numTables = beUShort(sfnt, 4)
            if (numTables <= 0) return null
            val dirSize = numTables * 16
            if (sfntOffset + 12 + dirSize > fileLength) return null
            val dir = ByteArray(dirSize).also {
                raf.seek(sfntOffset + 12)
                raf.readFully(it)
            }
            var nameOffset = -1L
            var nameLength = 0
            for (i in 0 until numTables) {
                val base = i * 16
                if (String(dir, base, 4, Charsets.ISO_8859_1) == "name") {
                    nameOffset = beInt(dir, base + 8).toLong() and 0xFFFFFFFFL
                    nameLength = beInt(dir, base + 12)
                    break
                }
            }
            if (nameOffset < 0 || nameLength <= 6) return null
            if (nameOffset + nameLength > fileLength) return null
            val nameTable = ByteArray(nameLength).also {
                raf.seek(nameOffset)
                raf.readFully(it)
            }
            parseNameTable(nameTable)
        }
    }.getOrNull()

    /** 解析 `name` 表字节（暴露给单测；调用方无需直接使用）。 */
    internal fun parseNameTable(table: ByteArray): String? {
        if (table.size < 6) return null
        val count = beUShort(table, 2)
        val stringOffset = beUShort(table, 4)
        if (count <= 0) return null
        var bestScore = -1
        var bestName: String? = null
        for (i in 0 until count) {
            val base = 6 + i * 12
            if (base + 12 > table.size) break
            val platform = beUShort(table, base)
            val encoding = beUShort(table, base + 2)
            val language = beUShort(table, base + 4)
            val nameId = beUShort(table, base + 6)
            if (nameId != 16 && nameId != 1) continue
            val length = beUShort(table, base + 8)
            val offset = beUShort(table, base + 10)
            val start = stringOffset + offset
            if (length <= 0 || start < 0 || start + length > table.size) continue
            val decoded = decodeName(platform, encoding, table, start, length) ?: continue
            val score = nameIdScore(nameId, platform, encoding) + languageScore(language)
            if (score > bestScore) {
                bestScore = score
                bestName = decoded
            }
        }
        return bestName?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun nameIdScore(nameId: Int, platform: Int, encoding: Int): Int {
        val windows = platform == 3 && encoding == 1
        return when {
            nameId == 16 && windows -> 100
            nameId == 1 && windows -> 90
            nameId == 16 -> 80
            else -> 70
        }
    }

    private fun languageScore(language: Int): Int = when (language) {
        0x0409 -> 3 // en-US
        0x0804 -> 2 // zh-CN
        0x0404 -> 1 // zh-TW
        else -> 0
    }

    private fun decodeName(
        platform: Int,
        encoding: Int,
        bytes: ByteArray,
        start: Int,
        length: Int
    ): String? {
        return runCatching {
            val raw = bytes.copyOfRange(start, start + length)
            val text = when {
                platform == 3 || platform == 0 -> String(raw, Charsets.UTF_16BE)
                platform == 1 && encoding == 0 -> String(raw, Charsets.ISO_8859_1)
                else -> String(raw, Charsets.ISO_8859_1)
            }
            text.filter { !it.isISOControl() }
        }.getOrNull()
    }

    private fun beUShort(bytes: ByteArray, offset: Int): Int {
        if (offset + 2 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun beInt(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}

package io.legado.app.help.exoplayer

/**
 * 从 fMP4 init 段（moov）解析 CENC 元信息（SD-02 第 1 级 ClearKey 的 kid 来源）。
 *
 * 为什么需要它：上游只下发内容密钥（32 hex）时，ClearKey 通路仍必须有 `kid`。
 * 标准 CENC 的 `tenc`（在 `stsd/encv|enca/sinf/schi` 内）**强制携带 default_KID**，
 * 因此只要容器合规，就能拿到 kid，无需依赖上游额外字段。
 *
 * 边界：只读不写；解析失败返回空 Info（调用方回落流式/下载解密）。
 */
internal object CencKidReader {

    data class Info(
        /** 16 字节 default_KID；未找到为 null */
        val defaultKid: ByteArray?,
        /** `tenc` 的 default_Per_Sample_IV_Size（8 或 16；0 表示未声明） */
        val ivSize: Int,
        /** `frma` 声明的原始编码四字码（如 hvc1/avc1） */
        val originalFormat: String?
    ) {
        val hasKid: Boolean get() = defaultKid != null && defaultKid.size == 16
    }

    private val CONTAINERS = setOf(
        "moov", "trak", "mdia", "minf", "stbl", "stsd", "sinf", "schi"
    )

    fun read(init: ByteArray): Info {
        var kid: ByteArray? = null
        var ivSize = 0
        var format: String? = null

        fun walk(start: Int, end: Int, depth: Int) {
            if (depth > 12) return
            var offset = start
            while (offset + 8 <= end) {
                val size32 = readUInt32(init, offset)
                var header = 8
                var size = size32
                if (size32 == 1L) {
                    if (offset + 16 > end) return
                    size = readUInt64(init, offset + 8)
                    header = 16
                } else if (size32 == 0L) {
                    size = (end - offset).toLong()
                }
                if (size < header || size > Int.MAX_VALUE || offset + size > end) return
                val type = readType(init, offset + 4)
                val payload = offset + header
                val boxEnd = offset + size.toInt()
                when (type) {
                    "tenc" -> if (kid == null && payload + 8 + 16 <= boxEnd) {
                        val declared = init[payload + 7].toInt() and 0xFF
                        if (declared == 8 || declared == 16) ivSize = declared
                        kid = init.copyOfRange(payload + 8, payload + 24)
                    }

                    "frma" -> if (format == null && payload + 4 <= boxEnd) {
                        format = readType(init, payload)
                    }

                    // stsd：payload 前 8 字节是 version/flags + entry_count，样本入口紧随其后
                    "stsd" -> walk(payload + 8, boxEnd, depth + 1)
                    // encv/enca：样本入口的固定前缀（视觉 78 / 音频 28）之后才是 sinf 等子盒
                    "encv" -> walk(payload + 78, boxEnd, depth + 1)
                    "enca" -> walk(payload + 28, boxEnd, depth + 1)
                    in CONTAINERS -> walk(payload, boxEnd, depth + 1)
                }
                offset = boxEnd
            }
        }

        walk(0, init.size, 0)
        return Info(kid, ivSize, format)
    }

    private fun readType(data: ByteArray, offset: Int): String =
        String(data, offset, 4, Charsets.US_ASCII)

    private fun readUInt32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)

    private fun readUInt64(data: ByteArray, offset: Int): Long =
        (readUInt32(data, offset) shl 32) or readUInt32(data, offset + 4)
}

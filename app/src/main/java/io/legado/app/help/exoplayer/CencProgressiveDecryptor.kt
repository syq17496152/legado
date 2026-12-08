package io.legado.app.help.exoplayer

import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 渐进式（非分片）MP4 的 CENC-AES-CTR 软件解密。
 *
 * 背景（真机实测）：短剧 CDN 下发的是 `ftyp + moov + mdat` 的**普通 MP4**，加密信令盒
 * （`encv/tenc/senc/saiz`）位于 `moov/trak/mdia/minf/stbl`，**没有 `moof`**；
 * [CencFmp4Decryptor] 只遍历 `moof` ⇒ 必然「未发现可解密样本」，在无 ClearKey 的设备上黑屏。
 *
 * 本类按 ISO/IEC 23001-7 在**原字节上就地解密**：
 * 1. `stsz/stsc/stco|co64` 还原每个样本在文件中的偏移与长度；
 * 2. `tenc` 取 IV 长度/是否受保护/constant_IV，`senc` 取每样本 IV 与子样本表；
 * 3. AES-CTR 逐样本解密（子样本只解 encrypted 段，计数器跨段连续）；
 * 4. 就地把 `encv|enca` 还原为 `frma` 里的原始编码、加密信令盒改名为 `free`
 *    （等长改名，不改任何偏移，无需重算 chunk offset）。
 *
 * 失败（非渐进式/无加密轨/结构异常）一律返回 null，调用方保持原逻辑。
 */
object CencProgressiveDecryptor {

    data class Stats(val sampleCount: Int, val trackCount: Int, val patchedBoxes: Int)

    private const val TYPE_FREE = "free"
    private const val MAX_SAMPLES = 5_000_000
    private val VALID_IV_SIZES = setOf(0, 8, 16)
    private val ZERO_IV = ByteArray(16)

    /**
     * @param data 完整媒体字节（会被**就地修改**）
     * @param key 16 字节内容密钥
     * @return 统计；非渐进式 CENC 返回 null
     */
    fun decrypt(data: ByteArray, key: ByteArray): Stats? {
        if (key.size != 16) return null
        val top = children(data, 0, data.size)
        if (top.any { it.type == "moof" }) return null // 分片走 CencFmp4Decryptor
        val moov = top.firstOrNull { it.type == "moov" } ?: return null

        var samples = 0
        var tracks = 0
        val patches = ArrayList<Pair<Int, String>>(8)

        for (trak in children(data, moov.payload, moov.end)) {
            if (trak.type != "trak") continue
            val track = parseTrack(data, trak) ?: continue
            decryptSamples(data, track, key)
            patches.addAll(track.patches)
            samples += track.samples.size
            tracks++
        }
        if (samples == 0) return null
        for ((offset, type) in patches) writeType(data, offset, type)
        return Stats(samples, tracks, patches.size)
    }

    // ---------------- 轨道解析 ----------------

    private class Track(val samples: List<Sample>, val patches: List<Pair<Int, String>>)

    private class Sample(val offset: Int, val size: Int, val iv: ByteArray, val subs: List<Pair<Int, Int>>)

    private class Tenc(val ivSize: Int, val constantIv: ByteArray?)

    private class StscEntry(val firstChunk: Int, val samplesPerChunk: Int)

    private fun parseTrack(data: ByteArray, trak: Box): Track? {
        val mdia = child(data, trak, "mdia") ?: return null
        val minf = child(data, mdia, "minf") ?: return null
        val stbl = child(data, minf, "stbl") ?: return null

        val stsd = child(data, stbl, "stsd") ?: return null
        val entry = firstSampleEntry(data, stsd) ?: return null
        if (entry.type != "encv" && entry.type != "enca") return null

        val sinf = childAt(data, entry, sampleEntryHeaderSize(entry.type), "sinf") ?: return null
        val frma = child(data, sinf, "frma") ?: return null
        val original = readType(data, frma.payload)
        if (original.isBlank() || original == "free") return null
        val tenc = parseTenc(data, sinf) ?: return null

        val sizes = parseStsz(data, child(data, stbl, "stsz") ?: return null) ?: return null
        val stsc = parseStsc(data, child(data, stbl, "stsc") ?: return null) ?: return null
        val chunkOffsets = parseChunkOffsets(
            data,
            child(data, stbl, "stco") ?: child(data, stbl, "co64") ?: return null
        ) ?: return null
        val ivs = parseSenc(data, child(data, stbl, "senc"), tenc)

        val samples = buildSamples(sizes, stsc, chunkOffsets, ivs, tenc)
        if (samples.isEmpty()) return null

        val patches = ArrayList<Pair<Int, String>>(5)
        patches.add(entry.typeOffset to original)   // encv -> hvc1/avc1
        patches.add(sinf.typeOffset to TYPE_FREE)   // sinf（含 schm/schi/tenc）
        child(data, stbl, "senc")?.let { patches.add(it.typeOffset to TYPE_FREE) }
        child(data, stbl, "saiz")?.let { patches.add(it.typeOffset to TYPE_FREE) }
        child(data, stbl, "saio")?.let { patches.add(it.typeOffset to TYPE_FREE) }
        return Track(samples, patches)
    }

    private fun buildSamples(
        sizes: IntArray,
        stsc: List<StscEntry>,
        chunkOffsets: IntArray,
        ivs: List<Pair<ByteArray, List<Pair<Int, Int>>>>,
        tenc: Tenc
    ): List<Sample> {
        val samples = ArrayList<Sample>(sizes.size)
        var sampleIndex = 0
        for (chunk in chunkOffsets.indices) {
            val perChunk = samplesPerChunk(stsc, chunk + 1)
            var offset = chunkOffsets[chunk]
            for (i in 0 until perChunk) {
                if (sampleIndex >= sizes.size) break
                val size = sizes[sampleIndex]
                val ivPair = ivs.getOrNull(sampleIndex)
                val iv = ivPair?.first ?: tenc.constantIv ?: ZERO_IV
                val subs = ivPair?.second ?: emptyList()
                samples.add(Sample(offset, size, iv, subs))
                offset += size
                sampleIndex++
            }
        }
        return samples
    }

    private fun parseTenc(data: ByteArray, sinf: Box): Tenc? {
        val schi = child(data, sinf, "schi") ?: return null
        val tenc = child(data, schi, "tenc") ?: return null
        val p = tenc.payload + 4 // 跳过 version + flags
        if (p + 19 > tenc.end) return null
        // 规范布局：reserved(1) + isProtected(1) + Per_Sample_IV_Size(1) + KID(16) = 19
        val specProtected = data[p + 1].toInt() and 0xFF
        val specIvSize = data[p + 2].toInt() and 0xFF
        // 兼容布局（本仓真机样本实测，20 字节）：reserved + pattern + isProtected + ivSize + KID
        val canBdLayout = p + 20 <= tenc.end
        val bdProtected = if (canBdLayout) data[p + 2].toInt() and 0xFF else -1
        val bdIvSize = if (canBdLayout) data[p + 3].toInt() and 0xFF else -1
        val useBdLayout = specIvSize !in VALID_IV_SIZES && bdIvSize in VALID_IV_SIZES
        val isProtected = if (useBdLayout) bdProtected else specProtected
        val ivSize = if (useBdLayout) bdIvSize else specIvSize
        var q = p + (if (useBdLayout) 4 else 3) + 16 // 跳过 KID
        if (isProtected == 0) return null
        var constantIv: ByteArray? = null
        if (ivSize == 0 && q < tenc.end) {
            val ivLen = data[q].toInt() and 0xFF
            q += 1
            if (ivLen in 1..16 && q + ivLen <= tenc.end) {
                constantIv = ByteArray(16)
                System.arraycopy(data, q, constantIv, 0, ivLen)
            }
        }
        return Tenc(ivSize, constantIv)
    }

    private fun parseStsz(data: ByteArray, box: Box): IntArray? {
        var p = box.payload + 4
        val fixed = readU32(data, p).toInt()
        val count = readU32(data, p + 4).toInt()
        p += 8
        if (count <= 0 || count > MAX_SAMPLES) return null
        if (fixed > 0) return IntArray(count) { fixed }
        if (p + count * 4 > box.end) return null
        return IntArray(count) { i -> readU32(data, p + i * 4).toInt() }
    }

    private fun parseStsc(data: ByteArray, box: Box): List<StscEntry>? {
        var p = box.payload + 4
        val n = readU32(data, p).toInt()
        p += 4
        if (n <= 0 || n > 100_000 || p + n * 12 > box.end) return null
        val out = ArrayList<StscEntry>(n)
        repeat(n) {
            out.add(StscEntry(readU32(data, p).toInt(), readU32(data, p + 4).toInt()))
            p += 12
        }
        return out
    }

    private fun samplesPerChunk(stsc: List<StscEntry>, chunk: Int): Int {
        var result = 0
        for (entry in stsc) {
            if (chunk >= entry.firstChunk) result = entry.samplesPerChunk else break
        }
        return result
    }

    private fun parseChunkOffsets(data: ByteArray, box: Box): IntArray? {
        var p = box.payload + 4
        val n = readU32(data, p).toInt()
        p += 4
        if (n <= 0 || n > MAX_SAMPLES) return null
        val wide = box.type == "co64"
        val need = if (wide) n * 8 else n * 4
        if (p + need > box.end) return null
        return IntArray(n) { i ->
            if (wide) readU64(data, p + i * 8).toInt() else readU32(data, p + i * 4).toInt()
        }
    }

    /** 样本 IV + 子样本表；缺失时返回空表（调用方用 constant IV 兜底） */
    private fun parseSenc(
        data: ByteArray,
        box: Box?,
        tenc: Tenc
    ): List<Pair<ByteArray, List<Pair<Int, Int>>>> {
        if (box == null) return emptyList()
        var p = box.payload
        val flags = readU32(data, p) and 0xFFFFFF
        p += 4
        val count = readU32(data, p).toInt()
        p += 4
        if (count <= 0 || count > MAX_SAMPLES) return emptyList()
        val hasSubs = (flags and 0x2L) != 0L
        val out = ArrayList<Pair<ByteArray, List<Pair<Int, Int>>>>(count)
        repeat(count) {
            val iv = ByteArray(16)
            if (tenc.ivSize > 0 && p + tenc.ivSize <= box.end) {
                System.arraycopy(data, p, iv, 0, minOf(tenc.ivSize, 16))
                p += tenc.ivSize
            } else {
                tenc.constantIv?.copyInto(iv)
            }
            var subs: List<Pair<Int, Int>> = emptyList()
            if (hasSubs && p + 2 <= box.end) {
                val n = ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
                p += 2
                val list = ArrayList<Pair<Int, Int>>(n)
                repeat(n) {
                    if (p + 6 <= box.end) {
                        val clear = ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
                        list.add(clear to readU32(data, p + 2).toInt())
                        p += 6
                    }
                }
                subs = list
            }
            out.add(iv to subs)
        }
        return out
    }

    // ---------------- 解密 ----------------

    private fun decryptSamples(data: ByteArray, track: Track, key: ByteArray) {
        for (sample in track.samples) {
            if (sample.size <= 0 || sample.offset < 0 || sample.offset + sample.size > data.size) continue
            val cipher = Cipher.getInstance("AES/CTR/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(sample.iv.copyOf(16)))
            if (sample.subs.isEmpty()) {
                cipher.update(data, sample.offset, sample.size, data, sample.offset)
            } else {
                var pos = sample.offset
                val limit = sample.offset + sample.size
                for ((clear, enc) in sample.subs) {
                    pos += clear
                    if (pos + enc > limit) break
                    if (enc > 0) cipher.update(data, pos, enc, data, pos)
                    pos += enc
                }
            }
        }
    }

    // ---------------- 盒工具 ----------------

    private class Box(val type: String, val typeOffset: Int, val payload: Int, val end: Int)

    private fun children(data: ByteArray, start: Int, end: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = start
        while (p + 8 <= end) {
            var size = readU32(data, p).toInt()
            val type = readType(data, p + 4)
            var header = 8
            if (size == 1) {
                if (p + 16 > end) break
                size = readU64(data, p + 8).toInt()
                header = 16
            } else if (size == 0) {
                size = end - p
            }
            if (size < header || p + size > end) break
            out.add(Box(type, p + 4, p + header, p + size))
            p += size
        }
        return out
    }

    private fun child(data: ByteArray, parent: Box, type: String): Box? =
        children(data, parent.payload, parent.end).firstOrNull { it.type == type }

    /**
     * sample entry 的固定头长度：视觉 78 字节（含 6+2 reserved/dataRefIndex 与压缩名等），
     * 音频 28 字节；子盒（sinf）从固定头之后开始。
     */
    private fun sampleEntryHeaderSize(type: String): Int =
        if (type == "encv") 78 else 28

    private fun childAt(data: ByteArray, parent: Box, skip: Int, type: String): Box? =
        children(data, parent.payload + skip, parent.end).firstOrNull { it.type == type }

    /** stsd 结构：version/flags(4) + entry_count(4)，之后才是 sample entry */
    private fun firstSampleEntry(data: ByteArray, stsd: Box): Box? =
        children(data, stsd.payload + 8, stsd.end).firstOrNull()

    private fun readU32(data: ByteArray, o: Int): Long =
        ((data[o].toLong() and 0xFF) shl 24) or
            ((data[o + 1].toLong() and 0xFF) shl 16) or
            ((data[o + 2].toLong() and 0xFF) shl 8) or
            (data[o + 3].toLong() and 0xFF)

    private fun readU64(data: ByteArray, o: Int): Long =
        (readU32(data, o) shl 32) or readU32(data, o + 4)

    private fun readType(data: ByteArray, o: Int): String {
        if (o + 4 > data.size) return ""
        return String(
            byteArrayOf(data[o], data[o + 1], data[o + 2], data[o + 3]),
            Charsets.ISO_8859_1
        )
    }

    private fun writeType(data: ByteArray, offset: Int, type: String) {
        if (offset + 4 > data.size || type.length != 4) return
        for (i in 0 until 4) data[offset + i] = type[i].code.toByte()
    }
}

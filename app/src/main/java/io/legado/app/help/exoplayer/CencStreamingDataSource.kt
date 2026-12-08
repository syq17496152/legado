package io.legado.app.help.exoplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException

/**
 * CENC fMP4 **流式**解密 DataSource（SD-02 第 2 级兜底）。
 *
 * 适用：有内容密钥但拿不到 `kid`（容器缺 `tenc`）或设备 ClearKey 不可用时，
 * 边读边解密，避免整集下载。
 *
 * 实现口径（v1，已知上限已在 design §2.3.1 公示）：
 * - 只支持**分片 fMP4**（`moof` + `mdat`）；非分片（顶层 `mdat`）直接抛错回落下载解密；
 * - **不支持 seek**：`open(position != 0)` 抛 `CencStreamingException`，由上层降级；
 * - 以「一个分片」为单位缓冲（上限 [MAX_FRAGMENT_BYTES]），先解密再输出，换取实现简单与正确；
 * - init 段（`moov`）复用 [CencFmp4Decryptor.rewritePlain] 去掉加密信令盒，保证与离线路径同构。
 *
 * 安全：`key` 仅本对象持有，`close()` 清零；日志只记阶段与字节数，不含 URL/key。
 */
class CencStreamingDataSource(
    private val upstreamFactory: DataSource.Factory,
    key: ByteArray,
    private val expectedUri: String? = null
) : BaseDataSource(true) {

    class CencStreamingException(message: String) : IOException(message)

    private val key: ByteArray = key.copyOf()
    private var upstream: DataSource? = null
    private var dataSpec: DataSpec? = null
    private var opened = false
    private var passthrough = false

    private var pending: ByteArray = EMPTY
    private var pendingOffset = 0
    private var eof = false

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.position != 0L) {
            throw CencStreamingException("cenc-stream-seek-unsupported")
        }
        this.dataSpec = dataSpec
        transferInitializing(dataSpec)
        val source = upstreamFactory.createDataSource()
        upstream = source
        val length = source.open(dataSpec)
        opened = true
        pending = EMPTY
        pendingOffset = 0
        eof = false
        // 仅对声明地址解密；其他请求（清单/字幕/密钥）原样透传，避免误伤
        passthrough = expectedUri != null && dataSpec.uri.toString() != expectedUri
        transferStarted(dataSpec)
        return length
    }

    override fun getUri(): Uri? = dataSpec?.uri

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (passthrough) {
            return upstream?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }
        while (pendingOffset >= pending.size) {
            if (eof) return C.RESULT_END_OF_INPUT
            if (!pump()) return C.RESULT_END_OF_INPUT
        }
        val available = pending.size - pendingOffset
        val toCopy = minOf(available, length)
        System.arraycopy(pending, pendingOffset, buffer, offset, toCopy)
        pendingOffset += toCopy
        bytesTransferred(toCopy)
        return toCopy
    }

    override fun close() {
        try {
            upstream?.close()
        } finally {
            upstream = null
            key.fill(0)
            pending = EMPTY
            pendingOffset = 0
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    /** 读取并处理下一个顶层盒；返回 false 表示输入结束。 */
    private fun pump(): Boolean {
        val source = upstream ?: throw IOException("open() not called")
        val header = try {
            readBoxHeader(source)
        } catch (e: EOFException) {
            eof = true
            return false
        } ?: run {
            eof = true
            return false
        }
        when (header.type) {
            "ftyp", "styp", "sidx", "free", "skip" -> {
                pending = header.raw + readPayload(source, header)
                pendingOffset = 0
                return true
            }

            "moov" -> {
                val moov = header.raw + readPayload(source, header)
                pending = CencFmp4Decryptor.rewritePlain(moov)
                pendingOffset = 0
                return true
            }

            "moof" -> {
                val builder = ArrayList<ByteArray>(3)
                builder.add(header.raw + readPayload(source, header))
                // moof 与 mdat 之间可能有 free/sidx 等盒：一并纳入，保持 trun 偏移有效
                while (true) {
                    val next = readBoxHeader(source)
                        ?: throw CencStreamingException("cenc-stream-truncated")
                    val body = next.raw + readPayload(source, next)
                    if (next.type == "mdat") {
                        builder.add(body)
                        break
                    }
                    if (next.type == "moof") {
                        throw CencStreamingException("cenc-stream-moof-without-mdat")
                    }
                    builder.add(body)
                }
                val fragment = concat(builder)
                val decrypted = CencFmp4Decryptor.decrypt(fragment, key)
                if (decrypted.stats.sampleCount <= 0) {
                    throw CencStreamingException("cenc-stream-no-samples")
                }
                pending = decrypted.bytes
                pendingOffset = 0
                return true
            }

            "mdat" -> throw CencStreamingException("cenc-stream-non-fragmented")
            else -> {
                // 未知顶层盒：原样透传，交给提取器判定
                pending = header.raw + readPayload(source, header)
                pendingOffset = 0
                return true
            }
        }
    }

    private data class BoxHeader(
        val type: String,
        val size: Int,
        val headerSize: Int,
        val raw: ByteArray
    )

    /** @return null 表示干净 EOF（不足 8 字节） */
    private fun readBoxHeader(source: DataSource): BoxHeader? {
        val head = ByteArray(8)
        val read = readFullyOrEof(source, head, 0, 8)
        if (read == 0) return null
        if (read < 8) throw CencStreamingException("cenc-stream-truncated-header")
        val size32 = readUInt32(head, 0)
        var headerSize = 8
        var boxSize = size32
        var raw = head
        if (size32 == 1L) {
            val ext = ByteArray(8)
            if (readFullyOrEof(source, ext, 0, 8) < 8) {
                throw CencStreamingException("cenc-stream-truncated-large-header")
            }
            boxSize = readUInt64(ext, 0)
            headerSize = 16
            raw = head + ext
        }
        if (boxSize < headerSize || boxSize > MAX_FRAGMENT_BYTES) {
            throw CencStreamingException("cenc-stream-bad-box-size")
        }
        val type = String(head, 4, 4, Charsets.US_ASCII)
        return BoxHeader(type, boxSize.toInt(), headerSize, raw)
    }

    private fun readPayload(source: DataSource, header: BoxHeader): ByteArray {
        val payloadSize = header.size - header.headerSize
        if (payloadSize <= 0) return EMPTY
        val payload = ByteArray(payloadSize)
        if (readFullyOrEof(source, payload, 0, payloadSize) < payloadSize) {
            throw CencStreamingException("cenc-stream-truncated-payload")
        }
        return payload
    }

    private fun readFullyOrEof(source: DataSource, target: ByteArray, offset: Int, length: Int): Int {
        var read = 0
        while (read < length) {
            val n = source.read(target, offset + read, length - read)
            if (n == C.RESULT_END_OF_INPUT) return read
            if (n <= 0) throw InterruptedIOException("cenc-stream-read-interrupted")
            read += n
        }
        return read
    }

    private fun concat(parts: List<ByteArray>): ByteArray {
        val total = parts.sumOf { it.size }
        if (total > MAX_FRAGMENT_BYTES) throw CencStreamingException("cenc-stream-fragment-too-large")
        val out = ByteArray(total)
        var offset = 0
        for (part in parts) {
            System.arraycopy(part, 0, out, offset, part.size)
            offset += part.size
        }
        return out
    }

    private fun readUInt32(data: ByteArray, offset: Int): Long =
        ((data[offset].toLong() and 0xFF) shl 24) or
            ((data[offset + 1].toLong() and 0xFF) shl 16) or
            ((data[offset + 2].toLong() and 0xFF) shl 8) or
            (data[offset + 3].toLong() and 0xFF)

    private fun readUInt64(data: ByteArray, offset: Int): Long =
        (readUInt32(data, offset) shl 32) or readUInt32(data, offset + 4)

    companion object {
        private const val MAX_FRAGMENT_BYTES = 64L * 1024 * 1024
        private val EMPTY = ByteArray(0)
    }
}

/** 供播放器工厂链使用；仅当声明地址与 key 同时存在时才创建解密 DataSource。 */
class CencStreamingDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val expectedUriProvider: () -> String?,
    private val keyProvider: () -> ByteArray?
) : DataSource.Factory {
    override fun createDataSource(): DataSource {
        val expected = expectedUriProvider()
        val key = keyProvider()
        return if (expected != null && key != null) {
            CencStreamingDataSource(upstream, key, expected)
        } else {
            upstream.createDataSource()
        }
    }
}

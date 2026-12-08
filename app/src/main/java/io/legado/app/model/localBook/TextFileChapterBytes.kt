package io.legado.app.model.localBook

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 把「按字节截断」的位置回退到字符边界。
 *
 * 缺陷背景：块边界恰好落在多字节字符中间时，`String(buffer, 0, end, charset)` 会解码出 U+FFFD；
 * 含目录规则的路径还会用 `toByteArray(charset).size` 反推章节字节长度 ⇒ 与源文件偏移不一致，
 * 后续章节 `start/end` 累积漂移（章末并字/下一章提前）。
 *
 * 口径：从 `start` 起对 `[start, end)` 做严格解码，失败则逐字节回退（多字节字符最多 4 字节），
 * 返回窗口内**可解码的最长前缀**；若连续非法（4 次回退仍失败，非法字节不在尾部窗口内）保持原 end。
 */
internal fun safeByteBoundary(
    buffer: ByteArray,
    start: Int,
    end: Int,
    charset: Charset
): Int {
    if (end <= start || end > buffer.size) return end
    val decoder = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    var candidate = end
    repeat(4) {
        if (candidate <= start) return candidate
        try {
            decoder.reset()
            decoder.decode(ByteBuffer.wrap(buffer, start, candidate - start))
            return candidate
        } catch (e: CharacterCodingException) {
            candidate--
        }
    }
    return end
}

/**
 * 按**实际有效字节数**解码章节切片（纯函数，供 JVM 单测覆盖）。
 *
 * 缺陷背景：`TextFile.getContent` 原先直接 `String(buffer, 0, count, charset)`，丢弃
 * `readFully` 的返回值。文件被替换成更短版本 / 目录表过期时，尾部补零（或复用缓冲里的
 * 上一章残留）会被解成 NUL 乱码/串章文本。这里把「应读长度 `count`」与「实读长度
 * `readLength`」取交集，并以缓冲长度兜底，保证任何异常输入（0/负数/超出缓冲）都不越界、
 * 不输出补零字节。
 */
internal fun decodeChapterBytes(
    buffer: ByteArray,
    readLength: Int,
    count: Int,
    charset: Charset
): String {
    val length = minOf(readLength, count, buffer.size).coerceAtLeast(0)
    if (length == 0) return ""
    return String(buffer, 0, length, charset)
}

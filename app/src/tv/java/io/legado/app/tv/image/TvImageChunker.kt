package io.legado.app.tv.image

/**
 * 长图分块（REQ-24 / Phase 6.2）。
 *
 * 单块高度上限 [MAX_CHUNK_PX]（4096px），超出按均分切块，避免 TV 低内存设备 OOM。
 * 返回 0-based 像素区间列表；高度非法返回空列表。
 */
object TvImageChunker {

    const val MAX_CHUNK_PX = 4096

    fun split(height: Int, maxChunk: Int = MAX_CHUNK_PX): List<IntRange> {
        if (height <= 0 || maxChunk <= 0) return emptyList()
        if (height <= maxChunk) return listOf(0 until height)
        val count = (height + maxChunk - 1) / maxChunk
        val size = (height + count - 1) / count
        return (0 until count).map { index ->
            val start = index * size
            start until minOf(start + size, height)
        }
    }
}

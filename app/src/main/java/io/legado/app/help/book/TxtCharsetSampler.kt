package io.legado.app.help.book

/**
 * T1-25：本地 TXT 编码采样与复检策略。
 *
 * 修复前只取文件首 512KB 做一次编码探测并固化到 `book.charset`：
 * 大文件前段为纯 ASCII/其他编码、或前段恰好可被多种编码"合法"解码时即误判，
 * 之后整本按错误编码解码 ⇒ 乱码且不会自我修正。
 *
 * 现策略：
 * - 采样改为「头/中/尾」多点（默认 64KB × 最多 16 段，共 ≤1MB）后再探测；
 * - 已固化的编码若在首块正文里出现超过 [RECHECK_THRESHOLD] 的替换字符（U+FFFD），
 *   触发一次多点复检并允许纠正。
 */
object TxtCharsetSampler {

    /** 单段采样大小。 */
    const val SAMPLE_SIZE = 64 * 1024

    /** 采样段数上限（控制探测耗时，总计 ≤1MB）。 */
    const val MAX_SAMPLES = 16

    /** 复检阈值：替换字符占比超过 0.5% 视为疑似误判。 */
    const val RECHECK_THRESHOLD = 0.005

    /**
     * 采样偏移：从头到尾均分，最多 [maxSamples] 个，去重升序。
     *
     * @param fileLength 文件总字节数（≤0 返回空）
     */
    fun offsets(
        fileLength: Long,
        sampleSize: Int = SAMPLE_SIZE,
        maxSamples: Int = MAX_SAMPLES
    ): List<Long> {
        if (fileLength <= 0) return emptyList()
        if (fileLength <= sampleSize.toLong()) return listOf(0L)
        val count = minOf(maxSamples, maxOf(3, (fileLength / sampleSize).toInt()))
        val maxStart = fileLength - sampleSize
        val result = sortedSetOf<Long>()
        for (i in 0 until count) {
            val pos = if (count == 1) 0L else maxStart * i / (count - 1)
            result.add(pos)
        }
        return result.toList()
    }

    /**
     * 拼接全部采样后交给检测器。
     *
     * @param detector 注入 `EncodingDetect.getEncode`（单测用假检测器）
     */
    fun detect(samples: List<ByteArray>, detector: (ByteArray) -> String?): String? {
        val total = samples.sumOf { it.size }
        if (total == 0) return null
        val merged = ByteArray(total)
        var offset = 0
        samples.forEach { sample ->
            System.arraycopy(sample, 0, merged, offset, sample.size)
            offset += sample.size
        }
        return detector(merged)
    }

    /** 替换字符（U+FFFD）占比。 */
    fun replacementRatio(text: String): Double {
        if (text.isEmpty()) return 0.0
        var count = 0
        for (ch in text) {
            if (ch == '\uFFFD') count++
        }
        return count.toDouble() / text.length
    }

    /** 是否需要复检（替换字符占比超过阈值）。 */
    fun needsRecheck(text: String, threshold: Double = RECHECK_THRESHOLD): Boolean =
        replacementRatio(text) > threshold
}

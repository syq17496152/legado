package io.legado.app.help.dlna

/**
 * 投屏 L1（内存缓存）准入（OOM v6.6 M3）。
 *
 * 原实现先把整片读进堆，再在 `put` 里按 8MB 拒收——超限片仍已占堆。
 * 这里在读取前/读取中判断：超限只读完落 L2 磁盘，不进 L1。
 */
object CastSegmentAdmission {

    @Volatile
    var enabled: Boolean = true

    /**
     * @param expectedBytes 上游声明长度；<=0 表示未知（先允许，读取中再按 cap 截断）
     * @param capBytes 单片 L1 上限（默认 [DlnaConstants.MAX_SEGMENT_BYTES]）
     */
    fun shouldEnterL1(
        expectedBytes: Long,
        capBytes: Long = DlnaConstants.MAX_SEGMENT_BYTES.toLong()
    ): Boolean {
        if (!enabled) return true
        if (expectedBytes <= 0L) return true
        return expectedBytes <= capBytes
    }
}

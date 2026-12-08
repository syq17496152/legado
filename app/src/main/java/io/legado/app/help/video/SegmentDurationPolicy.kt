package io.legado.app.help.video

/**
 * V-14：合并源（多段视频拼成一条播放流）的单段时长策略。
 *
 * 修复前 `ExoPlayerHelper.getMediaSource` 对每个子 URI 硬编码 `3000` ms 交给
 * `ConcatenatingMediaSource2.Builder.add`，导致合并源总时长与段时长全失真，
 * 进度条、seek、上下集判定随之出错。
 *
 * 收敛点：
 * - 本地文件可低成本探测真实时长（`MediaMetadataRetriever`），探测失败/非正值视为未知；
 * - **远端地址不做同步探测**：既会阻塞调用线程，又会额外产生一次网络请求（弱网下与主播放抢带宽），
 *   直接交给播放器按真实流自行探测（`C.TIME_UNSET`）。
 */
object SegmentDurationPolicy {

    /**
     * 归一化探测结果。
     *
     * @param rawMs retriever 返回的原始时长（毫秒）
     * @param unset 未知时长哨兵（调用方传 `C.TIME_UNSET`）
     */
    fun normalize(rawMs: Long, unset: Long): Long = if (rawMs > 0) rawMs else unset

    /** 是否值得本地探测（远端地址跳过，避免阻塞与额外请求）。 */
    fun requiresProbe(uri: String): Boolean =
        !uri.startsWith("http://", ignoreCase = true) &&
            !uri.startsWith("https://", ignoreCase = true)
}

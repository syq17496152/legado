package io.legado.app.help.player

/**
 * W4-5.11（R-NS-13）听书播放「单实例 + 状态快照」。
 *
 * 为什么不是多实例池：`AudioPlay` 是 `MainScope` 单例（附带 `AudioPlayService` 前台服务），
 * 多 ExoPlayer 实例只增加解码器/内存开销，与单例播放权模型冲突（施工级深挖已裁定）。
 * 因此切换书籍时：**写快照 → 停旧播放 → 释放实例**；回到原书时按快照重建并 seek。
 *
 * 只保留 **1 份**快照（后写覆盖前一份）；超过 [PlaybackSnapshotStore.TTL_MS] 视为过期。
 * 纯内存实现：快照是「同一进程内快速切回」的体验优化，跨进程续播仍由 `Book.durChapterPos` 负责。
 */
data class PlaybackSnapshot(
    val bookUrl: String,
    val chapterIndex: Int,
    /** 章内位置（秒，与 `BookChapter`/`AudioPlay.durChapterPos` 同单位） */
    val chapterPos: Int,
    val playUrl: String,
    val speed: Float,
    /** 已播放毫秒（服务层 `seekTo` 口径） */
    val playedMs: Long,
    val savedAt: Long
)

object PlaybackSnapshotStore {

    /** 快照有效期：30 分钟（超过后按「重新解析」处理，避免拿失效直链） */
    const val TTL_MS: Long = 30L * 60L * 1000L

    @Volatile
    private var snapshot: PlaybackSnapshot? = null

    /** 保存快照（只保留一份，写入即覆盖旧的；空 bookUrl/空直链不保存）。 */
    @Synchronized
    fun save(snapshot: PlaybackSnapshot) {
        if (snapshot.bookUrl.isBlank() || snapshot.playUrl.isBlank()) return
        this.snapshot = snapshot
    }

    /**
     * 取回**同书同章**且未过期的快照，并清除（一次性消费）。
     *
     * 不同书/不同章的快照不匹配时**保留原快照**（用户可能只是去看别的书再回来），
     * 过期则直接清除。
     */
    @Synchronized
    fun take(bookUrl: String, chapterIndex: Int, now: Long = System.currentTimeMillis()): PlaybackSnapshot? {
        val current = snapshot ?: return null
        if (now - current.savedAt > TTL_MS) {
            snapshot = null
            return null
        }
        if (current.bookUrl != bookUrl || current.chapterIndex != chapterIndex) return null
        snapshot = null
        return current
    }

    @Synchronized
    fun peek(): PlaybackSnapshot? = snapshot

    @Synchronized
    fun clear() {
        snapshot = null
    }
}

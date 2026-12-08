package io.legado.app.model

/**
 * T1-38（残留缺口）：排版任务占用者的让路判定（纯函数 ⇒ JVM 可单测）。
 *
 * `chapterLoadingJobs` 只以章节 index 为键；若只判 `job.isActive`，上一本书遗留的同序号任务
 * 会把新书该章永久堵在 loading（白屏），且 `finishChapterLoad` 不会被调用、代次一直挂着。
 * 因此必须按「书 + 代次」判定：只有同书同代次才让路，其余一律视为过期占用者并取消。
 */
internal object ChapterLoadJobGuard {

    fun shouldYield(
        occupyingBookUrl: String,
        occupyingGeneration: Long,
        currentBookUrl: String,
        currentGeneration: Long
    ): Boolean {
        return occupyingBookUrl == currentBookUrl && occupyingGeneration == currentGeneration
    }
}

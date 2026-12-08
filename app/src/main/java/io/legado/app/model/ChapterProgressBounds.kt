package io.legado.app.model

/**
 * 阅读进度章节索引的边界约束（纯函数，进程内无 Android 依赖 ⇒ 可直接 JVM 单测）。
 *
 * 缺陷背景：`ReadBook.resetData/upData` 直接把持久化的 `durChapterIndex` 赋给内存状态，
 * 目录收缩（换源/重导目录）或导入旧进度时会越界 ⇒ `getChapter(size..)=null`，打开即错误页；
 * 而 `setProgress` 只判上界，云端同步来的负数索引会被接受并落库。
 */
internal object ChapterProgressBounds {

    /** 夹取到 `[0, chapterSize)`；空目录（size<=0）统一归 0，由上层按空章节处理。 */
    fun clamp(index: Int, chapterSize: Int): Int {
        if (chapterSize <= 0) return 0
        return index.coerceIn(0, chapterSize - 1)
    }

    /** 外部传入的进度索引是否可直接接受（负数与越界一律拒绝，与 openChapter 口径一致）。 */
    fun isValid(index: Int, chapterSize: Int): Boolean = chapterSize > 0 && index in 0 until chapterSize

    /**
     * 外部传入的章节内位置是否合法。
     *
     * 上界依赖章长，边界处（Web/云同步）通常拿不到正文长度，故只做非负校验；
     * 越界位置会在排版侧按章长收敛，而负数会让 `getPageIndexByCharIndex` 返回 -1（进度条错乱并落库）。
     */
    fun isValidPos(pos: Int): Boolean = pos >= 0
}

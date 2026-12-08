package io.legado.app.help.manga

/**
 * M-01：跨源补齐策略（**纯函数，无 Android 依赖 → 可 JVM 单测**）。
 *
 * 回答两个问题：
 * 1. 当前章节**要不要**去别的源补（内容为空 / 解析出 0 图 / 非卷 / 开关开启）；
 * 2. 多个候选源按什么顺序尝试，以及最多试几个、失败多久内不重试。
 */
object MangaFillPolicy {

    /** 单次补齐最多尝试的候选源数量（控制流量与等待） */
    const val MAX_CANDIDATES = 3

    /** 同一章失败后的冷却时长（1 小时内不重复探测，避免每页刷新都打网络） */
    const val FAIL_COOLDOWN_MS = 60 * 60 * 1000L

    /** 整次补齐的总超时（毫秒） */
    const val TOTAL_TIMEOUT_MS = 8000L

    /** 候选源（只含技术字段：源 URL 指纹与排序分，不落源名称） */
    data class Candidate(
        /** 源标识（bookSourceUrl） */
        val origin: String,
        /** 该书在该源的地址 */
        val bookUrl: String,
        /** 排序分（越大越优先：来源＝历史搜索结果高于现场搜索，封面/字数可作为加分） */
        val score: Int = 0
    )

    /**
     * 是否需要跨源补齐。
     *
     * @param enabled 功能开关
     * @param isVolume 卷（无正文）不需要补
     * @param imageCount 当前源解析出的图片数
     */
    fun needsFill(enabled: Boolean, isVolume: Boolean, imageCount: Int): Boolean {
        if (!enabled) return false
        if (isVolume) return false
        return imageCount <= 0
    }

    /**
     * 候选排序：分数降序；同分保留原有相对顺序（稳定排序，避免每次结果抖动）。
     */
    fun rankCandidates(candidates: List<Candidate>): List<Candidate> =
        candidates.sortedByDescending { it.score }

    /**
     * 取前 [MAX_CANDIDATES] 个候选，并排除当前书自身所在的源（不能自己补自己）。
     */
    fun selectCandidates(
        candidates: List<Candidate>,
        currentOrigin: String?
    ): List<Candidate> = rankCandidates(candidates)
        .asSequence()
        .filter { it.origin.isNotBlank() && it.bookUrl.isNotBlank() }
        .filter { it.origin != currentOrigin }
        .distinctBy { it.origin }
        .take(MAX_CANDIDATES)
        .toList()

    /**
     * 失败冷却判定：同一 key（书+章）在冷却期内不再探测。
     *
     * @param lastFailAt 上次失败时间（0 = 从未失败）
     */
    fun inCooldown(lastFailAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (lastFailAt <= 0L) return false
        val elapsed = now - lastFailAt
        // 时钟回拨（elapsed < 0）视为不在冷却期，避免永久不重试
        return elapsed in 0 until FAIL_COOLDOWN_MS
    }
}

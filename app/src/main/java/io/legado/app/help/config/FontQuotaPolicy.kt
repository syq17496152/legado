package io.legado.app.help.config

/**
 * CT-20：字体导入配额（默认上限 30）。
 *
 * 为什么需要：批量导入字体（备份恢复/整包解压）时，若无上限会把整个字体目录塞爆，
 * 且每个字体都要做一次 FontFamily 构建，启动明显变慢。这里给纯函数判定，UI 侧只负责提示。
 */
object FontQuotaPolicy {

    const val DEFAULT_LIMIT = 30

    /**
     * 字体包批量导入上限。
     *
     * 与备份恢复的 [DEFAULT_LIMIT] 分离：一个「全量字体包」通常 20~40 款，
     * 用 30 会误伤；60+ 已能覆盖常见集合，同时避免目录无限膨胀。
     */
    const val PACK_LIMIT = 64

    /**
     * 是否超配额。[existing] 为已存在数量，[incoming] 为本次新增数量。
     * 边界：29 + 1 通过；30 + 1 拒绝。
     */
    fun isOverQuota(existing: Int, incoming: Int, limit: Int = DEFAULT_LIMIT): Boolean {
        if (limit < 0) return false
        val safeExisting = existing.coerceAtLeast(0)
        val safeIncoming = incoming.coerceAtLeast(0)
        return safeExisting + safeIncoming > limit
    }

    /**
     * 在配额内裁剪本次导入列表：保序、去重（与已存在重复的、列表内重复的都不计数），
     * 截断到 `limit - existing` 条。
     */
    fun fitWithinLimit(
        incoming: List<String>,
        existing: Set<String>,
        limit: Int = DEFAULT_LIMIT
    ): List<String> {
        if (incoming.isEmpty()) return emptyList()
        val remain = (limit - existing.size).coerceAtLeast(0)
        if (remain == 0) return emptyList()
        val seen = existing.toMutableSet()
        val out = ArrayList<String>(minOf(remain, incoming.size))
        for (name in incoming) {
            if (name.isBlank() || !seen.add(name)) continue
            out.add(name)
            if (out.size >= remain) break
        }
        return out
    }
}

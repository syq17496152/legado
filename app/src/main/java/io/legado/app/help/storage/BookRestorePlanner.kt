package io.legado.app.help.storage

import io.legado.app.data.entities.Book

/**
 * W3-4.6（D11）：书架恢复的「按作品归组」规划器（纯函数）。
 *
 * 真实风险：`books` 表对 `(name, author)` 有唯一约束，而备份里常出现**同一作品的多个书源版本**
 * （换过源、镜像站）。原 `Restore` 逐条 `update` → 撞唯一约束再 `insert`，既可能把本地较新的
 * 阅读进度覆盖回旧值，也会在「多版本」时反复冲突。
 *
 * 本规划器把备份按 **(name, author)** 归组、`bookUrl` 视为**版本**：
 * - 同一 bookUrl 已存在：比较阅读进度，本地不旧 ⇒ 保留本地（只补元数据），否则采纳备份；
 * - 同作品不同 bookUrl：只保留一个书架条目（优先本地），其余记为冲突并合并元数据；
 * - 作品不存在：新增；
 * - 同批次内多个版本：只插入一个，其余合并，绝不产生「同作品两条书架记录」。
 *
 * 不做任何数据库写入；调用方负责按三类输出落库。
 */
object BookRestorePlanner {

    enum class Decision {
        /** 本地不存在该作品 ⇒ 新增 */
        ADD,

        /** 同 bookUrl 且备份进度更新 ⇒ 采纳备份 */
        UPDATE,

        /** 同 bookUrl 且本地进度不旧 ⇒ 保留本地，仅补元数据 */
        KEEP_LOCAL,

        /** 同作品不同版本 ⇒ 保留既有条目，合并元数据 */
        CONFLICT
    }

    data class Item(val decision: Decision, val bookUrl: String, val workKey: String)

    /**
     * @param toInsert        需插入的新作品（同作品只会有一条）
     * @param toUpdate        需用备份整行覆盖的（备份进度更新）
     * @param metadataUpdates 需保留本地进度、只回填元数据的行（本地副本）
     * @param items           四类决定清单（诊断/UI 汇报用）
     */
    data class Plan(
        val toInsert: List<Book>,
        val toUpdate: List<Book>,
        val metadataUpdates: List<Book>,
        val items: List<Item>
    ) {
        val addCount: Int get() = items.count { it.decision == Decision.ADD }
        val updateCount: Int get() = items.count { it.decision == Decision.UPDATE }
        val keepCount: Int get() = items.count { it.decision == Decision.KEEP_LOCAL }
        val conflictCount: Int get() = items.count { it.decision == Decision.CONFLICT }

        /** 只含计数，不含书名（可直接进日志/提示）。 */
        val summary: String
            get() = "新增 $addCount / 更新 $updateCount / 保留 $keepCount / 冲突 $conflictCount"
    }

    /**
     * @param backups 备份中的书架条目（可含同作品多版本）
     * @param locals  本机现有书架（用于比较 bookUrl 与作品）
     */
    fun plan(backups: List<Book>, locals: List<Book>): Plan {
        val localByUrl = locals.associateBy { it.bookUrl }
        val resolved = LinkedHashMap<String, Book>()
        val decisions = LinkedHashMap<String, Decision>()

        locals.forEach { local ->
            val key = workKey(local)
            if (!resolved.containsKey(key)) {
                resolved[key] = local
                decisions[key] = Decision.KEEP_LOCAL
            }
        }

        backups.forEach { backup ->
            val key = workKey(backup)
            val current = resolved[key]
            when {
                current == null -> {
                    resolved[key] = backup
                    decisions[key] = Decision.ADD
                }

                current.bookUrl == backup.bookUrl -> {
                    val local = localByUrl[backup.bookUrl]
                    when {
                        // 备份内重复的同 bookUrl：只保留一份
                        local == null -> decisions[key] = Decision.ADD

                        isLocalNewerOrEqual(local, backup) -> {
                            decisions[key] = Decision.KEEP_LOCAL
                            resolved[key] = mergeMetadata(current, backup)
                        }

                        else -> {
                            decisions[key] = Decision.UPDATE
                            resolved[key] = backup
                        }
                    }
                }

                else -> {
                    // 同作品不同书源版本：书架只留一条；已在本批次新增的仍算 ADD（只是合并元数据）
                    if (decisions[key] != Decision.ADD) {
                        decisions[key] = Decision.CONFLICT
                    }
                    resolved[key] = mergeMetadata(current, backup)
                }
            }
        }

        val toInsert = ArrayList<Book>()
        val toUpdate = ArrayList<Book>()
        val metadataUpdates = ArrayList<Book>()
        val items = ArrayList<Item>()
        resolved.forEach { (key, book) ->
            val decision = decisions[key] ?: Decision.KEEP_LOCAL
            items.add(Item(decision, book.bookUrl, key))
            when (decision) {
                Decision.ADD -> toInsert.add(book)
                Decision.UPDATE -> toUpdate.add(book)
                Decision.KEEP_LOCAL -> if (localByUrl.containsKey(book.bookUrl)) {
                    metadataUpdates.add(book)
                } else {
                    // 兜底：既非新增也非本地命中（理论不可达），按新增处理避免丢书
                    toInsert.add(book)
                }

                Decision.CONFLICT -> if (localByUrl.containsKey(book.bookUrl)) {
                    metadataUpdates.add(book)
                }
            }
        }
        return Plan(toInsert, toUpdate, metadataUpdates, items)
    }

    /**
     * 只补元数据、不动阅读进度：章节数取大、最新章取备份、空字段回填。
     */
    fun mergeMetadata(local: Book, backup: Book): Book {
        return local.copy(
            latestChapterTitle = if (backup.totalChapterNum > local.totalChapterNum) {
                backup.latestChapterTitle
            } else {
                local.latestChapterTitle ?: backup.latestChapterTitle
            },
            latestChapterTime = maxOf(local.latestChapterTime, backup.latestChapterTime),
            lastCheckCount = maxOf(local.lastCheckCount, backup.lastCheckCount),
            totalChapterNum = maxOf(local.totalChapterNum, backup.totalChapterNum),
            intro = local.intro?.takeIf { it.isNotBlank() } ?: backup.intro,
            coverUrl = local.coverUrl?.takeIf { it.isNotBlank() } ?: backup.coverUrl,
            kind = local.kind?.takeIf { it.isNotBlank() } ?: backup.kind,
            customTag = local.customTag?.takeIf { it.isNotBlank() } ?: backup.customTag,
            canUpdate = local.canUpdate || backup.canUpdate
        )
    }

    /** 本地进度「不旧于」备份 ⇒ 保留本地（同进度也保留，避免无意义覆盖）。 */
    private fun isLocalNewerOrEqual(local: Book, backup: Book): Boolean {
        return when {
            local.durChapterTime != backup.durChapterTime ->
                local.durChapterTime > backup.durChapterTime

            else -> local.durChapterIndex >= backup.durChapterIndex
        }
    }

    private fun workKey(book: Book): String {
        val name = book.name.trim().lowercase()
        val author = book.author.trim().lowercase()
        return "$name\u0001$author"
    }
}

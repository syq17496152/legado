package io.legado.app.help.config

/**
 * 字体包导入计划（纯逻辑，无 Android 依赖）。
 *
 * 输入「包内字体」与「目标目录已有字体」，产出每个文件的处置：
 * - [Kind.ADD]：新增（目标无同名）
 * - [Kind.SKIP_SAME]：同名且内容哈希一致（幂等，不复制）
 * - [Kind.RENAME]：同名但内容不同，自动改名 `name-1.ext`
 * - [Kind.REJECT]：格式不支持 / 超大 / 超出配额
 *
 * 目标目录是扁平的 `externalFiles/font/`（与阅读配置、备份恢复共用），因此命名冲突必须在此裁决。
 */
object FontPackPlan {

    enum class Kind { ADD, SKIP_SAME, RENAME, REJECT }

    data class Incoming(
        val fileName: String,
        val sizeBytes: Long,
        val sha256: String
    )

    data class Existing(
        val fileName: String,
        val sha256: String?
    )

    data class Item(
        val incoming: Incoming,
        val targetName: String,
        val kind: Kind,
        val reason: String = ""
    )

    data class Plan(val items: List<Item>) {
        val addable: List<Item>
            get() = items.filter { it.kind == Kind.ADD || it.kind == Kind.RENAME }

        val skipped: List<Item>
            get() = items.filter { it.kind == Kind.SKIP_SAME }

        val rejected: List<Item>
            get() = items.filter { it.kind == Kind.REJECT }
    }

    /**
     * 生成导入计划。
     *
     * @param existing 目标目录已有字体（文件名与已知哈希）
     * @param limit 目标目录允许的字体总数上限（默认 [FontQuotaPolicy.PACK_LIMIT]）
     */
    fun build(
        incoming: List<Incoming>,
        existing: List<Existing>,
        limit: Int = FontQuotaPolicy.PACK_LIMIT
    ): Plan {
        val existingByLowerName = existing.associateBy { it.fileName.lowercase() }
        val existingLowerNames = existing.mapTo(hashSetOf()) { it.fileName.lowercase() }
        val plannedNames = hashSetOf<String>()
        val items = arrayListOf<Item>()
        var currentCount = existing.size

        incoming.forEach { font ->
            val lowerName = font.fileName.lowercase()
            when {
                !FontFormatPolicy.isReaderFont(font.fileName) -> {
                    items += Item(font, font.fileName, Kind.REJECT, "不支持的格式")
                    return@forEach
                }
                font.sizeBytes > FontFormatPolicy.MAX_FILE_BYTES -> {
                    items += Item(font, font.fileName, Kind.REJECT, "文件超过 64MB")
                    return@forEach
                }
            }
            val sameName = existingByLowerName[lowerName]
            if (sameName != null && sameName.sha256 != null &&
                sameName.sha256.equals(font.sha256, ignoreCase = true)
            ) {
                items += Item(font, sameName.fileName, Kind.SKIP_SAME, "已存在相同文件")
                return@forEach
            }
            val needRename = sameName != null || lowerName in plannedNames
            if (!needRename && currentCount >= limit) {
                items += Item(font, font.fileName, Kind.REJECT, "超过字体数量上限 $limit")
                return@forEach
            }
            val target = if (needRename) {
                uniqueName(font.fileName, existingLowerNames, plannedNames)
            } else {
                font.fileName
            }
            plannedNames += target.lowercase()
            currentCount++
            items += Item(
                font,
                target,
                if (needRename) Kind.RENAME else Kind.ADD,
                if (needRename) "同名文件内容不同，已重命名" else ""
            )
        }
        return Plan(items)
    }

    /** `name.ext` 冲突时依次尝试 `name-1.ext`、`name-2.ext`… */
    private fun uniqueName(
        fileName: String,
        existingLowerNames: Set<String>,
        plannedNames: Set<String>
    ): String {
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        val suffix = if (ext.isEmpty()) "" else ".$ext"
        for (index in 1..9999) {
            val candidate = "$base-$index$suffix"
            val lower = candidate.lowercase()
            if (lower !in existingLowerNames && lower !in plannedNames) return candidate
        }
        return "$base-${System.currentTimeMillis()}$suffix"
    }
}

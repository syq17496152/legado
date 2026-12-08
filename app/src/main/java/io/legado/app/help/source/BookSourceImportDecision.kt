package io.legado.app.help.source

import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart

/**
 * 书源导入决策（B-8：批量导入不得静默覆盖本机修改）。
 *
 * 口径：
 * - 本地不存在 ⇒ NEW；
 * - 来料 lastUpdateTime 更新 ⇒ UPDATE（默认勾选）；
 * - **本地更新 ⇒ LOCAL_NEWER**（默认不勾选，UI 标「本地较新」，显式勾选仍可覆盖）；
 * - 两侧相等（常见为都是 0）⇒ 退化为可见字段内容比对：相同 SAME、不同 UPDATE。
 *
 * 已知上限：`BookSourcePart` 视图不含规则正文，内容比对只覆盖可见字段；
 * 规则级差异由 lastUpdateTime 维度兜底（源带时间戳时）。升级路径：两侧均为 0 时按需加载全量源比对。
 */
enum class BookSourceImportDecision {
    NEW,
    UPDATE,
    LOCAL_NEWER,
    SAME
}

object BookSourceImportDecisionPolicy {

    fun decide(
        localLastUpdateTime: Long?,
        importedLastUpdateTime: Long,
        contentSame: Boolean
    ): BookSourceImportDecision {
        if (localLastUpdateTime == null) return BookSourceImportDecision.NEW
        return when {
            importedLastUpdateTime > localLastUpdateTime -> BookSourceImportDecision.UPDATE
            localLastUpdateTime > importedLastUpdateTime -> BookSourceImportDecision.LOCAL_NEWER
            contentSame -> BookSourceImportDecision.SAME
            else -> BookSourceImportDecision.UPDATE
        }
    }

    /** 时间戳相等时的可见字段比对（不含规则正文，见类注释的已知上限） */
    fun sameVisibleFields(local: BookSourcePart, imported: BookSource): Boolean =
        local.bookSourceName == imported.bookSourceName &&
            local.bookSourceGroup == imported.bookSourceGroup &&
            local.enabled == imported.enabled &&
            local.enabledExplore == imported.enabledExplore &&
            local.bookSourceType == imported.bookSourceType &&
            local.customOrder == imported.customOrder &&
            local.hasLoginUrl == !imported.loginUrl.isNullOrBlank() &&
            local.hasSearchUrl == (!imported.searchUrl.isNullOrBlank() || !imported.mainJs.isNullOrBlank())
}

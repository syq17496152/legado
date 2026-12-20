package io.legado.app.help.quality

/**
 * R30.1 体检结果批量动作纯函数（无 Android 依赖）：失败筛选与分组名归一。
 */
object QualityBatchActions {

    /** 仅保留所选键中的失败项（「失败→移入回收站」不得误伤可用/可疑源），保持输入顺序 */
    fun failedOnly(selected: Collection<String>, failedKeys: Set<String>): List<String> =
        selected.filter { it in failedKeys }

    /**
     * 分组名归一：去首尾空白；支持英文逗号/中文逗号/顿号分隔并去空段；
     * 空串返回 null（语义 = 清空分组）。
     */
    fun normalizeGroup(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return text.split(',', '，', '、')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(",")
            .ifEmpty { null }
    }
}

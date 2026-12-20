package io.legado.app.help.share

/**
 * R28.7 剪贴板自动识别门控状态（进程内，不写偏好）。
 */
data class ClipboardPromptState(
    val lastKey: String? = null,
    val lastAtMs: Long = 0L,
)

data class ClipboardPromptDecision(
    val shouldPrompt: Boolean,
    val state: ClipboardPromptState,
)

/**
 * R28.7 剪贴板自动识别防骚扰门控（纯函数，无 Android 依赖）。
 *
 * 仅当前台读到可导入的分享载荷（书源 / 订阅源 / 书籍串）时提示；
 * [ShareImportParser.isImportable] 为假（链接/普通文本）恒不提示；
 * 同一内容在 [REPEAT_INTERVAL_MS] 内只提示一次。
 */
object ClipboardShareGate {

    /** 同一内容重复提示的最小间隔（避免多次 onResume 反复弹窗） */
    const val REPEAT_INTERVAL_MS = 5 * 60 * 1000L

    fun decide(
        shared: SharedImport,
        prev: ClipboardPromptState,
        nowMs: Long,
    ): ClipboardPromptDecision {
        if (!ShareImportParser.isImportable(shared)) {
            return ClipboardPromptDecision(false, prev)
        }
        val key = ShareImportParser.dedupeKey(shared)
            ?: return ClipboardPromptDecision(false, prev)
        if (key == prev.lastKey && nowMs - prev.lastAtMs < REPEAT_INTERVAL_MS) {
            return ClipboardPromptDecision(false, prev)
        }
        return ClipboardPromptDecision(
            shouldPrompt = true,
            state = ClipboardPromptState(lastKey = key, lastAtMs = nowMs),
        )
    }
}

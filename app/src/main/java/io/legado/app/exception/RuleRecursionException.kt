package io.legado.app.exception

/**
 * W1-2.7 规则递归保护：`{{}}` 模板 / 内联子规则嵌套超过上限时抛出。
 *
 * 为什么继承 [NoStackTraceException]：递归溢出本身不需要堆栈（截断后的规则串足以定位），
 * 且书源规则可能被高频触发，抓栈会放大开销。
 */
class RuleRecursionException(
    rule: String?,
    limit: Int = MAX_DEPTH,
) : NoStackTraceException(
    "规则递归层级过深（上限 $limit）：${snippet(rule)}"
) {
    companion object {
        /** 与 `RuleRecursionGuard.MAX_DEPTH` 保持一致（异常只用于文案，不做判定） */
        const val MAX_DEPTH = 20

        private const val SNIPPET_MAX = 80

        /** 规则串压缩空白并截断，避免超长规则把日志刷爆 */
        private fun snippet(rule: String?): String {
            val text = rule?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            return if (text.length <= SNIPPET_MAX) text else text.take(SNIPPET_MAX) + "…"
        }
    }
}

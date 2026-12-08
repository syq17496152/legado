package io.legado.app.model.analyzeRule

import io.legado.app.exception.RuleRecursionException

/**
 * W1-2.7：`{{}}` 模板 / 内联子规则嵌套深度护栏（纯 JVM，可单测）。
 *
 * 背景：`SourceRule.makeUpRule` 会为 `{{...}}` 子规则回调 `AnalyzeRule.getString`，
 * 自引用模板（A 的展开结果仍是 `{{A}}`）会无限递归直到 `StackOverflowError` ——
 * JVM 的 SOE 无法可靠捕获（栈已损），进程直接崩。
 *
 * 口径：**实例级**计数 ⇒ 并发解析两本书各自独立，互不加深度；[enter] 用 `try/finally`
 * 保证异常路径也回落，避免一次失败后整实例永久"卡深"。
 *
 * @param maxDepth 允许的最大嵌套层数（含最外层），默认与 [RuleRecursionException.MAX_DEPTH] 一致
 */
class RuleRecursionGuard(private val maxDepth: Int = RuleRecursionException.MAX_DEPTH) {

    private var depth = 0

    /** 当前嵌套深度（诊断/测试用） */
    fun currentDepth(): Int = depth

    /**
     * 进入一层模板解析：超限抛 [RuleRecursionException]，否则执行 [block] 并回落一层。
     *
     * @param rule 触发进入的规则串（仅用于异常文案，会被截断）
     */
    fun <T> enter(rule: String?, block: () -> T): T {
        if (depth >= maxDepth) throw RuleRecursionException(rule, maxDepth)
        depth++
        try {
            return block()
        } finally {
            depth--
        }
    }
}

/**
 * W1-2.7：单次解析的 JS 墙钟预算（纯函数，可注入时间以便单测）。
 *
 * 口径来自设计：**超时只拒绝新调用，不承诺强杀正在执行的脚本**（Rhino 不可中断）。
 * 因此这里只判"是否已超预算"，由调用方在每次 `evalJS` 入口检查。
 */
object JsWallClockPolicy {

    /** 预算 30s：单次解析里累计 JS 耗时超过该值即视为异常书源 */
    const val BUDGET_MS = 30_000L

    /** 起点未记录（<=0）时视为未开始，不判超时 */
    fun isExhausted(startMs: Long, nowMs: Long): Boolean =
        startMs > 0L && nowMs - startMs > BUDGET_MS
}

package io.legado.app.model.jsSource

import androidx.collection.LruCache
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import org.mozilla.javascript.Parser
import org.mozilla.javascript.ast.FunctionNode
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.VariableInitializer

/**
 * 单文件 JS 源的**顶层函数能力探测**（AST 静态分析，不执行脚本）。
 *
 * 为什么需要：段评入口、事件回调、多线路分流都要先回答「脚本有没有这个函数」。
 * 运行时 eval 探测会带来启动开销与副作用（脚本顶层可能有网络/状态写入），
 * 因此复用 [JsSourceConfig.stampLastUpdateTime] 已在使用的 Rhino `Parser` 做静态提取。
 *
 * 缓存键 = 源 URL + 脚本长度 + 脚本 hash；脚本一变即失效。
 */
object JsSourceFunctionProbe {

    private val cache = LruCache<String, Set<String>>(32)

    /** 该源脚本是否定义了顶层函数 [name]。 */
    fun hasFunction(source: BaseSource, name: String): Boolean {
        val script = scriptOf(source) ?: return false
        return topLevelFunctions(source.getKey(), script).contains(name)
    }

    /** 该源脚本的全部顶层函数名（调试/校验复用）。 */
    fun functionNames(source: BaseSource): Set<String> {
        val script = scriptOf(source) ?: return emptySet()
        return topLevelFunctions(source.getKey(), script)
    }

    private fun scriptOf(source: BaseSource): String? = when (source) {
        is BookSource -> source.mainJs
        is RssSource -> source.mainJs
        else -> null
    }?.takeIf { it.isNotBlank() }

    private fun topLevelFunctions(sourceKey: String, script: String): Set<String> {
        val cacheKey = "$sourceKey#${script.length}#${script.hashCode()}"
        cache[cacheKey]?.let { return it }
        return extractTopLevelFunctions(script).also { cache.put(cacheKey, it) }
    }

    internal fun extractTopLevelFunctions(script: String): Set<String> {
        val names = LinkedHashSet<String>()
        runCatching {
            Parser().parse(script, null, 1).visit { node ->
                when (node) {
                    is FunctionNode -> {
                        // 只认顶层函数声明：function articles(...) {}
                        if (isTopLevelFunction(node)) {
                            functionNameOf(node)?.let(names::add)
                        }
                    }
                    is VariableInitializer -> {
                        // 兼容 const articles = function () {} / 箭头函数
                        val target = node.target as? Name
                        val initializer = node.initializer
                        val isFunction = initializer is FunctionNode ||
                            initializer?.javaClass?.simpleName == "ArrowFunction"
                        if (target != null && isFunction) names.add(target.identifier)
                    }
                }
                true
            }
        }
        return names
    }

    /**
     * 顶层判定用 parent 链而非 `enclosingFunction`：
     * Rhino 的 `enclosingFunction` 在 Kotlin 侧存在交叉类型歧义，parent 链是纯 AST 结构、无歧义。
     */
    private fun isTopLevelFunction(node: FunctionNode): Boolean {
        var parent = node.parent
        while (parent != null) {
            if (parent is FunctionNode) return false
            parent = parent.parent
        }
        return true
    }

    /**
     * 反射取函数名：Rhino 1.8.1 的 `getFunctionName()` 在 Kotlin 侧被推断为交叉类型
     * （`AstNode & String`），直接属性访问/toString 会拿到 AST 源码文本 ⇒ 必须走反射拿 String 值。
     */
    private fun functionNameOf(node: FunctionNode): String? {
        val cls = node.javaClass
        for (methodName in arrayOf("getFunctionName", "getName")) {
            val value = runCatching { cls.getMethod(methodName).invoke(node) }.getOrNull()
            if (value is String && value.isNotBlank()) return value
        }
        return null
    }
}

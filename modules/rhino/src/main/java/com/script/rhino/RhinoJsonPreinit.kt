package com.script.rhino

import org.mozilla.javascript.ScriptableObject

/**
 * T1-05：Rhino 标准对象中的 `JSON` 预初始化。
 *
 * Rhino 的 `JSON` 对象在共享 scope 上是**惰性注册**的：多个脚本线程首次同时访问 `JSON.*`
 * 时会并发触发注册（冷启动 + 书源脚本并发执行时最易命中）。
 *
 * 处理：在 `initStandardObjects()` 之后立刻强制取一次属性，使注册在单线程内完成。
 * **失败必须吞掉**：预求值异常绝不能导致 scope 初始化失败（书籍/书源主链依赖该 scope）。
 */
object RhinoJsonPreinit {

    fun ensureJson(scope: ScriptableObject) {
        kotlin.runCatching { ScriptableObject.getProperty(scope, "JSON") }
    }
}

package io.legado.app.model

import com.google.gson.JsonParser
import com.script.ScriptBindings
import io.legado.app.utils.isJsonObject

/**
 * W2-3.1（R-FORK-04）：自动任务**任务级续跑断点**协议。
 *
 * 已有能力是「规则级续跑」：跳过的规则不更新 `lastRunAt`，下一轮仍会到期。缺的是
 * **规则内部批次进度** —— 脚本分多批处理时，被单轮预算（150s）截断后只能从头再来。
 *
 * 协议（脚本侧）：
 * ```js
 * var from = (typeof __taskCheckpoint !== 'undefined') ? __taskCheckpoint : ""
 * // …从 from 继续处理…
 * JSON.stringify({ checkpoint: nextCursor })   // 保存；返回空串 / null 表示已完成并清除
 * ```
 *
 * 约束：
 * - `__taskCheckpoint` **只在有断点时注入**（`null` / 空白串不注入）⇒ 老规则脚本看到的全局
 *   变量与改造前完全一致（脚本必须用 `typeof` 判断，禁止直接引用未定义变量）。
 * - Rhino 无法被安全中断，本协议只承诺「下次从断点继续」，不承诺「中途暂停」。
 */
object AutoTaskCheckpoint {

    /** 注入脚本的全局变量名。 */
    const val BINDING_NAME = "__taskCheckpoint"

    /** 返回值根对象上的断点键（大小写不敏感，与 `AutoTaskProtocol` 一致）。 */
    const val JSON_KEY = "checkpoint"

    /**
     * 断点落库上限。断点是「游标」，不应塞业务数据；超限截断避免单行无限膨胀。
     */
    const val MAX_LENGTH = 8192

    /**
     * 脚本返回值中的断点更新。
     *
     * @param present 根对象是否带 [JSON_KEY]；`false` ⇒ 保持库中原值
     * @param value 新断点；`null` ⇒ 清除（脚本报告已完成）
     */
    data class Update(val present: Boolean, val value: String?) {
        companion object {
            val NONE = Update(present = false, value = null)
        }
    }

    /** 应注入脚本的断点值；`null` 表示不注入（无断点或空白串）。 */
    fun bindingValue(checkpoint: String?): String? = checkpoint?.takeIf { it.isNotBlank() }

    /** 把断点注入脚本绑定；无断点时**不写入**任何键（保证老脚本零变化）。 */
    fun bind(bindings: ScriptBindings, checkpoint: String?) {
        val value = bindingValue(checkpoint) ?: return
        bindings[BINDING_NAME] = value
    }

    /**
     * 从脚本返回值解析断点更新。
     *
     * 支持三种返回形态（与 `AutoTaskProtocol` 同款兼容）：
     * 1. JSON 字符串（根为对象）—— 用 `JsonObject.has` 判定，**显式 `null` 也算带了键**；
     * 2. Rhino `NativeObject` / Kotlin `Map`（先做 JSON 兼容化，剔除 `__proto__`）；
     * 3. 其它类型（数组 / 标量）⇒ 无断点语义。
     */
    fun parseUpdate(result: Any?): Update = when (result) {
        null -> Update.NONE
        is String -> parseFromJsonText(result)
        else -> parseFromValue(result)
    }

    private fun parseFromJsonText(text: String): Update {
        val trimmed = text.trim()
        if (!trimmed.isJsonObject()) return Update.NONE
        val obj = runCatching { JsonParser.parseString(trimmed).asJsonObject }.getOrNull()
            ?: return Update.NONE
        val key = obj.keySet().firstOrNull { it.equals(JSON_KEY, ignoreCase = true) }
            ?: return Update.NONE
        val element = obj.get(key)
        // 显式 null 与空白串同义：清除断点
        val raw = if (element == null || element.isJsonNull) null else {
            if (element.isJsonPrimitive) element.asString else element.toString()
        }
        return Update(present = true, value = normalize(raw))
    }

    private fun parseFromValue(result: Any?): Update {
        val compatible = runCatching { toJsonCompatible(result) }.getOrNull()
        if (compatible !is Map<*, *>) return Update.NONE
        val entry = compatible.entries.firstOrNull {
            it.key?.toString()?.equals(JSON_KEY, ignoreCase = true) == true
        } ?: return Update.NONE
        return Update(present = true, value = normalize(entry.value?.toString()))
    }

    private fun normalize(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_LENGTH)
}

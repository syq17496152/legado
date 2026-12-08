package io.legado.app.help.ai

import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName

/**
 * W4-5.6（R-NS-05）校对 diff 的构建与叠加 —— **纯函数，可纯 JVM 单测**。
 *
 * 存储格式（紧凑 JSON，字段名用短名 + `@SerializedName` 固定，避免 R8 改名破坏旧记录）：
 * ```
 * {"v":1,"h":[{"s":12,"e":15,"t":"。"}]}
 * ```
 * `s/e` 是**原正文**（校对基准）里的半开区间字符偏移，`t` 是该区间替换后的文本。
 *
 * 构建策略（体积优先，始终无损）：
 * 1. 段落数相同 ⇒ 逐行比对，每行只保留「公共前后缀之外」的改动区间（一次替换通常只剩 1~3 字符）；
 * 2. 段落数变化（增/删段）⇒ 退化为全文公共前后缀之间的单段替换（可能较大，但保证可还原）。
 *
 * 叠加是**失败安全**的：JSON 损坏 / 版本未知 / 越界 / 区间重叠/乱序 ⇒ 原样返回原文，
 * 宁可没有校对层，也不能显示错位的正文。
 */
object ProofreadOverlay {

    /** 当前格式版本；读取到未知版本一律视为不可用（回退原文） */
    const val FORMAT_VERSION = 1

    /** 紧凑实例：`GSON` 全局实例开了 prettyPrinting，会把 diff 体积放大数倍 */
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    /** 单段替换：[start, end) 用 [text] 覆盖 */
    data class Hunk(
        @SerializedName("s") val start: Int = 0,
        @SerializedName("e") val end: Int = 0,
        @SerializedName("t") val text: String = ""
    )

    /**
     * JSON 载体。用**数组**而非 `List` 持有 hunks：R8 可能剥离集合字段的泛型签名，
     * 那会让 Gson 反序列化出 `LinkedTreeMap`（G-04 事故口径），数组没有这个问题。
     */
    private data class Payload(
        @SerializedName("v") val version: Int = FORMAT_VERSION,
        @SerializedName("h") val hunks: Array<Hunk> = emptyArray()
    )

    /** 生成 `original → revised` 的增量 JSON（相同正文返回空 hunks 的 JSON）。 */
    fun buildDiffJson(original: String, revised: String): String {
        val hunks = buildHunks(original, revised)
        return gson.toJson(Payload(FORMAT_VERSION, hunks.toTypedArray()))
    }

    /** 解析 diff；格式不可用返回 null（与「无改动」的空列表区分）。 */
    fun parseHunks(diffJson: String?): List<Hunk>? {
        if (diffJson.isNullOrBlank()) return emptyList()
        val payload = kotlin.runCatching {
            gson.fromJson(diffJson, Payload::class.java)
        }.getOrNull() ?: return null
        if (payload.version != FORMAT_VERSION) return null
        return payload.hunks.toList()
    }

    /** 把 diff 叠加回原文；任何异常/非法内容都回退原文。 */
    fun apply(original: String, diffJson: String?): String {
        val hunks = parseHunks(diffJson) ?: return original
        if (hunks.isEmpty()) return original
        // 校验：升序、互不重叠、区间在原正文内。任一非法 ⇒ 不做任何替换。
        var lastEnd = 0
        for (hunk in hunks) {
            if (hunk.start < 0 || hunk.end < hunk.start || hunk.end > original.length) return original
            if (hunk.start < lastEnd) return original
            lastEnd = hunk.end
        }
        val sb = StringBuilder(original.length)
        var cursor = 0
        for (hunk in hunks) {
            sb.append(original, cursor, hunk.start)
            sb.append(hunk.text)
            cursor = hunk.end
        }
        sb.append(original, cursor, original.length)
        return sb.toString()
    }

    /**
     * 逐行比对生成 hunks（同段数）或单段替换（段数不同）。
     *
     * `internal` 便于测试直接验证 hunk 语义；外部只用 [buildDiffJson]/[apply]。
     */
    internal fun buildHunks(original: String, revised: String): List<Hunk> {
        if (original == revised) return emptyList()
        val originalLines = original.split('\n')
        val revisedLines = revised.split('\n')
        if (originalLines.size == revisedLines.size) {
            val hunks = ArrayList<Hunk>()
            var lineOffset = 0
            for (index in originalLines.indices) {
                val before = originalLines[index]
                val after = revisedLines[index]
                if (before != after) {
                    hunks.add(trimmedHunk(before, after, lineOffset))
                }
                lineOffset += before.length + 1 // + '\n'
            }
            return hunks
        }
        val prefix = commonPrefixLength(original, revised)
        val suffix = commonSuffixLength(original, revised, prefix)
        return listOf(
            Hunk(
                start = prefix,
                end = original.length - suffix,
                text = revised.substring(prefix, revised.length - suffix)
            )
        )
    }

    /** 把一行的差异收缩到「公共前后缀之外」的区间，尽量减少存储字符数。 */
    private fun trimmedHunk(before: String, after: String, lineOffset: Int): Hunk {
        val prefix = commonPrefixLength(before, after)
        val suffix = commonSuffixLength(before, after, prefix)
        return Hunk(
            start = lineOffset + prefix,
            end = lineOffset + before.length - suffix,
            text = after.substring(prefix, after.length - suffix)
        )
    }

    private fun commonPrefixLength(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var index = 0
        while (index < limit && a[index] == b[index]) index++
        return index
    }

    private fun commonSuffixLength(a: String, b: String, minPrefix: Int): Int {
        val limit = minOf(a.length, b.length) - minPrefix
        var index = 0
        while (index < limit && a[a.length - 1 - index] == b[b.length - 1 - index]) index++
        return index
    }
}

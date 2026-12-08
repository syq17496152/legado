package io.legado.app.help.exoplayer.sr

/**
 * Anime4K GLSL 子集解析器（纯逻辑，无 Android 依赖，可 JVM 单测）。
 *
 * Anime4K 的 `.glsl` 以 mpv user-shader 指令块组织：一个文件包含多个 pass，每个 pass 由
 * `//!` 指令 + 一段实现 `vec4 hook()` 的 GLSL 体组成。本类只解析本项目实际使用的指令子集：
 *
 * - `//!DESC`   描述（忽略）
 * - `//!HOOK`   挂钩点（MAIN / PREKERNEL，本引擎统一按线性链处理，忽略）
 * - `//!BIND`   输入纹理名（可多个）
 * - `//!SAVE`   输出纹理名（缺省视为 MAIN）
 * - `//!WIDTH` / `//!HEIGHT` 输出尺寸表达式（RPN：`NAME.w`/`NAME.h`/数字/`*`/`/`/`+`/`-`）
 * - `//!COMPONENTS` 分量数（本引擎统一 RGBA8，仅记录不改变分配）
 * - `//!WHEN`   条件（本引擎按 SrPolicy 选择链，恒执行，忽略）
 *
 * 解析结果交给 [Anime4KShaderProgram] 生成完整 fragment shader 并做多 pass FBO 渲染。
 */
internal object Anime4KShaderParser {

    /** 单个 pass 的解析结果。 */
    data class Pass(
        val desc: String,
        /** 显式 BIND 的纹理名（保留 HOOKED 原样，由引擎做别名处理）。 */
        val binds: List<String>,
        /** 输出纹理名，缺省 MAIN。 */
        val save: String,
        /** WIDTH 的 RPN token；null 表示缺省继承当前 MAIN 尺寸。 */
        val widthExpr: List<String>?,
        /** HEIGHT 的 RPN token；null 表示缺省继承当前 MAIN 尺寸。 */
        val heightExpr: List<String>?,
        val components: Int,
        /** GLSL 体（含 `#define go_*` 与 `vec4 hook(){...}`）。 */
        val body: String
    )

    private const val DIRECTIVE = "//!"

    /**
     * 解析一个 glsl 文件文本，返回其中所有 pass。
     * MIT 许可头（首个 `//!DESC` 之前的内容）自动忽略。
     */
    fun parse(text: String): List<Pass> {
        val passes = mutableListOf<Pass>()
        var desc = ""
        val binds = mutableListOf<String>()
        var save = "MAIN"
        var widthExpr: List<String>? = null
        var heightExpr: List<String>? = null
        var components = 4
        val body = StringBuilder()
        var started = false

        fun flush() {
            if (!started) return
            passes += Pass(
                desc = desc,
                binds = binds.toList(),
                save = save,
                widthExpr = widthExpr,
                heightExpr = heightExpr,
                components = components,
                body = body.toString().trim()
            )
            desc = ""
            binds.clear()
            save = "MAIN"
            widthExpr = null
            heightExpr = null
            components = 4
            body.setLength(0)
        }

        for (rawLine in text.lineSequence()) {
            val line = rawLine
            if (line.startsWith(DIRECTIVE)) {
                val rest = line.substring(DIRECTIVE.length).trim()
                val key = rest.substringBefore(' ').trim()
                val value = rest.substringAfter(' ', "").trim()
                when (key) {
                    "DESC" -> {
                        // 新的 pass 开始：先结算上一个
                        flush()
                        started = true
                        desc = value
                    }
                    "HOOK" -> { /* 线性链，忽略挂钩点 */ }
                    "BIND" -> if (value.isNotEmpty() && !binds.contains(value)) binds += value
                    "SAVE" -> save = value.ifEmpty { "MAIN" }
                    "WIDTH" -> widthExpr = value.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    "HEIGHT" -> heightExpr = value.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    "COMPONENTS" -> components = value.toIntOrNull() ?: 4
                    "WHEN" -> { /* 忽略条件 */ }
                    else -> { /* 未知指令忽略 */ }
                }
            } else if (started) {
                body.appendLine(line)
            }
        }
        flush()
        return passes
    }

    /**
     * RPN 求值输出尺寸。token 形如 `MAIN.w` / `conv2d_tf.h` / `2` / `*`。
     * @param sizeOf 查询纹理名与分量（'w'/'h'）的当前像素尺寸
     */
    fun evalSize(tokens: List<String>, sizeOf: (name: String, comp: Char) -> Int): Int {
        val stack = ArrayDeque<Float>()
        for (tok in tokens) {
            when (tok) {
                "*", "/", "+", "-" -> {
                    if (stack.size < 2) return 0
                    val b = stack.removeLast()
                    val a = stack.removeLast()
                    stack.addLast(
                        when (tok) {
                            "*" -> a * b
                            "/" -> if (b == 0f) 0f else a / b
                            "+" -> a + b
                            else -> a - b
                        }
                    )
                }
                else -> {
                    if (tok.endsWith(".w") || tok.endsWith(".h")) {
                        val name = tok.substringBeforeLast('.')
                        val comp = tok.last()
                        stack.addLast(sizeOf(name, comp).toFloat())
                    } else {
                        val num = tok.toFloatOrNull() ?: return 0
                        stack.addLast(num)
                    }
                }
            }
        }
        return stack.removeLastOrNull()?.toInt()?.coerceAtLeast(1) ?: 0
    }
}

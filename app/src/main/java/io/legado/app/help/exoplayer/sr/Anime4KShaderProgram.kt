package io.legado.app.help.exoplayer.sr

import android.content.Context
import android.opengl.GLES30
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import io.legado.app.constant.AppLog

/**
 * Anime4K 多 pass 渲染程序（P1 核心）。
 *
 * 设计要点（见 design.md §14.6 / §14.9 B-01）：
 * - **一个 GlEffect = 一个本程序**（media3 GlEffect 是单输入模型，不能一个 pass 一个 effect）；
 * - 本程序内部由 [Anime4KShaderParser] 把 vendor 的档位 GLSL 拆成多个 pass，各自编译为独立 program，
 *   逐 pass 渲染到自有 FBO 纹理，最后一遍把结果按 [targetWidth]×[targetHeight] 画到框架已绑定的输出 FBO；
 * - [configure] 返回放大后的输出 [Size]，因此 Anime4K 真正产出 2x 像素（而非被 media3 降采样）；
 * - 采样宏 `NAME_tex/NAME_texOff/NAME_pos/NAME_pt` 与 mpv user-shader 语义对齐，
 *   `NAME_pos = gl_FragCoord / 输出尺寸`，Depth-to-Space 依赖此定义。
 *
 * 线程：configure/drawFrame/release 均由 media3 GL 线程调用；本类不做跨线程状态。
 */
@OptIn(UnstableApi::class)
internal class Anime4KShaderProgram(
    private val chainTexts: List<String>,
    private val targetWidth: Int,
    private val targetHeight: Int
) : BaseGlShaderProgram(false, 1) {

    private data class Tex(val texId: Int, val fboId: Int, val w: Int, val h: Int)

    /** 单个采样器在某 pass 中的实际来源（-1 表示框架输入纹理）。 */
    private data class SourceRef(val producer: Int, val w: Int, val h: Int)

    private class PassGpu(
        val program: Int,
        val outSizeLoc: Int,
        val rawLoc: Map<String, Int>,
        val sizeLoc: Map<String, Int>,
        val bindings: Map<String, SourceRef>,
        val passW: Int,
        val passH: Int
    )

    private var vertexShader = 0
    private var blitProgram = 0
    private var blitTexLoc = -1
    private var blitOutLoc = -1
    private var vao = 0

    private var builtInputW = -1
    private var builtInputH = -1
    private var passGpus: List<PassGpu> = emptyList()
    private val textures = mutableListOf<Tex>()
    private val programs = mutableListOf<Int>()

    private var finalProducer = -1
    private var chainOutW = 0
    private var chainOutH = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        if (inputWidth <= 0 || inputHeight <= 0) {
            throw VideoFrameProcessingException("Anime4K: invalid input size ${inputWidth}x$inputHeight")
        }
        if (inputWidth == builtInputW && inputHeight == builtInputH && passGpus.isNotEmpty()) {
            return Size(targetWidth, targetHeight)
        }
        releaseGl()
        buildGl(inputWidth, inputHeight)
        builtInputW = inputWidth
        builtInputH = inputHeight
        return Size(targetWidth, targetHeight)
    }

    private fun buildGl(inputW: Int, inputH: Int) {
        vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER_SRC)
        buildBlitProgram()

        val passes = chainTexts.flatMap { Anime4KShaderParser.parse(it) }
        if (passes.isEmpty()) { chainOutW = inputW; chainOutH = inputH; finalProducer = -1; return }

        val sizes = mutableMapOf("MAIN" to (inputW to inputH))
        val producer = mutableMapOf("MAIN" to -1)

        fun sizeOf(name: String, comp: Char): Int {
            val s = sizes[name] ?: sizes.getValue("MAIN")
            return if (comp == 'w') s.first else s.second
        }

        val list = ArrayList<PassGpu>(passes.size)
        passes.forEachIndexed { index, pass ->
            val samplerNames = linkedSetOf("MAIN")
            pass.binds.forEach { b -> if (b != "HOOKED" && b != "MAIN") samplerNames += b }

            val bindings = samplerNames.associateWith { name ->
                val p = producer[name] ?: -1
                if (p < 0) {
                    SourceRef(-1, inputW, inputH)
                } else {
                    val s = sizes[name] ?: (inputW to inputH)
                    SourceRef(p, s.first, s.second)
                }
            }

            val outW = pass.widthExpr?.let { expr -> Anime4KShaderParser.evalSize(expr) { n, c -> sizeOf(n, c) } }
                ?: sizes.getValue("MAIN").first
            val outH = pass.heightExpr?.let { expr -> Anime4KShaderParser.evalSize(expr) { n, c -> sizeOf(n, c) } }
                ?: sizes.getValue("MAIN").second
            val safeW = outW.coerceAtLeast(1)
            val safeH = outH.coerceAtLeast(1)

            val fragmentSrc = buildFragmentShader(pass, samplerNames)
            val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
            val program = linkProgram(vertexShader, fs)
            GLES30.glDeleteShader(fs)
            programs += program

            val rawLoc = HashMap<String, Int>()
            val sizeLoc = HashMap<String, Int>()
            samplerNames.forEach { name ->
                rawLoc[name] = GLES30.glGetUniformLocation(program, "${name}_raw")
                sizeLoc[name] = GLES30.glGetUniformLocation(program, "${name}_size")
            }
            val outSizeLoc = GLES30.glGetUniformLocation(program, "u_outSize")

            val tex = createTexture(safeW, safeH)
            textures += tex

            sizes[pass.save] = safeW to safeH
            producer[pass.save] = index

            list += PassGpu(program, outSizeLoc, rawLoc, sizeLoc, bindings, safeW, safeH)
        }

        passGpus = list
        finalProducer = producer["MAIN"] ?: -1
        val fs = sizes.getValue("MAIN")
        chainOutW = fs.first
        chainOutH = fs.second
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        if (passGpus.isEmpty()) return
        val prevFbo = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        GLES30.glBindVertexArray(vao)

        passGpus.forEachIndexed { index, pg ->
            val target = textures[index]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target.fboId)
            GLES30.glViewport(0, 0, pg.passW, pg.passH)
            GLES30.glUseProgram(pg.program)
            if (pg.outSizeLoc >= 0) {
                GLES30.glUniform2f(pg.outSizeLoc, pg.passW.toFloat(), pg.passH.toFloat())
            }
            var unit = 0
            pg.bindings.forEach { (name, ref) ->
                val texId = if (ref.producer < 0) inputTexId else textures[ref.producer].texId
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
                val rawLoc = pg.rawLoc[name] ?: -1
                if (rawLoc >= 0) GLES30.glUniform1i(rawLoc, unit)
                val sizeLoc = pg.sizeLoc[name] ?: -1
                if (sizeLoc >= 0) GLES30.glUniform2f(sizeLoc, ref.w.toFloat(), ref.h.toFloat())
                unit++
            }
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }

        // 最终把链结果按目标尺寸画到框架输出 FBO
        val outTex = if (finalProducer >= 0) textures[finalProducer].texId else inputTexId
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, prevFbo[0])
        GLES30.glViewport(0, 0, targetWidth, targetHeight)
        GLES30.glUseProgram(blitProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outTex)
        GLES30.glUniform1i(blitTexLoc, 0)
        if (blitOutLoc >= 0) {
            GLES30.glUniform2f(blitOutLoc, targetWidth.toFloat(), targetHeight.toFloat())
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glBindVertexArray(0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        val err = GLES30.glGetError()
        if (err != GLES30.GL_NO_ERROR) {
            AppLog.put("Anime4K: drawFrame glError=$err chain=${chainOutW}x$chainOutH")
        }
    }

    override fun release() {
        releaseGl()
        super.release()
    }

    private fun releaseGl() {
        textures.forEach { t ->
            GLES30.glDeleteFramebuffers(1, intArrayOf(t.fboId), 0)
            GLES30.glDeleteTextures(1, intArrayOf(t.texId), 0)
        }
        textures.clear()
        programs.forEach { GLES30.glDeleteProgram(it) }
        programs.clear()
        passGpus = emptyList()
        if (vertexShader != 0) { GLES30.glDeleteShader(vertexShader); vertexShader = 0 }
        if (blitProgram != 0) { GLES30.glDeleteProgram(blitProgram); blitProgram = 0 }
        if (vao != 0) { GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0); vao = 0 }
        builtInputW = -1
        builtInputH = -1
        finalProducer = -1
    }

    private fun buildBlitProgram() {
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, BLIT_FRAGMENT_SRC)
        blitProgram = linkProgram(vertexShader, fs)
        GLES30.glDeleteShader(fs)
        blitTexLoc = GLES30.glGetUniformLocation(blitProgram, "u_tex")
        blitOutLoc = GLES30.glGetUniformLocation(blitProgram, "u_outSize")
        if (vao == 0) {
            val arr = IntArray(1)
            GLES30.glGenVertexArrays(1, arr, 0)
            vao = arr[0]
        }
    }

    private fun createTexture(w: Int, h: Int): Tex {
        val texArr = IntArray(1)
        GLES30.glGenTextures(1, texArr, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texArr[0])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val fboArr = IntArray(1)
        GLES30.glGenFramebuffers(1, fboArr, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboArr[0])
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, texArr[0], 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            AppLog.put("Anime4K: FBO incomplete status=$status ${w}x$h")
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return Tex(texArr[0], fboArr[0], w, h)
    }

    private fun buildFragmentShader(pass: Anime4KShaderParser.Pass, samplerNames: Set<String>): String {
        val sb = StringBuilder(4096)
        sb.append("#version 300 es\n")
        sb.append("precision highp float;\n")
        sb.append("out vec4 fragColor;\n")
        sb.append("uniform vec2 u_outSize;\n")
        samplerNames.forEach { name ->
            sb.append("uniform sampler2D ").append(name).append("_raw;\n")
            sb.append("uniform vec2 ").append(name).append("_size;\n")
        }
        samplerNames.forEach { name ->
            sb.append("#define ").append(name).append("_pos (gl_FragCoord.xy / u_outSize)\n")
            sb.append("#define ").append(name).append("_pt (1.0 / ").append(name).append("_size)\n")
            sb.append("#define ").append(name).append("_tex(p) texture(").append(name).append("_raw, p)\n")
            sb.append("#define ").append(name)
                .append("_texOff(o) texture(").append(name)
                .append("_raw, ").append(name).append("_pos + ").append(name).append("_pt * (o))\n")
        }
        if (pass.binds.contains("HOOKED")) {
            sb.append("#define HOOKED_pos MAIN_pos\n")
            sb.append("#define HOOKED_pt MAIN_pt\n")
            sb.append("#define HOOKED_tex(p) MAIN_tex(p)\n")
            sb.append("#define HOOKED_texOff(o) MAIN_texOff(o)\n")
        }
        sb.append(pass.body).append('\n')
        sb.append("void main() { fragColor = hook(); }\n")
        return sb.toString()
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw VideoFrameProcessingException("Anime4K shader compile failed: $log")
        }
        return shader
    }

    private fun linkProgram(vs: Int, fs: Int): Int {
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw VideoFrameProcessingException("Anime4K program link failed: $log")
        }
        return program
    }

    companion object {
        /** 无属性全屏四边形：gl_VertexID → NDC，配合 TRIANGLE_STRIP 绘制 4 顶点。 */
        private const val VERTEX_SHADER_SRC = """
            #version 300 es
            void main() {
                float x = float((gl_VertexID & 1) * 2 - 1);
                float y = float(((gl_VertexID >> 1) & 1) * 2 - 1);
                gl_Position = vec4(x, y, 0.0, 1.0);
            }
        """

        private const val BLIT_FRAGMENT_SRC = """
            #version 300 es
            precision highp float;
            uniform sampler2D u_tex;
            uniform vec2 u_outSize;
            out vec4 fragColor;
            void main() {
                fragColor = texture(u_tex, gl_FragCoord.xy / u_outSize);
            }
        """

        /** 读取 vendor 的 Anime4K 档位 GLSL（assets/sr/anime4k，按 fast 缓存，避免重复读盘）。 */
        private val chainCache = HashMap<Boolean, List<String>>()

        fun loadChain(context: Context, fast: Boolean): List<String> {
            chainCache[fast]?.let { return it }
            val files = if (fast) {
                listOf("anime4k_clamp_highlights.glsl", "anime4k_restore_cnn_s.glsl", "anime4k_upscale_cnn_x2_s.glsl")
            } else {
                listOf("anime4k_clamp_highlights.glsl", "anime4k_restore_cnn_m.glsl", "anime4k_upscale_cnn_x2_m.glsl")
            }
            val texts = files.map { name ->
                context.assets.open("sr/anime4k/$name").bufferedReader().use { it.readText() }
            }
            chainCache[fast] = texts
            return texts
        }
    }
}

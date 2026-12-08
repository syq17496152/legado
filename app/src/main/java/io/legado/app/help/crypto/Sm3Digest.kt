package io.legado.app.help.crypto

/**
 * SM3 摘要（GB/T 32905）纯 Kotlin 实现。
 *
 * 为什么不用 hutool：`SmUtil.sm3()` 落到 BouncyCastle 的 `SM3Digest`，
 * 而 `cn.hutool:hutool-crypto` 把 bcprov 声明为 optional（不打进 APK）⇒
 * Android 运行时抛 `NoClassDefFoundError: org/bouncycastle/asn1/gm/GMNamedCurves`，
 * 使 JS 书源「宿主加密优先」整链失效（2026-11-25 MEmu 实证；JVM 单测因测试类路径带 BC 而未暴露）。
 *
 * 行为与 `temp/sd-local/sd/sd-crypto.js` 的 `sm3Fallback` 一致（同一国标算法），
 * 与 `crypto.createHash('sm3')` 的独立实现交叉校验（见 JsCryptoBridgeTest）。
 */
internal object Sm3Digest {

    private const val BLOCK_BYTES = 64
    private const val DIGEST_BYTES = 32

    private val IV = intArrayOf(
        0x7380166f, 0x4914b2b9, 0x172442d7, 0xda8a0600.toInt(),
        0xa96f30bc.toInt(), 0x163138aa, 0xe38dee4d.toInt(), 0xb0fb0e4e.toInt()
    )

    /** 每轮常量 Tj：j < 16 用前者，否则后者。 */
    private const val T_LOW = 0x79cc4519
    private const val T_HIGH = 0x7a879d8a

    fun digest(input: ByteArray): ByteArray {
        val padded = pad(input)
        val v = IV.copyOf()
        val w = IntArray(68)
        val w1 = IntArray(64)

        var offset = 0
        while (offset < padded.size) {
            // 消息扩展：W[0..67]，W1[j] = W[j] ^ W[j+4]
            for (i in 0 until 16) {
                val base = offset + i * 4
                w[i] = ((padded[base].toInt() and 0xFF) shl 24) or
                    ((padded[base + 1].toInt() and 0xFF) shl 16) or
                    ((padded[base + 2].toInt() and 0xFF) shl 8) or
                    (padded[base + 3].toInt() and 0xFF)
            }
            for (j in 16 until 68) {
                w[j] = p1(w[j - 16] xor w[j - 9] xor Integer.rotateLeft(w[j - 3], 15)) xor
                    Integer.rotateLeft(w[j - 13], 7) xor w[j - 6]
            }
            for (j in 0 until 64) {
                w1[j] = w[j] xor w[j + 4]
            }

            var a = v[0]
            var b = v[1]
            var c = v[2]
            var d = v[3]
            var e = v[4]
            var f = v[5]
            var g = v[6]
            var h = v[7]

            for (j in 0 until 64) {
                val t = if (j < 16) T_LOW else T_HIGH
                // Integer.rotateLeft 的距离按 & 31 取值，j 超出 32 时等价于 j % 32
                val ss1 = Integer.rotateLeft(
                    Integer.rotateLeft(a, 12) + e + Integer.rotateLeft(t, j), 7
                )
                val ss2 = ss1 xor Integer.rotateLeft(a, 12)
                val ff = if (j < 16) {
                    a xor b xor c
                } else {
                    (a and b) or (a and c) or (b and c)
                }
                val gg = if (j < 16) {
                    e xor f xor g
                } else {
                    (e and f) or (e.inv() and g)
                }
                val tt1 = ff + d + ss2 + w1[j]
                val tt2 = gg + h + ss1 + w[j]
                d = c
                c = Integer.rotateLeft(b, 9)
                b = a
                a = tt1
                h = g
                g = Integer.rotateLeft(f, 19)
                f = e
                e = p0(tt2)
            }

            v[0] = v[0] xor a
            v[1] = v[1] xor b
            v[2] = v[2] xor c
            v[3] = v[3] xor d
            v[4] = v[4] xor e
            v[5] = v[5] xor f
            v[6] = v[6] xor g
            v[7] = v[7] xor h

            offset += BLOCK_BYTES
        }

        val out = ByteArray(DIGEST_BYTES)
        for (i in 0 until 8) {
            out[i * 4] = (v[i] ushr 24).toByte()
            out[i * 4 + 1] = (v[i] ushr 16).toByte()
            out[i * 4 + 2] = (v[i] ushr 8).toByte()
            out[i * 4 + 3] = v[i].toByte()
        }
        return out
    }

    /** 填充：0x80 + 若干 0 字节 + 64 位大端比特长度。 */
    private fun pad(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8
        val remainder = (input.size + 9) % BLOCK_BYTES
        val zeroBytes = if (remainder == 0) 0 else BLOCK_BYTES - remainder
        val out = ByteArray(input.size + 1 + zeroBytes + 8)
        input.copyInto(out)
        out[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            out[out.size - 1 - i] = (bitLen ushr (8 * i)).toByte()
        }
        return out
    }

    private fun p0(x: Int): Int = x xor Integer.rotateLeft(x, 9) xor Integer.rotateLeft(x, 17)

    private fun p1(x: Int): Int = x xor Integer.rotateLeft(x, 15) xor Integer.rotateLeft(x, 23)
}

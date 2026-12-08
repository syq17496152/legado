package io.legado.app.help.crypto

import cn.hutool.core.codec.Base64
import cn.hutool.core.util.HexUtil
import cn.hutool.crypto.digest.DigestUtil
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * JS 通用密码原语桥（SD-01）。
 *
 * 设计边界：
 * - 只放**通用算法**（摘要/AES/gzip/base64url/varint/Simon），**不含任何上游常量或业务逻辑**；
 * - 不写日志、不持久化，入参/出参都不落盘（密钥安全见 design §4）；
 * - Rhino 侧通过 [io.legado.app.help.JsExtensions] 的同名方法调用。
 *
 * Simon 参数与竞品 `sign/simon.rs` 保持一致：64-bit 分组、128-bit 密钥（4×u64）、72 轮、
 * 自定 z 常量 0x3DC94C3A046D678B。仅实现标准模式（Argus 只用这一种）。
 */
object JsCryptoBridge {

    private const val SIMON_ROUNDS = 72
    private const val SIMON_Z = 0x3DC94C3A046D678BL

    /** JS 入参可能是 String 或 ByteArray（Rhino 会按实际类型传入）。 */
    fun toBytes(input: Any?): ByteArray = when (input) {
        null -> ByteArray(0)
        is ByteArray -> input
        is String -> input.toByteArray(Charsets.UTF_8)
        else -> input.toString().toByteArray(Charsets.UTF_8)
    }

    fun hexDecode(hex: String): ByteArray = requireNotNull(HexUtil.decodeHex(hex)) { "非法 hex 字符串" }

    fun hexEncode(bytes: ByteArray): String = HexUtil.encodeHexStr(bytes)

    fun md5Hex(input: Any?): String = DigestUtil.md5Hex(toBytes(input))

    fun sha512Hex(input: Any?): String = DigestUtil.sha512Hex(toBytes(input))

    // SM3 必须走本项目自实现：hutool 的 SM3 依赖 BouncyCastle（optional，未打进 APK），
    // 运行时抛 NoClassDefFoundError（GMNamedCurves），详见 Sm3Digest 注释。
    fun sm3Bytes(input: Any?): ByteArray = Sm3Digest.digest(toBytes(input))

    fun sm3Hex(input: Any?): String = HexUtil.encodeHexStr(sm3Bytes(input))

    fun aesCbcEncrypt(input: Any?, key: ByteArray, iv: ByteArray, pkcs7: Boolean = true): ByteArray =
        SymmetricCryptoAndroid(cbcTransformation(pkcs7), key).setIv(iv).encrypt(toBytes(input))

    fun aesCbcDecrypt(input: Any?, key: ByteArray, iv: ByteArray, pkcs7: Boolean = true): ByteArray =
        SymmetricCryptoAndroid(cbcTransformation(pkcs7), key).setIv(iv).decrypt(toBytes(input))

    fun aesCtr(input: Any?, key: ByteArray, iv: ByteArray): ByteArray =
        SymmetricCryptoAndroid("AES/CTR/NoPadding", key).setIv(iv).encrypt(toBytes(input))

    fun gzip(input: Any?): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(toBytes(input)) }
        return out.toByteArray()
    }

    fun gunzip(input: Any?): ByteArray =
        GZIPInputStream(ByteArrayInputStream(toBytes(input))).use { it.readBytes() }

    fun randomBytes(n: Int): ByteArray {
        require(n >= 0) { "randomBytes(n) 需要 n >= 0" }
        val bytes = ByteArray(n)
        SecureRandom().nextBytes(bytes)
        return bytes
    }

    /** URL-safe Base64 且去 padding（JWT/签名参数常用形态）。 */
    fun base64UrlNoPad(input: ByteArray): String = Base64.encodeUrlSafe(input).trimEnd('=')

    /** 无符号 LEB128；只接受非负值。 */
    fun varintEncode(value: Long): ByteArray {
        require(value >= 0) { "varint 只支持非负值" }
        var v = value
        val out = ByteArrayOutputStream()
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
        return out.toByteArray()
    }

    fun varintDecode(input: ByteArray): Long {
        var result = 0L
        var shift = 0
        for (b in input) {
            val byte = b.toInt() and 0xFF
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return result
            shift += 7
            require(shift < 64) { "varint 过长" }
        }
        throw IllegalArgumentException("varint 数据被截断")
    }

    fun simonEncrypt(input: Any?, key: ByteArray): ByteArray = simonTransform(toBytes(input), key, true)

    fun simonDecrypt(input: Any?, key: ByteArray): ByteArray = simonTransform(toBytes(input), key, false)

    private fun cbcTransformation(pkcs7: Boolean): String =
        if (pkcs7) "AES/CBC/PKCS5Padding" else "AES/CBC/NoPadding"

    private fun simonTransform(input: ByteArray, key: ByteArray, encrypt: Boolean): ByteArray {
        require(input.size % 16 == 0) { "Simon 只接受 16 字节整数倍分组" }
        require(key.size == 32) { "Simon 需要 128-bit 密钥（32 字节）" }
        val roundKeys = simonKeyExpansion(LongArray(4) { readLeLong(key, it * 8) })
        val out = ByteArray(input.size)
        var offset = 0
        while (offset < input.size) {
            var xi = readLeLong(input, offset)
            var xi1 = readLeLong(input, offset + 8)
            if (encrypt) {
                for (rk in roundKeys) {
                    val tmp = xi1
                    val f = xi1.rotateLeft(1) and xi1.rotateLeft(8)
                    xi1 = xi xor f xor xi1.rotateLeft(2) xor rk
                    xi = tmp
                }
            } else {
                for (i in SIMON_ROUNDS - 1 downTo 0) {
                    val tmp = xi
                    val f = xi.rotateLeft(1) and xi.rotateLeft(8)
                    xi = xi1 xor f xor xi.rotateLeft(2) xor roundKeys[i]
                    xi1 = tmp
                }
            }
            writeLeLong(out, offset, xi)
            writeLeLong(out, offset + 8, xi1)
            offset += 16
        }
        return out
    }

    /** 与 `sign/simon.rs::simon_key_expansion` 逐位对齐。 */
    private fun simonKeyExpansion(k: LongArray): LongArray {
        val key = LongArray(SIMON_ROUNDS)
        key[0] = k[0]
        key[1] = k[1]
        key[2] = k[2]
        key[3] = k[3]
        for (i in 4 until SIMON_ROUNDS) {
            var tmp = key[i - 1].rotateRight(3)
            tmp = tmp xor key[i - 3]
            tmp = tmp xor tmp.rotateRight(1)
            val bit = (SIMON_Z ushr ((i - 4) % 62)) and 1L
            key[i] = key[i - 4].inv() xor tmp xor bit xor 3L
        }
        return key
    }

    private fun readLeLong(bytes: ByteArray, offset: Int): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = v or ((bytes[offset + i].toLong() and 0xFF) shl (8 * i))
        }
        return v
    }

    private fun writeLeLong(bytes: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            bytes[offset + i] = ((value ushr (8 * i)) and 0xFF).toByte()
        }
    }
}

package io.legado.app.help.book.library

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * PBKDF2-HMAC-SHA256（RFC 2898 / PKCS#5）纯 Kotlin 实现。
 *
 * 为什么需要：Android 的 `SecretKeyFactory` 直到 **API 26** 才提供 `PBKDF2WithHmacSHA256`
 * （本仓 minSdk=23），低版本调用会抛 `NoSuchAlgorithmException`，导致云书库加密/解密整体不可用。
 * 这里用全平台都有的 `Mac("HmacSHA256")` 复刻标准算法，输出与系统实现**逐字节一致**
 * （由 `Pbkdf2HmacSha256Test` 用公开测试向量 + 与 JCE 对拍锁定）⇒ 跨设备/跨系统版本的密文可互通。
 */
internal object Pbkdf2HmacSha256 {

    private const val HASH_BYTES = 32

    /**
     * @param password 口令原始字节（调用方按 UTF-8 编码，与 JCE `PBEKeySpec` 口径一致）
     * @param salt 盐值
     * @param iterations 迭代次数（必须 > 0）
     * @param keyBytes 期望派生长度（字节）
     */
    fun derive(password: ByteArray, salt: ByteArray, iterations: Int, keyBytes: Int): ByteArray {
        require(iterations > 0) { "iterations must be positive" }
        require(keyBytes > 0) { "keyBytes must be positive" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val blockCount = (keyBytes + HASH_BYTES - 1) / HASH_BYTES
        val derived = ByteArray(blockCount * HASH_BYTES)
        // 每块输入 = salt ‖ INT_BE32(块序号)
        val block = ByteArray(salt.size + 4)
        salt.copyInto(block)
        for (blockIndex in 1..blockCount) {
            block[salt.size] = (blockIndex ushr 24).toByte()
            block[salt.size + 1] = (blockIndex ushr 16).toByte()
            block[salt.size + 2] = (blockIndex ushr 8).toByte()
            block[salt.size + 3] = blockIndex.toByte()
            // U1 = PRF(P, S ‖ INT(i))；T = U1 xor U2 xor ... （doFinal 会自动重置为初始密钥态）
            mac.update(block)
            var u = mac.doFinal()
            val t = u.copyOf()
            repeat(iterations - 1) {
                mac.update(u)
                u = mac.doFinal()
                for (i in 0 until HASH_BYTES) {
                    t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
                }
            }
            t.copyInto(derived, (blockIndex - 1) * HASH_BYTES)
        }
        return if (derived.size == keyBytes) derived else derived.copyOf(keyBytes)
    }
}

package io.legado.app.model.tv

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 手机 → TV 推送载荷加密（tv-client-20261207 REQ-07 / design-details §2.3）。
 *
 * 位于主源码（`io.legado.app.model.tv`）而非 `app/src/tv`：手机端「TV 频道管理」需要同算法
 * 加密，TV 端需要解密，两端共用同一契约；G-82 判据是 `io/legado/app/tv/`，本文件不属于 TV 专属类。
 *
 * 协议：
 * - 密钥 = HKDF-SHA256(pairCode, salt="legado-tv", info="push/v1") → 32B
 * - 加密 = AES-256-GCM，12B 随机 nonce，128bit tag
 * - AAD  = "requestId|version"（绑定幂等键与协议版本，防重放/降级）
 * - 载荷 = nonce(12B) + ciphertext
 *
 * 纯 JVM 实现（javax.crypto），不依赖 Android SDK，便于单测。
 */
object TvPushCrypto {

    private const val SALT = "legado-tv"
    private const val INFO = "push/v1"
    private const val NONCE_LEN = 12
    private const val TAG_BITS = 128
    private const val KEY_LEN = 32
    private val random = SecureRandom()

    /** HKDF 派生 32B 会话密钥。 */
    fun deriveKey(pairCode: String): ByteArray = hkdf(
        ikm = pairCode.toByteArray(Charsets.UTF_8),
        salt = SALT.toByteArray(Charsets.UTF_8),
        info = INFO.toByteArray(Charsets.UTF_8),
        length = KEY_LEN
    )

    /** 加密；[nonce] 仅测试注入，生产传 null 走 SecureRandom。 */
    fun encrypt(
        pairCode: String,
        requestId: String,
        version: Int,
        plaintext: ByteArray,
        nonce: ByteArray? = null
    ): ByteArray {
        val iv = nonce ?: ByteArray(NONCE_LEN).also { random.nextBytes(it) }
        require(iv.size == NONCE_LEN) { "nonce 必须为 $NONCE_LEN 字节" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(deriveKey(pairCode), "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(aad(requestId, version))
        return iv + cipher.doFinal(plaintext)
    }

    /** 解密；失败抛 [javax.crypto.AEADBadTagException] 等（由上层转为业务错误）。 */
    fun decrypt(
        pairCode: String,
        requestId: String,
        version: Int,
        payload: ByteArray
    ): ByteArray {
        require(payload.size > NONCE_LEN) { "载荷长度不足" }
        val iv = payload.copyOfRange(0, NONCE_LEN)
        val body = payload.copyOfRange(NONCE_LEN, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(deriveKey(pairCode), "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(aad(requestId, version))
        return cipher.doFinal(body)
    }

    /** RFC 5869 HKDF-SHA256（extract + expand）。 */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length > 0 && length <= 255 * 32) { "HKDF 长度非法: $length" }
        val mac = Mac.getInstance("HmacSHA256")
        // extract
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        // expand
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val output = ByteArray(length)
        var filled = 0
        var counter = 1
        var block = ByteArray(0)
        while (filled < length) {
            mac.update(block)
            mac.update(info)
            mac.update(counter.toByte())
            block = mac.doFinal()
            val copyLen = minOf(block.size, length - filled)
            block.copyInto(output, filled, 0, copyLen)
            filled += copyLen
            counter++
        }
        return output
    }

    private fun aad(requestId: String, version: Int): ByteArray =
        "$requestId|$version".toByteArray(Charsets.UTF_8)
}

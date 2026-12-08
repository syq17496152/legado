package io.legado.app.utils

@Suppress("unused")
object Utf8BomUtils {
    private val UTF8_BOM_BYTES = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun removeUTF8BOM(xmlText: String): String {
        // 2026-12-02：编码/解码都显式 UTF-8（原实现两次都依赖平台默认字符集，
        // Android 上虽为 UTF-8，但 JVM 测试与换平台时行为不确定）
        val bytes = xmlText.toByteArray(Charsets.UTF_8)
        if (hasBom(bytes)) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        return xmlText
    }

    fun removeUTF8BOM(bytes: ByteArray): ByteArray {
        if (hasBom(bytes)) {
            val copy = ByteArray(bytes.size - 3)
            System.arraycopy(bytes, 3, copy, 0, bytes.size - 3)
            return copy
        }
        return bytes
    }

    fun hasBom(bytes: ByteArray): Boolean {
        // 2026-12-02：`> 3` 会把「恰好 3 字节的纯 BOM」判成无 BOM（边界缺陷，已被
        // Utf8BomUtilsTest 锁定）⇒ 必须 `>= 3`。
        return (bytes.size >= 3
                && bytes[0] == UTF8_BOM_BYTES[0]
                && bytes[1] == UTF8_BOM_BYTES[1]
                && bytes[2] == UTF8_BOM_BYTES[2])
    }
}
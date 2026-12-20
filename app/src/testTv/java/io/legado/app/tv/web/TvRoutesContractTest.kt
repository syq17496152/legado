package io.legado.app.tv.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TvRoutes 结构契约测试（G-01 配对）。
 *
 * 端点依赖 Android 运行时不可实例化；守护：5 条路由、加密解密、幂等、无 runBlocking。
 */
class TvRoutesContractTest {

    private val source: String by lazy {
        File("src/tv/java/io/legado/app/tv/web/TvRoutes.kt").readText()
    }

    @Test
    fun `必须声明五个端点`() {
        listOf(
            "\"/tv/pair/new\"",
            "\"/tv/pair\"",
            "\"/tv/channels/get\"",
            "\"/tv/push\"",
            "\"/tv/diag/export\""
        ).forEach { path ->
            assertTrue("缺少端点 $path", source.contains(path))
        }
        // Phase 7.2：手机输入三端点（HTTP 回退）也必须注册
        listOf(
            "\"/tv/search/session\"",
            "\"/tv/search/submit\"",
            "\"/tv/search/poll\""
        ).forEach { path ->
            assertTrue("缺少手机输入端点 $path", source.contains(path))
        }
        assertEquals(8, Regex("ApiRoute\\(Method\\.").findAll(source).count())
    }

    @Test
    fun `推送必须加密且幂等`() {
        assertTrue("必须调用 TvPushCrypto.decrypt", source.contains("TvPushCrypto.decrypt("))
        assertTrue("必须做 requestId 幂等", source.contains("dedup.firstSeen("))
        assertTrue("必须校验协议版本", source.contains("TvPushProtocol.VERSION"))
    }

    @Test
    fun `不得使用 runBlocking`() {
        assertFalse("Kernel/REST 层禁止 runBlocking（G-22）", source.contains("runBlocking"))
    }
}

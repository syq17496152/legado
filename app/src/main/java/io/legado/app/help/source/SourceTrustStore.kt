package io.legado.app.help.source

import androidx.annotation.Keep
import com.google.gson.reflect.TypeToken
import io.legado.app.constant.AppLog
import io.legado.app.help.config.readTextAfterAtomicRecovery
import io.legado.app.help.config.writeTextAtomically
import io.legado.app.utils.GSON
import splitties.init.appCtx
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * T0-08：订阅信任库（`filesDir/source_trust.json`，免数据库迁移）。
 *
 * 记录「订阅 URL → 用户已确认过的内容指纹」。只在用户确认导入后写入；
 * 自动更新时与当前下载内容的指纹比对（见 [SourceTrustPolicy]），决定静默落库还是重新确认。
 *
 * R8 × Gson 铁律：本类为 Gson 反序列化模型（`Map<String, TrustRecord>`），必须 `@Keep`。
 */
object SourceTrustStore {

    private const val FILE_NAME = "source_trust.json"

    @Keep
    data class TrustRecord(
        val digest: String = "",
        val trustedAt: Long = 0L
    )

    /** 内存快照：URL → 信任记录。 */
    private val records = ConcurrentHashMap<String, TrustRecord>()

    /** 文件读写与内存表更新同锁（调试中多次启动不会读到半写文件）。 */
    private val lock = Any()

    @Volatile
    private var loaded = false

    private fun trustFile(): File = File(appCtx.filesDir, FILE_NAME)

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            records.clear()
            // 读前崩溃恢复：上次原子写停在「target 已挪到 backup」时，直接读会静默得到空信任库
            val text = kotlin.runCatching { trustFile().readTextAfterAtomicRecovery() }.getOrNull()
            if (text != null) {
                kotlin.runCatching {
                    val type = object : TypeToken<Map<String, TrustRecord>>() {}.type
                    val map = GSON.fromJson<Map<String, TrustRecord>>(text, type)
                    if (map != null) records.putAll(map)
                }.onFailure {
                    AppLog.put("订阅信任库读取失败", it)
                }
            }
            loaded = true
        }
    }

    fun digestOf(url: String): String? {
        ensureLoaded()
        return records[url]?.digest
    }

    fun isTrusted(url: String): Boolean {
        ensureLoaded()
        return records.containsKey(url)
    }

    /** 用户已确认导入：记录该 URL 与当时的内容指纹。 */
    fun trust(url: String, digest: String) {
        if (url.isBlank() || digest.isBlank()) return
        ensureLoaded()
        synchronized(lock) {
            records[url] = TrustRecord(digest, System.currentTimeMillis())
            persistLocked()
        }
    }

    /** 是否需要对当前内容再次确认（未确认过 / 摘要缺失 / 内容已变化）。 */
    fun needsConfirm(url: String, digest: String?): Boolean {
        ensureLoaded()
        val record = records[url]
        return SourceTrustPolicy.needsConfirm(record != null, record?.digest, digest)
    }

    private fun persistLocked() {
        kotlin.runCatching {
            // 原子写：旧实现「.tmp + renameTo，失败再直写」在 Windows 上 renameTo 对已存在目标恒失败
            // ⇒ 实际总走非原子直写，进程被杀会清空全部信任记录（订阅自动更新被静默要求重新确认）
            trustFile().writeTextAtomically(GSON.toJson(records))
        }.onFailure {
            AppLog.put("订阅信任库写入失败", it)
        }
    }
}

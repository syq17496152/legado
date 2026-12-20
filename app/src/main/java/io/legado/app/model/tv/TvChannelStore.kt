package io.legado.app.model.tv

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 频道配置持久化（Phase 4.1 / REQ-13/20）。
 *
 * 契约：
 * - 路径 `files/tv/channels.json`（由调用方传入 File，便于单测用临时目录）；
 * - 读取：文件缺失/JSON 损坏/字段缺失 ⇒ 返回清洗后的空配置，不抛异常（损坏回退）；
 * - 写入：先写 `.tmp` 再原子改名，避免半截文件；写入前经 [TvChannelValidator.sanitize]。
 */
class TvChannelStore(
    private val file: File,
    private val gson: Gson = Gson()
) {

    suspend fun load(): TvChannelConfig = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext TvChannelConfig()
        val raw = kotlin.runCatching { file.readText() }.getOrNull() ?: return@withContext TvChannelConfig()
        val parsed = kotlin.runCatching { gson.fromJson(raw, TvChannelConfig::class.java) }.getOrNull()
        TvChannelValidator.sanitize(parsed)
    }

    suspend fun save(config: TvChannelConfig): Boolean = withContext(Dispatchers.IO) {
        // 路径被占用为目录时直接失败：否则 tmp→rename 会「先删空目录成功、再改名成功」，
        // 造成假成功并覆盖用户目录（TvChannelStoreTest「写入失败返回 false」为红线）。
        if (file.isDirectory) return@withContext false
        val cleaned = TvChannelValidator.sanitize(config)
        kotlin.runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(gson.toJson(cleaned))
            if (file.exists()) file.delete()
            val moved = tmp.renameTo(file)
            if (!moved) {
                tmp.delete()
                return@runCatching false
            }
            true
        }.getOrDefault(false)
    }
}

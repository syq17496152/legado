package io.legado.app.help.source

import io.legado.app.data.entities.RssSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/**
 * T1-06：订阅源单对象 JSON 导入解析。
 *
 * 修复前 `isJsonObject()` 分支只认 `$.sourceUrls` 与数组解析：
 * 粘贴单个订阅源对象（`{"sourceUrl": "...", ...}`）时先读不到 `sourceUrls`，
 * 再按数组解析必然抛 `IllegalStateException` ⇒ 单对象导入必失败。
 */
object RssImportParser {

    /**
     * 解析单个订阅源对象。
     *
     * @throws NoStackTraceException 当对象不含 `sourceUrl`（不是订阅源）
     */
    fun parseSingleObject(text: String): RssSource {
        val source = GSON.fromJsonObject<RssSource>(text).getOrNull()
            ?: throw NoStackTraceException("不是订阅源")
        if (source.sourceUrl.isBlank()) {
            throw NoStackTraceException("不是订阅源")
        }
        return source
    }
}

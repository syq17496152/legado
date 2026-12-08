package io.legado.app.web.api

import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/**
 * Web POST 请求体解析（统一「客户端入参错误」语义）。
 *
 * 缺陷背景：`GSON.fromJsonObject(...).getOrThrow()` 对非 JSON 文本抛 `JsonSyntaxException`、
 * 对字面量 `null` 得到 null 后在调用方解引用 NPE；两者都会被 `ErrorContract` 归为
 * `INTERNAL`（HTTP 500），让客户端把「自己发错请求」当成服务端故障。请求体是系统边界，
 * 解析失败应等价于参数非法（`IllegalArgumentException` → 400）。
 */
inline fun <reified T> parseRequestBody(raw: String): T {
    val parsed: T? = GSON.fromJsonObject<T>(raw).getOrNull()
    return parsed ?: throw IllegalArgumentException("请求体不是有效的 JSON 对象")
}

package io.legado.app.model

/**
 * NB-12c/S0：书源导入与校验链的诊断事件 extras 契约。
 *
 * 纯函数集中定义（同 [io.legado.app.model.webBook.WebBookDiag] 口径）：
 * ① 字段名单点维护，避免同一事件在导入/校验/重导入多处漂移；
 * ② 单测断言「禁止字段」不出现 —— 源名称 / URL / 标题 / 订阅说明一律不得进入日志，
 *   源标识只以 `src`（8 位指纹）出现。
 */
object ImportDiag {

    /** 事件 extras 禁止出现的关键字（业务数据/凭据） */
    val FORBIDDEN_KEYWORDS = listOf(
        "name", "url", "title", "summary", "description", "comment", "cookie", "token"
    )

    /** 导入预览汇总：总解析数 / 保留数 / 因"全空配置"剔除数 */
    fun previewExtras(total: Int, kept: Int, ignoredEmpty: Int): Map<String, Any?> = mapOf(
        "total" to total,
        "kept" to kept,
        "ignoredEmpty" to ignoredEmpty
    )

    /** 单个源被过滤（只对被过滤项输出，数量可控）：源指纹 + 评分，不带原因原文（可能含业务描述） */
    fun filteredSourceExtras(sourceHash: String, score: Int): Map<String, Any?> = mapOf(
        "src" to sourceHash,
        "score" to score
    )

    /** 校验完成汇总：导入数 / 过滤数 / 是否断网放行 / 未校验数 */
    fun checkDoneExtras(
        imported: Int,
        filtered: Int,
        networkDown: Boolean,
        unChecked: Int
    ): Map<String, Any?> = mapOf(
        "imported" to imported,
        "filtered" to filtered,
        "networkDown" to networkDown,
        "unchecked" to unChecked
    )
}

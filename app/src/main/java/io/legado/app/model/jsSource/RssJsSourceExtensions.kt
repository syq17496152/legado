package io.legado.app.model.jsSource

import io.legado.app.data.entities.RssSource

/**
 * 单文件 JavaScript 订阅源与声明式 JSON 订阅源共用 [RssSource] 实体。
 *
 * 与书源侧 `BookSource.isJsSource()` 同构：判据只有一个 —— [RssSource.mainJs] 非空。
 * 所有分流点必须使用本判据，禁止各自判断 `mainJs`，避免口径漂移。
 */
fun RssSource.isJsRssSource(): Boolean = !mainJs.isNullOrBlank()

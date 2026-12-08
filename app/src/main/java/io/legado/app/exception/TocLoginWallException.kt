package io.legado.app.exception

/**
 * 目录被登录墙拦截（NB-05a）
 *
 * 与 [TocEmptyException] 同属业务异常，但语义不同：目录为空只是「没取到」，
 * 本异常表示「服务端要求先登录」，上层据此展示书源登录入口而非报解析失败。
 */
class TocLoginWallException(msg: String) : NoStackTraceException(msg)

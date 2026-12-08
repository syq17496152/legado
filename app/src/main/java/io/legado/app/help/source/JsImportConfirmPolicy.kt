package io.legado.app.help.source

import kotlinx.coroutines.CompletableDeferred

/**
 * 单文件 JS 书源导入确认策略（T0-08 残留补齐）。
 *
 * 背景：单文件 JS 书源的 [io.legado.app.model.jsSource.JsSourceConfig.extract] 在**解析阶段**
 * 即执行 Rhino 脚本，等价于「用户尚未确认就运行来料脚本」。本策略把
 * 「是否必须弹确认」「无应答如何归一」收敛为纯函数，供 ViewModel 与对话框共用，防两端口径漂移。
 */
object JsImportConfirmPolicy {

    /** 用户应答超时（5 分钟无操作视为拒绝），防止导入协程永久挂起 */
    const val ANSWER_TIMEOUT_MS = 5 * 60 * 1000L

    /** 空白脚本由解析层另行拒绝，此处只拦截「确有脚本内容」的导入 */
    fun needsConfirm(script: String): Boolean = script.isNotBlank()

    /** 应答归一：只有明确 true 才放行；null（超时/无应答）与 false 一律按拒绝 */
    fun isApproved(answer: Boolean?): Boolean = answer == true
}

/**
 * 一次「执行脚本前确认」请求：ViewModel 发出，UI 应答后唤醒等待方。
 *
 * 只携带脚本长度（供提示体量），**不携带脚本内容**，避免脚本正文进入 UI 状态或日志。
 */
class JsImportConfirmRequest internal constructor(val scriptLength: Int) {

    private val deferred = CompletableDeferred<Boolean>()

    suspend fun await(): Boolean = deferred.await()

    /** 重复应答安全：CompletableDeferred 只接受首次结果 */
    fun answer(approved: Boolean) {
        deferred.complete(approved)
    }
}

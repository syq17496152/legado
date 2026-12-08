package io.legado.app

import io.legado.app.constant.AppLog
import kotlinx.coroutines.CancellationException

/**
 * W4-5.10（F6 / R-NS-27）：启动步骤门禁。
 *
 * 目标：损坏的偏好/本地文件只让**对应步骤**降级，不得拖垮整个启动；且必须在 App 日志里留痕
 * （用户可在「日志」页看到"启动降级：xxx"），而不是静默吞掉。
 *
 * 约定：
 * - 业务异常一律捕获并返回 false（调用方继续后续步骤）；
 * - **协程取消必须原样抛出**（吞取消会破坏结构化并发）；
 * - 记录只写步骤名与异常类型，不写文件内容/偏好值（防敏感数据外泄）。
 */
object AppStartupGuard {

    data class Result(val step: String, val ok: Boolean, val errorType: String? = null)

    fun runStep(
        step: String,
        onError: (String, Throwable) -> Unit = ::logDegraded,
        block: () -> Unit
    ): Result {
        return try {
            block()
            Result(step, ok = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onError(step, e)
            Result(step, ok = false, errorType = e.javaClass.simpleName)
        }
    }

    /** 挂起步骤版本（启动清理里的 `suspend` 调用用这个，语义与 [runStep] 完全一致）。 */
    suspend fun runStepAsync(
        step: String,
        onError: (String, Throwable) -> Unit = ::logDegraded,
        block: suspend () -> Unit
    ): Result {
        return try {
            block()
            Result(step, ok = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            onError(step, e)
            Result(step, ok = false, errorType = e.javaClass.simpleName)
        }
    }

    private fun logDegraded(step: String, e: Throwable) {
        AppLog.put("启动降级：$step 失败（已跳过）\n${e.javaClass.simpleName}: ${e.localizedMessage}")
    }

    /** 汇总一次启动内所有降级步骤（供启动日志一行输出；无降级时返回空串）。 */
    fun describeDegraded(results: List<Result>): String {
        val failed = results.filterNot { it.ok }
        if (failed.isEmpty()) return ""
        return failed.joinToString(prefix = "启动降级步骤：", separator = ", ") { it.step }
    }
}

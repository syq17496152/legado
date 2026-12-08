package io.legado.app

import io.legado.app.constant.AppLog

/**
 * W4-5.10（F6 / R-NS-27）：启动清理链（可注入，便于单测）。
 *
 * 每个清理步骤独立降级：单步失败只跳过该步并留痕，后续步骤继续；最后一行汇总失败步骤名。
 * 抽到独立文件还避免了 `App.kt` 因编排代码膨胀（G-38 单文件 800 行上限）。
 */
internal suspend fun runStartupCleanups(
    ruleBigData: suspend () -> Unit,
    bookCache: suspend () -> Unit,
    ttsSweep: suspend () -> Unit,
    backupCache: suspend () -> Unit,
    readConfigBg: () -> Unit
): List<AppStartupGuard.Result> {
    val results = arrayListOf<AppStartupGuard.Result>()
    results += AppStartupGuard.runStepAsync("ruleBigData.clearInvalid", block = ruleBigData)
    results += AppStartupGuard.runStepAsync("bookCache.clearInvalid", block = bookCache)
    results += AppStartupGuard.runStepAsync("ttsCache.sweep", block = ttsSweep)
    results += AppStartupGuard.runStepAsync("backup.clearCache", block = backupCache)
    results += AppStartupGuard.runStep("readConfig.clearBgCache", block = readConfigBg)
    AppStartupGuard.describeDegraded(results).takeIf { it.isNotEmpty() }?.let {
        AppLog.put(it)
    }
    return results
}

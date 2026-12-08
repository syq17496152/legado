package io.legado.app.service

/**
 * T1-46：导出结果归因（纯函数 ⇒ JVM 可单测）。
 *
 * 「单章失败不中断整批」之后，必须把「成功 N 章 / 失败 M 章」如实汇报，
 * 并且**只有全部章节都失败**才把整本标为失败（否则用户会以为一条坏章毁了一整本）。
 */
internal object ExportOutcome {

    sealed class Result {
        /** 全部章节成功（或没有章节统计） */
        object Success : Result()

        /** 部分成功：ok = 成功章数，failed = 失败章数 */
        data class Partial(val ok: Int, val failed: Int) : Result()

        /** 全部失败：整本按失败处理 */
        data class AllFailed(val failed: Int, val total: Int) : Result()
    }

    fun resolve(total: Int, failed: Int): Result {
        if (failed <= 0) return Result.Success
        // total<=0 说明没统计到章节（理论上不发生）：保守按失败处理，避免静默成功
        if (total <= 0) return Result.AllFailed(failed, 0)
        if (failed >= total) return Result.AllFailed(failed, total)
        return Result.Partial(total - failed, failed)
    }
}

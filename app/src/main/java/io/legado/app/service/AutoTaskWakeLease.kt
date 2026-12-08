package io.legado.app.service

import android.content.Context
import android.os.PowerManager
import io.legado.app.constant.AppLog

/**
 * W2-3.2.2（U-P0-6）：自动任务单轮的**有界 WakeLock**。
 *
 * 为什么需要：短时 FGS 窗口内若 CPU 睡下去，cron 到期的任务会被推迟甚至整轮错过；
 * 但长时间持锁又会显著耗电。⇒ 只在「本轮任务开始 → 结束」之间持 `PARTIAL_WAKE_LOCK`，
 * 且用系统级超时 [MAX_HOLD_MS] 兜底（即使业务侧忘记释放，系统也会到点释放）。
 *
 * 取值：155s —— 必须略大于单轮预算（150s），给收尾（更新通知/释放 taskLock）留余量，
 * 同时低于系统对短时 FGS 的容忍上限。
 */
class AutoTaskWakeLease(context: Context) {

    companion object {
        /** 持锁上限（毫秒）：150s 轮预算 + 5s 收尾余量。 */
        const val MAX_HOLD_MS = 155_000L

        private const val TAG = "Legado:AutoTaskWake"
    }

    private val appContext = context.applicationContext
    private var wakeLock: PowerManager.WakeLock? = null

    /** 申请有界持锁；重复调用幂等（已持有则直接返回）。 */
    fun acquire() {
        if (wakeLock?.isHeld == true) return
        val powerManager = appContext.getSystemService(PowerManager::class.java) ?: return
        val lock = runCatching {
            powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG).apply {
                setReferenceCounted(false)
            }
        }.getOrNull() ?: return
        kotlin.runCatching {
            lock.acquire(MAX_HOLD_MS)
            wakeLock = lock
        }.onFailure {
            AppLog.put("自动任务 WakeLock 申请失败", it)
        }
    }

    /** 释放持锁（未持有/已被系统超时释放时安全空转）。 */
    fun release() {
        val lock = wakeLock ?: return
        wakeLock = null
        kotlin.runCatching {
            if (lock.isHeld) lock.release()
        }.onFailure {
            AppLog.put("自动任务 WakeLock 释放失败", it)
        }
    }
}

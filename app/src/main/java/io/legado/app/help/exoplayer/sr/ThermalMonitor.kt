package io.legado.app.help.exoplayer.sr

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/**
 * 热状态读取（§14.10 B-09）。
 *
 * P1 采用「同步读当前值」：API29+ 用 [PowerManager.getCurrentThermalStatus]，
 * 23~28 用电池温度近似。由 [SrSession] 的 1s ticker 周期轮询，不持有广播接收器，避免泄漏。
 */
object ThermalMonitor {

    fun currentLevel(context: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 0
            return when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> SrPolicy.THERMAL_NORMAL
                PowerManager.THERMAL_STATUS_LIGHT,
                PowerManager.THERMAL_STATUS_MODERATE -> SrPolicy.THERMAL_WARM
                PowerManager.THERMAL_STATUS_SEVERE -> SrPolicy.THERMAL_HOT
                else -> SrPolicy.THERMAL_CRITICAL
            }
        }
        val tempTenthC = try {
            val intent: Intent = context.registerReceiver(
                null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            ) ?: return 0
            intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        } catch (t: Throwable) {
            0
        }
        val tempC = tempTenthC / 10f
        return when {
            tempC < 40f -> SrPolicy.THERMAL_NORMAL
            tempC <= 45f -> SrPolicy.THERMAL_WARM
            else -> SrPolicy.THERMAL_HOT
        }
    }
}

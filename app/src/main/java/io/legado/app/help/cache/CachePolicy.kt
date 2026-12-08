package io.legado.app.help.cache

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import io.legado.app.help.config.AppConfig
import splitties.init.appCtx

/**
 * 自动缓存域（R-SRV-02 策略层）。
 *
 * 三域管线早已存在（文本 [io.legado.app.model.CacheBook]、视频 `VideoCacheKernel`、
 * 音频 `AudioCacheTaskManager`），本文件的职责只是**统一「能不能缓存」的判定**，
 * 不接管任何一条管线的执行、并发与进度。
 *
 * 音频单列：用户可能正在听，低电量不应中断其缓存（与 `Exo2MediaPlayer` 的电量口径一致）。
 */
enum class CacheKind { NOVEL, MANGA, AUDIO }

/**
 * 判定所需的全部环境量（**纯数据**，便于单测构造）。
 *
 * @param isWifi 当前是否在 WiFi/以太网（移动网络为 false）
 * @param isCharging 是否在充电
 * @param batteryPercent 电量百分比；`-1` 表示读取失败（按「不拦」处理）
 * @param wifiOnly 仅 WiFi 自动缓存（用户开关）
 * @param chargingOnly 仅充电时自动缓存（用户开关）
 * @param batteryFloor 低电量阈值（低于等于它在未充电时暂停文本/漫画）
 */
data class CacheEnv(
    val isWifi: Boolean,
    val isCharging: Boolean,
    val batteryPercent: Int,
    val wifiOnly: Boolean,
    val chargingOnly: Boolean,
    val batteryFloor: Int,
) {
    companion object {
        /**
         * 从系统读取真实环境；任一步失败都回落到「不限制」的安全值（宁可缓存，不误拦）。
         */
        fun fromContext(context: Context = appCtx): CacheEnv {
            val connectivity = runCatching {
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            }.getOrNull()
            val capabilities = runCatching {
                connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
            }.getOrNull()
            val isWifi = capabilities != null && (
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                )
            val battery = runCatching {
                context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            }.getOrNull()
            val percent = runCatching {
                battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            }.getOrDefault(-1)
            val charging = runCatching { battery?.isCharging == true }.getOrDefault(false)
            return CacheEnv(
                isWifi = isWifi,
                isCharging = charging,
                batteryPercent = percent,
                wifiOnly = AppConfig.autoCacheWifiOnly,
                chargingOnly = AppConfig.autoCacheChargingOnly,
                batteryFloor = AppConfig.autoCacheBatteryFloor,
            )
        }
    }
}

/** 判定结果：拒绝时携带结构化原因，便于日志与 UI 提示（不抛异常）。 */
sealed interface CacheDecision {
    data object Allow : CacheDecision
    data class Deny(val reason: String) : CacheDecision
}

/**
 * 自动缓存策略（**纯函数**，无状态、不读系统、可脱离 Android 单测）。
 *
 * 判定顺序（先命中先返回，保证原因可解释）：
 * 1. `chargingOnly && !isCharging` → `charging_required`
 * 2. `wifiOnly && !isWifi` → `wifi_required`
 * 3. 非音频 && 未充电 && `0 <= batteryPercent <= batteryFloor` → `battery_low`
 *
 * 默认值刻意保持「不限制」（见 [AppConfig.autoCacheWifiOnly] 等），
 * 即：升级后行为与之前一致，只在用户显式开启或电量过低时才收敛。
 */
object CachePolicy {

    fun shouldRun(kind: CacheKind, env: CacheEnv): CacheDecision {
        if (env.chargingOnly && !env.isCharging) {
            return CacheDecision.Deny("charging_required")
        }
        if (env.wifiOnly && !env.isWifi) {
            return CacheDecision.Deny("wifi_required")
        }
        val floor = env.batteryFloor.coerceIn(0, 100)
        if (kind != CacheKind.AUDIO && !env.isCharging &&
            env.batteryPercent in 0..floor
        ) {
            return CacheDecision.Deny("battery_low")
        }
        return CacheDecision.Allow
    }

    /** 三域同时请求时的放行优先级（数值越大越优先）。 */
    fun priorityOf(kind: CacheKind): Int = when (kind) {
        CacheKind.AUDIO -> 1
        CacheKind.NOVEL -> 2
        CacheKind.MANGA -> 3
    }
}

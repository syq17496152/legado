package io.legado.app.help.exoplayer.sr

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager

/**
 * 设备能力探测（§14.10 B-07）。
 *
 * 不改 `DeviceInfoHelper`（其只有 HIGH/MID）；本探测独立。
 * `maxTextureSize` 在此无法拿到 GL 上下文，按 4096 兜底；实际分配失败会回退原画。
 */
object SrCapabilityDetector {

    @Volatile
    private var cached: SrCapability? = null

    fun detect(context: Context): SrCapability {
        cached?.let { return it }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice ?: false
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val ramMb = (mi.totalMem / (1024L * 1024L)).toInt()
        val glVersion = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0x20000
        val major = glVersion shr 16
        val minor = glVersion and 0xFFFF
        val hasVulkan = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
        )
        val cap = SrCapability(
            glesMajor = major,
            glesMinor = minor,
            maxTextureSize = 4096,
            isLowRam = isLowRam,
            ramMb = ramMb,
            hasVulkan = hasVulkan
        )
        cached = cap
        return cap
    }
}

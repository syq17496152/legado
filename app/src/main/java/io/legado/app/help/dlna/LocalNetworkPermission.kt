package io.legado.app.help.dlna

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 17（API 37）本地网络权限适配（ad-dlna-cast 投屏链路）。
 *
 * 背景（真机铁证 2026-12-05，Redmi / Android 17）：
 *  - Manifest 已声明 `ACCESS_LOCAL_NETWORK`，但此前**没有任何运行时申请逻辑**；
 *  - 投屏发现阶段 `DatagramSocket.send()` 抛 `EPERM (Operation not permitted)`，
 *    SSDP 发不出组播 → 表现为「搜不到电视」；
 *  - 系统 appops 记录 `rejectTime`，确认是用户/系统拒绝了本地网络访问。
 *
 * 因此投屏入口必须在发起发现前检查并请求该权限；低版本系统无此权限，视为已授予。
 */
object LocalNetworkPermission {

    /** 该 SDK 版本是否需要运行时申请（API 37 起引入） */
    fun isRequired(sdkInt: Int): Boolean = sdkInt >= 37

    /** 当前设备是否需要且尚未授予本地网络权限 */
    fun isDenied(context: Context): Boolean {
        if (!isRequired(Build.VERSION.SDK_INT)) return false
        return ContextCompat.checkSelfPermission(
            context,
            DlnaConstants.PERM_ACCESS_LOCAL_NETWORK
        ) != PackageManager.PERMISSION_GRANTED
    }

    /** 是否已具备本地网络访问能力（低版本恒为 true） */
    fun isGranted(context: Context): Boolean = !isDenied(context)
}

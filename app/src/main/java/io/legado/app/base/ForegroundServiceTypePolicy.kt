package io.legado.app.base

import android.content.pm.ServiceInfo
import android.os.Build

/**
 * NB-01：前台服务类型选择策略（纯函数 ⇒ JVM 可单测）。
 *
 * 背景：Android 15（API 35）对 `dataSync` 施加 24h 累计 6h 上限，超出后系统静默停止服务；
 * 常驻型服务（Web/MCP、AI 任务保活）必须改用 `specialUse`，而 API 29~33 无 `specialUse`，仍用 `dataSync`。
 *
 * 独立成 object 而非写在 `BaseService` 里：`BaseService` 继承 `LifecycleService`，纯 JVM 无法实例化，
 * 抽出后可用带期望值的断言锁住「SDK → 类型」映射（G-42 要求行为断言）。
 */
object ForegroundServiceTypePolicy {

    /**
     * @param sdkInt 运行时 SDK（调用方传 `Build.VERSION.SDK_INT`，测试可传任意值）
     * @return 传给 `startForeground(id, notification, type)` 的类型位；API 28 及以下返回 0（旧系统不接受类型）
     */
    fun typeForSdk(sdkInt: Int): Int = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

        sdkInt >= Build.VERSION_CODES.Q ->
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

        else -> 0
    }
}

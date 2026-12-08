package io.legado.app.base

import android.content.Intent
import android.app.Notification
import android.os.Build
import android.os.IBinder
import androidx.annotation.CallSuper
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.utils.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlin.coroutines.CoroutineContext
import android.provider.Settings
import androidx.annotation.RequiresApi

abstract class BaseService : LifecycleService() {

    private val simpleName = this::class.simpleName.toString()
    private var isForeground = false

    fun <T> execute(
        scope: CoroutineScope = lifecycleScope,
        context: CoroutineContext = Dispatchers.IO,
        start: CoroutineStart = CoroutineStart.DEFAULT,
        executeContext: CoroutineContext = Dispatchers.Main,
        semaphore: Semaphore? = null,
        block: suspend CoroutineScope.() -> T
    ) = Coroutine.async(scope, context, start, executeContext, semaphore, block)

    @CallSuper
    override fun onCreate() {
        super.onCreate()
        LifecycleHelp.onServiceCreate(this)
        checkPermission()
    }

    @CallSuper
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LogUtils.d(simpleName) {
            "onStartCommand $intent ${intent?.toUri(0)}"
        }
        if (!isForeground) {
            startForegroundNotification()
            isForeground = true
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * D5（download-manager-optimize）：onTaskRemoved 时是否停止服务。
     * 默认 true 保持既有行为；需要"划掉最近任务后继续工作"的服务（如下载）覆写为 false。
     */
    protected open val stopSelfOnTaskRemoved: Boolean = true

    @CallSuper
    override fun onTaskRemoved(rootIntent: Intent?) {
        LogUtils.d(simpleName, "onTaskRemoved")
        super.onTaskRemoved(rootIntent)
        if (stopSelfOnTaskRemoved) stopSelf()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    @CallSuper
    override fun onDestroy() {
        super.onDestroy()
        LifecycleHelp.onServiceDestroy(this)
    }

    @CallSuper
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        LogUtils.d(simpleName, "onTimeout startId:$startId fgsType:$fgsType")
        stopSelf()
    }

    /**
     * 开启前台服务并发送通知
     */
    open fun startForegroundNotification() {

    }

    /**
     * NB-01：前台服务类型。Android 15 对 `dataSync` 有 24h 累计 6h 上限，
     * 常驻型服务（Web/MCP/AI 保活）改用 `specialUse`；API 29~33 仍用 `dataSync`（低版本无 specialUse）。
     *
     * 命名避开 `foregroundServiceType`：Android 29+ 的 `Service.getForegroundServiceType()` 已存在同签名，
     * 直接声明会同 JVM 签名冲突（编译报 "Inherited platform declarations clash"）。
     */
    protected open val startForegroundType: Int
        get() = ForegroundServiceTypePolicy.typeForSdk(Build.VERSION.SDK_INT)

    /**
     * NB-01：带类型的前台化（Android 14+ 运行时类型必须与 Manifest 声明一致）。
     *
     * 降级链：三参启动失败 ⇒ 回退两参（旧系统/声明匹配时仍可用）⇒ 再失败只记 ERROR，不抛到主线程。
     * 为什么必须兜底：前台化失败会直接抛 `MissingForegroundServiceTypeException`/`SecurityException`，
     * 在 `onStartCommand` 里无人捕获 ⇒ 进程崩溃（比"服务被静默停止"更糟）。
     */
    protected fun startForegroundCompat(
        id: Int,
        notification: Notification,
        type: Int = startForegroundType
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                startForeground(id, notification, type)
                return
            } catch (e: Exception) {
                AppLog.putError("前台服务类型启动失败 type=$type，回退两参", e)
            }
        }
        try {
            startForeground(id, notification)
        } catch (e: Exception) {
            AppLog.putError("前台服务启动失败 id=$id", e)
        }
    }

    /**
     * 检测通知权限和后台权限
     */
    private fun checkPermission() {
        PermissionsCompat.Builder()
            .addPermissions(Permissions.POST_NOTIFICATIONS)
            .rationale(R.string.notification_permission_rationale)
            .onGranted {
                if (lifecycleScope.isActive) {
                    startForegroundNotification()
                }
            }
            .request()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PermissionsCompat.Builder()
                .addPermissions(Permissions.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .rationale(R.string.ignore_battery_permission_rationale)
                .request()
        }
    }
    /**
     * 检测悬浮窗权限
     */
    fun checkFloatPermission() {
        PermissionsCompat.Builder()
            .addPermissions(Permissions.SYSTEM_ALERT_WINDOW)
            .rationale(R.string.float_permission_rationale)
            .request()
    }
}

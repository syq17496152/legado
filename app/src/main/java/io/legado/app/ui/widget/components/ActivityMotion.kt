package io.legado.app.ui.widget.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.annotation.AnimRes
import io.legado.app.R

/**
 * 二期 R3（AD-22）：全站页面转场**唯一入口**。
 *
 * 背景：此前 `startActivity` 调用点分散（约 58 处），各页转场是系统默认；一期只做了
 * 「书架→详情」的封面揭幕。用户要求「全站观感一致」。这里把「进入/退出动画 + 降级」收敛：
 * - 进入：[R.anim.page_enter]（180ms 淡入 + 6dp 上移，token 见 [AppMotion.PAGE_ENTER_MS]）
 * - 退出：[R.anim.page_exit]（120ms 淡出）
 * - 降级：墨水屏 / 减弱视觉效果 ⇒ `overridePendingTransition(0, 0)`（瞬时切换）
 *
 * 调用点无需自己判断降级；`startActivity` / `startActivityForBook` 扩展已接入本入口。
 */
object ActivityMotion {

    /** 纯函数：是否播放页面转场（JVM 可测）。 */
    fun shouldAnimate(reduceVisualEffects: Boolean, eInk: Boolean): Boolean =
        !(reduceVisualEffects || eInk)

    /** 进入动画资源；降级时返回 0（无动画）。 */
    @AnimRes
    fun enterAnimRes(animate: Boolean): Int = if (animate) R.anim.page_enter else 0

    /** 退出动画资源；降级时返回 0（无动画）。 */
    @AnimRes
    fun exitAnimRes(animate: Boolean): Int = if (animate) R.anim.page_exit else 0

    /**
     * 对发起页应用转场（非 Activity 的 Context 直接忽略，例如 Application context）。
     *
     * 注意：必须在 `startActivity` **之后**调用，否则会被系统覆盖。
     */
    fun apply(context: Context) {
        val activity = context as? Activity ?: return
        apply(activity)
    }

    fun apply(activity: Activity) {
        // runCatching：JVM 单测/未 bootstrap 环境不因无障碍开关崩溃，按「不降级」处理
        val animate = runCatching {
            shouldAnimate(
                reduceVisualEffects = io.legado.app.help.config.AppConfig.reduceVisualEffects,
                eInk = io.legado.app.help.config.AppConfig.isEInkMode
            )
        }.getOrDefault(true)
        activity.overridePendingTransition(enterAnimRes(animate), exitAnimRes(animate))
    }

    /**
     * 显式启动 + 转场（供不便走 `startActivity` 扩展的调用点使用）。
     *
     * 常规调用优先用扩展（`Context.startActivity<T>` 等），已自动接入本入口。
     */
    fun start(context: Context, intent: Intent) {
        context.startActivity(intent)
        apply(context)
    }

    /** 显式带结果启动 + 转场；`requestCode` 与 `onActivityResult` 语义不变。 */
    fun startForResult(activity: Activity, intent: Intent, requestCode: Int) {
        activity.startActivityForResult(intent, requestCode)
        apply(activity)
    }
}

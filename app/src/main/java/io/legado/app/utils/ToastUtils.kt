@file:Suppress("unused")

package io.legado.app.utils

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import androidx.fragment.app.Fragment
import io.legado.app.BuildConfig
import io.legado.app.databinding.ViewToastBinding
import io.legado.app.help.accessibility.A11yAnnouncement
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getPrimaryTextColor
import splitties.systemservices.layoutInflater

private var toast: Toast? = null

private var toastLegacy: Toast? = null

/** R25.8 TalkBack 播报节流状态（同文案 1s 内不重复播报） */
private var a11yToastState = A11yAnnouncement.ToastState()

// Android 11 (API 30) 禁止自定义 Toast View，此标志控制是否使用自定义 Toast
private val useCustomToast: Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R

fun Context.toastOnUi(message: Int, duration: Int = Toast.LENGTH_SHORT) {
    toastOnUi(getString(message), duration)
}

@SuppressLint("InflateParams")
@Suppress("DEPRECATION")
fun Context.toastOnUi(message: CharSequence?, duration: Int = Toast.LENGTH_SHORT) {
    // R25.8：同一文案 1s 内连弹不重复播报，避免 TalkBack 刷屏
    val text = message?.toString().orEmpty()
    val (emit, newState) = A11yAnnouncement.toastDecision(
        a11yToastState, text, SystemClock.elapsedRealtime()
    )
    if (!emit) return
    a11yToastState = newState
    runOnUI {
        kotlin.runCatching {
            if (useCustomToast) {
                toast?.cancel()
                toast = Toast(this)
                val isLight = ColorUtils.isColorLight(bottomBackground)
                ViewToastBinding.inflate(layoutInflater).run {
                    toast?.view = root
                    cvToast.setCardBackgroundColor(bottomBackground)
                    tvText.setTextColor(getPrimaryTextColor(isLight))
                    tvText.text = message
                    // R25.8：读屏以 polite 礼貌播报，不打断当前朗读
                    tvText.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                toast?.duration = duration
                toast?.show()
            } else {
                // Android 11+ 降级为系统 Toast
                toastOnUiLegacy(message ?: "", duration)
            }
        }
    }
}

fun Context.toastOnUiLegacy(message: CharSequence, duration: Int = Toast.LENGTH_SHORT) {
    runOnUI {
        kotlin.runCatching {
            if (toastLegacy == null || BuildConfig.BUILD_DEBUG || AppConfig.recordLog) {
                toastLegacy = Toast.makeText(this, message, duration)
            } else {
                toastLegacy?.setText(message)
                toastLegacy?.duration = duration
            }
            toastLegacy?.show()
        }
    }
}

fun Context.longToastOnUi(message: Int) {
    toastOnUi(message, Toast.LENGTH_LONG)
}

fun Context.longToastOnUi(message: CharSequence?) {
    toastOnUi(message, Toast.LENGTH_LONG)
}

fun Context.longToastOnUiLegacy(message: CharSequence) {
    toastOnUiLegacy(message, Toast.LENGTH_LONG)
}

fun Fragment.toastOnUi(message: Int) = requireActivity().toastOnUi(message)

fun Fragment.toastOnUi(message: CharSequence) = requireActivity().toastOnUi(message)

fun Fragment.longToast(message: Int) = requireContext().longToastOnUi(message)

fun Fragment.longToast(message: CharSequence) = requireContext().longToastOnUi(message)

package io.legado.app.ui.widget.compose

import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.app.Dialog
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.DialogFragment
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.dpToPx
import io.legado.app.utils.setBackgroundKeepPadding
import io.legado.app.utils.setLayout
import io.legado.app.utils.windowSize
import splitties.systemservices.windowManager

abstract class ComposeDialogFragment : DialogFragment() {

    protected open val dialogTheme: Int = R.style.Theme_Legado_ComposeDialog_Center
    protected open val dialogWidth: Int = ViewGroup.LayoutParams.MATCH_PARENT
    protected open val dialogHeight: Int = ViewGroup.LayoutParams.WRAP_CONTENT
    protected open val dialogSize: AppDialogSize? = null
    protected open val widthFraction: Float? get() = dialogSize?.widthFraction
    protected open val maxWidthDp: Int? get() = dialogSize?.maxWidthDp
    protected open val dialogGravity: Int = Gravity.CENTER
    protected open val dialogWindowAnimations: Int = R.style.AnimDialogCenter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, if (AppConfig.isEInkMode) 0 else dialogTheme)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return super.onCreateDialog(savedInstanceState).apply {
            (this as? ComponentDialog)?.onBackPressedDispatcher?.addCallback(
                this@ComposeDialogFragment,
                object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        handleDialogBack()
                    }
                }
            )
            setOnKeyListener { _, keyCode, event ->
                keyCode == KeyEvent.KEYCODE_BACK &&
                        event.action == KeyEvent.ACTION_UP &&
                        handleDialogBack()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            val attr = window.attributes
            attr.gravity = dialogGravity
            if (AppConfig.isEInkMode) {
                attr.dimAmount = 0f
                attr.windowAnimations = 0
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            } else {
                attr.windowAnimations = dialogWindowAnimations
                // bugfix-0908 T4：主题"弹框不透明度"(dialogAlpha)<100 时卡片半透明，
                // 以当前窗口 dim 为基线单调上浮补偿可读性（100=零改动，E-Ink 分支不受影响）。
                // 边界：仅覆盖窗口内 AppDialogFrame 弹框，非窗口内嵌面不适用。
                val layoutAlpha = AppConfig.dialogAlpha / 100f
                if (layoutAlpha < 1f) {
                    val baseline = attr.dimAmount.coerceIn(0f, 1f)
                    val compensation = 1f - layoutAlpha
                    attr.dimAmount = (baseline + (1f - baseline) * compensation)
                        .coerceAtLeast(baseline)
                    attr.flags = attr.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
                }
            }
            window.attributes = attr
            window.setBackgroundDrawableResource(R.color.transparent)
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            if (AppConfig.isEInkMode) {
                window.decorView.setBackgroundKeepPadding(R.color.transparent)
            }
            applyBackdropBlur(window)
        }
        if (AppConfig.isEInkMode) {
            applyEInkDialogBorder()
        }
        val fraction = widthFraction
        val maxDp = maxWidthDp
        if (fraction != null || maxDp != null) {
            val dm = requireContext().windowManager.windowSize
            val target = (dm.widthPixels * (fraction ?: 1f)).toInt()
            val maxWidth = maxDp?.dpToPx() ?: target
            dialog?.window?.setLayout(minOf(target, maxWidth), dialogHeight)
        } else {
            setLayout(dialogWidth, dialogHeight)
        }
    }

    /**
     * 返回键拦截钩子（ui-theme-governance-polish P3）：返回 true 表示已消费（如 dirty 确认拦截），
     * 默认 false 全量调用点零感知。按键与手势两条返回路径均汇入 handleDialogBack。
     */
    protected open fun onBackIntercepted(): Boolean = false

    private fun handleDialogBack(): Boolean {
        if (onBackIntercepted()) {
            return true
        }
        if (isCancelable) {
            dismissAllowingStateLoss()
        }
        return true
    }

    /**
     * R6.1（M2 弹层背板）：API 31+ 且未降级时，让弹层背后的页面真正磨砂。
     *
     * 为什么不是 Compose `Modifier.blur`：DialogFragment 是**独立窗口**，`Modifier.blur` 只模糊
     * 本节点绘制的内容（也就是弹框自己），糊不到背后的宿主页面；平台跨窗口模糊由系统合成器完成，
     * 是唯一能磨到底层的路径（`FLAG_BLUR_BEHIND` + `setBackgroundBlurRadius`）。
     *
     * 降级一律**不调用**（视觉与改造前完全一致，仍只有 dim 遮罩）：API < 31 / 墨水屏 /
     * 开启「减弱视觉效果」/ 系统关闭跨窗口模糊（省电模式等）。半径复用
     * [AppGlassBlurDefaults.Overlay]（24dp），与设计规范同一档位，禁止此处另写数值。
     */
    private fun applyBackdropBlur(window: Window) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (AppConfig.isEInkMode) return
        val radiusDp = AppGlassBlurDefaults.Overlay.value
        if (!AppGlassBlurSpec.shouldBlur(Build.VERSION.SDK_INT, AppConfig.reduceVisualEffects, radiusDp)) {
            return
        }
        // 系统侧允许（部分机型省电/低端机默认关闭跨窗口模糊）才设，避免无效 flag 带来的测量抖动
        if (!windowManager.isCrossWindowBlurEnabled) return
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.setBackgroundBlurRadius(radiusDp.dpToPx().toInt())
    }

    private fun applyEInkDialogBorder() {
        val contentView = view ?: return
        when (dialogGravity) {
            Gravity.TOP -> contentView.setBackgroundResource(R.drawable.bg_eink_border_bottom)
            Gravity.BOTTOM -> contentView.setBackgroundResource(R.drawable.bg_eink_border_top)
            else -> {
                val padding = 2.dpToPx()
                contentView.setPadding(padding, padding, padding, padding)
                contentView.setBackgroundResource(R.drawable.bg_eink_border_dialog)
            }
        }
    }

    override fun show(manager: androidx.fragment.app.FragmentManager, tag: String?) {
        kotlin.runCatching {
            manager.beginTransaction().remove(this).commit()
            super.show(manager, tag)
        }.onFailure { e ->
            // super.show() 在 FragmentManager 状态已保存（onSaveInstanceState 之后）时会抛
            // IllegalStateException；原实现只写 logcat ⇒ 用户侧表现为「点图标/按钮毫无反应」
            // （2026-11-18 订阅源管理「分组」图标报障）。此处补允许状态丢失的提交路径兜底，
            // 兜底也失败才落 AppLog（App 内「日志管理」可见），不允许静默失败。
            val retry = if (manager.isStateSaved && !manager.isDestroyed) {
                kotlin.runCatching {
                    manager.beginTransaction()
                        .setReorderingAllowed(true)
                        .add(this, tag)
                        .commitAllowingStateLoss()
                }
            } else {
                null
            }
            if (retry == null || retry.isFailure) {
                AppLog.put("弹窗展示失败(${this::class.java.simpleName})", retry?.exceptionOrNull() ?: e)
            }
        }
    }
}

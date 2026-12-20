package io.legado.app.ui.widget

import android.view.ViewGroup
import java.lang.ref.WeakReference

/**
 * 液态玻璃采样源注册表（主界面壁纸层）。
 *
 * 背景：`com.qmdeve.liquidglass` 的 `record()` 会对采样源执行 `target.draw()`，
 * 若玻璃视图是采样源的后代 ⇒ 递归重绘；因此 Compose 内的玻璃不能采样自身/祖先。
 * 主界面壁纸层（`liquid_glass_sample_background`）与底栏玻璃同级、且不包含任何页面内容，
 * 作为「跨层采样源」既安全又与底栏/顶栏口径一致。
 *
 * 生命周期：`MainActivity.setupMainBackgroundLayer()` 注册、`onDestroy()` 清理；
 * 弱引用避免持有 Activity/View 泄漏。
 */
object LiquidGlassSampleRegistry {

    private var ref: WeakReference<ViewGroup>? = null

    @Synchronized
    fun attach(source: ViewGroup?) {
        ref = source?.let { WeakReference(it) }
    }

    /** 仅返回「已挂载且有尺寸」的采样源，避免首帧 0 尺寸导致记录失败。 */
    @Synchronized
    fun source(): ViewGroup? = ref?.get()?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }

    @Synchronized
    fun clear() {
        ref = null
    }
}

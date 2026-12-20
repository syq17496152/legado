package io.legado.app.base

/**
 * Activity 重建调度器（可注入、纯逻辑，2026-12-14）。
 *
 * 背景：`LifecycleRetainedValuesStoreOwner`（Compose retain 生命周期存储）在 `onStop` 退出组合、
 * `onResume` 于**下一次帧末**重新进入组合；若页面在首帧前/同一帧内被 `recreate()`，
 * 旧 Compose 根的销毁→新根重建与延迟回调交错 ⇒ 抛
 * `ManagedValuesStore tried to enter composition twice`（栈内无业务帧，表现为「打开页面即崩」）。
 *
 * 职责边界：本类只负责「合并同轮请求 + 把执行交给注入的下一帧调度器 + 执行前复查有效性」，
 * 不触碰 Android API（由 [io.legado.app.base.BaseActivity] 注入 `decorView.postOnAnimation` 与
 * `isFinishing/isDestroyed` 判定），因此可用纯 JVM 断言调度行为。
 */
internal class RecreateDeferrer(
    private val postNextFrame: (Runnable) -> Unit,
    private val canRecreate: () -> Boolean,
    private val recreate: () -> Unit
) {

    private var scheduled = false
    private var performing = false

    /** 请求一次重建；同一轮内重复调用只生效一次（执行中再次请求同样忽略，避免自递归）。 */
    fun schedule() {
        if (scheduled || performing) return
        scheduled = true
        postNextFrame {
            // 先复位再执行：执行期抛异常也不会让后续请求永久被吞
            scheduled = false
            performing = true
            try {
                if (canRecreate()) {
                    recreate()
                }
            } finally {
                performing = false
            }
        }
    }
}

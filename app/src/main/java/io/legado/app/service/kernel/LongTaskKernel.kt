package io.legado.app.service.kernel

import androidx.annotation.VisibleForTesting
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 长任务进度快照（R21.7）。
 *
 * 唯一进度模型：备份/恢复、更新下载、存储清理、导出等长任务一律上报到本模型，页面只读，
 * 禁止再自建第二套进度状态（否则取消与节流会各写一份）。
 */
data class LongTask(
    val id: String,
    val title: String,
    /** 任务类别键（如 "backup"/"restore"）：供宿主按类别找回任务，与展示用 title 解耦。 */
    val key: String? = null,
    val stage: String? = null,
    val step: Int = 0,
    val stepCount: Int = 0,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val indeterminate: Boolean = false,
    val cancellable: Boolean = true,
    /** 任务开始时间（ms）；弹层据此计算是否已超 3s 阈值，0 表示未知（视为立即满足）。 */
    val startedAtMs: Long = 0L
) {
    /** 字节优先、其次步数；两者皆无总量时返回 0（由 [indeterminate] 表达"转圈"）。 */
    val fraction: Float
        get() = when {
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal.toFloat()).coerceIn(0f, 1f)
            stepCount > 0 -> (step.toFloat() / stepCount.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

/**
 * 长任务进度与取消的进程内单源。
 *
 * - 进度：`tasks` 为 `StateFlow`，UI 直接 `collectAsState`；
 * - 节流：距上次推送 <100ms **且** 进度增量 <1% 的更新被丢弃（避免 zip 每写一个文件就刷一帧）；
 * - 清理：任务结束必须 `finish(id)`（调用方 `finally` 里保证），否则弹层会常驻；
 * - 取消：`requestCancel` 只发一次信号，任务侧订阅 `cancelSignals` 自行退出。
 */
object LongTaskKernel {

    const val MIN_INTERVAL_MS = 100L
    const val MIN_PROGRESS_DELTA = 0.01f

    private val _tasks = MutableStateFlow<Map<String, LongTask>>(emptyMap())
    val tasks: StateFlow<Map<String, LongTask>> = _tasks.asStateFlow()

    private val _cancelSignals = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val cancelSignals: SharedFlow<String> = _cancelSignals.asSharedFlow()

    private val lastEmitMs = HashMap<String, Long>()
    private val lastFraction = HashMap<String, Float>()
    private val cancelRequested = HashSet<String>()
    private var seq = 0

    /** 时间源可替换，便于单测用假时钟验证节流窗口。 */
    @VisibleForTesting
    internal var timeSource: () -> Long = { System.currentTimeMillis() }

    @Synchronized
    fun start(
        title: String,
        cancellable: Boolean = true,
        stage: String? = null,
        key: String? = null
    ): String {
        val id = "long-task-${++seq}"
        cancelRequested.remove(id)
        // 不写 lastEmitMs：首帧进度必须立刻可见（无历史推送时间 ⇒ 视为已过窗口）
        lastEmitMs.remove(id)
        lastFraction[id] = 0f
        _tasks.value = _tasks.value + (
            id to LongTask(
                id = id,
                title = title,
                key = key,
                stage = stage,
                cancellable = cancellable,
                startedAtMs = timeSource()
            )
            )
        return id
    }

    /**
     * 就地更新任务；被节流丢弃时返回 false（调用方无需关心，终态由 [finish] 表达）。
     * 任务不存在（已 finish）时静默忽略，避免任务收尾与最后几次进度上报竞态导致崩溃。
     */
    @Synchronized
    fun update(id: String, block: (LongTask) -> LongTask): Boolean {
        val current = _tasks.value[id] ?: return false
        val next = block(current).copy(id = id)
        if (next == current) return false
        val now = timeSource()
        val lastMs = lastEmitMs[id]
        val elapsed = if (lastMs == null) Long.MAX_VALUE else now - lastMs
        val delta = abs(next.fraction - (lastFraction[id] ?: current.fraction))
        if (elapsed < MIN_INTERVAL_MS && delta < MIN_PROGRESS_DELTA) return false
        lastEmitMs[id] = now
        lastFraction[id] = next.fraction
        _tasks.value = _tasks.value + (id to next)
        return true
    }

    @Synchronized
    fun finish(id: String) {
        if (!_tasks.value.containsKey(id)) return
        lastEmitMs.remove(id)
        lastFraction.remove(id)
        cancelRequested.remove(id)
        _tasks.value = _tasks.value - id
    }

    /** @return true = 本次真的发出了取消信号（不可取消 / 重复请求均返回 false） */
    @Synchronized
    fun requestCancel(id: String): Boolean {
        val task = _tasks.value[id] ?: return false
        if (!task.cancellable) return false
        if (!cancelRequested.add(id)) return false
        _cancelSignals.tryEmit(id)
        return true
    }

    @VisibleForTesting
    @Synchronized
    internal fun reset() {
        _tasks.value = emptyMap()
        lastEmitMs.clear()
        lastFraction.clear()
        cancelRequested.clear()
        seq = 0
        timeSource = { System.currentTimeMillis() }
    }
}

package io.legado.app.service

import kotlinx.coroutines.Job

/**
 * 运行中下载任务 ↔ Job 映射（线程安全，JVM 可单测）。
 *
 * 为什么独立成类：`DownloadService` 原用裸 `HashMap<Long, Job>`，`invokeOnCompletion` 无条件
 * `remove(id)` —— 旧 Job 的完成回调会把**同 id 的新 Job**（暂停后立刻恢复 / 重新入队）从映射里摘掉：
 * ①再次暂停或删除时找不到 Job ⇒ 无法取消（UI 显示已暂停/已删除，实际仍在下载，并把状态自己刷回 RUNNING）；
 * ②再次恢复时会再 launch 一个 Job ⇒ 两个协程同时写同一 `.part/.seg`，进度重复或数据错乱。
 * 因此「移除」必须按 **Job 身份** 判定（[removeIfCurrent]）。
 *
 * 锁序：调用方可能持有 Service 自身锁再进来；本类只锁自身、绝不回调 Service ⇒ 无反向锁。
 */
internal class DownloadJobRegistry {

    private val jobs = HashMap<Long, Job>()

    /** 当前登记过的任务 id 快照（含刚被取消、完成回调尚未执行的 Job —— 与既有恢复语义一致）。 */
    @Synchronized
    fun activeIds(): Set<Long> = jobs.keys.toSet()

    @Synchronized
    fun isActive(id: Long): Boolean = jobs[id]?.isActive == true

    @Synchronized
    fun put(id: Long, job: Job) {
        jobs[id] = job
    }

    /** 取消并移除；返回被取消的 Job（不存在返回 null）。 */
    @Synchronized
    fun removeAndCancel(id: Long): Job? = jobs.remove(id)?.also { it.cancel() }

    /**
     * 仅当映射当前仍指向 [job] 时才移除（旧 Job 的完成回调不得摘掉新 Job）。
     *
     * @return 是否真的移除
     */
    @Synchronized
    fun removeIfCurrent(id: Long, job: Job): Boolean {
        if (jobs[id] !== job) return false
        jobs.remove(id)
        return true
    }

    @Synchronized
    fun hasActive(): Boolean = jobs.values.any { it.isActive }
}

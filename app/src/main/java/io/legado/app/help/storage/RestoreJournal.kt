package io.legado.app.help.storage

import androidx.annotation.Keep
import io.legado.app.help.config.readTextAfterAtomicRecovery
import io.legado.app.help.config.writeTextAtomically
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.io.File

/**
 * T1-44：恢复日记（三态 + 已应用条目）。
 *
 * 背景：`Restore.restore` 是几十个「读 json → 写库」的串行动作，任一环节失败时原实现只
 * toast + 日志，已写库部分不回滚、也不留痕迹 ⇒ 半恢复态（书架进一半、书签进了书没进）
 * 无法判断、无法续跑，重试还可能叠加。
 *
 * 本类给出最小可信闭环：
 * 1. 开始恢复 → `PENDING`（记录 startedAt）；
 * 2. 每成功解析一个备份条目 → 追加到 `appliedEntries`（崩溃后据此判断恢复到哪一步）；
 * 3. 全量成功 → `COMMITTED` 并删除日记；
 * 4. 已回滚 → `ROLLED_BACK`。
 *
 * **范围说明**：真正的「回滚到恢复前快照」需要 `AppDatabase` 可关闭/可重开（当前是不可关闭
 * 单例，见 `docs/specs/forks-adoption-and-bugfix/architecture.md` 风险表）；按该文档的降级口径，
 * 本期只落日记（可诊断、可安全重试），不执行回滚。
 */
object RestoreJournal {

    const val FILE_NAME = "restore-journal.json"

    enum class State { PENDING, COMMITTED, ROLLED_BACK }

    fun file(dir: File): File = File(dir, FILE_NAME)

    /** 纯状态机：只允许 PENDING → COMMITTED / PENDING → ROLLED_BACK，以及收到重复状态（幂等）。 */
    fun canTransition(from: State, to: State): Boolean {
        return when (from) {
            State.PENDING -> to == State.COMMITTED || to == State.ROLLED_BACK
            State.COMMITTED, State.ROLLED_BACK -> to == from
        }
    }

    fun read(dir: File): RestoreJournalEntry? {
        // 读前崩溃恢复：上次原子写停在「target 已挪到 backup、staging 未安装」之间时，
        // 直接判「无日记」会丢失半恢复诊断信息
        val text = kotlin.runCatching { file(dir).readTextAfterAtomicRecovery() }.getOrNull()
            ?: return null
        return kotlin.runCatching {
            GSON.fromJsonObject<RestoreJournalEntry>(text).getOrNull()
        }.getOrNull()
    }

    /** 开始一次恢复；返回写入的日记（同一次恢复重复调用会覆盖上一次的 PENDING）。 */
    @Synchronized
    fun begin(dir: File, now: Long = System.currentTimeMillis()): RestoreJournalEntry {
        val entry = RestoreJournalEntry(
            state = State.PENDING.name,
            startedAt = now,
            appliedEntries = emptyList()
        )
        write(dir, entry)
        return entry
    }

    /** 记录一个已成功解析/落库的条目（重复条目只记一次）。 */
    @Synchronized
    fun append(dir: File, entryName: String) {
        val current = read(dir) ?: return
        if (current.state != State.PENDING.name) return
        if (current.appliedEntries.contains(entryName)) return
        write(dir, current.copy(appliedEntries = current.appliedEntries + entryName))
    }

    /** 恢复成功：标记 COMMITTED 并删除日记（不再需要诊断信息）。 */
    @Synchronized
    fun commit(dir: File): Boolean {
        val current = read(dir)
        if (current != null) {
            val from = kotlin.runCatching { State.valueOf(current.state) }.getOrNull()
            if (from != null && !canTransition(from, State.COMMITTED)) return false
        }
        file(dir).delete()
        return true
    }

    /** 已回滚（供后续真正的回滚实现调用）：保留日记以证明发生过回滚。 */
    @Synchronized
    fun markRolledBack(dir: File): Boolean {
        val current = read(dir) ?: return false
        val from = kotlin.runCatching { State.valueOf(current.state) }.getOrNull() ?: return false
        if (!canTransition(from, State.ROLLED_BACK)) return false
        write(dir, current.copy(state = State.ROLLED_BACK.name))
        return true
    }

    private fun write(dir: File, entry: RestoreJournalEntry) {
        if (!dir.exists()) dir.mkdirs()
        // 统一走原子写：旧实现「.part + renameTo，失败再直写」在 Windows 上 renameTo 对已存在目标
        // 恒失败 ⇒ 实际总走非原子直写，进程被杀会留下半截 JSON（日记与信任库同源缺陷）
        file(dir).writeTextAtomically(GSON.toJson(entry))
    }
}

/** GSON 反序列化目标：`appliedEntries` 为 List<String>，必须 @Keep 防 R8 剥离泛型签名。 */
@Keep
data class RestoreJournalEntry(
    val state: String = "PENDING",
    val startedAt: Long = 0L,
    val appliedEntries: List<String> = emptyList(),
    val schemaVersion: Int = 1
)

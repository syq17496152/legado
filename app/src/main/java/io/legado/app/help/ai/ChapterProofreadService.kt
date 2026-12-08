package io.legado.app.help.ai

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.dao.ChapterProofreadDao
import io.legado.app.data.entities.ChapterProofread
import io.legado.app.utils.MD5Utils

/**
 * W4-5.6（R-NS-05）校对正式层的存储编排：保存版本 / 阅读叠加 / 回退原文。
 *
 * 与 AI 的边界（AD-08 口径）：本对象**不调用模型**，只负责把「原正文 + 校对后正文」
 * 变成可回退的版本化 diff；模型调用与结果审核由既有 AI 能力（如 `AiPurifyHelper`）产生后传入。
 *
 * [Store] 可注入 —— 单测用内存实现验证版本语义，运行时用 [DbStore]（Room）。
 */
object ChapterProofreadService {

    /** 存储抽象（默认 [DbStore]；测试注入内存实现） */
    interface Store {
        fun getActive(chapterHash: String): ChapterProofread?
        fun getAll(chapterHash: String): List<ChapterProofread>
        fun maxVersion(chapterHash: String): Int

        /** 原子语义：先把同章旧 active 降级，再插入新版本 */
        fun saveAsLatest(record: ChapterProofread): ChapterProofread
        fun updateStatus(id: Long, status: String): Int
        fun revertByHash(chapterHash: String): Int
        fun deleteByHash(chapterHash: String): Int
    }

    private object DbStore : Store {
        private val dao: ChapterProofreadDao get() = appDb.chapterProofreadDao

        override fun getActive(chapterHash: String): ChapterProofread? = dao.getActive(chapterHash)

        override fun getAll(chapterHash: String): List<ChapterProofread> = dao.getAll(chapterHash)

        override fun maxVersion(chapterHash: String): Int = dao.maxVersion(chapterHash) ?: 0

        override fun saveAsLatest(record: ChapterProofread): ChapterProofread {
            // 同一章只保留一条 active：先降级旧版本再插入，避免两版同时生效
            dao.supersedeActive(record.chapterHash)
            return record.copy(id = dao.insert(record))
        }

        override fun updateStatus(id: Long, status: String): Int = dao.updateStatus(id, status)

        override fun revertByHash(chapterHash: String): Int = dao.revertByHash(chapterHash)

        override fun deleteByHash(chapterHash: String): Int = dao.deleteByHash(chapterHash)
    }

    private val defaultStore: Store = DbStore

    /** 校对基准正文的指纹（阅读入口用同一算法查找 record） */
    fun chapterHash(original: String): String = MD5Utils.md5Encode(original)

    /**
     * 保存一次校对结果（只存 diff，不存全文）。
     *
     * 返回 null 的情形（均不落库）：
     * - 校对后与原文完全相同（无改动不产生版本）；
     * - diff 回放自检不通过（宁可没有校对层，也不能把错位文本落库）。
     *
     * 已有版本不会被覆盖：新记录 `version = maxVersion + 1`，旧 active 降级为 superseded。
     */
    fun save(
        original: String,
        revised: String,
        model: String,
        store: Store = defaultStore
    ): ChapterProofread? {
        if (original.isEmpty() || original == revised) return null
        val hash = chapterHash(original)
        val diffJson = ProofreadOverlay.buildDiffJson(original, revised)
        if (ProofreadOverlay.apply(original, diffJson) != revised) {
            AppLog.put("校对 diff 自检失败（未落库） hash8=${hash.take(8)}")
            return null
        }
        val record = ChapterProofread(
            chapterHash = hash,
            version = store.maxVersion(hash) + 1,
            diffJson = diffJson,
            model = model,
            status = ChapterProofread.STATUS_ACTIVE
        )
        return store.saveAsLatest(record)
    }

    /**
     * 阅读叠加：`开关关闭 / 无生效版本 / diff 不可用` ⇒ 原样返回原文。
     *
     * 查询异常一律吞掉并回退原文（校对层是增强能力，不能拖垮正文加载）。
     */
    fun applyIfPresent(
        original: String,
        enabled: Boolean = true,
        store: Store = defaultStore
    ): String {
        if (!enabled || original.isEmpty()) return original
        val record = kotlin.runCatching { store.getActive(chapterHash(original)) }
            .getOrNull() ?: return original
        return ProofreadOverlay.apply(original, record.diffJson)
    }

    /** 回退单个版本（标记 reverted）；返回是否执行成功。 */
    fun revert(id: Long, store: Store = defaultStore): Boolean =
        kotlin.runCatching {
            store.updateStatus(id, ChapterProofread.STATUS_REVERTED) > 0
        }.getOrDefault(false)

    /**
     * 回退到上一版本：当前 active 标记 reverted，并把次高版本重新置为 active。
     *
     * 没有更早版本时结果就是「无生效版本」⇒ 阅读回到原文（可回退原文）。
     * 没有任何 active（例如已 [revertAll]）时返回 false。
     */
    fun revertLatest(chapterHash: String, store: Store = defaultStore): Boolean =
        kotlin.runCatching {
            val all = store.getAll(chapterHash)
            val active = all.firstOrNull { it.status == ChapterProofread.STATUS_ACTIVE }
                ?: return@runCatching false
            store.updateStatus(active.id, ChapterProofread.STATUS_REVERTED)
            val previous = all.firstOrNull { it.status == ChapterProofread.STATUS_SUPERSEDED }
            if (previous != null) {
                store.updateStatus(previous.id, ChapterProofread.STATUS_ACTIVE)
            }
            true
        }.getOrDefault(false)

    /** 整章回退原文（所有版本标记 reverted）；返回受影响版本数。 */
    fun revertAll(chapterHash: String, store: Store = defaultStore): Int =
        kotlin.runCatching { store.revertByHash(chapterHash) }.getOrDefault(0)

    /** 清空某章校对历史（换源/正文更新后可选清理）。 */
    fun deleteAll(chapterHash: String, store: Store = defaultStore): Int =
        kotlin.runCatching { store.deleteByHash(chapterHash) }.getOrDefault(0)
}

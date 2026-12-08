package io.legado.app.help.source

/**
 * T0-08：订阅信任判定（纯函数，单测锁定）。
 *
 * 语义：
 * - 从未确认过（无信任记录）→ 需要确认；
 * - 已确认且内容指纹一致 → 静默更新；
 * - 已确认但内容指纹变化 → 需要再次确认（防「上游悄悄替换规则后由 JS 静默执行」）。
 *
 * 判定口径：摘要缺失一律视为需要确认（宁多一次确认，不静默执行未知内容）。
 */
object SourceTrustPolicy {

    fun needsConfirm(trusted: Boolean, trustedDigest: String?, newDigest: String?): Boolean {
        if (!trusted) return true
        val old = trustedDigest
        val new = newDigest
        if (old.isNullOrBlank() || new.isNullOrBlank()) return true
        return old != new
    }
}

package io.legado.app.help

import java.io.File

/**
 * 书源 JS `deleteFile(path)` 的目标准入判定（纯函数，JVM 可测）。
 *
 * 缺陷背景：`getFile("")` 会把空路径解析成 `externalCache` 本身，而 `SandboxPathGuard.isInside`
 * 对「等于根」返回 true；书源文件沙箱默认关闭时 `requireContainedTree` 又是 no-op ⇒
 * 任意导入源执行 `deleteFile("")` 即可递归删除整个缓存目录；`deleteFile("..")` 同样能落到父目录。
 *
 * 判定口径（破坏性操作加严）：
 * - 原始路径不得为空白 / `.` / `..`；
 * - 解析后的规范路径不得等于缓存根（防「删根」）；
 * - 必须**严格位于**缓存根之下（前缀混淆由 [SandboxPathGuard] 的分隔符判定避免）。
 */
object JsFileDeletePolicy {

    fun isDeletable(cacheRootCanonicalPath: String, targetCanonicalPath: String, rawPath: String): Boolean {
        val raw = rawPath.trim()
        if (raw.isEmpty() || raw == "." || raw == "..") return false
        if (cacheRootCanonicalPath.isEmpty() || targetCanonicalPath.isEmpty()) return false
        val root = cacheRootCanonicalPath.trimEnd(File.separatorChar)
        val target = targetCanonicalPath.trimEnd(File.separatorChar)
        if (target == root) return false
        return SandboxPathGuard.isInside(root, target)
    }
}

package io.legado.app.help

import java.io.File

/**
 * T0-06：文件沙箱前缀判定（纯函数 ⇒ JVM 可单测）。
 *
 * 背景：原实现 `canonicalPath.startsWith(safePath)` 存在**前缀混淆**：
 * 沙箱 `/data/x/cache` 时，`/data/x/cacheEvil/...` 也满足 startsWith ⇒ 越界可读。
 * 修复：在父目录后补分隔符再比较（`/data/x/cache/`），并保留「等于父目录本身」的合法读法。
 */
object SandboxPathGuard {

    fun isInside(parentCanonicalPath: String, childCanonicalPath: String): Boolean {
        if (parentCanonicalPath.isEmpty() || childCanonicalPath.isEmpty()) return false
        val base = parentCanonicalPath.trimEnd(File.separatorChar)
        if (childCanonicalPath == base) return true
        return childCanonicalPath.startsWith("$base${File.separatorChar}")
    }
}

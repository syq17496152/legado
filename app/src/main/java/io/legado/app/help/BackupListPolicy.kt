package io.legado.app.help

/**
 * 备份列表可见性策略（纯函数，JVM 可测）。
 *
 * 缺陷背景：WebDAV 上传采用「先传 `backup....zip.part` 临时键 → 校验 → MOVE 到正式键」。
 * 服务器不支持 MOVE / 上传中断时 `.part` 会残留；而备份列表只按 `startsWith("backup")` 过滤，
 * 半成品会出现在恢复列表里，用户选中后会得到不完整备份（解压失败或数据缺失）。
 */
internal object BackupListPolicy {

    fun isRestorable(name: String): Boolean {
        val clean = name.trim()
        return clean.startsWith("backup") && !clean.endsWith(".part")
    }
}

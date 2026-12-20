package io.legado.app.help.download

/**
 * 下载目标目录策略（R21.5 纯函数）。
 *
 * 语义边界（用户视角）：
 * - 默认私有目录：**永不弹授权**，下载必然成功；
 * - 用户显式配了公有路径且已授权：按其配置写入；
 * - 用户显式配了公有路径但未授权：回落私有目录并**明确提示**（禁止静默换路径，用户必须知道文件去哪了）。
 */
enum class TargetDirStatus {
    /** 未配置或配置的是应用私有路径：无需任何权限 */
    DEFAULT_PRIVATE,

    /** 公有路径 + 已授权：按配置写入 */
    PUBLIC_GRANTED,

    /** 公有路径 + 未授权：必须回退私有目录并提示 */
    PUBLIC_DENIED
}

object TargetDirPolicy {

    /**
     * @param configured 用户配置的目标目录（空 = 未配置）
     * @param granted 当前是否已获得公有存储写权限
     * @param isPublicPath 判断某路径是否落在公有存储区（测试可注入，避免依赖真机环境）
     */
    fun evaluate(
        configured: String?,
        granted: Boolean,
        isPublicPath: (String) -> Boolean
    ): TargetDirStatus = when {
        configured.isNullOrBlank() -> TargetDirStatus.DEFAULT_PRIVATE
        !isPublicPath(configured) -> TargetDirStatus.DEFAULT_PRIVATE
        granted -> TargetDirStatus.PUBLIC_GRANTED
        else -> TargetDirStatus.PUBLIC_DENIED
    }

    /** 是否需要回退到私有目录（仅 PUBLIC_DENIED）。 */
    fun mustFallback(status: TargetDirStatus): Boolean = status == TargetDirStatus.PUBLIC_DENIED
}

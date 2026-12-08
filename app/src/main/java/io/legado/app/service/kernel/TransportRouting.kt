package io.legado.app.service.kernel

/**
 * 传输路由层（R-NS-45 / R7，P2，架构预备）。
 *
 * 目标：把「请求走本机(local) 还是远端(remote)」这件横切关注点收敛到**单一分类入口**，
 * 为后续远端后端（若有）预留可配置面，同时用代码级约束把不可外发的分组**钉死**在本机。
 *
 * 当前阶段（A1）**全部路由本地**：远端后端尚未实现 ⇒ 配 `REMOTE` 一律抛错，
 * 禁止静默回落（R7.3），避免"以为走了远端、结果仍打本机"的假象。
 *
 * 约束（R7.2）：[TransportGroup.ACCOUNT] / [TransportGroup.SYSTEM] 两组涉及账号态与系统态，
 * **代码钉死 LOCAL**，即便配置成 REMOTE 也会在 [TransportRouter.resolve] 处直接抛错（S7：启动即报错）。
 *
 * 说明：
 * - 本文件只做**纯分类/决策**，不含任何 IO / 协程 / 网络调用（满足 Kernel 层零 runBlocking）；
 * - 门禁登记（禁止绕过路由直连的检查脚本 + `gate_registry.json`）由 W3 负责（tasks A5.3）。
 */

/** 请求按路径归入的传输分组（9 组）。 */
enum class TransportGroup {
    /** 账号态：登录 / 令牌 / 会话（钉死 LOCAL）。 */
    ACCOUNT,

    /** 系统态：健康检查 / 配置 / 审计（钉死 LOCAL，未知路径的安全默认）。 */
    SYSTEM,

    /** 书籍数据：书架 / 详情 / 目录。 */
    BOOK,

    /** 书源 / 订阅源定义。 */
    SOURCE,

    /** 搜索。 */
    SEARCH,

    /** 正文 / 章节内容。 */
    CONTENT,

    /** 静态文件 / 缓存 / 内置资源。 */
    FILE,

    /** MCP 协议面。 */
    MCP,

    /** Web 控制台。 */
    CONSOLE
}

/** 传输后端。 */
enum class TransportBackend {
    /** 本机（设备内）。 */
    LOCAL,

    /** 远端（**尚未实现**，配置即抛错）。 */
    REMOTE
}

/** 传输路由决策（纯函数集合，无状态、无 IO）。 */
object TransportRouter {

    /** 代码钉死 LOCAL 的分组：账号态与系统态永不外发（R7.2 / S7）。 */
    private val PINNED_LOCAL: Set<TransportGroup> = setOf(
        TransportGroup.ACCOUNT,
        TransportGroup.SYSTEM
    )

    /**
     * 按请求路径归组（R7.1）。
     *
     * 只取 `?` 前的路径、忽略大小写，按**从具体到宽泛**的前缀顺序匹配；
     * 未命中任何已知前缀 ⇒ 归 [TransportGroup.SYSTEM]（安全默认：钉死 LOCAL，绝不误外发）。
     */
    fun classify(path: String): TransportGroup {
        val p = path.substringBefore('?').lowercase()
        return when {
            p.startsWith("/account") -> TransportGroup.ACCOUNT
            p.startsWith("/system") -> TransportGroup.SYSTEM
            p.startsWith("/console") -> TransportGroup.CONSOLE
            p.startsWith("/mcp") -> TransportGroup.MCP
            p.startsWith("/search") -> TransportGroup.SEARCH
            // SOURCE 必须先于 BOOK 判定："/bookSource" 也以 "/book" 开头
            p.startsWith("/booksource") || p.startsWith("/rsssource") ||
                p.startsWith("/source") -> TransportGroup.SOURCE
            p.startsWith("/chapter") || p.startsWith("/content") -> TransportGroup.CONTENT
            p.startsWith("/file") || p.startsWith("/cache") ||
                p.startsWith("/assets") || p.startsWith("/static") -> TransportGroup.FILE
            p.startsWith("/book") -> TransportGroup.BOOK
            else -> TransportGroup.SYSTEM
        }
    }

    /** 该分组是否被代码钉死为 LOCAL（配置不可改）。 */
    fun isPinnedLocal(group: TransportGroup): Boolean = group in PINNED_LOCAL

    /**
     * 解析分组的最终后端。
     *
     * @param group 目标分组
     * @param configured 配置期望的后端
     * @return 实际后端（当前仅可能为 [TransportBackend.LOCAL]）
     * @throws IllegalArgumentException 钉死 LOCAL 的分组被配置成 REMOTE（R7.2 / S7）
     * @throws UnsupportedOperationException 非钉死分组被配置成 REMOTE 但远端后端未实现（R7.3，禁止静默回落）
     */
    fun resolve(group: TransportGroup, configured: TransportBackend): TransportBackend {
        if (isPinnedLocal(group) && configured == TransportBackend.REMOTE) {
            throw IllegalArgumentException("传输分组 $group 钉死 LOCAL，禁止配置为 REMOTE")
        }
        return when (configured) {
            TransportBackend.LOCAL -> TransportBackend.LOCAL
            // 远端后端尚未实现：必须显式失败，禁止静默回落 local（R7.3）
            TransportBackend.REMOTE -> throw UnsupportedOperationException(
                "远端传输后端尚未实现（分组 $group），禁止静默回落 LOCAL"
            )
        }
    }
}

package io.legado.app.web.api.routes

import fi.iki.elonen.NanoHTTPD.Method
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BookSourceController
import io.legado.app.api.controller.RssSourceController
import io.legado.app.service.kernel.BookSourceKernel
import io.legado.app.web.TokenManager.Level
import io.legado.app.web.api.ApiRoute

/**
 * 源域路由声明（web-mcp-productization 一期 · 5.4）。
 *
 * 覆盖原 `HttpServer.serve()` 中源相关的 10 个端点（书源 5 + 订阅源 5）。
 */
object SourceRoutes {

    val routes: Array<ApiRoute> = arrayOf(
        // ---- 书源 ----
        ApiRoute(Method.GET, "/getBookSource", Level.READONLY, mcpToolName = "source_get") { ctx ->
            BookSourceController.getSource(ctx.parameters)
        },
        // `source_get_all` 在 MCP 侧无 1:1 工具（列表变体并入 `source_get`）⇒ 不投影，见 tasks §2.6
        ApiRoute(Method.GET, "/getBookSources", Level.READONLY) { _ ->
            BookSourceController.sources
        },
        ApiRoute(Method.POST, "/saveBookSource", Level.MANAGE, mcpToolName = "source_save") { ctx ->
            BookSourceController.saveSource(ctx.postData)
        },
        // 批量保存变体，MCP 侧无 1:1 工具 ⇒ 不投影（tasks §2.6）
        ApiRoute(Method.POST, "/saveBookSources", Level.MANAGE) { ctx ->
            BookSourceController.saveSources(ctx.postData)
        },
        ApiRoute(Method.POST, "/deleteBookSources", Level.MANAGE, mcpToolName = "source_delete") { ctx ->
            BookSourceController.deleteSources(ctx.postData)
        },
        // JS 单文件书源脚本（凭据级内容独立端点：普通 getBookSource 不下发脚本）
        ApiRoute(Method.GET, "/getBookSourceScript", Level.MANAGE, mcpToolName = "js_source_export") { ctx ->
            BookSourceController.getScript(ctx.parameters)
        },
        // ---- R-KO-01 第三方插件兼容端点（薄包装，业务全部在 Kernel；不投影为 MCP 工具）----
        // 跨源搜书：取权重最高的前 N 个支持搜索的启用源，各搜第 1 页
        ApiRoute(Method.GET, "/searchBook", Level.READONLY) { ctx ->
            ReturnData().setData(
                BookSourceKernel.searchBooks(
                    key = ctx.requireParam("key"),
                    maxSources = ctx.intParam("maxSources", 3),
                )
            )
        },
        // 可换源候选（按 weight/respondTime/customOrder 排序，不含凭据）
        ApiRoute(Method.GET, "/getAvailableBookSource", Level.READONLY) { ctx ->
            ReturnData().setData(BookSourceKernel.availableForBook(ctx.requireParam("bookUrl")))
        },
        // 自动换源是**破坏性写操作**（改写书籍 origin/bookUrl）⇒ MANAGE，过渡期也强制令牌
        ApiRoute(Method.POST, "/autoChangeBookSource", Level.MANAGE) { ctx ->
            ReturnData().setData(
                BookSourceKernel.autoChange(
                    bookUrl = ctx.requireParam("bookUrl"),
                    maxCandidates = ctx.intParam("maxCandidates", 3),
                )
            )
        },
        ApiRoute(Method.POST, "/saveBookSourceScript", Level.MANAGE, mcpToolName = "js_source_save") { ctx ->
            BookSourceController.saveScript(ctx.postData)
        },

        // ---- 订阅源 ----
        ApiRoute(Method.GET, "/getRssSource", Level.READONLY, mcpToolName = "rss_source_get") { ctx ->
            RssSourceController.getSource(ctx.parameters)
        },
        // `rss_source_get_all` 无 1:1 工具（并入 `rss_source_get`）⇒ 不投影（tasks §2.6）
        ApiRoute(Method.GET, "/getRssSources", Level.READONLY) { _ ->
            RssSourceController.sources
        },
        ApiRoute(Method.POST, "/saveRssSource", Level.MANAGE, mcpToolName = "rss_source_save") { ctx ->
            RssSourceController.saveSource(ctx.postData)
        },
        // 批量保存变体，MCP 侧无 1:1 工具 ⇒ 不投影（tasks §2.6）
        ApiRoute(Method.POST, "/saveRssSources", Level.MANAGE) { ctx ->
            RssSourceController.saveSources(ctx.postData)
        },
        ApiRoute(Method.POST, "/deleteRssSources", Level.MANAGE, mcpToolName = "rss_source_delete") { ctx ->
            RssSourceController.deleteSources(ctx.postData)
        },
    )
}

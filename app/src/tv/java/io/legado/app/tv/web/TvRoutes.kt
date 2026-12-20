package io.legado.app.tv.web

import android.util.Base64
import com.google.gson.Gson
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Method
import io.legado.app.api.ReturnData
import io.legado.app.service.kernel.BookSourceKernel
import io.legado.app.service.kernel.RssSourceKernel
import io.legado.app.model.tv.TvChannelConfig
import io.legado.app.model.tv.TvChannelKernel
import io.legado.app.model.tv.TvChannelStore
import io.legado.app.model.tv.TvPushBody
import io.legado.app.model.tv.TvPushCrypto
import io.legado.app.model.tv.TvPushEnvelope
import io.legado.app.model.tv.TvPushProtocol
import io.legado.app.tv.push.TvPairState
import io.legado.app.tv.push.TvRequestDeduplicator
import io.legado.app.tv.search.TvSearchSessionHub
import io.legado.app.web.TokenManager.Level
import io.legado.app.web.api.ApiRoute
import splitties.init.appCtx
import java.io.File

/**
 * TV 推送/频道 REST 端点（Phase 3.2 / REQ-06~08）。
 *
 * 由主源码 `ApiRouteBootstrap` 反射注入（手机包无本类 ⇒ 不注册，G-82 不受影响）。
 * 端点：
 * - `GET  /tv/pair/new`     生成 6 位配对码（LAN，TTL 10min）
 * - `POST /tv/pair`         提交配对码（一次性消费）
 * - `GET  /tv/channels/get` 返回当前频道配置（MANAGE）
 * - `POST /tv/push`         加密载荷：源 + 频道，幂等（requestId）
 * - `GET  /tv/diag/export`  诊断摘要（ADMIN）
 *
 * 过渡期级别：`push/pair` 声明 READONLY，但载荷本身以 pairCode 派生密钥加密 ⇒ 加密即凭据；
 * 待 Phase 3.3 接入 TokenManager 发放 MANAGE 令牌后收紧为上表级别。
 */
object TvRoutes {

    private val gson = Gson()
    private val channelStore by lazy { TvChannelStore(File(appCtx.filesDir, "tv/channels.json")) }
    private val channelKernel by lazy { TvChannelKernel(channelStore) }
    private val pairState = TvPairState()
    private val dedup = TvRequestDeduplicator()

    val routes: Array<ApiRoute> = arrayOf(
        ApiRoute(Method.GET, "/tv/pair/new", Level.READONLY) { _ ->
            ReturnData().setData(
                mapOf(
                    "pairCode" to pairState.issue(System.currentTimeMillis()),
                    "ttlSeconds" to TvPushProtocol.PAIR_TTL_SECONDS
                )
            )
        },
        ApiRoute(Method.POST, "/tv/pair", Level.READONLY) { ctx ->
            handlePair(ctx.postData)
        },
        ApiRoute(Method.GET, "/tv/channels/get", Level.MANAGE) { _ ->
            ReturnData().setData(channelKernel.load())
        },
        ApiRoute(Method.POST, "/tv/push", Level.READONLY) { ctx ->
            handlePush(ctx.postData)
        },
        ApiRoute(Method.GET, "/tv/diag/export", Level.ADMIN) { _ ->
            handleDiag()
        },
        // Phase 7.2：手机扫码输入（HTTP 长轮询回退通道；HttpServer 未接 NanoWSD 时的可用路径）
        ApiRoute(Method.GET, "/tv/search/session", Level.READONLY) { ctx ->
            searchInputPage(ctx.param("sid").orEmpty())
        },
        ApiRoute(Method.POST, "/tv/search/submit", Level.READONLY) { ctx ->
            handleSearchSubmit(ctx.postData)
        },
        ApiRoute(Method.GET, "/tv/search/poll", Level.READONLY) { ctx ->
            handleSearchPoll(ctx.param("sid").orEmpty())
        }
    )

    private fun handlePair(raw: String?): ReturnData {
        val input = parseMap(raw)?.get("pairCode")?.toString().orEmpty()
        if (input.isBlank()) return ReturnData().setErrorMsg("缺少 pairCode")
        return if (pairState.consume(input, System.currentTimeMillis())) {
            ReturnData().setData(mapOf("ok" to true))
        } else {
            ReturnData().setErrorMsg("配对码无效或已过期")
        }
    }

    private suspend fun handlePush(raw: String?): ReturnData {
        val envelope = kotlin.runCatching { gson.fromJson(raw ?: "", TvPushEnvelope::class.java) }.getOrNull()
            ?: return ReturnData().setErrorMsg("请求体 JSON 非法")
        if (envelope.version != TvPushProtocol.VERSION) {
            return ReturnData().setErrorMsg("协议版本不支持：${envelope.version}")
        }
        if (envelope.requestId.isBlank() || envelope.pairCode.isBlank() || envelope.payload.isBlank()) {
            return ReturnData().setErrorMsg("requestId / pairCode / payload 不能为空")
        }
        if (!dedup.firstSeen(envelope.requestId, System.currentTimeMillis())) {
            return ReturnData().setData(mapOf("duplicated" to true))
        }
        val plain = kotlin.runCatching {
            TvPushCrypto.decrypt(
                envelope.pairCode,
                envelope.requestId,
                envelope.version,
                Base64.decode(envelope.payload, Base64.NO_WRAP)
            )
        }.getOrNull() ?: return ReturnData().setErrorMsg("解密失败（配对码不一致或载荷被篡改）")
        val body = kotlin.runCatching {
            gson.fromJson(String(plain, Charsets.UTF_8), TvPushBody::class.java)
        }.getOrNull() ?: return ReturnData().setErrorMsg("载荷 JSON 非法")

        val bookSaved = saveBooks(body.bookSources)
        val rssSaved = saveRss(body.rssSources)
        val applied = body.channels?.let { channelKernel.applyRemote(it) } ?: channelKernel.load()
        // 合并后校验引用源是否真实存在；缺失项返回给手机用于「标灰」提示（design-details §2.4）
        val missing = applied.channels
            .flatMap { it.sources }
            .map { it.sourceKey }
            .distinct()
            .filter { key ->
                BookSourceKernel.source(key) == null && RssSourceKernel.source(key) == null
            }
        return ReturnData().setData(
            mapOf(
                "bookSaved" to bookSaved,
                "rssSaved" to rssSaved,
                "channels" to applied.channels.size,
                "missing" to missing
            )
        )
    }

    private suspend fun saveBooks(jsonItems: List<String>): Int {
        if (jsonItems.isEmpty()) return 0
        val json = "[" + jsonItems.joinToString(",") + "]"
        val validated = kotlin.runCatching { BookSourceKernel.parseAndValidate(json) }.getOrNull() ?: return 0
        return kotlin.runCatching { BookSourceKernel.saveSources(validated.accepted).size }.getOrDefault(0)
    }

    private suspend fun saveRss(jsonItems: List<String>): Int {
        if (jsonItems.isEmpty()) return 0
        val json = "[" + jsonItems.joinToString(",") + "]"
        val validated = kotlin.runCatching { RssSourceKernel.parseAndValidate(json) }.getOrNull() ?: return 0
        return kotlin.runCatching { RssSourceKernel.saveSources(validated.accepted).size }.getOrDefault(0)
    }

    // ---------------- Phase 7.2：手机扫码输入（HTTP 回退） ----------------

    private val sidPattern = Regex("^[A-Za-z0-9_]{4,64}$")

    /** 手机输入页：单页表单，POST 到 `/tv/search/submit`（无外部资源、无第三方脚本）。 */
    private fun searchInputPage(sid: String): NanoHTTPD.Response {
        val safeSid = sid.takeIf { sidPattern.matches(it) }.orEmpty()
        val invalid = if (safeSid.isEmpty()) "<p class=\"err\">会话无效，请在 TV 上重新打开搜索页。</p>" else ""
        val html = """
            <!doctype html><html lang="zh"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>TV 搜索输入</title><style>
            body{font-family:system-ui,sans-serif;margin:24px;background:#111;color:#eee}
            h2{font-weight:600}input{width:100%;font-size:20px;padding:12px;border-radius:10px;border:1px solid #444;background:#1c1c1c;color:#fff;box-sizing:border-box}
            button{margin-top:12px;width:100%;font-size:18px;padding:12px;border-radius:10px;border:0;background:#3b82f6;color:#fff}
            .hint{color:#9aa;font-size:14px;margin-top:10px}.ok{color:#4ade80}.err{color:#f87171}
            </style></head><body>
            <h2>在手机上输入搜索词</h2>$invalid
            <input id="kw" placeholder="输入后回车或点发送" autofocus autocomplete="off">
            <button id="send"${if (safeSid.isEmpty()) " disabled" else ""}>发送到 TV</button>
            <div class="hint">同一 Wi-Fi 下输入会实时同步到电视；TV 端搜索页保持打开。</div>
            <div class="hint" id="state"></div>
            <script>
            var sid="${safeSid}";
            function send(){
              var el=document.getElementById('kw');var kw=(el.value||'').trim();
              if(!kw||!sid)return;
              fetch('/tv/search/submit',{method:'POST',headers:{'Content-Type':'application/json'},
                body:JSON.stringify({sid:sid,keyword:kw})}).then(function(r){return r.json()})
                .then(function(j){
                  if(j&&j.isSuccess){document.getElementById('state').className='hint ok';document.getElementById('state').textContent='已发送：'+kw;}
                  else if(j&&j.data&&j.data.duplicated){document.getElementById('state').textContent='已发送（重复）';}
                  else {document.getElementById('state').className='hint err';document.getElementById('state').textContent='发送失败';}
                }).catch(function(){document.getElementById('state').className='hint err';document.getElementById('state').textContent='网络异常';});
            }
            document.getElementById('send').addEventListener('click',send);
            document.getElementById('kw').addEventListener('keydown',function(e){if(e.key==='Enter'){send();}});
            </script></body></html>
        """.trimIndent()
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.OK, "text/html; charset=utf-8", html
        )
    }

    private fun handleSearchSubmit(raw: String?): ReturnData {
        val map = parseMap(raw) ?: return ReturnData().setErrorMsg("请求体 JSON 非法")
        val sid = map["sid"]?.toString().orEmpty()
        val keyword = map["keyword"]?.toString().orEmpty()
        if (!sidPattern.matches(sid)) return ReturnData().setErrorMsg("会话无效")
        if (keyword.isBlank()) return ReturnData().setErrorMsg("关键词不能为空")
        return if (TvSearchSessionHub.submit(sid, keyword)) {
            ReturnData().setData(mapOf("ok" to true))
        } else {
            ReturnData().setErrorMsg("会话已过期，请在 TV 上重新打开搜索页")
        }
    }

    /** 长轮询：最多等 25s；无输入返回空串（HTTP 回退路径，非 WS）。 */
    private suspend fun handleSearchPoll(sid: String): ReturnData {
        if (!sidPattern.matches(sid)) return ReturnData().setErrorMsg("会话无效")
        val keyword = TvSearchSessionHub.await(sid, 25_000)
        return ReturnData().setData(mapOf("keyword" to (keyword ?: "")))
    }

    private fun handleDiag(): ReturnData {        val now = System.currentTimeMillis()
        return ReturnData().setData(
            mapOf(
                "version" to TvPushProtocol.VERSION,
                "pairActive" to (pairState.current(now) != null),
                "channelFile" to "tv/channels.json"
            )
        )
    }

    private fun parseMap(raw: String?): Map<*, *>? =
        kotlin.runCatching { gson.fromJson(raw ?: "", Map::class.java) }.getOrNull()
}

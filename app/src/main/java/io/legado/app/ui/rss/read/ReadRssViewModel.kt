package io.legado.app.ui.rss.read

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.URLUtil
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.script.rhino.runScriptWithContext
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppConst.imagePathKey
import io.legado.app.constant.AppLog
import io.legado.app.constant.SourceType
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.entities.RssSource
import io.legado.app.data.entities.RssStar
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.TTS
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.rss.RssVideoDetector
import io.legado.app.help.webView.WebJsExtensions.Companion.JS_URL
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.rss.Rss
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.utils.ACache
import io.legado.app.utils.decodeTolerantBase64
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.writeBytes
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import splitties.init.appCtx
import java.util.Date


class ReadRssViewModel(application: Application) : BaseViewModel(application) {
    var rssSource: RssSource? = null
    var rssArticle: RssArticle? = null
    var tts: TTS? = null
    val contentLiveData = MutableLiveData<String>()
    val urlLiveData = MutableLiveData<AnalyzeUrl>()
    val htmlLiveData = MutableLiveData<String>()
    var rssStar: RssStar? = null
    val upTtsMenuData = MutableLiveData<Boolean>()
    val upStarMenuData = MutableLiveData<Boolean>()
    val upTitleData = MutableLiveData<String>()
    var headerMap: Map<String, String> = emptyMap()
    var origin: String? = null
    var hasPreloadJs = false
    // NB-10：正文加载代次（每次 loadContent 自增，用于丢弃迟到的旧文章正文）
    private var contentToken = 0

    fun initData(intent: Intent, success: (() -> Unit)? = null) {
        execute {
            val origin = intent.getStringExtra("origin") ?: return@execute
            this@ReadRssViewModel.origin = origin
            // 必须先解析源再取标题回退：原实现 `rssSource!!` 在赋值之前执行，
            // 历史记录 title 为空（RssJsExtensions 会写 null）时首屏直接 NPE，且异常被协程吞掉。
            rssSource = appDb.rssSourceDao.getByKey(origin)?.also {
                hasPreloadJs = !it.preloadJs.isNullOrBlank()
            }
            val title = rssReadTitle(intent.getStringExtra("title"), rssSource?.sourceName)
            upTitleData.postValue(title)
            val link = intent.getStringExtra("link")
            headerMap = runScriptWithContext {
                rssSource?.getHeaderMap() ?: emptyMap()
            }
            if (link != null) {
                rssStar = appDb.rssStarDao.get(origin, link)
                val sort = intent.getStringExtra("sort")
                rssArticle = rssStar?.toRssArticle()
                    ?: if (sort == null) {
                        appDb.rssArticleDao.getByLink(origin, link)
                    } else {
                        appDb.rssArticleDao.get(origin, link, sort)
                    }
                rssArticle?.let { article ->
                    if (!article.description.isNullOrBlank()) {
                        contentLiveData.postValue(article.description!!)
                    } else {
                        rssSource?.let {
                            val ruleContent = it.ruleContent
                            if (!ruleContent.isNullOrBlank()) {
                                loadContent(article, ruleContent)
                            } else {
                                loadUrl(article.link, article.origin)
                            }
                        } ?: loadUrl(article.link, article.origin)
                    }
                } ?: return@execute
            } else {
                val ruleContent = rssSource?.ruleContent
                val startHtml = intent.getStringExtra("startHtml")
                val openUrl = intent.getStringExtra("openUrl")
                if (startHtml != null) {
                    loadStartHtml(startHtml)
                } else if (ruleContent.isNullOrBlank() || rssSource!!.singleUrl) {
                    loadUrl(openUrl, origin)
                } else if (openUrl != null) {
                    val rssArticle = appDb.rssArticleDao.getByLink(origin, openUrl) ?: RssArticle(
                        origin, title, title, link = openUrl)
                    loadContent(rssArticle, ruleContent)
                }
            }
        }.onSuccess {
            success?.invoke()
        }.onFinally {
            upStarMenuData.postValue(true)
        }
    }

    private suspend fun loadUrl(url: String?, baseUrl: String) {
        val analyzeUrl = AnalyzeUrl(
            mUrl = url ?: baseUrl,
            baseUrl = baseUrl,
            source = rssSource,
            coroutineContext = currentCoroutineContext(),
            hasLoginHeader = false
        )
        urlLiveData.postValue(analyzeUrl)
    }

    private fun loadContent(rssArticle: RssArticle, ruleContent: String) {
        val source = rssSource ?: return
        // NB-10：后发优先 + 身份校验（快速切篇时旧正文不再覆盖当前文章，也不写库）
        val token = ++contentToken
        val expectedLink = rssArticle.link
        Rss.getContent(viewModelScope, rssArticle, ruleContent, source)
            .onSuccess(IO) { body ->
                if (ReadRssContentGuard.isStale(token, contentToken, expectedLink, this@ReadRssViewModel.rssArticle?.link)) {
                    AppLog.putEvent("rss", "stale_discard", AppLog.RESULT_SKIP, extras = mapOf("scene" to "read"))
                    return@onSuccess
                }
                // REQ-11 / tasks 2.2：type=0（网页模式）下若正文应转视频播放器，则自动跳转内置播放器。
                //
                // 检测作用于 **ruleContent 解析后的输出**（`Rss.getContentAwait` 返回的就是规则结果），
                // 而不是原始响应 HTML —— 用户口径（2026-09-27）：「内容规则解析后可能有视频标签，
                // 而不是刚开始就有的情况」；解析结果还可能是**规则直抽的直链地址**（无标签），
                // 两者都由 `RssVideoDetector.detectVideoInBody` 覆盖。
                //
                // §14.2 T2 四条防火墙：① **只读**（不改 body）② **不阻断落库**
                // ③ **可开关**（`AppConfig.rssAutoVideoToPlayer`，默认开）④ 仅在本条链路内生效。
                //
                // 诊断日志（2026-09-27 用户要求：功能优化须留可定位日志）：
                // 每次正文加载输出**一行**判定结论（开关态 / 是否命中 / 命中形态 / 正文长度 / 文章 hash），
                // 供真机日志排查「为何没转播放器」；URL 一律不落日志（按输出安全规范用 hash 代替）。
                val autoVideoEnabled = AppConfig.rssAutoVideoToPlayer
                val directVideoUrl = RssVideoDetector.looksLikeDirectVideoUrl(body)
                val detected = autoVideoEnabled && RssVideoDetector.detectVideoInBody(body)
                AppLog.putInfo(
                    "RssVideoDetect: 开关=$autoVideoEnabled, 命中=$detected, 直链=$directVideoUrl, " +
                        "bodyLen=${body.length}, articleHash=${rssArticle.link.hashCode()}"
                )
                if (detected) {
                    // 播放上下文走单一写入点（与 ReadRss 两条既有路由同源）。
                    //
                    // 2026-09-27 用户报障修复：本路由此前只有「单篇文章」上下文，单一写入点内的
                    // W2 兜底（`rssArticles ?: listOf(rssArticle)`）会让列表退化为 **1 篇**，
                    // 击穿播放器侧 `size > 1` 的文章模式判定（VideoFragment.isArticleMode /
                    // VideoPlayerActivity 的 hasPrev/hasNext）⇒ **沉浸式上下滑切视频 与
                    // 传统式上一部下一部同时失效**。此处按列表页同口径（flowByOriginSort 的
                    // 同 SQL：同源 + 同分类）补齐完整文章列表。
                    val contextArticles = runCatching {
                        appDb.rssArticleDao.getListByOriginSort(rssArticle.origin, rssArticle.sort)
                    }.getOrDefault(emptyList()).toMutableList()
                    // 本判定早于落库（§14.2 T2 防火墙②：不阻断落库）⇒ 首读文章可能尚未入库，
                    // 须补入并置首，否则单一写入点按 link 匹配失败会兜底 index=0 而指向别的文章
                    if (contextArticles.none { it.link == rssArticle.link }) {
                        contextArticles.add(0, rssArticle)
                    }
                    ReadRss.prepareVideoPlayContext(
                        rssArticle,
                        rssArticles = contextArticles,
                        sortName = rssArticle.sort
                    )
                    appCtx.startActivity<VideoPlayerActivity> {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra("sourceKey", rssArticle.origin)
                        putExtra("sourceType", SourceType.rss)
                        putExtra("record", rssArticle.link)
                        putExtra("videoTitle", rssArticle.title)
                    }
                }
                rssArticle.description = body
                appDb.rssArticleDao.insert(rssArticle)
                rssStar?.let {
                    it.description = body
                    appDb.rssStarDao.insert(it)
                }
                this@ReadRssViewModel.rssArticle = rssArticle
                contentLiveData.postValue(body)
            }.onError {
                contentLiveData.postValue("加载正文失败\n${it.stackTraceToString()}")
            }
    }

    fun refresh(finish: () -> Unit) {
        val rssArticle = rssArticle ?: return finish.invoke()
        if (!rssArticle.description.isNullOrBlank()) {
            return finish.invoke()
        }
        val rssSource = rssSource ?: let {
            appCtx.toastOnUi("订阅源不存在")
            return finish.invoke()
        }
        val ruleContent = rssSource.ruleContent
        if (!ruleContent.isNullOrBlank()) {
            loadContent(rssArticle, ruleContent)
        } else {
            finish.invoke()
        }
    }

    fun favorite() {
        execute {
            rssStar?.let {
                appDb.rssStarDao.delete(it.origin, it.link)
                rssStar = null
            } ?: rssArticle?.toStar()?.let {
                appDb.rssStarDao.insert(it)
                rssStar = it
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun addFavorite() {
        execute {
            rssStar ?: rssArticle?.toStar()?.let {
                appDb.rssStarDao.insert(it)
                rssStar = it
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun updateFavorite() {
        execute {
            rssArticle?.toStar()?.let {
                appDb.rssStarDao.update(it)
                rssStar = it
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun delFavorite() {
        execute {
            rssStar?.let {
                appDb.rssStarDao.delete(it.origin, it.link)
                rssStar = null
            }
        }.onSuccess {
            upStarMenuData.postValue(true)
        }
    }

    fun saveImage(webPic: String?, uri: Uri) {
        webPic ?: return
        execute {
            val fileName = "${AppConst.fileNameFormat.format(Date(System.currentTimeMillis()))}.jpg"
            val byteArray = webData2bitmap(webPic) ?: throw NoStackTraceException("NULL")
            uri.writeBytes(context, fileName, byteArray)
        }.onError {
            ACache.get().remove(imagePathKey)
            context.toastOnUi("保存图片失败:${it.localizedMessage}")
        }.onSuccess {
            context.toastOnUi("保存成功")
        }
    }

    private suspend fun webData2bitmap(data: String): ByteArray? {
        return if (URLUtil.isValidUrl(data)) {
            okHttpClient.newCallResponseBody {
                url(data)
            }.bytes()
        } else {
            // 3.3.3：统一走宽容解码单源（URL-safe/补填充/百分号转义/畸形清洗 + 32MB 上限）。
            // 原实现 `data.split(",")[1]` + 严格 `Base64.decode` ⇒ 无逗号会越界、畸形载荷直接抛异常
            decodeTolerantBase64(data.substringAfter(',', data))
        }
    }

    fun clHtml(content: String, style: String?): String {
        val htmlBuilder = StringBuilder(content.length + JS_URL.length + 200)
        if (hasPreloadJs) {
            val headIndex = content.indexOf("<head>")
            if (headIndex >= 0) {
                htmlBuilder.append(content, 0, headIndex + 6)
                htmlBuilder.append(JS_URL)
                htmlBuilder.append(content, headIndex + 6, content.length)
            } else {
                htmlBuilder.append("<head>").append(JS_URL).append("</head>")
                htmlBuilder.append(content)
            }
        } else {
            htmlBuilder.append(content)
        }
        val styleEndIndex = htmlBuilder.indexOf("</style>")
        return if (styleEndIndex >= 0) {
            if (!style.isNullOrBlank()) {
                htmlBuilder.insert(styleEndIndex + 8, "<style>$style</style>").toString()
            } else {
                htmlBuilder.toString()
            }
        } else {
            val finalStyle = style.takeIf { !it.isNullOrBlank() } ?:
            "img{max-width:100% !important; width:auto; height:auto;}video{object-fit:fill; max-width:100% !important; width:auto; height:auto;}body{word-wrap:break-word; height:auto;max-width: 100%; width:auto;}"
            val headEndIndex = htmlBuilder.indexOf("</head>")
            if (headEndIndex >= 0) {
                htmlBuilder.insert(headEndIndex, "<style>$finalStyle</style>").toString()
            } else {
                htmlBuilder.insert(0, "<style>$finalStyle</style>").toString()
            }
        }
    }

    private fun loadStartHtml(startHtml: String) {
        val source = rssSource ?: return
        execute {
            val javascript = rssSource?.startJs
            var processedHtml = if (!javascript.isNullOrBlank()) {
                val bodyEndIndex = startHtml.indexOf("</body>")
                if (bodyEndIndex >= 0) {
                    StringBuilder(startHtml.length + javascript.length + 20)
                        .append(startHtml, 0, bodyEndIndex)
                        .append("<script>$javascript</script>")
                        .append(startHtml, bodyEndIndex, startHtml.length)
                        .toString()
                } else {
                    StringBuilder(startHtml.length + javascript.length + 25)
                        .append("<body>")
                        .append(startHtml)
                        .append("<script>$javascript</script>")
                        .append("</body>")
                        .toString()
                }
            } else {
                startHtml
            }
            processedHtml = clHtml(processedHtml, source.startStyle ?: source.style)
            htmlLiveData.postValue(processedHtml)
        }
    }

    @Synchronized
    fun readAloud(text: String) {
        if (tts == null) {
            tts = TTS().apply {
                setSpeakStateListener(object : TTS.SpeakStateListener {
                    override fun onStart() {
                        upTtsMenuData.postValue(true)
                    }

                    override fun onDone() {
                        upTtsMenuData.postValue(false)
                    }
                })
            }
        }
        tts?.speak(text)
    }

    override fun onCleared() {
        super.onCleared()
        tts?.clearTts()
    }

}

/**
 * 阅读页标题回退（纯函数）：Intent 显式 title 优先，空白/缺失时回退订阅源名，二者皆空返回空串。
 *
 * 缺陷背景：原实现 `intent title ?: rssSource!!.sourceName` 在 `rssSource` 赋值之前执行，
 * 历史记录 title 为空时直接 NPE（协程内被吞，阅读页无标题无正文且无提示）。
 */
internal fun rssReadTitle(intentTitle: String?, sourceName: String?): String =
    intentTitle?.takeIf { it.isNotBlank() } ?: sourceName.orEmpty()
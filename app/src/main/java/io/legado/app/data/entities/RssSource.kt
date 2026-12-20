package io.legado.app.data.entities

import android.os.Parcelable
import android.webkit.JavascriptInterface
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.google.gson.annotations.SerializedName
import io.legado.app.constant.AppPattern
import io.legado.app.utils.splitNotBlank
import kotlinx.parcelize.Parcelize

@Parcelize
@Entity(tableName = "rssSources", indices = [(Index(value = ["sourceUrl"], unique = false))])
data class RssSource(
    @PrimaryKey
    var sourceUrl: String = "",
    // 名称
    var sourceName: String = "",
    // 图标
    var sourceIcon: String = "",
    // 分组
    var sourceGroup: String? = null,
    // 注释
    var sourceComment: String? = null,
    // 是否启用
    var enabled: Boolean = true,
    // 自定义变量说明
    var variableComment: String? = null,
    // js库
    override var jsLib: String? = null,
    // 启用okhttp CookieJAr 自动保存每次请求的cookie
    @ColumnInfo(defaultValue = "0")
    override var enabledCookieJar: Boolean? = true,
    /**并发率**/
    override var concurrentRate: String? = null,
    /**请求头**/
    override var header: String? = null,
    /**登录地址**/
    override var loginUrl: String? = null,
    /**登录Ui**/
    override var loginUi: String? = null,
    /**登录检测js**/
    var loginCheckJs: String? = null,
    /**封面解密js**/
    var coverDecodeJs: String? = null,
    /**分类Url**/
    var sortUrl: String? = null,
    /**是否单url源**/
    var singleUrl: Boolean = false,
    /*列表规则*/
    /**列表样式,0,1,2,3,4**/
    @ColumnInfo(defaultValue = "0")
    var articleStyle: Int = 0,
    /**列表规则**/
    var ruleArticles: String? = null,
    /**下一页规则**/
    var ruleNextPage: String? = null,
    /**标题规则**/
    var ruleTitle: String? = null,
    /**发布日期规则**/
    var rulePubDate: String? = null,
    /*webView规则*/
    /**描述规则**/
    var ruleDescription: String? = null,
    /**图片规则**/
    var ruleImage: String? = null,
    /**链接规则**/
    var ruleLink: String? = null,
    /**正文规则**/
    var ruleContent: String? = null,
    /**多线路规则：从详情页采集线路列表（线路名），仅type=2视频源使用，支持CSS/JSONPath/XPath/JS**/
    var ruleRoutes: String? = null,
    /**多集规则：从详情页采集集数列表（集数标题+播放页URL），仅type=2视频源使用，支持CSS/JSONPath/XPath/JS，支持{routeIndex}/{routeIndex+1}占位符**/
    var ruleEpisodes: String? = null,
    /**单文件 JS 订阅源脚本（非空即视为 JS 订阅源，走 RssJsSourceBook 分流；契约见 design.md AD-04）**/
    @SerializedName("mainJs")
    var mainJs: String? = null,
    /**正文url白名单**/
    var contentWhitelist: String? = null,
    /**正文url黑名单**/
    var contentBlacklist: String? = null,
    /**
     * 跳转url拦截,
     * js, 返回true拦截,js变量url,可以通过js打开url,比如调用阅读搜索,添加书架等,简化规则写法,不用webView js注入
     * **/
    var shouldOverrideUrlLoading: String? = null,
    /**webView样式**/
    var style: String? = null,
    @ColumnInfo(defaultValue = "1")
    var enableJs: Boolean = true,
    @ColumnInfo(defaultValue = "1")
    var loadWithBaseUrl: Boolean = true,
    /**注入js**/
    var injectJs: String? = null,
    /**提前预注入js**/
    var preloadJs: String? = null,
    /**web形式起始页**/
    var startHtml: String? = null,
    var startStyle: String? = null,
    var startJs: String? = null,
    /**是否输出web网页日志**/
    @ColumnInfo(defaultValue = "0")
    var showWebLog: Boolean = false,
    /*其它规则*/
    /**最后更新时间，用于排序**/
    @ColumnInfo(defaultValue = "0")
    var lastUpdateTime: Long = 0,
    @ColumnInfo(defaultValue = "0")
    var customOrder: Int = 0,
    /**类型 0网页，1图片，2视频**/
    @ColumnInfo(defaultValue = "0")
    var type: Int = 0,
    /**是否启用预加载**/
    @ColumnInfo(defaultValue = "0")
    var preload: Boolean = false,
    /**是否优先加载缓存**/
    @ColumnInfo(defaultValue = "1")
    var cacheFirst: Boolean = true,
    /**搜索url**/
    var searchUrl: String? = null,
    /**解析并发数(0=使用全局配置)*/
    @ColumnInfo(defaultValue = "0")
    var parseConcurrency: Int = 0,
    /**权重值(校验后回填,用于排序)*/
    @ColumnInfo(defaultValue = "0")
    var weight: Int = 0,
    /**AnalyzeUrl解析后的真实域名(host),校验时回填,UI分组用此字段优先于源URL截取*/
    var lastHost: String? = null,
    /**
     * R24.5：后台定时刷新间隔（小时；0 = 关闭，默认 0 ⇒ 存量源升级后零打扰）。
     * 与既有「规则更新时间」[lastUpdateTime] 是两回事：后者是源规则版本号（列表缓存 key/排序），
     * 不可被内容刷新覆盖，故内容刷新时间单独用 [lastRefreshTime]。
     */
    @ColumnInfo(defaultValue = "0")
    var updateInterval: Int = 0,
    /** R24.5：后台刷新到新文章时是否发汇总提醒（默认 false） */
    @ColumnInfo(defaultValue = "0")
    var notifyNew: Boolean = false,
    /** R24.5：上次后台/定时内容刷新完成时间（毫秒时间戳；0 = 从未） */
    @ColumnInfo(defaultValue = "0")
    var lastRefreshTime: Long = 0,
    /** R24.7：上次发出「新内容」提醒的时间（同源 24h 去重；0 = 从未） */
    @ColumnInfo(defaultValue = "0")
    var lastNotifyTime: Long = 0
) : Parcelable, BaseSource {

    @JavascriptInterface
    override fun getTag(): String {
        return sourceName
    }

    @JavascriptInterface
    override fun getKey(): String {
        return sourceUrl
    }

    override fun equals(other: Any?): Boolean {
        if (other is RssSource) {
            return other.sourceUrl == sourceUrl
        }
        return false
    }

    override fun hashCode() = sourceUrl.hashCode()

    fun equal(source: RssSource): Boolean {
        return equal(sourceUrl, source.sourceUrl)
                && equal(sourceName, source.sourceName)
                && equal(sourceIcon, source.sourceIcon)
                && enabled == source.enabled
                && equal(sourceGroup, source.sourceGroup)
                && enabledCookieJar == source.enabledCookieJar
                && equal(sourceComment, source.sourceComment)
                && equal(concurrentRate, source.concurrentRate)
                && equal(header, source.header)
                && equal(loginUrl, source.loginUrl)
                && equal(loginUi, source.loginUi)
                && equal(loginCheckJs, source.loginCheckJs)
                && equal(coverDecodeJs, source.coverDecodeJs)
                && equal(sortUrl, source.sortUrl)
                && singleUrl == source.singleUrl
                && articleStyle == source.articleStyle
                && equal(ruleArticles, source.ruleArticles)
                && equal(ruleNextPage, source.ruleNextPage)
                && equal(ruleTitle, source.ruleTitle)
                && equal(rulePubDate, source.rulePubDate)
                && equal(ruleDescription, source.ruleDescription)
                && equal(ruleLink, source.ruleLink)
                && equal(ruleContent, source.ruleContent)
                && enableJs == source.enableJs
                && loadWithBaseUrl == source.loadWithBaseUrl
                && equal(variableComment, source.variableComment)
                && equal(style, source.style)
                && equal(injectJs, source.injectJs)
                && equal(preloadJs, source.preloadJs)
                && equal(startHtml, source.startHtml)
                && equal(startStyle, source.startStyle)
                && equal(startJs, source.startJs)
                && showWebLog == source.showWebLog
                && type == source.type
                && preload == source.preload
                && cacheFirst == source.cacheFirst
                && equal(searchUrl, source.searchUrl)
                && equal(mainJs, source.mainJs)
                && parseConcurrency == source.parseConcurrency
                && weight == source.weight
                && equal(ruleRoutes, source.ruleRoutes)
                && equal(ruleEpisodes, source.ruleEpisodes)
                // R24.5：用户可配字段纳入「源是否变更」；运行态时间戳（lastRefreshTime/lastNotifyTime）不纳入
                && updateInterval == source.updateInterval
                && notifyNew == source.notifyNew
    }

    private fun equal(a: String?, b: String?): Boolean {
        return a == b || (a.isNullOrEmpty() && b.isNullOrEmpty())
    }

    fun getDisplayNameGroup(): String {
        return if (sourceGroup.isNullOrBlank()) {
            sourceName
        } else {
            String.format("%s (%s)", sourceName, sourceGroup)
        }
    }

    fun addGroup(groups: String): RssSource {
        sourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.toHashSet()?.let {
            it.addAll(groups.splitNotBlank(AppPattern.splitGroupRegex))
            // 2026-12-02：与 BookSource 对齐，用 Kotlin joinToString 代替 TextUtils.join
            //（后者在纯 JVM 单测下是默认值桩，会把分组写成 null；语义等价）。
            sourceGroup = it.joinToString(",")
        }
        if (sourceGroup.isNullOrBlank()) sourceGroup = groups
        return this
    }

    fun removeGroup(groups: String): RssSource {
        sourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.toHashSet()?.let {
            it.removeAll(groups.splitNotBlank(AppPattern.splitGroupRegex).toSet())
            sourceGroup = it.joinToString(",")
        }
        return this
    }

    /**
     * 判断是否包含指定分组
     * 参考 BookSource.hasGroup 实现
     */
    fun hasGroup(group: String): Boolean {
        sourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.toHashSet()?.let {
            return it.indexOf(group) != -1
        }
        return false
    }

    /**
     * 移除失效相关分组
     * 参考 BookSource.removeInvalidGroups 实现
     */
    fun removeInvalidGroups() {
        removeGroup(getInvalidGroupNames())
    }

    private fun getInvalidGroupNames(): String {
        return sourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.toHashSet()?.filter {
            "失效" in it || it == "校验超时"
        }?.joinToString() ?: ""
    }

    fun getDisplayVariableComment(otherComment: String): String {
        return if (variableComment.isNullOrBlank()) {
            otherComment
        } else {
            "${variableComment}\n$otherComment"
        }
    }

}

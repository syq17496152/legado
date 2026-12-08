package io.legado.app.data.entities

import androidx.room.DatabaseView
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.runBlocking


@DatabaseView(
    """select bookSourceUrl, bookSourceName, bookSourceGroup, customOrder, enabled, enabledExplore,
    (loginUrl is not null and trim(loginUrl) <> ''
     or (mainJs is not null and trim(mainJs) <> ''
         and loginUi is not null
         and replace(replace(replace(replace(loginUi, ' ', ''), char(9), ''), char(10), ''), char(13), '') not in ('', '[]'))) hasLoginUrl,
    lastUpdateTime, respondTime, weight,
    (searchUrl is not null and trim(searchUrl) <> ''
     or mainJs is not null and trim(mainJs) <> '') hasSearchUrl,
    (exploreUrl is not null and trim(exploreUrl) <> '') hasExploreUrl, eventListener, bookSourceType,
    (mainJs is not null and trim(mainJs) <> '') hasJs, lastHost
    from book_sources""",
    viewName = "book_sources_part"
)
data class BookSourcePart(
    // 地址，包括 http/https
    var bookSourceUrl: String = "",
    // 名称
    var bookSourceName: String = "",
    // 分组
    var bookSourceGroup: String? = null,
    // 手动排序编号
    var customOrder: Int = 0,
    // 是否启用
    var enabled: Boolean = true,
    // 启用发现
    var enabledExplore: Boolean = true,
    // 是否有登录地址（含 JS 源按 loginUi 判定）
    var hasLoginUrl: Boolean = false,
    // 最后更新时间，用于排序
    var lastUpdateTime: Long = 0,
    // 响应时间，用于排序
    var respondTime: Long = 180000L,
    // 智能排序的权重
    var weight: Int = 0,
    // 是否有搜索能力（含 JS 源）
    var hasSearchUrl: Boolean = false,
    // 是否有发现url
    var hasExploreUrl: Boolean = false,
    // 是否启用事件监听
    var eventListener: Boolean = false,
    // 书源类型
    var bookSourceType: Int = 0,
    // 是否为单文件 JS 书源
    var hasJs: Boolean = false,
    // AnalyzeUrl解析后的真实域名(host),校验时回填,UI分组用此字段优先于源URL截取
    var lastHost: String? = null
) {

    override fun hashCode(): Int {
        return bookSourceUrl.hashCode()
    }

    override fun equals(other: Any?): Boolean {
        return if (other is BookSourcePart) other.bookSourceUrl == bookSourceUrl else false
    }

    fun getDisPlayNameGroup(): String {
        return if (bookSourceGroup.isNullOrBlank()) {
            bookSourceName
        } else {
            String.format("%s (%s)", bookSourceName, bookSourceGroup)
        }
    }

    fun getBookSource(): BookSource? {
        return runBlocking(IO) { appDb.bookSourceDao.getBookSource(bookSourceUrl) }
    }

    fun addGroup(groups: String) {
        bookSourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.toHashSet()?.let {
            it.addAll(groups.splitNotBlank(AppPattern.splitGroupRegex))
            // 2026-12-02：与 BookSource/RssSource 对齐，用 Kotlin joinToString 代替 TextUtils.join
            //（后者在纯 JVM 单测下是默认值桩，会把分组写成 null；语义等价）。
            bookSourceGroup = it.joinToString(",")
        }
        if (bookSourceGroup.isNullOrBlank()) bookSourceGroup = groups
    }

    fun removeGroup(groups: String) {
        bookSourceGroup?.splitNotBlank(AppPattern.splitGroupRegex)?.toHashSet()?.let {
            it.removeAll(groups.splitNotBlank(AppPattern.splitGroupRegex).toSet())
            bookSourceGroup = it.joinToString(",")
        }
    }

}

fun List<BookSourcePart>.toBookSource(): List<BookSource> {
    return mapNotNull { it.getBookSource() }
}

package io.legado.app.ui.rss.search

import androidx.lifecycle.ViewModel

/**
 * 订阅文章详情页快照持有者（AD-10 / 5.4）。
 *
 * 用 ViewModel 而非 Activity 字段承载快照：横竖屏重建时 Activity 字段会丢，
 * 而 Holder 可能已被阅读页清空，导致详情页误判「无数据」直接 finish。
 */
class RssArticleInfoViewModel : ViewModel() {

    internal var snapshot: RssArticleSnapshot = RssArticleSnapshot()

}

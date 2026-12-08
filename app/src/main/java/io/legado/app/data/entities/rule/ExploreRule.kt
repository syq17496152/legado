package io.legado.app.data.entities.rule

import android.os.Parcelable
import com.google.gson.JsonDeserializer
import io.legado.app.utils.INITIAL_GSON
import kotlinx.parcelize.Parcelize

/**
 * 发现结果规则
 */
@Parcelize
data class ExploreRule(
    override var bookList: String? = null,
    override var name: String? = null,
    override var author: String? = null,
    override var intro: String? = null,
    override var kind: String? = null,
    override var lastChapter: String? = null,
    override var updateTime: String? = null,
    override var bookUrl: String? = null,
    override var coverUrl: String? = null,
    override var wordCount: String? = null,
    /**
     * 参数式翻页的参数名（W4-5.13 / R-MD3-02）。
     *
     * 仅当发现页地址是「纯 URL」时才生效（不含 `{{}}` / `<...>` / JS / 逗号参数段），
     * 此时服务端会按 `?page=2` 追加或替换（见 `ExplorePageParam`）。
     * 不填则默认 `page`；填了也不会影响含 `{{page}}` 的旧书源（两者互斥）。
     */
    var pageParam: String? = null
) : BookListRule, Parcelable {

    companion object {

        val jsonDeserializer = JsonDeserializer<ExploreRule?> { json, _, _ ->
            when {
                json.isJsonObject -> INITIAL_GSON.fromJson(json, ExploreRule::class.java)
                json.isJsonPrimitive -> INITIAL_GSON.fromJson(
                    json.asString,
                    ExploreRule::class.java
                )
                else -> null
            }
        }

    }

}
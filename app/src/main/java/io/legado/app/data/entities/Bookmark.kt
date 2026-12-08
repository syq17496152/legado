package io.legado.app.data.entities

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

@Parcelize
@Entity(
    tableName = "bookmarks",
    indices = [(Index(value = ["bookName", "bookAuthor"], unique = false))]
)
data class Bookmark(
    @PrimaryKey
    val time: Long = System.currentTimeMillis(),
    val bookName: String = "",
    val bookAuthor: String = "",
    var chapterIndex: Int = 0,
    var chapterPos: Int = 0,
    var chapterName: String = "",
    var bookText: String = "",
    var content: String = "",
    /**
     * W3-4.2（R-NS-01）：章内**源坐标**（替换规则生效前的规范化正文偏移，不含段首缩进）。
     *
     * [chapterPos] 仍是当前渲染坐标（老版本/老数据兼容）；`sourcePos < 0` 表示未知（历史书签），
     * 消费侧必须回退用 [chapterPos]。新书签同时写两者，替换规则开关后按 source 坐标还原，
     * 避免落点漂移。列默认值 `-1` 必须与 `migration_117_118` 的 `DEFAULT -1` 成对。
     */
    @ColumnInfo(defaultValue = "-1")
    var sourcePos: Int = -1
) : Parcelable
package io.legado.app.data.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * AD-04: 规则回收站实体（永久保留，用户手动还原/彻底删除/清空后才会消失）
 *
 * 注：`expireAt` 为**历史字段**（早期按 7 天过期设计），现已永久保留，不再参与清理判定；
 * 新写入记录固定为 0（语义：永久）。为避免 Room schema 变更，列保留不删。
 *
 * B7 规则回收站（参考 youfengknight_Legado_Max）
 */
@Entity(
    tableName = "source_recycle_bin",
    indices = [
        Index(value = ["type"]),
        Index(value = ["key"]),
        Index(value = ["expireAt"])
    ]
)
data class SourceRecycleBin(
    @PrimaryKey(autoGenerate = true)
    var id: Long = 0,
    var type: String = "",
    var key: String = "",
    var name: String = "",
    var groupName: String? = null,
    var payload: String = "",
    var deletedAt: Long = 0,
    var expireAt: Long = 0
)

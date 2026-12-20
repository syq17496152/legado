package io.legado.app.ui.feature.folderdesktop

import android.os.Parcelable
import io.legado.app.data.entities.BookGroup
import kotlinx.parcelize.Parcelize

/**
 * 桌面文件夹条目模型（三端共用）。
 *
 * - Folder：一个用户分组；[members] 保留全部成员，拼图只取前 gridSize² 项。
 * - Source：未归组的散落条目（订阅源 / 书源 / 书籍）。
 */
sealed interface FolderDesktopItem {
    val key: String

    @Parcelize
    data class Folder(
        val groupKey: String,
        val label: String,
        val members: List<FolderMosaicItem>,
        val customCover: String? = null,
    ) : FolderDesktopItem, Parcelable {
        override val key: String get() = "folder:$groupKey"
    }

    @Parcelize
    data class Source(
        val id: String,
        val label: String,
        val icon: String? = null,
        val cover: String? = null,
        val tileText: String? = null,
    ) : FolderDesktopItem, Parcelable {
        override val key: String get() = "source:$id"
    }
}

/** 拼图内的单个小图；icon/cover 二选一，tileText 为首字兜底（书源）。 */
@Parcelize
data class FolderMosaicItem(
    val key: String,
    val icon: String? = null,
    val cover: String? = null,
    val tileText: String? = null,
) : Parcelable

/** 拖拽落点操作（由宿主映射到各端 Kernel）。 */
sealed interface FolderDropOperation {
    data class Move(val sourceId: String, val targetFolderKey: String) : FolderDropOperation
    data class CreateFolder(val aId: String, val bId: String) : FolderDropOperation
    data class Merge(val fromKey: String, val toKey: String) : FolderDropOperation
}

/** 拖拽运行态（只在 UI 层使用）。 */
data class FolderDragUiState(
    val draggingKey: String? = null,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val hoverKey: String? = null,
) {
    val isDragging: Boolean get() = draggingKey != null
}

/** 拼图槽位：把全部成员切成前 N² 项，缺位由 UI 留空。 */
fun mosaicSlots(members: List<FolderMosaicItem>, gridSize: Int): List<FolderMosaicItem?> {
    val count = gridSize.coerceIn(2, 4) * gridSize.coerceIn(2, 4)
    return List(count) { index -> members.getOrNull(index) }
}

/**
 * 展开面板的成员呈现样式。
 * - [Cover]：1:1 大封面（书架=书封、发现=首字色块），沿用桌面拼图的视觉语言。
 * - [Icon]：宿主原有的小图标尺寸（订阅源列表 50dp），避免进入文件夹后图标被放大。
 */
enum class FolderMemberStyle { Cover, Icon }

/**
 * 书架文件夹成员判定：与 `BookDao.flowByGroup` 的分组口径保持一致。
 *
 * 内置分组（全部/本地/音频/视频/网络未分组/本地未分组）不是位掩码，必须按书籍类型与
 * 用户组归属判定；用户分组才按 `group` 位掩码判定。抽成纯函数以便 JVM 行为测试。
 *
 * @param bookGroupMask 书籍的 `group` 位掩码
 * @param userMask 全部用户分组 id 的位或（`BookGroupDao.idsSum` 同口径）
 */
fun folderGroupAccepts(
    groupId: Long,
    bookGroupMask: Long,
    userMask: Long,
    isLocal: Boolean,
    isAudio: Boolean,
    isVideo: Boolean,
    isUpdateError: Boolean = false,
): Boolean = when (groupId) {
    BookGroup.IdAll -> true
    BookGroup.IdLocal -> isLocal
    BookGroup.IdAudio -> isAudio
    BookGroup.IdVideo -> isVideo
    // 网络未分组：非本地/音频/视频，且不属于任何用户分组（对齐 flowNetNoGroup）
    BookGroup.IdNetNone -> !isLocal && !isAudio && !isVideo && (bookGroupMask and userMask) == 0L
    // 本地未分组：本地书且不属于任何用户分组（对齐 flowLocalNoGroup）
    BookGroup.IdLocalNone -> isLocal && (bookGroupMask and userMask) == 0L
    // 更新失败：type 带 updateError 位（对齐 flowUpdateError）
    BookGroup.IdError -> isUpdateError
    // 未分组不画成文件夹（原版根页语义由散落项承接）
    BookGroup.IdRoot -> false
    else -> groupId > 0L && (bookGroupMask and groupId) != 0L
}

/**
 * R45：文件夹展示序号映射（纯函数，可单测）：仅 [FolderDesktopItem.Folder] 按列表顺序从 0 赋序号，
 * 散落 [FolderDesktopItem.Source] 不占号；用于文件夹封面集合「顺序」模式按展示序号循环取图。
 */
fun folderOrdinals(items: List<FolderDesktopItem>): Map<String, Int> {
    val result = LinkedHashMap<String, Int>()
    var ordinal = 0
    items.forEach { item ->
        if (item is FolderDesktopItem.Folder && item.key !in result) {
            result[item.key] = ordinal++
        }
    }
    return result
}

package io.legado.app.ui.feature.folderdesktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/**
 * 拖拽命中判定（纯函数，单测直接覆盖）。
 *
 * 坐标系：手指在网格内容区的绝对坐标；targets 由 `LazyGridState.layoutInfo` 换算。
 */
data class FolderDragTargetRect(
    val key: String,
    val rect: Rect,
)

fun hitTestFolderDragTarget(
    finger: Offset,
    targets: List<FolderDragTargetRect>,
    excludeKey: String?,
): String? = targets.firstOrNull { target ->
    target.key != excludeKey && target.rect.contains(finger)
}?.key

/** 位移是否达到拖拽阈值。 */
fun isFolderDragStarted(totalDistance: Float, touchSlop: Float): Boolean =
    totalDistance >= touchSlop

/**
 * 长按判定：松手时**净位移**（按压点→松手点向量长度）未达阈值视为长按菜单。
 *
 * 必须用净位移，不能用逐帧路径长度累加：真实手指长按时的抖动会来回抵消，
 * 路径累加却随时间线性增长，几百毫秒就会超过阈值被误判成拖拽
 * （表现为「长按只剩拖动、原长按菜单消失」）。
 */
fun isFolderLongPress(netDistance: Float, slop: Float): Boolean =
    netDistance < slop

/**
 * 松手时是否按长按菜单处理（而不是拖拽落点）。
 *
 * 真机手指在长按/松手过程中必然有 1~2mm 漂移，只卡 12dp 会把菜单误判成拖拽
 * （表现为「卡片浮起+震动，但松手没有任何面板」）。因此判定放宽为两层：
 * - 净位移 < [menuSlop]：直接按长按；
 * - **未命中任何落点**且净位移 < [blankSlop]：视为抖动，同样按长按；
 * - 命中落点或位移更大，才交给拖拽/落点逻辑。
 */
fun shouldTreatAsLongPress(
    netDistance: Float,
    menuSlop: Float,
    hasDropTarget: Boolean,
    blankSlop: Float,
): Boolean = netDistance < menuSlop || (!hasDropTarget && netDistance < blankSlop)

/** 落点区位：中心=合并/进入；左右边缘=插入排序。 */
enum class FolderDropZone { Center, Before, After }

/**
 * 依据手指相对目标格子的水平位置判定区位：中间 50% = Center，左右各 25% = Before/After。
 * 手指不在目标格内时按 Center（交给原有合并/进入逻辑）。
 */
fun resolveDropZone(finger: Offset, target: Rect): FolderDropZone {
    if (!target.contains(finger) || target.width <= 0f) return FolderDropZone.Center
    val rel = (finger.x - target.left) / target.width
    return when {
        rel < 0.25f -> FolderDropZone.Before
        rel > 0.75f -> FolderDropZone.After
        else -> FolderDropZone.Center
    }
}

/**
 * 依据拖拽项与落点解析操作；落点为空或非法组合返回 null（表示取消）。
 */
fun resolveFolderDrop(
    dragging: FolderDesktopItem,
    targetKey: String?,
    itemsByKey: Map<String, FolderDesktopItem>,
): FolderDropOperation? {
    if (targetKey == null) return null
    val target = itemsByKey[targetKey] ?: return null
    return when (dragging) {
        is FolderDesktopItem.Source -> when (target) {
            is FolderDesktopItem.Folder ->
                FolderDropOperation.Move(dragging.id, target.groupKey)
            is FolderDesktopItem.Source ->
                if (target.id == dragging.id) null
                else FolderDropOperation.CreateFolder(dragging.id, target.id)
        }

        is FolderDesktopItem.Folder -> when (target) {
            is FolderDesktopItem.Folder ->
                if (target.groupKey == dragging.groupKey) null
                else FolderDropOperation.Merge(dragging.groupKey, target.groupKey)
            is FolderDesktopItem.Source -> null
        }
    }
}

/**
 * 面板成员落点方向：成员面板内任意位置都可排序（同层同类只有成员）。
 * 边缘区沿用 Before/After；中心区按松手点相对目标中心的左右半区判定插入方向。
 */
fun resolveMemberDropAfter(zone: FolderDropZone, finger: Offset, target: Rect): Boolean =
    when (zone) {
        FolderDropZone.After -> true
        FolderDropZone.Before -> false
        FolderDropZone.Center -> finger.x >= target.left + target.width / 2f
    }

/**
 * 排序请求（独立于 [FolderDropOperation]，避免影响三端既有落点写库逻辑）。
 *
 * @param fromKey 被拖项 key（Source 为 `source:id`，Folder 为 `folder:groupKey`）
 * @param toKey 目标同层项 key
 * @param after true=放到目标之后，false=之前
 * @param isFolder 是否为文件夹换位（否则为同一文件夹/顶层内条目排序）
 */
data class FolderReorderRequest(
    val fromKey: String,
    val toKey: String,
    val after: Boolean,
    val isFolder: Boolean,
)

/**
 * 解析边缘落点的排序请求：仅「同层同类」才产生排序（源↔源、文件夹↔文件夹）；
 * 跨类型（源→文件夹等）返回 null，交由调用方维持原行为。
 */
fun resolveFolderReorder(
    dragging: FolderDesktopItem,
    targetKey: String?,
    itemsByKey: Map<String, FolderDesktopItem>,
    zone: FolderDropZone,
): FolderReorderRequest? {
    if (zone == FolderDropZone.Center || targetKey == null) return null
    val target = itemsByKey[targetKey] ?: return null
    val after = zone == FolderDropZone.After
    return when (dragging) {
        is FolderDesktopItem.Source -> when (target) {
            is FolderDesktopItem.Source ->
                if (target.id == dragging.id) null
                else FolderReorderRequest(dragging.key, target.key, after, isFolder = false)
            is FolderDesktopItem.Folder -> null
        }
        is FolderDesktopItem.Folder -> when (target) {
            is FolderDesktopItem.Folder ->
                if (target.groupKey == dragging.groupKey) null
                else FolderReorderRequest(dragging.key, target.key, after, isFolder = true)
            is FolderDesktopItem.Source -> null
        }
    }
}

/**
 * 拖到空白处：按同类最后一项「插入其后」（拖到末尾语义）。
 *
 * 混合列表（文件夹在前、散落项在后）中，文件夹只与文件夹比、条目只与条目比；
 * 已被拖项本身不参与目标候选。
 */
fun resolveBlankDropToEnd(
    dragging: FolderDesktopItem,
    items: List<FolderDesktopItem>,
): FolderReorderRequest? {
    val sameType = items.filter { candidate ->
        when (dragging) {
            is FolderDesktopItem.Folder ->
                candidate is FolderDesktopItem.Folder && candidate.key != dragging.key
            is FolderDesktopItem.Source ->
                candidate is FolderDesktopItem.Source && candidate.key != dragging.key
        }
    }
    val last = sameType.lastOrNull() ?: return null
    return FolderReorderRequest(
        fromKey = dragging.key,
        toKey = last.key,
        after = true,
        isFolder = dragging is FolderDesktopItem.Folder,
    )
}

/**
 * 通用同层换位：把 [fromKey] 移动到 [toKey] 之前/之后，返回新列表（不修改入参）。
 *
 * 三端排序写库共用：源/文件夹先按当前顺序展开为列表，换位后按下标重写顺序字段。
 * 任一 key 不存在或二者相同 ⇒ 返回 null（调用方据此跳过写库）。
 */
fun <T> reorderByKey(
    items: List<T>,
    fromKey: String,
    toKey: String,
    after: Boolean,
    keyOf: (T) -> String,
): List<T>? {
    val fromIdx = items.indexOfFirst { keyOf(it) == fromKey }
    if (fromIdx < 0) return null
    val list = items.toMutableList()
    val moving = list.removeAt(fromIdx)
    val targetIdx = list.indexOfFirst { keyOf(it) == toKey }
    if (targetIdx < 0) return null
    val insert = (if (after) targetIdx + 1 else targetIdx).coerceIn(0, list.size)
    list.add(insert, moving)
    return list
}

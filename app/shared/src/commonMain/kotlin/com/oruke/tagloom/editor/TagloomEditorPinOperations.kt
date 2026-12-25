package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions

/**
 * 返回当前工作区已置顶的非系统笔记列表，按 `pinnedOrder` 升序排列，再按最近更新时间倒序稳定兜底。
 *
 * @return 有序置顶笔记集合，供左侧边栏「置顶」分区直接渲染。
 */
internal fun TagloomEditorState.pinnedDocuments(): List<EditorDocument> = documents
    .filter { doc -> !SystemDatabaseDefinitions.isProtectedSystemPage(doc.id) && doc.note.pinned }
    .sortedWith(
        compareBy<EditorDocument> { it.note.pinnedOrder ?: Long.MAX_VALUE }
            .thenByDescending { it.updatedAt }
            .thenBy { it.id.value },
    )

/**
 * 切换指定笔记的置顶状态，并为其分配单调递增的末尾排序权重；标记文档为 `dirty` 供调用方立即落盘同步。
 *
 * @param documentId 目标笔记 ID。
 * @return 变更后的 [EditorDocument]；文档不存在时返回 `null`。
 */
internal fun TagloomEditorState.togglePinDocument(documentId: ObjectId): EditorDocument? {
    val index = documents.indexOfFirst { it.id == documentId }
    if (index < 0) return null
    val current = documents[index]
    val nextPinned = !current.note.pinned
    val nextOrder = if (nextPinned) {
        val maxOrder = documents
            .filter { it.note.pinned && it.id != documentId }
            .mapNotNull { it.note.pinnedOrder }
            .maxOrNull() ?: 0L
        maxOrder + 10L
    } else {
        null
    }
    val updated = current.copy(
        note = current.note.copy(pinned = nextPinned, pinnedOrder = nextOrder),
        dirty = true,
    )
    documents[index] = updated
    return updated
}

/**
 * 在侧栏「置顶」分区内将目标笔记向上（`delta < 0`）或向下（`delta > 0`）移动一位，并重排规范化连续权重。
 *
 * @param documentId 目标置顶笔记 ID。
 * @param delta 位移方向（`-1` 上移，`+1` 下移）。
 * @return 本次因重排而发生 `pinnedOrder` 变化的全部 [EditorDocument]，供调用方批量持久化。
 */
internal fun TagloomEditorState.movePinnedDocument(
    documentId: ObjectId,
    delta: Int,
): List<EditorDocument> {
    if (delta == 0) return emptyList()
    val ordered = pinnedDocuments().toMutableList()
    val currentIndex = ordered.indexOfFirst { it.id == documentId }
    if (currentIndex < 0) return emptyList()
    val targetIndex = (currentIndex + delta).coerceIn(0, ordered.lastIndex)
    if (targetIndex == currentIndex) return emptyList()

    val moved = ordered.removeAt(currentIndex)
    ordered.add(targetIndex, moved)

    val mutated = mutableListOf<EditorDocument>()
    ordered.forEachIndexed { position, doc ->
        val desiredOrder = (position + 1L) * 10L
        if (doc.note.pinnedOrder != desiredOrder) {
            val docIdx = documents.indexOfFirst { it.id == doc.id }
            if (docIdx >= 0) {
                val updated = documents[docIdx].copy(
                    note = documents[docIdx].note.copy(pinned = true, pinnedOrder = desiredOrder),
                    dirty = true,
                )
                documents[docIdx] = updated
                mutated += updated
            }
        }
    }
    return mutated
}

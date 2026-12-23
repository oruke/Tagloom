package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.ObjectId

/**
 * 判断当前选中笔记是否可执行撤销操作。
 */
val TagloomEditorState.canUndo: Boolean
    get() = undoHistory.canUndo(selectedDocumentId)

/**
 * 判断当前选中笔记是否可执行重做操作。
 */
val TagloomEditorState.canRedo: Boolean
    get() = undoHistory.canRedo(selectedDocumentId)

/**
 * 撤销当前选中笔记的最近一步编辑，并恢复对应的光标或选区落点。
 *
 * @return 成功执行撤销时返回 `true`；当前无历史记录返回 `false`。
 */
fun TagloomEditorState.undo(): Boolean {
    val documentId = selectedDocumentId ?: return false
    val index = documents.indexOfFirst { it.id == documentId }
    if (index < 0) return false
    val current = documents[index]
    val previous = undoHistory.undo(documentId, current.note, selection) ?: return false
    documents[index] = current.copy(
        note = previous.note,
        updatedAt = currentEditorTimestamp(),
        dirty = true,
        draftVersion = current.draftVersion + 1L,
    )
    restoreSelectionAndCursor(previous.selection, previous.note)
    return true
}

/**
 * 重做当前选中笔记最近被撤销的一步编辑，并恢复对应的光标或选区落点。
 *
 * @return 成功执行重做时返回 `true`；当前无重做记录返回 `false`。
 */
fun TagloomEditorState.redo(): Boolean {
    val documentId = selectedDocumentId ?: return false
    val index = documents.indexOfFirst { it.id == documentId }
    if (index < 0) return false
    val current = documents[index]
    val next = undoHistory.redo(documentId, current.note, selection) ?: return false
    documents[index] = current.copy(
        note = next.note,
        updatedAt = currentEditorTimestamp(),
        dirty = true,
        draftVersion = current.draftVersion + 1L,
    )
    restoreSelectionAndCursor(next.selection, next.note)
    return true
}

/**
 * 恢复历史快照关联的选区与目标输入块焦点。
 *
 * @param targetSelection 历史记录中的选区。
 * @param restoredNote 恢复后的权威 Note。
 */
private fun TagloomEditorState.restoreSelectionAndCursor(
    targetSelection: EditorSelection,
    restoredNote: com.oruke.tagloom.core.model.Note,
) {
    val targetBlockId = targetSelection.blockId
    val blockExists = targetBlockId != null && restoredNote.blocks.any { it.id == targetBlockId && !it.deleted }
    if (blockExists) {
        selection = targetSelection
        pendingCursorTarget = EditorCursorTarget(targetBlockId, targetSelection.end.coerceAtLeast(0))
    } else {
        selection = EditorSelection()
        pendingCursorTarget = null
    }
}

/**
 * 判断当前是否存在可后退的上一篇笔记。
 */
val TagloomEditorState.canNavigateBack: Boolean
    get() = peekBackDocument() != null

/**
 * 判断当前是否存在可前进的下一篇笔记。
 */
val TagloomEditorState.canNavigateForward: Boolean
    get() = peekForwardDocument() != null

/**
 * 预览后退一步将跳转到的笔记文档（不移动当前历史指针）。
 *
 * @return 目标 [EditorDocument]；无可后退目标时返回 `null`。
 */
fun TagloomEditorState.peekBackDocument(): EditorDocument? {
    val targetId = navigationHistory.peekBack { id -> documents.any { it.id == id } } ?: return null
    return documents.firstOrNull { it.id == targetId }
}

/**
 * 预览前进一步将跳转到的笔记文档（不移动当前历史指针）。
 *
 * @return 目标 [EditorDocument]；无可前进目标时返回 `null`。
 */
fun TagloomEditorState.peekForwardDocument(): EditorDocument? {
    val targetId = navigationHistory.peekForward { id -> documents.any { it.id == id } } ?: return null
    return documents.firstOrNull { it.id == targetId }
}

/**
 * 沿访问历史后退到上一篇仍存在的笔记。
 *
 * @return 目标笔记 ID；无法后退时返回 `null`。
 */
fun TagloomEditorState.navigateBack(): ObjectId? {
    val targetId = navigationHistory.goBack { id -> documents.any { it.id == id } } ?: return null
    selectDocumentWithoutRecordingHistory(targetId)
    return targetId
}

/**
 * 沿访问历史前进到下一篇仍存在的笔记。
 *
 * @return 目标笔记 ID；无法前进时返回 `null`。
 */
fun TagloomEditorState.navigateForward(): ObjectId? {
    val targetId = navigationHistory.goForward { id -> documents.any { it.id == id } } ?: return null
    selectDocumentWithoutRecordingHistory(targetId)
    return targetId
}

/**
 * 请求把键盘焦点平滑拉回当前笔记的标题输入框末尾。
 */
internal fun TagloomEditorState.requestFocusTitleEnd() {
    pendingTitleFocusVersion += 1L
}

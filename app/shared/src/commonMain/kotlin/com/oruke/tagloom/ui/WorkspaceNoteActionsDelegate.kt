package com.oruke.tagloom.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.index.SearchEngine
import com.oruke.tagloom.platform.WorkspaceGateway
import com.oruke.tagloom.platform.WorkspaceSearchHit

/**
 * 暂存侧边栏右键删除后等待用户撤销或超时正式落盘的笔记快照。
 */
internal data class PendingDeletedNote(
    /** 被暂存删除的完整内存文档快照。 */
    val document: EditorDocument,
    /** 删除前位于编辑列表的原始下标。 */
    val originalIndex: Int,
)

/**
 * 封装笔记级延迟可撤销删除、任意笔记即时落盘与命令面板全文检索委托，避免主控制器过度膨胀。
 *
 * 延迟删除严格遵循权威快照原则：用户在撤销窗内点击「撤销」时零成本原位恢复；
 * 撤销窗关闭、触发下一次删除或锁定工作区前，再通过统一 [WorkspaceGateway.deleteNote] 持久化加密 tombstone。
 *
 * @param gateway 已解锁工作区权威事务网关。
 * @param editorState 当前会话编辑器状态。
 * @param searchEngine 可重建加密全文索引检索引擎。
 * @param onNoteDeleted 笔记正式提交删除后的清理回调。
 */
internal class WorkspaceNoteActionsDelegate(
    /** 已解锁工作区权威事务网关。 */
    private val gateway: WorkspaceGateway,
    /** 当前解锁会话编辑器状态。 */
    private val editorState: TagloomEditorState,
    /** 可重建加密全文索引检索引擎。 */
    private val searchEngine: SearchEngine,
    /** 笔记从列表移出后的外部索引命中清理回调。 */
    private val onNoteRemoved: (ObjectId) -> Unit,
) {
    /** 当前处于撤销窗口期、尚未正式写盘 tombstone 的待删笔记。 */
    var pendingDeletedNote: PendingDeletedNote? by mutableStateOf(null)
        private set

    /**
     * 将指定笔记移入可撤销延迟删除暂存区；若此前已有未提交待删项，先将其正式写盘。
     *
     * @param documentId 目标笔记 ID。
     * @return 本次暂存的待删记录；目标不存在时返回 `null`。
     */
    suspend fun stageDeleteNote(documentId: ObjectId): PendingDeletedNote? {
        commitPendingDelete()
        val index = editorState.documents.indexOfFirst { it.id == documentId }
        if (index < 0) return null
        val target = editorState.documents[index]
        val staged = PendingDeletedNote(document = target, originalIndex = index)
        editorState.removeDocument(documentId)
        onNoteRemoved(documentId)
        pendingDeletedNote = staged
        return staged
    }

    /**
     * 撤销当前暂存中的笔记删除，将其原位无损恢复并重新选中。
     *
     * @return 被恢复的待删记录；无暂存项时返回 `null`。
     */
    fun undoPendingDelete(): PendingDeletedNote? {
        val staged = pendingDeletedNote ?: return null
        pendingDeletedNote = null
        editorState.restoreDocument(staged.document, staged.originalIndex)
        return staged
    }

    /**
     * 正式提交暂存区中已持久化笔记的删除 tombstone；草稿直接丢弃即可。
     *
     * @param expectedId 若非空则仅当当前暂存笔记 ID 匹配时提交，避免旧超时回调误删后续待删项。
     */
    suspend fun commitPendingDelete(expectedId: ObjectId? = null) {
        val staged = pendingDeletedNote ?: return
        if (expectedId != null && staged.document.id != expectedId) return
        pendingDeletedNote = null
        if (staged.document.persisted) {
            runCatching { gateway.deleteNote(staged.document.id) }
            onNoteRemoved(staged.document.id)
        }
    }

    /**
     * 将任意指定笔记的当前内存改动直接经加密事务落盘，供侧边栏右键重命名与 AI 权限切换使用。
     *
     * @param documentId 目标笔记 ID。
     * @return 保存成功时返回 `true`。
     */
    suspend fun saveDocumentById(documentId: ObjectId): Boolean {
        val current = editorState.documents.firstOrNull { it.id == documentId } ?: return false
        if (!current.dirty) return true
        return runCatching {
            val saved = gateway.saveNote(
                objectId = if (current.persisted) current.id else null,
                note = current.note,
                expectedRevision = current.revision,
            )
            editorState.acceptPersistedDocument(
                previousId = current.id,
                persistedDocument = EditorDocument(
                    id = saved.id,
                    note = saved.note,
                    revision = saved.revision,
                    createdAt = saved.createdAt,
                    updatedAt = saved.updatedAt,
                    persisted = true,
                    dirty = false,
                ),
            )
            true
        }.getOrDefault(false)
    }

    /**
     * 执行面向全局命令面板的轻量全文检索，返回带正文片段的命中列表。
     *
     * @param query 用户输入的搜索词。
     * @return 匹配到的工作区全文命中；空词或检索异常时返回空列表。
     */
    suspend fun searchQuickHits(query: String): List<WorkspaceSearchHit> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            searchEngine.search(SearchIndexQuery(text = trimmed)).map { hit ->
                WorkspaceSearchHit(hit.noteId, hit.title, hit.snippet)
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 清空内存暂存状态（工作区锁定前应先调用 [commitPendingDelete]）。
     */
    fun clear() {
        pendingDeletedNote = null
    }
}

/** 工作区会话级延迟删除、单篇落盘与命令面板全文检索委托上下文。 */
internal val LocalWorkspaceNoteActions = staticCompositionLocalOf<WorkspaceNoteActionsDelegate?> { null }

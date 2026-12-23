package com.oruke.tagloom.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import kotlin.time.TimeSource

/**
 * 区分编辑器撤销历史中连续打字与离散结构修改的记录策略。
 */
internal enum class EditorUndoEntryKind {
    /** 同一个 Block 内的连续正文输入，在时间窗口内自动合并为单条撤销步骤。 */
    TYPING,

    /** 块增删、拖拽排序、类型转换、标题、标签或属性等离散改动，始终独立入栈。 */
    DISCRETE,
}

/**
 * 保存一次可恢复的笔记编辑快照及对应的选区落点。
 */
internal data class EditorHistorySnapshot(
    /** 变更前的完整权威 Note 载荷。 */
    val note: Note,
    /** 变更前活动 Block 与字符偏移选区。 */
    val selection: EditorSelection,
)

/**
 * 维护当前解锁会话内按笔记隔离的撤销/重做栈（默认每篇笔记最多保留 80 步）。
 *
 * 历史栈只存在于内存中，锁定工作区时必须彻底清空；单块连续输入按 600ms 停顿自动合并，
 * 避免用户按一次 `Ctrl+Z` 只撤回单个字符。
 *
 * @param maxEntriesPerDocument 单篇笔记保留的最大撤销步数。
 * @param typingCoalesceWindowMillis 同块连续输入合并的时间窗口（毫秒）。
 * @param monotonicMillis 单调毫秒时钟，供测试注入确定性时间。
 */
internal class EditorUndoHistory(
    private val maxEntriesPerDocument: Int = DEFAULT_MAX_ENTRIES,
    private val typingCoalesceWindowMillis: Long = DEFAULT_TYPING_COALESCE_MILLIS,
    private val monotonicMillis: () -> Long = defaultMonotonicMillis(),
) {
    private class DocumentHistory {
        val undoStack = ArrayDeque<EditorHistorySnapshot>()
        val redoStack = ArrayDeque<EditorHistorySnapshot>()
        var lastTypingBlockId: BlockId? = null
        var lastTypingAtMillis: Long = 0L
    }

    private val histories = mutableMapOf<ObjectId, DocumentHistory>()

    /** 每次栈内容变化时自增，便于 Compose 界面响应式刷新撤销/重做可用态。 */
    var revision: Long by mutableLongStateOf(0L)
        private set

    /**
     * 在执行笔记修改前记录变更前快照。
     *
     * @param documentId 目标笔记 ID。
     * @param beforeNote 变更前 Note。
     * @param beforeSelection 变更前选区。
     * @param kind 本次改动属于连续输入还是离散动作。
     * @param coalesceBlockId 连续输入对应的 Block ID；离散改动传 `null`。
     */
    fun recordBeforeChange(
        documentId: ObjectId,
        beforeNote: Note,
        beforeSelection: EditorSelection,
        kind: EditorUndoEntryKind,
        coalesceBlockId: BlockId? = null,
    ) {
        val bucket = histories.getOrPut(documentId) { DocumentHistory() }
        val now = monotonicMillis()
        val shouldCoalesce = kind == EditorUndoEntryKind.TYPING &&
            coalesceBlockId != null &&
            bucket.lastTypingBlockId == coalesceBlockId &&
            bucket.undoStack.isNotEmpty() &&
            (now - bucket.lastTypingAtMillis) in 0L..typingCoalesceWindowMillis

        bucket.redoStack.clear()
        if (shouldCoalesce) {
            // 同一 Block 连续输入窗口内复用已有起点快照，仅推进合并时间点。
            bucket.lastTypingAtMillis = now
        } else {
            if (bucket.undoStack.size >= maxEntriesPerDocument) {
                bucket.undoStack.removeFirst()
            }
            bucket.undoStack.addLast(EditorHistorySnapshot(beforeNote, beforeSelection))
            if (kind == EditorUndoEntryKind.TYPING && coalesceBlockId != null) {
                bucket.lastTypingBlockId = coalesceBlockId
                bucket.lastTypingAtMillis = now
            } else {
                bucket.lastTypingBlockId = null
                bucket.lastTypingAtMillis = 0L
            }
        }
        revision += 1L
    }

    /**
     * 弹出最近一条撤销快照，并把当前状态推入重做栈。
     *
     * @param documentId 目标笔记 ID。
     * @param currentNote 当前 Note。
     * @param currentSelection 当前选区。
     * @return 待恢复的历史快照；无撤销记录时返回 `null`。
     */
    fun undo(
        documentId: ObjectId,
        currentNote: Note,
        currentSelection: EditorSelection,
    ): EditorHistorySnapshot? {
        val bucket = histories[documentId] ?: return null
        val previous = bucket.undoStack.removeLastOrNull() ?: return null
        if (bucket.redoStack.size >= maxEntriesPerDocument) {
            bucket.redoStack.removeFirst()
        }
        bucket.redoStack.addLast(EditorHistorySnapshot(currentNote, currentSelection))
        bucket.lastTypingBlockId = null
        bucket.lastTypingAtMillis = 0L
        revision += 1L
        return previous
    }

    /**
     * 弹出最近一条重做快照，并把当前状态压回撤销栈。
     *
     * @param documentId 目标笔记 ID。
     * @param currentNote 当前 Note。
     * @param currentSelection 当前选区。
     * @return 待重做的目标快照；无重做记录时返回 `null`。
     */
    fun redo(
        documentId: ObjectId,
        currentNote: Note,
        currentSelection: EditorSelection,
    ): EditorHistorySnapshot? {
        val bucket = histories[documentId] ?: return null
        val next = bucket.redoStack.removeLastOrNull() ?: return null
        if (bucket.undoStack.size >= maxEntriesPerDocument) {
            bucket.undoStack.removeFirst()
        }
        bucket.undoStack.addLast(EditorHistorySnapshot(currentNote, currentSelection))
        bucket.lastTypingBlockId = null
        bucket.lastTypingAtMillis = 0L
        revision += 1L
        return next
    }

    /**
     * 查询指定笔记当前是否可执行撤销。
     *
     * @param documentId 目标笔记 ID。
     * @return 撤销栈非空时返回 `true`。
     */
    fun canUndo(documentId: ObjectId?): Boolean {
        revision
        return documentId != null && histories[documentId]?.undoStack?.isNotEmpty() == true
    }

    /**
     * 查询指定笔记当前是否可执行重做。
     *
     * @param documentId 目标笔记 ID。
     * @return 重做栈非空时返回 `true`。
     */
    fun canRedo(documentId: ObjectId?): Boolean {
        revision
        return documentId != null && histories[documentId]?.redoStack?.isNotEmpty() == true
    }

    /**
     * 当新建草稿首次落盘并分配正式 ID 时迁移对应历史栈。
     *
     * @param previousId 旧草稿 ID。
     * @param persistedId 确认后的稳定 ID。
     */
    fun renameDocumentId(previousId: ObjectId, persistedId: ObjectId) {
        if (previousId == persistedId) return
        val existing = histories.remove(previousId) ?: return
        histories[persistedId] = existing
        revision += 1L
    }

    /**
     * 清理指定已移除笔记的历史栈。
     *
     * @param documentId 待清理笔记 ID。
     */
    fun removeDocument(documentId: ObjectId) {
        if (histories.remove(documentId) != null) {
            revision += 1L
        }
    }

    /**
     * 锁定或重载工作区时清空全部明文编辑历史。
     */
    fun clear() {
        if (histories.isNotEmpty()) {
            histories.clear()
            revision += 1L
        }
    }

    companion object {
        /** 单篇笔记默认最大撤销深度。 */
        const val DEFAULT_MAX_ENTRIES: Int = 80

        /** 同 Block 连续打字合并时间窗口（毫秒）。 */
        const val DEFAULT_TYPING_COALESCE_MILLIS: Long = 600L

        /**
         * 构造跨平台单调毫秒时钟。
         *
         * @return 返回自初始化起经过的毫秒数。
         */
        private fun defaultMonotonicMillis(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}

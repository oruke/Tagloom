package com.oruke.tagloom.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import com.oruke.tagloom.core.model.ObjectId

/**
 * 维护当前工作区解锁会话内的多笔记访问历史栈，支持浏览器式「后退 / 前进」穿梭。
 *
 * 自动跳过重复连续访问与已删除笔记，且只在内存中维护，锁定时随会话彻底清空。
 *
 * @param maxEntries 历史记录最大保留条数，默认 64 条。
 */
internal class NoteNavigationHistory(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val entries = mutableListOf<ObjectId>()
    private var cursor: Int = -1

    /** 历史栈发生任意变化时自增，便于 Compose 顶栏按钮实时刷新可用态与提示标题。 */
    var revision: Long by mutableLongStateOf(0L)
        private set

    /**
     * 记录一次用户主动打开或切换到指定笔记的访问。
     *
     * 若当前指针不在末尾，先截断失效的前进分支；若与当前指针相同则直接忽略。
     *
     * @param documentId 目标笔记 ID。
     */
    fun visit(documentId: ObjectId) {
        if (cursor in entries.indices && entries[cursor] == documentId) return
        if (cursor < entries.lastIndex) {
            entries.subList(cursor + 1, entries.size).clear()
        }
        entries += documentId
        if (entries.size > maxEntries) {
            entries.removeAt(0)
        }
        cursor = entries.lastIndex
        revision += 1L
    }

    /**
     * 查询下一个有效后退目标笔记 ID（自动跳过已删除项），不移动当前指针。
     *
     * @param exists 校验目标笔记当前是否仍存在的断言函数。
     * @return 可后退目标 ID；无有效目标时返回 `null`。
     */
    fun peekBack(exists: (ObjectId) -> Boolean): ObjectId? {
        revision
        var index = cursor - 1
        while (index >= 0) {
            val candidate = entries[index]
            if (exists(candidate) && (cursor !in entries.indices || candidate != entries[cursor])) {
                return candidate
            }
            index -= 1
        }
        return null
    }

    /**
     * 查询下一个有效前进目标笔记 ID（自动跳过已删除项），不移动当前指针。
     *
     * @param exists 校验目标笔记当前是否仍存在的断言函数。
     * @return 可前进目标 ID；无有效目标时返回 `null`。
     */
    fun peekForward(exists: (ObjectId) -> Boolean): ObjectId? {
        revision
        var index = cursor + 1
        while (index <= entries.lastIndex) {
            val candidate = entries[index]
            if (exists(candidate) && (cursor !in entries.indices || candidate != entries[cursor])) {
                return candidate
            }
            index += 1
        }
        return null
    }

    /**
     * 执行后退并移动历史指针至最近一篇仍存在的先前笔记。
     *
     * @param exists 校验目标笔记当前是否仍存在。
     * @return 目标笔记 ID；无法后退时返回 `null`。
     */
    fun goBack(exists: (ObjectId) -> Boolean): ObjectId? {
        var index = cursor - 1
        while (index >= 0) {
            val candidate = entries[index]
            if (exists(candidate) && (cursor !in entries.indices || candidate != entries[cursor])) {
                cursor = index
                revision += 1L
                return candidate
            }
            index -= 1
        }
        return null
    }

    /**
     * 执行前进并移动历史指针至最近一篇仍存在的后续笔记。
     *
     * @param exists 校验目标笔记当前是否仍存在。
     * @return 目标笔记 ID；无法前进时返回 `null`。
     */
    fun goForward(exists: (ObjectId) -> Boolean): ObjectId? {
        var index = cursor + 1
        while (index <= entries.lastIndex) {
            val candidate = entries[index]
            if (exists(candidate) && (cursor !in entries.indices || candidate != entries[cursor])) {
                cursor = index
                revision += 1L
                return candidate
            }
            index += 1
        }
        return null
    }

    /**
     * 当草稿首次持久化更换 ID 时同步更新历史记录引用。
     *
     * @param previousId 旧草稿 ID。
     * @param persistedId 确认后的稳定 ID。
     */
    fun renameDocumentId(previousId: ObjectId, persistedId: ObjectId) {
        if (previousId == persistedId) return
        var changed = false
        for (index in entries.indices) {
            if (entries[index] == previousId) {
                entries[index] = persistedId
                changed = true
            }
        }
        if (changed) revision += 1L
    }

    /**
     * 清空全部访问历史（用于工作区锁定或重新加载）。
     */
    fun clear() {
        if (entries.isNotEmpty() || cursor != -1) {
            entries.clear()
            cursor = -1
            revision += 1L
        }
    }

    companion object {
        /** 默认最大访问历史深度。 */
        const val DEFAULT_MAX_ENTRIES: Int = 64
    }
}

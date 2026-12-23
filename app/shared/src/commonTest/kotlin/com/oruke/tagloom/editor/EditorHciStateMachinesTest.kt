package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.TodoBlockContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证人机交互增强核心纯状态机：编辑级撤销重做、多笔记浏览历史与实时文档阅读统计。
 */
class EditorHciStateMachinesTest {

    /** 验证同块 600ms 内的连续打字自动合并、跨停顿/跨块/离散动作拆分、撤销重做往返与容量上限。 */
    @Test
    fun undoHistoryCoalescesTypingSplitsDiscreteAndRespectsCapacity() {
        var now = 1_000L
        val history = EditorUndoHistory(
            maxEntriesPerDocument = 3,
            typingCoalesceWindowMillis = 600L,
            monotonicMillis = { now },
        )
        val docA = ObjectId("doc-a")
        val docB = ObjectId("doc-b")
        val block1 = BlockId("blk-1")
        val block2 = BlockId("blk-2")

        val note0 = sampleNote("初始", "A")
        val note1 = sampleNote("初始", "AB")
        val note2 = sampleNote("初始", "ABC")
        val note3 = sampleNote("初始", "ABCD")
        val note4 = sampleNote("修改标题", "ABCD")

        // 1. 同一 Block 在 600ms 窗口内连续输入两次，应合并为 1 条撤销起点（保留 note0）。
        history.recordBeforeChange(docA, note0, EditorSelection(block1, 1, 1), EditorUndoEntryKind.TYPING, block1)
        now += 250L
        history.recordBeforeChange(docA, note1, EditorSelection(block1, 2, 2), EditorUndoEntryKind.TYPING, block1)

        // 2. 超过 600ms 停顿后继续输入，应独立入栈（保留 note2）。
        now += 700L
        history.recordBeforeChange(docA, note2, EditorSelection(block1, 3, 3), EditorUndoEntryKind.TYPING, block1)

        // 3. 离散标题变更，始终独立入栈并打断打字合并。
        now += 100L
        history.recordBeforeChange(docA, note3, EditorSelection(block2, 0, 0), EditorUndoEntryKind.DISCRETE, null)

        // docB 与 docA 严格隔离。
        assertTrue(history.canUndo(docA))
        assertFalse(history.canUndo(docB))

        // 连续撤销 3 步应依次回到 note3 -> note2 -> note0。
        val step1 = requireNotNull(history.undo(docA, note4, EditorSelection(block2, 4, 4)))
        assertEquals("初始", step1.note.title)
        assertEquals("ABCD", (step1.note.blocks.first().content as RichTextBlockContent).richText.plainText)
        assertTrue(history.canRedo(docA))

        val step2 = requireNotNull(history.undo(docA, step1.note, step1.selection))
        assertEquals("ABC", (step2.note.blocks.first().content as RichTextBlockContent).richText.plainText)

        val step3 = requireNotNull(history.undo(docA, step2.note, step2.selection))
        assertEquals("A", (step3.note.blocks.first().content as RichTextBlockContent).richText.plainText)
        assertFalse(history.canUndo(docA))

        // 重做回 note2，随后产生新编辑时必须清空剩余重做分支。
        val redone = requireNotNull(history.redo(docA, step3.note, step3.selection))
        assertEquals("ABC", (redone.note.blocks.first().content as RichTextBlockContent).richText.plainText)
        assertTrue(history.canRedo(docA))

        history.recordBeforeChange(docA, redone.note, redone.selection, EditorUndoEntryKind.DISCRETE, null)
        assertFalse(history.canRedo(docA))

        // 超出 maxEntriesPerDocument=3 时丢弃最旧记录，renameDocumentId 与 clear 正常工作。
        history.recordBeforeChange(docA, note1, EditorSelection(block1, 0, 0), EditorUndoEntryKind.DISCRETE, null)
        history.recordBeforeChange(docA, note2, EditorSelection(block1, 0, 0), EditorUndoEntryKind.DISCRETE, null)
        history.recordBeforeChange(docA, note3, EditorSelection(block1, 0, 0), EditorUndoEntryKind.DISCRETE, null)
        val renamedId = ObjectId("doc-a-persisted")
        history.renameDocumentId(docA, renamedId)
        assertFalse(history.canUndo(docA))
        assertTrue(history.canUndo(renamedId))
        var undoCount = 0
        var cur = note4
        while (history.canUndo(renamedId)) {
            cur = requireNotNull(history.undo(renamedId, cur, EditorSelection())).note
            undoCount += 1
        }
        assertEquals(3, undoCount)

        history.clear()
        assertFalse(history.canRedo(renamedId))
    }

    /** 验证多笔记访问历史去重、后退前进、分叉截断、自动跳过已删笔记与草稿 ID 迁移。 */
    @Test
    fun navigationHistoryTraversesSkipsDeletedAndTruncatesForwardBranch() {
        val nav = NoteNavigationHistory(maxEntries = 10)
        val a = ObjectId("note-a")
        val b = ObjectId("note-b")
        val c = ObjectId("note-c")
        val d = ObjectId("note-d")
        val existing = mutableSetOf(a, b, c, d)

        nav.visit(a)
        nav.visit(a) // 连续重复访问应去重
        assertNull(nav.peekBack { it in existing })

        nav.visit(b)
        nav.visit(c)
        assertEquals(b, nav.peekBack { it in existing })
        assertNull(nav.peekForward { it in existing })

        // 删除 b 后，从 c 后退应自动跳过 b 直达 a。
        existing.remove(b)
        assertEquals(a, nav.peekBack { it in existing })
        assertEquals(a, nav.goBack { it in existing })
        assertEquals(c, nav.peekForward { it in existing })

        // 从 a 前进回到 c，再后退到 a 后访问新笔记 d -> 原前进分支 c 被截断。
        assertEquals(c, nav.goForward { it in existing })
        assertEquals(a, nav.goBack { it in existing })
        nav.visit(d)
        assertNull(nav.peekForward { it in existing })
        assertEquals(a, nav.peekBack { it in existing })

        // 草稿 ID 持久化换号后历史保持连通。
        val persistedD = ObjectId("note-d-persisted")
        existing.remove(d)
        existing.add(persistedD)
        nav.renameDocumentId(d, persistedD)
        assertEquals(a, nav.goBack { it in existing })
        assertEquals(persistedD, nav.goForward { it in existing })

        nav.clear()
        assertNull(nav.peekBack { it in existing })
    }

    /** 验证中英混排字数、非空白字符数、活跃块数、待办进度与阅读时长计算。 */
    @Test
    fun documentStatisticsCalculatesMixedWordsTodosAndReadingMinutes() {
        val emptyStats = DocumentStatisticsCalculator.compute(
            Note(title = "", directTagIds = emptyList(), blocks = emptyList()),
        )
        assertEquals(0, emptyStats.wordCount)
        assertEquals(0, emptyStats.estimatedReadMinutes)

        assertEquals(6, DocumentStatisticsCalculator.countMixedWords("Tagloom 笔记系统 2026"))

        val note = Note(
            title = "设计方案",
            directTagIds = emptyList(),
            blocks = listOf(
                Block(
                    id = BlockId("b1"),
                    type = BlockTypes.PARAGRAPH,
                    orderKey = "a0",
                    content = RichTextBlockContent(RichText(listOf(InlineRun("Tagloom 支持 Markdown 编辑")))),
                ),
                Block(
                    id = BlockId("b2"),
                    type = BlockTypes.TODO,
                    orderKey = "a1",
                    content = TodoBlockContent(checked = true, richText = RichText(listOf(InlineRun("完成撤销栈")))),
                ),
                Block(
                    id = BlockId("b3"),
                    type = BlockTypes.TODO,
                    orderKey = "a2",
                    content = TodoBlockContent(checked = false, richText = RichText(listOf(InlineRun("补齐测试")))),
                ),
                Block(
                    id = BlockId("b4"),
                    type = BlockTypes.CALLOUT,
                    orderKey = "a3",
                    content = CalloutBlockContent(tone = CalloutTones.INFO, title = RichText(listOf(InlineRun("提示")))),
                ),
                Block(
                    id = BlockId("b5"),
                    type = BlockTypes.CODE,
                    orderKey = "a4",
                    content = CodeBlockContent(language = "kotlin", text = "val ok = true"),
                ),
                Block(
                    id = BlockId("b-deleted"),
                    type = BlockTypes.PARAGRAPH,
                    orderKey = "a5",
                    deleted = true,
                    content = RichTextBlockContent(RichText(listOf(InlineRun("已删除块不应计入统计")))),
                ),
            ),
        )

        val stats = DocumentStatisticsCalculator.compute(note)
        assertEquals(5, stats.blockCount)
        assertEquals(2, stats.totalTodos)
        assertEquals(1, stats.completedTodos)
        assertEquals(1, stats.estimatedReadMinutes)
        assertTrue(stats.wordCount >= 20)
        assertTrue(stats.characterCount >= stats.wordCount)
    }

    /** 验证编辑器状态层撤销重做、历史穿梭与可撤销恢复删除的端到端联动。 */
    @Test
    fun editorStateCoordinatesUndoRedoNavigationAndRestoreDocument() {
        var seq = 0
        val doc1 = EditorDocument(id = ObjectId("n1"), note = sampleNote("第一篇", "正文一"), persisted = true)
        val doc2 = EditorDocument(id = ObjectId("n2"), note = sampleNote("第二篇", "正文二"), persisted = true)
        val state = TagloomEditorState(
            idFactory = { prefix -> "$prefix-${++seq}" },
            timestampProvider = { "2026-09-30T10:00:00Z" },
        )
        state.loadWorkspaceDocuments(listOf(doc1, doc2))

        // 1. 修改标题与正文 -> 撤销与重做往返恢复，且标脏。
        state.updateTitle("第一篇改名")
        assertEquals("第一篇改名", state.selectedDocument?.note?.title)
        assertTrue(state.canUndo)
        assertTrue(state.undo())
        assertEquals("第一篇", state.selectedDocument?.note?.title)
        assertTrue(state.canRedo)
        assertTrue(state.redo())
        assertEquals("第一篇改名", state.selectedDocument?.note?.title)

        // 2. 多笔记切换后可通过 navigateBack / navigateForward 来回穿梭。
        state.selectDocument(doc2.id)
        assertEquals(doc2.id, state.selectedDocumentId)
        assertEquals(doc1.id, state.peekBackDocument()?.id)
        assertEquals(doc1.id, state.navigateBack())
        assertEquals(doc1.id, state.selectedDocumentId)
        assertEquals(doc2.id, state.navigateForward())
        assertEquals(doc2.id, state.selectedDocumentId)

        // 3. 删除并原位恢复文档保持顺序与内容不丢。
        val snapshotDoc2 = requireNotNull(state.selectedDocument)
        state.removeDocument(doc2.id)
        assertEquals(1, state.documents.size)
        assertEquals(doc1.id, state.selectedDocumentId)
        state.restoreDocument(snapshotDoc2, index = 1)
        assertEquals(2, state.documents.size)
        assertEquals(doc2.id, state.documents[1].id)
        assertEquals(doc2.id, state.selectedDocumentId)
        assertNotNull(state.selectedDocument)
    }

    /** 构造最小测试 Note。 */
    private fun sampleNote(title: String, body: String): Note = Note(
        title = title,
        directTagIds = emptyList(),
        blocks = listOf(
            Block(
                id = BlockId("blk-1"),
                type = BlockTypes.PARAGRAPH,
                orderKey = "a0",
                content = RichTextBlockContent(RichText(listOf(InlineRun(body)))),
            ),
        ),
    )
}

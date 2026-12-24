package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.PresetNoteTypeKey
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaultSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.ui.exportTemplateBlocksToMarkdown
import com.oruke.tagloom.ui.parseTemplateMarkdownToBlocks
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 验证超级标签正文模板块实例化、嵌套父子 ID 重映射、日记/会议智能默认时间以及 Markdown 模板往返解析。
 */
class PresetSupertagCreationTest {

    /** 验证预置任务、日记与会议纪要新建时分别正确生成独立 BlockId、默认值与干净撤销栈。 */
    @Test
    fun createDocumentWithSupertagInstantiatesTemplatesAndSmartTemporalDefaults() {
        var seq = 0
        val state = TagloomEditorState(
            idFactory = { prefix -> "$prefix-${++seq}" },
            timestampProvider = { "2026-09-30T14:30:00Z" },
        )
        val catalog = PresetNoteTypeSchemas.catalog()
        val taskBundle = catalog.single { it.key == PresetNoteTypeKey.TASK }
        val dailyBundle = catalog.single { it.key == PresetNoteTypeKey.DAILY }
        val meetingBundle = catalog.single { it.key == PresetNoteTypeKey.MEETING }

        val allProps = (
            WorkspaceDefaultSchemas.propertyDefinitions() +
                taskBundle.properties +
                dailyBundle.properties +
                meetingBundle.properties
            ).distinctBy { it.id }
        val allTags = listOf(WorkspaceDefaultSchemas.noteTagDefinition(), taskBundle.tag, dailyBundle.tag, meetingBundle.tag)
        state.loadWorkspaceDocuments(emptyList(), loadedTagDefinitions = allTags, loadedPropertyDefinitions = allProps)

        // 1. 连续创建两篇「任务」：各自生成独立 BlockId，物化 SNAPSHOT 默认值，且初始撤销栈为空。
        state.createDocumentWithSupertag(taskBundle.tag.id)
        val taskNote1 = requireNotNull(state.selectedDocument).note
        assertEquals(taskBundle.tag.templateBlocks.size, taskNote1.blocks.size)
        assertEquals(JsonPrimitive("todo"), taskNote1.propertyValues[PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID]?.value)
        assertEquals(JsonPrimitive("medium"), taskNote1.propertyValues[PresetNoteTypeSchemas.PRIORITY_PROPERTY_ID]?.value)
        assertFalse(state.canUndo)

        state.createDocumentWithSupertag(taskBundle.tag.id)
        val taskNote2 = requireNotNull(state.selectedDocument).note
        val templateIds = taskBundle.tag.templateBlocks.mapTo(mutableSetOf()) { it.id }
        val ids1 = taskNote1.blocks.mapTo(mutableSetOf()) { it.id }
        val ids2 = taskNote2.blocks.mapTo(mutableSetOf()) { it.id }
        assertTrue(ids1.intersect(templateIds).isEmpty())
        assertTrue(ids1.intersect(ids2).isEmpty())

        // 2. 创建「日记」：自动填标题 2026-09-30 与日期属性 2026-09-30。
        state.createDocumentWithSupertag(
            tagId = dailyBundle.tag.id,
            initialLocalDate = "2026-09-30",
            initialDateTimeIso = "2026-09-30T14:30:00Z",
        )
        val dailyNote = requireNotNull(state.selectedDocument).note
        assertEquals("2026-09-30", dailyNote.title)
        assertEquals(JsonPrimitive("2026-09-30"), dailyNote.propertyValues[WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID]?.value)
        assertTrue(
            dailyNote.blocks.any { (it.content as? HeadingBlockContent)?.richText?.plainText == "今日计划" },
        )

        // 3. 创建「会议纪要」：保留空白标题，自动填会议时间 DATETIME。
        state.createDocumentWithSupertag(
            tagId = meetingBundle.tag.id,
            initialLocalDate = "2026-09-30",
            initialDateTimeIso = "2026-09-30T14:30:00Z",
        )
        val meetingNote = requireNotNull(state.selectedDocument).note
        assertEquals("", meetingNote.title)
        assertEquals(
            JsonPrimitive("2026-09-30T14:30:00Z"),
            meetingNote.propertyValues[PresetNoteTypeSchemas.MEETING_TIME_PROPERTY_ID]?.value,
        )
    }

    /** 验证包含嵌套父子块（如 Callout 子段落）的模板在实例化时会正确重映射 parentId。 */
    @Test
    fun instantiateTemplateBlocksRemapsNestedParentIds() {
        var seq = 0
        val state = TagloomEditorState(
            idFactory = { prefix -> "$prefix-${++seq}" },
            timestampProvider = { "2026-09-30T14:30:00Z" },
        )
        val parentTemplateId = BlockId("tpl-callout-parent")
        val childTemplateId = BlockId("tpl-callout-child")
        val nestedTag = TagDefinition(
            id = TagId("custom-nested-tag"),
            name = "嵌套模板",
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            templateBlocks = listOf(
                Block(
                    id = parentTemplateId,
                    type = BlockTypes.CALLOUT,
                    orderKey = "a0",
                    content = CalloutBlockContent(CalloutTones.INFO, RichText(listOf(InlineRun("提示")))),
                ),
                Block(
                    id = childTemplateId,
                    type = BlockTypes.PARAGRAPH,
                    parentId = parentTemplateId,
                    orderKey = "a0",
                    content = RichTextBlockContent(RichText(listOf(InlineRun("正文说明")))),
                ),
            ),
        )
        state.loadWorkspaceDocuments(
            emptyList(),
            loadedTagDefinitions = listOf(WorkspaceDefaultSchemas.noteTagDefinition(), nestedTag),
            loadedPropertyDefinitions = WorkspaceDefaultSchemas.propertyDefinitions(),
        )

        state.createDocumentWithSupertag(nestedTag.id)
        val blocks = requireNotNull(state.selectedDocument).note.blocks
        assertEquals(2, blocks.size)
        assertNotEquals(parentTemplateId, blocks[0].id)
        assertNotEquals(childTemplateId, blocks[1].id)
        assertEquals(blocks[0].id, blocks[1].parentId)
    }

    /** 验证类型编辑器中的 Markdown 正文模板导出与回解析保持结构无损。 */
    @Test
    fun templateMarkdownRoundTripPreservesHeadingsTodosAndQuotes() {
        val reading = PresetNoteTypeSchemas.catalog().single { it.key == PresetNoteTypeKey.READING }
        val exported = exportTemplateBlocksToMarkdown(reading.tag.templateBlocks)
        assertTrue(exported.contains("## 核心观点与摘录"))
        assertTrue(exported.contains("> 摘录最触动自己的一句话或关键论点"))

        val reparsed = parseTemplateMarkdownToBlocks(
            markdown = "$exported\n\n## 补充行动\n- [ ] 整理思维导图",
            importedAt = "2026-09-30T14:30:00Z",
            idFactory = { index -> BlockId("reparsed-$index") },
        )
        assertTrue(reparsed.any { (it.content as? HeadingBlockContent)?.richText?.plainText == "补充行动" })
        assertTrue(reparsed.any { it.type == BlockTypes.TODO })
        assertTrue(parseTemplateMarkdownToBlocks("   \n  ", "2026-09-30T14:30:00Z") { BlockId("x-$it") }.isEmpty())
    }
}

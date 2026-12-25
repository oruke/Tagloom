package com.oruke.tagloom.core.exchange

import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.LinkNotePolicy
import com.oruke.tagloom.core.model.LinkUrl
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionTree
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.SemanticColorTokens
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 覆盖 Markdown Frontmatter、Schema JSON 交换包与浏览器书签 HTML/JSON 三套编解码器的往返与保护测试。 */
class WorkspaceExchangeCodecsTest {
    /** 验证 Markdown Frontmatter 批量导出文件名去重与导入属性/类型/置顶映射。 */
    @Test
    fun roundTripsMarkdownFrontmatterExportAndImport() {
        val catalog = BuiltinNoteTypePolicy.defaultCatalog()
        val tags = catalog.tags
        val ordinaryTagProp = catalog.properties.first { it.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID }
            .copy(options = listOf(PropertyOption("opt-kmp", "KMP", SemanticColorTokens.BLUE)))
        val properties = catalog.properties.map { if (it.id == ordinaryTagProp.id) ordinaryTagProp else it }

        val original = Note(
            title = "架构评审 / Q4",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID, PresetNoteTypeSchemas.TASK_TYPE_ID),
            propertyValues = mapOf(
                WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID to NotePropertyValue(
                    value = JsonArray(listOf(JsonPrimitive("opt-kmp"))),
                    source = PropertyValueSource.USER,
                    updatedAt = "2026-12-24T12:00:00Z",
                ),
                PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID to NotePropertyValue(
                    value = JsonPrimitive("in-progress"),
                    source = PropertyValueSource.USER,
                    updatedAt = "2026-12-24T12:00:00Z",
                ),
                PresetNoteTypeSchemas.PRIORITY_PROPERTY_ID to NotePropertyValue(
                    value = JsonPrimitive("high"),
                    source = PropertyValueSource.USER,
                    updatedAt = "2026-12-24T12:00:00Z",
                ),
            ),
            pinned = true,
            pinnedOrder = 1L,
        )

        val batch = NoteMarkdownExchangeCodec.exportBatch(listOf(original, original), tags, properties)
        assertEquals(2, batch.size)
        assertEquals("架构评审 _ Q4.md", batch[0].fileName)
        assertEquals("架构评审 _ Q4-2.md", batch[1].fileName)
        assertTrue(batch[0].content.contains("pinned: true"))
        assertTrue(batch[0].content.contains("type: \"任务\""))

        val imported = NoteMarkdownExchangeCodec.importFromMarkdown(
            rawMarkdown = batch[0].content + "\n- [ ] 完成回归验证\n",
            fallbackFileName = "fallback.md",
            importedAt = "2026-12-24T12:00:00Z",
            tags = tags,
            properties = properties,
            blockIdFactory = { BlockId("blk-$it") },
        )
        assertEquals("架构评审 / Q4", imported.note.title)
        assertTrue(imported.note.pinned)
        assertTrue(PresetNoteTypeSchemas.TASK_TYPE_ID in imported.note.directTagIds)
        assertEquals(
            JsonPrimitive("in-progress"),
            imported.note.propertyValues[PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID]?.value,
        )
        assertEquals(
            JsonPrimitive("high"),
            imported.note.propertyValues[PresetNoteTypeSchemas.PRIORITY_PROPERTY_ID]?.value,
        )
        assertTrue(imported.missingOrdinaryTags.isEmpty())
    }

    /** 验证 Schema JSON 导入严格遵守冲突策略并保护内置核心属性与系统选项。 */
    @Test
    fun enforcesConflictStrategiesAndBuiltinProtectionDuringSchemaImport() {
        val catalog = BuiltinNoteTypePolicy.defaultCatalog()
        val customProp = PropertyDefinition(PropertyId("prop-custom-score"), "渠道评分", PropertyTypes.RATING)
        val customTag = TagDefinition(
            id = TagId("tag-custom-vendor"),
            name = "供应商",
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            propertyBindings = listOf(TagPropertyBinding(customProp.id, order = 0)),
        )
        // 构造一个试图篡改内置「链接」类型（剥离 URL 绑定、企图添加新扩展属性）的交换包。
        val tamperedLink = catalog.tags.first { it.id == LinkNoteSchemas.TYPE_ID }.copy(
            propertyBindings = listOf(TagPropertyBinding(customProp.id, order = 0)),
        )
        val bundle = SchemaExchangeCodec.exportBundle(
            selectedTags = listOf(customTag, tamperedLink),
            allProperties = catalog.properties + customProp,
            exportedAt = "2026-12-24T12:00:00Z",
        )
        val decoded = SchemaExchangeCodec.decodeJson(SchemaExchangeCodec.encodeJson(bundle))

        var seq = 0
        val mergePlan = SchemaExchangeCodec.planImport(
            bundle = decoded,
            existingTags = catalog.tags + customTag,
            existingProperties = catalog.properties,
            strategy = SchemaConflictStrategy.OVERWRITE_OR_MERGE,
            idFactory = { "gen-${++seq}" },
        )
        // 内置「链接」仍保留 URL + 分组，同时安全合入了新增自定义属性。
        val mergedLink = mergePlan.tagsToSave.single { it.id == LinkNoteSchemas.TYPE_ID }
        assertTrue(mergedLink.propertyBindings.any { it.propertyId == LinkNoteSchemas.URL_ID })
        assertTrue(mergedLink.propertyBindings.any { it.propertyId == LinkNoteSchemas.GROUP_ID })
        assertTrue(mergedLink.propertyBindings.any { it.propertyId == customProp.id })
        assertEquals(listOf("链接"), mergePlan.mergedBuiltinTagNames)

        // KEEP_COPY 策略应为冲突的自定义类型分配新 ID 和副本名称。
        val copyPlan = SchemaExchangeCodec.planImport(
            bundle = decoded,
            existingTags = catalog.tags + customTag,
            existingProperties = catalog.properties + customProp,
            strategy = SchemaConflictStrategy.KEEP_COPY,
            idFactory = { "copy-${++seq}" },
        )
        val copiedCustom = copyPlan.tagsToSave.single { it.name == "供应商 (导入)" }
        assertTrue(copiedCustom.id != customTag.id)
    }

    /** 验证浏览器 Netscape HTML 与 JSON 书签的嵌套文件夹映射、URL 去重与往返导出。 */
    @Test
    fun roundTripsNetscapeHtmlAndJsonBookmarksWithFolderHierarchyAndDedup() {
        val sampleHtml = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
                <DT><H3>开发文档</H3>
                <DL><p>
                    <DT><H3>Kotlin &amp; Compose</H3>
                    <DL><p>
                        <DT><A HREF="https://kotlinlang.org/docs/">Kotlin 官方文档</A>
                        <DD>语言与多平台手册
                        <DT><A HREF="javascript:void(0)">非法脚本书签</A>
                    </DL><p>
                </DL><p>
                <DT><A HREF="https://example.com/existing">已有链接</A>
            </DL><p>
        """.trimIndent()

        val parsed = BookmarkExchangeCodec.parseAuto(sampleHtml)
        assertEquals(3, parsed.size)
        assertEquals(listOf("开发文档", "Kotlin & Compose"), parsed[0].folderPath)
        assertEquals("语言与多平台手册", parsed[0].description)

        val groupProp = LinkNoteSchemas.properties("分组").last()
        val existingLinkNote = LinkNotePolicy.create(
            url = requireNotNull(LinkUrl.parse("https://example.com/existing")),
            groupId = null,
            timestamp = "2026-12-24T12:00:00Z",
        )
        var seq = 0
        val plan = BookmarkExchangeCodec.planImport(
            entries = parsed,
            existingGroupProperty = groupProp,
            existingLinkNotes = listOf(ObjectId("note-existing-link") to existingLinkNote),
            idFactory = { "${++seq}" },
        )
        assertEquals(1, plan.linksToCreate.size)
        assertEquals(1, plan.skippedDuplicateCount)
        assertEquals(1, plan.invalidUrlCount)
        val updatedGroup = assertNotNull(plan.updatedGroupProperty)
        val createdLink = plan.linksToCreate.single()
        assertEquals("https://kotlinlang.org/docs/", createdLink.canonicalUrl)
        assertEquals(
            listOf("开发文档", "Kotlin & Compose"),
            PropertyOptionTree.path(updatedGroup.options, createdLink.groupOptionId).map { it.label },
        )

        // 验证导出回 Netscape HTML 与 JSON 后可再次无损解析。
        val exportedHtml = BookmarkExchangeCodec.exportNetscapeHtml(
            listOf(
                BookmarkExchangeEntry(
                    title = createdLink.title,
                    url = createdLink.canonicalUrl,
                    folderPath = listOf("开发文档", "Kotlin & Compose"),
                    description = createdLink.description,
                ),
            ),
        )
        val reparsedHtml = BookmarkExchangeCodec.parseNetscapeHtml(exportedHtml)
        assertEquals(1, reparsedHtml.size)
        assertEquals(listOf("开发文档", "Kotlin & Compose"), reparsedHtml.single().folderPath)
        assertEquals("语言与多平台手册", reparsedHtml.single().description)

        val exportedJson = BookmarkExchangeCodec.exportJson(reparsedHtml, "2026-12-24T12:00:00Z")
        assertEquals(reparsedHtml, BookmarkExchangeCodec.parseAuto(exportedJson))
    }
}

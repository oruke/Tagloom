package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.ai.skills.AgentSkillDefinition
import com.oruke.tagloom.core.ai.skills.AgentSkillProvider
import com.oruke.tagloom.core.ai.skills.AgentSkillRegistry
import com.oruke.tagloom.core.ai.skills.AgentSkillSection
import com.oruke.tagloom.core.ai.skills.AgentSkillSource
import com.oruke.tagloom.core.ai.skills.TagloomMemoryManagementSkill
import com.oruke.tagloom.core.ai.skills.TagloomNoteAuthoringSkill
import com.oruke.tagloom.core.external.ExternalCallException
import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.core.markdown.MarkdownImportOptions
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.BlockDraftParseResult
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones
import com.oruke.tagloom.core.model.InlineMark
import com.oruke.tagloom.core.model.InlineMarkTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteNormalizer
import com.oruke.tagloom.core.model.NoteValidationCodes
import com.oruke.tagloom.core.model.NoteValidator
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.protocol.CanonicalJson
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * 验证 ADR-023 核心不变量：
 * 1. 原生 `callout` 容器块的协议编解码、领域校验、规范化与 Markdown 互转；
 * 2. `BlockDraftCodec` 严格解析、Gemini 字符串化对象解包、字段级报错与递归树展开；
 * 3. `NoteFineGrainedPatchService` 对原生 `blocks`（含替换 `callout` 子树与禁止内置 `markdown` 回退）的确定性操作；
 * 4. `AgentSkillRegistry` 与仓库 `skills/<name>/SKILL.md` 单一事实源零漂移校验及 `AgentNoteOrganizer` 原生块解析。
 */
class Adr023NativeBlocksAndSkillsTest {
    /** 验证原生 Callout 容器块及嵌套子块的序列化、校验、Markdown 互转与嵌套禁止规则。 */
    @Test
    fun calloutBlockRoundTripsThroughProtocolAndMarkdown() {
        val calloutId = BlockId("blk-callout-1")
        val child1 = Block(
            id = BlockId("blk-c1"),
            type = BlockTypes.BULLETED_LIST,
            parentId = calloutId,
            orderKey = "0000000000",
            content = RichTextBlockContent(
                RichText(
                    listOf(
                        InlineRun("原写法 "),
                        InlineRun("\"~/DRIVEX.log\"", listOf(InlineMark(InlineMarkTypes.CODE))),
                        InlineRun(" 无法展开家目录"),
                    ),
                ),
            ),
        )
        val callout = Block(
            id = calloutId,
            type = BlockTypes.CALLOUT,
            orderKey = "0000000000",
            content = CalloutBlockContent(
                tone = CalloutTones.TIP,
                title = RichText(listOf(InlineRun("提示", listOf(InlineMark(InlineMarkTypes.BOLD))))),
            ),
        )
        val note = NoteNormalizer.normalize(Note(title = "Rclone 日志", directTagIds = emptyList(), blocks = listOf(callout, child1)))
        assertTrue(NoteValidator.validate(note).isEmpty(), "合法 Callout + 列表子块应零校验错误")

        // 验证 JSON 序列化与反序列化保持 `_contentType = "callout"` 无损往返。
        val encoded = CanonicalJson.encodeToString(Note.serializer(), note)
        assertTrue(encoded.contains(""""_contentType":"callout""""), "应写出稳定 _contentType=callout")
        val decoded = CanonicalJson.format.decodeFromString(Note.serializer(), encoded)
        assertEquals(note, decoded)

        // 验证 Markdown 导出与重新导入还原为原生 Callout 容器与子块。
        val exported = MarkdownCodec.export(note, MarkdownExportMode.TAGLOOM_EXTENDED)
        assertTrue(exported.markdown.contains("> [!tip] **提示**"), "应导出为标准 Callout 头部")
        assertTrue(exported.markdown.contains("> - 原写法"), "子列表应缩进在 Callout 引用内")
        val reimported = MarkdownCodec.import(
            markdown = exported.markdown,
            options = MarkdownImportOptions(
                defaultTitle = "Rclone 日志",
                firstHeadingAsTitle = true,
                importedAt = "2026-12-11T00:00:00Z",
                blockIdFactory = { idx -> BlockId("re-$idx") },
                tableIdFactory = { "tbl" },
            ),
        ).note
        val reimportedCallout = reimported.blocks.single { it.type == BlockTypes.CALLOUT }
        val reimportedChildren = reimported.blocks.filter { it.parentId == reimportedCallout.id }
        assertEquals(CalloutTones.TIP, (reimportedCallout.content as CalloutBlockContent).tone)
        assertEquals(1, reimportedChildren.size)
        assertEquals(BlockTypes.BULLETED_LIST, reimportedChildren.single().type)
        assertTrue(NoteValidator.validate(NoteNormalizer.normalize(reimported)).isEmpty())

        // 验证禁止在 Callout 内直接嵌套 Callout。
        val illegalNested = Note(
            title = "非法嵌套",
            directTagIds = emptyList(),
            blocks = listOf(
                callout,
                Block(
                    id = BlockId("blk-nested-callout"),
                    type = BlockTypes.CALLOUT,
                    parentId = calloutId,
                    orderKey = "0000000001",
                    content = CalloutBlockContent(tone = CalloutTones.WARNING),
                ),
            ),
        )
        val issues = NoteValidator.validate(illegalNested)
        assertTrue(issues.any { it.code == NoteValidationCodes.INVALID_CALLOUT_CHILD })
    }

    /** 验证 BlockDraftCodec 严格解析、Gemini 字符串化兼容解包以及字段级精确报错。 */
    @Test
    fun blockDraftCodecValidatesExpandsAndDiagnosesPrecisePaths() {
        val rawJson = """
            [
              {
                "type": "callout",
                "content": {
                  "_contentType": "callout",
                  "tone": "tip",
                  "title": { "runs": [ { "text": "提示", "marks": [ { "type": "bold" } ] } ] }
                },
                "children": [
                  {
                    "type": "bulleted-list",
                    "content": "{\"_contentType\":\"rich-text\",\"richText\":{\"runs\":[{\"text\":\"使用 \"},{\"text\":\"--dry-run\",\"marks\":[{\"type\":\"code\"}]}]}}"
                  }
                ]
              }
            ]
        """.trimIndent()
        val parsed = BlockDraftCodec.parseDraftList(CanonicalJson.format.parseToJsonElement(rawJson))
        val success = assertIs<BlockDraftParseResult.Success>(parsed)
        assertEquals(1, success.drafts.size)
        assertEquals(1, success.drafts.single().children.size)

        var seq = 0
        val expanded = BlockDraftCodec.expandToBlocks(
            drafts = success.drafts,
            parentId = null,
            blockIdFactory = { BlockId("gen-${++seq}") },
            tableElementIdFactory = { "t-${++seq}" },
        )
        assertEquals(2, expanded.size)
        assertEquals(BlockTypes.CALLOUT, expanded[0].type)
        assertEquals(expanded[0].id, expanded[1].parentId)
        assertTrue(NoteValidator.validate(NoteNormalizer.normalize(Note(title = "T", directTagIds = emptyList(), blocks = expanded))).isEmpty())

        // 构造错误草稿：手写非法字段 id + _contentType 错配 + 叶子块携带 children
        val badJson = """
            [
              {
                "id": "fake-id",
                "type": "bulleted-list",
                "content": { "_contentType": "code", "text": "wrong" }
              },
              {
                "type": "code",
                "content": { "_contentType": "code", "text": "echo hi" },
                "children": [
                  { "type": "paragraph", "content": { "_contentType": "rich-text", "richText": { "runs": [ { "text": "x" } ] } } }
                ]
              }
            ]
        """.trimIndent()
        val failure = assertIs<BlockDraftParseResult.Failure>(
            BlockDraftCodec.parseDraftList(CanonicalJson.format.parseToJsonElement(badJson)),
        )
        val diag = failure.toDiagnosticMessage()
        assertTrue(diag.contains("blocks[0]"), "应指明出错路径 blocks[0]: $diag")
        assertTrue(diag.contains("blocks[0].content._contentType"), "应指明 _contentType 错配路径: $diag")
        assertTrue(diag.contains("blocks[1].children"), "应指明叶子块不可含 children: $diag")
        assertTrue(diag.contains("tagloom-note-authoring"), "应提示调用 read_skill 自修正: $diag")
    }

    /** 验证细粒度块补丁服务在内置模式下拒绝 markdown，并能原子替换 Callout 及其子树保留稳定 BlockId。 */
    @Test
    fun fineGrainedPatchReplacesCalloutSubtreeAndRejectsLegacyMarkdownInBuiltinMode() {
        val legacyArgs = CanonicalJson.format.parseToJsonElement(
            """{"operations":[{"op":"append_blocks","markdown":"- hi"}]}""",
        ).jsonObject
        val err = assertFailsWith<ExternalCallException> {
            NoteFineGrainedPatchService.parseBlockOperations(legacyArgs, allowLegacyMarkdown = false)
        }
        assertEquals("invalid_arguments", err.code)
        val detail = assertNotNull(err.diagnosticDetail)
        assertTrue(detail.contains("tagloom-note-authoring"))

        val calloutId = BlockId("blk-keep")
        val oldChildId = BlockId("blk-old-child")
        val baseNote = Note(
            title = "原笔记",
            directTagIds = emptyList(),
            blocks = listOf(
                Block(calloutId, BlockTypes.CALLOUT, orderKey = "0000000000", content = CalloutBlockContent(CalloutTones.INFO)),
                Block(oldChildId, BlockTypes.PARAGRAPH, parentId = calloutId, orderKey = "0000000000", content = RichTextBlockContent(RichText(listOf(InlineRun("旧提示"))))),
            ),
        )
        val replaceArgs = CanonicalJson.format.parseToJsonElement(
            """
            {
              "operations": [
                {
                  "op": "replace_block",
                  "blockId": "blk-keep",
                  "blocks": [
                    {
                      "type": "callout",
                      "content": { "_contentType": "callout", "tone": "warning", "title": { "runs": [ { "text": "新警示" } ] } },
                      "children": [
                        { "type": "bulleted-list", "content": { "_contentType": "rich-text", "richText": { "runs": [ { "text": "第一条" } ] } } },
                        { "type": "bulleted-list", "content": { "_contentType": "rich-text", "richText": { "runs": [ { "text": "第二条" } ] } } }
                      ]
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val ops = NoteFineGrainedPatchService.parseBlockOperations(replaceArgs, allowLegacyMarkdown = false)
        var seq = 0
        val patched = NoteNormalizer.normalize(
            NoteFineGrainedPatchService.applyBlockOperations(
                note = baseNote,
                operations = ops,
                importedAt = "2026-12-11T00:00:00Z",
                blockIdFactory = { BlockId("new-${++seq}") },
                tableIdFactory = { "tbl-${++seq}" },
            ),
        )
        assertTrue(NoteValidator.validate(patched).isEmpty(), "替换 Callout 子树后应零校验错误")
        val updatedCallout = patched.blocks.single { it.id == calloutId && !it.deleted }
        assertEquals(CalloutTones.WARNING, (updatedCallout.content as CalloutBlockContent).tone)
        assertTrue(patched.blocks.single { it.id == oldChildId }.deleted, "旧子块必须转为 tombstone")
        val newChildren = patched.blocks.filter { !it.deleted && it.parentId == calloutId }
        assertEquals(2, newChildren.size, "新子块应全部挂在保留的原 Callout BlockId 下")
    }

    /** 验证 AgentSkillRegistry 扩展端口、按小节读取及仓库 `skills/<name>/SKILL.md` 单一事实源零漂移。 */
    @Test
    fun skillRegistryMatchesRepositorySkillMdFilesAndSupportsExtensionProviders() {
        val defaultRegistry = AgentSkillRegistry.DEFAULT
        assertEquals(
            listOf(TagloomNoteAuthoringSkill.NAME, TagloomMemoryManagementSkill.NAME),
            defaultRegistry.listSummaries().map { it.name },
        )
        val examplesSection = defaultRegistry.readSkill(TagloomNoteAuthoringSkill.NAME, "examples")
        assertNotNull(examplesSection)
        assertEquals("examples", examplesSection.section)
        assertTrue(examplesSection.content.contains(""""_contentType": "callout""""))

        val customRegistry = AgentSkillRegistry(
            extraProviders = listOf(
                AgentSkillProvider {
                    listOf(
                        AgentSkillDefinition(
                            name = "custom-workspace-guide",
                            description = "工作区自定义规范",
                            triggerHint = "编写周报时读取",
                            version = "1.0.0",
                            source = AgentSkillSource.WORKSPACE_CUSTOM,
                            overview = "# 自定义规范",
                            sections = listOf(AgentSkillSection("rules", "规则", "保持简洁")),
                        ),
                    )
                },
            ),
        )
        assertNotNull(customRegistry.findSkill("custom-workspace-guide"))

        // 强制校验仓库根目录导出文件与代码内单一事实源逐字同步（忽略 CRLF/LF 行尾差异）。
        val repoRoot = findRepoRoot()
        val expectedFiles = mapOf(
            File(repoRoot, "skills/tagloom-note-authoring/SKILL.md") to TagloomNoteAuthoringSkill.definition.toSkillMdDocument(),
            File(repoRoot, "skills/tagloom-memory-management/SKILL.md") to TagloomMemoryManagementSkill.definition.toSkillMdDocument(),
            File(repoRoot, "docs/skills/tagloom-memory/SKILL.md") to TagloomMemoryManagementSkill.definition.toSkillMdDocument(),
        )
        expectedFiles.forEach { (file, expected) ->
            assertTrue(file.exists(), "缺少仓库标准 Skill 文件：${file.path}")
            val actual = file.readText(Charsets.UTF_8).replace("\r\n", "\n")
            assertEquals(expected.replace("\r\n", "\n"), actual, "Skill 文件与代码单一事实源漂移：${file.path}")
        }
    }

    /** 验证 AgentNoteOrganizer 直接解析并校验原生 `optimizedBlocks` JSON（含 Callout 容器）。 */
    @Test
    fun noteOrganizerParsesNativeOptimizedBlocks() {
        val modelJson = """
            {
              "suggestedTitle": "Rclone 日志重定向指南",
              "suggestedTagId": "tag-tech",
              "suggestedProperties": {},
              "optimizedBlocks": [
                {
                  "type": "callout",
                  "content": { "_contentType": "callout", "tone": "tip", "title": { "runs": [ { "text": "注意事项" } ] } },
                  "children": [
                    { "type": "bulleted-list", "content": { "_contentType": "rich-text", "richText": { "runs": [ { "text": "先加 --dry-run 验证" } ] } } }
                  ]
                }
              ],
              "summary": "补齐技术类型并整理为原生提示卡片"
            }
        """.trimIndent()
        val plan = AgentNoteOrganizer.parseAndValidatePlan(
            rawOutput = modelJson,
            input = NoteOrganizeInput(
                currentTitle = "未命名笔记",
                markdownBody = "rclone log",
                currentTagIds = emptyList(),
                existingPropertyValues = emptyMap(),
                availableTags = listOf(NoteOrganizeCandidateTag("tag-tech", "技术笔记")),
                availableProperties = emptyList(),
                allowStyleOptimization = true,
            ),
        )
        assertNotNull(plan)
        assertEquals("Rclone 日志重定向指南", plan.suggestedTitle)
        assertEquals("tag-tech", plan.suggestedTagId)
        assertEquals(1, plan.optimizedBlocks?.size)
        assertEquals(BlockTypes.CALLOUT, plan.optimizedBlocks?.single()?.type)
    }

    /** 验证内置 AgentReadToolCatalog 已彻底剥离 markdown 参数，并暴露 list_skills 与 read_skill。 */
    @Test
    fun builtinToolCatalogExposesSkillsAndStripsMarkdownFromWriteTools() {
        val byName = AgentReadToolCatalog.allDefinitions.associateBy { it.name }
        assertNotNull(byName["list_skills"])
        assertNotNull(byName["read_skill"])
        val getNoteProps = byName["get_note"]!!.parametersSchema["properties"]!!.jsonObject
        assertTrue("format" in getNoteProps, "get_note 应支持 format 参数")
        val createProps = byName["create_note"]!!.parametersSchema["properties"]!!.jsonObject
        assertTrue("blocks" in createProps, "内置 create_note 必须提供 blocks")
        assertTrue("markdown" !in createProps, "内置 create_note 必须彻底移除 markdown")
        val patchOpProps = byName["patch_note_blocks"]!!.parametersSchema["properties"]!!
            .jsonObject["operations"]!!.jsonObject["items"]!!.jsonObject["properties"]!!.jsonObject
        assertTrue("blocks" in patchOpProps, "内置 patch_note_blocks 必须提供 blocks")
        assertTrue("markdown" !in patchOpProps, "内置 patch_note_blocks 必须彻底移除 markdown")
    }

    /** 从当前测试工作目录向上定位 Tagloom 仓库根目录。 */
    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile
        }
        error("无法定位仓库根目录")
    }
}

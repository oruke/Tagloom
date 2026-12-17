package com.oruke.tagloom.core.model

import com.oruke.tagloom.core.diagram.FlowDirection
import com.oruke.tagloom.core.diagram.MermaidClassDiagram
import com.oruke.tagloom.core.diagram.MermaidErDiagram
import com.oruke.tagloom.core.diagram.MermaidFlowchart
import com.oruke.tagloom.core.diagram.MermaidMindmap
import com.oruke.tagloom.core.diagram.MermaidParser
import com.oruke.tagloom.core.diagram.MermaidPieChart
import com.oruke.tagloom.core.diagram.MermaidSequenceDiagram
import com.oruke.tagloom.core.diagram.MermaidStateDiagram
import com.oruke.tagloom.core.diff.CodeDiffEngine
import com.oruke.tagloom.core.diff.CodeDiffLineKind
import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.core.markdown.MarkdownImportOptions
import com.oruke.tagloom.core.math.LatexMathParser
import com.oruke.tagloom.core.math.MathBigOperator
import com.oruke.tagloom.core.math.MathFraction
import com.oruke.tagloom.core.math.MathMatrix
import com.oruke.tagloom.core.math.MathRow
import com.oruke.tagloom.core.math.MathSqrt
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.sync.BlockContentThreeWayMerge
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 全面验证 ADR-024 在 `core` 层的协议、校验、三方合并、差异引擎、Markdown 互转、
 * Mermaid 7 图种解析、LaTeX 数学排版 AST 解析及 AI `BlockDraftCodec` 约束。
 */
class Adr024BlocksAndEnginesTest {
    /** 验证新块类型（diagram/math/columns/column/code-diff）序列化往返与结构校验规则。 */
    @Test
    fun newBlockTypesRoundTripAndValidateConstraints() {
        val colsId = BlockId("blk-cols")
        val col1Id = BlockId("blk-col-1")
        val col2Id = BlockId("blk-col-2")
        val blocks = listOf(
            Block(
                id = BlockId("blk-diag"),
                type = BlockTypes.DIAGRAM,
                orderKey = "0000000000",
                content = DiagramBlockContent(
                    engine = DiagramEngines.MERMAID,
                    source = "flowchart LR\nA[输入] --> B[加密]",
                    caption = RichText(listOf(InlineRun("加密链路"))),
                ),
            ),
            Block(
                id = BlockId("blk-math"),
                type = BlockTypes.MATH,
                orderKey = "0000000001",
                content = MathBlockContent(
                    expression = "\\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}",
                    caption = RichText(listOf(InlineRun("求根公式"))),
                ),
            ),
            Block(
                id = BlockId("blk-diff"),
                type = BlockTypes.CODE_DIFF,
                orderKey = "0000000002",
                content = CodeDiffBlockContent(
                    language = "bash",
                    before = "rclone sync src: dst: > \"~/a.log\"",
                    after = "rclone sync src: dst: > ~/a.log",
                    beforeLabel = "旧写法",
                    afterLabel = "新写法",
                ),
                attributes = buildJsonObject { put(BlockAttributeKeys.DEFAULT_COLLAPSED, JsonPrimitive(true)) },
            ),
            Block(colsId, BlockTypes.COLUMNS, orderKey = "0000000003", content = ColumnsBlockContent),
            Block(col1Id, BlockTypes.COLUMN, parentId = colsId, orderKey = "0000000000", content = ColumnBlockContent(1.2f)),
            Block(col2Id, BlockTypes.COLUMN, parentId = colsId, orderKey = "0000000001", content = ColumnBlockContent(0.8f)),
            Block(
                id = BlockId("blk-col-p1"),
                type = BlockTypes.PARAGRAPH,
                parentId = col1Id,
                orderKey = "0000000000",
                content = RichTextBlockContent(
                    RichText(listOf(InlineRun("E=mc^2", listOf(InlineMark(InlineMarkTypes.MATH))))),
                ),
            ),
        )
        val note = NoteNormalizer.normalize(Note(title = "ADR-024 验证", directTagIds = emptyList(), blocks = blocks))
        assertTrue(NoteValidator.validate(note).isEmpty(), "合法 ADR-024 笔记不应存在任何校验问题")

        val encoded = CanonicalJson.encodeToString(Note.serializer(), note)
        val decoded = CanonicalJson.decodeFromString(Note.serializer(), encoded)
        assertEquals(note, decoded)
        assertTrue(decoded.blocks.first { it.id == BlockId("blk-diff") }.isDefaultCollapsed())

        // 验证多栏非法情况：单栏数量违规 + 嵌套多栏禁止。
        val badColsId = BlockId("blk-bad-cols")
        val nestedColsId = BlockId("blk-nested-cols")
        val invalidNote = Note(
            title = "非法多栏",
            directTagIds = emptyList(),
            blocks = listOf(
                Block(badColsId, BlockTypes.COLUMNS, orderKey = "0000000000", content = ColumnsBlockContent),
                Block(BlockId("blk-only-1"), BlockTypes.COLUMN, parentId = badColsId, orderKey = "0000000000", content = ColumnBlockContent()),
                Block(nestedColsId, BlockTypes.COLUMNS, parentId = BlockId("blk-only-1"), orderKey = "0000000000", content = ColumnsBlockContent),
                Block(BlockId("blk-n1"), BlockTypes.COLUMN, parentId = nestedColsId, orderKey = "0000000000", content = ColumnBlockContent()),
                Block(BlockId("blk-n2"), BlockTypes.COLUMN, parentId = nestedColsId, orderKey = "0000000001", content = ColumnBlockContent()),
            ),
        )
        val codes = NoteValidator.validate(invalidNote).map { it.code }.toSet()
        assertTrue(NoteValidationCodes.INVALID_COLUMNS_COUNT in codes)
        assertTrue(NoteValidationCodes.NESTED_COLUMNS_FORBIDDEN in codes)
    }

    /** 验证新块内容三方合并行为与代码对比引擎行级/行内计算。 */
    @Test
    fun threeWayMergeAndCodeDiffEngineWorkDeterministically() {
        val baseDiff = CodeDiffBlockContent("bash", "a=1\nb=2", "a=1\nb=3", "旧", "新")
        val localDiff = baseDiff.copy(language = "sh")
        val remoteDiff = baseDiff.copy(afterLabel = "推荐")
        val mergedDiff = BlockContentThreeWayMerge.merge(baseDiff, localDiff, remoteDiff)
        assertFalse(mergedDiff.conflicted)
        val mergedContent = assertIs<CodeDiffBlockContent>(mergedDiff.value)
        assertEquals("sh", mergedContent.language)
        assertEquals("推荐", mergedContent.afterLabel)

        val diffResult = CodeDiffEngine.compute("line1\noldValue = 1\nline3", "line1\nnewValue = 2\nline3\nline4")
        assertEquals(2, diffResult.addedCount)
        assertEquals(1, diffResult.removedCount)
        assertTrue(diffResult.unifiedRows.any { it.kind == CodeDiffLineKind.REMOVED && it.highlights.isNotEmpty() })
        assertTrue(diffResult.unifiedRows.any { it.kind == CodeDiffLineKind.ADDED && it.highlights.isNotEmpty() })
        assertEquals(4, diffResult.splitRows.size)
    }

    /** 验证 Markdown 对 mermaid / diff / $$...$$ / 行内 $...$ 与防价格误判边界的双向互转。 */
    @Test
    fun markdownRoundTripsNewBlocksAndAvoidsCurrencyFalsePositives() {
        val md = """
            # 测试文档

            价格是 $100 到 $200，公式为 ${'$'}E = mc^2${'$'}。

            ```mermaid
            flowchart TD
              A[开始] --> B[完成]
            ```

            $$
            \sum_{i=1}^{n} i = \frac{n(n+1)}{2}
            $$

            ```diff
            --- old.sh
            +++ new.sh
             echo start
            -rm -rf ~/tmp
            +rm -rf "${'$'}HOME/tmp"
            ```
        """.trimIndent()

        val imported = MarkdownCodec.import(
            markdown = md,
            options = MarkdownImportOptions(
                defaultTitle = "fallback",
                importedAt = "2026-12-11T00:00:00Z",
                blockIdFactory = { idx -> BlockId("b-$idx") },
            ),
        )
        val para = imported.note.blocks[0].content as RichTextBlockContent
        val mathRuns = para.richText.runs.filter { run -> run.marks.any { it.type == InlineMarkTypes.MATH } }
        assertEquals(1, mathRuns.size, "价格区间 \$100 到 \$200 不应被误判为行内公式")
        assertEquals("E = mc^2", mathRuns.single().text)

        assertIs<DiagramBlockContent>(imported.note.blocks[1].content)
        assertIs<MathBlockContent>(imported.note.blocks[2].content)
        val diffBlock = assertIs<CodeDiffBlockContent>(imported.note.blocks[3].content)
        assertEquals("old.sh", diffBlock.beforeLabel)
        assertEquals("new.sh", diffBlock.afterLabel)
        assertTrue(diffBlock.before.contains("rm -rf ~/tmp"))
        assertTrue(diffBlock.after.contains("rm -rf \"\$HOME/tmp\""))

        val exported = MarkdownCodec.export(imported.note, MarkdownExportMode.STANDARD).markdown
        assertTrue(exported.contains("```mermaid"))
        assertTrue(exported.contains("$$"))
        assertTrue(exported.contains("```diff"))
        assertTrue(exported.contains("\$E = mc^2\$"))
    }

    /** 验证纯 KMP Mermaid 解析器完整覆盖 7 类图种及未知图种优雅行号报错。 */
    @Test
    fun mermaidParserCoversAllSevenDiagramTypesAndGracefulErrorFallback() {
        val flow = MermaidParser.parse(
            """
            flowchart LR
              subgraph S1 [核心层]
                A[客户端] -->|加密| B{校验器}
              end
              B -.-> C[(密文快照)]
            """.trimIndent(),
        )
        val flowAst = assertIs<MermaidFlowchart>(flow.diagram)
        assertEquals(FlowDirection.LEFT_RIGHT, flowAst.direction)
        assertEquals(3, flowAst.nodes.size)
        assertEquals(2, flowAst.edges.size)
        assertEquals(1, flowAst.subgraphs.size)

        val seq = MermaidParser.parse(
            """
            sequenceDiagram
              actor U as 用户
              participant S as 本地协调器
              U->>S: 保存笔记
              Note over U,S: 端到端加密
              alt 校验成功
                S-->>U: 返回确认点
              end
            """.trimIndent(),
        )
        val seqAst = assertIs<MermaidSequenceDiagram>(seq.diagram)
        assertEquals(2, seqAst.participants.size)
        assertTrue(seqAst.events.size >= 4)

        val state = MermaidParser.parse(
            """
            stateDiagram-v2
              [*] --> Draft
              Draft --> Saved : 提交事务
              Saved --> [*]
            """.trimIndent(),
        )
        assertIs<MermaidStateDiagram>(state.diagram)

        val cls = MermaidParser.parse(
            """
            classDiagram
              class Block {
                +BlockId id
                +validate()
              }
              Block <|-- CalloutBlock
            """.trimIndent(),
        )
        assertIs<MermaidClassDiagram>(cls.diagram)

        val er = MermaidParser.parse(
            """
            erDiagram
              NOTE ||--o{ BLOCK : contains
              NOTE {
                string id PK
              }
            """.trimIndent(),
        )
        assertIs<MermaidErDiagram>(er.diagram)

        val pie = MermaidParser.parse(
            """
            pie showData
              title 知识分布
              "技术" : 60
              "记忆" : 40
            """.trimIndent(),
        )
        val pieAst = assertIs<MermaidPieChart>(pie.diagram)
        assertEquals(2, pieAst.slices.size)

        val mindmap = MermaidParser.parse(
            """
            mindmap
              root((Tagloom))
                加密内核
                  XChaCha20
                AI 协作
                  Skills
            """.trimIndent(),
        )
        val mindmapAst = assertIs<MermaidMindmap>(mindmap.diagram)
        assertEquals(2, mindmapAst.root.children.size)

        val unsupported = MermaidParser.parse("sankey-beta\nA,B,10")
        assertFalse(unsupported.isSuccess)
        assertEquals(1, unsupported.errorLine)
        assertNotNull(unsupported.errorMessage)
    }

    /** 验证纯 KMP LaTeX 解析器覆盖分式、根号、大运算符、矩阵、分段函数及错误定位。 */
    @Test
    fun latexMathParserHandlesCoreExpressionsAndErrors() {
        val quadratic = LatexMathParser.parse("\\frac{-b \\pm \\sqrt[2]{b^2 - 4ac}}{2a}")
        assertTrue(quadratic.isSuccess)
        val frac = assertIs<MathFraction>(quadratic.root)
        val numRow = assertIs<MathRow>(frac.numerator)
        assertTrue(numRow.children.any { it is MathSqrt })

        val sum = LatexMathParser.parse("\\sum_{i=1}^{n} x_i")
        assertTrue(sum.isSuccess)
        val sumRow = assertIs<MathRow>(sum.root)
        assertIs<MathBigOperator>(sumRow.children.first())

        val cases = LatexMathParser.parse("f(x) = \\begin{cases} x^2 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}")
        assertTrue(cases.isSuccess)
        val casesRow = assertIs<MathRow>(cases.root)
        val matrix = casesRow.children.filterIsInstance<MathMatrix>().single()
        assertEquals("cases", matrix.environment)
        assertEquals(2, matrix.rows.size)

        val inlineText = LatexMathParser.formatInlineUnicode("\\alpha^2 + \\beta_1 \\le \\infty")
        assertTrue(inlineText.contains("α²"))
        assertTrue(inlineText.contains("β₁"))
        assertTrue(inlineText.contains("≤"))
        assertTrue(inlineText.contains("∞"))

        val broken = LatexMathParser.parse("\\frac{a+b")
        assertFalse(broken.isSuccess)
        assertNotNull(broken.errorOffset)
    }

    /** 验证 AI `BlockDraftCodec` 支持全部 ADR-024 新块并精确拦截违规嵌套与非法属性。 */
    @Test
    fun blockDraftCodecParsesAndValidatesAdr024Drafts() {
        val validJson = CanonicalJson.format.parseToJsonElement(
            """
            [
              {
                "type": "diagram",
                "content": { "_contentType": "diagram", "engine": "mermaid", "source": "flowchart LR\nA-->B" },
                "attributes": { "defaultCollapsed": true }
              },
              {
                "type": "math",
                "content": { "_contentType": "math", "expression": "E=mc^2" }
              },
              {
                "type": "code-diff",
                "content": { "_contentType": "code-diff", "language": "bash", "before": "a=1", "after": "a=2" }
              },
              {
                "type": "columns",
                "content": { "_contentType": "columns" },
                "children": [
                  {
                    "type": "column",
                    "content": { "_contentType": "column", "weight": 1.5 },
                    "children": [
                      { "type": "paragraph", "content": { "_contentType": "rich-text", "richText": { "runs": [{ "text": "左栏" }] } } }
                    ]
                  },
                  {
                    "type": "column",
                    "content": { "_contentType": "column", "weight": 1.0 },
                    "children": [
                      { "type": "paragraph", "content": { "_contentType": "rich-text", "richText": { "runs": [{ "text": "右栏" }] } } }
                    ]
                  }
                ]
              },
              {
                "type": "note-reference",
                "content": { "_contentType": "note-reference", "noteId": "note_target_1", "blockId": "blk_1" },
                "attributes": { "referenceDisplay": "embed" }
              }
            ]
            """.trimIndent(),
        ) as JsonArray

        val parsed = BlockDraftCodec.parseDraftList(validJson)
        val success = assertIs<BlockDraftParseResult.Success>(parsed)
        assertEquals(5, success.drafts.size)

        var seq = 0
        val expanded = BlockDraftCodec.expandToBlocks(
            drafts = success.drafts,
            parentId = null,
            blockIdFactory = { BlockId("gen-${++seq}") },
            tableElementIdFactory = { "tbl-${++seq}" },
        )
        val note = Note(title = "AI 生成", directTagIds = emptyList(), blocks = expanded)
        assertTrue(NoteValidator.validate(note).isEmpty(), "展开后的 ADR-024 块树应通过 NoteValidator 全检")

        // 校验违规拦截：单栏 columns 与非法 referenceDisplay。
        val invalidJson = CanonicalJson.format.parseToJsonElement(
            """
            [
              {
                "type": "columns",
                "content": { "_contentType": "columns" },
                "children": [
                  { "type": "column", "content": { "_contentType": "column" } }
                ]
              },
              {
                "type": "note-reference",
                "content": { "_contentType": "note-reference", "noteId": "note_1" },
                "attributes": { "referenceDisplay": "invalid-mode" }
              }
            ]
            """.trimIndent(),
        )
        val failed = assertIs<BlockDraftParseResult.Failure>(BlockDraftCodec.parseDraftList(invalidJson))
        assertTrue(failed.issues.any { it.code == NoteValidationCodes.INVALID_COLUMNS_COUNT })
        assertTrue(failed.issues.any { it.code == "invalid_reference_display" })
    }
}

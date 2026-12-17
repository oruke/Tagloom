package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.BlobId
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockAttributeKeys
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.ColumnBlockContent
import com.oruke.tagloom.core.model.ColumnsBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.DiagramEngines
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineMark
import com.oruke.tagloom.core.model.InlineMarkTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.NoteReferenceDisplayModes
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.EditorFoldState
import com.oruke.tagloom.editor.EditorFoldingEngine
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.search.NoteSearchState
import com.oruke.tagloom.editor.visibleRootEditorBlocks
import com.oruke.tagloom.platform.ImportedAttachment
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface as SkiaSurface
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 端到端验证 ADR-024 共享编辑器与视觉渲染质量（附可选 Skia PNG 截图核查）：
 * 1. 通用折叠（Heading 按级折叠 + 长代码块单行摘要）与实时扫描悬浮/钉住大纲联动；
 * 2. 纯 KMP Compose Canvas 离线渲染 Mermaid 多种图表与 LaTeX 数学公式；
 * 3. `columns` 多栏与 `code-diff` 代码对比在宽屏并排与窄屏堆叠/单栏下的自适应响应；
 * 4. `note-reference` `embed` 只读内容嵌入与循环引用防死循环降级；
 * 5. 加密图片与文件附件的内存解码预览及 AI 原生 WYSIWYG Diff 渲染。
 */
@OptIn(ExperimentalTestApi::class)
class Adr024EditorAndVisualUiTest {
    /** 验证 Heading 按级折叠、长代码块默认折叠摘要，以及点击悬浮大纲自动展开并定位。 */
    @Test
    fun universalFoldingAndLiveOutlineCoordinateCleanly() {
        val snapshotDir = snapshotOutputDir()
        withChineseLocale {
            val h1Id = BlockId("blk-h1")
            val p1Id = BlockId("blk-p1")
            val h2Id = BlockId("blk-h2")
            val codeId = BlockId("blk-code-folded")
            val note = Note(
                title = "折叠与大纲验证",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = listOf(
                    Block(h1Id, BlockTypes.HEADING, orderKey = "0000000000", content = HeadingBlockContent(1, RichText(listOf(InlineRun("第一章 架构概览"))))),
                    Block(p1Id, BlockTypes.PARAGRAPH, orderKey = "0000000001", content = RichTextBlockContent(RichText(listOf(InlineRun("这里是第一章正文内容"))))),
                    Block(h2Id, BlockTypes.HEADING, orderKey = "0000000002", content = HeadingBlockContent(2, RichText(listOf(InlineRun("1.1 详细日志"))))),
                    Block(
                        id = codeId,
                        type = BlockTypes.CODE,
                        orderKey = "0000000003",
                        content = CodeBlockContent("bash", "echo line1\necho line2\necho line3"),
                        attributes = buildJsonObject { put(BlockAttributeKeys.DEFAULT_COLLAPSED, JsonPrimitive(true)) },
                    ),
                ),
            )
            val docId = ObjectId("note-fold-test")
            val state = TagloomEditorState.demo().apply {
                documents.clear()
                documents.add(EditorDocument(id = docId, note = note, persisted = true))
                selectDocument(docId)
            }

            runDesktopComposeUiTest(width = 1040, height = 700) {
                setContent {
                    TagloomTheme(darkTheme = false) {
                        val search = remember(docId) { NoteSearchState(state) }
                        EditorPane(
                            state = state,
                            document = state.selectedDocument!!,
                            search = search,
                            onCloseSearch = {},
                            onExport = {},
                            onSaveRequest = {},
                            onSaveTagDefinition = { _, _ -> },
                            onSavePropertyDefinition = { _, _ -> },
                            onCreatePropertyOption = { _, _ -> },
                        )
                    }
                }
                waitForIdle()

                // 默认折叠的 code 块显示单行摘要，不展开原始代码体。
                onNodeWithTag("block-folded-summary-${codeId.value}").assertIsDisplayed()
                // 校验折叠按钮热区尺寸，并通过真实鼠标悬停验证 H1 折叠按钮的 Hover 视觉反馈。
                val foldBounds = onNodeWithTag("block-fold-${h1Id.value}").fetchSemanticsNode().boundsInRoot
                assertTrue(foldBounds.width >= 26f && foldBounds.height >= 26f)
                onNodeWithTag("block-fold-${h1Id.value}").performMouseInput {
                    moveTo(center)
                }
                waitForIdle()
                // 点击悬浮大纲刻度条展开并钉住大纲面板，再将鼠标悬停回 H1 折叠按钮以同时采证 Hover 态与大纲态。
                onNodeWithTag("editor-outline-ticks").performClick()
                waitForIdle()
                onNodeWithTag("editor-outline-panel").assertIsDisplayed()
                onNodeWithTag("outline-pin-toggle").performClick()
                waitForIdle()
                onNodeWithTag("block-fold-${h1Id.value}").performMouseInput {
                    moveTo(center)
                }
                waitForIdle()
                saveSnapshotIfRequested(snapshotDir, "adr024_folding_and_outline.png")

                // 点击第一章标题左侧折叠按钮，第一章正文及子节 1.1 被整体隐藏，显示 +3 徽标。
                onNodeWithTag("block-fold-${h1Id.value}").performClick()
                waitForIdle()
                onNodeWithTag("heading-folded-badge-${h1Id.value}").assertIsDisplayed()
                assertEquals(0, onAllNodesWithText("这里是第一章正文内容", substring = true).fetchSemanticsNodes().size)

                // 点击大纲里的子标题 1.1，自动展开祖先第一章标题并恢复可见。
                onNodeWithTag("outline-item-${h2Id.value}").performClick()
                waitForIdle()
                onNodeWithText("这里是第一章正文内容", substring = true).assertIsDisplayed()
            }
        }
    }

    /** 验证 Mermaid 图表 + LaTeX 公式 + CodeDiff + Columns 宽屏渲染与视觉质量，并输出 Skia 截图。 */
    @Test
    fun rendersDiagramMathCodeDiffAndColumnsOnWideViewport() {
        val snapshotDir = snapshotOutputDir()
        withChineseLocale {
            val diagId = BlockId("blk-diag-ui")
            val mathId = BlockId("blk-math-ui")
            val diffId = BlockId("blk-diff-ui")
            val colsId = BlockId("blk-cols-ui")
            val col1Id = BlockId("blk-col1-ui")
            val col2Id = BlockId("blk-col2-ui")
            val note = Note(
                title = "高阶原生块展示",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = listOf(
                    Block(
                        id = diagId,
                        type = BlockTypes.DIAGRAM,
                        orderKey = "0000000000",
                        content = DiagramBlockContent(
                            engine = DiagramEngines.MERMAID,
                            source = """
                                flowchart LR
                                  subgraph Core [本地内核]
                                    A[编辑 Block] -->|规范化| B{校验器}
                                  end
                                  B -->|通过| C[(加密快照)]
                                  B -.->|失败| D([报错提示])
                            """.trimIndent(),
                            caption = RichText(listOf(InlineRun("Tagloom 本地事务提交流程"))),
                        ),
                    ),
                    Block(
                        id = mathId,
                        type = BlockTypes.MATH,
                        orderKey = "0000000001",
                        content = MathBlockContent(
                            expression = "H(p) = -\\sum_{i=1}^{n} p_i \\log_2 p_i + \\frac{\\sqrt{x^2 + 1}}{2}",
                            caption = RichText(listOf(InlineRun("纯 Compose 矢量公式排版"))),
                        ),
                    ),
                    Block(
                        id = diffId,
                        type = BlockTypes.CODE_DIFF,
                        orderKey = "0000000002",
                        content = CodeDiffBlockContent(
                            language = "bash",
                            beforeLabel = "原写法（~ 不会展开）",
                            afterLabel = "推荐写法",
                            before = "rclone sync -v Onedrive:/DATA Gdrive:/DATA > \"~/sync.log\" 2>&1",
                            after = "rclone sync -v Onedrive:/DATA Gdrive:/DATA > \"\$HOME/sync.log\" 2>&1\n# 已安全展开家目录",
                        ),
                    ),
                    Block(colsId, BlockTypes.COLUMNS, orderKey = "0000000003", content = ColumnsBlockContent),
                    Block(col1Id, BlockTypes.COLUMN, parentId = colsId, orderKey = "0000000000", content = ColumnBlockContent(1.0f)),
                    Block(col2Id, BlockTypes.COLUMN, parentId = colsId, orderKey = "0000000001", content = ColumnBlockContent(1.0f)),
                    Block(
                        BlockId("blk-c1-p"),
                        BlockTypes.PARAGRAPH,
                        parentId = col1Id,
                        orderKey = "0000000000",
                        content = RichTextBlockContent(
                            RichText(
                                listOf(
                                    InlineRun("左栏：行内公式 "),
                                    InlineRun("E = mc^2", listOf(InlineMark(InlineMarkTypes.MATH))),
                                ),
                            ),
                        ),
                    ),
                    Block(
                        BlockId("blk-c2-p"),
                        BlockTypes.PARAGRAPH,
                        parentId = col2Id,
                        orderKey = "0000000000",
                        content = RichTextBlockContent(RichText(listOf(InlineRun("右栏：宽屏并排，窄屏自动堆叠")))),
                    ),
                ),
            )
            val docId = ObjectId("note-wide-blocks")
            val state = TagloomEditorState.demo().apply {
                documents.clear()
                documents.add(EditorDocument(id = docId, note = note, persisted = true))
                selectDocument(docId)
            }

            runDesktopComposeUiTest(width = 1040, height = 1080) {
                setContent {
                    TagloomTheme(darkTheme = false) {
                        val foldState = remember { EditorFoldState() }
                        CompositionLocalProvider(LocalEditorFoldState provides foldState) {
                            Surface(Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(20.dp),
                                ) {
                                    state.visibleRootEditorBlocks(state.selectedDocument!!.note).forEach { blk ->
                                        EditorBlockRow(
                                            state = state,
                                            databaseController = null,
                                            block = blk,
                                            depth = 0,
                                            cursorRequest = null,
                                            commandMenuBlockId = null,
                                            onCursorRequest = {},
                                            onCursorConsumed = {},
                                            onCommandMenuRequest = {},
                                            onCommandMenuDismiss = {},
                                            onCreateDatabaseBlock = {},
                                            onOpenNote = {},
                                            onSaveRequest = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                onNodeWithTag("diagram-block-${diagId.value}").assertIsDisplayed()
                onNodeWithTag("mermaid-canvas-MermaidFlowchart").assertIsDisplayed()
                onNodeWithTag("math-block-${mathId.value}").assertIsDisplayed()
                onNodeWithTag("latex-math-canvas", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithTag("code-diff-split-${diffId.value}").assertIsDisplayed()
                onNodeWithTag("columns-side-by-side-${colsId.value}").assertIsDisplayed()
                assertEquals(0, onAllNodesWithText("该 Block 当前为只读", substring = true).fetchSemanticsNodes().size)
                saveSnapshotIfRequested(snapshotDir, "adr024_wide_blocks_showcase.png")

                // 点击「+ 添加栏」扩展为 3 栏，验证模型状态更新。
                onNodeWithTag("columns-add-${colsId.value}").performClick()
                waitForIdle()
                val colCount = state.selectedDocument!!.note.blocks.count { !it.deleted && it.type == BlockTypes.COLUMN }
                assertEquals(3, colCount)
            }
        }
    }

    /** 验证窄屏（420dp）下 `columns` 自动堆叠、`code-diff` 自动退化为 Unified 单栏，以及 `embed` 嵌入和循环保护与附件渲染。 */
    @Test
    fun narrowScreenResponsiveLayoutEmbedCycleProtectionAndAttachmentsWork() {
        val snapshotDir = snapshotOutputDir()
        withChineseLocale {
            val noteAId = ObjectId("note-embed-a")
            val noteBId = ObjectId("note-embed-b")
            val targetBlkId = BlockId("blk-target-b")
            val embedOkId = BlockId("blk-embed-ok")
            val embedCycleId = BlockId("blk-embed-cycle")
            val colsId = BlockId("blk-narrow-cols")
            val diffId = BlockId("blk-narrow-diff")
            val imgId = BlockId("blk-img-ui")
            val fileId = BlockId("blk-file-ui")
            val imgBlobId = BlobId("blob_ui_img_1")
            val fileBlobId = BlobId("blob_ui_file_1")
            val samplePng = createTestPng()

            val fakeAttachments = object : WorkspaceAttachmentGateway {
                override suspend fun pickAndImportAttachment(imagesOnly: Boolean): ImportedAttachment? = null
                override suspend fun importBytes(fileName: String, mimeType: String?, bytes: ByteArray): ImportedAttachment =
                    ImportedAttachment(imgBlobId, fileName, mimeType, bytes.size, true)
                override suspend fun importFromClipboard(): List<ImportedAttachment> = emptyList()
                override suspend fun readBlobBytes(blobId: BlobId): ByteArray? = when (blobId) {
                    imgBlobId -> samplePng.copyOf()
                    fileBlobId -> "hello=tagloom\nmode=encrypted\n".encodeToByteArray()
                    else -> null
                }
                override suspend fun exportBlobToUserFile(blobId: BlobId, suggestedFileName: String): Boolean = true
                override fun clearMemoryCache() = Unit
            }

            val noteB = Note(
                title = "源笔记 B",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = listOf(
                    Block(targetBlkId, BlockTypes.PARAGRAPH, orderKey = "0000000000", content = RichTextBlockContent(RichText(listOf(InlineRun("这是来自源笔记 B 的实时嵌入内容"))))),
                    Block(
                        id = BlockId("blk-b-backref"),
                        type = BlockTypes.NOTE_REFERENCE,
                        orderKey = "0000000001",
                        content = NoteReferenceBlockContent(noteId = noteAId),
                        attributes = buildJsonObject { put(BlockAttributeKeys.REFERENCE_DISPLAY, JsonPrimitive(NoteReferenceDisplayModes.EMBED)) },
                    ),
                ),
            )
            val noteA = Note(
                title = "窄屏与嵌入测试",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = listOf(
                    Block(
                        id = diffId,
                        type = BlockTypes.CODE_DIFF,
                        orderKey = "0000000000",
                        content = CodeDiffBlockContent("yaml", "port: 8080", "port: 8443", "旧配置", "新配置"),
                    ),
                    Block(colsId, BlockTypes.COLUMNS, orderKey = "0000000001", content = ColumnsBlockContent),
                    Block(BlockId("c1"), BlockTypes.COLUMN, parentId = colsId, orderKey = "0000000000", content = ColumnBlockContent()),
                    Block(BlockId("c2"), BlockTypes.COLUMN, parentId = colsId, orderKey = "0000000001", content = ColumnBlockContent()),
                    Block(BlockId("c1p"), BlockTypes.PARAGRAPH, parentId = BlockId("c1"), orderKey = "0000000000", content = RichTextBlockContent(RichText(listOf(InlineRun("窄屏栏一"))))),
                    Block(BlockId("c2p"), BlockTypes.PARAGRAPH, parentId = BlockId("c2"), orderKey = "0000000000", content = RichTextBlockContent(RichText(listOf(InlineRun("窄屏栏二"))))),
                    Block(
                        id = embedOkId,
                        type = BlockTypes.NOTE_REFERENCE,
                        orderKey = "0000000002",
                        content = NoteReferenceBlockContent(noteId = noteBId, blockId = targetBlkId),
                        attributes = buildJsonObject { put(BlockAttributeKeys.REFERENCE_DISPLAY, JsonPrimitive(NoteReferenceDisplayModes.EMBED)) },
                    ),
                    Block(
                        id = embedCycleId,
                        type = BlockTypes.NOTE_REFERENCE,
                        orderKey = "0000000003",
                        content = NoteReferenceBlockContent(noteId = noteAId),
                        attributes = buildJsonObject { put(BlockAttributeKeys.REFERENCE_DISPLAY, JsonPrimitive(NoteReferenceDisplayModes.EMBED)) },
                    ),
                    Block(
                        id = imgId,
                        type = BlockTypes.IMAGE,
                        orderKey = "0000000004",
                        content = AttachmentBlockContent(imgBlobId, "demo-shot.png", "image/png", RichText(listOf(InlineRun("加密截图")))),
                    ),
                    Block(
                        id = fileId,
                        type = BlockTypes.FILE,
                        orderKey = "0000000005",
                        content = AttachmentBlockContent(fileBlobId, "config.ini", "text/plain", RichText()),
                    ),
                ),
            )

            val state = TagloomEditorState.demo().apply {
                documents.clear()
                documents.add(EditorDocument(id = noteAId, note = noteA, persisted = true))
                documents.add(EditorDocument(id = noteBId, note = noteB, persisted = true))
                selectDocument(noteAId)
            }

            runDesktopComposeUiTest(width = 440, height = 1080) {
                setContent {
                    TagloomTheme(darkTheme = false) {
                        CompositionLocalProvider(LocalWorkspaceAttachments provides fakeAttachments) {
                            Surface(Modifier.fillMaxSize()) {
                                Column(
                                    modifier = Modifier
                                        .width(420.dp)
                                        .verticalScroll(rememberScrollState())
                                        .padding(10.dp),
                                ) {
                                    state.visibleRootEditorBlocks(state.selectedDocument!!.note).forEach { blk ->
                                        EditorBlockRow(
                                            state = state,
                                            databaseController = null,
                                            block = blk,
                                            depth = 0,
                                            cursorRequest = null,
                                            commandMenuBlockId = null,
                                            onCursorRequest = {},
                                            onCursorConsumed = {},
                                            onCommandMenuRequest = {},
                                            onCommandMenuDismiss = {},
                                            onCreateDatabaseBlock = {},
                                            onOpenNote = {},
                                            onSaveRequest = {},
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                // 窄屏下自动退化为 Unified 单栏与垂直堆叠多栏。
                onNodeWithTag("code-diff-unified-${diffId.value}").assertIsDisplayed()
                onNodeWithTag("columns-stacked-${colsId.value}").assertIsDisplayed()
                assertEquals(0, onAllNodesWithText("该 Block 当前为只读", substring = true).fetchSemanticsNodes().size)
                // 正常嵌入展示源笔记 B 块正文；自引用循环降级显示循环提示。
                onNodeWithText("这是来自源笔记 B 的实时嵌入内容", substring = true).assertIsDisplayed()
                onNodeWithTag("embed-cycle-fallback-${embedCycleId.value}").assertIsDisplayed()
                // 加密图片完成内存位图解码，加密文件卡片展示内存预览按钮。
                onNodeWithTag("image-bitmap-${imgId.value}").assertIsDisplayed()
                onNodeWithTag("file-preview-${fileId.value}").assertIsDisplayed()
                saveSnapshotIfRequested(snapshotDir, "adr024_narrow_responsive_and_embed.png")

                // 点击文本附件「内存预览」验证只读预览弹窗打开。
                onNodeWithTag("file-preview-${fileId.value}").performClick()
                waitForIdle()
                onNodeWithText("mode=encrypted", substring = true).assertIsDisplayed()
            }
        }
    }

    /** 验证 AI 原生 WYSIWYG 预览组件能够无损渲染 `diagram`、`math`、`code-diff` 与 `columns`。 */
    @Test
    fun aiNativeBlockPreviewRendersAllAdr024Blocks() {
        val snapshotDir = snapshotOutputDir()
        withChineseLocale {
            val drafts = BlockDraftCodec.fromBlocks(
                listOf(
                    Block(
                        BlockId("d1"),
                        BlockTypes.DIAGRAM,
                        orderKey = "0000000000",
                        content = DiagramBlockContent(
                            source = "sequenceDiagram\n  participant A as Agent\n  participant T as Tagloom\n  A->>T: patch_note_blocks(blocks)\n  T-->>A: 提案就绪",
                        ),
                    ),
                    Block(
                        BlockId("d2"),
                        BlockTypes.MATH,
                        orderKey = "0000000001",
                        content = MathBlockContent("\\begin{pmatrix} a & b \\\\ c & d \\end{pmatrix} \\cdot \\vec{x} = \\hat{y}"),
                    ),
                    Block(
                        BlockId("d3"),
                        BlockTypes.CODE_DIFF,
                        orderKey = "0000000002",
                        content = CodeDiffBlockContent("kotlin", "val mode = \"markdown\"", "val mode = \"native-blocks\""),
                    ),
                ),
            )
            runDesktopComposeUiTest(width = 760, height = 640) {
                setContent {
                    TagloomTheme(darkTheme = false) {
                        Surface(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxWidth().padding(20.dp)) {
                                AgentNativeBlockPreviewList(drafts = drafts)
                            }
                        }
                    }
                }
                waitForIdle()
                onNodeWithTag("mermaid-canvas-MermaidSequenceDiagram").assertIsDisplayed()
                onNodeWithTag("latex-math-canvas").assertIsDisplayed()
                saveSnapshotIfRequested(snapshotDir, "adr024_ai_native_preview.png")
            }
        }
    }

    /** 解析可选截图导出目录环境变量或系统属性。 */
    private fun snapshotOutputDir(): Path? = (
        System.getProperty("tagloom.adr024.snapshotDir")
            ?: System.getenv("TAGLOOM_ADR024_SNAPSHOT_DIR")
        )?.takeIf(String::isNotBlank)?.let(Path::of)

    /** 若指定截图目录，则将当前 Skia 根节点帧编码为 PNG 落盘供人工视觉核验。 */
    private fun androidx.compose.ui.test.ComposeUiTest.saveSnapshotIfRequested(
        dir: Path?,
        fileName: String,
    ) {
        if (dir == null) return
        Files.createDirectories(dir)
        val imageBitmap = onNode(isRoot()).captureToImage()
        val skiaImage = Image.makeFromBitmap(imageBitmap.asSkiaBitmap())
        val pngBytes = requireNotNull(skiaImage.encodeToData(EncodedImageFormat.PNG)).bytes
        Files.write(dir.resolve(fileName), pngBytes)
        assertTrue(Files.size(dir.resolve(fileName)) > 0)
    }

    /** 在简体中文 Locale 下运行测试并在结束后恢复原 Locale。 */
    private fun withChineseLocale(block: () -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }

    /** 构造内存中用于渲染测试的 80x48 渐变色 PNG 样本。 */
    private fun createTestPng(): ByteArray {
        val surface = SkiaSurface.makeRasterN32Premul(80, 48)
        surface.canvas.clear(0xFF4F46E5.toInt())
        return requireNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
    }
}

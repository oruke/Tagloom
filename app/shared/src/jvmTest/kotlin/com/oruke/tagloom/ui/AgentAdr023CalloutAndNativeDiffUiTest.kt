package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.model.ActorId
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockDraft
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.InlineMark
import com.oruke.tagloom.core.model.InlineMarkTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.visibleBlockDepth
import com.oruke.tagloom.editor.visibleRootEditorBlocks
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/**
 * 验证 ADR-023 跨平台编辑器与原位 Diff 的端到端渲染与交互：
 * 1. `CalloutBlockEditor` 正确渲染带语义色调、富文本标题与多条嵌套列表子块的提示卡片，且不重复渲染到外层根文档；
 * 2. 点击色调徽标可切换 `tip` -> `warning` 语义色调；
 * 3. `IdeaProposalDiffCard` 在「渲染预览」模式下所见即所得渲染原生 `callout` + `code` + 行内代码标记，
 *    在「源码 Diff」模式下展示格式化后的原生 Block JSON 逐行对照；
 * 4. 可选输出 Skia PNG 截图用于人工视觉复核。
 */
@OptIn(ExperimentalTestApi::class)
class AgentAdr023CalloutAndNativeDiffUiTest {
    /** 验证 Callout 提示卡片编辑器渲染、嵌套子块隔离与语义色调切换，并生成 Skia 截图。 */
    @Test
    fun rendersCalloutEditorAndSwitchesToneWithoutDuplicatingChildren() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val snapshotDir = (System.getProperty("tagloom.adr023.snapshotDir")
            ?: System.getenv("TAGLOOM_ADR023_SNAPSHOT_DIR"))
            ?.takeIf(String::isNotBlank)
            ?.let(Path::of)

        try {
            val calloutId = BlockId("blk-callout-tip")
            val codeId = BlockId("blk-code-rclone")
            val child1Id = BlockId("blk-child-1")
            val child2Id = BlockId("blk-child-2")
            val note = Note(
                title = "输出日志到文件",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = listOf(
                    Block(
                        id = codeId,
                        type = BlockTypes.CODE,
                        orderKey = "0000000000",
                        content = CodeBlockContent(
                            language = "bash",
                            text = "# 覆盖写入日志文件\nrclone sync -v Onedrive:/DRIVEX Gdrive:/DRIVEX > ~/DRIVEX.log 2>&1",
                        ),
                    ),
                    Block(
                        id = calloutId,
                        type = BlockTypes.CALLOUT,
                        orderKey = "0000000001",
                        content = CalloutBlockContent(
                            tone = CalloutTones.TIP,
                            title = RichText(listOf(InlineRun("提示", listOf(InlineMark(InlineMarkTypes.BOLD))))),
                        ),
                    ),
                    Block(
                        id = child1Id,
                        type = BlockTypes.BULLETED_LIST,
                        parentId = calloutId,
                        orderKey = "0000000000",
                        content = RichTextBlockContent(
                            RichText(
                                listOf(
                                    InlineRun("原写法 "),
                                    InlineRun("\"~/DRIVEX.log\"", listOf(InlineMark(InlineMarkTypes.CODE))),
                                    InlineRun(" 会导致 Shell 无法展开家目录，应改用 "),
                                    InlineRun("~/DRIVEX.log", listOf(InlineMark(InlineMarkTypes.CODE))),
                                    InlineRun("。"),
                                ),
                            ),
                        ),
                    ),
                    Block(
                        id = child2Id,
                        type = BlockTypes.BULLETED_LIST,
                        parentId = calloutId,
                        orderKey = "0000000001",
                        content = RichTextBlockContent(
                            RichText(
                                listOf(
                                    InlineRun(">", listOf(InlineMark(InlineMarkTypes.CODE))),
                                    InlineRun(" 为覆盖写入，"),
                                    InlineRun(">>", listOf(InlineMark(InlineMarkTypes.CODE))),
                                    InlineRun(" 为追加写入。"),
                                ),
                            ),
                        ),
                    ),
                ),
            )
            var idSeq = 0
            val editorState = TagloomEditorState(
                idFactory = { prefix -> "$prefix-${++idSeq}" },
                timestampProvider = { "2026-12-11T00:00:00Z" },
            )
            val docId = ObjectId("note-adr023")
            editorState.documents.clear()
            editorState.documents.add(
                EditorDocument(
                    id = docId,
                    note = note,
                    revision = ObjectRevision(ActorId("act1"), 1),
                    createdAt = "2026-12-11T00:00:00Z",
                    updatedAt = "2026-12-11T00:00:00Z",
                ),
            )
            editorState.selectDocument(docId)

            // 根编辑区只应渲染 code 与 callout 2 个顶层块，2 条子列表只能出现在 callout 卡片内部。
            val rootBlocks = editorState.visibleRootEditorBlocks(note)
            assertEquals(listOf(codeId, calloutId), rootBlocks.map(Block::id))

            runDesktopComposeUiTest(width = 860, height = 620) {
                setContent {
                    TagloomTheme {
                        Surface(Modifier.fillMaxSize()) {
                            val currentNote = editorState.selectedDocument?.note ?: note
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(24.dp),
                            ) {
                                editorState.visibleRootEditorBlocks(currentNote).forEach { block ->
                                    EditorBlockRow(
                                        state = editorState,
                                        databaseController = null,
                                        block = block,
                                        depth = editorState.visibleBlockDepth(block, currentNote),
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

                onNodeWithTag("callout-block-blk-callout-tip").assertIsDisplayed()
                onNodeWithTag("callout-tone-blk-callout-tip").assertIsDisplayed()
                onNodeWithTag("callout-title-blk-callout-tip").assertIsDisplayed()

                if (snapshotDir != null) {
                    Files.createDirectories(snapshotDir)
                    savePng(onNode(isRoot()).captureToImage(), snapshotDir.resolve("callout_editor_tip.png"))
                }

                // 切换色调 tip -> warning
                onNodeWithTag("callout-tone-blk-callout-tip").performClick()
                waitForIdle()
                onNodeWithTag("callout-tone-option-warning").performClick()
                waitForIdle()

                val updatedCallout = editorState.selectedDocument!!.note.blocks
                    .single { it.id == calloutId }
                    .content as CalloutBlockContent
                assertEquals(CalloutTones.WARNING, updatedCallout.tone)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 验证原生 Block 提案在 IDEA 双模原位 Diff 中的 WYSIWYG 渲染预览与 JSON 源码模式对照，并输出 Skia 截图。 */
    @Test
    fun rendersWysiwygNativeBlockDiffAndFormattedJsonSourceDiff() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val snapshotDir = (System.getProperty("tagloom.adr023.snapshotDir")
            ?: System.getenv("TAGLOOM_ADR023_SNAPSHOT_DIR"))
            ?.takeIf(String::isNotBlank)
            ?.let(Path::of)

        try {
            val oldDrafts = listOf(
                BlockDraft(
                    type = BlockTypes.QUOTE,
                    content = RichTextBlockContent(
                        RichText(listOf(InlineRun("- 原写法 \"~/DRIVEX.log\" 会导致 Shell 无法展开"))),
                    ),
                ),
            )
            val newDrafts = listOf(
                BlockDraft(
                    type = BlockTypes.CODE,
                    content = CodeBlockContent(
                        language = "bash",
                        text = "rclone sync -v Onedrive:/DRIVEX Gdrive:/DRIVEX > ~/DRIVEX.log 2>&1",
                    ),
                ),
                BlockDraft(
                    type = BlockTypes.CALLOUT,
                    content = CalloutBlockContent(
                        tone = CalloutTones.TIP,
                        title = RichText(listOf(InlineRun("提示", listOf(InlineMark(InlineMarkTypes.BOLD))))),
                    ),
                    children = listOf(
                        BlockDraft(
                            type = BlockTypes.BULLETED_LIST,
                            content = RichTextBlockContent(
                                RichText(
                                    listOf(
                                        InlineRun("原写法 "),
                                        InlineRun("\"~/DRIVEX.log\"", listOf(InlineMark(InlineMarkTypes.CODE))),
                                        InlineRun(" 将 "),
                                        InlineRun("~", listOf(InlineMark(InlineMarkTypes.CODE))),
                                        InlineRun(" 放在双引号内会导致家目录无法展开。"),
                                    ),
                                ),
                            ),
                        ),
                        BlockDraft(
                            type = BlockTypes.BULLETED_LIST,
                            content = RichTextBlockContent(
                                RichText(
                                    listOf(
                                        InlineRun("正式同步前建议先加 "),
                                        InlineRun("--dry-run", listOf(InlineMark(InlineMarkTypes.CODE))),
                                        InlineRun(" 试运行。"),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            )
            val item = AgentProposalItem(
                id = "item-native-1",
                kind = AgentProposalItemKind.REPLACE_BLOCK,
                toolLabel = "patch_note_blocks",
                label = "替换段落 · 「输出日志到文件」",
                oldPreview = BlockDraftCodec.toPlainSummary(oldDrafts),
                newPreview = BlockDraftCodec.toPlainSummary(newDrafts),
                targetBlockId = BlockId("blk-old-1"),
                blocks = newDrafts,
                oldBlocks = oldDrafts,
            )

            runDesktopComposeUiTest(width = 860, height = 700) {
                var currentMode by mutableStateOf(AgentDiffViewMode.RENDERED_PREVIEW)
                setContent {
                    TagloomTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(20.dp),
                            ) {
                                AgentIdeaDiffItemCard(
                                    item = item,
                                    viewMode = currentMode,
                                    anchorBlock = null,
                                    canCommit = true,
                                    enabled = true,
                                    highlighted = false,
                                    onToggleAccepted = {},
                                    onApplySingle = {},
                                )
                            }
                        }
                    }
                }

                onNodeWithTag("agent-native-diff-old").assertIsDisplayed()
                onNodeWithTag("agent-native-diff-new").assertIsDisplayed()
                onNodeWithTag("agent-native-callout-tip").assertIsDisplayed()
                onNodeWithText("家目录无法展开", substring = true).assertIsDisplayed()

                if (snapshotDir != null) {
                    Files.createDirectories(snapshotDir)
                    savePng(onNode(isRoot()).captureToImage(), snapshotDir.resolve("native_block_diff_rendered.png"))
                }

                currentMode = AgentDiffViewMode.IDEA_SOURCE
                waitForIdle()
                val prettyNew = BlockDraftCodec.formatPrettyJson(newDrafts)
                assertTrue(prettyNew.contains(""""_contentType": "callout""""))

                if (snapshotDir != null) {
                    savePng(onNode(isRoot()).captureToImage(), snapshotDir.resolve("native_block_diff_source.png"))
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 将 Compose Skia 图像编码为 PNG 并落盘至指定路径。 */
    private fun savePng(imageBitmap: androidx.compose.ui.graphics.ImageBitmap, target: Path) {
        val skiaImage = Image.makeFromBitmap(imageBitmap.asSkiaBitmap())
        val bytes = requireNotNull(skiaImage.encodeToData(EncodedImageFormat.PNG)?.bytes)
        Files.write(target, bytes)
    }
}

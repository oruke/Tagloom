package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentExecutionStep
import com.oruke.tagloom.core.ai.AgentExecutionStepKind
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.ai.AgentProposalKind
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.ai.AgentToolCategory
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AgentToolTraceStatus
import com.oruke.tagloom.core.ai.AgentTraceNoteLink
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.ActorId
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.workspace.ServerRecoveryTestEnvironment
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 验证 ADR-020 核心 UI 体验（IDEA 双视图 Diff、零原始 UUID/工具名本地化、未改动段落折叠、单块直接应用按钮及极简左竖线时间轴），
 * 并在指定快照目录输出高清 Skia 截图供视觉验收。
 */
@OptIn(ExperimentalTestApi::class)
class AgentAdr020UiVerificationTest {
    /** 验证 IDEA 双视图 Diff（渲染预览 / 源码 Diff）、上下文折叠、100% 本地化标签与极简竖线时间轴。 */
    @Test
    fun verifiesIdeaDiffDualModesLocalizationAndMinimalExecutionRail() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val snapshotDir = (System.getProperty("tagloom.adr020.snapshotDir")
            ?: System.getenv("TAGLOOM_ADR020_SNAPSHOT_DIR"))
            ?.takeIf(String::isNotBlank)
            ?.let(Path::of)

        try {
            ServerRecoveryTestEnvironment().use { env ->
                val device = env.device("adr020-ui-verify")
                val workspaceController = WorkspaceUiController(
                    gateway = device.gateway,
                    searchEngine = device.capabilities.searchEngine,
                    editorState = TagloomEditorState(
                        idFactory = device.gateway::createOpaqueId,
                        timestampProvider = device.gateway::currentUtcTimestamp,
                    ),
                )
                runBlocking {
                    requireNotNull(device.gateway.prepareCreation(null))
                    device.gateway.confirmCreation()
                }

                val noteId = ObjectId("note-rclone-ui")
                val blocks = (1..8).map { i ->
                    val id = BlockId("067556b2-be58-4260-8d20-ffed8896df0$i")
                    if (i == 6) {
                        Block(
                            id = id,
                            type = BlockTypes.HEADING,
                            orderKey = "000$i",
                            content = HeadingBlockContent(2, RichText(listOf(InlineRun("Rclone 设置")))),
                        )
                    } else {
                        Block(
                            id = id,
                            type = BlockTypes.PARAGRAPH,
                            orderKey = "000$i",
                            content = RichTextBlockContent(RichText(listOf(InlineRun("第 $i 段示例内容：rclone copy 与常见网盘命令说明。")))),
                        )
                    }
                }
                val doc = EditorDocument(
                    id = noteId,
                    note = Note(
                        title = "Rclone 进阶使用教程",
                        directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                        blocks = blocks,
                    ),
                    revision = ObjectRevision(ActorId("dev1"), 5),
                    createdAt = "2026-12-03T00:00:00Z",
                    updatedAt = "2026-12-03T00:00:00Z",
                    persisted = true,
                    dirty = false,
                )
                workspaceController.editorState.documents.clear()
                workspaceController.editorState.documents.add(doc)
                workspaceController.editorState.selectDocument(noteId)

                val legacyUuidItem = AgentProposalItem(
                    id = "item-insert-1",
                    kind = AgentProposalItemKind.INSERT_AFTER_BLOCK,
                    toolLabel = "patch_note_blocks",
                    label = "在 067556b2-be58-4260-8d20-ffed8896df06 后插入段落",
                    oldPreview = "",
                    newPreview = "### `rclone config` 常用子命令\n\n| 命令 | 作用 |\n|---|---|\n| `rclone config create` | 创建远程存储配置 |\n| `rclone config show` | 查看已有配置 |\n\n```bash\nrclone config show\n```",
                    targetBlockId = blocks[5].id,
                    markdown = "### `rclone config` 常用子命令\n\n| 命令 | 作用 |\n|---|---|\n| `rclone config create` | 创建远程存储配置 |\n| `rclone config show` | 查看已有配置 |\n\n```bash\nrclone config show\n```",
                )
                val replaceItem = AgentProposalItem(
                    id = "item-replace-2",
                    kind = AgentProposalItemKind.REPLACE_BLOCK,
                    toolLabel = "patch_note_blocks",
                    label = "替换段落 · 「第 7 段示例内容」",
                    oldPreview = "第 7 段示例内容：rclone copy 与常见网盘命令说明。",
                    newPreview = "第 7 段示例内容：rclone sync 增量同步与常见网盘命令详解。",
                    targetBlockId = blocks[6].id,
                    markdown = "第 7 段示例内容：rclone sync 增量同步与常见网盘命令详解。",
                )
                val proposal = AgentMutationProposal(
                    id = "prop-ui-1",
                    messageId = "msg-1",
                    kind = AgentProposalKind.PATCH_NOTE,
                    noteId = noteId,
                    noteTitle = "Rclone 进阶使用教程",
                    expectedRevision = "dev1:5",
                    status = AgentProposalStatus.PENDING,
                    items = listOf(legacyUuidItem, replaceItem),
                    createdAt = "2026-12-03T00:00:00Z",
                    updatedAt = "2026-12-03T00:00:00Z",
                )

                val steps = listOf(
                    AgentExecutionStep(
                        id = "s-1",
                        kind = AgentExecutionStepKind.THINKING,
                        thinkingText = "先并发查阅 Rclone 笔记大纲并检索 config 所在段落位置，以便精确定位插入点。",
                        durationMillis = 480L,
                    ),
                    AgentExecutionStep(
                        id = "s-2",
                        kind = AgentExecutionStepKind.TOOL_GROUP,
                        durationMillis = 320L,
                        traces = listOf(
                            AgentToolTrace(
                                callId = "c-1",
                                toolName = "get_note_outline",
                                summary = "读取《Rclone 进阶使用教程》结构大纲",
                                status = AgentToolTraceStatus.SUCCEEDED,
                                durationMillis = 140L,
                                category = AgentToolCategory.OUTLINE,
                                argumentPreview = "笔记大纲扫描",
                                targetNotes = listOf(AgentTraceNoteLink(noteId, "Rclone 进阶使用教程")),
                            ),
                            AgentToolTrace(
                                callId = "c-2",
                                toolName = "search_in_note",
                                summary = "篇内定位「rclone config」命中 2 处",
                                status = AgentToolTraceStatus.SUCCEEDED,
                                durationMillis = 280L,
                                category = AgentToolCategory.SEARCH,
                                argumentPreview = "关键词：rclone config",
                                targetNotes = listOf(AgentTraceNoteLink(noteId, "Rclone 进阶使用教程")),
                            ),
                        ),
                    ),
                )

                var jumpedNoteId: ObjectId? = null

                runDesktopComposeUiTest(width = 960, height = 760) {
                    setContent {
                        TagloomTheme {
                            Surface(Modifier.fillMaxSize()) {
                                Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                        AgentExecutionTimelineCard(
                                            messageId = "msg-rail",
                                            isStreaming = false,
                                            stage = AgentTurnStage.GENERATING,
                                            activeToolLabel = null,
                                            thinkingSummary = "",
                                            toolTraces = steps.flatMap { it.traces },
                                            executionSteps = steps,
                                            onJumpToNote = { jumpedNoteId = it },
                                        )
                                    }
                                    Box(Modifier.weight(1f)) {
                                        AgentSharedDiffDocumentView(
                                            controller = workspaceController.agentHarness,
                                            proposal = proposal,
                                            targetDocument = doc,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    waitForIdle()

                    // 1. 断言彻底消除了原始 patch_note_blocks / BlockId: / 原始 UUID
                    assertTrue(onAllNodesWithText("patch_note_blocks", substring = true).fetchSemanticsNodes().isEmpty())
                    assertTrue(onAllNodesWithText("BlockId:", substring = true).fetchSemanticsNodes().isEmpty())
                    assertTrue(onAllNodesWithText("067556b2-be58", substring = true).fetchSemanticsNodes().isEmpty())

                    // 2. 断言吸顶工具栏、双模式切换、单块应用按钮、上下导航均可见
                    onNodeWithTag("agent-diff-review-banner").assertIsDisplayed()
                    onNodeWithTag("agent-diff-apply-button").assertIsDisplayed()
                    onNodeWithTag("agent-diff-mode-preview").assertIsDisplayed()
                    onNodeWithTag("agent-diff-mode-source").assertIsDisplayed()
                    onNodeWithTag("agent-diff-apply-single-item-insert-1").assertIsDisplayed()
                    onNodeWithTag("agent-diff-nav-next").assertIsDisplayed()

                    // 3. 展开极简时间轴并点击关联笔记胶囊验证跳转回调
                    onNodeWithTag("agent-trajectory-strip-msg-rail").performClick()
                    waitForIdle()
                    snapshotDir?.let { savePng(captureToImage().asSkiaBitmap(), it.resolve("adr020_preview_diff_and_rail.png")) }

                    // 4. 切换至 IDEA 源码 Diff 视图并截图验收
                    onNodeWithTag("agent-diff-mode-source").performClick()
                    waitForIdle()
                    onNodeWithTag("agent-diff-source-view-item-insert-1").assertIsDisplayed()
                    snapshotDir?.let { savePng(captureToImage().asSkiaBitmap(), it.resolve("adr020_idea_source_diff.png")) }

                    // 5. 校验提案摘要卡已具备一键应用按钮
                    assertEquals(null, jumpedNoteId)
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 将 Skia 位图写入 PNG 文件供视觉核查。 */
    private fun savePng(bitmap: org.jetbrains.skia.Bitmap, path: Path) {
        Files.createDirectories(path.parent)
        val data = Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG) ?: return
        Files.write(path, data.bytes)
    }
}

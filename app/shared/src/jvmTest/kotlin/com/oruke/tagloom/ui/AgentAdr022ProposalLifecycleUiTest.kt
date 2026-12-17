package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.ai.AgentProposalKind
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AgentThreadMessage
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.model.ActorId
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.workspace.ServerRecoveryTestEnvironment
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证 ADR-022 历史与过期 Diff 修改提案治理：
 * 1. 四级展示模式判定（历史过期默认折叠、最新一轮手改温和展开、已应用/已放弃单行收口、未保存草稿保持活跃）；
 * 2. 过期态彻底隐藏失效的审阅 Diff 按钮，点击折叠条可就地展开重算/复制/放弃；
 * 3. 新回合到达导致旧审阅提案降级为历史过期时，自动退出 `activeReviewProposalId` 防滞留。
 */
@OptIn(ExperimentalTestApi::class)
class AgentAdr022ProposalLifecycleUiTest {
    /** 验证 [resolveProposalDisplayMode] 对全生命周期与多轮对话场景的精确分级判定。 */
    @Test
    fun classifiesProposalDisplayModesAcrossLifecycleAndTurns() {
        val noteId = ObjectId("note-rclone")
        val msg1 = AgentThreadMessage(id = "m-1", role = AiChatRole.ASSISTANT, content = "首轮提案", createdAt = "2026-12-09T00:00:01Z")
        val msg2 = AgentThreadMessage(id = "m-2", role = AiChatRole.ASSISTANT, content = "第二轮回复", createdAt = "2026-12-09T00:01:01Z")

        val p1 = sampleProposal("p-1", "m-1", noteId, expectedRev = "d06a6273:5")
        val p2 = sampleProposal("p-2", "m-2", noteId, expectedRev = "0a05c750:4")
        val pApplied = p1.copy(id = "p-app", status = AgentProposalStatus.APPLIED, appliedSummary = "1/1")
        val pDiscarded = p1.copy(id = "p-dis", status = AgentProposalStatus.DISCARDED)

        val stale = AgentProposalConflictState(AgentProposalConflictKind.STALE_REVISION, "0a05c750:4")
        val dirty = AgentProposalConflictState(AgentProposalConflictKind.UNSAVED_EDITOR_DIRTY, "0a05c750:4")
        val missing = AgentProposalConflictState(AgentProposalConflictKind.TARGET_MISSING)
        val ok = AgentProposalConflictState(AgentProposalConflictKind.NONE, "0a05c750:4")

        assertEquals(
            AgentProposalDisplayMode.APPLIED_COMPACT,
            resolveProposalDisplayMode(pApplied, stale, listOf(msg1, msg2), listOf(pApplied)),
        )
        assertEquals(
            AgentProposalDisplayMode.DISCARDED_COMPACT,
            resolveProposalDisplayMode(pDiscarded, stale, listOf(msg1, msg2), listOf(pDiscarded)),
        )
        assertEquals(
            AgentProposalDisplayMode.ACTIVE_FULL,
            resolveProposalDisplayMode(p2, ok, listOf(msg1, msg2), listOf(p1, p2)),
        )
        assertEquals(
            AgentProposalDisplayMode.ACTIVE_FULL,
            resolveProposalDisplayMode(p2, dirty, listOf(msg1, msg2), listOf(p1, p2)),
        )
        // 最新一轮且同篇笔记无更新提案 -> 温和展开
        assertEquals(
            AgentProposalDisplayMode.EXPIRED_LATEST_SOFT,
            resolveProposalDisplayMode(p2, stale, listOf(msg1, msg2), listOf(p1, p2)),
        )
        assertEquals(
            AgentProposalDisplayMode.EXPIRED_LATEST_SOFT,
            resolveProposalDisplayMode(p2, missing, listOf(msg1, msg2), listOf(p1, p2)),
        )
        // 非最新轮次过期 -> 默认折叠为低调灰条
        assertEquals(
            AgentProposalDisplayMode.EXPIRED_COLLAPSED,
            resolveProposalDisplayMode(p1, stale, listOf(msg1, msg2), listOf(p1, p2)),
        )
        // 即使在最新一轮，若同篇笔记已产生更新提案或用户刚发出了新一轮在途提问 -> 降级为默认折叠
        val p2Earlier = p2.copy(id = "p-2-old")
        assertEquals(
            AgentProposalDisplayMode.EXPIRED_COLLAPSED,
            resolveProposalDisplayMode(p2Earlier, stale, listOf(msg2), listOf(p2Earlier, p2)),
        )
        assertEquals(
            AgentProposalDisplayMode.EXPIRED_COLLAPSED,
            resolveProposalDisplayMode(p2, stale, listOf(msg2), listOf(p2), hasPendingUserTurn = true),
        )
    }

    /** 端到端渲染包含历史过期折叠条、已应用/已放弃单行条及最新一轮温和过期卡的伴随栏，并输出 Skia 视觉截图。 */
    @Test
    fun verifiesCollapsedHistoricalExpiredSoftLatestCompactSettledAndAutoCloseStaleReview() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val snapshotDir = (System.getProperty("tagloom.adr022.snapshotDir")
            ?: System.getenv("TAGLOOM_ADR022_SNAPSHOT_DIR"))
            ?.takeIf(String::isNotBlank)
            ?.let(Path::of)

        try {
            ServerRecoveryTestEnvironment().use { env ->
                val device = env.device("adr022-ui-verify")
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

                val noteId = ObjectId("note-rclone-adr022")
                val doc = EditorDocument(
                    id = noteId,
                    note = Note(
                        title = "Rclone 进阶使用教程 - 常用命令参数详解",
                        directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                        blocks = listOf(
                            Block(
                                id = BlockId("blk-1"),
                                type = BlockTypes.PARAGRAPH,
                                orderKey = "0001",
                                content = RichTextBlockContent(RichText(listOf(InlineRun("rclone config 常用命令说明")))),
                            ),
                        ),
                    ),
                    revision = ObjectRevision(ActorId("0a05c750"), 4),
                    createdAt = "2026-12-09T00:00:00Z",
                    updatedAt = "2026-12-09T00:10:00Z",
                    persisted = true,
                    dirty = false,
                )
                workspaceController.editorState.documents.clear()
                workspaceController.editorState.documents.add(doc)
                workspaceController.editorState.selectDocument(noteId)

                val pOldExpired = sampleProposal("p-old-expired", "m-a1", noteId, expectedRev = "d06a6273:5")
                val pApplied = sampleProposal(
                    id = "p-applied",
                    messageId = "m-a2",
                    noteId = noteId,
                    expectedRev = "d06a6273:5",
                    status = AgentProposalStatus.APPLIED,
                    appliedSummary = "1/1",
                )
                val pDiscarded = sampleProposal(
                    id = "p-discarded",
                    messageId = "m-a3",
                    noteId = noteId,
                    expectedRev = "d06a6273:5",
                    status = AgentProposalStatus.DISCARDED,
                )
                val pLatestStale = sampleProposal("p-latest-stale", "m-a4", noteId, expectedRev = "0a05c750:3")

                val threadId = ObjectId("thread-adr022")
                val initialThread = AgentThread(
                    id = threadId,
                    title = "引用片段：rclone config",
                    createdAt = "2026-12-09T00:00:00Z",
                    lastMessageAt = "2026-12-09T00:12:00Z",
                    messages = listOf(
                        AgentThreadMessage(id = "m-a1", role = AiChatRole.ASSISTANT, content = "已生成初版修改建议（后被覆盖）。", createdAt = "2026-12-09T00:01:00Z"),
                        AgentThreadMessage(id = "m-a2", role = AiChatRole.ASSISTANT, content = "已优化安装脚本并完成安全提示补充。", createdAt = "2026-12-09T00:05:00Z"),
                        AgentThreadMessage(id = "m-a3", role = AiChatRole.ASSISTANT, content = "另一版可选排版方案。", createdAt = "2026-12-09T00:08:00Z"),
                        AgentThreadMessage(id = "m-a4", role = AiChatRole.ASSISTANT, content = "最新一轮微调建议（手改笔记后刚过期）。", createdAt = "2026-12-09T00:12:00Z"),
                    ),
                    proposals = listOf(pOldExpired, pApplied, pDiscarded, pLatestStale),
                )
                val agent = workspaceController.agentHarness
                val entry = WorkspaceAgentThreadEntry(thread = initialThread, revision = null, incognito = false)
                agent.threads = listOf(entry)
                agent.selectedThreadId = threadId
                agent.companionVisible = true

                // 验证：若原先正打开历史过期提案审阅态，更新会话时应自动退出旧审阅态避免滞留
                agent.activeReviewProposalId = pOldExpired.id
                agent.replaceThreadInPlace(entry)
                assertNull(agent.activeReviewProposalId, "历史过期提案在会话更新时必须自动退出旧审阅态")

                runDesktopComposeUiTest(width = 430, height = 860) {
                    setContent {
                        TagloomTheme {
                            CompositionLocalProvider(LocalWorkspaceAgentHarness provides agent) {
                                Surface(Modifier.fillMaxSize()) {
                                    AgentCompanionPane(
                                        controller = agent,
                                        editorState = workspaceController.editorState,
                                        savedQueries = emptyList(),
                                        enabledModels = emptyList(),
                                        isCompactViewport = false,
                                        onOpenSettings = {},
                                        onSaveEditorChanges = {},
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }

                    waitForIdle()

                    // 1. 历史过期默认折叠为单行灰条，未展开前不显示正文与按钮
                    onNodeWithTag("agent-proposal-compact-expired-p-old-expired").assertIsDisplayed()
                    assertTrue(onAllNodesWithTag("agent-proposal-expired-body-p-old-expired").fetchSemanticsNodes().isEmpty())
                    assertTrue(onAllNodesWithTag("agent-proposal-review-left-p-old-expired").fetchSemanticsNodes().isEmpty())

                    // 2. 已应用与已放弃均统一收口为简洁单行记录条
                    onNodeWithTag("agent-proposal-compact-applied-p-applied").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-compact-discarded-p-discarded").assertIsDisplayed()

                    // 3. 最新一轮手改碰过期：温和展开且隐藏失效的审阅/一键应用按钮，保留重算/复制/放弃
                    onNodeWithTag("agent-proposal-card-p-latest-stale").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-conflict-warning-p-latest-stale").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-recalc-p-latest-stale").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-copy-p-latest-stale").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-discard-p-latest-stale").assertIsDisplayed()
                    assertTrue(onAllNodesWithTag("agent-proposal-review-left-p-latest-stale").fetchSemanticsNodes().isEmpty())
                    assertTrue(onAllNodesWithTag("agent-proposal-quick-apply-p-latest-stale").fetchSemanticsNodes().isEmpty())

                    snapshotDir?.let {
                        savePng(
                            onAllNodes(isRoot())[0].captureToImage().asSkiaBitmap(),
                            it.resolve("adr022_collapsed_and_soft_latest.png"),
                        )
                    }

                    // 4. 点击历史过期记录条就地展开，提供温和说明与重算/复制/放弃，不出现失效审阅按钮
                    onNodeWithTag("agent-proposal-expired-toggle-p-old-expired").performClick()
                    waitForIdle()
                    onNodeWithTag("agent-proposal-expired-body-p-old-expired").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-recalc-p-old-expired").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-copy-p-old-expired").assertIsDisplayed()
                    onNodeWithTag("agent-proposal-discard-p-old-expired").assertIsDisplayed()
                    assertTrue(onAllNodesWithTag("agent-proposal-review-left-p-old-expired").fetchSemanticsNodes().isEmpty())

                    snapshotDir?.let {
                        savePng(
                            onAllNodes(isRoot())[0].captureToImage().asSkiaBitmap(),
                            it.resolve("adr022_historical_expired_expanded.png"),
                        )
                    }
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 构造用于多态提案生命周期测试的精简提案样例。 */
    private fun sampleProposal(
        id: String,
        messageId: String,
        noteId: ObjectId,
        expectedRev: String,
        status: AgentProposalStatus = AgentProposalStatus.PENDING,
        appliedSummary: String? = null,
    ): AgentMutationProposal = AgentMutationProposal(
        id = id,
        messageId = messageId,
        kind = AgentProposalKind.PATCH_NOTE,
        noteId = noteId,
        noteTitle = "Rclone 进阶使用教程 - 常用命令参数详解",
        expectedRevision = expectedRev,
        status = status,
        appliedSummary = appliedSummary,
        items = listOf(
            AgentProposalItem(
                id = "$id-item-1",
                kind = AgentProposalItemKind.INSERT_AFTER_BLOCK,
                toolLabel = "patch_note_blocks",
                label = "补充 rclone config 常用子命令",
                oldPreview = "",
                newPreview = "### `rclone config` 常用子命令",
                targetBlockId = BlockId("blk-1"),
                markdown = "### `rclone config` 常用子命令",
            ),
        ),
        createdAt = "2026-12-09T00:00:00Z",
        updatedAt = "2026-12-09T00:00:00Z",
    )

    /** 将 Skia 位图保存为 PNG 供视觉核查。 */
    private fun savePng(bitmap: org.jetbrains.skia.Bitmap, path: Path) {
        Files.createDirectories(path.parent)
        val data = Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG) ?: return
        Files.write(path, data.bytes)
    }
}

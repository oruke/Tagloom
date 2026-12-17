package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.oruke.tagloom.workspace.ServerRecoveryTestEnvironment
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证笔记伴随栏专属会话归属（`boundNoteId`）、自动挂载「当前笔记」芯片与分组切换全链路闭环：
 * 1. 记忆中心最新通用会话（`boundNoteId = null`）绝不串入普通笔记伴随栏；
 * 2. 打开笔记 A 自动切回笔记 A 最新绑定会话并挂载「当前笔记」芯片；切至无历史会话的笔记 B 自动进入空白草稿（不刷空会话）；
 * 3. 手动点 `×` 取消自动芯片后本篇内不弹回且 `resolveEffectiveActiveNoteIdForTurn` 返回 `null`（所见即所得）；
 * 4. 划选询问仅挂划选预览卡不叠两张芯片，发送成功后原子创建 `boundNoteId = noteB` 会话并自动恢复当前笔记芯片；
 * 5. `LOCKED` 笔记绝不自动挂载芯片；引用角标跳转保留来源会话；顶部下拉按「本篇笔记的会话 / 其他最近会话」分组展示。
 */
@OptIn(ExperimentalTestApi::class)
class AgentCompanionNoteBindingUiTest {
    /** 端到端验证伴随栏按笔记归属联动、自动引用芯片生命周期、所见即所得取消、分组下拉与 LOCKED 隔离。 */
    @Test
    fun bindsCompanionThreadsPerNoteAndManagesAutoCurrentNoteChip() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            CompanionMockSseServer().use { mockAi ->
                ServerRecoveryTestEnvironment().use { env ->
                    val peer = env.device("companion-note-binding")
                    val workspaceController = WorkspaceUiController(
                        gateway = peer.gateway,
                        searchEngine = peer.capabilities.searchEngine,
                        editorState = TagloomEditorState(
                            idFactory = peer.gateway::createOpaqueId,
                            timestampProvider = peer.gateway::currentUtcTimestamp,
                        ),
                    )
                    val noteAId: com.oruke.tagloom.core.model.ObjectId
                    val noteBId: com.oruke.tagloom.core.model.ObjectId
                    val noteLockedId: com.oruke.tagloom.core.model.ObjectId
                    val noteAThreadId: com.oruke.tagloom.core.model.ObjectId
                    val memoryThreadId: com.oruke.tagloom.core.model.ObjectId

                    runBlocking {
                        checkNotNull(peer.gateway.prepareCreation(null))
                        peer.gateway.confirmCreation()
                        peer.gateway.agentConfig.saveConnection(
                            WorkspaceConnectionSaveDraft(
                                connectionId = "conn-bind",
                                name = "Mock Local",
                                baseUrl = mockAi.baseUrl,
                                protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                                authMode = AiAuthMode.NONE,
                            ),
                        )
                        val model = AiModelConfig(
                            connectionId = "conn-bind",
                            modelId = "mock-bind",
                            displayName = "Mock Bind",
                            contextWindowTokens = 64_000,
                            toolsState = AiModelToolsState.VERIFIED,
                            enabled = true,
                        )
                        peer.gateway.agentConfig.saveModel(model)
                        val loadedCfg = peer.gateway.agentConfig.load().config
                        peer.gateway.agentConfig.savePreferences(
                            loadedCfg.preferences.copy(
                                defaultModelId = model.id,
                                defaultScope = AiRetrievalScope.CITED_ONLY,
                            ),
                        )

                        noteAId = peer.gateway.saveNote(
                            null,
                            Note(
                                title = "Rclone 进阶教程",
                                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                                blocks = listOf(
                                    Block(
                                        id = BlockId("blk-a-1"),
                                        type = BlockTypes.PARAGRAPH,
                                        orderKey = "a",
                                        content = RichTextBlockContent(RichText(listOf(InlineRun("Rclone 笔记正文")))),
                                    ),
                                ),
                            ),
                        ).id
                        noteBId = peer.gateway.saveNote(
                            null,
                            Note(
                                title = "全新未聊过笔记 B",
                                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                                blocks = listOf(
                                    Block(
                                        id = BlockId("blk-b-1"),
                                        type = BlockTypes.PARAGRAPH,
                                        orderKey = "a",
                                        content = RichTextBlockContent(RichText(listOf(InlineRun("这是笔记 B 的划选段落内容")))),
                                    ),
                                ),
                            ),
                        ).id
                        noteLockedId = peer.gateway.saveNote(
                            null,
                            Note(
                                title = "机密锁定笔记 C",
                                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                                aiAccessPolicy = AiAccessPolicy.LOCKED,
                                blocks = listOf(
                                    Block(
                                        id = BlockId("blk-c-1"),
                                        type = BlockTypes.PARAGRAPH,
                                        orderKey = "a",
                                        content = RichTextBlockContent(RichText(listOf(InlineRun("LOCKED_SECRET")))),
                                    ),
                                ),
                            ),
                        ).id

                        val harness = requireNotNull(peer.gateway.agentHarness)
                        // 先创建笔记 A 的专属会话，再创建一条时间戳更晚的记忆中心通用会话（boundNoteId = null）
                        noteAThreadId = harness.createThread(
                            incognito = false,
                            selectedModelId = model.id,
                            initialTitle = "Rclone 专属优化讨论",
                            boundNoteId = noteAId,
                        ).id
                        Thread.sleep(15)
                        memoryThreadId = harness.createThread(
                            incognito = false,
                            selectedModelId = model.id,
                            initialTitle = "请先调用 memory_bootstrap 浏览...",
                            boundNoteId = null,
                        ).id

                        peer.gateway.lock()
                        workspaceController.openRecentWorkspace()
                        workspaceController.editorState.selectDocument(noteAId)
                        workspaceController.agentHarness.ensureInitialized()
                    }

                    val agent = workspaceController.agentHarness
                    // 1. 虽记忆中心会话最新，但当前在笔记 A 点开伴随栏应自动命中笔记 A 专属会话并挂载当前笔记芯片
                    agent.toggleCompanionPane()
                    assertTrue(agent.companionVisible)
                    assertEquals(noteAThreadId, agent.selectedThreadId)
                    assertEquals(1, agent.activeContextRefs.size)
                    assertTrue(agent.activeContextRefs.single().autoAttached)
                    assertEquals(noteAId, agent.activeContextRefs.single().noteId)

                    // 2. 在 UI 中验证「当前笔记」自动芯片与伴随栏顶部「本篇笔记的会话 / 其他最近会话」分组下拉
                    runDesktopComposeUiTest(width = 460, height = 760) {
                        setContent {
                            TagloomTheme(darkTheme = false) {
                                CompositionLocalProvider(LocalWorkspaceAgentHarness provides agent) {
                                    Surface(Modifier.fillMaxSize()) {
                                        AgentCompanionPane(
                                            controller = agent,
                                            editorState = workspaceController.editorState,
                                            savedQueries = agent.savedQueriesSnapshot,
                                            enabledModels = agent.enabledModels,
                                            isCompactViewport = false,
                                            onOpenSettings = {},
                                            onSaveEditorChanges = {},
                                        )
                                    }
                                }
                            }
                        }
                        waitForIdle()
                        onNodeWithTag("agent-composer-ref-auto-note:${noteAId.value}").assertIsDisplayed()
                        onNodeWithText("当前笔记").assertIsDisplayed()

                        onNodeWithTag("agent-companion-thread-selector").performClick()
                        waitForIdle()
                        onNodeWithTag("agent-companion-group-current-note").assertIsDisplayed()
                        onNodeWithTag("agent-companion-group-other-threads").assertIsDisplayed()
                        onNodeWithTag("agent-companion-thread-item-${noteAThreadId.value}").assertIsDisplayed()
                        onNodeWithTag("agent-companion-thread-item-${memoryThreadId.value}").assertIsDisplayed()
                    }

                    // 3. 切到无历史会话的笔记 B：自动进入空白草稿（不创建空会话文件）并挂载笔记 B 的自动芯片
                    val persistedCountBeforeSwitch = agent.threads.size
                    runBlocking {
                        workspaceController.editorState.selectDocument(noteBId)
                        agent.syncCompanionThreadForCurrentContext()
                    }
                    assertNull(agent.selectedThreadId, "笔记 B 无历史会话时应进入空白新会话草稿")
                    assertEquals(noteBId, agent.draftBoundNoteId)
                    assertEquals(persistedCountBeforeSwitch, agent.threads.size, "浏览新笔记不得凭空落盘空会话")
                    assertEquals(1, agent.activeContextRefs.size)
                    assertEquals(noteBId, agent.activeContextRefs.single().noteId)
                    assertTrue(agent.activeContextRefs.single().autoAttached)

                    // 4. 点 × 取消当前笔记自动芯片 -> 本篇内不再弹回，且发消息时 activeNoteId 为 null（所见即所得）
                    agent.removeContextRef("auto-note:${noteBId.value}")
                    runBlocking { agent.syncCompanionThreadForCurrentContext() }
                    assertTrue(agent.activeContextRefs.isEmpty())
                    assertNull(agent.resolveEffectiveActiveNoteIdForTurn(emptyList()))

                    // 5. 划选笔记 B 文本点击「✦ 询问」：仅保留划选预览卡不叠两张芯片，发送成功后原子创建绑定 noteB 的会话并恢复当前笔记芯片
                    val attached = agent.attachBlocksFromEditorQuickAction(
                        noteId = noteBId,
                        blockIds = listOf(BlockId("blk-b-1")),
                        lockedMessage = "已锁定",
                        attachedMessage = "已引用",
                        quotedText = "这是笔记 B 的划选段落内容",
                        startFreshThreadIfNonEmpty = true,
                    )
                    assertTrue(attached)
                    assertEquals(1, agent.activeContextRefs.size)
                    assertFalse(agent.activeContextRefs.single().autoAttached, "划选询问时不应重复叠加自动当前笔记芯片")
                    assertEquals("这是笔记 B 的划选段落内容", agent.activeContextRefs.single().quotedText)

                    runBlocking {
                        agent.promptDraft = "润色一下这段"
                        agent.sendMessage()
                    }
                    val createdForB = agent.selectedThreadEntry
                    assertNotNull(createdForB)
                    assertEquals(noteBId, createdForB.thread.boundNoteId, "首条发送落盘的伴随会话必须绑定笔记 B")
                    assertEquals(1, agent.activeContextRefs.size, "发送后应清空划选预览卡并自动恢复当前笔记芯片")
                    assertTrue(agent.activeContextRefs.single().autoAttached)
                    assertEquals(noteBId, agent.activeContextRefs.single().noteId)

                    // 6. 切到 LOCKED 笔记 C：进入空白草稿且绝不自动挂载任何芯片，也不传入 activeNoteId
                    runBlocking {
                        workspaceController.editorState.selectDocument(noteLockedId)
                        agent.syncCompanionThreadForCurrentContext()
                    }
                    assertNull(agent.selectedThreadId)
                    assertTrue(agent.activeContextRefs.isEmpty(), "LOCKED 笔记严禁自动挂载芯片")
                    assertNull(agent.resolveEffectiveActiveNoteIdForTurn(emptyList()))

                    // 7. 切回记忆中心页：自动切回通用记忆会话且不挂普通笔记芯片
                    runBlocking {
                        agent.openMemoryCenterPage()
                        agent.syncCompanionThreadForCurrentContext()
                    }
                    assertEquals(memoryThreadId, agent.selectedThreadId)
                    assertTrue(agent.activeContextRefs.isEmpty())

                    // 8. 切回笔记 A 并点击引用角标跳转到笔记 B：保留笔记 A 来源会话不被强行冲掉
                    runBlocking {
                        agent.selectNoteFromSidebarRecent(noteAId)
                        agent.syncCompanionThreadForCurrentContext()
                    }
                    assertEquals(noteAThreadId, agent.selectedThreadId)
                    runBlocking {
                        agent.jumpToCitation(
                            entry = AgentSourceEntry(
                                sourceIndex = 1,
                                noteId = noteBId,
                                noteTitle = "全新未聊过笔记 B",
                                blockId = BlockId("blk-b-1"),
                                revision = "local:1",
                                excerpt = "摘录",
                            ),
                            isCompactViewport = false,
                        )
                        agent.syncCompanionThreadForCurrentContext()
                    }
                    assertEquals(noteBId, workspaceController.editorState.selectedDocumentId)
                    assertEquals(noteAThreadId, agent.selectedThreadId, "从引用角标跳转至另一篇笔记应保留来源会话")
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}

/**
 * 用于伴随栏笔记归属端到端测试的轻量回环 SSE 桩服务。
 */
private class CompanionMockSseServer : AutoCloseable {
    /** 回环 HTTP 服务器实例。 */
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    /** 本地测试端点 URL。 */
    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}/v1"

    init {
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/v1/chat/completions", ::handleCompletions)
        server.start()
    }

    /** 返回极简流式回答以验证首轮落盘与引用恢复闭环。 */
    private fun handleCompletions(exchange: HttpExchange) {
        exchange.requestBody.readBytes()
        val body = (
            "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"已完成笔记润色建议。\"}}]}\n\n" +
                "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":60,\"completion_tokens\":12,\"total_tokens\":72}}\n\n" +
                "data: [DONE]\n\n"
            ).toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.responseBody.use { it.write(body) }
    }

    override fun close() {
        server.stop(0)
    }
}

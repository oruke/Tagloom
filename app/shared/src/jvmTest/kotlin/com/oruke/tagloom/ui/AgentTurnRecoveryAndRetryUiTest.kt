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
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.oruke.tagloom.workspace.ServerRecoveryTestEnvironment
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 端到端验证 Codex 风格中断保留、切模型一键重试、最后一轮撤回回滚直写冲突保护及等待重试实时 UI 状态：
 * 1. 上游 503 耗尽重试后不污染输入框，失败回合落盘保留在消息流并渲染内联错误卡片与「重试 / 撤回」；
 * 2. 切换模型后点击「重试」，先撤回失败轮次再用新模型原样重发，消息数不膨胀且输入框保持清爽；
 * 3. `AUTO_APPLY` 写入两篇笔记后若其中一篇被手动二次编辑，撤回最后一轮会还原未触碰笔记并保留手动二次编辑笔记；
 * 4. `RETRYING` 阶段时间轴实时展示本地化原因与重试次数。
 */
@OptIn(ExperimentalTestApi::class)
class AgentTurnRecoveryAndRetryUiTest {
    /** 验证 503 失败保留、不回填草稿、切模型重试以及「继续」续接全闭环。 */
    @Test
    fun persistsFailedTurnWithoutPollutingComposerAndSupportsModelSwitchRetry() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            RecoveryMockAiServer().use { mockAi ->
                ServerRecoveryTestEnvironment().use { env ->
                    val peer = env.device("turn-recovery-ui")
                    val workspaceController = WorkspaceUiController(
                        gateway = peer.gateway,
                        searchEngine = peer.capabilities.searchEngine,
                        editorState = TagloomEditorState(
                            idFactory = peer.gateway::createOpaqueId,
                            timestampProvider = peer.gateway::currentUtcTimestamp,
                        ),
                    )
                    val model503 = AiModelConfig(
                        connectionId = "conn-rec",
                        modelId = "model-503",
                        displayName = "Overloaded Model",
                        contextWindowTokens = 64_000,
                        toolsState = AiModelToolsState.VERIFIED,
                        enabled = true,
                    )
                    val modelOk = AiModelConfig(
                        connectionId = "conn-rec",
                        modelId = "model-ok",
                        displayName = "Healthy Model",
                        contextWindowTokens = 64_000,
                        toolsState = AiModelToolsState.VERIFIED,
                        enabled = true,
                    )
                    runBlocking {
                        checkNotNull(peer.gateway.prepareCreation(null))
                        peer.gateway.confirmCreation()
                        peer.gateway.agentConfig.saveConnection(
                            WorkspaceConnectionSaveDraft(
                                connectionId = "conn-rec",
                                name = "Mock Loopback",
                                baseUrl = mockAi.baseUrl,
                                protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                                authMode = AiAuthMode.NONE,
                            ),
                        )
                        peer.gateway.agentConfig.saveModel(model503)
                        peer.gateway.agentConfig.saveModel(modelOk)
                        val loadedCfg = peer.gateway.agentConfig.load().config
                        peer.gateway.agentConfig.savePreferences(
                            loadedCfg.preferences.copy(defaultModelId = model503.id),
                        )
                        peer.gateway.lock()
                        workspaceController.openRecentWorkspace()
                        workspaceController.agentHarness.ensureInitialized()
                        workspaceController.agentHarness.startNewThread(incognito = false, openFullScreen = true)
                        workspaceController.agentHarness.promptDraft = "总结这份方案要点"
                        workspaceController.agentHarness.sendMessage()
                    }

                    val agent = workspaceController.agentHarness
                    // 1. 重试用尽后：输入框必须保持清空（不回填草稿），失败回合直接保留在会话中
                    assertEquals("", agent.promptDraft)
                    assertNull(agent.turnErrorCode)
                    val failedThread = checkNotNull(agent.selectedThreadEntry).thread
                    assertEquals(2, failedThread.messages.size)
                    val failedAssistant = failedThread.messages.last()
                    assertEquals("server:http_503_UNAVAILABLE", failedAssistant.errorCode)
                    assertTrue(mockAi.requests.count { it.contains("\"model-503\"") } == 3)

                    runDesktopComposeUiTest(width = 1120, height = 760) {
                        setContent {
                            TagloomTheme {
                                CompositionLocalProvider(LocalWorkspaceAgentHarness provides agent) {
                                    Surface(Modifier.fillMaxSize()) {
                                        AgentWorkspaceScreen(
                                            controller = agent,
                                            editorState = workspaceController.editorState,
                                            savedQueries = workspaceController.savedQueries,
                                            enabledModels = agent.enabledModels,
                                            isCompactViewport = false,
                                            isWideViewport = true,
                                            showMenuButton = false,
                                            onOpenMenu = {},
                                            onOpenSettings = {},
                                            onSaveEditorChanges = {},
                                        )
                                    }
                                }
                            }
                        }
                        waitForIdle()
                        onNodeWithTag("agent-msg-error-card-${failedAssistant.id}").assertIsDisplayed()
                        onNodeWithTag("agent-msg-error-retry-${failedAssistant.id}").assertIsDisplayed()
                        onNodeWithTag("agent-msg-error-withdraw-${failedAssistant.id}").assertIsDisplayed()

                        // 2. 切到健康模型后点击「重试」：应撤回失败轮次并用新模型重发，不增加残留消息数
                        runBlocking { agent.updateModelAndThinking(modelOk.id, agent.thinkingEffort) }
                        onNodeWithTag("agent-msg-error-retry-${failedAssistant.id}").performClick()
                        waitUntil(timeoutMillis = 10_000L) {
                            agent.runningThreadId == null &&
                                agent.selectedThreadEntry?.thread?.messages?.lastOrNull()?.errorCode == null &&
                                agent.selectedThreadEntry?.thread?.messages?.lastOrNull()?.content?.contains("健康模型重试成功") == true
                        }
                        waitForIdle()
                        val retriedMessages = checkNotNull(agent.selectedThreadEntry).thread.messages
                        assertEquals(2, retriedMessages.size)
                        assertEquals("总结这份方案要点", retriedMessages[0].content)
                        assertEquals("", agent.promptDraft)
                        onNodeWithTag("agent-msg-retry-${retriedMessages[1].id}").assertIsDisplayed()
                        onNodeWithTag("agent-msg-withdraw-${retriedMessages[1].id}").assertIsDisplayed()
                    }
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 验证撤回最后一轮时自动回滚未触碰的 AUTO_APPLY 直写笔记，同时严格保护事后已被用户二次编辑的笔记。 */
    @Test
    fun withdrawsLastTurnRevertingUntouchedAutoApplyWhilePreservingManualEdits() {
        RecoveryMockAiServer().use { mockAi ->
            ServerRecoveryTestEnvironment().use { env ->
                val peer = env.device("turn-rollback-conflict")
                val workspaceController = WorkspaceUiController(
                    gateway = peer.gateway,
                    searchEngine = peer.capabilities.searchEngine,
                    editorState = TagloomEditorState(
                        idFactory = peer.gateway::createOpaqueId,
                        timestampProvider = peer.gateway::currentUtcTimestamp,
                    ),
                )
                val noteAId: ObjectId
                val noteBId: ObjectId
                runBlocking {
                    checkNotNull(peer.gateway.prepareCreation(null))
                    peer.gateway.confirmCreation()
                    val noteA = peer.gateway.saveNote(
                        objectId = null,
                        note = Note(
                            title = "原始标题A",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-a-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a0",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("原文A")))),
                                ),
                            ),
                        ),
                        expectedRevision = null,
                    )
                    val noteB = peer.gateway.saveNote(
                        objectId = null,
                        note = Note(
                            title = "原始标题B",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-b-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a0",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("原文B")))),
                                ),
                            ),
                        ),
                        expectedRevision = null,
                    )
                    noteAId = noteA.id
                    noteBId = noteB.id
                    val revA = checkNotNull(noteA.revision)
                    val revB = checkNotNull(noteB.revision)
                    mockAi.autoUpdateNoteA = noteA.id.value to "${revA.actorId.value}:${revA.sequence}"
                    mockAi.autoUpdateNoteB = noteB.id.value to "${revB.actorId.value}:${revB.sequence}"

                    peer.gateway.agentConfig.saveConnection(
                        WorkspaceConnectionSaveDraft(
                            connectionId = "conn-auto",
                            name = "Mock Auto",
                            baseUrl = mockAi.baseUrl,
                            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                            authMode = AiAuthMode.NONE,
                        ),
                    )
                    val model = AiModelConfig(
                        connectionId = "conn-auto",
                        modelId = "model-auto-two-notes",
                        displayName = "Auto Model",
                        contextWindowTokens = 64_000,
                        toolsState = AiModelToolsState.VERIFIED,
                        enabled = true,
                    )
                    peer.gateway.agentConfig.saveModel(model)
                    val loadedCfg = peer.gateway.agentConfig.load().config
                    peer.gateway.agentConfig.savePreferences(
                        loadedCfg.preferences.copy(defaultModelId = model.id),
                    )
                    peer.gateway.lock()
                    workspaceController.openRecentWorkspace()
                    workspaceController.agentHarness.ensureInitialized()
                    val thread = peer.gateway.agentHarness.createThread(
                        selectedModelId = model.id,
                        retrievalScope = AiRetrievalScope.ALL_NOTES,
                        writeMode = AgentWriteMode.AUTO_APPLY,
                    )
                    workspaceController.agentHarness.reloadThreadsIfLoaded(workspaceController.workspaceSessionMarker)
                    workspaceController.agentHarness.selectThreadForViewing(thread.id, openFullScreen = true)
                    workspaceController.agentHarness.promptDraft = "同时修改两篇笔记标题"
                    workspaceController.agentHarness.sendMessage()

                    // 确认两篇笔记都已被 AUTO_APPLY 直写改名
                    val afterTurnNotes = workspaceController.editorState.documents.associateBy { it.id }
                    assertEquals("AI修改标题A", afterTurnNotes[noteAId]?.note?.title)
                    assertEquals("AI修改标题B", afterTurnNotes[noteBId]?.note?.title)

                    // 用户随后手工二次编辑了笔记 B
                    val noteBAfterAi = checkNotNull(afterTurnNotes[noteBId])
                    peer.gateway.saveNote(
                        objectId = noteBId,
                        note = noteBAfterAi.note.copy(title = "用户手工二次编辑B"),
                        expectedRevision = noteBAfterAi.revision,
                    )

                    // 执行撤回最后一轮：笔记 A 自动还原为「原始标题A」，笔记 B 保留用户手动编辑并进入跳过提示
                    val outcome = checkNotNull(workspaceController.agentHarness.withdrawLastTurn())
                    assertEquals(1, outcome.revertedNoteCount)
                    assertEquals(listOf("用户手工二次编辑B"), outcome.skippedManualEditNotes)
                    assertEquals(0, outcome.entry.thread.messages.size)
                    assertEquals(0, outcome.entry.thread.autoAppliedChanges.size)
                    assertEquals("", workspaceController.agentHarness.promptDraft)

                    workspaceController.refreshConfirmedWorkspace()
                    val finalNotes = workspaceController.editorState.documents.associateBy { it.id }
                    assertEquals("原始标题A", finalNotes[noteAId]?.note?.title)
                    assertEquals("用户手工二次编辑B", finalNotes[noteBId]?.note?.title)
                }
            }
        }
    }

    /** 验证时间轴卡片在 `RETRYING` 阶段正确渲染原因与重试序号。 */
    @Test
    fun rendersRetryingStageReasonAndAttemptInTimelineHeader() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 640, height = 220) {
                setContent {
                    TagloomTheme {
                        Surface(Modifier.fillMaxSize()) {
                            AgentExecutionTimelineCard(
                                messageId = "retry-preview",
                                isStreaming = true,
                                stage = AgentTurnStage.RETRYING,
                                activeToolLabel = null,
                                thinkingSummary = "",
                                toolTraces = emptyList(),
                                retryAttempt = 1,
                                retryMaxAttempts = 2,
                                retryReasonCode = "http_503_UNAVAILABLE",
                            )
                        }
                    }
                }
                waitForIdle()
                onNodeWithText("上游繁忙（503），正在第 1/2 次重试…", substring = true).assertIsDisplayed()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}

/** 仅用于恢复与撤回 UI 测试的本地回环 OpenAI 协议桩服务器。 */
private class RecoveryMockAiServer : AutoCloseable {
    /** 记录所有接收到的原始请求体。 */
    val requests = CopyOnWriteArrayList<String>()

    /** 自动直写测试使用的笔记 A `(noteId, revision)`。 */
    var autoUpdateNoteA: Pair<String, String>? = null

    /** 自动直写测试使用的笔记 B `(noteId, revision)`。 */
    var autoUpdateNoteB: Pair<String, String>? = null

    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val json = Json { ignoreUnknownKeys = true }

    /** 测试基础端点地址。 */
    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}/v1"

    init {
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/v1/chat/completions") { exchange -> handleChat(exchange) }
        server.start()
    }

    /** 按请求模型与历史轮次返回 503、工具调用或正常 SSE 响应。 */
    private fun handleChat(exchange: HttpExchange) {
        val body = exchange.requestBody.bufferedReader().readText()
        requests += body
        val parsed = json.parseToJsonElement(body).jsonObject
        val model = parsed["model"]?.jsonPrimitive?.content.orEmpty()
        val messages = parsed["messages"]?.jsonArray.orEmpty()
        val hasToolResult = messages.any { it.jsonObject["role"]?.jsonPrimitive?.content == "tool" }

        when {
            model == "model-503" -> {
                val err = """{"error":{"code":503,"status":"UNAVAILABLE","message":"overloaded"}}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(503, err.size.toLong())
                exchange.responseBody.use { it.write(err) }
            }

            model == "model-auto-two-notes" && !hasToolResult -> {
                val (idA, revA) = requireNotNull(autoUpdateNoteA)
                val (idB, revB) = requireNotNull(autoUpdateNoteB)
                val argsA = """{\"noteId\":\"$idA\",\"expectedRevision\":\"$revA\",\"title\":\"AI修改标题A\"}"""
                val argsB = """{\"noteId\":\"$idB\",\"expectedRevision\":\"$revB\",\"title\":\"AI修改标题B\"}"""
                val sse = buildString {
                    append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[")
                    append("{\"index\":0,\"id\":\"call_a\",\"type\":\"function\",\"function\":{\"name\":\"update_note_metadata\",\"arguments\":\"$argsA\"}},")
                    append("{\"index\":1,\"id\":\"call_b\",\"type\":\"function\",\"function\":{\"name\":\"update_note_metadata\",\"arguments\":\"$argsB\"}}")
                    append("]},\"finish_reason\":\"tool_calls\"}]}\n\n")
                    append("data: [DONE]\n\n")
                }.toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                exchange.sendResponseHeaders(200, sse.size.toLong())
                exchange.responseBody.use { it.write(sse) }
            }

            model == "model-auto-two-notes" -> {
                writeTextSse(exchange, "已自动更新两篇笔记标题。")
            }

            else -> {
                writeTextSse(exchange, "健康模型重试成功。")
            }
        }
    }

    /** 输出单帧正常文本 SSE 响应。 */
    private fun writeTextSse(exchange: HttpExchange, text: String) {
        val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"
            .toByteArray()
        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
        exchange.sendResponseHeaders(200, sse.size.toLong())
        exchange.responseBody.use { it.write(sse) }
    }

    /** 停止测试服务器。 */
    override fun close() {
        server.stop(0)
    }
}

package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.model.ObjectId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking

/**
 * 验证 [AgentHarness] 首字前重试进度上报、重试耗尽后 Codex 式断点保留落盘以及后续「继续」历史回放契约。
 */
class AgentHarnessRecoveryTest {
    @Test
    fun emitsRetryingProgressAndRecoversCleanly() = runBlocking {
        val streamPort = object : AiStreamPort {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                emit(
                    AiStreamEvent.Retrying(
                        attempt = 1,
                        maxAttempts = 2,
                        delayMillis = 1_500L,
                        reasonCode = "http_503_UNAVAILABLE",
                    ),
                )
                emit(AiStreamEvent.TextDelta("重试后成功回答"))
                emit(AiStreamEvent.Completed(AiTokenUsage(10, 0, 6, 0), AiFinishReason.STOP))
            }

            override suspend fun testConnection(connection: AiProviderConnection, resolvedApiKey: String?) =
                AiConnectionTestResult(true, 10, 1)

            override suspend fun listModels(connection: AiProviderConnection, resolvedApiKey: String?) =
                emptyList<AiRemoteModelInfo>()

            override suspend fun probeToolCalling(connection: AiProviderConnection, resolvedApiKey: String?, modelId: String) =
                AiToolProbeResult(true, null, null)
        }

        val stages = mutableListOf<AgentHarnessProgress>()
        val harness = AgentHarness(streamPort = streamPort)
        val output = harness.runTurn(
            input = baseInput(baseThread()),
            workspacePort = emptyWorkspacePort(),
            onProgress = { stages += it },
        )

        val retryProgress = stages.firstOrNull { it.stage == AgentTurnStage.RETRYING }
        assertNotNull(retryProgress)
        assertEquals(1, retryProgress.retryAttempt)
        assertEquals(2, retryProgress.retryMaxAttempts)
        assertEquals("http_503_UNAVAILABLE", retryProgress.retryReasonCode)
        assertNull(output.errorCode)
        assertNull(output.assistantMessage.errorCode)
        assertEquals("重试后成功回答", output.assistantMessage.content)
        assertTrue(output.shouldGenerateTitle)
    }

    @Test
    fun persistsInterruptedTurnWithPartialToolsAndReplaysOnContinue() = runBlocking {
        var callCount = 0
        val capturedMessages = mutableListOf<List<AiChatMessage>>()
        val streamPort = object : AiStreamPort {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                callCount += 1
                capturedMessages += request.messages
                when (callCount) {
                    1 -> {
                        emit(AiStreamEvent.ToolCallStarted(0, "c1", "list_notes"))
                        emit(AiStreamEvent.ToolCallReady(AiToolCall("c1", "list_notes", "{}")))
                        emit(AiStreamEvent.Completed(AiTokenUsage(12, 0, 4, 0), AiFinishReason.TOOL_CALLS))
                    }
                    2 -> {
                        throw AiProviderException(AiErrorKind.SERVER_ERROR, 503, "http_503_UNAVAILABLE")
                    }
                    else -> {
                        emit(AiStreamEvent.TextDelta("已承接上一轮继续完成"))
                        emit(AiStreamEvent.Completed(AiTokenUsage(20, 0, 8, 0), AiFinishReason.STOP))
                    }
                }
            }

            override suspend fun testConnection(connection: AiProviderConnection, resolvedApiKey: String?) =
                AiConnectionTestResult(true, 10, 1)

            override suspend fun listModels(connection: AiProviderConnection, resolvedApiKey: String?) =
                emptyList<AiRemoteModelInfo>()

            override suspend fun probeToolCalling(connection: AiProviderConnection, resolvedApiKey: String?, modelId: String) =
                AiToolProbeResult(true, null, null)
        }

        val harness = AgentHarness(streamPort = streamPort)
        val interrupted = harness.runTurn(
            input = baseInput(baseThread(), prompt = "盘点工作区笔记"),
            workspacePort = emptyWorkspacePort(),
        )

        // 第一轮在工具执行后的第二步遇到 503：应完整保留提问、工具轨迹与脱敏错误码落盘
        assertEquals("server:http_503_UNAVAILABLE", interrupted.errorCode)
        assertEquals("server:http_503_UNAVAILABLE", interrupted.assistantMessage.errorCode)
        assertEquals(2, interrupted.updatedThread.messages.size)
        assertEquals(1, interrupted.assistantMessage.toolTraces.size)
        assertFalse(interrupted.shouldGenerateTitle)

        // 第二轮直接发送「继续」：历史回放必须带上上一轮中断说明与已完成工具摘要
        val resumed = harness.runTurn(
            input = baseInput(
                thread = interrupted.updatedThread,
                prompt = "继续",
                userId = "u2",
                assistantId = "a2",
            ),
            workspacePort = emptyWorkspacePort(),
        )
        assertNull(resumed.errorCode)
        assertEquals("已承接上一轮继续完成", resumed.assistantMessage.content)
        val resumeHistory = capturedMessages.last()
        val interruptedReplay = resumeHistory.firstOrNull { it.role == AiChatRole.ASSISTANT }
        assertNotNull(interruptedReplay)
        assertTrue(interruptedReplay.content.contains("http_503_UNAVAILABLE"))
        assertTrue(interruptedReplay.content.contains("list_notes"))
    }

    /** 构造空白测试会话。 */
    private fun baseThread(): AgentThread = AgentThread(
        id = ObjectId("thread-recovery-1"),
        title = "新对话",
        createdAt = "2026-12-15T08:00:00Z",
        lastMessageAt = "2026-12-15T08:00:00Z",
    )

    /** 构造测试用单轮输入。 */
    private fun baseInput(
        thread: AgentThread,
        prompt: String = "你好",
        userId: String = "u1",
        assistantId: String = "a1",
    ): AgentHarnessTurnInput {
        val conn = AiProviderConnection(
            connectionId = "conn-1",
            name = "Test",
            baseUrl = "https://example.invalid/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.NONE,
        )
        val model = AiModelConfig(
            connectionId = conn.connectionId,
            modelId = "test-model",
            displayName = "Test Model",
        )
        return AgentHarnessTurnInput(
            thread = thread,
            userMessageId = userId,
            assistantMessageId = assistantId,
            userPrompt = prompt,
            contextRefs = emptyList(),
            model = model,
            connection = conn,
            resolvedApiKey = null,
            preferences = AiAgentPreferences(autoInjectCoreMemories = false),
            nowIsoProvider = { "2026-12-15T08:01:00Z" },
        )
    }

    /** 构造返回固定工具摘要的最小工作区只读端口。 */
    private fun emptyWorkspacePort(): AgentHarnessWorkspacePort = object : AgentHarnessWorkspacePort {
        override suspend fun resolveExplicitContext(refs: List<AgentContextRef>, budget: AiContextBudget) =
            AgentResolvedContextPayload("", emptyList(), emptySet(), false)

        override suspend fun executeReadTool(
            callId: String,
            tool: AgentToolName,
            argumentsJson: String,
            retrievalScope: AiRetrievalScope,
            activeRefs: List<AgentContextRef>,
            maxResultCharacters: Int,
        ): AgentReadToolExecutionOutcome = AgentReadToolExecutionOutcome(
            resultJson = """{"notes":[]}""",
            sources = emptyList(),
            trace = AgentToolTrace(callId = callId, toolName = tool.name.lowercase(), summary = "已列出 0 篇笔记", succeeded = true),
        )
    }
}

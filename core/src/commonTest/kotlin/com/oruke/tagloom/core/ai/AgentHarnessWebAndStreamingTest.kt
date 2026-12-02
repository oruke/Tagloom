package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.sync.AgentThreadReplicaMerge
import com.oruke.tagloom.core.sync.MergeSide
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 验证内置 [AgentHarness] 的知识来源提示词策略、统一联网工具开关、实时流式阶段推送与 `webSearchEnabled` 三方合并。
 */
class AgentHarnessWebAndStreamingTest {
    /** 验证通用知识开关与联网隐私守卫在系统提示词中准确反映，且联网工具仅在显式开启时暴露。 */
    @Test
    fun promptAndWebToolExposureRespectGeneralKnowledgeAndWebSearchToggle() = runBlocking {
        val capturedRequests = mutableListOf<AiStreamRequest>()
        val port = object : AiStreamPort {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                capturedRequests += request
                if (capturedRequests.size == 1 && request.tools.any { it.name == AgentWebToolCatalog.TOOL_WEB_SEARCH }) {
                    emit(AiStreamEvent.ThinkingDelta("先检索官方文档"))
                    emit(AiStreamEvent.ToolCallStarted(0, "call_web_1", AgentWebToolCatalog.TOOL_WEB_SEARCH))
                    emit(
                        AiStreamEvent.ToolCallReady(
                            AiToolCall("call_web_1", AgentWebToolCatalog.TOOL_WEB_SEARCH, """{"query":"rclone google drive"}"""),
                        ),
                    )
                    emit(AiStreamEvent.Completed(AiTokenUsage(uncachedInputTokens = 100, outputTokens = 20), AiFinishReason.TOOL_CALLS))
                } else {
                    emit(AiStreamEvent.TextDelta("运行 `rclone config` 选择 Google Drive 即可。"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(uncachedInputTokens = 140, outputTokens = 30), AiFinishReason.STOP))
                }
            }

            override suspend fun testConnection(connection: AiProviderConnection, resolvedApiKey: String?) =
                AiConnectionTestResult(true, 10, 1)

            override suspend fun listModels(connection: AiProviderConnection, resolvedApiKey: String?) = emptyList<AiRemoteModelInfo>()

            override suspend fun probeToolCalling(connection: AiProviderConnection, resolvedApiKey: String?, modelId: String) =
                AiToolProbeResult(true, "ok")
        }
        val webPort = object : AiWebSearchPort {
            override suspend fun search(request: AiWebSearchRequest): AiWebSearchResponse = AiWebSearchResponse(
                provider = request.provider,
                query = request.query,
                items = listOf(
                    AiWebSearchResultItem(
                        url = "https://rclone.org/drive/",
                        title = "Google drive - Rclone",
                        domain = "rclone.org",
                        snippet = "Run rclone config and pick drive.",
                    ),
                ),
            )

            override suspend fun fetchPage(url: String, maxCharacters: Int): AiWebPageFetchResult =
                AiWebPageFetchResult(url, "Rclone Drive", "rclone.org", "Detailed guide", false)
        }
        val workspacePort = object : AgentHarnessWorkspacePort {
            override suspend fun resolveExplicitContext(refs: List<AgentContextRef>, budget: AiContextBudget) =
                AgentResolvedContextPayload("", emptyList(), emptySet(), false)

            override suspend fun executeReadTool(
                callId: String,
                tool: AgentToolName,
                argumentsJson: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
                maxResultCharacters: Int,
            ) = error("unexpected read tool")
        }

        val harness = AgentHarness(streamPort = port, webSearchPort = webPort)
        val conn = AiProviderConnection("c1", "Test", "https://api.example.com/v1", AiProtocolKind.OPENAI_CHAT_COMPLETIONS, AiAuthMode.NONE)
        val model = AiModelConfig("c1", "gpt-4.1", "GPT-4.1", toolsState = AiModelToolsState.VERIFIED)
        val thread = AgentThread(id = ObjectId("t1"), title = "新对话", createdAt = "2026-11-25T00:00:00Z", lastMessageAt = "2026-11-25T00:00:00Z")

        // 1. 开启联网 + 默认允许通用知识：验证完整实时阶段推进与 webSources 登记
        val progressStages = mutableListOf<AgentTurnStage>()
        var observedRunningTrace = false
        val out = harness.runTurn(
            input = AgentHarnessTurnInput(
                thread = thread,
                userMessageId = "u1",
                assistantMessageId = "a1",
                userPrompt = "rclone 如何连接 Google Drive",
                contextRefs = emptyList(),
                model = model,
                connection = conn,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(allowGeneralKnowledge = true),
                nowIsoProvider = { "2026-11-25T00:01:00Z" },
                webSearchEnabled = true,
            ),
            workspacePort = workspacePort,
            onProgress = { p ->
                progressStages += p.stage
                if (p.toolTraces.any { it.status == AgentToolTraceStatus.RUNNING }) {
                    observedRunningTrace = true
                }
            },
        )
        assertTrue(AgentTurnStage.CONNECTING in progressStages)
        assertTrue(AgentTurnStage.THINKING in progressStages)
        assertTrue(AgentTurnStage.TOOL_PREPARING in progressStages)
        assertTrue(AgentTurnStage.TOOL_RUNNING in progressStages)
        assertTrue(AgentTurnStage.GENERATING in progressStages)
        assertTrue(observedRunningTrace, "工具执行期间必须实时发射 RUNNING 状态轨迹")
        assertEquals(1, out.assistantMessage.webSources.size)
        assertEquals("rclone.org", out.assistantMessage.webSources.single().domain)
        assertEquals(AgentToolTraceStatus.SUCCEEDED, out.assistantMessage.toolTraces.single().status)
        assertTrue((out.assistantMessage.toolTraces.single().durationMillis ?: 0L) >= 1L)
        assertTrue(capturedRequests.first().messages.first().content.contains("笔记优先 + 通用知识补充"))
        assertTrue(capturedRequests.first().messages.first().content.contains("严格隐私守卫"))

        // 2. 关闭联网 + 关闭通用知识（严格仅限笔记模式）：绝不暴露联网工具
        capturedRequests.clear()
        harness.runTurn(
            input = AgentHarnessTurnInput(
                thread = thread,
                userMessageId = "u2",
                assistantMessageId = "a2",
                userPrompt = "测试严格模式",
                contextRefs = emptyList(),
                model = model,
                connection = conn,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(allowGeneralKnowledge = false),
                nowIsoProvider = { "2026-11-25T00:02:00Z" },
                webSearchEnabled = false,
            ),
            workspacePort = workspacePort,
        )
        assertFalse(capturedRequests.single().tools.any { AgentWebToolCatalog.isWebTool(it.name) })
        assertTrue(capturedRequests.single().messages.first().content.contains("严格仅限笔记"))
    }

    /** 验证 `AgentThreadReplicaMerge` 可无损三方合并 `webSearchEnabled` 与含 `webSources` 的消息。 */
    @Test
    fun replicaMergePreservesWebSearchFlagAndWebSources() {
        val base = AgentThread(
            id = ObjectId("t-merge"),
            title = "联网会话",
            createdAt = "2026-11-25T00:00:00Z",
            lastMessageAt = "2026-11-25T00:00:00Z",
            webSearchEnabled = false,
        )
        val local = base.copy(webSearchEnabled = true)
        val webSrc = AgentWebSource("https://rclone.org/drive/", "Rclone Drive", "rclone.org", "guide")
        val remote = base.copy(
            lastMessageAt = "2026-11-25T00:05:00Z",
            messages = listOf(
                AgentThreadMessage(
                    id = "m-web",
                    role = AiChatRole.ASSISTANT,
                    content = "详见文档",
                    createdAt = "2026-11-25T00:05:00Z",
                    webSources = listOf(webSrc),
                ),
            ),
        )
        val mergedRes = AgentThreadReplicaMerge.merge(
            basePayload = CanonicalJson.format.encodeToJsonElement(AgentThread.serializer(), base),
            localPayload = CanonicalJson.format.encodeToJsonElement(AgentThread.serializer(), local),
            remotePayload = CanonicalJson.format.encodeToJsonElement(AgentThread.serializer(), remote),
            winner = MergeSide.LOCAL,
        )
        assertFalse(mergedRes.conflicted)
        val decoded = CanonicalJson.format.decodeFromJsonElement(AgentThread.serializer(), mergedRes.payload.jsonObject)
        assertTrue(decoded.webSearchEnabled)
        assertEquals(listOf(webSrc), decoded.messages.single().webSources)
    }
}

package com.oruke.tagloom.core.workspace

import com.oruke.tagloom.core.agent.AgentAuthorizationService
import com.oruke.tagloom.core.agent.AgentConfirmationLevel
import com.oruke.tagloom.core.agent.AgentDenialCode
import com.oruke.tagloom.core.agent.AgentPermissionScope
import com.oruke.tagloom.core.agent.AgentPrincipal
import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.agent.AgentToolRequest
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentHarness
import com.oruke.tagloom.core.ai.AgentHarnessTurnInput
import com.oruke.tagloom.core.ai.AgentHarnessWorkspacePort
import com.oruke.tagloom.core.ai.AgentRawSourceCandidate
import com.oruke.tagloom.core.ai.AgentReadToolExecutionOutcome
import com.oruke.tagloom.core.ai.AgentResolvedContextPayload
import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiConnectionTestResult
import com.oruke.tagloom.core.ai.AiEmbeddingConfig
import com.oruke.tagloom.core.ai.AiFinishReason
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.AiRemoteModelInfo
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiStreamEvent
import com.oruke.tagloom.core.ai.AiStreamPort
import com.oruke.tagloom.core.ai.AiStreamRequest
import com.oruke.tagloom.core.ai.AiTokenUsage
import com.oruke.tagloom.core.ai.AiToolCall
import com.oruke.tagloom.core.ai.AiToolProbeResult
import com.oruke.tagloom.core.ai.WorkspaceConfig
import com.oruke.tagloom.core.ai.WorkspaceConfigValidator
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking

/**
 * 验证内置「记忆」Schema、明文密钥拦截、受信任直写授权以及内置 `AgentHarness` 记忆注入与无痕只读边界。
 */
class MemoryNoteAndHarnessTest {
    /** 验证内置记忆 Schema 含 7 项属性且能沿类型祖先链识别记忆笔记。 */
    @Test
    fun memorySchemaAndDescendantDetection() {
        val props = MemoryNoteSchemas.properties()
        assertEquals(7, props.size)
        val memoryTag = MemoryNoteSchemas.tag()
        assertEquals(MemoryNoteSchemas.TYPE_ID, memoryTag.id)
        val childTag = TagDefinition(
            id = TagId("custom-project-memory"),
            name = "项目记忆",
            parentTagIds = listOf(MemoryNoteSchemas.TYPE_ID),
        )
        val note = Note(
            title = "架构约定",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID, childTag.id),
        )
        assertTrue(MemoryNoteSchemas.isMemoryNote(note, listOf(memoryTag, childTag)))
        assertTrue(SystemDatabaseDefinitions.isProtectedSystemPage(SystemDatabaseDefinitions.MEMORY_CENTER_PAGE_ID))
        assertTrue(SystemDatabaseDefinitions.isProtectedSystemDatabase(SystemDatabaseDefinitions.MEMORY_CENTER_DATABASE_ID))

        assertEquals("global" to "全局", MemoryNoteSchemas.normalizeScopeOption("全局"))
        assertEquals("tagloom-app" to "Tagloom App", MemoryNoteSchemas.normalizeScopeOption("Tagloom App"))
        assertEquals("pref:coding-style", MemoryNoteSchemas.normalizeMemoryKey(" pref:coding-style "))
    }

    /** 验证明文密钥检测能阻断常见高敏凭据且不误伤普通技术内容。 */
    @Test
    fun secretGuardRejectsRawCredentials() {
        assertTrue(MemorySecretGuard.containsSuspectedSecret("key = sk-proj-1234567890abcdefghijklmnop"))
        assertTrue(MemorySecretGuard.containsSuspectedSecret("ghp_1234567890abcdefghijklmnop"))
        assertTrue(MemorySecretGuard.containsSuspectedSecret("-----BEGIN RSA PRIVATE KEY-----\nabc"))
        assertTrue(MemorySecretGuard.containsSuspectedSecret("tagloom-rk1-1234567890abcdef123456"))
        assertFalse(MemorySecretGuard.containsSuspectedSecret("偏好使用 Kotlin 显式类型声明与不可变数据结构"))
    }

    /** 验证受信任直写对常规笔记与记忆工具返回 NONE，同时仍强制保留删除/导出二次确认。 */
    @Test
    fun trustedDirectWritePreservesDangerousConfirmation() {
        val trusted = AgentPrincipal(
            principalId = "agent-trusted",
            scopes = AgentPermissionScope.entries.toSet(),
            trustedDirectWrite = true,
        )
        val rememberDecision = AgentAuthorizationService.authorize(
            trusted,
            AgentToolRequest("req-1", AgentToolName.MEMORY_REMEMBER),
        )
        assertTrue(rememberDecision.allowed)
        assertEquals(AgentConfirmationLevel.NONE, rememberDecision.confirmationLevel)

        val createDecision = AgentAuthorizationService.authorize(
            trusted,
            AgentToolRequest("req-2", AgentToolName.CREATE_NOTE),
        )
        assertTrue(createDecision.allowed)
        assertEquals(AgentConfirmationLevel.NONE, createDecision.confirmationLevel)

        val deleteDecision = AgentAuthorizationService.authorize(
            trusted,
            AgentToolRequest("req-3", AgentToolName.DELETE_NOTE, targetNoteIds = setOf(ObjectId("note-1"))),
        )
        assertTrue(deleteDecision.allowed)
        assertEquals(AgentConfirmationLevel.SECOND, deleteDecision.confirmationLevel)

        val restricted = AgentPrincipal(
            principalId = "agent-restricted",
            scopes = setOf(AgentPermissionScope.WRITE_NOTES),
            allowedNoteIds = setOf(ObjectId("note-1")),
            trustedDirectWrite = true,
        )
        val createBlocked = AgentAuthorizationService.authorize(
            restricted,
            AgentToolRequest("req-4", AgentToolName.MEMORY_REMEMBER),
        )
        assertFalse(createBlocked.allowed)
        assertEquals(AgentDenialCode.TARGET_OUT_OF_SCOPE, createBlocked.denialCode)
    }

    /** 验证 `WorkspaceConfigValidator` 对可选 Embedding 配置的严格校验。 */
    @Test
    fun embeddingConfigValidation() {
        val connection = AiProviderConnection(
            connectionId = "conn-openai",
            name = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
        )
        val valid = WorkspaceConfig(
            connections = listOf(connection),
            preferences = AiAgentPreferences(
                embedding = AiEmbeddingConfig(
                    enabled = true,
                    connectionId = "conn-openai",
                    modelId = "text-embedding-3-small",
                    dimensions = 1536,
                ),
            ),
        )
        assertEquals(emptyList(), WorkspaceConfigValidator.validate(valid))

        val missingConn = valid.copy(
            preferences = AiAgentPreferences(
                embedding = AiEmbeddingConfig(enabled = true, connectionId = "missing", modelId = "embed"),
            ),
        )
        assertTrue("preferences-embedding-connection-missing" in WorkspaceConfigValidator.validate(missingConn))
    }

    /** 验证内置 `AgentHarness` 自动注入核心记忆、常规会话直写记忆，而无痕会话严禁暴露记忆写工具。 */
    @Test
    fun harnessInjectsCoreMemoriesAndRespectsIncognitoWriteIsolation() = runBlocking {
        val capturedRequests = mutableListOf<AiStreamRequest>()
        var memoryWritesExecuted = 0
        val fakeStream = object : AiStreamPort {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                capturedRequests += request
                if (capturedRequests.size == 1 && request.tools.any { it.name == "memory_remember" }) {
                    emit(
                        AiStreamEvent.ToolCallReady(
                            AiToolCall(
                                callId = "call-mem-1",
                                name = "memory_remember",
                                argumentsJson = """{"title":"开发偏好","content":"优先中文注释"}""",
                            ),
                        ),
                    )
                    emit(AiStreamEvent.Completed(AiTokenUsage(100, 0, 20), AiFinishReason.TOOL_CALLS))
                } else {
                    emit(AiStreamEvent.TextDelta("已处理完成"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(120, 0, 15), AiFinishReason.STOP))
                }
            }

            override suspend fun testConnection(
                connection: AiProviderConnection,
                resolvedApiKey: String?,
            ): AiConnectionTestResult = AiConnectionTestResult(reachable = true, latencyMillis = 1L)

            override suspend fun listModels(
                connection: AiProviderConnection,
                resolvedApiKey: String?,
            ): List<AiRemoteModelInfo> = emptyList()

            override suspend fun probeToolCalling(
                connection: AiProviderConnection,
                resolvedApiKey: String?,
                modelId: String,
            ): AiToolProbeResult = AiToolProbeResult(supported = true)
        }
        val fakePort = object : AgentHarnessWorkspacePort {
            override suspend fun resolveExplicitContext(
                refs: List<AgentContextRef>,
                budget: com.oruke.tagloom.core.ai.AiContextBudget,
            ) = AgentResolvedContextPayload("", emptyList(), emptySet(), false)

            override suspend fun loadCoreMemoriesPromptContext(maxCharacters: Int) = AgentResolvedContextPayload(
                formattedContextBlock = "- [preference/global] 语言习惯: 默认简体中文回答",
                sources = listOf(
                    AgentRawSourceCandidate(ObjectId("mem-core-1"), "语言习惯", null, "a:1", "默认简体中文回答"),
                ),
                blockedRefIds = emptySet(),
                truncatedByBudget = false,
            )

            override suspend fun executeReadTool(
                callId: String,
                tool: AgentToolName,
                argumentsJson: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
                maxResultCharacters: Int,
            ) = AgentReadToolExecutionOutcome("{}", emptyList(), AgentToolTrace(callId, tool.name.lowercase(), "ok"))

            override suspend fun executeDirectMemoryWrite(
                callId: String,
                tool: AgentToolName,
                argumentsJson: String,
                maxResultCharacters: Int,
            ): AgentReadToolExecutionOutcome {
                memoryWritesExecuted += 1
                return AgentReadToolExecutionOutcome(
                    resultJson = """{"noteId":"mem-2","action":"created"}""",
                    sources = emptyList(),
                    trace = AgentToolTrace(callId, tool.name.lowercase(), "已记入新记忆「开发偏好」"),
                )
            }
        }

        val harness = AgentHarness(fakeStream)
        val connection = AiProviderConnection("c1", "Mock", "https://example.invalid/v1", AiProtocolKind.OPENAI_CHAT_COMPLETIONS)
        val model = AiModelConfig("c1", "m1", "Mock", toolsState = AiModelToolsState.VERIFIED)

        // 1. 常规会话：应自动注入核心记忆并执行 memory_remember 直写。
        val normalThread = AgentThread(
            id = ObjectId("thread-normal"),
            title = "常规会话",
            createdAt = "2026-11-30T00:00:00Z",
            lastMessageAt = "2026-11-30T00:00:00Z",
            retrievalScope = AiRetrievalScope.CITED_ONLY,
        )
        harness.runTurn(
            AgentHarnessTurnInput(
                thread = normalThread,
                userMessageId = "u1",
                assistantMessageId = "a1",
                userPrompt = "记住我喜欢中文注释",
                contextRefs = emptyList(),
                model = model,
                connection = connection,
                resolvedApiKey = "test-key",
                preferences = AiAgentPreferences(autoInjectCoreMemories = true, allowDirectMemoryWrite = true),
                nowIsoProvider = { "2026-11-30T00:00:01Z" },
                isIncognito = false,
            ),
            fakePort,
        )
        assertTrue(capturedRequests.first().messages.first().content.contains("默认简体中文回答"))
        assertTrue(capturedRequests.first().tools.any { it.name == "memory_remember" })
        assertEquals(1, memoryWritesExecuted)

        // 2. 无痕会话：保留核心记忆只读注入，严禁暴露 memory_remember / memory_forget。
        capturedRequests.clear()
        val incognitoThread = normalThread.copy(id = ObjectId("thread-incognito"))
        harness.runTurn(
            AgentHarnessTurnInput(
                thread = incognitoThread,
                userMessageId = "u2",
                assistantMessageId = "a2",
                userPrompt = "测试无痕隔离",
                contextRefs = emptyList(),
                model = model,
                connection = connection,
                resolvedApiKey = "test-key",
                preferences = AiAgentPreferences(autoInjectCoreMemories = true, allowDirectMemoryWrite = true),
                nowIsoProvider = { "2026-11-30T00:00:02Z" },
                isIncognito = true,
            ),
            fakePort,
        )
        assertTrue(capturedRequests.first().messages.first().content.contains("默认简体中文回答"))
        assertFalse(capturedRequests.first().tools.any { it.name == "memory_remember" || it.name == "memory_forget" })
    }
}

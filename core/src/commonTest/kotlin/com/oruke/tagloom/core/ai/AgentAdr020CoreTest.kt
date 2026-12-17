package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证 ADR-020 核心跨平台能力：IDEA 风格行/词级 Diff 引擎、Schema 白名单 AI 笔记整理引擎、
 * 以及真实时序交错的 Agent 执行时间轴 [AgentExecutionStep] 采集与序列化保真。
 */
class AgentAdr020CoreTest {
    private val testConnection = AiProviderConnection(
        connectionId = "c-adr020",
        name = "TestProvider",
        baseUrl = "https://api.example.com/v1",
        protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
        authMode = AiAuthMode.NONE,
    )

    private val testModel = AiModelConfig(
        connectionId = "c-adr020",
        modelId = "gpt-5-mini-test",
        displayName = "GPT Mini Test",
        contextWindowTokens = 64_000,
        toolsState = AiModelToolsState.VERIFIED,
    )

    /** 验证行级增删与中英文混合行内词级 LCS 精确高亮改动词元。 */
    @Test
    fun textDiffEngineComputesLineAndInlineWordDiff() {
        val oldText = """
            # Rclone 配置
            使用 rclone copy 备份数据到网盘。
            旧提示：忽略此行
        """.trimIndent()
        val newText = """
            # Rclone 配置
            使用 rclone sync 增量同步数据到网盘。
            新提示：建议开启校验
            追加一行说明
        """.trimIndent()

        val lines = AgentTextDiffEngine.computeLineDiff(oldText, newText)
        assertEquals(DiffLineKind.CONTEXT, lines.first().kind)
        assertEquals(1, lines.first().oldLineNumber)
        assertEquals(1, lines.first().newLineNumber)

        val modOld = lines.firstOrNull { it.kind == DiffLineKind.MODIFIED_OLD }
        val modNew = lines.firstOrNull { it.kind == DiffLineKind.MODIFIED_NEW }
        assertNotNull(modOld)
        assertNotNull(modNew)
        assertTrue(modOld.spans.any { it.emphasized && it.text.contains("copy") })
        assertTrue(modNew.spans.any { it.emphasized && it.text.contains("sync") })
        assertTrue(modOld.spans.any { !it.emphasized && it.text.contains("rclone") })
        assertTrue(lines.any { it.kind == DiffLineKind.ADDED && it.spans.joinToString("") { s -> s.text } == "追加一行说明" })

        val pureAdd = AgentTextDiffEngine.computeLineDiff("", "第一行\n第二行")
        assertEquals(2, pureAdd.size)
        assertTrue(pureAdd.all { it.kind == DiffLineKind.ADDED && it.oldLineNumber == null })

        val pureRemove = AgentTextDiffEngine.computeLineDiff("旧行", "")
        assertEquals(1, pureRemove.size)
        assertEquals(DiffLineKind.REMOVED, pureRemove.single().kind)
    }

    /** 验证 AI 整理引擎严格过滤幻觉类型与未知属性、按属性类型清洗并支持纯元数据模式与网络容错。 */
    @Test
    fun noteOrganizerEnforcesSchemaAllowlistAndGracefulFallback() = runBlocking {
        val input = NoteOrganizeInput(
            currentTitle = "未命名笔记",
            markdownBody = "rclone config 可以配置 Google Drive 远端，适合服务器定时同步。",
            currentTagIds = emptyList(),
            existingPropertyValues = emptyMap(),
            availableTags = listOf(
                NoteOrganizeCandidateTag("tag-tech", "技术笔记", "工程与命令行实践"),
                NoteOrganizeCandidateTag("tag-book", "读书笔记", "阅读摘录"),
            ),
            availableProperties = listOf(
                NoteOrganizeCandidateProperty("prop-tags", "标签", "tags", options = listOf("CLI", "运维")),
                NoteOrganizeCandidateProperty("prop-score", "优先级", "number"),
                NoteOrganizeCandidateProperty("prop-done", "已验证", "boolean"),
            ),
            allowStyleOptimization = true,
            isNewNoteFromAssistant = true,
        )

        val rawResponse = """
            ```json
            {
              "suggestedTitle": "Rclone Google Drive 远端配置指南",
              "suggestedTagId": "tag-tech",
              "suggestedProperties": {
                "prop-tags": ["Rclone", "运维", "Rclone"],
                "prop-score": "3",
                "prop-done": "true",
                "prop-hallucinated": "evil"
              },
              "optimizedMarkdown": "## Rclone 配置步骤\n\n使用 `rclone config` 配置 Google Drive 远端。",
              "summary": "匹配「技术笔记」，补充标签与结构化标题"
            }
            ```
        """.trimIndent()

        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                emit(AiStreamEvent.TextDelta(rawResponse))
                emit(AiStreamEvent.Completed(AiTokenUsage(120, 80), AiFinishReason.STOP))
            }
        }

        val plan = AgentNoteOrganizer.organize(
            input = input,
            model = testModel,
            connection = testConnection,
            resolvedApiKey = null,
            streamPort = streamPort,
        )
        assertNotNull(plan)
        assertEquals("Rclone Google Drive 远端配置指南", plan.suggestedTitle)
        assertEquals("tag-tech", plan.suggestedTagId)
        assertEquals(setOf("prop-tags", "prop-score", "prop-done"), plan.suggestedProperties.keys)
        assertEquals(JsonArray(listOf(JsonPrimitive("Rclone"), JsonPrimitive("运维"))), plan.suggestedProperties["prop-tags"])
        assertEquals(JsonPrimitive(3.0), plan.suggestedProperties["prop-score"])
        assertEquals(JsonPrimitive(true), plan.suggestedProperties["prop-done"])
        assertNotNull(plan.optimizedMarkdown)

        // 校验幻觉 tagId 被直接剔除且 allowStyleOptimization=false 时不会采纳正文修改
        val metadataOnlyPlan = AgentNoteOrganizer.parseAndValidatePlan(
            rawOutput = """{"suggestedTagId":"tag-fake-999","suggestedProperties":{"prop-tags":"CLI,备份"},"optimizedMarkdown":"篡改正文"}""",
            input = input.copy(allowStyleOptimization = false),
        )
        assertNotNull(metadataOnlyPlan)
        assertNull(metadataOnlyPlan.suggestedTagId)
        assertNull(metadataOnlyPlan.optimizedMarkdown)
        assertEquals(JsonArray(listOf(JsonPrimitive("CLI"), JsonPrimitive("备份"))), metadataOnlyPlan.suggestedProperties["prop-tags"])

        // 校验底层网络异常时静默返回 null，绝不抛出阻断保存
        val failingPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                throw IllegalStateException("offline timeout")
            }
        }
        val failedPlan = AgentNoteOrganizer.organize(input, testModel, testConnection, null, failingPort)
        assertNull(failedPlan)
    }

    /** 验证 AgentHarness 按真实时序交错记录 THINKING 与并行 TOOL_GROUP 节点（含类别、参数摘要与可跳转笔记）。 */
    @Test
    fun harnessRecordsRealInterleavedExecutionStepsAndTargetNoteLinks() = runBlocking {
        var stepCount = 0
        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                stepCount += 1
                if (stepCount == 1) {
                    emit(AiStreamEvent.ThinkingDelta("先并发检索 Rclone 笔记大纲与关键词。"))
                    emit(AiStreamEvent.ToolCallStarted(0, "c-1", "search_notes"))
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("c-1", "search_notes", """{"query":"rclone config"}""")))
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("c-2", AgentReadToolCatalog.TOOL_GET_NOTE_OUTLINE, """{"noteId":"note-rclone"}""")))
                    emit(AiStreamEvent.Completed(AiTokenUsage(150, 40), AiFinishReason.TOOL_CALLS))
                } else {
                    emit(AiStreamEvent.ThinkingDelta("已获得两份只读结果，开始汇总最终答复。"))
                    emit(AiStreamEvent.TextDelta("已根据《Rclone 指南》[1] 整理说明。"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(260, 50), AiFinishReason.STOP))
                }
            }
        }
        val workspacePort = object : StubWorkspacePort() {
            override suspend fun executeReadTool(
                callId: String,
                tool: AgentToolName,
                argumentsJson: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
                maxResultCharacters: Int,
            ): AgentReadToolExecutionOutcome = AgentReadToolExecutionOutcome(
                resultJson = """{"items":[{"noteId":"note-rclone","title":"Rclone 指南"}]}""",
                sources = listOf(AgentRawSourceCandidate(ObjectId("note-rclone"), "Rclone 指南", BlockId("b-1"), "dev:1", "rclone config")),
                trace = AgentToolTrace(callId, "search_notes", "检索关键词「rclone config」命中 1 篇", readNoteCount = 1),
            )

            override suspend fun executeBuiltinReadTool(
                callId: String,
                toolName: String,
                argumentsJson: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
                maxResultCharacters: Int,
            ): AgentReadToolExecutionOutcome = AgentReadToolExecutionOutcome(
                resultJson = """{"noteId":"note-rclone","outline":[{"index":1,"text":"Rclone 设置"}]}""",
                sources = listOf(AgentRawSourceCandidate(ObjectId("note-rclone"), "Rclone 指南", BlockId("b-2"), "dev:1", "Rclone 设置")),
                trace = AgentToolTrace(callId, toolName, "读取《Rclone 指南》大纲", readNoteCount = 1),
            )
        }

        val observedStepsCounts = mutableListOf<Int>()
        val output = AgentHarness(streamPort).runTurn(
            input = AgentHarnessTurnInput(
                thread = AgentThread(
                    id = ObjectId("th-steps"),
                    title = "新对话",
                    createdAt = "2026-12-03T00:00:00Z",
                    lastMessageAt = "2026-12-03T00:00:00Z",
                ),
                userMessageId = "u-1",
                assistantMessageId = "a-1",
                userPrompt = "rclone config 怎么用？",
                contextRefs = emptyList(),
                model = testModel,
                connection = testConnection,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(),
                nowIsoProvider = { "2026-12-03T00:01:00Z" },
            ),
            workspacePort = workspacePort,
            onProgress = { progress -> observedStepsCounts += progress.executionSteps.size },
        )

        val steps = output.assistantMessage.executionSteps
        assertEquals(
            listOf(
                AgentExecutionStepKind.THINKING,
                AgentExecutionStepKind.TOOL_GROUP,
                AgentExecutionStepKind.THINKING,
            ),
            steps.map { it.kind },
        )
        assertTrue(steps[0].thinkingText.contains("并发检索"))
        assertEquals(2, steps[1].traces.size)
        assertEquals(AgentToolCategory.SEARCH, steps[1].traces[0].category)
        assertEquals("关键词：rclone config", steps[1].traces[0].argumentPreview)
        assertEquals(AgentToolCategory.OUTLINE, steps[1].traces[1].category)
        assertEquals("Rclone 指南", steps[1].traces[0].targetNotes.single().title)
        assertTrue(steps[2].thinkingText.contains("汇总最终答复"))
        assertTrue(observedStepsCounts.maxOrNull() == 3)

        // 验证向后兼容的 JSON 序列化与反序列化保真
        val encoded = CanonicalJson.encodeToString(AgentThreadMessage.serializer(), output.assistantMessage)
        val decoded = CanonicalJson.format.decodeFromString(AgentThreadMessage.serializer(), encoded)
        assertEquals(steps, decoded.executionSteps)
        assertFalse(decoded.executionSteps.isEmpty())
    }

    /** 最小流式端口桩基类。 */
    private abstract class StubStreamPort : AiStreamPort {
        override suspend fun testConnection(connection: AiProviderConnection, resolvedApiKey: String?) =
            AiConnectionTestResult(true, 10, 1)

        override suspend fun listModels(connection: AiProviderConnection, resolvedApiKey: String?) = emptyList<AiRemoteModelInfo>()

        override suspend fun probeToolCalling(connection: AiProviderConnection, resolvedApiKey: String?, modelId: String) =
            AiToolProbeResult(true, "ping")
    }

    /** 最小工作区端口桩基类。 */
    private open class StubWorkspacePort : AgentHarnessWorkspacePort {
        override suspend fun resolveExplicitContext(refs: List<AgentContextRef>, budget: AiContextBudget) =
            AgentResolvedContextPayload("", emptyList(), emptySet(), false)

        override suspend fun executeReadTool(
            callId: String,
            tool: AgentToolName,
            argumentsJson: String,
            retrievalScope: AiRetrievalScope,
            activeRefs: List<AgentContextRef>,
            maxResultCharacters: Int,
        ): AgentReadToolExecutionOutcome = error("unexpected read tool: $tool")
    }
}

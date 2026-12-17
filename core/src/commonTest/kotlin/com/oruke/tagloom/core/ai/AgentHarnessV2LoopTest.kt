package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.sync.AgentThreadReplicaMerge
import com.oruke.tagloom.core.sync.MergeSide
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证 ADR-019 Agent Harness v2 核心能力：无上限自主工具循环、并发只读调度、循环内微折叠、
 * 80% 中途压缩台账与 3-strike 熔断、防空转死循环熔断、`AUTO_APPLY` 直写、异步标题生成及历史划选摘录回放。
 */
class AgentHarnessV2LoopTest {
    private val testConnection = AiProviderConnection(
        connectionId = "c-v2",
        name = "TestProvider",
        baseUrl = "https://api.example.com/v1",
        protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
        authMode = AiAuthMode.NONE,
    )

    private val testModel = AiModelConfig(
        connectionId = "c-v2",
        modelId = "gpt-5-test",
        displayName = "GPT Test",
        contextWindowTokens = 64_000,
        toolsState = AiModelToolsState.VERIFIED,
    )

    /** 验证默认 `maxToolRounds = 0` 支持超过旧 6 步上限的连续自主多步探索，并自然收尾回答。 */
    @Test
    fun runsUnboundedAutonomousLoopBeyondLegacySixStepLimit() = runBlocking {
        var modelStep = 0
        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                modelStep += 1
                if (modelStep <= 9) {
                    val toolName = if (modelStep == 1) AgentReadToolCatalog.TOOL_GET_NOTE_OUTLINE else "get_note"
                    val args = if (modelStep == 1) {
                        """{"noteId":"note-long"}"""
                    } else {
                        """{"noteId":"note-long","offset":${(modelStep - 2) * 80},"limit":80}"""
                    }
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("c-$modelStep", toolName, args)))
                    emit(AiStreamEvent.Completed(AiTokenUsage(uncachedInputTokens = 200, outputTokens = 30), AiFinishReason.TOOL_CALLS))
                } else {
                    emit(AiStreamEvent.TextDelta("已完整通读 9 步分页内容并给出总结 [1]。"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(uncachedInputTokens = 300, outputTokens = 60), AiFinishReason.STOP))
                }
            }
        }
        val workspacePort = object : StubWorkspacePort() {
            override suspend fun executeBuiltinReadTool(
                callId: String,
                toolName: String,
                argumentsJson: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
                maxResultCharacters: Int,
            ): AgentReadToolExecutionOutcome = AgentReadToolExecutionOutcome(
                resultJson = """{"noteId":"note-long","totalBlocks":700,"outline":[{"index":1,"text":"第一章"}]}""",
                sources = listOf(AgentRawSourceCandidate(ObjectId("note-long"), "超长笔记", BlockId("b-1"), "dev:1", "第一章")),
                trace = AgentToolTrace(callId, toolName, "读取超长笔记大纲", readNoteCount = 1),
            )

            override suspend fun executeReadTool(
                callId: String,
                tool: AgentToolName,
                argumentsJson: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
                maxResultCharacters: Int,
            ): AgentReadToolExecutionOutcome = AgentReadToolExecutionOutcome(
                resultJson = """{"noteId":"note-long","content":"page $callId"}""",
                sources = listOf(AgentRawSourceCandidate(ObjectId("note-long"), "超长笔记", BlockId("b-$callId"), "dev:1", "段落 $callId")),
                trace = AgentToolTrace(callId, "get_note", "分页读取 $callId", readNoteCount = 1, readBlockCount = 80),
            )
        }

        val thread = AgentThread(
            id = ObjectId("th-unbounded"),
            title = "新对话",
            createdAt = "2026-12-02T00:00:00Z",
            lastMessageAt = "2026-12-02T00:00:00Z",
        )
        val output = AgentHarness(streamPort).runTurn(
            input = AgentHarnessTurnInput(
                thread = thread,
                userMessageId = "u-1",
                assistantMessageId = "a-1",
                userPrompt = "请通读整篇超长笔记并汇总重点",
                contextRefs = emptyList(),
                model = testModel,
                connection = testConnection,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(),
                nowIsoProvider = { "2026-12-02T00:01:00Z" },
            ),
            workspacePort = workspacePort,
        )

        assertEquals(10, modelStep)
        assertEquals(9, output.assistantMessage.toolTraces.size)
        assertNull(output.assistantMessage.guardrailNotice)
        assertTrue(output.assistantMessage.content.contains("9 步"))
        assertTrue(output.shouldGenerateTitle)
    }

    /** 验证单步多只读工具调用并发执行，同时严格保持结果写入对话与来源编号的原始调用顺序。 */
    @Test
    fun executesReadOnlyBatchConcurrentlyWhilePreservingDeterministicOrder() = runBlocking {
        val firstEntered = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()
        var capturedSecondTurnMessages: List<AiChatMessage> = emptyList()
        var step = 0

        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                step += 1
                if (step == 1) {
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("call-a", "get_note", """{"noteId":"note-a"}""")))
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("call-b", "get_note", """{"noteId":"note-b"}""")))
                    emit(AiStreamEvent.Completed(AiTokenUsage(100, 0, 20), AiFinishReason.TOOL_CALLS))
                } else {
                    capturedSecondTurnMessages = request.messages
                    emit(AiStreamEvent.TextDelta("对比完成 [1][2]"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(150, 0, 20), AiFinishReason.STOP))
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
            ): AgentReadToolExecutionOutcome {
                // 若非并发执行，两个调用互相等待将直接卡死，借此确定性证明真并发
                if (callId == "call-a") {
                    firstEntered.complete(Unit)
                    secondEntered.await()
                } else {
                    secondEntered.complete(Unit)
                    firstEntered.await()
                }
                val id = if (callId == "call-a") ObjectId("note-a") else ObjectId("note-b")
                val title = if (callId == "call-a") "笔记A" else "笔记B"
                return AgentReadToolExecutionOutcome(
                    resultJson = """{"noteId":"${id.value}","title":"$title"}""",
                    sources = listOf(AgentRawSourceCandidate(id, title, BlockId("b-$callId"), "dev:1", title)),
                    trace = AgentToolTrace(callId, "get_note", "读取《$title》", readNoteCount = 1),
                )
            }
        }

        val output = AgentHarness(streamPort).runTurn(
            input = AgentHarnessTurnInput(
                thread = AgentThread(
                    id = ObjectId("th-conc"),
                    title = "并发测试",
                    createdAt = "2026-12-02T00:00:00Z",
                    lastMessageAt = "2026-12-02T00:00:00Z",
                ),
                userMessageId = "u-1",
                assistantMessageId = "a-1",
                userPrompt = "同时对比 A 和 B",
                contextRefs = emptyList(),
                model = testModel,
                connection = testConnection,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(),
                nowIsoProvider = { "2026-12-02T00:01:00Z" },
            ),
            workspacePort = workspacePort,
        )

        val toolMsgs = capturedSecondTurnMessages.filter { it.role == AiChatRole.TOOL }
        assertEquals(listOf("call-a", "call-b"), toolMsgs.map { it.toolCallId })
        assertEquals(listOf(ObjectId("note-a"), ObjectId("note-b")), output.assistantMessage.sources.map { it.noteId })
    }

    /** 验证循环内零成本微折叠会折叠早期大体积工具输出，并完整保留最近 3 条工具消息。 */
    @Test
    fun microcompactsOlderBulkyToolMessagesWhileKeepingLatestThreeVerbatim() {
        val governor = AgentLoopContextGovernor()
        val smallModel = testModel.copy(contextWindowTokens = 16_000)
        val messages = mutableListOf(
            AiChatMessage(AiChatRole.SYSTEM, "system prompt"),
            AiChatMessage(AiChatRole.USER, "analyze all chapters"),
        )
        for (i in 1..6) {
            messages += AiChatMessage(
                role = AiChatRole.ASSISTANT,
                content = "",
                toolCalls = listOf(AiToolCall("c-$i", "get_note", """{"offset":${i * 80}}""")),
            )
            messages += AiChatMessage(
                role = AiChatRole.TOOL,
                content = "chapter $i header\n" + "正文内容很长需要折叠测试。".repeat(350) + "\n(可用来源角标: [$i])",
                toolCallId = "c-$i",
                toolName = "get_note",
            )
        }

        val folded = governor.microcompactInPlace(messages, smallModel, exposedToolsCount = 18)
        assertEquals(3, folded)

        val toolMessages = messages.filter { it.role == AiChatRole.TOOL }
        assertTrue(toolMessages[0].content.startsWith(AgentLoopContextGovernor.MICROCOMPACT_PREFIX))
        assertTrue(toolMessages[0].content.contains("可用来源角标: [1]"))
        assertTrue(toolMessages[1].content.startsWith(AgentLoopContextGovernor.MICROCOMPACT_PREFIX))
        assertTrue(toolMessages[2].content.startsWith(AgentLoopContextGovernor.MICROCOMPACT_PREFIX))
        assertFalse(toolMessages[3].content.startsWith(AgentLoopContextGovernor.MICROCOMPACT_PREFIX))
        assertFalse(toolMessages[4].content.startsWith(AgentLoopContextGovernor.MICROCOMPACT_PREFIX))
        assertFalse(toolMessages[5].content.startsWith(AgentLoopContextGovernor.MICROCOMPACT_PREFIX))
    }

    /** 验证循环内 80% 中途自动压缩会保留结构化操作台账（已读/已改笔记），且连续 3 次无法压缩时触发熔断。 */
    @Test
    fun midTurnAutoCompactPreservesOperationLedgerAndRespectsThreeStrikeBreaker() = runBlocking {
        val governor = AgentLoopContextGovernor()
        val smallModel = testModel.copy(contextWindowTokens = 16_000)
        val ledger = AgentLoopOperationLedger().apply {
            recordRead(ObjectId("n-rclone"), "Rclone 进阶使用教程")
            recordModified(ObjectId("n-summary"), "命令速查")
        }
        val messages = mutableListOf(
            AiChatMessage(AiChatRole.SYSTEM, "system"),
            AiChatMessage(AiChatRole.USER, "梳理全部命令"),
        )
        repeat(6) { idx ->
            messages += AiChatMessage(AiChatRole.ASSISTANT, "第 ${idx + 1} 步分析：" + "详尽记录内容".repeat(450))
            messages += AiChatMessage(AiChatRole.USER, "继续核对第 ${idx + 1} 节：" + "补充追问内容".repeat(300))
        }
        val compactStream = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                emit(AiStreamEvent.TextDelta("已完成前 6 节关键命令提取，待汇总最终表格。"))
                emit(AiStreamEvent.Completed(AiTokenUsage(120, 0, 25), AiFinishReason.STOP))
            }
        }

        val outcome = governor.midTurnAutoCompactIfNeeded(
            messages = messages,
            model = smallModel,
            preferences = AiAgentPreferences(autoCompactEnabled = true, autoCompactPercent = 80),
            exposedToolsCount = 10,
            ledger = ledger,
            connection = testConnection,
            resolvedApiKey = null,
            streamPort = compactStream,
        )

        assertTrue(outcome.compacted)
        val summaryMsg = messages[1]
        assertEquals(AiChatRole.SYSTEM, summaryMsg.role)
        assertTrue(summaryMsg.content.contains("Rclone 进阶使用教程"))
        assertTrue(summaryMsg.content.contains("noteId=n-rclone"))
        assertTrue(summaryMsg.content.contains("命令速查"))

        // 测试 3-strike 熔断：消息极少无法再切分但超阈值时，最多失败 3 次后直接短路不再请求模型
        var streamCalls = 0
        val countingStream = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                streamCalls += 1
                emit(AiStreamEvent.TextDelta("ignored"))
                emit(AiStreamEvent.Completed(null, AiFinishReason.STOP))
            }
        }
        val uncompactable = mutableListOf(
            AiChatMessage(AiChatRole.SYSTEM, "S".repeat(50_000)),
            AiChatMessage(AiChatRole.USER, "U".repeat(20_000)),
        )
        repeat(5) {
            val res = governor.midTurnAutoCompactIfNeeded(
                messages = uncompactable,
                model = smallModel,
                preferences = AiAgentPreferences(autoCompactEnabled = true, autoCompactPercent = 80),
                exposedToolsCount = 10,
                ledger = ledger,
                connection = testConnection,
                resolvedApiKey = null,
                streamPort = countingStream,
            )
            assertFalse(res.compacted)
        }
        assertEquals(0, streamCalls)
    }

    /** 验证防死循环检测器：连续 3 次相同调用先注入转向提示，第 4 次重复则温和熔断并输出最终总结。 */
    @Test
    fun breaksOutOfRepeatedStallLoopGracefully() = runBlocking {
        var callsSeen = 0
        var sawRedirectHint = false
        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                callsSeen += 1
                if (request.messages.any { it.content.contains("检测到连续重复调用相同工具") }) {
                    sawRedirectHint = true
                }
                if (request.tools.isEmpty()) {
                    emit(AiStreamEvent.TextDelta("已根据既有信息收尾回答。"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(100, 0, 20), AiFinishReason.STOP))
                } else {
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("dup-$callsSeen", "search_notes", """{"query":"重复词"}""")))
                    emit(AiStreamEvent.Completed(AiTokenUsage(100, 0, 20), AiFinishReason.TOOL_CALLS))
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
                resultJson = """{"items":[]}""",
                sources = emptyList(),
                trace = AgentToolTrace(callId, "search_notes", "检索无命中"),
            )
        }

        val output = AgentHarness(streamPort).runTurn(
            input = AgentHarnessTurnInput(
                thread = AgentThread(
                    id = ObjectId("th-stall"),
                    title = "死循环测试",
                    createdAt = "2026-12-02T00:00:00Z",
                    lastMessageAt = "2026-12-02T00:00:00Z",
                ),
                userMessageId = "u-1",
                assistantMessageId = "a-1",
                userPrompt = "查找不存在的词",
                contextRefs = emptyList(),
                model = testModel,
                connection = testConnection,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(),
                nowIsoProvider = { "2026-12-02T00:01:00Z" },
            ),
            workspacePort = workspacePort,
        )

        assertTrue(sawRedirectHint)
        assertEquals(5, callsSeen) // 3 次重复触发提示 + 第 4 次仍重复触发熔断 + 第 5 次无工具收尾
        assertTrue(output.assistantMessage.content.contains("收尾回答"))
        assertTrue(output.assistantMessage.guardrailNotice?.contains("重复空转") == true)
    }

    /** 验证 `AUTO_APPLY` 自动直写派发与无痕模式强制降级审阅，以及三方合并 `writeMode` 与 `autoAppliedChanges`。 */
    @Test
    fun dispatchesAutoApplyWriteAndMergesThreadReplicaCleanly() = runBlocking {
        var autoApplyCalled = false
        var step = 0
        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                step += 1
                if (step == 1) {
                    emit(AiStreamEvent.ToolCallReady(AiToolCall("w-1", "patch_note_blocks", """{"noteId":"n-1"}""")))
                    emit(AiStreamEvent.Completed(AiTokenUsage(100, 0, 20), AiFinishReason.TOOL_CALLS))
                } else {
                    emit(AiStreamEvent.TextDelta("已直接更新笔记 [1]。"))
                    emit(AiStreamEvent.Completed(AiTokenUsage(120, 0, 20), AiFinishReason.STOP))
                }
            }
        }
        val workspacePort = object : StubWorkspacePort() {
            override suspend fun executeAutoApplyWrite(
                callId: String,
                tool: AgentToolName,
                argumentsJson: String,
                assistantMessageId: String,
                retrievalScope: AiRetrievalScope,
                activeRefs: List<AgentContextRef>,
            ): AgentAutoWriteOutcome {
                autoApplyCalled = true
                val change = AgentAutoAppliedChange(
                    id = "chg-1",
                    messageId = assistantMessageId,
                    toolName = "patch_note_blocks",
                    noteId = ObjectId("n-1"),
                    noteTitle = "研发清单",
                    summary = "直接更新 1 个段落",
                    createdNewNote = false,
                    previousNoteSnapshotJson = """{"title":"研发清单"}""",
                    committedRevision = "win:2",
                    createdAt = "2026-12-02T00:01:00Z",
                )
                return AgentAutoWriteOutcome(
                    resultJson = """{"status":"applied","revision":"win:2"}""",
                    change = change,
                    sources = listOf(AgentRawSourceCandidate(ObjectId("n-1"), "研发清单", null, "win:2", "已更新正文")),
                    trace = AgentToolTrace(callId, "patch_note_blocks", "已直接更新《研发清单》", autoAppliedChangeId = change.id),
                )
            }
        }

        val baseThread = AgentThread(
            id = ObjectId("th-auto"),
            title = "直写测试",
            createdAt = "2026-12-02T00:00:00Z",
            lastMessageAt = "2026-12-02T00:00:00Z",
            writeMode = AgentWriteMode.AUTO_APPLY,
        )
        val output = AgentHarness(streamPort).runTurn(
            input = AgentHarnessTurnInput(
                thread = baseThread,
                userMessageId = "u-1",
                assistantMessageId = "a-1",
                userPrompt = "帮我直接修改第一段",
                contextRefs = emptyList(),
                model = testModel,
                connection = testConnection,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(),
                nowIsoProvider = { "2026-12-02T00:01:00Z" },
            ),
            workspacePort = workspacePort,
        )

        assertTrue(autoApplyCalled)
        assertEquals(1, output.autoAppliedChanges.size)
        assertEquals("chg-1", output.assistantMessage.toolTraces.single().autoAppliedChangeId)
        assertEquals(emptyList(), AgentThreadValidator.validate(output.updatedThread))

        // 验证三方合并：远端撤销 chg-1 后与本地合并，undone 单调收敛为 true
        val mergedBase = output.updatedThread
        val local = mergedBase.copy(writeMode = AgentWriteMode.REVIEW)
        val remote = mergedBase.copy(
            autoAppliedChanges = mergedBase.autoAppliedChanges.map { it.copy(undone = true) },
        )
        val mergeRes = AgentThreadReplicaMerge.merge(
            basePayload = CanonicalJson.format.encodeToJsonElement(AgentThread.serializer(), mergedBase),
            localPayload = CanonicalJson.format.encodeToJsonElement(AgentThread.serializer(), local),
            remotePayload = CanonicalJson.format.encodeToJsonElement(AgentThread.serializer(), remote),
            winner = MergeSide.LOCAL,
        )
        val mergedThread = CanonicalJson.format.decodeFromJsonElement(AgentThread.serializer(), mergeRes.payload)
        assertEquals(AgentWriteMode.REVIEW, mergedThread.writeMode)
        assertTrue(mergedThread.autoAppliedChanges.single().undone)
    }

    /** 验证异步标题生成器清洗模型输出，并在接口异常时静默回退首句裁剪标题。 */
    @Test
    fun generatesCleanModelTitleAndFallsBackGracefullyOnError() = runBlocking {
        val okStream = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                assertTrue(request.tools.isEmpty())
                assertEquals(AiThinkingEffort.OFF, request.thinkingEffort)
                assertEquals(48, request.maxOutputTokens)
                emit(AiStreamEvent.TextDelta("标题：《Rclone 常用命令解析》。\n补充说明"))
                emit(AiStreamEvent.Completed(AiTokenUsage(50, 0, 10), AiFinishReason.STOP))
            }
        }
        val ok = AgentTitleGenerator.generateTitle(
            userPrompt = "rclone move 和 sync 有什么区别？",
            assistantReply = "rclone move 会移动并可删源目录，sync 会保持目标同步。",
            model = testModel,
            connection = testConnection,
            resolvedApiKey = null,
            streamPort = okStream,
        )
        assertTrue(ok.fromModel)
        assertEquals("Rclone 常用命令解析", ok.title)

        val brokenStream = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                throw AiProviderException(AiErrorKind.NETWORK)
            }
        }
        val fallback = AgentTitleGenerator.generateTitle(
            userPrompt = "如何排查 Kotlin 协程死锁问题",
            assistantReply = "可以检查非重入 Mutex。",
            model = testModel,
            connection = testConnection,
            resolvedApiKey = null,
            streamPort = brokenStream,
        )
        assertFalse(fallback.fromModel)
        assertEquals("如何排查 Kotlin 协程死锁问题", fallback.title)
    }

    /** 验证发送后清空作曲框引用、历史用户消息保留划选原文，且下轮构造 Prompt 时准确回放划选内容。 */
    @Test
    fun clearsComposerRefsOnSendAndReplaysHistoricalQuotedTextOnFollowUp() = runBlocking {
        val selectionRef = AgentContextRef(
            id = "blocks:note-rclone:b-3",
            kind = AgentContextRefKind.BLOCKS,
            noteId = ObjectId("note-rclone"),
            blockIds = listOf(BlockId("b-3")),
            label = "Rclone 进阶使用教程 · 选区",
            quotedText = "rclone move - 移动，如果要在移动后删除空源目录，请加上 --delete-empty-src-dirs 参数",
        )
        val streamPort = object : StubStreamPort() {
            override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
                emit(AiStreamEvent.TextDelta("该参数会在文件移动完成后自动清理空的源目录。"))
                emit(AiStreamEvent.Completed(AiTokenUsage(120, 0, 30), AiFinishReason.STOP))
            }
        }
        val workspacePort = object : StubWorkspacePort() {
            override suspend fun resolveExplicitContext(refs: List<AgentContextRef>, budget: AiContextBudget) =
                AgentResolvedContextPayload(
                    formattedContextBlock = "引用摘录：${refs.first().quotedText}",
                    sources = listOf(AgentRawSourceCandidate(ObjectId("note-rclone"), "Rclone 进阶使用教程", BlockId("b-3"), "dev:1", "rclone move")),
                    blockedRefIds = emptySet(),
                    truncatedByBudget = false,
                )
        }

        val turn1 = AgentHarness(streamPort).runTurn(
            input = AgentHarnessTurnInput(
                thread = AgentThread(
                    id = ObjectId("th-quote"),
                    title = "新对话",
                    createdAt = "2026-12-02T00:00:00Z",
                    lastMessageAt = "2026-12-02T00:00:00Z",
                ),
                userMessageId = "u-1",
                assistantMessageId = "a-1",
                userPrompt = "什么用？",
                contextRefs = listOf(selectionRef),
                model = testModel,
                connection = testConnection,
                resolvedApiKey = null,
                preferences = AiAgentPreferences(),
                nowIsoProvider = { "2026-12-02T00:01:00Z" },
            ),
            workspacePort = workspacePort,
        )

        assertTrue(turn1.updatedThread.activeContextRefs.isEmpty())
        assertEquals(selectionRef.quotedText, turn1.userMessage.contextRefs.single().quotedText)

        // 第二轮追问时作曲框无新引用，但历史消息必须带回首轮精确划选原文
        val followUpMessages = AgentHarnessPromptService.buildInitialMessages(
            thread = turn1.updatedThread,
            systemPrompt = AgentHarnessPromptService.buildSystemPrompt(AiRetrievalScope.ALL_NOTES, true),
            userPrompt = "那和 sync 有什么区别？",
            explicitContextBlock = "",
            initialSources = emptyList(),
            activeNoteHint = "《Rclone 进阶使用教程》(noteId=note-rclone, 共 42 段)",
        )
        assertTrue(followUpMessages.any { it.role == AiChatRole.USER && it.content.contains("--delete-empty-src-dirs") })
        assertTrue(followUpMessages.last().content.contains("共 42 段"))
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

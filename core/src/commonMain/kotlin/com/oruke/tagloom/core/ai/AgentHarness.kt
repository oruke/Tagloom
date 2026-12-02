package com.oruke.tagloom.core.ai

import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/**
 * 描述流式生成与工具循环进行期间向纯内存 UI 视图发出的实时增量状态（不触发任何磁盘写入）。
 */
@Serializable
data class AgentHarnessProgress(
    /** 当前会话对象 ID。 */
    val threadId: com.oruke.tagloom.core.model.ObjectId,
    /** 正在生成的助手消息稳定 ID。 */
    val assistantMessageId: String,
    /** 已流式接收的正文文本。 */
    val streamingContent: String,
    /** 已流式接收的思考推理摘要。 */
    val streamingThinking: String,
    /** 已执行完毕或进行中的工具轨迹列表。 */
    val toolTraces: List<AgentToolTrace>,
    /** 当前轮次已在 `SourceLedger` 登记的真实本地笔记来源列表。 */
    val sources: List<AgentSourceEntry>,
    /** 当前轮次已预演生成的待确认细粒度修改提案列表。 */
    val proposals: List<AgentMutationProposal> = emptyList(),
    /** 因策略变为 `LOCKED` 而被自动拦截未发送的 `@` 引用 ID 集合。 */
    val blockedRefIds: Set<String> = emptySet(),
    /** 当前流式回合所处的实时执行阶段（连接中 / 思考中 / 准备工具 / 执行工具 / 生成正文中）。 */
    val stage: AgentTurnStage = AgentTurnStage.CONNECTING,
    /** 当前正在准备或执行的工具函数名；空闲时为空。 */
    val activeToolName: String? = null,
    /** 当前阶段面向界面的简短中文动态状态标签。 */
    val activeToolLabel: String? = null,
    /** 当前轮次联网工具真实读取到的公开网页来源列表。 */
    val webSources: List<AgentWebSource> = emptyList(),
)

/**
 * 描述调用内置 [AgentHarness] 执行单轮问答、只读工具、统一联网工具与受控修改提案循环的输入上下文。
 */
data class AgentHarnessTurnInput(
    /** 当前会话快照载荷。 */
    val thread: AgentThread,
    /** 本轮新增的用户消息 ID。 */
    val userMessageId: String,
    /** 本轮待生成的助手消息 ID。 */
    val assistantMessageId: String,
    /** 用户输入的问题文本。 */
    val userPrompt: String,
    /** 用户在作曲框挂载的 `@` 引用列表。 */
    val contextRefs: List<AgentContextRef>,
    /** 选中的模型配置。 */
    val model: AiModelConfig,
    /** 模型所属的 Provider 连接配置。 */
    val connection: AiProviderConnection,
    /** 仅在已解锁会话内存中按需解析的 API Key；免密模式为空。 */
    val resolvedApiKey: String?,
    /** 工作区共享运行偏好与单轮护栏。 */
    val preferences: AiAgentPreferences,
    /** 用户提问与回答落盘使用的 UTC ISO-8601 时间戳提供器。 */
    val nowIsoProvider: () -> String,
    /** 判断当前取消是否来自用户主动点击「停止」按钮（而非工作区锁定销毁）。 */
    val isStoppedByUser: () -> Boolean = { false },
    /** 触发窗口 `80%` 自动压缩时生成不透明压缩节点 ID 的工厂。 */
    val compactionIdFactory: () -> String = { "compact-${assistantMessageId}" },
    /** 本轮会话是否由用户显式开启了联网搜索（默认跟随会话设置）。 */
    val webSearchEnabled: Boolean = thread.webSearchEnabled,
    /** 仅在已解锁会话内存中按需解析的搜索引擎 API Key（Tavily / Brave / SearXNG）；免 Key 模式为空。 */
    val resolvedWebSearchApiKey: String? = null,
    /** 当前会话是否为不落盘的无痕会话（无痕会话严格禁止直接写入记忆）。 */
    val isIncognito: Boolean = false,
)

/**
 * 描述内置 [AgentHarness] 单轮运行完成（或被用户手动停止）后的确定性内存结果，供调用方执行单次低频持久化。
 */
@Serializable
data class AgentHarnessTurnOutput(
    /** 追加了本轮用户消息、助手回复、待审阅提案、累计 Token 账单与最新上下文分段基准的完整会话。 */
    val updatedThread: AgentThread,
    /** 本轮新生成的用户消息。 */
    val userMessage: AgentThreadMessage,
    /** 本轮新生成的助手消息。 */
    val assistantMessage: AgentThreadMessage,
    /** 本轮新预演生成的待审阅修改提案列表。 */
    val generatedProposals: List<AgentMutationProposal> = emptyList(),
    /** 因策略变为 `LOCKED` 而被拦截失效的 `@` 引用 ID 集合。 */
    val blockedRefIds: Set<String>,
    /** 本轮完成后若达到模型窗口自动压缩阈值而新生成的压缩节点；未触发时为空。 */
    val triggeredCompaction: AgentCompactionItem? = null,
)

/**
 * Tagloom 唯一内置 Agent Harness 执行状态机。
 *
 * 负责在进程内组装 `@` 上下文、按模型能力挂载 14 个只读知识工具与 3 个待确认修改提案工具、
 * 驱动多步流式推理循环、维护防幻觉 [SourceLedger] 来源编号、合并同篇笔记细粒度 Diff 提案并计算混合上下文水位基准。
 *
 * @param streamPort 底层可取消流式模型通信端口。
 * @param webSearchPort 可选统一联网搜索与防 SSRF 公开网页读取端口（仅在用户开启联网开关时调用）。
 */
class AgentHarness(
    private val streamPort: AiStreamPort,
    private val webSearchPort: AiWebSearchPort? = null,
) {
    /**
     * 执行一轮完整的用户提问、受控只读检索与写提案预演循环。
     *
     * @param input 单轮执行输入参数与连接上下文。
     * @param workspacePort 当前已解锁工作区只读检索与提案预演端口。
     * @param onProgress 增量流式回调（仅更新内存 UI 状态，禁止写盘）。
     * @return 可用于单次快照事务确认的会话更新结果。
     */
    suspend fun runTurn(
        input: AgentHarnessTurnInput,
        workspacePort: AgentHarnessWorkspacePort,
        onProgress: (AgentHarnessProgress) -> Unit = {},
    ): AgentHarnessTurnOutput {
        val startedAt = input.nowIsoProvider()
        val budget = input.preferences.toContextBudget()
        val resolvedContext = workspacePort.resolveExplicitContext(input.contextRefs, budget)
        val validContextRefs = input.contextRefs.filterNot { ref -> ref.id in resolvedContext.blockedRefIds }
        val ledger = SourceLedger()
        val coreMemoriesPayload = if (input.preferences.autoInjectCoreMemories) {
            workspacePort.loadCoreMemoriesPromptContext(maxCharacters = (budget.maxCharacters / 3).coerceIn(1_500, 6_000))
        } else {
            AgentResolvedContextPayload("", emptyList(), emptySet(), false)
        }
        coreMemoriesPayload.sources.forEach { candidate ->
            ledger.register(
                noteId = candidate.noteId,
                noteTitle = candidate.noteTitle,
                blockId = candidate.blockId,
                revision = candidate.revision,
                rawExcerpt = candidate.excerpt,
            )
        }
        resolvedContext.sources.forEach { candidate ->
            ledger.register(
                noteId = candidate.noteId,
                noteTitle = candidate.noteTitle,
                blockId = candidate.blockId,
                revision = candidate.revision,
                rawExcerpt = candidate.excerpt,
            )
        }

        val effectiveScope = if (input.model.toolsState == AiModelToolsState.CHAT_ONLY) {
            AiRetrievalScope.CITED_ONLY
        } else {
            input.thread.retrievalScope
        }
        val canUseTools = input.model.toolsState != AiModelToolsState.CHAT_ONLY
        val canDirectWriteMemory = canUseTools && input.preferences.allowDirectMemoryWrite && !input.isIncognito
        val effectiveWebSearch = canUseTools && input.webSearchEnabled && webSearchPort != null
        val exposedTools = if (canUseTools) {
            AgentReadToolCatalog.allDefinitions +
                (if (canDirectWriteMemory) AgentReadToolCatalog.directMemoryWriteDefinitions else emptyList()) +
                (if (effectiveWebSearch) AgentWebToolCatalog.definitions else emptyList())
        } else {
            emptyList()
        }
        val systemPrompt = AgentHarnessPromptService.buildSystemPrompt(
            scope = effectiveScope,
            canUseTools = canUseTools,
            allowGeneralKnowledge = input.preferences.allowGeneralKnowledge,
            webSearchEnabled = effectiveWebSearch,
            canDirectWriteMemory = canDirectWriteMemory,
            coreMemoriesBlock = coreMemoriesPayload.formattedContextBlock,
        )
        val userMessage = AgentThreadMessage(
            id = input.userMessageId,
            role = AiChatRole.USER,
            content = input.userPrompt.trim(),
            createdAt = startedAt,
            contextRefs = validContextRefs,
        )

        val conversationMessages = AgentHarnessPromptService.buildInitialMessages(
            thread = input.thread,
            systemPrompt = systemPrompt,
            userPrompt = userMessage.content,
            explicitContextBlock = resolvedContext.formattedContextBlock,
            initialSources = ledger.entries(),
        ).toMutableList()

        val toolTraces = mutableListOf<AgentToolTrace>()
        val turnProposals = mutableListOf<AgentMutationProposal>()
        val webSourcesByUrl = linkedMapOf<String, AgentWebSource>()
        val contentBuffer = StringBuilder()
        val thinkingBuffer = StringBuilder()
        var turnUsage = AiTokenUsage()
        var latestStepInputTokens = 0
        var currentStage = AgentTurnStage.CONNECTING
        var currentToolName: String? = null
        var currentToolLabel: String? = null
        val guardrails = mutableListOf<String>()
        if (resolvedContext.truncatedByBudget) {
            guardrails += "已按单轮上下文预算（最多 ${budget.maxNotes} 篇笔记 / ${budget.maxBlocks} 个段落）自动裁剪显式引用内容"
        }

        fun emitProgress() {
            onProgress(
                AgentHarnessProgress(
                    threadId = input.thread.id,
                    assistantMessageId = input.assistantMessageId,
                    streamingContent = contentBuffer.toString(),
                    streamingThinking = thinkingBuffer.toString(),
                    toolTraces = toolTraces.toList(),
                    sources = ledger.entries(),
                    proposals = turnProposals.toList(),
                    blockedRefIds = resolvedContext.blockedRefIds,
                    stage = currentStage,
                    activeToolName = currentToolName,
                    activeToolLabel = currentToolLabel,
                    webSources = webSourcesByUrl.values.toList(),
                ),
            )
        }

        emitProgress()
        val effectiveThinking = if (input.thread.thinkingEffort in input.model.supportedThinkingEfforts) {
            input.thread.thinkingEffort
        } else {
            AiThinkingEffort.OFF
        }

        var stoppedByUser = false
        val maxRounds = input.preferences.maxToolRounds.coerceIn(1, 20)
        try {
            var round = 0
            while (round < maxRounds) {
                round += 1
                currentStage = AgentTurnStage.CONNECTING
                currentToolName = null
                currentToolLabel = null
                emitProgress()

                val stepContent = StringBuilder()
                val readyCalls = mutableListOf<AiToolCall>()
                var stepUsage: AiTokenUsage? = null
                streamPort.stream(
                    AiStreamRequest(
                        connection = input.connection,
                        resolvedApiKey = input.resolvedApiKey,
                        modelId = input.model.modelId,
                        messages = conversationMessages.toList(),
                        tools = exposedTools,
                        thinkingEffort = effectiveThinking,
                    ),
                ).collect { event ->
                    when (event) {
                        is AiStreamEvent.TextDelta -> {
                            currentStage = AgentTurnStage.GENERATING
                            currentToolName = null
                            currentToolLabel = null
                            stepContent.append(event.text)
                            contentBuffer.append(event.text)
                            emitProgress()
                        }
                        is AiStreamEvent.ThinkingDelta -> {
                            currentStage = AgentTurnStage.THINKING
                            thinkingBuffer.append(event.text)
                            emitProgress()
                        }
                        is AiStreamEvent.ToolCallStarted -> {
                            currentStage = AgentTurnStage.TOOL_PREPARING
                            currentToolName = event.name
                            currentToolLabel = AgentReadToolCatalog.describeRunningAction(event.name)
                            emitProgress()
                        }
                        is AiStreamEvent.ToolCallReady -> {
                            readyCalls += event.toolCall
                        }
                        is AiStreamEvent.Completed -> {
                            stepUsage = event.usage
                        }
                        is AiStreamEvent.ToolCallArgumentsDelta -> Unit
                    }
                }

                stepUsage?.let { usage ->
                    turnUsage += usage
                    if (usage.totalInputTokens > 0) {
                        latestStepInputTokens = usage.totalInputTokens
                    }
                }

                if (readyCalls.isEmpty() || !canUseTools) {
                    break
                }

                conversationMessages += AiChatMessage(
                    role = AiChatRole.ASSISTANT,
                    content = stepContent.toString(),
                    toolCalls = readyCalls.toList(),
                )

                for (call in readyCalls) {
                    // 1. 先写入 RUNNING 态步骤并实时推送，让界面在工具耗时期间立即展示正在执行什么
                    val runningSummary = AgentReadToolCatalog.describeRunningAction(call.name, call.argumentsJson)
                    val traceIndex = toolTraces.size
                    toolTraces += AgentToolTrace(
                        callId = call.callId,
                        toolName = call.name,
                        summary = runningSummary,
                        succeeded = true,
                        status = AgentToolTraceStatus.RUNNING,
                    )
                    currentStage = AgentTurnStage.TOOL_RUNNING
                    currentToolName = call.name
                    currentToolLabel = runningSummary
                    emitProgress()

                    // 2. 分发执行工作区只读工具、写提案工具或统一联网工具，并记录精确耗时
                    val stepMark = TimeSource.Monotonic.markNow()
                    val isWebTool = AgentWebToolCatalog.isWebTool(call.name)
                    val readTool = if (!isWebTool) AgentReadToolCatalog.resolveReadTool(call.name) else null
                    val directMemoryTool = if (!isWebTool && readTool == null && canDirectWriteMemory) {
                        AgentReadToolCatalog.resolveDirectMemoryWriteTool(call.name)
                    } else {
                        null
                    }
                    val proposalTool = if (!isWebTool && readTool == null && directMemoryTool == null) {
                        AgentReadToolCatalog.resolveProposalTool(call.name)
                    } else {
                        null
                    }
                    val completedTrace: AgentToolTrace = when {
                        isWebTool && effectiveWebSearch -> {
                            val outcome = AgentWebToolExecutor.execute(
                                callId = call.callId,
                                toolName = call.name,
                                argumentsJson = call.argumentsJson,
                                preferences = input.preferences,
                                resolvedWebSearchApiKey = input.resolvedWebSearchApiKey,
                                maxResultCharacters = budget.maxCharacters,
                                webSearchPort = requireNotNull(webSearchPort),
                            )
                            outcome.webSources.forEach { src ->
                                webSourcesByUrl.putIfAbsentCompat(src.url, src)
                            }
                            conversationMessages += AiChatMessage(
                                role = AiChatRole.TOOL,
                                content = outcome.resultJson,
                                toolCallId = call.callId,
                                toolName = call.name,
                            )
                            outcome.trace
                        }
                        readTool != null -> {
                            val outcome = workspacePort.executeReadTool(
                                callId = call.callId,
                                tool = readTool,
                                argumentsJson = call.argumentsJson,
                                retrievalScope = effectiveScope,
                                activeRefs = validContextRefs,
                                maxResultCharacters = budget.maxCharacters,
                            )
                            val assignedIndices = outcome.sources.map { raw ->
                                ledger.register(
                                    noteId = raw.noteId,
                                    noteTitle = raw.noteTitle,
                                    blockId = raw.blockId,
                                    revision = raw.revision,
                                    rawExcerpt = raw.excerpt,
                                ).sourceIndex
                            }.distinct()
                            val enrichedToolContent = if (assignedIndices.isEmpty()) {
                                outcome.resultJson
                            } else {
                                val indexHint = assignedIndices.joinToString(", ") { "[$it]" }
                                "${outcome.resultJson}\n(可用来源角标: $indexHint)"
                            }
                            conversationMessages += AiChatMessage(
                                role = AiChatRole.TOOL,
                                content = enrichedToolContent,
                                toolCallId = call.callId,
                                toolName = call.name,
                            )
                            outcome.trace
                        }
                        directMemoryTool != null -> {
                            val outcome = workspacePort.executeDirectMemoryWrite(
                                callId = call.callId,
                                tool = directMemoryTool,
                                argumentsJson = call.argumentsJson,
                                maxResultCharacters = budget.maxCharacters,
                            )
                            outcome.sources.forEach { raw ->
                                ledger.register(
                                    noteId = raw.noteId,
                                    noteTitle = raw.noteTitle,
                                    blockId = raw.blockId,
                                    revision = raw.revision,
                                    rawExcerpt = raw.excerpt,
                                )
                            }
                            conversationMessages += AiChatMessage(
                                role = AiChatRole.TOOL,
                                content = outcome.resultJson,
                                toolCallId = call.callId,
                                toolName = call.name,
                            )
                            outcome.trace
                        }
                        proposalTool != null -> {
                            val outcome = workspacePort.prepareWriteProposal(
                                callId = call.callId,
                                tool = proposalTool,
                                argumentsJson = call.argumentsJson,
                                assistantMessageId = input.assistantMessageId,
                                retrievalScope = effectiveScope,
                                activeRefs = validContextRefs,
                            )
                            outcome.proposal?.let { generated ->
                                coalesceOrAppendProposal(turnProposals, generated)
                            }
                            conversationMessages += AiChatMessage(
                                role = AiChatRole.TOOL,
                                content = outcome.resultJson,
                                toolCallId = call.callId,
                                toolName = call.name,
                            )
                            outcome.trace
                        }
                        else -> {
                            val unsupportedJson = """{"error":"tool_not_allowed"}"""
                            conversationMessages += AiChatMessage(
                                role = AiChatRole.TOOL,
                                content = unsupportedJson,
                                toolCallId = call.callId,
                                toolName = call.name,
                            )
                            AgentToolTrace(
                                callId = call.callId,
                                toolName = call.name,
                                summary = "拒绝未开放工具 ${call.name}",
                                succeeded = false,
                                status = AgentToolTraceStatus.FAILED,
                            )
                        }
                    }
                    val elapsedMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
                    toolTraces[traceIndex] = completedTrace.copy(
                        status = if (completedTrace.succeeded) AgentToolTraceStatus.SUCCEEDED else AgentToolTraceStatus.FAILED,
                        durationMillis = elapsedMillis,
                    )
                    emitProgress()
                }

                if (round == maxRounds) {
                    guardrails += "已达到单轮最大工具循环步数（$maxRounds 步），以下基于已获取证据总结回答"
                    currentStage = AgentTurnStage.CONNECTING
                    currentToolName = null
                    currentToolLabel = null
                    emitProgress()
                    streamPort.stream(
                        AiStreamRequest(
                            connection = input.connection,
                            resolvedApiKey = input.resolvedApiKey,
                            modelId = input.model.modelId,
                            messages = conversationMessages + AiChatMessage(
                                role = AiChatRole.USER,
                                content = "已达到单轮最大工具读取步数，请直接基于上面已经获取到的笔记证据、联网资料与待确认提案给出准确回答，并标注已登记的 [序号] 来源角标。",
                            ),
                            tools = emptyList(),
                            thinkingEffort = effectiveThinking,
                        ),
                    ).collect { event ->
                        when (event) {
                            is AiStreamEvent.TextDelta -> {
                                currentStage = AgentTurnStage.GENERATING
                                contentBuffer.append(event.text)
                                emitProgress()
                            }
                            is AiStreamEvent.ThinkingDelta -> {
                                currentStage = AgentTurnStage.THINKING
                                thinkingBuffer.append(event.text)
                                emitProgress()
                            }
                            is AiStreamEvent.Completed -> {
                                event.usage?.let { usage ->
                                    turnUsage += usage
                                    if (usage.totalInputTokens > 0) {
                                        latestStepInputTokens = usage.totalInputTokens
                                    }
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (!input.isStoppedByUser()) {
                throw cancelled
            }
            stoppedByUser = true
            // 落盘前收敛所有停留在 RUNNING 的工具步骤，绝不把进行中态写入加密快照
            for (idx in toolTraces.indices) {
                if (toolTraces[idx].status == AgentToolTraceStatus.RUNNING) {
                    toolTraces[idx] = toolTraces[idx].copy(
                        summary = "${toolTraces[idx].summary.removeSuffix("…")}（已停止）",
                        succeeded = false,
                        status = AgentToolTraceStatus.FAILED,
                    )
                }
            }
        }

        val completedAt = input.nowIsoProvider()
        val finalUsage = if (turnUsage.totalTokens > 0) {
            turnUsage
        } else {
            AgentHarnessPromptService.estimateFallbackUsage(
                conversationMessages,
                contentBuffer.toString(),
                thinkingBuffer.toString(),
            )
        }
        val assistantMessage = AgentThreadMessage(
            id = input.assistantMessageId,
            role = AiChatRole.ASSISTANT,
            content = contentBuffer.toString().trim(),
            thinkingSummary = thinkingBuffer.toString().trim(),
            createdAt = completedAt,
            toolTraces = toolTraces.toList(),
            sources = ledger.entries(),
            webSources = webSourcesByUrl.values.toList(),
            usage = finalUsage,
            stoppedByUser = stoppedByUser,
            guardrailNotice = guardrails.takeIf { it.isNotEmpty() }?.joinToString("；"),
        )
        val updatedMessages = input.thread.messages + userMessage + assistantMessage
        val resolvedTitle = if (
            input.thread.messages.isEmpty() &&
            AgentHarnessPromptService.isDefaultPlaceholderTitle(input.thread.title)
        ) {
            AgentHarnessPromptService.deriveInitialTitle(input.userPrompt)
        } else {
            input.thread.title
        }
        val breakdown = AgentHarnessPromptService.estimateContextBreakdown(
            systemPrompt = systemPrompt,
            exposedToolsCount = exposedTools.size,
            explicitContextText = resolvedContext.formattedContextBlock,
            messages = updatedMessages,
            activeCompaction = input.thread.activeCompactionId?.let { activeId ->
                input.thread.compactions.firstOrNull { it.id == activeId }
            },
            providerReportedInputTokens = latestStepInputTokens,
        )
        val draftUpdated = input.thread.copy(
            title = resolvedTitle,
            lastMessageAt = completedAt,
            selectedModelId = input.model.id,
            retrievalScope = effectiveScope,
            webSearchEnabled = input.webSearchEnabled,
            activeContextRefs = validContextRefs,
            messages = updatedMessages,
            proposals = input.thread.proposals + turnProposals,
            latestContextBreakdown = breakdown,
        )
        val withTurnUsage = draftUpdated.copy(cumulativeUsage = draftUpdated.recomputeCumulativeUsage())
        val finalThread = if (!stoppedByUser && AgentCompactionEngine.shouldAutoCompact(withTurnUsage, input.model, input.preferences)) {
            AgentCompactionEngine.compactWithModelOrFallback(
                thread = withTurnUsage,
                compactionId = input.compactionIdFactory(),
                triggerPercent = input.preferences.autoCompactPercent.coerceIn(50, 95),
                model = input.model,
                preferences = input.preferences,
                createdAt = input.nowIsoProvider(),
                connection = input.connection,
                resolvedApiKey = input.resolvedApiKey,
                streamPort = streamPort,
            )
        } else {
            withTurnUsage
        }
        val triggered = finalThread.compactions.lastOrNull()?.takeIf { finalThread.compactions.size > input.thread.compactions.size }
        return AgentHarnessTurnOutput(
            updatedThread = finalThread,
            userMessage = userMessage,
            assistantMessage = assistantMessage,
            generatedProposals = turnProposals.toList(),
            blockedRefIds = resolvedContext.blockedRefIds,
            triggeredCompaction = triggered,
        )
    }

    /**
     * 将同一助手回合内针对同一篇已有笔记与相同 `expectedRevision` 的元数据更新与块级补丁合并为单张复合提案卡片。
     *
     * @param accumulator 当前回合已收集的提案列表。
     * @param incoming 新生成的待确认提案。
     */
    private fun coalesceOrAppendProposal(
        accumulator: MutableList<AgentMutationProposal>,
        incoming: AgentMutationProposal,
    ) {
        if (incoming.kind == AgentProposalKind.CREATE_NOTE) {
            accumulator += incoming
            return
        }
        val existingIdx = accumulator.indexOfFirst { candidate ->
            candidate.kind != AgentProposalKind.CREATE_NOTE &&
                candidate.noteId == incoming.noteId &&
                candidate.expectedRevision == incoming.expectedRevision
        }
        if (existingIdx < 0) {
            accumulator += incoming
            return
        }
        val existing = accumulator[existingIdx]
        val incomingMetaKeys = incoming.items.mapNotNull(::metadataDedupeKey).toSet()
        val retainedExistingItems = existing.items.filter { item ->
            val key = metadataDedupeKey(item)
            key == null || key !in incomingMetaKeys
        }
        val combinedItems = retainedExistingItems + incoming.items
        val updatedTitle = combinedItems.lastOrNull { it.kind == AgentProposalItemKind.TITLE }?.newTitle ?: existing.noteTitle
        accumulator[existingIdx] = existing.copy(
            kind = AgentProposalKind.PATCH_NOTE,
            noteTitle = updatedTitle,
            schemaRevisions = existing.schemaRevisions + incoming.schemaRevisions,
            items = combinedItems,
            updatedAt = incoming.updatedAt,
        )
    }

    /**
     * 计算单条元数据变更项的覆盖去重键；正文块操作返回空以保持顺序追加。
     *
     * @param item 待检查的提案变更项。
     * @return 元数据去重键或 `null`。
     */
    private fun metadataDedupeKey(item: AgentProposalItem): String? = when (item.kind) {
        AgentProposalItemKind.TITLE -> "meta:title"
        AgentProposalItemKind.CUSTOM_TAG -> "meta:customTag"
        AgentProposalItemKind.PROPERTY -> "meta:prop:${item.propertyId?.value.orEmpty()}"
        else -> null
    }

    /**
     * 跨平台兼容的按缺省插入扩展，避免在 `commonMain` 依赖 JVM 专属 `Map.putIfAbsent`。
     *
     * @param key 目标去重键。
     * @param value 待写入值。
     */
    private fun MutableMap<String, AgentWebSource>.putIfAbsentCompat(key: String, value: AgentWebSource) {
        if (!containsKey(key)) {
            this[key] = value
        }
    }
}

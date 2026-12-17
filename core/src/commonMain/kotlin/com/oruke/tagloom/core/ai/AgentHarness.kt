package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.ai.skills.AgentSkillRegistry
import com.oruke.tagloom.core.model.ObjectId
import kotlin.time.TimeSource
import kotlin.time.TimeMark
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/**
 * 描述流式生成与工具循环进行期间向纯内存 UI 视图发出的实时增量状态（不触发任何磁盘写入）。
 */
@Serializable
data class AgentHarnessProgress(
    /** 当前会话对象 ID。 */
    val threadId: ObjectId,
    /** 正在生成的助手消息稳定 ID。 */
    val assistantMessageId: String,
    /** 已流式接收的正文文本。 */
    val streamingContent: String,
    /** 已流式接收的思考推理摘要。 */
    val streamingThinking: String,
    /** 已执行完毕或进行中的工具轨迹列表。 */
    val toolTraces: List<AgentToolTrace>,
    /** 按真实时序交错记录的思考片段与单步/并行工具调用组列表。 */
    val executionSteps: List<AgentExecutionStep> = emptyList(),
    /** 当前轮次已在 `SourceLedger` 登记的真实本地笔记来源列表。 */
    val sources: List<AgentSourceEntry>,
    /** 当前轮次已预演生成的待确认细粒度修改提案列表。 */
    val proposals: List<AgentMutationProposal> = emptyList(),
    /** 当前轮次在 `AUTO_APPLY` 模式下已原子直写并可一键撤销的变更列表。 */
    val autoAppliedChanges: List<AgentAutoAppliedChange> = emptyList(),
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
    /** 首字前自动重试的当前尝试序号（从 `1` 开始；未处于重试态时为 `0`）。 */
    val retryAttempt: Int = 0,
    /** 首字前自动重试的最大尝试次数（未处于重试态时为 `0`）。 */
    val retryMaxAttempts: Int = 0,
    /** 本次自动重试退避等待毫秒数（未处于重试态时为 `0`）。 */
    val retryDelayMillis: Long = 0L,
    /** 触发本次自动重试的脱敏原因编码（如 `http_503_UNAVAILABLE`、`connect_timeout`）。 */
    val retryReasonCode: String? = null,
)

/**
 * 描述调用内置 [AgentHarness] 执行单轮自主问答、并发只读工具、统一联网工具与双模式写入循环的输入上下文。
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
    /** 用户在作曲框挂载的 `@` 引用列表（发送后由 Harness 消费并从作曲框清空）。 */
    val contextRefs: List<AgentContextRef>,
    /** 选中的模型配置。 */
    val model: AiModelConfig,
    /** 模型所属的 Provider 连接配置。 */
    val connection: AiProviderConnection,
    /** 仅在已解锁会话内存中按需解析的 API Key；免密模式为空。 */
    val resolvedApiKey: String?,
    /** 工作区共享运行偏好与自动压缩参数。 */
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
    /** 当前会话是否为不落盘的无痕会话（无痕会话严格禁止直接写入记忆与普通笔记自动直写）。 */
    val isIncognito: Boolean = false,
    /** 当前编辑器打开的笔记稳定 ID（仅用于注入轻量标题与大纲提示，绝不整篇塞入正文）。 */
    val activeNoteId: ObjectId? = null,
    /** 本轮会话普通笔记写工具执行模式（默认跟随会话配置，无痕会话强制降级为 `REVIEW`）。 */
    val writeMode: AgentWriteMode = thread.writeMode,
)

/**
 * 描述内置 [AgentHarness] 单轮运行完成（或被用户手动停止）后的确定性内存结果，供调用方执行单次低频持久化。
 */
@Serializable
data class AgentHarnessTurnOutput(
    /** 追加了本轮用户消息、助手回复、待审阅提案、自动直写记录、累计 Token 账单与最新上下文分段基准的完整会话。 */
    val updatedThread: AgentThread,
    /** 本轮新生成的用户消息（携带本轮实际发送的引用与划选摘录快照）。 */
    val userMessage: AgentThreadMessage,
    /** 本轮新生成的助手消息。 */
    val assistantMessage: AgentThreadMessage,
    /** 本轮新预演生成的待审阅修改提案列表。 */
    val generatedProposals: List<AgentMutationProposal> = emptyList(),
    /** 本轮在 `AUTO_APPLY` 模式下直接落盘的普通笔记可撤销记录列表。 */
    val autoAppliedChanges: List<AgentAutoAppliedChange> = emptyList(),
    /** 因策略变为 `LOCKED` 而被拦截失效的 `@` 引用 ID 集合。 */
    val blockedRefIds: Set<String>,
    /** 本轮完成后若达到模型窗口自动压缩阈值而新生成的压缩节点；未触发时为空。 */
    val triggeredCompaction: AgentCompactionItem? = null,
    /** 本轮是否为默认占位标题会话的首次完整对话，提示宿主异步触发轻量模型标题生成。 */
    val shouldGenerateTitle: Boolean = false,
    /** 若本轮在自动重试耗尽后仍因上游或网络异常中断，记录脱敏错误编码（与 `assistantMessage.errorCode` 一致）；正常完成时为空。 */
    val errorCode: String? = null,
)

/**
 * Tagloom 唯一内置自主 Agent Harness 执行状态机（ADR-019 v2）。
 *
 * 负责在进程内组装轻量上下文提示、挂载高密度分页只读工具与双模式受控写工具、
 * 驱动无硬步数上限的自主推理循环（配循环内微折叠、80% 中途压缩台账与防死循环熔断器）、
 * 并发执行同批次只读调用、维护防幻觉 [SourceLedger] 来源编号并计算混合上下文水位基准。
 *
 * @param streamPort 底层可取消流式模型通信端口。
 * @param webSearchPort 可选统一联网搜索与防 SSRF 公开网页读取端口（仅在用户开启联网开关时调用）。
 * @param skillRegistry 通用 Agent Skills 注册表（默认加载官方内置标准 Skills，预留工作区自定义 Skill 扩展）。
 */
class AgentHarness(
    private val streamPort: AiStreamPort,
    private val webSearchPort: AiWebSearchPort? = null,
    private val skillRegistry: AgentSkillRegistry = AgentSkillRegistry.DEFAULT,
) {
    /**
     * 执行一轮完整的自主推理、并发工具读取、受控写入与多级上下文治理循环。
     *
     * @param input 单轮执行输入参数与连接上下文。
     * @param workspacePort 当前已解锁工作区只读检索、提案预演与自动直写端口。
     * @param onProgress 增量流式回调（仅更新内存 UI 状态，禁止写盘）。
     * @return 可用于单次快照事务确认的会话更新结果。
     */
    suspend fun runTurn(
        input: AgentHarnessTurnInput,
        workspacePort: AgentHarnessWorkspacePort,
        onProgress: (AgentHarnessProgress) -> Unit = {},
    ): AgentHarnessTurnOutput {
        val startedAt = input.nowIsoProvider()
        val contextGovernor = AgentLoopContextGovernor()
        val stallDetector = AgentLoopStallDetector()
        val operationLedger = AgentLoopOperationLedger()
        val adaptiveMaxChars = contextGovernor.adaptiveToolResultCharBudget(input.model, input.preferences)
        val budget = input.preferences.toContextBudget().copy(maxCharacters = adaptiveMaxChars)

        // 1. 解析显式 @ / 选区引用与当前打开笔记的轻量定位提示（绝不整篇硬塞正文）
        val resolvedContext = workspacePort.resolveExplicitContext(input.contextRefs, budget)
        val validContextRefs = input.contextRefs.filterNot { ref -> ref.id in resolvedContext.blockedRefIds }
        val activeNoteAlreadyReferenced = input.activeNoteId != null &&
            validContextRefs.any { it.noteId == input.activeNoteId }
        val activeNoteHint = if (input.activeNoteId != null && !activeNoteAlreadyReferenced) {
            workspacePort.resolveCurrentOpenNoteHint(input.activeNoteId).orEmpty()
        } else {
            ""
        }

        val ledger = SourceLedger()
        val coreMemoriesPayload = if (input.preferences.autoInjectCoreMemories) {
            workspacePort.loadCoreMemoriesPromptContext(maxCharacters = (adaptiveMaxChars / 4).coerceIn(2_000, 6_000))
        } else {
            AgentResolvedContextPayload("", emptyList(), emptySet(), false)
        }
        registerInitialSources(coreMemoriesPayload.sources, ledger, operationLedger)
        registerInitialSources(resolvedContext.sources, ledger, operationLedger)

        // 2. 根据模型能力、无痕状态与会话配置装配系统指令与暴露工具集
        val canUseTools = input.model.toolsState != AiModelToolsState.CHAT_ONLY
        val effectiveScope = if (canUseTools) input.thread.retrievalScope else AiRetrievalScope.CITED_ONLY
        val effectiveWriteMode = if (input.isIncognito) AgentWriteMode.REVIEW else input.writeMode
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
            writeMode = effectiveWriteMode,
            skillsCatalogBlock = if (canUseTools) skillRegistry.formatCatalogForSystemPrompt() else "",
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
            activeNoteHint = activeNoteHint,
        ).toMutableList()

        val toolTraces = mutableListOf<AgentToolTrace>()
        val executionSteps = mutableListOf<AgentExecutionStep>()
        val turnProposals = mutableListOf<AgentMutationProposal>()
        val turnAutoAppliedChanges = mutableListOf<AgentAutoAppliedChange>()
        val webSourcesByUrl = linkedMapOf<String, AgentWebSource>()
        val contentBuffer = StringBuilder()
        val thinkingBuffer = StringBuilder()
        var activeThinkingStepIndex: Int? = null
        var activeThinkingMark: TimeMark? = null
        var turnUsage = AiTokenUsage()
        var latestStepInputTokens = 0
        var currentStage = AgentTurnStage.CONNECTING
        var currentToolName: String? = null
        var currentToolLabel: String? = null
        var retryAttempt = 0
        var retryMaxAttempts = 0
        var retryDelayMillis = 0L
        var retryReasonCode: String? = null
        val guardrails = mutableListOf<String>()

        fun clearRetryState() {
            retryAttempt = 0
            retryMaxAttempts = 0
            retryDelayMillis = 0L
            retryReasonCode = null
        }

        fun appendThinkingDelta(delta: String) {
            if (delta.isEmpty()) return
            thinkingBuffer.append(delta)
            val idx = activeThinkingStepIndex
            if (idx == null) {
                activeThinkingMark = TimeSource.Monotonic.markNow()
                activeThinkingStepIndex = executionSteps.size
                executionSteps += AgentExecutionStep(
                    id = "step-think-${executionSteps.size + 1}",
                    kind = AgentExecutionStepKind.THINKING,
                    thinkingText = delta,
                )
            } else {
                val current = executionSteps[idx]
                executionSteps[idx] = current.copy(
                    thinkingText = current.thinkingText + delta,
                    durationMillis = activeThinkingMark?.elapsedNow()?.inWholeMilliseconds?.coerceAtLeast(1L),
                )
            }
        }

        fun finalizeActiveThinkingStep() {
            val idx = activeThinkingStepIndex ?: return
            val elapsed = activeThinkingMark?.elapsedNow()?.inWholeMilliseconds?.coerceAtLeast(1L)
            executionSteps[idx] = executionSteps[idx].copy(
                thinkingText = executionSteps[idx].thinkingText.trim(),
                durationMillis = elapsed ?: executionSteps[idx].durationMillis,
            )
            activeThinkingStepIndex = null
            activeThinkingMark = null
        }

        fun emitProgress() {
            onProgress(
                AgentHarnessProgress(
                    threadId = input.thread.id,
                    assistantMessageId = input.assistantMessageId,
                    streamingContent = contentBuffer.toString(),
                    streamingThinking = thinkingBuffer.toString(),
                    toolTraces = toolTraces.toList(),
                    executionSteps = executionSteps.toList(),
                    sources = ledger.entries(),
                    proposals = turnProposals.toList(),
                    autoAppliedChanges = turnAutoAppliedChanges.toList(),
                    blockedRefIds = resolvedContext.blockedRefIds,
                    stage = currentStage,
                    activeToolName = currentToolName,
                    activeToolLabel = currentToolLabel,
                    webSources = webSourcesByUrl.values.toList(),
                    retryAttempt = retryAttempt,
                    retryMaxAttempts = retryMaxAttempts,
                    retryDelayMillis = retryDelayMillis,
                    retryReasonCode = retryReasonCode,
                ),
            )
        }

        emitProgress()
        val effectiveThinking = if (input.thread.thinkingEffort in input.model.supportedThinkingEfforts) {
            input.thread.thinkingEffort
        } else {
            AiThinkingEffort.OFF
        }
        val effectiveToolContextRefs = AgentHarnessPromptService.resolveEffectiveToolContextRefs(
            currentTurnRefs = validContextRefs,
            thread = input.thread,
            activeNoteId = input.activeNoteId,
        )
        val batchContext = AgentToolBatchContext(
            assistantMessageId = input.assistantMessageId,
            retrievalScope = effectiveScope,
            activeRefs = effectiveToolContextRefs,
            writeMode = effectiveWriteMode,
            canDirectWriteMemory = canDirectWriteMemory,
            effectiveWebSearch = effectiveWebSearch,
            maxResultCharacters = adaptiveMaxChars,
            preferences = input.preferences,
            resolvedWebSearchApiKey = input.resolvedWebSearchApiKey,
            skillRegistry = skillRegistry,
        )

        // 3. 无硬步数上限的自主工具推理循环（仅在显式配置正数 maxToolRounds 时才启用旧软上限）
        var stoppedByUser = false
        var turnErrorCode: String? = null
        val optionalHardStepCap = input.preferences.maxToolRounds.takeIf { it > 0 }
        try {
            var step = 0
            while (true) {
                step += 1
                if (step > 1) {
                    // 每次进入新一轮推理前先做零成本微折叠，若仍触及 80% 阈值再执行带操作台账的中途压缩
                    contextGovernor.microcompactInPlace(
                        messages = conversationMessages,
                        model = input.model,
                        exposedToolsCount = exposedTools.size,
                    )
                    val midCompact = contextGovernor.midTurnAutoCompactIfNeeded(
                        messages = conversationMessages,
                        model = input.model,
                        preferences = input.preferences,
                        exposedToolsCount = exposedTools.size,
                        ledger = operationLedger,
                        connection = input.connection,
                        resolvedApiKey = input.resolvedApiKey,
                        streamPort = streamPort,
                    )
                    midCompact.usage?.let { usage -> turnUsage += usage }
                }

                clearRetryState()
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
                        is AiStreamEvent.Retrying -> {
                            currentStage = AgentTurnStage.RETRYING
                            currentToolName = null
                            currentToolLabel = null
                            retryAttempt = event.attempt
                            retryMaxAttempts = event.maxAttempts
                            retryDelayMillis = event.delayMillis
                            retryReasonCode = event.reasonCode
                            emitProgress()
                        }
                        is AiStreamEvent.TextDelta -> {
                            clearRetryState()
                            finalizeActiveThinkingStep()
                            currentStage = AgentTurnStage.GENERATING
                            currentToolName = null
                            currentToolLabel = null
                            stepContent.append(event.text)
                            contentBuffer.append(event.text)
                            emitProgress()
                        }
                        is AiStreamEvent.ThinkingDelta -> {
                            clearRetryState()
                            currentStage = AgentTurnStage.THINKING
                            appendThinkingDelta(event.text)
                            emitProgress()
                        }
                        is AiStreamEvent.ToolCallStarted -> {
                            clearRetryState()
                            finalizeActiveThinkingStep()
                            currentStage = AgentTurnStage.TOOL_PREPARING
                            currentToolName = event.name
                            currentToolLabel = AgentReadToolCatalog.describeRunningAction(
                                toolName = event.name,
                                writeMode = effectiveWriteMode,
                            )
                            emitProgress()
                        }
                        is AiStreamEvent.ToolCallReady -> {
                            clearRetryState()
                            finalizeActiveThinkingStep()
                            readyCalls += event.toolCall
                        }
                        is AiStreamEvent.Completed -> {
                            clearRetryState()
                            finalizeActiveThinkingStep()
                            stepUsage = event.usage
                        }
                        is AiStreamEvent.ToolCallArgumentsDelta -> Unit
                    }
                }
                finalizeActiveThinkingStep()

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

                val batchTraces = AgentToolBatchExecutor.executeBatch(
                    readyCalls = readyCalls,
                    context = batchContext,
                    workspacePort = workspacePort,
                    webSearchPort = webSearchPort,
                    ledger = ledger,
                    operationLedger = operationLedger,
                    conversationMessages = conversationMessages,
                    toolTraces = toolTraces,
                    executionSteps = executionSteps,
                    turnProposals = turnProposals,
                    turnAutoAppliedChanges = turnAutoAppliedChanges,
                    webSourcesByUrl = webSourcesByUrl,
                    onStageUpdate = { stage, toolName, toolLabel ->
                        currentStage = stage
                        currentToolName = toolName
                        currentToolLabel = toolLabel
                        emitProgress()
                    },
                )

                val stallAction = stallDetector.recordBatch(readyCalls, batchTraces)
                if (stallAction == AgentLoopStallAction.INJECT_REDIRECT_HINT) {
                    conversationMessages += AiChatMessage(
                        role = AiChatRole.USER,
                        content = "检测到连续重复调用相同工具或连续报错，请更换检索策略（如调整关键词、改用 get_note_outline / search_in_note 或更换分页 offset），若信息已足够请直接给出最终回答。",
                    )
                    continue
                }
                val hitOptionalCap = optionalHardStepCap != null && step >= optionalHardStepCap
                if (stallAction == AgentLoopStallAction.BREAK_FOR_FINAL_ANSWER || hitOptionalCap) {
                    val reason = if (stallAction == AgentLoopStallAction.BREAK_FOR_FINAL_ANSWER) {
                        "检测到工具持续重复空转，已温和收敛并基于现有证据总结回答"
                    } else {
                        "已达到用户设置的单轮最大工具步数（$optionalHardStepCap 步），以下基于已获取证据总结回答"
                    }
                    guardrails += reason
                    val finalSummaryUsage = streamFinalSummaryWithoutTools(
                        input = input,
                        conversationMessages = conversationMessages,
                        effectiveThinking = effectiveThinking,
                        closingPrompt = "$reason。请直接基于已获取的笔记证据、联网资料与写入结果给出清晰完整的回答，并标注已登记的 [序号] 来源角标。",
                        contentBuffer = contentBuffer,
                        onThinkingDelta = { delta -> appendThinkingDelta(delta) },
                        onThinkingEnded = { finalizeActiveThinkingStep() },
                        onRetrying = { event ->
                            currentStage = AgentTurnStage.RETRYING
                            currentToolName = null
                            currentToolLabel = null
                            retryAttempt = event.attempt
                            retryMaxAttempts = event.maxAttempts
                            retryDelayMillis = event.delayMillis
                            retryReasonCode = event.reasonCode
                            emitProgress()
                        },
                        onStage = { stage ->
                            clearRetryState()
                            currentStage = stage
                            currentToolName = null
                            currentToolLabel = null
                            emitProgress()
                        },
                    )
                    finalizeActiveThinkingStep()
                    finalSummaryUsage?.let { usage ->
                        turnUsage += usage
                        if (usage.totalInputTokens > 0) {
                            latestStepInputTokens = usage.totalInputTokens
                        }
                    }
                    break
                }
            }
        } catch (cancelled: CancellationException) {
            if (!input.isStoppedByUser()) {
                throw cancelled
            }
            stoppedByUser = true
            finalizeActiveThinkingStep()
            convergeRunningTools(toolTraces, executionSteps, suffix = "（已停止）")
        } catch (error: Throwable) {
            // Codex 式断点保留：自动重试耗尽或不可重试故障时不丢弃本轮已执行轨迹与部分正文，记录脱敏错误码落盘供续接、重试或撤回
            turnErrorCode = AiErrorClassifier.classify(error)
            finalizeActiveThinkingStep()
            convergeRunningTools(toolTraces, executionSteps, suffix = "（请求中断）")
        }

        // 4. 构造本轮落盘消息，自动清空作曲框活跃引用并判定是否触发异步模型标题生成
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
            executionSteps = executionSteps.filterNot {
                it.kind == AgentExecutionStepKind.THINKING && it.thinkingText.isBlank()
            },
            sources = ledger.entries(),
            webSources = webSourcesByUrl.values.toList(),
            usage = finalUsage,
            stoppedByUser = stoppedByUser,
            guardrailNotice = guardrails.takeIf { it.isNotEmpty() }?.joinToString("；"),
            errorCode = turnErrorCode,
        )
        val updatedMessages = input.thread.messages + userMessage + assistantMessage
        val isFirstTurnWithPlaceholder = input.thread.messages.isEmpty() &&
            AgentHarnessPromptService.isDefaultPlaceholderTitle(input.thread.title)
        val resolvedTitle = if (isFirstTurnWithPlaceholder) {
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
            writeMode = effectiveWriteMode,
            webSearchEnabled = input.webSearchEnabled,
            // 单轮发送附件语义：本次引用已随 userMessage.contextRefs 持久化，清空作曲框避免下轮残留
            activeContextRefs = emptyList(),
            messages = updatedMessages,
            proposals = input.thread.proposals + turnProposals,
            autoAppliedChanges = input.thread.autoAppliedChanges + turnAutoAppliedChanges,
            latestContextBreakdown = breakdown,
        )
        val withTurnUsage = draftUpdated.copy(cumulativeUsage = draftUpdated.recomputeCumulativeUsage())
        val finalThread = if (!stoppedByUser && turnErrorCode == null && AgentCompactionEngine.shouldAutoCompact(withTurnUsage, input.model, input.preferences)) {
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
            autoAppliedChanges = turnAutoAppliedChanges.toList(),
            blockedRefIds = resolvedContext.blockedRefIds,
            triggeredCompaction = triggered,
            shouldGenerateTitle = isFirstTurnWithPlaceholder && !stoppedByUser && turnErrorCode == null,
            errorCode = turnErrorCode,
        )
    }

    /**
     * 将初始注入的核心记忆或显式引用来源同步登记进 `SourceLedger` 与中途压缩操作台账。
     *
     * @param candidates 初始来源候选列表。
     * @param ledger 来源角标台账。
     * @param operationLedger 中途压缩操作台账。
     */
    private fun registerInitialSources(
        candidates: List<AgentRawSourceCandidate>,
        ledger: SourceLedger,
        operationLedger: AgentLoopOperationLedger,
    ) {
        candidates.forEach { candidate ->
            operationLedger.recordRead(candidate.noteId, candidate.noteTitle)
            ledger.register(
                noteId = candidate.noteId,
                noteTitle = candidate.noteTitle,
                blockId = candidate.blockId,
                revision = candidate.revision,
                rawExcerpt = candidate.excerpt,
            )
        }
    }

    /**
     * 在提前停止或请求失败落盘前收敛所有停留在 `RUNNING` 的工具步骤，杜绝把进行中态写入加密快照。
     *
     * @param toolTraces 本轮扁平工具轨迹列表。
     * @param executionSteps 本轮交错执行步骤列表。
     * @param suffix 追加在未完成摘要末尾的中文状态后缀。
     */
    private fun convergeRunningTools(
        toolTraces: MutableList<AgentToolTrace>,
        executionSteps: MutableList<AgentExecutionStep>,
        suffix: String,
    ) {
        for (idx in toolTraces.indices) {
            if (toolTraces[idx].status == AgentToolTraceStatus.RUNNING) {
                toolTraces[idx] = toolTraces[idx].copy(
                    summary = "${toolTraces[idx].summary.removeSuffix("…")}$suffix",
                    succeeded = false,
                    status = AgentToolTraceStatus.FAILED,
                )
            }
        }
        for (stepIdx in executionSteps.indices) {
            val stepItem = executionSteps[stepIdx]
            if (stepItem.kind == AgentExecutionStepKind.TOOL_GROUP &&
                stepItem.traces.any { it.status == AgentToolTraceStatus.RUNNING }
            ) {
                executionSteps[stepIdx] = stepItem.copy(
                    traces = stepItem.traces.map { trace ->
                        if (trace.status == AgentToolTraceStatus.RUNNING) {
                            trace.copy(
                                summary = "${trace.summary.removeSuffix("…")}$suffix",
                                succeeded = false,
                                status = AgentToolTraceStatus.FAILED,
                            )
                        } else {
                            trace
                        }
                    },
                )
            }
        }
    }

    /**
     * 在熔断器或显式步数软上限触发时，发起一次不带工具定义的收尾流式总结调用。
     *
     * @param input 本轮输入上下文。
     * @param conversationMessages 已累积的完整对话消息。
     * @param effectiveThinking 当前生效思考强度。
     * @param closingPrompt 引导收尾的用户提示。
     * @param contentBuffer 正文累积缓冲。
     * @param onThinkingDelta 收尾阶段思考增量回调。
     * @param onThinkingEnded 收尾阶段思考结束回调。
     * @param onRetrying 收尾阶段首字前自动重试回调。
     * @param onStage 实时阶段更新回调。
     * @return 本次收尾调用返回的真实 Token 用量（若有）。
     */
    private suspend fun streamFinalSummaryWithoutTools(
        input: AgentHarnessTurnInput,
        conversationMessages: List<AiChatMessage>,
        effectiveThinking: AiThinkingEffort,
        closingPrompt: String,
        contentBuffer: StringBuilder,
        onThinkingDelta: (String) -> Unit,
        onThinkingEnded: () -> Unit,
        onRetrying: (AiStreamEvent.Retrying) -> Unit,
        onStage: (AgentTurnStage) -> Unit,
    ): AiTokenUsage? {
        onStage(AgentTurnStage.CONNECTING)
        var usage: AiTokenUsage? = null
        streamPort.stream(
            AiStreamRequest(
                connection = input.connection,
                resolvedApiKey = input.resolvedApiKey,
                modelId = input.model.modelId,
                messages = conversationMessages + AiChatMessage(
                    role = AiChatRole.USER,
                    content = closingPrompt,
                ),
                tools = emptyList(),
                thinkingEffort = effectiveThinking,
            ),
        ).collect { event ->
            when (event) {
                is AiStreamEvent.Retrying -> onRetrying(event)
                is AiStreamEvent.TextDelta -> {
                    onThinkingEnded()
                    contentBuffer.append(event.text)
                    onStage(AgentTurnStage.GENERATING)
                }
                is AiStreamEvent.ThinkingDelta -> {
                    onThinkingDelta(event.text)
                    onStage(AgentTurnStage.THINKING)
                }
                is AiStreamEvent.Completed -> {
                    onThinkingEnded()
                    usage = event.usage
                }
                else -> Unit
            }
        }
        return usage
    }
}

package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.ai.skills.AgentSkillReadResult
import com.oruke.tagloom.core.ai.skills.AgentSkillRegistry
import com.oruke.tagloom.core.ai.skills.AgentSkillSummary
import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 封装单轮工具批次执行期间共享的不可变运行上下文。
 */
internal data class AgentToolBatchContext(
    /** 当前正在生成的助手消息 ID。 */
    val assistantMessageId: String,
    /** 当前会话有效的检索暴露范围。 */
    val retrievalScope: AiRetrievalScope,
    /** 本轮有效的 `@` 上下文引用列表。 */
    val activeRefs: List<AgentContextRef>,
    /** 当前会话普通笔记写工具执行模式。 */
    val writeMode: AgentWriteMode,
    /** 是否允许直接写入记忆工具。 */
    val canDirectWriteMemory: Boolean,
    /** 是否已开启统一联网搜索工具。 */
    val effectiveWebSearch: Boolean,
    /** 动态适配当前模型窗口的单次工具最大返回字符数。 */
    val maxResultCharacters: Int,
    /** 工作区运行偏好。 */
    val preferences: AiAgentPreferences,
    /** 按需解析的搜索引擎密钥。 */
    val resolvedWebSearchApiKey: String?,
    /** 当前会话激活的通用 Agent Skills 注册表。 */
    val skillRegistry: AgentSkillRegistry = AgentSkillRegistry.DEFAULT,
)

/**
 * 描述单个工具调用执行完毕后等待按原始调用顺序落入对话与台账的原始结果。
 */
private data class SingleToolDispatchResult(
    /** 对应 `readyCalls` 的原始槽位下标。 */
    val callIndex: Int,
    /** 对应 `toolTraces` 中的轨迹下标。 */
    val traceIndex: Int,
    /** 原始模型工具调用对象。 */
    val call: AiToolCall,
    /** 工具最终返回给模型的 JSON 文本（尚未拼接角标提示）。 */
    val resultJson: String,
    /** 本次调用读取到的本地笔记来源候选。 */
    val localSources: List<AgentRawSourceCandidate> = emptyList(),
    /** 本次调用读取到的公开网页来源。 */
    val webSources: List<AgentWebSource> = emptyList(),
    /** 本次预演生成的待审阅写提案（`REVIEW` 模式）。 */
    val proposal: AgentMutationProposal? = null,
    /** 本次自动直写落盘生成的可撤销记录（`AUTO_APPLY` 模式）。 */
    val autoAppliedChange: AgentAutoAppliedChange? = null,
    /** 本次工具调用最终轨迹。 */
    val trace: AgentToolTrace,
    /** 实际耗时毫秒数。 */
    val durationMillis: Long,
)

/**
 * 负责内置 [AgentHarness] 单步工具批次的并发只读调度、有序状态写入、提案合并与来源台账回填。
 *
 * 调度不变量：
 * 1. 同一批次内所有只读工具（知识库只读、`get_note_outline`、`search_in_note`、联网只读）使用协程并发执行；
 * 2. 记忆直写、提案预演与自动直写保持顺序执行以保证事务与 revision 因果确定性；
 * 3. 所有工具结果最终严格按模型原始 `readyCalls` 顺序写入 `conversationMessages` 与 `SourceLedger`。
 */
internal object AgentToolBatchExecutor {
    /**
     * 执行单个模型推理步返回的一批工具调用，并就地更新对话消息、轨迹、提案、自动直写记录与操作台账。
     *
     * @param readyCalls 模型本步发出的全部工具调用。
     * @param context 本批次共享的权限、模式与预算上下文。
     * @param workspacePort 当前已解锁工作区能力端口。
     * @param webSearchPort 可选联网搜索端口。
     * @param ledger 本轮防幻觉来源台账。
     * @param operationLedger 本轮中途压缩操作台账。
     * @param conversationMessages 可变的当前循环对话消息列表。
     * @param toolTraces 可变的工具调用轨迹列表。
     * @param executionSteps 按真实时序交错记录的执行时间轴步骤列表。
     * @param turnProposals 可变的待审阅提案累积列表。
     * @param turnAutoAppliedChanges 可变的自动直写可撤销记录列表。
     * @param webSourcesByUrl 可变的公开网页来源去重表。
     * @param onStageUpdate 阶段状态与实时进度回调。
     * @return 本批次完成后的全部轨迹列表（供防死循环检测器评估）。
     */
    suspend fun executeBatch(
        readyCalls: List<AiToolCall>,
        context: AgentToolBatchContext,
        workspacePort: AgentHarnessWorkspacePort,
        webSearchPort: AiWebSearchPort?,
        ledger: SourceLedger,
        operationLedger: AgentLoopOperationLedger,
        conversationMessages: MutableList<AiChatMessage>,
        toolTraces: MutableList<AgentToolTrace>,
        executionSteps: MutableList<AgentExecutionStep>,
        turnProposals: MutableList<AgentMutationProposal>,
        turnAutoAppliedChanges: MutableList<AgentAutoAppliedChange>,
        webSourcesByUrl: MutableMap<String, AgentWebSource>,
        onStageUpdate: (stage: AgentTurnStage, toolName: String?, toolLabel: String?) -> Unit,
    ): List<AgentToolTrace> {
        if (readyCalls.isEmpty()) return emptyList()
        val batchMark = TimeSource.Monotonic.markNow()

        // 1. 先为整批工具登记 RUNNING 态轨迹及交错时间轴 TOOL_GROUP 节点，让界面立即看到并行或顺序即将执行的步骤
        val traceIndices = IntArray(readyCalls.size)
        val runningBatchTraces = mutableListOf<AgentToolTrace>()
        for (i in readyCalls.indices) {
            val call = readyCalls[i]
            val runningSummary = AgentReadToolCatalog.describeRunningAction(
                toolName = call.name,
                argumentsJson = call.argumentsJson,
                writeMode = context.writeMode,
            )
            val traceIdx = toolTraces.size
            traceIndices[i] = traceIdx
            val runningTrace = AgentToolTrace(
                callId = call.callId,
                toolName = call.name,
                summary = runningSummary,
                succeeded = true,
                status = AgentToolTraceStatus.RUNNING,
                category = AgentReadToolCatalog.categorizeTool(call.name),
                argumentPreview = AgentReadToolCatalog.extractArgumentPreview(call.name, call.argumentsJson),
            )
            toolTraces += runningTrace
            runningBatchTraces += runningTrace
        }
        val stepIndex = executionSteps.size
        executionSteps += AgentExecutionStep(
            id = "step-tools-${stepIndex + 1}-${readyCalls.first().callId}",
            kind = AgentExecutionStepKind.TOOL_GROUP,
            traces = runningBatchTraces.toList(),
        )
        val firstSummary = toolTraces[traceIndices[0]].summary
        onStageUpdate(
            AgentTurnStage.TOOL_RUNNING,
            readyCalls.first().name,
            if (readyCalls.size > 1) "正在并行执行 ${readyCalls.size} 项检索与工具调用…" else firstSummary,
        )

        // 2. 拆分可并发只读调用与需顺序执行的写入/拒绝调用
        val readOnlyIndices = mutableListOf<Int>()
        val sequentialIndices = mutableListOf<Int>()
        for (i in readyCalls.indices) {
            if (isParallelizableReadOnly(readyCalls[i].name, context.effectiveWebSearch)) {
                readOnlyIndices += i
            } else {
                sequentialIndices += i
            }
        }

        val resultsByIndex = arrayOfNulls<SingleToolDispatchResult>(readyCalls.size)

        // 3. 并发执行所有只读工具（含 get_note / get_note_outline / search_in_note / web_search 等）
        if (readOnlyIndices.size == 1) {
            val idx = readOnlyIndices.single()
            resultsByIndex[idx] = dispatchSingleTool(
                callIndex = idx,
                traceIndex = traceIndices[idx],
                call = readyCalls[idx],
                context = context,
                workspacePort = workspacePort,
                webSearchPort = webSearchPort,
            )
        } else if (readOnlyIndices.size > 1) {
            val parallelResults = coroutineScope {
                readOnlyIndices.map { idx ->
                    async {
                        dispatchSingleTool(
                            callIndex = idx,
                            traceIndex = traceIndices[idx],
                            call = readyCalls[idx],
                            context = context,
                            workspacePort = workspacePort,
                            webSearchPort = webSearchPort,
                        )
                    }
                }.awaitAll()
            }
            parallelResults.forEach { res ->
                resultsByIndex[res.callIndex] = res
            }
        }

        // 4. 顺序执行写工具（记忆直写、提案预演或自动直写）与未开放工具拒绝
        for (idx in sequentialIndices) {
            val call = readyCalls[idx]
            onStageUpdate(
                AgentTurnStage.TOOL_RUNNING,
                call.name,
                toolTraces[traceIndices[idx]].summary,
            )
            resultsByIndex[idx] = dispatchSingleTool(
                callIndex = idx,
                traceIndex = traceIndices[idx],
                call = call,
                context = context,
                workspacePort = workspacePort,
                webSearchPort = webSearchPort,
            )
        }

        // 5. 严格按原始 readyCalls 顺序提交结果至对话序列、SourceLedger、操作台账与轨迹列表
        val batchTraces = mutableListOf<AgentToolTrace>()
        for (i in readyCalls.indices) {
            val result = requireNotNull(resultsByIndex[i])
            result.webSources.forEach { src ->
                if (!webSourcesByUrl.containsKey(src.url)) {
                    webSourcesByUrl[src.url] = src
                }
            }
            val assignedIndices = result.localSources.map { raw ->
                operationLedger.recordRead(raw.noteId, raw.noteTitle)
                ledger.register(
                    noteId = raw.noteId,
                    noteTitle = raw.noteTitle,
                    blockId = raw.blockId,
                    revision = raw.revision,
                    rawExcerpt = raw.excerpt,
                ).sourceIndex
            }.distinct()

            result.proposal?.let { generated ->
                coalesceOrAppendProposal(turnProposals, generated)
                operationLedger.recordProposal(generated)
            }
            result.autoAppliedChange?.let { applied ->
                turnAutoAppliedChanges += applied
                operationLedger.recordModified(applied.noteId, applied.noteTitle)
            }

            val enrichedContent = if (assignedIndices.isEmpty()) {
                result.resultJson
            } else {
                val indexHint = assignedIndices.joinToString(", ") { "[$it]" }
                "${result.resultJson}\n(可用来源角标: $indexHint)"
            }
            conversationMessages += AiChatMessage(
                role = AiChatRole.TOOL,
                content = enrichedContent,
                toolCallId = result.call.callId,
                toolName = result.call.name,
            )
            val targetNotes = collectTargetNoteLinks(result)
            val finalizedTrace = result.trace.copy(
                status = if (result.trace.succeeded) AgentToolTraceStatus.SUCCEEDED else AgentToolTraceStatus.FAILED,
                durationMillis = result.durationMillis,
                autoAppliedChangeId = result.autoAppliedChange?.id ?: result.trace.autoAppliedChangeId,
                category = AgentReadToolCatalog.categorizeTool(result.call.name),
                argumentPreview = result.trace.argumentPreview
                    ?: AgentReadToolCatalog.extractArgumentPreview(result.call.name, result.call.argumentsJson),
                targetNotes = targetNotes,
            )
            toolTraces[result.traceIndex] = finalizedTrace
            batchTraces += finalizedTrace
        }
        executionSteps[stepIndex] = executionSteps[stepIndex].copy(
            traces = batchTraces.toList(),
            durationMillis = batchMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
        )
        onStageUpdate(AgentTurnStage.TOOL_RUNNING, null, null)
        return batchTraces
    }

    /**
     * 从单条工具执行结果中聚合可点击跳转的笔记关联链接，去重并限制上限避免膨胀。
     *
     * @param result 单条工具分发结果。
     * @return 去重后的关联笔记链接列表（最多 6 篇）。
     */
    private fun collectTargetNoteLinks(result: SingleToolDispatchResult): List<AgentTraceNoteLink> {
        val byNoteId = linkedMapOf<String, AgentTraceNoteLink>()
        fun addLink(link: AgentTraceNoteLink) {
            if (!byNoteId.containsKey(link.noteId.value)) {
                byNoteId[link.noteId.value] = link
            }
        }
        result.trace.targetNotes.forEach(::addLink)
        result.localSources.forEach { src ->
            val title = src.noteTitle.ifBlank { "未命名笔记" }
            addLink(AgentTraceNoteLink(noteId = src.noteId, title = title))
        }
        result.proposal?.noteId?.let { noteId ->
            val title = result.proposal.noteTitle.ifBlank { "未命名笔记" }
            addLink(AgentTraceNoteLink(noteId = noteId, title = title))
        }
        result.autoAppliedChange?.let { change ->
            val title = change.noteTitle.ifBlank { "未命名笔记" }
            addLink(AgentTraceNoteLink(noteId = change.noteId, title = title))
        }
        return byNoteId.values.take(6)
    }

    /**
     * 判断指定工具是否为无副作用的可并发只读工具。
     *
     * @param toolName 工具函数名。
     * @param effectiveWebSearch 当前是否已启用联网搜索。
     * @return 可安全并发执行时返回 `true`。
     */
    private fun isParallelizableReadOnly(toolName: String, effectiveWebSearch: Boolean): Boolean {
        if (AgentWebToolCatalog.isWebTool(toolName)) return effectiveWebSearch
        if (AgentReadToolCatalog.isBuiltinReadTool(toolName)) return true
        return AgentReadToolCatalog.resolveReadTool(toolName) != null
    }

    /**
     * 分发执行单个工具调用并捕获精确耗时。
     *
     * @param callIndex 原始批次下标。
     * @param traceIndex 对应轨迹数组下标。
     * @param call 工具调用对象。
     * @param context 批次执行上下文。
     * @param workspacePort 工作区端口。
     * @param webSearchPort 联网端口。
     * @return 单条工具执行结果。
     */
    private suspend fun dispatchSingleTool(
        callIndex: Int,
        traceIndex: Int,
        call: AiToolCall,
        context: AgentToolBatchContext,
        workspacePort: AgentHarnessWorkspacePort,
        webSearchPort: AiWebSearchPort?,
    ): SingleToolDispatchResult {
        val stepMark = TimeSource.Monotonic.markNow()
        val isWebTool = AgentWebToolCatalog.isWebTool(call.name)
        val isBuiltinRead = !isWebTool && AgentReadToolCatalog.isBuiltinReadTool(call.name)
        val readTool = if (!isWebTool && !isBuiltinRead) AgentReadToolCatalog.resolveReadTool(call.name) else null
        val directMemoryTool = if (!isWebTool && !isBuiltinRead && readTool == null && context.canDirectWriteMemory) {
            AgentReadToolCatalog.resolveDirectMemoryWriteTool(call.name)
        } else {
            null
        }
        val writeTool = if (!isWebTool && !isBuiltinRead && readTool == null && directMemoryTool == null) {
            AgentReadToolCatalog.resolveProposalTool(call.name)
        } else {
            null
        }

        val outcome = when {
            isWebTool && context.effectiveWebSearch && webSearchPort != null -> {
                val res = AgentWebToolExecutor.execute(
                    callId = call.callId,
                    toolName = call.name,
                    argumentsJson = call.argumentsJson,
                    preferences = context.preferences,
                    resolvedWebSearchApiKey = context.resolvedWebSearchApiKey,
                    maxResultCharacters = context.maxResultCharacters,
                    webSearchPort = webSearchPort,
                )
                SingleToolDispatchResult(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    resultJson = res.resultJson,
                    webSources = res.webSources,
                    trace = res.trace,
                    durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
                )
            }
            isBuiltinRead -> {
                val res = workspacePort.executeBuiltinReadTool(
                    callId = call.callId,
                    toolName = call.name,
                    argumentsJson = call.argumentsJson,
                    retrievalScope = context.retrievalScope,
                    activeRefs = context.activeRefs,
                    maxResultCharacters = context.maxResultCharacters,
                )
                SingleToolDispatchResult(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    resultJson = res.resultJson,
                    localSources = res.sources,
                    trace = res.trace,
                    durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
                )
            }
            readTool == AgentToolName.LIST_SKILLS || readTool == AgentToolName.READ_SKILL -> {
                executeSkillReadTool(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    tool = readTool,
                    skillRegistry = context.skillRegistry,
                    stepMark = stepMark,
                )
            }
            readTool != null -> {
                val res = workspacePort.executeReadTool(
                    callId = call.callId,
                    tool = readTool,
                    argumentsJson = call.argumentsJson,
                    retrievalScope = context.retrievalScope,
                    activeRefs = context.activeRefs,
                    maxResultCharacters = context.maxResultCharacters,
                )
                SingleToolDispatchResult(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    resultJson = res.resultJson,
                    localSources = res.sources,
                    trace = res.trace,
                    durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
                )
            }
            directMemoryTool != null -> {
                val res = workspacePort.executeDirectMemoryWrite(
                    callId = call.callId,
                    tool = directMemoryTool,
                    argumentsJson = call.argumentsJson,
                    maxResultCharacters = context.maxResultCharacters,
                )
                SingleToolDispatchResult(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    resultJson = res.resultJson,
                    localSources = res.sources,
                    trace = res.trace,
                    durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
                )
            }
            writeTool != null && context.writeMode == AgentWriteMode.AUTO_APPLY -> {
                val res = workspacePort.executeAutoApplyWrite(
                    callId = call.callId,
                    tool = writeTool,
                    argumentsJson = call.argumentsJson,
                    assistantMessageId = context.assistantMessageId,
                    retrievalScope = context.retrievalScope,
                    activeRefs = context.activeRefs,
                )
                SingleToolDispatchResult(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    resultJson = res.resultJson,
                    localSources = res.sources,
                    autoAppliedChange = res.change,
                    trace = res.trace,
                    durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
                )
            }
            writeTool != null -> {
                val res = workspacePort.prepareWriteProposal(
                    callId = call.callId,
                    tool = writeTool,
                    argumentsJson = call.argumentsJson,
                    assistantMessageId = context.assistantMessageId,
                    retrievalScope = context.retrievalScope,
                    activeRefs = context.activeRefs,
                )
                SingleToolDispatchResult(
                    callIndex = callIndex,
                    traceIndex = traceIndex,
                    call = call,
                    resultJson = res.resultJson,
                    proposal = res.proposal,
                    trace = res.trace,
                    durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
                )
            }
            else -> SingleToolDispatchResult(
                callIndex = callIndex,
                traceIndex = traceIndex,
                call = call,
                resultJson = """{"error":"tool_not_allowed"}""",
                trace = AgentToolTrace(
                    callId = call.callId,
                    toolName = call.name,
                    summary = "拒绝未开放工具 ${call.name}",
                    succeeded = false,
                    status = AgentToolTraceStatus.FAILED,
                ),
                durationMillis = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L),
            )
        }
        return outcome
    }

    /**
     * 在内存中直接执行无副作用的 `list_skills` / `read_skill` 技能查询工具，无需争抢工作区文件锁。
     *
     * @param callIndex 原始批次下标。
     * @param traceIndex 对应轨迹数组下标。
     * @param call 模型工具调用。
     * @param tool 命中的技能查询工具枚举。
     * @param skillRegistry 当前生效的技能注册表。
     * @param stepMark 单步计时起点。
     * @return 标准化工具分发结果。
     */
    private fun executeSkillReadTool(
        callIndex: Int,
        traceIndex: Int,
        call: AiToolCall,
        tool: AgentToolName,
        skillRegistry: AgentSkillRegistry,
        stepMark: TimeSource.Monotonic.ValueTimeMark,
    ): SingleToolDispatchResult {
        val elapsed = stepMark.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
        if (tool == AgentToolName.LIST_SKILLS) {
            val summaries = skillRegistry.listSummaries()
            val payload = buildJsonObject {
                put("skills", CanonicalJson.format.encodeToJsonElement(ListSerializer(AgentSkillSummary.serializer()), summaries))
            }
            return SingleToolDispatchResult(
                callIndex = callIndex,
                traceIndex = traceIndex,
                call = call,
                resultJson = CanonicalJson.encodeToString(JsonObject.serializer(), payload),
                trace = AgentToolTrace(
                    callId = call.callId,
                    toolName = call.name,
                    summary = "查阅可用技能目录（${summaries.size} 项）",
                ),
                durationMillis = elapsed,
            )
        }
        val args = runCatching {
            CanonicalJson.format.parseToJsonElement(call.argumentsJson.ifBlank { "{}" }) as? JsonObject
        }.getOrNull()
        val name = (args?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        val section = (args?.get("section") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val readResult = skillRegistry.readSkill(name, section)
        return if (readResult != null) {
            val suffix = readResult.section?.let { " · $it" }.orEmpty()
            SingleToolDispatchResult(
                callIndex = callIndex,
                traceIndex = traceIndex,
                call = call,
                resultJson = CanonicalJson.encodeToString(AgentSkillReadResult.serializer(), readResult),
                trace = AgentToolTrace(
                    callId = call.callId,
                    toolName = call.name,
                    summary = "已读取技能规范「${readResult.name}$suffix」",
                ),
                durationMillis = elapsed,
            )
        } else {
            val available = skillRegistry.listSummaries().joinToString(", ") { it.name }
            val errorJson = CanonicalJson.encodeToString(
                JsonObject.serializer(),
                buildJsonObject {
                    put("error", "skill_not_found")
                    put("detail", "未找到技能 '$name'，可用技能：$available")
                },
            )
            SingleToolDispatchResult(
                callIndex = callIndex,
                traceIndex = traceIndex,
                call = call,
                resultJson = errorJson,
                trace = AgentToolTrace(
                    callId = call.callId,
                    toolName = call.name,
                    summary = "未找到技能「$name」",
                    succeeded = false,
                ),
                durationMillis = elapsed,
            )
        }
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
}

package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.model.ObjectId
import kotlinx.coroutines.CancellationException

/**
 * 追踪单轮无上限自主工具循环内已阅读笔记、已修改笔记与待审阅提案的结构化操作台账。
 *
 * 在循环中途触发 80% 自动压缩时，台账内容会被显式并入摘要，防止模型遗忘已读或已改对象而陷入重复拉取。
 */
internal class AgentLoopOperationLedger {
    /** 本轮已读取过的笔记映射（`noteId -> title`），按首次读取顺序保留。 */
    private val readNotes: LinkedHashMap<ObjectId, String> = linkedMapOf()

    /** 本轮已自动直写或更新过的笔记映射（`noteId -> title`）。 */
    private val modifiedNotes: LinkedHashMap<ObjectId, String> = linkedMapOf()

    /** 本轮已预演生成的待审阅提案摘要列表。 */
    private val pendingProposalSummaries: MutableList<String> = mutableListOf()

    /**
     * 登记本轮工具读取到的笔记来源。
     *
     * @param noteId 笔记稳定对象 ID。
     * @param noteTitle 笔记标题。
     */
    fun recordRead(noteId: ObjectId, noteTitle: String) {
        if (!readNotes.containsKey(noteId)) {
            readNotes[noteId] = noteTitle.ifBlank { noteId.value }
        }
    }

    /**
     * 登记本轮已自动落盘或修改的笔记。
     *
     * @param noteId 笔记稳定对象 ID。
     * @param noteTitle 笔记标题。
     */
    fun recordModified(noteId: ObjectId, noteTitle: String) {
        modifiedNotes[noteId] = noteTitle.ifBlank { noteId.value }
    }

    /**
     * 登记本轮预演生成的待审阅提案摘要。
     *
     * @param proposal 待审阅修改提案。
     */
    fun recordProposal(proposal: AgentMutationProposal) {
        val label = "《${proposal.noteTitle}》(${proposal.items.size}项待审)"
        if (label !in pendingProposalSummaries) {
            pendingProposalSummaries += label
        }
    }

    /**
     * 渲染面向中途上下文压缩的结构化操作台账文本。
     *
     * @return 多行中文台账摘要；为空时返回空串。
     */
    fun formatForCompaction(): String = buildString {
        if (readNotes.isNotEmpty()) {
            val items = readNotes.entries.take(24).joinToString("、") { (id, title) ->
                "《$title》(noteId=${id.value})"
            }
            appendLine("- 本轮已读笔记（请勿无故整篇重读）：$items")
        }
        if (modifiedNotes.isNotEmpty()) {
            val items = modifiedNotes.entries.take(16).joinToString("、") { (id, title) ->
                "《$title》(noteId=${id.value})"
            }
            appendLine("- 本轮已直写修改笔记：$items")
        }
        if (pendingProposalSummaries.isNotEmpty()) {
            appendLine("- 本轮已生成待审提案：${pendingProposalSummaries.joinToString("、")}")
        }
    }.trim()
}

/**
 * 描述防死循环/空转检测器在单次工具批次执行后的决策结果。
 */
internal enum class AgentLoopStallAction {
    /** 正常推进，无需干预。 */
    CONTINUE,

    /** 检测到重复空转或连续报错，先向模型注入一次纠偏提示尝试自救。 */
    INJECT_REDIRECT_HINT,

    /** 注入纠偏提示后仍持续空转，温和熔断工具循环并让模型基于已有证据收尾回答。 */
    BREAK_FOR_FINAL_ANSWER,
}

/**
 * 无上限自主循环的防死循环与连续失败熔断检测器。
 *
 * 替代僵化的固定步数上限（如 6 步），允许模型自由连续探索几十步，但一旦连续重复调用完全相同的工具与参数，
 * 或连续多轮全部工具报错，先注入一次转向提示，仍未改善则优雅熔断并触发总结收尾。
 */
internal class AgentLoopStallDetector {
    /** 上一次工具批次的规范化调用指纹。 */
    private var lastBatchFingerprint: String? = null

    /** 当前相同工具批次连续重复次数。 */
    private var repeatedBatchCount: Int = 0

    /** 连续全失败工具批次计数。 */
    private var consecutiveAllFailedBatches: Int = 0

    /** 是否已向模型注入过一次纠偏转向提示。 */
    private var redirectHintInjected: Boolean = false

    /**
     * 记录本轮工具批次执行结果并返回熔断决策。
     *
     * @param calls 本轮模型发出的工具调用列表。
     * @param traces 对应本轮已执行完成的工具轨迹列表。
     * @return [AgentLoopStallAction] 决策。
     */
    fun recordBatch(
        calls: List<AiToolCall>,
        traces: List<AgentToolTrace>,
    ): AgentLoopStallAction {
        if (calls.isEmpty()) return AgentLoopStallAction.CONTINUE
        val fingerprint = calls.joinToString("|") { call ->
            "${call.name}:${call.argumentsJson.replace(WHITESPACE_REGEX, "")}"
        }
        if (fingerprint == lastBatchFingerprint) {
            repeatedBatchCount += 1
        } else {
            lastBatchFingerprint = fingerprint
            repeatedBatchCount = 1
        }

        val allFailed = traces.isNotEmpty() && traces.all { !it.succeeded }
        if (allFailed) {
            consecutiveAllFailedBatches += 1
        } else {
            consecutiveAllFailedBatches = 0
        }

        val stalled = repeatedBatchCount >= REPEAT_THRESHOLD || consecutiveAllFailedBatches >= FAILURE_THRESHOLD
        if (!stalled) {
            return AgentLoopStallAction.CONTINUE
        }
        return if (!redirectHintInjected) {
            redirectHintInjected = true
            AgentLoopStallAction.INJECT_REDIRECT_HINT
        } else {
            AgentLoopStallAction.BREAK_FOR_FINAL_ANSWER
        }
    }

    companion object {
        /** 连续相同工具与参数调用触发纠偏/熔断的次数阈值。 */
        private const val REPEAT_THRESHOLD: Int = 3

        /** 连续全失败工具批次触发纠偏/熔断的次数阈值。 */
        private const val FAILURE_THRESHOLD: Int = 4

        /** 空白折叠正则，用于参数归一化比对。 */
        private val WHITESPACE_REGEX: Regex = Regex("\\s+")
    }
}

/**
 * 描述循环内中途 80% 自动压缩的执行结果。
 */
internal data class AgentMidTurnCompactionResult(
    /** 本次是否确实执行了中途消息压缩。 */
    val compacted: Boolean,
    /** 若调用模型摘要产生的计费 Token 明细。 */
    val usage: AiTokenUsage? = null,
)

/**
 * 负责无上限自主循环期间的多级上下文治理：动态工具字符预算、零成本循环内微折叠（Microcompact）与 80% 中途自动压缩。
 *
 * 借鉴 Codex / Claude Code / pi-agent 生产级实践：
 * 1. 按当前模型 `contextWindowTokens` 动态计算单次工具返回字符预算；
 * 2. 窗口超过 55% 或旧工具大载荷累积时，先零成本将早期大体积 `TOOL` 返回微折叠为轻量指针（保留最近 3 条完整工具结果及系统前缀）；
 * 3. 若微折叠后仍触及 80% 阈值，在循环中途触发带操作台账的上下文压缩，并内置 3 次连续失败熔断器避免死循环压缩。
 */
internal class AgentLoopContextGovernor {
    /** 连续中途压缩失败或未能释放空间的次数（达到 3 次后熔断不再重复压缩）。 */
    private var consecutiveCompactionFailures: Int = 0

    /**
     * 按当前模型上下文窗口动态计算单次工具结果允许的最大字符保护上限。
     *
     * @param model 当前模型配置。
     * @param preferences 工作区运行偏好。
     * @return 动态适配后的单次工具最大返回字符数（`12_000..64_000`）。
     */
    fun adaptiveToolResultCharBudget(
        model: AiModelConfig,
        preferences: AiAgentPreferences,
    ): Int {
        val windowScaled = (model.contextWindowTokens / 2).coerceIn(MIN_ADAPTIVE_TOOL_CHARS, MAX_ADAPTIVE_TOOL_CHARS)
        val userBaseline = preferences.maxCharacters.coerceIn(MIN_ADAPTIVE_TOOL_CHARS, MAX_ADAPTIVE_TOOL_CHARS)
        return maxOf(windowScaled, userBaseline)
    }

    /**
     * 快速估算当前循环对话消息列表加暴露工具 Schema 占用的近似总 Token 数。
     *
     * @param messages 当前循环中的完整消息序列。
     * @param exposedToolsCount 本轮暴露给模型的工具总数。
     * @return 近似总输入 Token 数。
     */
    fun estimateActiveTokens(
        messages: List<AiChatMessage>,
        exposedToolsCount: Int,
    ): Int {
        val toolSchemaTokens = exposedToolsCount * AgentTokenMetricsCalculator.TOKENS_PER_TOOL_SCHEMA
        val messageTokens = messages.sumOf { msg ->
            AgentHarnessPromptService.estimateTokens(msg.content) +
                msg.toolCalls.sumOf { tc ->
                    AgentHarnessPromptService.estimateTokens(tc.name) +
                        AgentHarnessPromptService.estimateTokens(tc.argumentsJson)
                }
        }
        return toolSchemaTokens + messageTokens
    }

    /**
     * 执行零成本循环内微折叠（Microcompact）：当活跃水位超过模型窗口 55% 时，将早期大体积 `TOOL` 输出折叠为轻量指针。
     *
     * 严禁改写开头的 `SYSTEM` 与用户前缀以保护 Provider 前缀缓存命中率，并强制逐字保留最近 3 条 `TOOL` 消息。
     *
     * @param messages 可变的循环消息序列（就地更新）。
     * @param model 当前模型配置。
     * @param exposedToolsCount 暴露工具总数。
     * @return 本次微折叠压缩掉的早期工具消息条数。
     */
    fun microcompactInPlace(
        messages: MutableList<AiChatMessage>,
        model: AiModelConfig,
        exposedToolsCount: Int,
    ): Int {
        val triggerTokens = ((model.contextWindowTokens.toLong() * MICROCOMPACT_TRIGGER_PERCENT) / 100L).toInt()
        val toolIndices = messages.indices.filter { idx -> messages[idx].role == AiChatRole.TOOL }
        if (toolIndices.size <= KEEP_RECENT_TOOL_MESSAGES) return 0
        val estimated = estimateActiveTokens(messages, exposedToolsCount)
        if (estimated < triggerTokens && toolIndices.size < BULKY_TOOL_COUNT_TRIGGER) return 0

        val candidateIndices = toolIndices.dropLast(KEEP_RECENT_TOOL_MESSAGES)
        var foldedCount = 0
        for (idx in candidateIndices) {
            val msg = messages[idx]
            if (msg.content.length <= MICROCOMPACT_CHAR_THRESHOLD || msg.content.startsWith(MICROCOMPACT_PREFIX)) {
                continue
            }
            val foldedText = buildMicrocompactedToolStub(
                toolName = msg.toolName.orEmpty().ifBlank { "tool" },
                rawContent = msg.content,
            )
            messages[idx] = msg.copy(content = foldedText)
            foldedCount += 1
        }
        return foldedCount
    }

    /**
     * 在单轮多步循环中途检查是否仍达到 80% 窗口阈值；若是，则将早期循环步骤浓缩为带操作台账的摘要节点。
     *
     * 内置 3 次连续压缩失败/无效熔断器（Claude Code 模式），防止在极端超长提示下反复触发压缩死循环。
     *
     * @param messages 可变的循环消息序列（就地压缩）。
     * @param model 当前模型配置。
     * @param preferences 工作区运行偏好。
     * @param exposedToolsCount 暴露工具总数。
     * @param ledger 当前回合的结构化操作台账。
     * @param connection Provider 连接配置。
     * @param resolvedApiKey 当前会话按需解析密钥。
     * @param streamPort 流式模型通信端口。
     * @return 中途压缩执行结果与可选摘要调用计费明细。
     */
    suspend fun midTurnAutoCompactIfNeeded(
        messages: MutableList<AiChatMessage>,
        model: AiModelConfig,
        preferences: AiAgentPreferences,
        exposedToolsCount: Int,
        ledger: AgentLoopOperationLedger,
        connection: AiProviderConnection,
        resolvedApiKey: String?,
        streamPort: AiStreamPort,
    ): AgentMidTurnCompactionResult {
        if (!preferences.autoCompactEnabled) return AgentMidTurnCompactionResult(compacted = false)
        if (consecutiveCompactionFailures >= MAX_COMPACTION_FAILURES) {
            return AgentMidTurnCompactionResult(compacted = false)
        }
        val thresholdTokens = model.autoCompactThresholdTokens(preferences.autoCompactPercent)
        val beforeTokens = estimateActiveTokens(messages, exposedToolsCount)
        if (beforeTokens < thresholdTokens) {
            return AgentMidTurnCompactionResult(compacted = false)
        }
        // 至少保留 messages[0] (SYSTEM) 以及尾部若干近期轮次，避免把所有消息清空。
        val keepTailStart = findSafeTailStartIndex(messages)
        if (keepTailStart <= 1 || keepTailStart >= messages.size) {
            consecutiveCompactionFailures += 1
            return AgentMidTurnCompactionResult(compacted = false)
        }

        val headSystem = messages.first()
        val middleMessages = messages.subList(1, keepTailStart).toList()
        val tailMessages = messages.subList(keepTailStart, messages.size).toList()

        val digestInput = buildMidTurnDigest(middleMessages, ledger)
        val (summaryText, modelUsage) = requestCompactSummaryOrFallback(
            digestInput = digestInput,
            model = model,
            connection = connection,
            resolvedApiKey = resolvedApiKey,
            streamPort = streamPort,
        )

        val candidateMessages = mutableListOf<AiChatMessage>()
        candidateMessages += headSystem
        candidateMessages += AiChatMessage(
            role = AiChatRole.SYSTEM,
            content = buildString {
                appendLine("【单轮多步执行中途已自动压缩早期步骤】")
                appendLine(summaryText.trim())
                val ledgerText = ledger.formatForCompaction()
                if (ledgerText.isNotEmpty()) {
                    appendLine("【操作台账（精确状态）】")
                    append(ledgerText)
                }
            }.trim(),
        )
        candidateMessages += tailMessages

        val afterTokens = estimateActiveTokens(candidateMessages, exposedToolsCount)
        if (afterTokens >= beforeTokens) {
            consecutiveCompactionFailures += 1
            return AgentMidTurnCompactionResult(compacted = false, usage = modelUsage)
        }

        messages.clear()
        messages.addAll(candidateMessages)
        consecutiveCompactionFailures = 0
        return AgentMidTurnCompactionResult(compacted = true, usage = modelUsage)
    }

    /**
     * 定位中途压缩时可安全逐字保留的尾部起点（避免从 `TOOL` 消息中间截断导致协议校验错误）。
     *
     * @param messages 当前循环消息序列。
     * @return 安全的尾部起始下标；无法切分时返回 `-1`。
     */
    private fun findSafeTailStartIndex(messages: List<AiChatMessage>): Int {
        if (messages.size <= MIN_MESSAGES_TO_COMPACT) return -1
        var idx = (messages.size - KEEP_RECENT_LOOP_MESSAGES).coerceAtLeast(2)
        // 向后或向前微调，确保尾部不以孤立的 TOOL 消息开头（必须包含触发该 TOOL 的 ASSISTANT toolCalls 消息）。
        while (idx < messages.size && messages[idx].role == AiChatRole.TOOL) {
            idx -= 1
            if (idx <= 1) return -1
        }
        return idx
    }

    /**
     * 将单条大体积早期工具结果折叠为保留工具名、首行摘要与角标提示的轻量占位文本。
     *
     * @param toolName 工具名称。
     * @param rawContent 原始工具返回文本。
     * @return 微折叠后的轻量占位文本。
     */
    private fun buildMicrocompactedToolStub(toolName: String, rawContent: String): String {
        val firstLine = rawContent.lineSequence()
            .map(String::trim)
            .firstOrNull(String::isNotEmpty)
            .orEmpty()
            .take(120)
        val badgeHint = rawContent.lineSequence()
            .lastOrNull { it.contains("可用来源角标:") }
            ?.trim()
            .orEmpty()
        val badgePart = if (badgeHint.isNotEmpty()) " $badgeHint" else ""
        return "$MICROCOMPACT_PREFIX $toolName · 原始 ${rawContent.length} 字符 · 摘要: $firstLine$badgePart；如需原文可按 offset 重新读取]"
    }

    /**
     * 为中途压缩组装去噪后的确定性步骤摘要素材。
     *
     * @param middleMessages 待折叠的中间消息列表。
     * @param ledger 当前回合操作台账。
     * @return 浓缩摘要素材文本。
     */
    private fun buildMidTurnDigest(
        middleMessages: List<AiChatMessage>,
        ledger: AgentLoopOperationLedger,
    ): String = buildString {
        appendLine("【早期已执行步骤与提问（共 ${middleMessages.size} 条消息）】")
        middleMessages.takeLast(12).forEach { msg ->
            val snippet = msg.content.lineSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .joinToString(" ")
                .take(180)
            when (msg.role) {
                AiChatRole.USER -> if (snippet.isNotEmpty()) appendLine("- 用户：$snippet")
                AiChatRole.ASSISTANT -> {
                    val toolSummary = if (msg.toolCalls.isNotEmpty()) {
                        "调用工具 ${msg.toolCalls.joinToString(",") { it.name }}"
                    } else {
                        ""
                    }
                    appendLine("- 助手：${listOf(toolSummary, snippet).filter(String::isNotEmpty).joinToString("；")}")
                }
                AiChatRole.TOOL -> appendLine("- 工具(${msg.toolName.orEmpty()})：${snippet.take(120)}")
                AiChatRole.SYSTEM -> if (snippet.isNotEmpty()) appendLine("- 摘要：${snippet.take(160)}")
            }
        }
        val ledgerText = ledger.formatForCompaction()
        if (ledgerText.isNotEmpty()) {
            appendLine("【当前操作台账】")
            appendLine(ledgerText)
        }
    }.trim()

    /**
     * 尝试调用模型生成中途执行要点摘要；失败或异常时无缝回退至确定性摘要素材。
     *
     * @param digestInput 去噪后的中途摘要素材。
     * @param model 当前模型配置。
     * @param connection Provider 连接配置。
     * @param resolvedApiKey 当前会话按需解析密钥。
     * @param streamPort 流式模型通信端口。
     * @return 最终摘要文本及可选计费 Token 明细。
     */
    private suspend fun requestCompactSummaryOrFallback(
        digestInput: String,
        model: AiModelConfig,
        connection: AiProviderConnection,
        resolvedApiKey: String?,
        streamPort: AiStreamPort,
    ): Pair<String, AiTokenUsage?> {
        val promptMessages = listOf(
            AiChatMessage(
                role = AiChatRole.SYSTEM,
                content = "你是 Tagloom Agent 中途上下文压缩器。请将输入的多步执行进展浓缩为 220 字以内的中文结构化要点，保留用户最终目标、已验证的关键发现、涉及笔记 ID 与尚未完成的子步骤，严禁编造信息。",
            ),
            AiChatMessage(role = AiChatRole.USER, content = digestInput),
        )
        return try {
            val buffer = StringBuilder()
            var reportedUsage: AiTokenUsage? = null
            var sawToolCall = false
            streamPort.stream(
                AiStreamRequest(
                    connection = connection,
                    resolvedApiKey = resolvedApiKey,
                    modelId = model.modelId,
                    messages = promptMessages,
                    tools = emptyList(),
                    thinkingEffort = AiThinkingEffort.OFF,
                    maxOutputTokens = 320,
                ),
            ).collect { event ->
                when (event) {
                    is AiStreamEvent.TextDelta -> buffer.append(event.text)
                    is AiStreamEvent.ToolCallStarted,
                    is AiStreamEvent.ToolCallReady,
                    -> sawToolCall = true
                    is AiStreamEvent.Completed -> reportedUsage = event.usage
                    else -> Unit
                }
            }
            val text = buffer.toString().trim()
            if (sawToolCall || text.isBlank() || text.length > digestInput.length + 300) {
                digestInput to reportedUsage
            } else {
                val usage = reportedUsage ?: AgentHarnessPromptService.estimateFallbackUsage(promptMessages, text, "")
                text to usage
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            digestInput to null
        }
    }

    companion object {
        /** 动态工具单次结果字符下限。 */
        private const val MIN_ADAPTIVE_TOOL_CHARS: Int = 12_000

        /** 动态工具单次结果字符上限。 */
        private const val MAX_ADAPTIVE_TOOL_CHARS: Int = 64_000

        /** 触发循环内微折叠的窗口占比阈值（55%）。 */
        private const val MICROCOMPACT_TRIGGER_PERCENT: Int = 55

        /** 即使未达 55%，累计大工具结果超过该条数时也提前轻度微折叠释放噪音。 */
        private const val BULKY_TOOL_COUNT_TRIGGER: Int = 8

        /** 微折叠时强制逐字保留的最近工具消息条数。 */
        private const val KEEP_RECENT_TOOL_MESSAGES: Int = 3

        /** 单条工具输出触发微折叠的字符长度阈值。 */
        private const val MICROCOMPACT_CHAR_THRESHOLD: Int = 1_500

        /** 已微折叠工具消息的稳定前缀标记。 */
        internal const val MICROCOMPACT_PREFIX: String = "[已微折叠早期工具输出:"

        /** 触发中途自动压缩所需的最小消息总数。 */
        private const val MIN_MESSAGES_TO_COMPACT: Int = 6

        /** 中途压缩时尾部逐字保留的近期循环消息条数。 */
        private const val KEEP_RECENT_LOOP_MESSAGES: Int = 4

        /** 中途压缩连续失败或无效的最大容忍次数（3-strike 熔断）。 */
        private const val MAX_COMPACTION_FAILURES: Int = 3
    }
}

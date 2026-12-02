package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.external.ExternalToolDefinitions
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * 描述工具执行或显式 `@` 引用注入时捕获的原始来源候选，待写入当轮 [SourceLedger]。
 */
data class AgentRawSourceCandidate(
    /** 来源笔记稳定 ID。 */
    val noteId: ObjectId,
    /** 来源笔记标题。 */
    val noteTitle: String,
    /** 可选精确段落 ID。 */
    val blockId: BlockId? = null,
    /** 读取时的笔记协议 revision。 */
    val revision: String,
    /** 原文摘录文本。 */
    val excerpt: String,
)

/**
 * 描述显式 `@` 引用经过工作区 `AiAccessPolicy` 与 `AiContextBudget` 解析后的注入块。
 */
data class AgentResolvedContextPayload(
    /** 注入给当前提问轮次的结构化上下文说明（为空表示无有效可注入内容）。 */
    val formattedContextBlock: String,
    /** 真实读取到的笔记与段落来源候选列表。 */
    val sources: List<AgentRawSourceCandidate>,
    /** 因策略变为 `LOCKED` 而被拦截的已挂引用 ID 集合。 */
    val blockedRefIds: Set<String>,
    /** 是否因单轮 `AiContextBudget` 上限发生了裁剪。 */
    val truncatedByBudget: Boolean,
)

/**
 * 描述一次进程内只读知识工具执行的返回载荷、来源证据与轨迹摘要。
 */
data class AgentReadToolExecutionOutcome(
    /** 回传给模型的结构化 JSON 文本（已按字符预算保护裁剪）。 */
    val resultJson: String,
    /** 本次工具调用真实读取到的来源候选列表。 */
    val sources: List<AgentRawSourceCandidate>,
    /** 面向界面可折叠轨迹条的摘要记录。 */
    val trace: AgentToolTrace,
)

/**
 * 描述一次进程内写提案工具预演的返回载荷、待确认修改提案与轨迹摘要（绝不直接写盘）。
 */
data class AgentProposalToolOutcome(
    /** 回传给模型的结构化 JSON 文本（如 `status: pending_confirmation` 或门禁拒绝原因）。 */
    val resultJson: String,
    /** 预演校验通过时生成的待确认细粒度修改提案；校验拒绝时为空。 */
    val proposal: AgentMutationProposal? = null,
    /** 面向界面可折叠轨迹条的摘要记录。 */
    val trace: AgentToolTrace,
)

/**
 * 抽象内置 [AgentHarness] 对当前已解锁工作区会话的只读检索与写提案预演端口。
 *
 * 实现必须在同一客户端进程内直接复用应用服务，并在分页或预演前强制执行 `AiAccessPolicy` 过滤。
 */
interface AgentHarnessWorkspacePort {
    /**
     * 解析本轮提问挂载的 `@` 引用并按预算裁剪。
     *
     * @param refs 用户在作曲框挂载的引用列表。
     * @param budget 单轮最大笔记数、最大段落数与最大字符数预算。
     * @return 结构化注入文本、来源列表与被 `LOCKED` 拦截的引用 ID。
     */
    suspend fun resolveExplicitContext(
        refs: List<AgentContextRef>,
        budget: AiContextBudget,
    ): AgentResolvedContextPayload

    /**
     * 在受控检索范围与 `AiAccessPolicy` 门禁下执行单个只读知识工具。
     *
     * @param callId 模型工具调用 ID。
     * @param tool 待执行的只读工具枚举。
     * @param argumentsJson 模型传入的原始参数 JSON 文本。
     * @param retrievalScope 当前会话激活的检索暴露范围。
     * @param activeRefs 当前轮次有效的 `@` 上下文引用（限定显式单篇白名单或类型/查询范围）。
     * @param maxResultCharacters 单次工具返回结果的最大字符数护栏。
     * @return 工具 JSON 结果、来源证据与轨迹记录。
     */
    suspend fun executeReadTool(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
        maxResultCharacters: Int,
    ): AgentReadToolExecutionOutcome

    /**
     * 在受控检索范围、`AiAccessPolicy` 与 Schema 校验门禁下预演写工具并生成待确认 Diff 提案。
     *
     * @param callId 模型工具调用 ID。
     * @param tool 待预演的写提案工具枚举（`create_note` / `patch_note_blocks` / `update_note_metadata`）。
     * @param assistantMessageId 当前正在生成的助手消息 ID。
     * @param argumentsJson 模型传入的原始参数 JSON 文本。
     * @param retrievalScope 当前会话激活的检索暴露范围。
     * @param activeRefs 当前轮次有效的 `@` 上下文引用。
     * @return 工具 JSON 响应、待审阅提案与轨迹记录。
     */
    suspend fun prepareWriteProposal(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        assistantMessageId: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
    ): AgentProposalToolOutcome = AgentProposalToolOutcome(
        resultJson = """{"error":"proposal_not_supported"}""",
        proposal = null,
        trace = AgentToolTrace(
            callId = callId,
            toolName = tool.name.lowercase(),
            summary = "当前端口未启用写提案预演",
            succeeded = false,
        ),
    )

    /**
     * 加载当前工作区所有有效且允许 AI 读取（`ALLOW`）的「核心常驻」记忆，用于会话冷启动自动注入。
     *
     * @param maxCharacters 注入核心记忆的最大字符预算。
     * @return 格式化后的核心记忆上下文与真实来源候选列表。
     */
    suspend fun loadCoreMemoriesPromptContext(
        maxCharacters: Int,
    ): AgentResolvedContextPayload = AgentResolvedContextPayload(
        formattedContextBlock = "",
        sources = emptyList(),
        blockedRefIds = emptySet(),
        truncatedByBudget = false,
    )

    /**
     * 执行内置 Agent 的直接记忆写入工具（`memory_remember` / `memory_forget`），不经 Diff 阻塞直接原子落盘。
     *
     * 仅允许在非无痕会话且工作区偏好开启记忆直写时由 [AgentHarness] 触发；
     * 普通手写笔记仍必须走 [prepareWriteProposal] 保留原位 Diff 审阅。
     *
     * @param callId 模型工具调用 ID。
     * @param tool 目标记忆写工具枚举。
     * @param argumentsJson 模型传入的原始 JSON 参数文本。
     * @param maxResultCharacters 返回 JSON 字符上限。
     * @return 工具结果 JSON、来源证据与界面轨迹摘要。
     */
    suspend fun executeDirectMemoryWrite(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        maxResultCharacters: Int,
    ): AgentReadToolExecutionOutcome = AgentReadToolExecutionOutcome(
        resultJson = """{"error":"memory_write_not_supported"}""",
        sources = emptyList(),
        trace = AgentToolTrace(
            callId = callId,
            toolName = tool.name.lowercase(),
            summary = "当前端口未启用记忆直写",
            succeeded = false,
        ),
    )
}

/**
 * 维护内置 Agent Harness 共享自 [ExternalToolDefinitions] 的只读知识/记忆工具、记忆直写工具与细粒度写提案工具目录。
 *
 * 内置模型绝不暴露 `delete_note` 与文件导出 `export_note`；普通笔记修改仅生成 `PENDING` 待确认 Diff 提案，
 * 记忆写入工具仅在非无痕会话且偏好开启时开放直写。
 */
object AgentReadToolCatalog {
    /** 允许向内置模型暴露的只读知识与记忆召回工具枚举集合。 */
    val allowedReadTools: Set<AgentToolName> = setOf(
        AgentToolName.SEARCH_NOTES,
        AgentToolName.QUERY_NOTES,
        AgentToolName.LIST_NOTES,
        AgentToolName.GET_NOTE,
        AgentToolName.GET_BLOCK,
        AgentToolName.GET_BACKLINKS,
        AgentToolName.GET_TAGS,
        AgentToolName.GET_TAG_SCHEMA,
        AgentToolName.GET_WORKSPACE_SCHEMA,
        AgentToolName.GET_SAVED_QUERIES,
        AgentToolName.GET_SAVED_QUERY,
        AgentToolName.RUN_SAVED_QUERY,
        AgentToolName.SUGGEST_TAGS,
        AgentToolName.SUGGEST_PROPERTIES,
        AgentToolName.MEMORY_BOOTSTRAP,
        AgentToolName.MEMORY_RECALL,
    )

    /** 允许向内置模型暴露的 3 个受控写提案工具枚举集合（绝不包含 `DELETE_NOTE` 与 `EXPORT_NOTE`）。 */
    val allowedProposalTools: Set<AgentToolName> = setOf(
        AgentToolName.CREATE_NOTE,
        AgentToolName.PATCH_NOTE_BLOCKS,
        AgentToolName.UPDATE_NOTE_METADATA,
    )

    /** 允许向内置模型（非无痕会话）暴露的记忆直写工具集合。 */
    val allowedDirectMemoryWriteTools: Set<AgentToolName> = setOf(
        AgentToolName.MEMORY_REMEMBER,
        AgentToolName.MEMORY_FORGET,
    )

    /** 仅包含只读知识与记忆召回工具的标准 JSON Schema 定义列表。 */
    val definitions: List<AiToolDefinition> = toToolDefinitions(allowedReadTools)

    /** 包含只读工具与待确认写提案工具的标准 JSON Schema 定义列表。 */
    val allDefinitions: List<AiToolDefinition> = toToolDefinitions(allowedReadTools + allowedProposalTools)

    /** 记忆直写工具的标准 JSON Schema 定义列表。 */
    val directMemoryWriteDefinitions: List<AiToolDefinition> = toToolDefinitions(allowedDirectMemoryWriteTools)

    /**
     * 按工具函数名查找允许内置 Harness 执行的只读工具枚举。
     *
     * @param name 模型返回的工具函数名。
     * @return 匹配到的只读工具枚举；未知或非只读工具返回 `null`。
     */
    fun resolveReadTool(name: String): AgentToolName? = ExternalToolDefinitions.all
        .firstOrNull { definition -> definition.name == name && definition.tool in allowedReadTools }
        ?.tool

    /**
     * 按工具函数名查找允许内置 Harness 预演的写提案工具枚举。
     *
     * @param name 模型返回的工具函数名。
     * @return 匹配到的写提案工具枚举；未知或禁止暴露的工具（如 `delete_note`）返回 `null`。
     */
    fun resolveProposalTool(name: String): AgentToolName? = ExternalToolDefinitions.all
        .firstOrNull { definition -> definition.name == name && definition.tool in allowedProposalTools }
        ?.tool

    /**
     * 按工具函数名查找允许内置 Harness 直接落盘的记忆写工具枚举。
     *
     * @param name 模型返回的工具函数名。
     * @return 匹配到的记忆写工具枚举；否则返回 `null`。
     */
    fun resolveDirectMemoryWriteTool(name: String): AgentToolName? = ExternalToolDefinitions.all
        .firstOrNull { definition -> definition.name == name && definition.tool in allowedDirectMemoryWriteTools }
        ?.tool

    /**
     * 将指定工具集合转换为流式 Provider 适配器可直接消费的标准 JSON Schema 工具定义。
     *
     * @param allowed 允许包含的工具枚举集合。
     * @return 转换后的 [AiToolDefinition] 列表。
     */
    private fun toToolDefinitions(allowed: Set<AgentToolName>): List<AiToolDefinition> = ExternalToolDefinitions.all
        .filter { definition -> definition.tool in allowed }
        .map { definition ->
            AiToolDefinition(
                name = definition.name,
                description = definition.description,
                parametersSchema = buildJsonObject {
                    put("type", JsonPrimitive("object"))
                    put("properties", definition.properties)
                    if (definition.required.isNotEmpty()) {
                        put("required", JsonArray(definition.required.map(::JsonPrimitive)))
                    }
                    put("additionalProperties", JsonPrimitive(false))
                },
            )
        }

    /**
     * 将连续多次知识库与联网工具调用折叠为面向界面的单行摘要标题。
     *
     * @param traces 当前回合累积的工具调用轨迹列表。
     * @return 紧凑中文摘要（含精读篇数、联网步数、段落数及自动跳过的受保护笔记数）。
     */
    fun summarizeTrajectory(traces: List<AgentToolTrace>): String {
        if (traces.isEmpty()) return ""
        val totalReadNotes = traces.sumOf(AgentToolTrace::readNoteCount)
        val totalReadBlocks = traces.sumOf(AgentToolTrace::readBlockCount)
        val totalSkipped = traces.sumOf(AgentToolTrace::skippedProtectedCount)
        val webSteps = traces.count { AgentWebToolCatalog.isWebTool(it.toolName) }
        val running = traces.lastOrNull { it.status == AgentToolTraceStatus.RUNNING }
        if (running != null) {
            return running.summary
        }
        val baseText = when {
            traces.size == 1 && totalSkipped == 0 -> traces.single().summary
            webSteps > 0 && totalReadNotes > 0 ->
                "已执行 ${traces.size} 步（读取 $totalReadNotes 篇笔记 + $webSteps 次联网检索）"
            webSteps == traces.size ->
                "已执行 $webSteps 次联网查询"
            totalReadNotes > 0 && totalReadBlocks > 0 ->
                "已执行 ${traces.size} 步检索并精读 $totalReadNotes 篇笔记 ($totalReadBlocks 个段落)"
            totalReadNotes > 0 ->
                "已执行 ${traces.size} 步检索并读取 $totalReadNotes 篇笔记"
            else ->
                "已执行 ${traces.size} 步知识库查询"
        }
        return if (totalSkipped > 0) {
            "$baseText · 自动跳过 $totalSkipped 篇受策略保护笔记"
        } else {
            baseText
        }
    }

    /**
     * 为工具调用生成面向实时执行过程时间线的友好中文进行中描述（对参数做脱敏裁剪）。
     *
     * @param toolName 模型请求的工具函数名。
     * @param argumentsJson 可选原始参数 JSON 字符串（工具准备阶段可为空）。
     * @return 简洁易懂的中文动作标题。
     */
    fun describeRunningAction(toolName: String, argumentsJson: String? = null): String {
        val parsedObj = argumentsJson?.let { raw ->
            runCatching { com.oruke.tagloom.core.protocol.CanonicalJson.format.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        }
        fun argString(key: String): String? =
            (parsedObj?.get(key) as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }

        return when (toolName) {
            AgentWebToolCatalog.TOOL_WEB_SEARCH -> {
                val query = argString("query")?.take(40)
                if (query != null) "正在联网搜索「$query」…" else "正在准备联网搜索…"
            }
            AgentWebToolCatalog.TOOL_FETCH_WEBPAGE -> {
                val url = argString("url")
                if (url != null) "正在读取网页 ${AgentWebToolCatalog.extractDisplayDomain(url)}…" else "正在准备读取网页…"
            }
            "search_notes" -> {
                val query = argString("query")?.take(32)
                if (query != null) "正在检索笔记「$query」…" else "正在检索工作区笔记…"
            }
            "query_notes" -> "正在按条件筛选工作区笔记…"
            "list_notes" -> "正在浏览工作区笔记列表…"
            "get_note" -> "正在读取目标笔记内容…"
            "get_block" -> "正在读取指定段落内容…"
            "get_backlinks" -> "正在查询笔记反向链接…"
            "get_tags", "get_tag_schema", "get_workspace_schema" -> "正在读取工作区类型与属性结构…"
            "get_saved_queries", "get_saved_query", "run_saved_query" -> "正在执行已保存查询…"
            "suggest_tags", "suggest_properties" -> "正在分析标签与属性建议…"
            "create_note" -> "正在预演新建笔记提案…"
            "patch_note_blocks" -> "正在预演正文局部修改提案…"
            "update_note_metadata" -> "正在预演笔记元数据修改提案…"
            "memory_bootstrap" -> "正在加载核心记忆与记忆目录…"
            "memory_recall" -> {
                val query = argString("query")?.take(32)
                if (query != null) "正在召回记忆「$query」…" else "正在检索长期记忆…"
            }
            "memory_remember" -> {
                val title = argString("title")?.take(32)
                if (title != null) "正在保存记忆「$title」…" else "正在写入长期记忆…"
            }
            "memory_forget" -> "正在标记过时记忆…"
            else -> "正在执行工具 $toolName…"
        }
    }
}

package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.agent.AgentNotePolicyGate
import com.oruke.tagloom.core.agent.AgentPrincipal
import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.ai.AgentAutoWriteOutcome
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentHarnessWorkspacePort
import com.oruke.tagloom.core.ai.AgentProposalToolOutcome
import com.oruke.tagloom.core.ai.AgentRawSourceCandidate
import com.oruke.tagloom.core.ai.AgentReadToolCatalog
import com.oruke.tagloom.core.ai.AgentReadToolExecutionOutcome
import com.oruke.tagloom.core.ai.AgentResolvedContextPayload
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AiContextBudget
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.external.ExternalCallException
import com.oruke.tagloom.core.external.ExternalToolArguments
import com.oruke.tagloom.core.index.PropertyIndexFilter
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.SavedQuery
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 将内置 [com.oruke.tagloom.core.ai.AgentHarness] 桥接至当前已解锁 `DesktopWorkspaceSession` 的进程内检索、记忆直写与提案预演端口。
 *
 * @param session 当前已解锁的本地工作区会话。
 * @param onMutation 内置 Agent 直接落盘记忆后触发的无明文 UI 刷新通知。
 */
internal class DesktopAgentHarnessWorkspaceAdapter(
    private val session: DesktopWorkspaceSession,
    private val onMutation: () -> Unit = {},
) : AgentHarnessWorkspacePort {
    /** 内置检索范围与 `@` 引用解析器。 */
    private val contextResolver = DesktopAgentHarnessContextResolver(session)
    /** 细粒度写提案预演构建器。 */
    private val proposalPreviewBuilder = DesktopAgentProposalPreviewBuilder(session, contextResolver)
    /** 内置 Agent 共享的身份边界（默认覆盖工作区 ALLOW 范围，仍受 `AiAccessPolicy` 硬约束）。 */
    private val builtinPrincipal = AgentPrincipal(
        principalId = "tagloom-builtin-agent",
        scopes = com.oruke.tagloom.core.agent.AgentPermissionScope.entries.toSet(),
        trustedDirectWrite = true,
    )

    /**
     * 解析作曲框挂载的 `@` 引用并按单轮上下文预算裁剪。
     */
    override suspend fun resolveExplicitContext(
        refs: List<AgentContextRef>,
        budget: AiContextBudget,
    ): AgentResolvedContextPayload = session.sessionMutex.withLock {
        session.requireOpen()
        contextResolver.resolveLocked(refs, budget)
    }

    /**
     * 解析当前编辑器正在查看的笔记轻量定位提示（仅元数据与标题大纲，严禁塞入整篇正文）。
     */
    override suspend fun resolveCurrentOpenNoteHint(noteId: ObjectId): String? = session.sessionMutex.withLock {
        session.requireOpen()
        contextResolver.resolveCurrentOpenNoteHintLocked(noteId)
    }

    /**
     * 执行内置长文渐进式只读工具（`get_note_outline`、`search_in_note`）。
     */
    override suspend fun executeBuiltinReadTool(
        callId: String,
        toolName: String,
        argumentsJson: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
        maxResultCharacters: Int,
    ): AgentReadToolExecutionOutcome = session.sessionMutex.withLock {
        session.requireOpen()
        val args = runCatching {
            CanonicalJson.format.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject
        }.getOrElse {
            return@withLock errorOutcome(callId, toolName, "invalid_arguments", "工具参数 JSON 格式无效")
        }
        try {
            val policyResolver = session.loadAiAccessPolicyResolver()
            val activeNotes = session.loadActiveNotes().filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.id) }
            val notesById = activeNotes.associateBy { it.id }
            val scopeCtx = contextResolver.buildScopedReadContextLocked(retrievalScope, activeRefs, activeNotes, policyResolver)
            val target = contextResolver.resolveAuthorizedDirectNote(args, notesById, policyResolver, retrievalScope, scopeCtx)
            when (toolName) {
                AgentReadToolCatalog.TOOL_GET_NOTE_OUTLINE -> {
                    val outline = DesktopAgentCompactReader.buildOutline(target, policyResolver.tags)
                    AgentReadToolExecutionOutcome(
                        resultJson = clipJson(outline.payload, maxResultCharacters),
                        sources = outline.sources,
                        trace = AgentToolTrace(
                            callId = callId,
                            toolName = toolName,
                            summary = "读取「${target.snapshot.payload.title}」大纲 (${outline.headingCount} 个标题 / ${outline.totalBlocks} 段)",
                            readNoteCount = 1,
                        ),
                    )
                }
                AgentReadToolCatalog.TOOL_SEARCH_IN_NOTE -> {
                    val query = ExternalToolArguments.string(args, "query", true)!!
                    val contextBlocks = ExternalToolArguments.integer(args, "contextBlocks", 2, 0..10)
                    val found = DesktopAgentCompactReader.searchInNote(
                        stored = target,
                        query = query,
                        contextBlocks = contextBlocks,
                        maxContentChars = (maxResultCharacters - 800).coerceAtLeast(1_500),
                    )
                    AgentReadToolExecutionOutcome(
                        resultJson = clipJson(found.payload, maxResultCharacters),
                        sources = found.sources,
                        trace = AgentToolTrace(
                            callId = callId,
                            toolName = toolName,
                            summary = "在「${target.snapshot.payload.title}」中搜索「${query.take(24)}」命中 ${found.matchCount} 段",
                            readNoteCount = 1,
                            readBlockCount = found.matchCount,
                        ),
                    )
                }
                else -> errorOutcome(callId, toolName, "tool_unavailable", "未知内置阅读工具 $toolName")
            }
        } catch (err: ExternalCallException) {
            val skipped = if (err.code.contains("ai_access_policy")) 1 else 0
            errorOutcome(callId, toolName, err.code, "拒绝访问 (${err.code})", skipped)
        }
    }

    /**
     * 在 `AUTO_APPLY` 模式下校验并立即原子落盘普通笔记写入，同时生成单步可撤销记录。
     */
    override suspend fun executeAutoApplyWrite(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        assistantMessageId: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
    ): AgentAutoWriteOutcome = session.sessionMutex.withLock {
        session.requireOpen()
        DesktopAgentAutoApplyService(session, contextResolver, onMutation).executeAutoApplyLocked(
            callId = callId,
            tool = tool,
            argumentsJson = argumentsJson,
            assistantMessageId = assistantMessageId,
            retrievalScope = retrievalScope,
            activeRefs = activeRefs,
        )
    }

    /**
     * 自动加载当前工作区所有有效 `ALLOW` 核心常驻记忆，供内置 `AgentHarness` 新会话冷启动注入。
     */
    override suspend fun loadCoreMemoriesPromptContext(
        maxCharacters: Int,
    ): AgentResolvedContextPayload = session.sessionMutex.withLock {
        session.requireOpen()
        DesktopMemoryQueryService(session, builtinPrincipal).loadCoreMemoriesForHarness(maxCharacters)
    }

    /**
     * 在受控门禁下直接执行内置 Agent 的记忆写入或软失效工具，不经 Diff 卡片阻塞。
     */
    override suspend fun executeDirectMemoryWrite(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        maxResultCharacters: Int,
    ): AgentReadToolExecutionOutcome = session.sessionMutex.withLock {
        session.requireOpen()
        val args = runCatching {
            CanonicalJson.format.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject
        }.getOrElse {
            return@withLock errorOutcome(callId, tool.wireName(), "invalid_arguments", "记忆参数 JSON 格式无效")
        }
        try {
            val request = com.oruke.tagloom.core.external.ExternalToolRequestFactory.create(tool, args, callId)
            val writer = DesktopMemoryWriteService(session, builtinPrincipal, isOwnerDirectCall = true)
            val plan = writer.plan(request, defaultSourceAgent = "tagloom-builtin")
            val resultJsonObj = writer.execute(plan, successAuditEvent = null)
            onMutation()
            val noteId = ObjectId(plan.noteId.value)
            val title = plan.note.title
            val actionLabel = when (plan.action) {
                "created" -> "已记入新记忆「$title」"
                "updated" -> "已更新记忆「$title」"
                "superseded" -> "已写入新记忆「$title」并标记旧记忆为已取代"
                "forgotten" -> "已标记记忆「$title」为过时/失效"
                else -> "已更新长期记忆「$title」"
            }
            val revText = (resultJsonObj["revision"] as? JsonPrimitive)?.content.orEmpty()
            AgentReadToolExecutionOutcome(
                resultJson = clipJson(resultJsonObj, maxResultCharacters),
                sources = listOf(AgentRawSourceCandidate(noteId, title, null, revText, title)),
                trace = AgentToolTrace(
                    callId = callId,
                    toolName = tool.wireName(),
                    summary = actionLabel,
                    readNoteCount = 1,
                ),
            )
        } catch (err: ExternalCallException) {
            errorOutcome(callId, tool.wireName(), err.code, "记忆写入被拦截 (${err.code})")
        }
    }

    /**
     * 在受控范围、`AiAccessPolicy` 与 Schema 门禁下预演内置写工具并生成待确认 Diff 提案。
     */
    override suspend fun prepareWriteProposal(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        assistantMessageId: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
    ): AgentProposalToolOutcome = session.sessionMutex.withLock {
        session.requireOpen()
        proposalPreviewBuilder.prepareWriteProposalLocked(
            callId = callId,
            tool = tool,
            argumentsJson = argumentsJson,
            assistantMessageId = assistantMessageId,
            retrievalScope = retrievalScope,
            activeRefs = activeRefs,
        )
    }

    /**
     * 在当前检索暴露范围与 `AiAccessPolicy` 分页前门禁下执行单步只读工具调用。
     */
    override suspend fun executeReadTool(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
        maxResultCharacters: Int,
    ): AgentReadToolExecutionOutcome = session.sessionMutex.withLock {
        session.requireOpen()
        val args = runCatching {
            CanonicalJson.format.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject
        }.getOrElse {
            return@withLock errorOutcome(callId, tool.wireName(), "invalid_arguments", "工具参数 JSON 格式无效")
        }
        try {
            dispatchToolLocked(callId, tool, args, retrievalScope, activeRefs, maxResultCharacters)
        } catch (err: ExternalCallException) {
            val skipped = if (err.code.contains("ai_access_policy")) 1 else 0
            errorOutcome(callId, tool.wireName(), err.code, "拒绝访问 (${err.code})", skipped)
        }
    }

    /**
     * 在持有会话互斥锁的前提下分发并执行已校验的只读工具。
     */
    private suspend fun dispatchToolLocked(
        callId: String,
        tool: AgentToolName,
        args: JsonObject,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
        maxResultCharacters: Int,
    ): AgentReadToolExecutionOutcome {
        val policyResolver = session.loadAiAccessPolicyResolver()
        val activeNotes = session.loadActiveNotes()
            .filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.id) }
        val notesById = activeNotes.associateBy { it.id }
        val scopeCtx = contextResolver.buildScopedReadContextLocked(retrievalScope, activeRefs, activeNotes, policyResolver)
        // 仅由列表/搜索类工具按需解析 1..50 分页上限，避免提前拦截 `get_note(limit=1..200)` 的长文分页读取。
        fun listLimit(): Int = ExternalToolArguments.integer(args, "limit", 20, 1..50)
        val offset = ExternalToolArguments.integer(args, "offset", 0, 0..1_000_000)
        val schema = DesktopAgentSchemaService(session, AgentPrincipal("builtin-agent-harness", emptySet()))

        return when (tool) {
            AgentToolName.GET_NOTE -> {
                val target = contextResolver.resolveAuthorizedDirectNote(args, notesById, policyResolver, retrievalScope, scopeCtx)
                val format = ExternalToolArguments.string(args, "format")?.trim()?.lowercase() ?: "compact"
                if (format != "compact" && format != "blocks") {
                    throw ExternalCallException("invalid_arguments")
                }
                val noteOffset = ExternalToolArguments.integer(args, "offset", 0, 0..1_000_000)
                val noteLimit = ExternalToolArguments.integer(
                    args,
                    "limit",
                    DesktopAgentCompactReader.DEFAULT_PAGE_LIMIT,
                    1..DesktopAgentCompactReader.MAX_PAGE_LIMIT,
                )
                val page = if (format == "blocks") {
                    DesktopAgentCompactReader.readPaginatedBlocks(
                        stored = target,
                        tagsById = policyResolver.tags,
                        offset = noteOffset,
                        limit = noteLimit,
                        maxContentChars = (maxResultCharacters - 1_200).coerceAtLeast(2_000),
                    )
                } else {
                    DesktopAgentCompactReader.readPaginated(
                        stored = target,
                        tagsById = policyResolver.tags,
                        offset = noteOffset,
                        limit = noteLimit,
                        maxContentChars = (maxResultCharacters - 1_200).coerceAtLeast(2_000),
                    )
                }
                val rangeLabel = if (page.totalBlocks == 0) {
                    "空正文"
                } else {
                    "第 ${noteOffset + 1}..${noteOffset + page.returnedBlocks} / ${page.totalBlocks} 段"
                }
                val formatTag = if (format == "blocks") " · 原生块 JSON" else ""
                AgentReadToolExecutionOutcome(
                    resultJson = clipJson(page.payload, maxResultCharacters),
                    sources = page.sources,
                    trace = AgentToolTrace(
                        callId = callId,
                        toolName = tool.wireName(),
                        summary = "分页精读「${target.snapshot.payload.title}」（$rangeLabel$formatTag）",
                        readNoteCount = 1,
                        readBlockCount = page.returnedBlocks,
                    ),
                )
            }
            AgentToolName.GET_BLOCK -> {
                val target = contextResolver.resolveAuthorizedDirectNote(args, notesById, policyResolver, retrievalScope, scopeCtx)
                val blockIdText = ExternalToolArguments.string(args, "blockId", true)!!
                val block = target.snapshot.payload.blocks.singleOrNull { it.id.value == blockIdText && !it.deleted }
                    ?: throw ExternalCallException("not_found")
                val rev = target.snapshot.header.revision.externalText()
                val excerpt = block.extractPlainText().orEmpty().ifBlank { target.snapshot.payload.title }
                val payload = buildJsonObject {
                    put("noteId", target.id.value)
                    put("revision", rev)
                    put("block", CanonicalJson.format.encodeToJsonElement(Block.serializer(), block))
                }
                AgentReadToolExecutionOutcome(
                    resultJson = clipJson(payload, maxResultCharacters),
                    sources = listOf(AgentRawSourceCandidate(target.id, target.snapshot.payload.title, block.id, rev, excerpt)),
                    trace = AgentToolTrace(
                        callId = callId,
                        toolName = tool.wireName(),
                        summary = "读取笔记「${target.snapshot.payload.title}」指定段落",
                        readNoteCount = 1,
                        readBlockCount = 1,
                    ),
                )
            }
            AgentToolName.SEARCH_NOTES, AgentToolName.QUERY_NOTES ->
                executeIndexSearchTool(callId, tool.wireName(), args, listLimit(), offset, scopeCtx, notesById, maxResultCharacters)
            AgentToolName.RUN_SAVED_QUERY -> {
                val queryId = ExternalToolArguments.string(args, "queryId", true)!!
                val saved = session.savedQueryLoader.load(session.unlocked)
                    .singleOrNull { it.header.objectId.value == queryId }
                    ?: throw ExternalCallException("not_found")
                executeIndexSearchTool(
                    callId, tool.wireName(), savedQueryToSearchArgs(saved.payload), listLimit(), offset,
                    scopeCtx, notesById, maxResultCharacters,
                    customLabel = "执行保存查询「${saved.payload.name}」",
                )
            }
            AgentToolName.LIST_NOTES -> {
                val pageLimit = listLimit()
                var skippedProtected = 0
                val discoverable = activeNotes.filter { stored ->
                    if (scopeCtx.discoverableAllowList != null && stored.id !in scopeCtx.discoverableAllowList) {
                        return@filter false
                    }
                    val policy = policyResolver.resolveEffectiveNotePolicy(stored.snapshot.payload)
                    val allowed = if (stored.id in scopeCtx.explicitlyCitedNoteIds) {
                        policy != AiAccessPolicy.LOCKED
                    } else {
                        AgentNotePolicyGate.canDiscover(policy)
                    }
                    if (!allowed) skippedProtected += 1
                    allowed
                }.sortedBy { it.id.value }
                val page = externalPage(discoverable.map { externalNoteJson(it, includeContent = false) }, pageLimit, offset)
                AgentReadToolExecutionOutcome(
                    resultJson = clipJson(page, maxResultCharacters),
                    sources = emptyList(),
                    trace = AgentToolTrace(
                        callId = callId,
                        toolName = tool.wireName(),
                        summary = "列出可读笔记目录 (${discoverable.size.coerceAtMost(pageLimit)} 篇)",
                        readNoteCount = discoverable.size.coerceAtMost(pageLimit),
                        skippedProtectedCount = skippedProtected,
                    ),
                )
            }
            AgentToolName.GET_BACKLINKS -> {
                val pageLimit = listLimit()
                val target = contextResolver.resolveAuthorizedDirectNote(args, notesById, policyResolver, retrievalScope, scopeCtx)
                val blockFilter = ExternalToolArguments.string(args, "blockId")?.let(::BlockId)
                val allBacklinks = session.projection.index.backlinks(target.id, blockFilter, setOf(AiAccessPolicy.ALLOW))
                    .filter { hit ->
                        !SystemDatabaseDefinitions.isProtectedSystemPage(hit.sourceNoteId) &&
                            (scopeCtx.discoverableAllowList == null || hit.sourceNoteId in scopeCtx.discoverableAllowList)
                    }
                val unfilteredCount = session.projection.index.backlinks(target.id, blockFilter, AiAccessPolicy.entries.toSet())
                    .count { hit ->
                        !SystemDatabaseDefinitions.isProtectedSystemPage(hit.sourceNoteId) &&
                            (scopeCtx.discoverableAllowList == null || hit.sourceNoteId in scopeCtx.discoverableAllowList)
                    }
                val page = externalPage(
                    allBacklinks.map { hit ->
                        buildJsonObject {
                            put("noteId", hit.sourceNoteId.value)
                            put("title", hit.sourceTitle)
                            put("sourceBlockId", hit.sourceBlockId?.value?.let(::JsonPrimitive) ?: JsonNull)
                            put("targetBlockId", hit.targetBlockId?.value?.let(::JsonPrimitive) ?: JsonNull)
                            put("linkType", hit.linkType)
                        }
                    },
                    pageLimit,
                    offset,
                )
                AgentReadToolExecutionOutcome(
                    resultJson = clipJson(page, maxResultCharacters),
                    sources = emptyList(),
                    trace = AgentToolTrace(
                        callId = callId,
                        toolName = tool.wireName(),
                        summary = "查询「${target.snapshot.payload.title}」反向链接 (${allBacklinks.size} 条)",
                        skippedProtectedCount = (unfilteredCount - allBacklinks.size).coerceAtLeast(0),
                    ),
                )
            }
            AgentToolName.GET_TAGS -> {
                val page = externalPage(
                    schema.visibleSchema().tags.map { CanonicalJson.format.encodeToJsonElement(TagDefinition.serializer(), it.payload) },
                    listLimit(),
                    offset,
                )
                AgentReadToolExecutionOutcome(clipJson(page, maxResultCharacters), emptyList(), AgentToolTrace(callId, tool.wireName(), "读取笔记类型目录"))
            }
            AgentToolName.GET_TAG_SCHEMA -> {
                val tagId = TagId(ExternalToolArguments.string(args, "tagId", true)!!)
                AgentReadToolExecutionOutcome(clipJson(schema.tagSchema(tagId), maxResultCharacters), emptyList(), AgentToolTrace(callId, tool.wireName(), "读取笔记类型结构定义"))
            }
            AgentToolName.GET_WORKSPACE_SCHEMA ->
                AgentReadToolExecutionOutcome(clipJson(schema.schemaJson(), maxResultCharacters), emptyList(), AgentToolTrace(callId, tool.wireName(), "读取工作区类型与属性目录"))
            AgentToolName.GET_SAVED_QUERIES -> {
                val queries = session.savedQueryLoader.load(session.unlocked).map {
                    buildJsonObject {
                        put("queryId", it.header.objectId.value)
                        put("query", CanonicalJson.format.encodeToJsonElement(SavedQuery.serializer(), it.payload))
                    }
                }
                AgentReadToolExecutionOutcome(clipJson(externalPage(queries, listLimit(), offset), maxResultCharacters), emptyList(), AgentToolTrace(callId, tool.wireName(), "读取已保存查询列表"))
            }
            AgentToolName.GET_SAVED_QUERY -> {
                val queryId = ExternalToolArguments.string(args, "queryId", true)!!
                val saved = session.savedQueryLoader.load(session.unlocked)
                    .singleOrNull { it.header.objectId.value == queryId }
                    ?: throw ExternalCallException("not_found")
                val json = buildJsonObject {
                    put("queryId", saved.header.objectId.value)
                    put("query", CanonicalJson.format.encodeToJsonElement(SavedQuery.serializer(), saved.payload))
                }
                AgentReadToolExecutionOutcome(clipJson(json, maxResultCharacters), emptyList(), AgentToolTrace(callId, tool.wireName(), "读取保存查询「${saved.payload.name}」定义"))
            }
            AgentToolName.SUGGEST_TAGS -> {
                val target = ExternalToolArguments.string(args, "noteId")?.let {
                    contextResolver.resolveAuthorizedDirectNote(args, notesById, policyResolver, retrievalScope, scopeCtx)
                }
                val text = ExternalToolArguments.string(args, "text") ?: target?.snapshot?.payload?.title.orEmpty()
                val matched = schema.visibleSchema().tags.map { it.payload }.filter {
                    text.isBlank() || it.name.contains(text, true) || text.contains(it.name, true)
                }
                val page = externalPage(matched.map { CanonicalJson.format.encodeToJsonElement(TagDefinition.serializer(), it) }, listLimit(), offset)
                AgentReadToolExecutionOutcome(clipJson(page, maxResultCharacters), emptyList(), AgentToolTrace(callId, tool.wireName(), "匹配候选笔记类型"))
            }
            AgentToolName.SUGGEST_PROPERTIES -> {
                val target = contextResolver.resolveAuthorizedDirectNote(args, notesById, policyResolver, retrievalScope, scopeCtx)
                AgentReadToolExecutionOutcome(
                    clipJson(schema.effectiveProperties(target.snapshot.payload), maxResultCharacters),
                    emptyList(),
                    AgentToolTrace(callId, tool.wireName(), "分析笔记「${target.snapshot.payload.title}」有效属性"),
                )
            }
            AgentToolName.MEMORY_BOOTSTRAP -> {
                val (json, sources) = DesktopMemoryQueryService(session, builtinPrincipal).bootstrap(args)
                AgentReadToolExecutionOutcome(
                    clipJson(json, maxResultCharacters),
                    sources,
                    AgentToolTrace(callId, tool.wireName(), "加载长期核心记忆与目录 (${sources.size} 条)", readNoteCount = sources.size),
                )
            }
            AgentToolName.MEMORY_RECALL -> {
                val queryText = ExternalToolArguments.string(args, "query").orEmpty()
                val vectorHits = session.searchSemanticVectorsOrEmpty(queryText)
                val (json, sources) = DesktopMemoryQueryService(session, builtinPrincipal).recall(args, vectorHits)
                AgentReadToolExecutionOutcome(
                    clipJson(json, maxResultCharacters),
                    sources,
                    AgentToolTrace(callId, tool.wireName(), "召回长期记忆「${queryText.take(24)}」(${sources.size} 条)", readNoteCount = sources.size),
                )
            }
            else -> throw ExternalCallException("tool_unavailable")
        }
    }

    /**
     * 执行派生索引搜索并统计因 `AiAccessPolicy` 在分页前自动跳过的受保护笔记数量。
     */
    private suspend fun executeIndexSearchTool(
        callId: String,
        toolName: String,
        args: JsonObject,
        limit: Int,
        offset: Int,
        scopeCtx: ScopedReadContext,
        notesById: Map<ObjectId, DesktopStoredNote>,
        maxResultCharacters: Int,
        customLabel: String? = null,
    ): AgentReadToolExecutionOutcome {
        if (scopeCtx.discoverableAllowList != null && scopeCtx.discoverableAllowList.isEmpty()) {
            val emptyPage = buildJsonObject {
                put("items", JsonArray(emptyList()))
                put("hasMore", false)
                put("nextOffset", JsonNull)
            }
            return AgentReadToolExecutionOutcome(
                clipJson(emptyPage, maxResultCharacters),
                emptyList(),
                AgentToolTrace(callId, toolName, customLabel ?: "在限定范围内检索笔记 (0 篇)"),
            )
        }
        val properties = ExternalToolArguments.optionalJsonObject(args, "properties").orEmpty()
        val queryText = ExternalToolArguments.string(args, "query")
            ?: ExternalToolArguments.string(args, "text").orEmpty()
        val query = SearchIndexQuery(
            text = queryText,
            tagIds = ExternalToolArguments.strings(args, "tagIds", 10).map(::TagId).toSet(),
            propertyFilters = properties.map { (id, value) ->
                PropertyIndexFilter(
                    PropertyId(ExternalToolArguments.opaque(id)),
                    CanonicalJson.encodeToString(JsonElement.serializer(), value),
                )
            },
            limit = limit + 1,
            offset = offset,
            allowedNoteIds = scopeCtx.discoverableAllowList,
            // CITED_ONLY 已通过 allowedNoteIds 收敛到当前打开/显式引用的非 LOCKED 笔记，仅严格排除 LOCKED；
            // ALL_NOTES 全库检索继续仅自动发现 ALLOW 笔记。
            allowedAiPolicies = if (scopeCtx.discoverableAllowList != null) {
                setOf(AiAccessPolicy.ALLOW, AiAccessPolicy.REFERENCE_ONLY)
            } else {
                setOf(AiAccessPolicy.ALLOW)
            },
        )
        val rawHits = session.projection.index.search(query)
            .filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.noteId) }
        val skipped = session.projection.index.countExcludedByPolicy(query)
        val pageHits = rawHits.take(limit)
        val sources = pageHits.mapNotNull { hit ->
            val stored = notesById[hit.noteId] ?: return@mapNotNull null
            AgentRawSourceCandidate(hit.noteId, hit.title, null, stored.snapshot.header.revision.externalText(), hit.snippet.ifBlank { hit.title })
        }
        val json = buildJsonObject {
            put("items", JsonArray(pageHits.map { hit -> buildJsonObject {
                put("noteId", hit.noteId.value); put("title", hit.title); put("snippet", hit.snippet)
                put("updatedAt", hit.updatedAt); put("score", hit.score?.let(::JsonPrimitive) ?: JsonNull)
            } }))
            put("hasMore", rawHits.size > limit)
            put("nextOffset", if (rawHits.size > limit) JsonPrimitive(offset + limit) else JsonNull)
        }
        val label = customLabel ?: if (queryText.isNotBlank()) "检索关键词「$queryText」(${pageHits.size} 篇)"
        else "按条件筛选笔记 (${pageHits.size} 篇)"
        return AgentReadToolExecutionOutcome(
            clipJson(json, maxResultCharacters),
            sources,
            AgentToolTrace(callId, toolName, label, readNoteCount = pageHits.size, skippedProtectedCount = skipped),
        )
    }

    /** 将 `SavedQuery` 转为统一索引检索参数对象。 */
    private fun savedQueryToSearchArgs(saved: SavedQuery): JsonObject = buildJsonObject {
        put("text", saved.text)
        put("tagIds", JsonArray(saved.tagIds.map { JsonPrimitive(it.value) }))
        put("properties", JsonObject(saved.propertyFilters.associate {
            it.propertyId.value to CanonicalJson.format.parseToJsonElement(it.canonicalValue)
        }))
    }

    /** 对超长 JSON 响应执行安全截断保护。 */
    private fun clipJson(element: JsonElement, maxCharacters: Int): String {
        val raw = CanonicalJson.encodeToString(JsonElement.serializer(), element)
        if (raw.length <= maxCharacters) return raw
        return CanonicalJson.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("truncated", true)
                put("preview", raw.take((maxCharacters - 64).coerceAtLeast(128)))
            },
        )
    }

    /** 构造结构化工具失败结果。 */
    private fun errorOutcome(callId: String, toolName: String, errorCode: String, summary: String, skippedProtectedCount: Int = 0) =
        AgentReadToolExecutionOutcome(
            resultJson = """{"error":"$errorCode"}""",
            sources = emptyList(),
            trace = AgentToolTrace(callId, toolName, summary, skippedProtectedCount = skippedProtectedCount, succeeded = false),
        )

    /** 将工具枚举映射为稳定 snake_case 名称。 */
    private fun AgentToolName.wireName(): String = name.lowercase()
}

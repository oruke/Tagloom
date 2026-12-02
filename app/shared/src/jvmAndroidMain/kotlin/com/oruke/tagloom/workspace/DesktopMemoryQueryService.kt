package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.agent.AgentNotePolicyGate
import com.oruke.tagloom.core.agent.AgentPrincipal
import com.oruke.tagloom.core.ai.AgentRawSourceCandidate
import com.oruke.tagloom.core.ai.AgentResolvedContextPayload
import com.oruke.tagloom.core.external.ExternalCallException
import com.oruke.tagloom.core.external.ExternalToolArguments
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.core.vector.HybridSearchService
import com.oruke.tagloom.core.vector.VectorSearchHit
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 描述一条已完成字段抽取与隐私过滤的活动记忆快照。
 */
internal data class ResolvedMemoryItem(
    /** 底层已确认笔记快照。 */
    val stored: DesktopStoredNote,
    /** 记忆层级选项 ID（`core` / `regular` / `ephemeral`）。 */
    val tier: String,
    /** 记忆分类选项 ID。 */
    val category: String,
    /** 记忆作用域选项 ID。 */
    val scope: String,
    /** 记忆状态选项 ID（`active` / `outdated` / `superseded`）。 */
    val status: String,
    /** 重要度选项 ID（`high` / `medium` / `low`）。 */
    val importance: String,
    /** 可选稳定记忆键。 */
    val memoryKey: String?,
    /** 可选来源 Agent 标识。 */
    val sourceAgent: String?,
    /** 抽取后的纯文本正文摘要。 */
    val plainText: String,
)

/**
 * 描述本地确定性重复检测识别出的疑似相近记忆条目。
 */
internal data class DuplicateMemoryHint(
    /** 疑似重复记忆的笔记 ID。 */
    val noteId: ObjectId,
    /** 疑似重复记忆标题。 */
    val title: String,
    /** 疑似重复记忆稳定键（如有）。 */
    val memoryKey: String?,
    /** 作用域选项 ID。 */
    val scope: String,
    /** 综合相似度得分（`0.0..1.0`）。 */
    val similarity: Double,
)

/**
 * 面向外部 MCP/CLI 与内置 `AgentHarness` 提供统一的记忆冷启动、混合召回、核心注入与本地去重查询。
 *
 * 所有发现和召回均强制先执行 `AiAccessPolicy == ALLOW`、受保护系统页排除、`allowedNoteIds` 与 `allowedScopes` 过滤。
 */
internal class DesktopMemoryQueryService(
    /** 当前已解锁工作区会话（调用方须持有会话锁）。 */
    private val session: DesktopWorkspaceSession,
    /** 当前调用身份与权限边界。 */
    private val principal: AgentPrincipal,
) {
    /**
     * 执行 `memory_bootstrap`：一次加载全部有效核心常驻记忆、指定作用域的高优记忆摘要及精简记忆目录。
     *
     * @param args 协议参数（`scope` / `maxCoreItems` / `maxScopeSummaryItems` / `includeCatalog`）。
     * @return 结构化冷启动 JSON 与真实读取到的来源候选列表。
     */
    suspend fun bootstrap(args: JsonObject): Pair<JsonObject, List<AgentRawSourceCandidate>> {
        val rawScope = ExternalToolArguments.string(args, "scope")
        val requestedScope = rawScope?.let { MemoryNoteSchemas.normalizeScopeOption(it).first }
        if (requestedScope != null && !isScopeAllowed(requestedScope)) {
            throw ExternalCallException("authorization_denied")
        }
        val maxCoreItems = ExternalToolArguments.integer(args, "maxCoreItems", 20, 1..50)
        val maxScopeSummaryItems = ExternalToolArguments.integer(args, "maxScopeSummaryItems", 15, 0..50)
        val includeCatalog = booleanArg(args, "includeCatalog", default = true)

        val activeMemories = loadDiscoverableMemories(includeInactive = false)
        val coreMemories = activeMemories
            .filter { it.tier == MemoryNoteSchemas.TIER_CORE }
            .sortedWith(memoryPriorityComparator(requestedScope))
            .take(maxCoreItems)

        val scopedMemories = if (maxScopeSummaryItems > 0) {
            activeMemories
                .filter { it.tier != MemoryNoteSchemas.TIER_CORE }
                .filter { requestedScope == null || it.scope == requestedScope || it.scope == MemoryNoteSchemas.SCOPE_GLOBAL }
                .sortedWith(memoryPriorityComparator(requestedScope))
                .take(maxScopeSummaryItems)
        } else {
            emptyList()
        }

        val catalogEntries = if (includeCatalog) {
            activeMemories
                .sortedWith(memoryPriorityComparator(requestedScope))
                .take(100)
                .map { item ->
                    buildJsonObject {
                        put("noteId", item.stored.id.value)
                        put("title", item.stored.snapshot.payload.title)
                        put("tier", item.tier)
                        put("category", item.category)
                        put("scope", item.scope)
                        put("importance", item.importance)
                        put("memoryKey", item.memoryKey?.let(::JsonPrimitive) ?: JsonNull)
                        put("updatedAt", item.stored.snapshot.header.updatedAt)
                    }
                }
        } else {
            emptyList()
        }

        val sources = (coreMemories + scopedMemories).distinctBy { it.stored.id }.map(::toSourceCandidate)
        recordAccessStatsSafely((coreMemories + scopedMemories).map { it.stored.id })
        val payload = buildJsonObject {
            put("requestedScope", requestedScope?.let(::JsonPrimitive) ?: JsonNull)
            put("totalActiveMemories", activeMemories.size)
            put("coreMemories", JsonArray(coreMemories.map { toMemoryJson(it, includeFullContent = true) }))
            put("scopeHighlights", JsonArray(scopedMemories.map { toMemoryJson(it, includeFullContent = false) }))
            put("catalog", JsonArray(catalogEntries))
        }
        return payload to sources
    }

    /**
     * 执行 `memory_recall`：按关键词、结构化属性、作用域权重与可选语义向量召回记忆（可选联查普通 `ALLOW` 笔记）。
     *
     * @param args 协议参数。
     * @param vectorHits 可选外部传入的 Block 级语义向量命中（未配置 Embedding 时为空列表）。
     * @return 结构化召回结果 JSON 与来源候选列表。
     */
    suspend fun recall(
        args: JsonObject,
        vectorHits: List<VectorSearchHit> = emptyList(),
    ): Pair<JsonObject, List<AgentRawSourceCandidate>> {
        val queryText = ExternalToolArguments.string(args, "query", true)!!.trim()
        if (queryText.isEmpty()) throw ExternalCallException("invalid_arguments")
        val rawScope = ExternalToolArguments.string(args, "scope")
        val requestedScope = rawScope?.let { MemoryNoteSchemas.normalizeScopeOption(it).first }
        if (requestedScope != null && !isScopeAllowed(requestedScope)) {
            throw ExternalCallException("authorization_denied")
        }
        val categoryFilter = ExternalToolArguments.string(args, "category")?.lowercase()?.also {
            if (it !in MemoryNoteSchemas.VALID_CATEGORIES) throw ExternalCallException("invalid_arguments")
        }
        val tierFilters = ExternalToolArguments.strings(args, "tiers", 3).map(String::lowercase).toSet().also { tiers ->
            if (tiers.any { it !in MemoryNoteSchemas.VALID_TIERS }) throw ExternalCallException("invalid_arguments")
        }
        val includeInactive = booleanArg(args, "includeInactive", default = false)
        val includeNotes = booleanArg(args, "includeNotes", default = false)
        val limit = ExternalToolArguments.integer(args, "limit", 10, 1..50)

        val memories = loadDiscoverableMemories(includeInactive = includeInactive)
            .filter { item ->
                (categoryFilter == null || item.category == categoryFilter) &&
                    (tierFilters.isEmpty() || item.tier in tierFilters)
            }
        val memoriesById = memories.associateBy { it.stored.id }

        // 步骤 1：运行加密 SQLite 派生索引 FTS5 检索与多词松弛本地打分。
        val ftsHits = session.projection.index.search(
            SearchIndexQuery(
                text = queryText,
                limit = 80,
                offset = 0,
                allowedNoteIds = principal.allowedNoteIds,
                allowedAiPolicies = setOf(AiAccessPolicy.ALLOW),
            ),
        ).filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.noteId) }

        val allowedIds = principal.allowedNoteIds
        val allowedVectorHits = vectorHits.filter { hit ->
            !SystemDatabaseDefinitions.isProtectedSystemPage(hit.noteId) &&
                (allowedIds == null || hit.noteId in allowedIds)
        }
        val hybridRankByNote: Map<ObjectId, Double> = if (allowedVectorHits.isNotEmpty()) {
            HybridSearchService.merge(
                keywordHits = ftsHits,
                vectorHits = allowedVectorHits,
                limit = 100,
            ).associate { it.noteId to it.combinedScore }
        } else {
            emptyMap()
        }
        val vectorSimilarityByNote: Map<ObjectId, Double> = allowedVectorHits
            .groupBy { it.noteId }
            .mapValues { (_, hits) -> hits.maxOf { it.similarity.coerceIn(0.0, 1.0) } }
        val ftsRankByNote: Map<ObjectId, Int> = ftsHits
            .mapIndexed { index, hit -> hit.noteId to (index + 1) }
            .toMap()

        val queryTokens = tokenizeQuery(queryText)
        val scoredMemories = memories.mapNotNull { item ->
            val lexical = computeLexicalOverlap(queryText, queryTokens, item.stored.snapshot.payload.title, item.plainText, item.memoryKey)
            val ftsBoost = ftsRankByNote[item.stored.id]?.let { rank -> 1.0 / (10.0 + rank) } ?: 0.0
            val vectorRrfBoost = (hybridRankByNote[item.stored.id] ?: 0.0) * 18.0
            val vectorSimBoost = (vectorSimilarityByNote[item.stored.id] ?: 0.0) * 1.5
            val baseSignal = lexical + ftsBoost * 4.0 + vectorRrfBoost + vectorSimBoost
            if (baseSignal <= 0.0) return@mapNotNull null

            val scopeMultiplier = when {
                requestedScope != null && item.scope == requestedScope -> 1.35
                item.scope == MemoryNoteSchemas.SCOPE_GLOBAL -> 1.12
                requestedScope != null -> 0.85
                else -> 1.0
            }
            val tierMultiplier = when (item.tier) {
                MemoryNoteSchemas.TIER_CORE -> 1.25
                MemoryNoteSchemas.TIER_REGULAR -> 1.0
                else -> 0.88
            }
            val importanceMultiplier = when (item.importance) {
                MemoryNoteSchemas.IMPORTANCE_HIGH -> 1.2
                MemoryNoteSchemas.IMPORTANCE_MEDIUM -> 1.0
                else -> 0.9
            }
            val statusMultiplier = if (item.status == MemoryNoteSchemas.STATUS_ACTIVE) 1.0 else 0.5
            item to (baseSignal * scopeMultiplier * tierMultiplier * importanceMultiplier * statusMultiplier)
        }.sortedWith(
            compareByDescending<Pair<ResolvedMemoryItem, Double>> { it.second }
                .thenByDescending { it.first.stored.snapshot.header.updatedAt }
                .thenBy { it.first.stored.id.value },
        ).take(limit)

        val relatedNotesJson = if (includeNotes) {
            recallOrdinaryNotes(
                queryText = queryText,
                queryTokens = queryTokens,
                ftsHits = ftsHits,
                hybridRankByNote = hybridRankByNote,
                excludeIds = memoriesById.keys,
                limit = (limit / 2).coerceAtLeast(3),
            )
        } else {
            emptyList()
        }

        val sources = scoredMemories.map { (item, _) -> toSourceCandidate(item) }
        recordAccessStatsSafely(scoredMemories.map { it.first.stored.id })
        val payload = buildJsonObject {
            put("query", queryText)
            put("requestedScope", requestedScope?.let(::JsonPrimitive) ?: JsonNull)
            put("hybridVectorActive", allowedVectorHits.isNotEmpty())
            put(
                "memories",
                JsonArray(
                    scoredMemories.map { (item, score) ->
                        buildJsonObject {
                            toMemoryJson(item, includeFullContent = true).forEach { (k, v) -> put(k, v) }
                            put("relevanceScore", ((score * 1000.0).toInt() / 1000.0))
                        }
                    },
                ),
            )
            if (includeNotes) {
                put("relatedNotes", JsonArray(relatedNotesJson))
            }
        }
        return payload to sources
    }

    /**
     * 为内置 [com.oruke.tagloom.core.ai.AgentHarness] 加载自动注入的系统级「核心常驻」记忆上下文。
     *
     * @param maxCharacters 系统提示词中核心记忆段的最大字符预算。
     * @return 格式化文本与可登记到 `SourceLedger` 的来源列表。
     */
    suspend fun loadCoreMemoriesForHarness(maxCharacters: Int): AgentResolvedContextPayload {
        val coreItems = loadDiscoverableMemories(includeInactive = false)
            .filter { it.tier == MemoryNoteSchemas.TIER_CORE }
            .sortedWith(memoryPriorityComparator(requestedScope = null))
        if (coreItems.isEmpty()) {
            return AgentResolvedContextPayload("", emptyList(), emptySet(), false)
        }
        val builder = StringBuilder()
        val sources = mutableListOf<AgentRawSourceCandidate>()
        var truncated = false
        for (item in coreItems) {
            val snippet = item.plainText.ifBlank { item.stored.snapshot.payload.title }.take(600)
            val keySuffix = item.memoryKey?.let { " key=$it" }.orEmpty()
            val entryText = "- [${item.category}/${item.scope}$keySuffix] ${item.stored.snapshot.payload.title}: $snippet\n"
            if (builder.length + entryText.length > maxCharacters && sources.isNotEmpty()) {
                truncated = true
                break
            }
            builder.append(entryText)
            sources += toSourceCandidate(item)
        }
        recordAccessStatsSafely(sources.map { it.noteId })
        return AgentResolvedContextPayload(
            formattedContextBlock = builder.toString().trim(),
            sources = sources,
            blockedRefIds = emptySet(),
            truncatedByBudget = truncated,
        )
    }

    /**
     * 在本地执行零 LLM 成本的确定性疑似重复记忆检测，避免新建大量语义重叠碎片。
     *
     * @param title 新记忆标题。
     * @param content 新记忆正文。
     * @param excludeNoteId 更新已有记忆时排除其自身 ID。
     * @param vectorHits 可选向量相似度命中，用于增强同义重复提示。
     * @return 至多 3 条疑似重复记忆提示。
     */
    suspend fun findPossibleDuplicates(
        title: String,
        content: String,
        excludeNoteId: ObjectId? = null,
        vectorHits: List<VectorSearchHit> = emptyList(),
    ): List<DuplicateMemoryHint> {
        val vectorScoreByNote = vectorHits
            .groupBy(VectorSearchHit::noteId)
            .mapValues { (_, hits) -> hits.maxOf(VectorSearchHit::similarity) }
        val combinedTokens = tokenizeQuery("$title $content")
        val titleTokens = tokenizeQuery(title)
        return loadDiscoverableMemories(includeInactive = false)
            .asSequence()
            .filter { it.stored.id != excludeNoteId }
            .mapNotNull { item ->
                val titleSim = jaccardSimilarity(titleTokens, tokenizeQuery(item.stored.snapshot.payload.title))
                val bodySim = jaccardSimilarity(combinedTokens, tokenizeQuery("${item.stored.snapshot.payload.title} ${item.plainText}"))
                val vecSim = vectorScoreByNote[item.stored.id] ?: 0.0
                val score = maxOf(titleSim, bodySim * 0.9, vecSim)
                if (score >= 0.42) {
                    DuplicateMemoryHint(
                        noteId = item.stored.id,
                        title = item.stored.snapshot.payload.title,
                        memoryKey = item.memoryKey,
                        scope = item.scope,
                        similarity = (score * 1000.0).toInt() / 1000.0,
                    )
                } else {
                    null
                }
            }
            .sortedByDescending(DuplicateMemoryHint::similarity)
            .take(3)
            .toList()
    }

    /**
     * 加载当前身份与 `AiAccessPolicy` 允许发现的全部记忆快照。
     *
     * @param includeInactive 是否包含已过时与已取代的记忆。
     * @return 解析后的记忆列表。
     */
    suspend fun loadDiscoverableMemories(includeInactive: Boolean): List<ResolvedMemoryItem> {
        val policyResolver = session.loadAiAccessPolicyResolver()
        val tagDefs = session.schemaStore.load(session.unlocked).tags.map { it.payload }
        return session.loadActiveNotes().mapNotNull { stored ->
            if (SystemDatabaseDefinitions.isProtectedSystemPage(stored.id)) return@mapNotNull null
            if (principal.allowedNoteIds?.contains(stored.id) == false) return@mapNotNull null
            val note = stored.snapshot.payload
            if (!MemoryNoteSchemas.isMemoryNote(note, tagDefs)) return@mapNotNull null
            if (!AgentNotePolicyGate.canDiscover(policyResolver.resolveEffectiveNotePolicy(note))) return@mapNotNull null
            val item = toResolvedMemory(stored)
            if (!isScopeAllowed(item.scope)) return@mapNotNull null
            if (!includeInactive && item.status != MemoryNoteSchemas.STATUS_ACTIVE) return@mapNotNull null
            item
        }
    }

    /**
     * 判断给定作用域是否落入当前身份的作用域白名单内。
     *
     * @param scopeId 规范化作用域 ID。
     * @return 允许访问时返回真。
     */
    fun isScopeAllowed(scopeId: String): Boolean {
        val allowed = principal.allowedScopes ?: return true
        return scopeId in allowed || allowed.any { MemoryNoteSchemas.normalizeScopeOption(it).first == scopeId }
    }

    /**
     * 在 `includeNotes = true` 时联查普通 `ALLOW` 笔记作为补充背景。
     */
    private suspend fun recallOrdinaryNotes(
        queryText: String,
        queryTokens: Set<String>,
        ftsHits: List<com.oruke.tagloom.core.index.SearchIndexHit>,
        hybridRankByNote: Map<ObjectId, Double>,
        excludeIds: Set<ObjectId>,
        limit: Int,
    ): List<JsonObject> {
        val policyResolver = session.loadAiAccessPolicyResolver()
        val tagDefs = session.schemaStore.load(session.unlocked).tags.map { it.payload }
        val ftsByNote = ftsHits.associateBy { it.noteId }
        return session.loadActiveNotes()
            .asSequence()
            .filter { stored ->
                stored.id !in excludeIds &&
                    !SystemDatabaseDefinitions.isProtectedSystemPage(stored.id) &&
                    principal.allowedNoteIds?.contains(stored.id) != false &&
                    !MemoryNoteSchemas.isMemoryNote(stored.snapshot.payload, tagDefs) &&
                    AgentNotePolicyGate.canDiscover(policyResolver.resolveEffectiveNotePolicy(stored.snapshot.payload))
            }
            .mapNotNull { stored ->
                val body = extractNotePlainText(stored.snapshot.payload)
                val score = computeLexicalOverlap(queryText, queryTokens, stored.snapshot.payload.title, body, null) +
                    (if (stored.id in ftsByNote) 0.6 else 0.0) +
                    (hybridRankByNote[stored.id] ?: 0.0) * 18.0
                if (score <= 0.0) null else stored to score
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (stored, score) ->
                val body = extractNotePlainText(stored.snapshot.payload)
                buildJsonObject {
                    put("noteId", stored.id.value)
                    put("revision", stored.snapshot.header.revision.externalText())
                    put("title", stored.snapshot.payload.title)
                    put("snippet", ftsByNote[stored.id]?.snippet?.takeIf(String::isNotBlank) ?: body.take(240))
                    put("updatedAt", stored.snapshot.header.updatedAt)
                    put("relevanceScore", (score * 1000.0).toInt() / 1000.0)
                }
            }
            .toList()
    }

    /** 将底层 `DesktopStoredNote` 解析为领域记忆条目。 */
    internal fun toResolvedMemory(stored: DesktopStoredNote): ResolvedMemoryItem {
        val note = stored.snapshot.payload
        return ResolvedMemoryItem(
            stored = stored,
            tier = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.TIER_PROPERTY_ID) ?: MemoryNoteSchemas.TIER_REGULAR,
            category = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.CATEGORY_PROPERTY_ID) ?: MemoryNoteSchemas.CATEGORY_FACT,
            scope = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.SCOPE_PROPERTY_ID) ?: MemoryNoteSchemas.SCOPE_GLOBAL,
            status = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.STATUS_PROPERTY_ID) ?: MemoryNoteSchemas.STATUS_ACTIVE,
            importance = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.IMPORTANCE_PROPERTY_ID) ?: MemoryNoteSchemas.IMPORTANCE_MEDIUM,
            memoryKey = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.MEMORY_KEY_PROPERTY_ID),
            sourceAgent = MemoryNoteSchemas.stringProperty(note, MemoryNoteSchemas.SOURCE_AGENT_PROPERTY_ID),
            plainText = extractNotePlainText(note),
        )
    }

    /** 序列化单条记忆为对外稳定 JSON 结构。 */
    internal fun toMemoryJson(item: ResolvedMemoryItem, includeFullContent: Boolean): JsonObject = buildJsonObject {
        put("noteId", item.stored.id.value)
        put("revision", item.stored.snapshot.header.revision.externalText())
        put("title", item.stored.snapshot.payload.title)
        put("tier", item.tier)
        put("category", item.category)
        put("scope", item.scope)
        put("status", item.status)
        put("importance", item.importance)
        put("memoryKey", item.memoryKey?.let(::JsonPrimitive) ?: JsonNull)
        put("sourceAgent", item.sourceAgent?.let(::JsonPrimitive) ?: JsonNull)
        put("updatedAt", item.stored.snapshot.header.updatedAt)
        put("content", if (includeFullContent) item.plainText else item.plainText.take(220))
    }

    /** 将记忆条目转换为可登记至 `SourceLedger` 的来源候选。 */
    private fun toSourceCandidate(item: ResolvedMemoryItem): AgentRawSourceCandidate = AgentRawSourceCandidate(
        noteId = item.stored.id,
        noteTitle = item.stored.snapshot.payload.title,
        blockId = null,
        revision = item.stored.headerRevisionText(),
        excerpt = item.plainText.ifBlank { item.stored.snapshot.payload.title }.take(240),
    )

    /** 安全尝试将读命中统计写入派生索引（失败绝不阻断召回）。 */
    private suspend fun recordAccessStatsSafely(noteIds: List<ObjectId>) {
        if (noteIds.isEmpty()) return
        runCatching {
            val timestamp = session.timestampProvider()
            session.projection.index.recordMemoryAccess(noteIds.distinct(), timestamp)
        }
    }

    /** 按层级、作用域匹配度、重要度与更新时间构造稳定排序器。 */
    private fun memoryPriorityComparator(requestedScope: String?): Comparator<ResolvedMemoryItem> =
        compareBy<ResolvedMemoryItem>(
            {
                when {
                    requestedScope != null && it.scope == requestedScope -> 0
                    it.scope == MemoryNoteSchemas.SCOPE_GLOBAL -> 1
                    else -> 2
                }
            },
            {
                when (it.tier) {
                    MemoryNoteSchemas.TIER_CORE -> 0
                    MemoryNoteSchemas.TIER_REGULAR -> 1
                    else -> 2
                }
            },
            {
                when (it.importance) {
                    MemoryNoteSchemas.IMPORTANCE_HIGH -> 0
                    MemoryNoteSchemas.IMPORTANCE_MEDIUM -> 1
                    else -> 2
                }
            },
        ).thenByDescending { it.stored.snapshot.header.updatedAt }
            .thenBy { it.stored.id.value }

    /** 提取整篇笔记的活跃段落纯文本。 */
    private fun extractNotePlainText(note: Note): String = note.blocks
        .asSequence()
        .filter { !it.deleted }
        .mapNotNull { it.extractPlainText()?.trim()?.takeIf(String::isNotEmpty) }
        .joinToString("\n")

    /** 将中英文查询拆分为小写词元与中文二元切分片段，以兼容跨短语回忆。 */
    private fun tokenizeQuery(text: String): Set<String> {
        val lowered = text.lowercase()
        val tokens = mutableSetOf<String>()
        Regex("[a-z0-9_:-]{2,}").findAll(lowered).forEach { tokens += it.value }
        val cjkRuns = Regex("[\\u4E00-\\u9FFF]+").findAll(lowered).map { it.value }.toList()
        for (run in cjkRuns) {
            if (run.length <= 2) {
                tokens += run
            } else {
                tokens += run
                for (i in 0 until run.length - 1) {
                    tokens += run.substring(i, i + 2)
                }
            }
        }
        return tokens
    }

    /** 计算查询与候选记忆标题、正文及 memoryKey 的词法匹配分值。 */
    private fun computeLexicalOverlap(
        rawQuery: String,
        queryTokens: Set<String>,
        title: String,
        body: String,
        memoryKey: String?,
    ): Double {
        val loweredQuery = rawQuery.lowercase()
        val loweredTitle = title.lowercase()
        val loweredBody = body.lowercase()
        var score = 0.0
        if (loweredTitle.contains(loweredQuery)) score += 2.4
        if (memoryKey != null && memoryKey.lowercase().contains(loweredQuery)) score += 2.2
        if (loweredBody.contains(loweredQuery)) score += 1.2
        if (queryTokens.isNotEmpty()) {
            val titleHits = queryTokens.count { it in loweredTitle }
            val bodyHits = queryTokens.count { it in loweredBody }
            score += (titleHits.toDouble() / queryTokens.size) * 1.8
            score += (bodyHits.toDouble() / queryTokens.size) * 1.0
        }
        return score
    }

    /** 计算两个词元集合的 Jaccard 相似度。 */
    private fun jaccardSimilarity(left: Set<String>, right: Set<String>): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val intersection = left.count { it in right }
        if (intersection == 0) return 0.0
        val union = left.size + right.size - intersection
        return intersection.toDouble() / union.toDouble()
    }

    /** 安全读取可选布尔参数。 */
    private fun booleanArg(args: JsonObject, key: String, default: Boolean): Boolean {
        val element = args[key] ?: return default
        if (element == JsonNull) return default
        return (element as? JsonPrimitive)?.booleanOrNull ?: throw ExternalCallException("invalid_arguments")
    }

    /** 返回已确认记忆快照的协议 revision 文本。 */
    private fun DesktopStoredNote.headerRevisionText(): String = snapshot.header.revision.externalText()
}

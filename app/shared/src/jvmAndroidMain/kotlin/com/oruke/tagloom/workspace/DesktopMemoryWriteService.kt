package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.agent.AgentAuditEvent
import com.oruke.tagloom.core.agent.AgentPrincipal
import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.agent.AgentToolRequest
import com.oruke.tagloom.core.external.ExternalCallException
import com.oruke.tagloom.core.external.ExternalToolArguments
import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownImportOptions
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteNormalizer
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.NoteValidator
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import com.oruke.tagloom.core.workspace.MemorySecretGuard
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 冻结一次语义记忆写入或软失效计划，确保预览阶段零磁盘副作用、执行阶段严格按既定计划原子提交。
 */
internal data class DesktopAgentMemoryMutationPlan(
    /** 本次工具类型（`MEMORY_REMEMBER` 或 `MEMORY_FORGET`）。 */
    val tool: AgentToolName,
    /** 目标主记忆的稳定对象 ID。 */
    val noteId: ObjectId,
    /** 更新已有记忆时的预期 revision；新建时为空。 */
    val expectedRevision: ObjectRevision?,
    /** 校验规范化后的主记忆笔记载荷。 */
    val note: Note,
    /** 执行结果动作语义（`created` / `updated` / `superseded` / `forgotten`）。 */
    val action: String,
    /** 需要幂等确保存在的自由作用域选项（选项 ID 与显示名称）。 */
    val scopeOption: Pair<String, String>?,
    /** 需要幂等确保存在的普通 `#标签` 显示名称列表。 */
    val rawTagNames: List<String>,
    /** 可选待联动标记为 `superseded` 的旧记忆快照。 */
    val supersededTarget: DesktopStoredNote? = null,
    /** 当存在 `supersededTarget` 时，标记旧记忆失效后写入的新载荷。 */
    val supersededUpdatedNote: Note? = null,
    /** 供客户端防重复参考的本地相似记忆提示。 */
    val possibleDuplicates: List<DuplicateMemoryHint> = emptyList(),
)

/**
 * 编排 `memory_remember` 与 `memory_forget` 的参数校验、明文密钥拦截、去重提示、取代建链与加密落盘。
 */
internal class DesktopMemoryWriteService(
    /** 当前已解锁工作区会话（调用方须持有会话锁）。 */
    private val session: DesktopWorkspaceSession,
    /** 当前调用身份与权限边界。 */
    private val principal: AgentPrincipal,
    /** 是否由本机 owner token 直接发起。 */
    private val isOwnerDirectCall: Boolean = false,
) {
    /** 复用统一记忆查询与权限检查服务。 */
    private val queryService = DesktopMemoryQueryService(session, principal)

    /**
     * 无副作用地构造并校验 `memory_remember` 或 `memory_forget` 写入计划。
     *
     * @param request 已通过基础授权判定的工具请求。
     * @param defaultSourceAgent 当入参未显式提供 `sourceAgent` 时使用的默认来源标识。
     * @return 冻结后的记忆变更计划。
     */
    suspend fun plan(
        request: AgentToolRequest,
        defaultSourceAgent: String? = null,
    ): DesktopAgentMemoryMutationPlan {
        session.requireWritable()
        val args = request.arguments as? JsonObject ?: throw ExternalCallException("invalid_arguments")
        return when (request.tool) {
            AgentToolName.MEMORY_REMEMBER -> planRemember(args, defaultSourceAgent)
            AgentToolName.MEMORY_FORGET -> planForget(args)
            else -> throw ExternalCallException("tool_unavailable")
        }
    }

    /**
     * 原子提交已冻结的记忆变更计划：先幂等补齐内置 `记忆` schema 与自由选项，再提交主记忆与可选旧记忆取代。
     *
     * @param plan 预先校验冻结的变更计划。
     * @param successAuditEvent 外部调用需要同事务记录的加密审计事件；内置 Agent 可为空。
     * @return 面向模型与调用方的结构化结果 JSON。
     */
    suspend fun execute(
        plan: DesktopAgentMemoryMutationPlan,
        successAuditEvent: AgentAuditEvent? = null,
    ): JsonObject {
        session.requireWritable()
        // 步骤 1：幂等确保工作区具备内置「记忆」类型、7 项结构化属性与本次使用的作用域/标签自由选项。
        session.ensureMemoryNoteSchema()
        plan.scopeOption?.let { (optionId, displayName) ->
            session.ensureMemoryScopeOption(optionId, displayName)
        }
        val finalNote = if (plan.rawTagNames.isNotEmpty()) {
            val tagOptionIds = session.ensureOrdinaryTagOptions(plan.rawTagNames)
            val updatedProps = plan.note.propertyValues.toMutableMap()
            updatedProps[WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID] = NotePropertyValue(
                value = JsonArray(tagOptionIds.map(::JsonPrimitive)),
                source = PropertyValueSource.USER,
                updatedAt = session.timestampProvider(),
            )
            NoteNormalizer.normalize(plan.note.copy(propertyValues = updatedProps))
        } else {
            plan.note
        }

        // 步骤 2：提交主记忆快照（与外部加密审计同事务确认）。
        val saved = session.saveNoteLocked(
            objectId = plan.noteId,
            note = finalNote,
            expectedRevision = plan.expectedRevision,
            auditEvent = successAuditEvent,
        )

        // 步骤 3：若本次明确取代旧记忆，则将旧记忆软标记为 `superseded` 并写入指向新记忆的双向链接块。
        val supersededId = if (plan.supersededTarget != null && plan.supersededUpdatedNote != null) {
            session.saveNoteLocked(
                objectId = plan.supersededTarget.id,
                note = plan.supersededUpdatedNote,
                expectedRevision = plan.supersededTarget.snapshot.header.revision,
            )
            plan.supersededTarget.id.value
        } else {
            null
        }

        val resolved = queryService.toResolvedMemory(saved)
        return buildJsonObject {
            put("noteId", saved.id.value)
            put("revision", saved.snapshot.header.revision.externalText())
            put("action", plan.action)
            put("title", saved.snapshot.payload.title)
            put("tier", resolved.tier)
            put("category", resolved.category)
            put("scope", resolved.scope)
            put("status", resolved.status)
            put("importance", resolved.importance)
            put("memoryKey", resolved.memoryKey?.let(::JsonPrimitive) ?: JsonNull)
            put("sourceAgent", resolved.sourceAgent?.let(::JsonPrimitive) ?: JsonNull)
            put("supersededNoteId", supersededId?.let(::JsonPrimitive) ?: JsonNull)
            put(
                "possibleDuplicates",
                JsonArray(
                    plan.possibleDuplicates.map { hint ->
                        buildJsonObject {
                            put("noteId", hint.noteId.value)
                            put("title", hint.title)
                            put("memoryKey", hint.memoryKey?.let(::JsonPrimitive) ?: JsonNull)
                            put("scope", hint.scope)
                            put("similarity", hint.similarity)
                        }
                    },
                ),
            )
        }
    }

    /**
     * 预览阶段序列化变更摘要，供非直写身份的持有者审批核对。
     *
     * @param plan 冻结后的记忆变更计划。
     * @return 结构化预览 JSON。
     */
    fun previewJson(plan: DesktopAgentMemoryMutationPlan): JsonObject = buildJsonObject {
        put("noteId", plan.noteId.value)
        put("action", plan.action)
        put("expectedRevision", plan.expectedRevision?.externalText()?.let(::JsonPrimitive) ?: JsonNull)
        put("supersededNoteId", plan.supersededTarget?.id?.value?.let(::JsonPrimitive) ?: JsonNull)
        put("after", CanonicalJson.format.encodeToJsonElement(Note.serializer(), plan.note))
    }

    /** 构造 `memory_remember` 的无副作用冻结计划。 */
    private suspend fun planRemember(
        args: JsonObject,
        defaultSourceAgent: String?,
    ): DesktopAgentMemoryMutationPlan {
        val title = ExternalToolArguments.string(args, "title", true)!!.trim()
        val content = ExternalToolArguments.string(args, "content", true)!!.trim()
        if (title.isEmpty() || content.isEmpty() || title.length > 512) {
            throw ExternalCallException("invalid_arguments")
        }
        // 高置信度明文私钥/API Key/Recovery Key 硬拦截，禁止写入记忆中心。
        if (MemorySecretGuard.containsSuspectedSecret(title) || MemorySecretGuard.containsSuspectedSecret(content)) {
            throw ExternalCallException("memory_secret_rejected")
        }

        val memoryKey = try {
            MemoryNoteSchemas.normalizeMemoryKey(ExternalToolArguments.string(args, "memoryKey"))
        } catch (_: IllegalArgumentException) {
            throw ExternalCallException("invalid_arguments")
        }
        val explicitNoteId = ExternalToolArguments.string(args, "noteId")?.let { ObjectId(ExternalToolArguments.opaque(it)) }
        val mode = (ExternalToolArguments.string(args, "mode") ?: "replace").lowercase()
        if (mode != "replace" && mode != "append") throw ExternalCallException("invalid_arguments")

        val readService = DesktopAgentReadService(session, principal, isOwnerDirectCall)
        val existing: DesktopStoredNote? = when {
            explicitNoteId != null -> readService.note(explicitNoteId)
            memoryKey != null -> findExistingByMemoryKey(memoryKey)
            else -> null
        }

        val expectedRevision = if (existing != null) {
            val rawExpected = ExternalToolArguments.string(args, "expectedRevision")
            if (rawExpected != null) {
                val parsed = parseExternalRevision(rawExpected)
                if (parsed != existing.snapshot.header.revision) throw ExternalCallException("revision_conflict")
                parsed
            } else {
                existing.snapshot.header.revision
            }
        } else {
            null
        }

        val existingNote = existing?.snapshot?.payload
        val existingTier = existingNote?.let { MemoryNoteSchemas.stringProperty(it, MemoryNoteSchemas.TIER_PROPERTY_ID) }
        val existingCategory = existingNote?.let { MemoryNoteSchemas.stringProperty(it, MemoryNoteSchemas.CATEGORY_PROPERTY_ID) }
        val existingScope = existingNote?.let { MemoryNoteSchemas.stringProperty(it, MemoryNoteSchemas.SCOPE_PROPERTY_ID) }
        val existingImportance = existingNote?.let { MemoryNoteSchemas.stringProperty(it, MemoryNoteSchemas.IMPORTANCE_PROPERTY_ID) }
        val existingSource = existingNote?.let { MemoryNoteSchemas.stringProperty(it, MemoryNoteSchemas.SOURCE_AGENT_PROPERTY_ID) }

        val tier = (ExternalToolArguments.string(args, "tier")?.lowercase() ?: existingTier ?: MemoryNoteSchemas.TIER_REGULAR).also {
            if (it !in MemoryNoteSchemas.VALID_TIERS) throw ExternalCallException("invalid_arguments")
        }
        val category = (ExternalToolArguments.string(args, "category")?.lowercase() ?: existingCategory ?: MemoryNoteSchemas.CATEGORY_FACT).also {
            if (it !in MemoryNoteSchemas.VALID_CATEGORIES) throw ExternalCallException("invalid_arguments")
        }
        val rawScope = ExternalToolArguments.string(args, "scope")
        val scopePair = if (rawScope != null) {
            MemoryNoteSchemas.normalizeScopeOption(rawScope)
        } else {
            val fallbackId = existingScope ?: MemoryNoteSchemas.SCOPE_GLOBAL
            fallbackId to (if (fallbackId == MemoryNoteSchemas.SCOPE_GLOBAL) "全局" else fallbackId)
        }
        if (!queryService.isScopeAllowed(scopePair.first)) {
            throw ExternalCallException("authorization_denied")
        }
        val importance = (ExternalToolArguments.string(args, "importance")?.lowercase() ?: existingImportance ?: MemoryNoteSchemas.IMPORTANCE_MEDIUM).also {
            if (it !in MemoryNoteSchemas.VALID_IMPORTANCES) throw ExternalCallException("invalid_arguments")
        }
        val sourceAgent = ExternalToolArguments.string(args, "sourceAgent")?.trim()?.takeIf(String::isNotEmpty)
            ?: defaultSourceAgent
            ?: existingSource
            ?: principal.principalId.take(48)

        val supersedesId = ExternalToolArguments.string(args, "supersedesMemoryId")?.let { ObjectId(ExternalToolArguments.opaque(it)) }
        val supersededTarget = supersedesId?.let { targetId ->
            if (existing != null && targetId == existing.id) throw ExternalCallException("invalid_arguments")
            readService.note(targetId)
        }
        val relatedNoteIds = ExternalToolArguments.strings(args, "relatedNoteIds", 10)
            .map { ObjectId(ExternalToolArguments.opaque(it)) }
            .distinct()
        val rawTags = ExternalToolArguments.strings(args, "tags", 20)

        val now = session.timestampProvider()
        val targetId = existing?.id ?: ObjectId(session.idFactory())
        val imported = MarkdownCodec.import(
            content,
            MarkdownImportOptions(
                defaultTitle = title,
                firstHeadingAsTitle = false,
                importedAt = now,
                blockIdFactory = { BlockId(session.idFactory()) },
                tableIdFactory = session.idFactory,
            ),
        ).note

        val baseBlocks = if (existingNote != null && mode == "append") {
            appendBlocks(existingNote.blocks, imported.blocks)
        } else {
            imported.blocks
        }
        val linkTargets = buildList {
            if (supersededTarget != null) add(supersededTarget.id)
            addAll(relatedNoteIds)
        }.distinct().filter { it != targetId }
        val finalBlocks = appendReferenceBlocks(baseBlocks, linkTargets)

        val mergedProps = (existingNote?.propertyValues ?: emptyMap()).toMutableMap()
        mergedProps.putString(MemoryNoteSchemas.TIER_PROPERTY_ID, tier, now)
        mergedProps.putString(MemoryNoteSchemas.CATEGORY_PROPERTY_ID, category, now)
        mergedProps.putString(MemoryNoteSchemas.SCOPE_PROPERTY_ID, scopePair.first, now)
        mergedProps.putString(MemoryNoteSchemas.STATUS_PROPERTY_ID, MemoryNoteSchemas.STATUS_ACTIVE, now)
        mergedProps.putString(MemoryNoteSchemas.IMPORTANCE_PROPERTY_ID, importance, now)
        mergedProps.putString(MemoryNoteSchemas.SOURCE_AGENT_PROPERTY_ID, sourceAgent, now)
        val effectiveKey = memoryKey ?: existingNote?.let { MemoryNoteSchemas.stringProperty(it, MemoryNoteSchemas.MEMORY_KEY_PROPERTY_ID) }
        if (effectiveKey != null) {
            mergedProps.putString(MemoryNoteSchemas.MEMORY_KEY_PROPERTY_ID, effectiveKey, now)
        }

        val draftNote = NoteNormalizer.normalize(
            Note(
                title = title,
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID, MemoryNoteSchemas.TYPE_ID),
                blocks = finalBlocks,
                propertyValues = mergedProps,
                annotations = if (existingNote != null && mode == "append") existingNote.annotations else imported.annotations,
                aiAccessPolicy = existingNote?.aiAccessPolicy,
            ),
        )
        if (NoteValidator.validate(draftNote).isNotEmpty()) {
            throw ExternalCallException("note_invalid")
        }

        val supersededUpdated = supersededTarget?.let { oldStored ->
            buildSupersededNote(
                oldNote = oldStored.snapshot.payload,
                newNoteId = targetId,
                reason = "已被新记忆「$title」取代",
                now = now,
            )
        }

        val duplicates = if (existing == null) {
            queryService.findPossibleDuplicates(
                title = title,
                content = content,
                excludeNoteId = supersededTarget?.id,
            )
        } else {
            emptyList()
        }

        val action = when {
            supersededTarget != null -> "superseded"
            existing != null -> "updated"
            else -> "created"
        }
        return DesktopAgentMemoryMutationPlan(
            tool = AgentToolName.MEMORY_REMEMBER,
            noteId = targetId,
            expectedRevision = expectedRevision,
            note = draftNote,
            action = action,
            scopeOption = scopePair,
            rawTagNames = rawTags,
            supersededTarget = supersededTarget,
            supersededUpdatedNote = supersededUpdated,
            possibleDuplicates = duplicates,
        )
    }

    /** 构造 `memory_forget` 的无副作用软失效计划（绝不物理删除）。 */
    private suspend fun planForget(args: JsonObject): DesktopAgentMemoryMutationPlan {
        val explicitNoteId = ExternalToolArguments.string(args, "noteId")?.let { ObjectId(ExternalToolArguments.opaque(it)) }
        val memoryKey = try {
            MemoryNoteSchemas.normalizeMemoryKey(ExternalToolArguments.string(args, "memoryKey"))
        } catch (_: IllegalArgumentException) {
            throw ExternalCallException("invalid_arguments")
        }
        if (explicitNoteId == null && memoryKey == null) {
            throw ExternalCallException("invalid_arguments")
        }
        val readService = DesktopAgentReadService(session, principal, isOwnerDirectCall)
        val target = when {
            explicitNoteId != null -> readService.note(explicitNoteId)
            else -> findExistingByMemoryKey(requireNotNull(memoryKey)) ?: throw ExternalCallException("not_found")
        }
        val resolved = queryService.toResolvedMemory(target)
        if (!queryService.isScopeAllowed(resolved.scope)) {
            throw ExternalCallException("authorization_denied")
        }

        val status = (ExternalToolArguments.string(args, "status") ?: MemoryNoteSchemas.STATUS_OUTDATED).lowercase()
        if (status != MemoryNoteSchemas.STATUS_OUTDATED && status != MemoryNoteSchemas.STATUS_SUPERSEDED) {
            throw ExternalCallException("invalid_arguments")
        }
        val reason = ExternalToolArguments.string(args, "reason")?.trim().orEmpty()
        val supersededById = ExternalToolArguments.string(args, "supersededByNoteId")
            ?.let { ObjectId(ExternalToolArguments.opaque(it)) }
            ?.also { if (it == target.id) throw ExternalCallException("invalid_arguments") }

        val now = session.timestampProvider()
        val updatedNote = buildStatusUpdatedNote(
            oldNote = target.snapshot.payload,
            newStatus = status,
            supersededByNoteId = supersededById,
            reason = reason.ifEmpty { if (status == MemoryNoteSchemas.STATUS_SUPERSEDED) "已标记为被新记忆取代" else "已标记为过时记忆" },
            now = now,
        )
        return DesktopAgentMemoryMutationPlan(
            tool = AgentToolName.MEMORY_FORGET,
            noteId = target.id,
            expectedRevision = target.snapshot.header.revision,
            note = updatedNote,
            action = "forgotten",
            scopeOption = null,
            rawTagNames = emptyList(),
        )
    }

    /** 按稳定 `memoryKey` 在当前工作区活动记忆中查找唯一既有记录（遵守 `AiAccessPolicy` 与授权边界）。 */
    private suspend fun findExistingByMemoryKey(memoryKey: String): DesktopStoredNote? {
        val tagDefs = session.schemaStore.load(session.unlocked).tags.map { it.payload }
        val candidate = session.loadActiveNotes().firstOrNull { stored ->
            !com.oruke.tagloom.core.model.SystemDatabaseDefinitions.isProtectedSystemPage(stored.id) &&
                MemoryNoteSchemas.isMemoryNote(stored.snapshot.payload, tagDefs) &&
                MemoryNoteSchemas.stringProperty(stored.snapshot.payload, MemoryNoteSchemas.MEMORY_KEY_PROPERTY_ID) == memoryKey
        } ?: return null
        return DesktopAgentReadService(session, principal, isOwnerDirectCall).note(candidate.id)
    }

    /** 构造旧记忆被新记忆取代后的规范化快照（标为 `superseded` 并附加双向引用块）。 */
    private fun buildSupersededNote(
        oldNote: Note,
        newNoteId: ObjectId,
        reason: String,
        now: String,
    ): Note = buildStatusUpdatedNote(
        oldNote = oldNote,
        newStatus = MemoryNoteSchemas.STATUS_SUPERSEDED,
        supersededByNoteId = newNoteId,
        reason = reason,
        now = now,
    )

    /** 更新记忆状态并附加带时间戳的说明段落及可选取代目标引用块。 */
    private fun buildStatusUpdatedNote(
        oldNote: Note,
        newStatus: String,
        supersededByNoteId: ObjectId?,
        reason: String,
        now: String,
    ): Note {
        val updatedProps = oldNote.propertyValues.toMutableMap()
        updatedProps.putString(MemoryNoteSchemas.STATUS_PROPERTY_ID, newStatus, now)
        val noteBlock = Block(
            id = BlockId(session.idFactory()),
            type = BlockTypes.PARAGRAPH,
            orderKey = nextOrderKeyAfter(lastRootOrderKey(oldNote.blocks)),
            content = RichTextBlockContent(
                RichText(listOf(InlineRun("[$now] 状态变更 ($newStatus)：$reason"))),
            ),
        )
        val withNote = oldNote.blocks + noteBlock
        val finalBlocks = if (supersededByNoteId != null) {
            appendReferenceBlocks(withNote, listOf(supersededByNoteId))
        } else {
            withNote
        }
        return NoteNormalizer.normalize(
            oldNote.copy(
                directTagIds = (oldNote.directTagIds + listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID, MemoryNoteSchemas.TYPE_ID)).distinct(),
                blocks = finalBlocks,
                propertyValues = updatedProps,
            ),
        )
    }

    /** 将新导入的块列表安全追加到既有块列表尾部，保持稳定 `orderKey` 递增。 */
    private fun appendBlocks(existing: List<Block>, additions: List<Block>): List<Block> {
        var lastKey = lastRootOrderKey(existing)
        val reordered = additions.map { block ->
            if (block.parentId == null) {
                val nextKey = nextOrderKeyAfter(lastKey)
                lastKey = nextKey
                block.copy(orderKey = nextKey)
            } else {
                block
            }
        }
        return existing + reordered
    }

    /** 若尚未引用目标笔记，则在末尾追加标准 `NoteReferenceBlockContent` 块以建立原生双向链接。 */
    private fun appendReferenceBlocks(blocks: List<Block>, targetNoteIds: List<ObjectId>): List<Block> {
        if (targetNoteIds.isEmpty()) return blocks
        val alreadyLinked = blocks.asSequence()
            .filter { !it.deleted }
            .mapNotNull { (it.content as? NoteReferenceBlockContent)?.noteId }
            .toSet()
        val missing = targetNoteIds.filter { it !in alreadyLinked }
        if (missing.isEmpty()) return blocks
        var lastKey = lastRootOrderKey(blocks)
        val additions = missing.map { targetId ->
            val nextKey = nextOrderKeyAfter(lastKey)
            lastKey = nextKey
            Block(
                id = BlockId(session.idFactory()),
                type = BlockTypes.NOTE_REFERENCE,
                orderKey = nextKey,
                content = NoteReferenceBlockContent(noteId = targetId),
            )
        }
        return blocks + additions
    }

    /** 返回当前块列表中最后一个顶层块的 `orderKey`。 */
    private fun lastRootOrderKey(blocks: List<Block>): String? = blocks
        .asSequence()
        .filter { !it.deleted && it.parentId == null }
        .maxOfOrNull(Block::orderKey)

    /** 基于最后一个顶层块排序键生成严格字典序递增的新 `orderKey`。 */
    private fun nextOrderKeyAfter(previous: String?): String = when {
        previous.isNullOrBlank() -> "a0"
        else -> "${previous}z"
    }

    /** 写入一个带时间戳的字符串型属性协议值。 */
    private fun MutableMap<PropertyId, NotePropertyValue>.putString(
        propertyId: PropertyId,
        value: String,
        updatedAt: String,
    ) {
        this[propertyId] = NotePropertyValue(
            value = JsonPrimitive(value),
            source = PropertyValueSource.USER,
            updatedAt = updatedAt,
        )
    }
}

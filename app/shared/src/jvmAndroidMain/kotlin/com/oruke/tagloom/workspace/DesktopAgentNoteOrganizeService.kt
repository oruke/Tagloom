package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentNoteOrganizer
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.ai.AgentProposalKind
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.AiStreamPort
import com.oruke.tagloom.core.ai.NoteOrganizeCandidateProperty
import com.oruke.tagloom.core.ai.NoteOrganizeCandidateTag
import com.oruke.tagloom.core.ai.NoteOrganizeInput
import com.oruke.tagloom.core.ai.NoteOrganizePlan
import com.oruke.tagloom.core.ai.WorkspaceConfig
import com.oruke.tagloom.core.domain.property.EffectivePropertyResolver
import com.oruke.tagloom.core.domain.property.PropertyValueValidator
import com.oruke.tagloom.core.domain.tag.TagResolution
import com.oruke.tagloom.core.domain.tag.TagResolver
import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.core.markdown.MarkdownImportOptions
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockDraft
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteNormalizer
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.platform.WorkspaceNote
import com.oruke.tagloom.platform.WorkspaceNoteOrganizeOutcome
import com.oruke.tagloom.platform.WorkspaceSaveAssistantNoteOutcome
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * 编排 ADR-020 双入口 AI 笔记整理能力：
 * 1. 「将助手回复存为新笔记」时自动利用已有工作区 Schema 补齐标题、笔记类型、属性/标签与排版（离线自动静默降级）；
 * 2. 「编辑页 ✦ AI 整理 / 保存后静默建议」在零磁盘写入前提下生成细粒度 [AgentMutationProposal]，交由 IDEA 风格原位 Diff 审阅。
 *
 * 隐私门禁：
 * - `LOCKED` 笔记绝对禁止发送给任何远程模型；
 * - 后台保存静默建议（`backgroundSilent = true`）仅对有效策略为 `ALLOW` 的笔记执行。
 *
 * @param session 当前已解锁的本地工作区会话。
 * @param apiKeyStore 本机安全凭据隔离存储。
 * @param streamPort 底层流式模型端口。
 * @param onCommitted 新建笔记落盘后的无明文刷新回调。
 */
internal class DesktopAgentNoteOrganizeService(
    private val session: DesktopWorkspaceSession,
    private val apiKeyStore: AgentApiKeyStore,
    private val streamPort: AiStreamPort,
    private val onCommitted: () -> Unit,
) {
    /**
     * 将 Agent 助手回复 Markdown 存为新笔记：优先使用可用模型整理元数据与排版，不可用或失败时无感降级为本地直接保存。
     *
     * @param markdown 助手回复原始 Markdown 文本。
     * @param fallbackTitle 无法使用 AI 时的本地兜底标题。
     * @return 新建笔记快照与是否经 AI 整理的摘要信息。
     */
    suspend fun saveAssistantMarkdownAsNewNote(
        markdown: String,
        fallbackTitle: String,
    ): WorkspaceSaveAssistantNoteOutcome {
        val cleanedMarkdown = markdown.trim()
        val safeFallbackTitle = fallbackTitle.trim().ifEmpty { "AI 笔记摘录" }.take(80)

        // 1. 收集工作区已有 Schema 与可用模型凭据（读锁内仅取脱敏元数据，网络调用绝不持锁）
        val catalogSnapshot = session.sessionMutex.withLock {
            session.requireWritable()
            loadOrganizeSchemaSnapshotLocked()
        }
        val endpoint = resolveOrganizeEndpoint(catalogSnapshot.config)

        // 2. 尝试调用 AI 整理引擎（异常或未配置模型时静默回退本地保存）
        val aiPlan = if (endpoint != null && cleanedMarkdown.isNotEmpty()) {
            AgentNoteOrganizer.organize(
                input = NoteOrganizeInput(
                    currentTitle = safeFallbackTitle,
                    markdownBody = cleanedMarkdown,
                    currentTagIds = emptyList(),
                    existingPropertyValues = emptyMap(),
                    availableTags = catalogSnapshot.candidateTags,
                    availableProperties = catalogSnapshot.candidateProperties,
                    allowStyleOptimization = true,
                    isNewNoteFromAssistant = true,
                ),
                model = endpoint.model,
                connection = endpoint.connection,
                resolvedApiKey = endpoint.resolvedApiKey,
                streamPort = streamPort,
            )
        } else {
            null
        }

        // 3. 合成规范化 Note 载荷（优先直接展开 AI 输出的原生 BlockDraft，离线或未返回时回退本地 Markdown 导入）
        val finalTitle = aiPlan?.suggestedTitle?.trim()?.takeIf(String::isNotEmpty) ?: safeFallbackTitle
        val now = session.timestampProvider()
        val nativeBlocks = aiPlan?.optimizedBlocks?.takeIf { it.isNotEmpty() }
        val baseNoteFromBody: Note = if (nativeBlocks != null) {
            Note(
                title = finalTitle,
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = BlockDraftCodec.expandToBlocks(
                    drafts = nativeBlocks,
                    parentId = null,
                    startingOrderIndex = 0,
                    blockIdFactory = { BlockId(session.idFactory()) },
                    tableElementIdFactory = session.idFactory,
                ),
            )
        } else {
            val finalMarkdown = aiPlan?.optimizedMarkdown?.trim()?.takeIf(String::isNotEmpty) ?: cleanedMarkdown
            MarkdownCodec.import(
                markdown = finalMarkdown,
                options = MarkdownImportOptions(
                    defaultTitle = finalTitle,
                    firstHeadingAsTitle = false,
                    importedAt = now,
                    blockIdFactory = { BlockId(session.idFactory()) },
                    tableIdFactory = session.idFactory,
                ),
            ).note
        }
        val matchedCustomTagId = aiPlan?.suggestedTagId
            ?.let(::TagId)
            ?.takeIf { it in catalogSnapshot.tagsById && it != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
        val directTagIds = buildList {
            add(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID)
            if (matchedCustomTagId != null) add(matchedCustomTagId)
        }
        val validatedProps = sanitizeAndMapProperties(
            rawProperties = aiPlan?.suggestedProperties.orEmpty(),
            propsById = catalogSnapshot.propsById,
            readonlyPropertyIds = catalogSnapshot.readonlyPropertyIdsFor(directTagIds),
            now = now,
        )
        val draftNote = NoteNormalizer.normalize(
            baseNoteFromBody.copy(
                title = finalTitle,
                directTagIds = directTagIds,
                propertyValues = validatedProps,
            ),
        )

        val stored = session.sessionMutex.withLock {
            session.requireWritable()
            val prepared = runCatching {
                DesktopAgentNoteSchemaService(session).prepare(draftNote, previous = null).note
            }.getOrElse {
                // 若极少数动态 Schema 变更导致校验失败，退回到仅保留标题与正文的安全新建笔记
                NoteNormalizer.normalize(
                    baseNoteFromBody.copy(
                        title = finalTitle,
                        directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                        propertyValues = emptyMap(),
                    ),
                )
            }
            session.saveNoteLocked(objectId = null, note = prepared, expectedRevision = null)
        }
        onCommitted()

        val organized = aiPlan != null && aiPlan.hasAnyChanges
        return WorkspaceSaveAssistantNoteOutcome(
            note = WorkspaceNote(
                id = stored.id,
                note = stored.snapshot.payload,
                revision = stored.snapshot.header.revision,
                createdAt = stored.snapshot.header.createdAt,
                updatedAt = stored.snapshot.header.updatedAt,
            ),
            organizedByAi = organized,
            summary = aiPlan?.summary?.takeIf { organized && it.isNotBlank() },
        )
    }

    /**
     * 对既有笔记执行 AI 分析并构造零磁盘写入的细粒度待审阅提案 [WorkspaceNoteOrganizeOutcome]。
     *
     * @param noteId 目标笔记稳定 ID。
     * @param allowStyleOptimization 是否允许输出正文排版优化项（保存后后台静默建议传 `false`）。
     * @param backgroundSilent 是否为保存后后台静默建议（为真时严格仅允许 `ALLOW` 笔记）。
     * @return 非空整理提案；无建议、无可用模型或被权限拦截时返回 `null`。
     */
    suspend fun organizeNoteAsProposal(
        noteId: ObjectId,
        allowStyleOptimization: Boolean = true,
        backgroundSilent: Boolean = false,
    ): WorkspaceNoteOrganizeOutcome? {
        if (SystemDatabaseDefinitions.isProtectedSystemPage(noteId)) return null

        // 1. 持锁读取目标笔记、策略与脱敏 Schema，随后释放锁再发起远程模型请求
        val snapshot = session.sessionMutex.withLock {
            session.requireOpen()
            val stored = session.loadActiveNotes().singleOrNull { it.id == noteId } ?: return null
            val policy = session.loadAiAccessPolicyResolver().resolveEffectiveNotePolicy(stored.snapshot.payload)
            if (policy == AiAccessPolicy.LOCKED) return null
            if (backgroundSilent && policy != AiAccessPolicy.ALLOW) return null
            val schemaSnap = loadOrganizeSchemaSnapshotLocked()
            val effectiveMap = resolveEffectivePropertyMap(stored.snapshot.payload, schemaSnap.tagsById, schemaSnap.propsById)
            val existingProps = effectiveMap.mapNotNull { (propId, elem) ->
                val def = schemaSnap.propsById[propId] ?: return@mapNotNull null
                val formatted = formatPropertyValue(elem, def)
                if (formatted == "（空）") null else propId.value to formatted
            }.toMap()
            NoteOrganizeContextSnapshot(
                stored = stored,
                schema = schemaSnap,
                effectiveMap = effectiveMap,
                existingPropSummaries = existingProps,
            )
        }

        val endpoint = resolveOrganizeEndpoint(snapshot.schema.config) ?: return null
        val currentNote = snapshot.stored.snapshot.payload
        val currentMarkdown = MarkdownCodec.export(currentNote, MarkdownExportMode.STANDARD).markdown.trim()
        val existingBlocksJson = if (allowStyleOptimization) {
            BlockDraftCodec.formatPrettyJson(BlockDraftCodec.fromBlocks(currentNote.blocks))
        } else {
            null
        }
        val currentCustomTagIds = currentNote.directTagIds
            .filter { it != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
            .map { it.value }

        // 2. 非持锁发起模型轻量 JSON 分析
        val plan = AgentNoteOrganizer.organize(
            input = NoteOrganizeInput(
                currentTitle = currentNote.title,
                markdownBody = currentMarkdown,
                existingBlocksJson = existingBlocksJson,
                currentTagIds = currentCustomTagIds,
                existingPropertyValues = snapshot.existingPropSummaries,
                availableTags = snapshot.schema.candidateTags,
                availableProperties = snapshot.schema.candidateProperties,
                allowStyleOptimization = allowStyleOptimization,
                isNewNoteFromAssistant = false,
            ),
            model = endpoint.model,
            connection = endpoint.connection,
            resolvedApiKey = endpoint.resolvedApiKey,
            streamPort = streamPort,
        ) ?: return null

        // 3. 将整理方案映射为与 Agent 提案同构的细粒度 AgentMutationProposal（绝不写盘）
        return buildProposalFromPlan(
            stored = snapshot.stored,
            schema = snapshot.schema,
            effectiveMap = snapshot.effectiveMap,
            plan = plan,
            allowStyleOptimization = allowStyleOptimization,
        )
    }

    /** 将校验后的 [NoteOrganizePlan] 转换为细粒度可逐项审阅与单块应用的 [AgentMutationProposal]。 */
    private suspend fun buildProposalFromPlan(
        stored: DesktopStoredNote,
        schema: OrganizeSchemaSnapshot,
        effectiveMap: Map<PropertyId, JsonElement?>,
        plan: NoteOrganizePlan,
        allowStyleOptimization: Boolean,
    ): WorkspaceNoteOrganizeOutcome? {
        val currentNote = stored.snapshot.payload
        val items = mutableListOf<AgentProposalItem>()
        var hasMetadataChanges = false
        var hasStyleChanges = false

        val suggestedTitle = plan.suggestedTitle?.trim()?.takeIf { it.isNotEmpty() && it != currentNote.title }
        if (suggestedTitle != null) {
            hasMetadataChanges = true
            items += AgentProposalItem(
                id = session.idFactory(),
                kind = AgentProposalItemKind.TITLE,
                toolLabel = "ai_organize",
                label = "优化笔记标题",
                oldPreview = currentNote.title,
                newPreview = suggestedTitle,
                newTitle = suggestedTitle,
            )
        }

        val currentCustomTagId = currentNote.directTagIds.firstOrNull { it != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
        val suggestedTagId = plan.suggestedTagId
            ?.let(::TagId)
            ?.takeIf { it in schema.tagsById && it != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID && it != currentCustomTagId }
        if (suggestedTagId != null) {
            val tagName = schema.tagsById[suggestedTagId]?.name ?: suggestedTagId.value
            val oldTagName = currentCustomTagId?.let { schema.tagsById[it]?.name ?: it.value } ?: "默认笔记"
            hasMetadataChanges = true
            items += AgentProposalItem(
                id = session.idFactory(),
                kind = AgentProposalItemKind.CUSTOM_TAG,
                toolLabel = "ai_organize",
                label = "匹配笔记类型",
                oldPreview = oldTagName,
                newPreview = tagName,
                newCustomTagId = suggestedTagId,
            )
        }

        val targetDirectTags = buildList {
            add(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID)
            val chosen = suggestedTagId ?: currentCustomTagId
            if (chosen != null) add(chosen)
        }
        val readonlyIds = schema.readonlyPropertyIdsFor(targetDirectTags)
        val now = session.timestampProvider()
        val sanitizedProps = sanitizeAndMapProperties(
            rawProperties = plan.suggestedProperties,
            propsById = schema.propsById,
            readonlyPropertyIds = readonlyIds,
            now = now,
        )
        sanitizedProps.forEach { (propId, propVal) ->
            val def = schema.propsById[propId] ?: return@forEach
            val oldJson = currentNote.propertyValues[propId]?.value ?: effectiveMap[propId]
            if (oldJson == propVal.value) return@forEach
            hasMetadataChanges = true
            items += AgentProposalItem(
                id = session.idFactory(),
                kind = AgentProposalItemKind.PROPERTY,
                toolLabel = "ai_organize",
                label = "属性 · ${def.name}",
                oldPreview = formatPropertyValue(oldJson, def),
                newPreview = formatPropertyValue(propVal.value, def),
                propertyId = propId,
                newPropertyValue = propVal.value,
            )
        }

        val optimizedBlocks = plan.optimizedBlocks?.takeIf { it.isNotEmpty() }
        val optimizedMd = plan.optimizedMarkdown?.trim()
        if (allowStyleOptimization && optimizedBlocks != null) {
            val blockPatchItems = buildFineGrainedNativeBlockDiffItems(
                currentNote = currentNote,
                optimizedDrafts = optimizedBlocks,
            )
            if (blockPatchItems.isNotEmpty()) {
                hasStyleChanges = true
                items += blockPatchItems
            }
        } else if (allowStyleOptimization && !optimizedMd.isNullOrEmpty()) {
            val blockPatchItems = buildFineGrainedBlockDiffItems(
                currentNote = currentNote,
                optimizedMarkdown = optimizedMd,
                now = now,
            )
            if (blockPatchItems.isNotEmpty()) {
                hasStyleChanges = true
                items += blockPatchItems
            }
        }

        if (items.isEmpty()) return null

        val schemaRevisions = session.sessionMutex.withLock {
            val loaded = session.schemaStore.load(session.unlocked)
            (loaded.tags.associate { it.header.objectId.value to it.header.revision.externalText() } +
                loaded.properties.associate { it.header.objectId.value to it.header.revision.externalText() })
        }
        val proposal = AgentMutationProposal(
            id = session.idFactory(),
            messageId = "ai-organize-${session.idFactory()}",
            kind = AgentProposalKind.PATCH_NOTE,
            noteId = stored.id,
            noteTitle = suggestedTitle ?: currentNote.title,
            expectedRevision = stored.snapshot.header.revision.externalText(),
            status = AgentProposalStatus.PENDING,
            items = items,
            schemaRevisions = schemaRevisions,
            createdAt = now,
            updatedAt = now,
        )
        return WorkspaceNoteOrganizeOutcome(
            summary = plan.summary.ifBlank { "已完成智能整理建议（${items.size} 项可审阅变更）" },
            proposal = proposal,
            hasMetadataChanges = hasMetadataChanges,
            hasStyleChanges = hasStyleChanges,
        )
    }

    /** 将优化后的原生 `BlockDraft` 树与现有顶层活动块树做首尾公共子树剪枝，生成最小细粒度原生块级补丁项。 */
    private fun buildFineGrainedNativeBlockDiffItems(
        currentNote: Note,
        optimizedDrafts: List<BlockDraft>,
    ): List<AgentProposalItem> {
        val oldTopBlocks = currentNote.blocks
            .filter { !it.deleted && it.parentId == null }
            .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
        val oldTopDrafts = oldTopBlocks.map { block -> BlockDraftCodec.subtreeFromBlock(block, currentNote.blocks) }
        if (oldTopDrafts == optimizedDrafts) return emptyList()

        var prefix = 0
        val minSize = minOf(oldTopDrafts.size, optimizedDrafts.size)
        while (prefix < minSize && oldTopDrafts[prefix] == optimizedDrafts[prefix]) {
            prefix += 1
        }
        var suffix = 0
        while (suffix < (minSize - prefix) &&
            oldTopDrafts[oldTopDrafts.size - 1 - suffix] == optimizedDrafts[optimizedDrafts.size - 1 - suffix]
        ) {
            suffix += 1
        }

        val oldMidBlocks = oldTopBlocks.subList(prefix, oldTopBlocks.size - suffix)
        val oldMidDrafts = oldTopDrafts.subList(prefix, oldTopDrafts.size - suffix)
        val newMidDrafts = optimizedDrafts.subList(prefix, optimizedDrafts.size - suffix)
        val result = mutableListOf<AgentProposalItem>()

        val pairCount = minOf(oldMidBlocks.size, newMidDrafts.size)
        for (i in 0 until pairCount) {
            val oldBlk = oldMidBlocks[i]
            val oldSingle = listOf(oldMidDrafts[i])
            val newSingle = listOf(newMidDrafts[i])
            val snippet = formatShortSnippet(oldBlk)
            result += AgentProposalItem(
                id = session.idFactory(),
                kind = AgentProposalItemKind.REPLACE_BLOCK,
                toolLabel = "ai_organize",
                label = if (snippet != null) "优化排版 · 「$snippet」" else "优化段落排版",
                oldPreview = BlockDraftCodec.toPlainSummary(oldSingle),
                newPreview = BlockDraftCodec.toPlainSummary(newSingle),
                targetBlockId = oldBlk.id,
                blocks = newSingle,
                oldBlocks = oldSingle,
            )
        }
        if (newMidDrafts.size > pairCount) {
            val extraDrafts = newMidDrafts.subList(pairCount, newMidDrafts.size)
            val extraSummary = BlockDraftCodec.toPlainSummary(extraDrafts)
            val anchor = oldMidBlocks.lastOrNull() ?: if (prefix > 0) oldTopBlocks[prefix - 1] else null
            if (anchor != null) {
                val snippet = formatShortSnippet(anchor)
                result += AgentProposalItem(
                    id = session.idFactory(),
                    kind = AgentProposalItemKind.INSERT_AFTER_BLOCK,
                    toolLabel = "ai_organize",
                    label = if (snippet != null) "在「$snippet」后补充结构内容" else "插入优化后的段落",
                    oldPreview = "",
                    newPreview = extraSummary,
                    targetBlockId = anchor.id,
                    blocks = extraDrafts,
                )
            } else {
                result += AgentProposalItem(
                    id = session.idFactory(),
                    kind = if (oldTopBlocks.isEmpty()) AgentProposalItemKind.APPEND_BLOCKS else AgentProposalItemKind.PREPEND_BLOCKS,
                    toolLabel = "ai_organize",
                    label = if (oldTopBlocks.isEmpty()) "生成结构化正文" else "在正文开头插入结构内容",
                    oldPreview = "",
                    newPreview = extraSummary,
                    blocks = extraDrafts,
                )
            }
        }
        if (oldMidBlocks.size > pairCount) {
            for (i in pairCount until oldMidBlocks.size) {
                val oldBlk = oldMidBlocks[i]
                val oldSingle = listOf(oldMidDrafts[i])
                val snippet = formatShortSnippet(oldBlk)
                result += AgentProposalItem(
                    id = session.idFactory(),
                    kind = AgentProposalItemKind.REMOVE_BLOCK,
                    toolLabel = "ai_organize",
                    label = if (snippet != null) "合并移除冗余段落 · 「$snippet」" else "移除冗余段落",
                    oldPreview = BlockDraftCodec.toPlainSummary(oldSingle),
                    newPreview = "",
                    targetBlockId = oldBlk.id,
                    oldBlocks = oldSingle,
                )
            }
        }
        return result
    }

    /** 将优化后的 Markdown 正文与现有活跃块做首尾公共块剪枝，生成最小细粒度块级补丁项。 */
    private fun buildFineGrainedBlockDiffItems(
        currentNote: Note,
        optimizedMarkdown: String,
        now: String,
    ): List<AgentProposalItem> {
        val oldBlocks = currentNote.blocks.filterNot(Block::deleted)
        val imported = MarkdownCodec.import(
            markdown = optimizedMarkdown,
            options = MarkdownImportOptions(
                defaultTitle = currentNote.title,
                firstHeadingAsTitle = false,
                importedAt = now,
                blockIdFactory = { BlockId(session.idFactory()) },
                tableIdFactory = session.idFactory,
            ),
        )
        val newBlocks = imported.note.blocks.filterNot(Block::deleted)
        val oldExports = oldBlocks.map(::exportSingleBlockMarkdown)
        val newExports = newBlocks.map(::exportSingleBlockMarkdown)
        if (oldExports == newExports) return emptyList()

        // 剪枝首尾完全相同的块，仅对真正发生变化的区间生成最小补丁项
        var prefix = 0
        val minSize = minOf(oldExports.size, newExports.size)
        while (prefix < minSize && oldExports[prefix] == newExports[prefix]) {
            prefix += 1
        }
        var suffix = 0
        while (suffix < (minSize - prefix) &&
            oldExports[oldExports.size - 1 - suffix] == newExports[newExports.size - 1 - suffix]
        ) {
            suffix += 1
        }

        val oldMidBlocks = oldBlocks.subList(prefix, oldBlocks.size - suffix)
        val oldMidTexts = oldExports.subList(prefix, oldExports.size - suffix)
        val newMidTexts = newExports.subList(prefix, newExports.size - suffix)
        val result = mutableListOf<AgentProposalItem>()

        val pairCount = minOf(oldMidBlocks.size, newMidTexts.size)
        for (i in 0 until pairCount) {
            val oldBlk = oldMidBlocks[i]
            val snippet = formatShortSnippet(oldBlk)
            result += AgentProposalItem(
                id = session.idFactory(),
                kind = AgentProposalItemKind.REPLACE_BLOCK,
                toolLabel = "ai_organize",
                label = if (snippet != null) "优化排版 · 「$snippet」" else "优化段落排版",
                oldPreview = oldMidTexts[i],
                newPreview = newMidTexts[i],
                targetBlockId = oldBlk.id,
                markdown = newMidTexts[i],
            )
        }
        if (newMidTexts.size > pairCount) {
            val extraMarkdown = newMidTexts.subList(pairCount, newMidTexts.size).joinToString("\n\n")
            val anchor = oldMidBlocks.lastOrNull() ?: if (prefix > 0) oldBlocks[prefix - 1] else null
            if (anchor != null) {
                val snippet = formatShortSnippet(anchor)
                result += AgentProposalItem(
                    id = session.idFactory(),
                    kind = AgentProposalItemKind.INSERT_AFTER_BLOCK,
                    toolLabel = "ai_organize",
                    label = if (snippet != null) "在「$snippet」后补充结构内容" else "插入优化后的段落",
                    oldPreview = "",
                    newPreview = extraMarkdown,
                    targetBlockId = anchor.id,
                    markdown = extraMarkdown,
                )
            } else {
                result += AgentProposalItem(
                    id = session.idFactory(),
                    kind = if (oldBlocks.isEmpty()) AgentProposalItemKind.APPEND_BLOCKS else AgentProposalItemKind.PREPEND_BLOCKS,
                    toolLabel = "ai_organize",
                    label = if (oldBlocks.isEmpty()) "生成结构化正文" else "在正文开头插入结构内容",
                    oldPreview = "",
                    newPreview = extraMarkdown,
                    markdown = extraMarkdown,
                )
            }
        }
        if (oldMidBlocks.size > pairCount) {
            for (i in pairCount until oldMidBlocks.size) {
                val oldBlk = oldMidBlocks[i]
                val snippet = formatShortSnippet(oldBlk)
                result += AgentProposalItem(
                    id = session.idFactory(),
                    kind = AgentProposalItemKind.REMOVE_BLOCK,
                    toolLabel = "ai_organize",
                    label = if (snippet != null) "合并移除冗余段落 · 「$snippet」" else "移除冗余段落",
                    oldPreview = oldMidTexts[i],
                    newPreview = "",
                    targetBlockId = oldBlk.id,
                )
            }
        }
        return result
    }

    /** 持锁加载整理所需的脱敏 Schema 目录与工作区 AI 配置快照（严禁在锁内调用带锁的 `loadWorkspaceConfig`）。 */
    private suspend fun loadOrganizeSchemaSnapshotLocked(): OrganizeSchemaSnapshot {
        val schema = session.schemaStore.load(session.unlocked)
        val config = session.configStore.load(session.unlocked).snapshot?.payload ?: WorkspaceConfig()
        val tagsById = schema.tags.associate { it.payload.id to it.payload }
        val propsById = schema.properties.associate { it.payload.id to it.payload }
        val ownerMap = mutableMapOf<PropertyId, MutableList<String>>()
        schema.tags.forEach { snap ->
            val tag = snap.payload
            tag.propertyBindings.forEach { binding ->
                if (!binding.readonly) {
                    ownerMap.getOrPut(binding.propertyId) { mutableListOf() }.add(tag.id.value)
                }
            }
        }
        val candidateTags = schema.tags.map { it.payload }
            .filter { it.id != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID && it.id.value != "memory" }
            .map { tag ->
                NoteOrganizeCandidateTag(
                    tagId = tag.id.value,
                    name = tag.name,
                    description = tag.propertyBindings
                        .mapNotNull { propsById[it.propertyId]?.name }
                        .take(5)
                        .joinToString("、"),
                )
            }
        val candidateProps = schema.properties.map { it.payload }
            .filter { it.type != PropertyTypes.FORMULA }
            .map { prop ->
                NoteOrganizeCandidateProperty(
                    propertyId = prop.id.value,
                    name = prop.name,
                    type = prop.type,
                    options = prop.options.map { it.label },
                    ownerTagIds = ownerMap[prop.id].orEmpty(),
                )
            }
        return OrganizeSchemaSnapshot(
            config = config,
            tagsById = tagsById,
            propsById = propsById,
            candidateTags = candidateTags,
            candidateProperties = candidateProps,
        )
    }

    /** 解析可用于轻量整理的模型端点与本机密钥；未配置可用模型或缺少凭据时返回 `null`。 */
    private fun resolveOrganizeEndpoint(config: WorkspaceConfig): OrganizeModelEndpoint? {
        val preferredId = config.preferences.defaultModelId
            ?.takeIf { id -> config.models.any { it.id == id && it.enabled } }
            ?: config.preferences.titleModelId?.takeIf { id -> config.models.any { it.id == id && it.enabled } }
            ?: config.models.firstOrNull { it.enabled }?.id
            ?: return null
        val model = config.models.firstOrNull { it.id == preferredId && it.enabled } ?: return null
        val connection = config.connections.firstOrNull { it.connectionId == model.connectionId } ?: return null
        val resolvedKey = if (connection.authMode == AiAuthMode.NONE) {
            null
        } else {
            apiKeyStore.resolveForRequest(session.workspaceId, connection)?.takeIf(String::isNotBlank) ?: return null
        }
        return OrganizeModelEndpoint(model = model, connection = connection, resolvedApiKey = resolvedKey)
    }

    /** 将模型返回的属性映射按工作区真实选项 ID 规范化，并用 [PropertyValueValidator] 严格过滤。 */
    private fun sanitizeAndMapProperties(
        rawProperties: Map<String, JsonElement>,
        propsById: Map<PropertyId, PropertyDefinition>,
        readonlyPropertyIds: Set<PropertyId>,
        now: String,
    ): Map<PropertyId, NotePropertyValue> {
        val result = linkedMapOf<PropertyId, NotePropertyValue>()
        rawProperties.forEach { (rawId, rawVal) ->
            val propId = PropertyId(rawId)
            if (propId in readonlyPropertyIds) return@forEach
            val def = propsById[propId] ?: return@forEach
            val mapped = mapSelectOptionIds(def, rawVal) ?: return@forEach
            if (!PropertyValueValidator.accepts(mapped, def)) return@forEach
            result[propId] = NotePropertyValue(
                value = mapped,
                source = PropertyValueSource.USER,
                sourceTagId = null,
                overridden = true,
                updatedAt = now,
            )
        }
        return result
    }

    /** 将 SELECT / MULTI_SELECT 属性的人类可读选项标签映射为真实 `option.id`。 */
    private fun mapSelectOptionIds(def: PropertyDefinition, raw: JsonElement): JsonElement? = when (def.type) {
        PropertyTypes.SELECT -> {
            val text = (raw as? JsonPrimitive)?.content?.trim().orEmpty()
            if (text.isEmpty()) null else {
                val matched = def.options.firstOrNull { it.id == text || it.label.equals(text, ignoreCase = true) }
                matched?.let { JsonPrimitive(it.id) }
            }
        }
        PropertyTypes.MULTI_SELECT -> {
            val rawItems = (raw as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }.orEmpty()
            val mappedIds = rawItems.mapNotNull { token ->
                def.options.firstOrNull { it.id == token || it.label.equals(token, ignoreCase = true) }?.id
            }.distinct()
            if (mappedIds.isEmpty()) null else JsonArray(mappedIds.map(::JsonPrimitive))
        }
        else -> raw
    }

    /** 导出单块规范化 Markdown 文本用于精准对比与预览。 */
    private fun exportSingleBlockMarkdown(block: Block): String = MarkdownCodec.export(
        note = Note(
            title = "t",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            blocks = listOf(block),
        ),
        mode = MarkdownExportMode.STANDARD,
    ).markdown.trim()

    /** 提取段落可读短摘录，避免出现生硬技术编号。 */
    private fun formatShortSnippet(block: Block): String? {
        val clean = block.extractPlainText().orEmpty().replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return null
        return if (clean.length <= 18) clean else "${clean.take(18)}…"
    }

    /** 解析笔记的有效属性映射。 */
    private fun resolveEffectivePropertyMap(
        note: Note,
        tagsById: Map<TagId, TagDefinition>,
        propsById: Map<PropertyId, PropertyDefinition>,
    ): Map<PropertyId, JsonElement?> {
        val resolution = TagResolver(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID)
            .resolve(note.directTagIds, tagsById) as? TagResolution.Success ?: return emptyMap()
        return EffectivePropertyResolver().resolve(note, resolution, tagsById, propsById)
            .properties.associate { it.propertyId to it.value }
    }

    /** 格式化属性值为人类可读文本。 */
    private fun formatPropertyValue(value: JsonElement?, def: PropertyDefinition?): String {
        if (value == null || value == JsonNull) return "（空）"
        if (def != null && def.type == PropertyTypes.SELECT) {
            val id = (value as? JsonPrimitive)?.content
            return def.options.firstOrNull { it.id == id }?.label ?: id.orEmpty()
        }
        if (def != null && def.type == PropertyTypes.MULTI_SELECT && value is JsonArray) {
            val labels = value.mapNotNull { elem ->
                val id = (elem as? JsonPrimitive)?.content ?: return@mapNotNull null
                def.options.firstOrNull { it.id == id }?.label ?: id
            }
            return if (labels.isEmpty()) "（空）" else labels.joinToString("、")
        }
        return when (value) {
            is JsonPrimitive -> value.content
            else -> CanonicalJson.encodeToString(JsonElement.serializer(), value)
        }
    }
}

/** 封装单次整理任务解析出的可用模型与凭据端点。 */
private data class OrganizeModelEndpoint(
    /** 选定的可用模型配置。 */
    val model: AiModelConfig,
    /** 模型所属 Provider 连接。 */
    val connection: AiProviderConnection,
    /** 已在内存解析的 API Key；免密模式为空。 */
    val resolvedApiKey: String?,
)

/** 封装整理阶段的工作区脱敏 Schema 与配置快照。 */
private data class OrganizeSchemaSnapshot(
    /** 工作区 AI 运行配置快照。 */
    val config: WorkspaceConfig,
    /** 全部笔记类型定义映射。 */
    val tagsById: Map<TagId, TagDefinition>,
    /** 全部属性定义映射。 */
    val propsById: Map<PropertyId, PropertyDefinition>,
    /** 可供 AI 匹配的自定义笔记类型候选列表。 */
    val candidateTags: List<NoteOrganizeCandidateTag>,
    /** 可供 AI 补齐的可写属性候选列表。 */
    val candidateProperties: List<NoteOrganizeCandidateProperty>,
) {
    /** 计算目标笔记类型组合下所有只读或公式属性 ID 集合。 */
    fun readonlyPropertyIdsFor(directTagIds: List<TagId>): Set<PropertyId> {
        val result = mutableSetOf<PropertyId>()
        propsById.values.filter { it.type == PropertyTypes.FORMULA }.forEach { result += it.id }
        val resolution = TagResolver(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID)
            .resolve(directTagIds, tagsById) as? TagResolution.Success ?: return result
        resolution.tags.forEach { resolved ->
            tagsById[resolved.tagId]?.propertyBindings?.forEach { binding ->
                if (binding.readonly) result += binding.propertyId
            }
        }
        return result
    }
}

/** 封装对既有笔记执行 AI 整理前在读锁内采集的上下文快照。 */
private data class NoteOrganizeContextSnapshot(
    /** 当前权威笔记快照。 */
    val stored: DesktopStoredNote,
    /** 工作区脱敏 Schema 快照。 */
    val schema: OrganizeSchemaSnapshot,
    /** 目标笔记的有效继承属性值映射。 */
    val effectiveMap: Map<PropertyId, JsonElement?>,
    /** 目标笔记已填写属性的可读摘要映射。 */
    val existingPropSummaries: Map<String, String>,
)

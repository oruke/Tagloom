package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.ai.AgentAutoAppliedChange
import com.oruke.tagloom.core.ai.AgentAutoWriteOutcome
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.ai.AgentProposalKind
import com.oruke.tagloom.core.ai.AgentRawSourceCandidate
import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.NoteFineGrainedPatchService
import com.oruke.tagloom.core.external.ExternalCallException
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.LinkNotePolicy
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteNormalizer
import com.oruke.tagloom.core.model.NoteValidator
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TransactionId
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.transaction.AgentProposalCommitTransactionService
import com.oruke.tagloom.core.transaction.AgentThreadSnapshotTransactionRequest
import com.oruke.tagloom.core.transaction.NoteSnapshotTransactionRequest
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 负责 `AgentWriteMode.AUTO_APPLY` 模式下普通笔记的受控自动直写与单步一键撤销。
 *
 * 安全不变量：
 * 1. 直写前完全复用 [DesktopAgentProposalPreviewBuilder] 校验 `AiAccessPolicy`（`LOCKED` 强制阻断、`REFERENCE_ONLY` 需显式引用）、
 *    `expectedRevision`、Schema 约束与 `LinkNotePolicy`，严禁绕过任何领域门禁；
 * 2. 落盘严格经由 `TransactionCoordinator` 确认，并在落盘前把完整旧快照 JSON 保存进加密 `AgentThread` 的 [AgentAutoAppliedChange]；
 * 3. 用户点击一键撤销时，将旧快照恢复（或对本次新建笔记执行 tombstone 软删除）与 `change.undone = true` 在单次原子事务中确认，且不改变 `lastMessageAt`。
 *
 * @param session 当前已解锁的本地工作区会话。
 * @param contextResolver 内置检索范围与访问策略门禁解析器。
 * @param onCommitted 笔记或会话发生确认写入后的无明文 UI 刷新回调。
 */
internal class DesktopAgentAutoApplyService(
    private val session: DesktopWorkspaceSession,
    private val contextResolver: DesktopAgentHarnessContextResolver,
    private val onCommitted: () -> Unit = {},
) {
    /** 复用统一写工具校验与提案项构建器。 */
    private val previewBuilder = DesktopAgentProposalPreviewBuilder(session, contextResolver)

    /**
     * 在持有 `sessionMutex` 的前提下校验并立即原子落盘单次普通笔记写入，同时生成可单步撤销记录。
     *
     * @param callId 模型工具调用 ID。
     * @param tool 写工具枚举（`CREATE_NOTE` / `PATCH_NOTE_BLOCKS` / `UPDATE_NOTE_METADATA`）。
     * @param argumentsJson 模型传入的原始参数 JSON。
     * @param assistantMessageId 所属助手回复消息 ID。
     * @param retrievalScope 当前激活检索暴露范围。
     * @param activeRefs 当前轮次有效的 `@` 引用列表。
     * @return 直写工具 JSON 响应、可撤销变更记录、来源候选与轨迹记录。
     */
    suspend fun executeAutoApplyLocked(
        callId: String,
        tool: AgentToolName,
        argumentsJson: String,
        assistantMessageId: String,
        retrievalScope: AiRetrievalScope,
        activeRefs: List<AgentContextRef>,
    ): AgentAutoWriteOutcome {
        val toolWire = tool.name.lowercase()
        // 1. 先复用提案预演完成全部策略、revision、块锚点与 Schema 校验
        val preview = previewBuilder.prepareWriteProposalLocked(
            callId = callId,
            tool = tool,
            argumentsJson = argumentsJson,
            assistantMessageId = assistantMessageId,
            retrievalScope = retrievalScope,
            activeRefs = activeRefs,
        )
        val proposal = preview.proposal ?: return AgentAutoWriteOutcome(
            resultJson = preview.resultJson,
            change = null,
            sources = emptyList(),
            trace = preview.trace,
        )
        return try {
            session.requireWritable()
            if (SystemDatabaseDefinitions.isProtectedSystemPage(proposal.noteId)) {
                throw ExternalCallException("protected_system_page")
            }
            val allNoteSnapshots = session.projection.loadSnapshots()
            val previousSnapshot = allNoteSnapshots.singleOrNull { it.header.objectId == proposal.noteId }
            val createdNew = proposal.kind == AgentProposalKind.CREATE_NOTE
            val baseNote = if (createdNew) {
                if (previousSnapshot != null) throw ExternalCallException("revision_conflict")
                val initialTitle = proposal.items.firstOrNull { it.kind == AgentProposalItemKind.TITLE }?.newTitle
                    ?: proposal.noteTitle
                Note(title = initialTitle, directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID))
            } else {
                val activePrevious = previousSnapshot?.takeUnless { it.header.deleted }
                    ?: throw ExternalCallException("not_found")
                if (activePrevious.header.revision.externalText() != proposal.expectedRevision) {
                    throw ExternalCallException("revision_conflict")
                }
                val policy = session.loadAiAccessPolicyResolver().resolveEffectiveNotePolicy(activePrevious.payload)
                if (policy == AiAccessPolicy.LOCKED) {
                    throw ExternalCallException("ai_access_policy_locked")
                }
                activePrevious.payload
            }

            // 2. 合成、规范化并通过完整 NoteValidator + Schema + LinkNotePolicy 门禁
            val committedAt = session.timestampProvider()
            val synthesized = NoteFineGrainedPatchService.applyAcceptedProposalItems(
                baseNote = baseNote,
                acceptedItems = proposal.items,
                updatedAt = committedAt,
                blockIdFactory = { BlockId(session.idFactory()) },
                tableIdFactory = session.idFactory,
            )
            val normalized = NoteNormalizer.normalize(synthesized)
            if (normalized.title.isBlank() || normalized.title.length > 4096 || normalized.blocks.size > 5000 ||
                NoteValidator.validate(normalized).isNotEmpty()
            ) {
                throw ExternalCallException("note_invalid")
            }
            val schemaValidated = DesktopAgentNoteSchemaService(session).prepare(normalized, previousSnapshot?.payload)
            val cleanedProps = schemaValidated.note.copy(
                propertyValues = schemaValidated.note.propertyValues.filterValues { it.value != JsonNull },
            )
            val withRoot = if (previousSnapshot == null && WorkspaceDefaults.DEFAULT_NOTE_TAG_ID !in cleanedProps.directTagIds) {
                cleanedProps.copy(directTagIds = cleanedProps.directTagIds + WorkspaceDefaults.DEFAULT_NOTE_TAG_ID)
            } else {
                cleanedProps
            }
            if (LinkNoteSchemas.TYPE_ID in withRoot.directTagIds) {
                val catalog = session.schemaStore.load(session.unlocked)
                LinkNotePolicy.validate(
                    withRoot,
                    catalog.properties.firstOrNull { it.payload.id == LinkNoteSchemas.GROUP_ID }?.payload,
                )
            }
            val finalPayload = LinkNotePolicy.protectManualEdits(previousSnapshot?.payload, withRoot)

            // 3. 记录修改前权威快照 JSON（位于加密会话内），并通过统一事务原子落盘
            val previousJson = if (createdNew) {
                null
            } else {
                CanonicalJson.encodeToString(Note.serializer(), requireNotNull(previousSnapshot).payload)
            }
            val savedNote = session.saveNoteLocked(
                objectId = proposal.noteId,
                note = finalPayload,
                expectedRevision = previousSnapshot?.header?.revision,
            )
            onCommitted()

            val committedRevText = savedNote.snapshot.header.revision.externalText()
            val summary = if (createdNew) {
                "已自动新建笔记「${finalPayload.title}」"
            } else {
                "已自动更新「${finalPayload.title}」（${proposal.items.size} 处变更）"
            }
            val change = AgentAutoAppliedChange(
                id = "auto-${session.idFactory()}",
                messageId = assistantMessageId,
                toolName = toolWire,
                noteId = savedNote.id,
                noteTitle = finalPayload.title,
                summary = summary,
                createdNewNote = createdNew,
                previousNoteSnapshotJson = previousJson,
                committedRevision = committedRevText,
                createdAt = committedAt,
                undone = false,
            )
            val resultJson = CanonicalJson.encodeToString(
                JsonObject.serializer(),
                buildJsonObject {
                    put("status", "applied")
                    put("changeId", change.id)
                    put("noteId", savedNote.id.value)
                    put("title", finalPayload.title)
                    put("revision", committedRevText)
                    put("itemCount", proposal.items.size)
                },
            )
            AgentAutoWriteOutcome(
                resultJson = resultJson,
                change = change,
                sources = listOf(
                    AgentRawSourceCandidate(
                        noteId = savedNote.id,
                        noteTitle = finalPayload.title,
                        blockId = null,
                        revision = committedRevText,
                        excerpt = summary,
                    ),
                ),
                trace = AgentToolTrace(
                    callId = callId,
                    toolName = toolWire,
                    summary = summary,
                    readNoteCount = 1,
                    autoAppliedChangeId = change.id,
                ),
            )
        } catch (err: ExternalCallException) {
            val skipped = if (err.code.contains("ai_access_policy")) 1 else 0
            AgentAutoWriteOutcome(
                resultJson = """{"error":"${err.code}"}""",
                change = null,
                sources = emptyList(),
                trace = AgentToolTrace(
                    callId = callId,
                    toolName = toolWire,
                    summary = "自动直写被拦截 (${err.code})",
                    skippedProtectedCount = skipped,
                    succeeded = false,
                ),
            )
        }
    }

    /**
     * 对指定自动直写记录执行单步原子撤销（恢复修改前快照或软删除本次新建笔记），并保持会话 `lastMessageAt` 不变。
     *
     * @param threadId 所属会话 ID。
     * @param changeId 待撤销的 [AgentAutoAppliedChange.id]。
     * @param incognitoThreads 当前会话的无痕内存映射。
     * @return 更新标记 `undone = true` 后的最新会话条目。
     */
    suspend fun undoAutoAppliedChange(
        threadId: ObjectId,
        changeId: String,
        incognitoThreads: ConcurrentHashMap<ObjectId, AgentThread>,
    ): WorkspaceAgentThreadEntry = session.sessionMutex.withLock {
        session.requireWritable()
        val incognitoExisting = incognitoThreads[threadId]
        val threadSnapshot = if (incognitoExisting == null) {
            session.threadStore.loadAll(session.unlocked).rawById[threadId]?.takeUnless { it.header.deleted }
                ?: throw ExternalCallException("thread_not_found")
        } else {
            null
        }
        val currentThread = incognitoExisting ?: requireNotNull(threadSnapshot).payload
        val targetChange = currentThread.autoAppliedChanges.firstOrNull { it.id == changeId }
            ?: throw ExternalCallException("auto_change_not_found")
        if (targetChange.undone) {
            return@withLock WorkspaceAgentThreadEntry(
                thread = currentThread,
                incognito = incognitoExisting != null,
                revision = threadSnapshot?.header?.revision,
            )
        }

        val currentNoteSnapshot = session.projection.loadSnapshots()
            .singleOrNull { it.header.objectId == targetChange.noteId }
            ?.takeUnless { it.header.deleted }
        val committedAt = session.timestampProvider()
        val updatedThread = currentThread.copy(
            autoAppliedChanges = currentThread.autoAppliedChanges.map { ch ->
                if (ch.id == changeId) ch.copy(undone = true) else ch
            },
        )

        // 若目标笔记仍存活，将其回滚与会话撤销标志置于同一次原子确认事务中
        if (currentNoteSnapshot != null) {
            val policy = session.loadAiAccessPolicyResolver().resolveEffectiveNotePolicy(currentNoteSnapshot.payload)
            if (policy == AiAccessPolicy.LOCKED) {
                throw ExternalCallException("ai_access_policy_locked")
            }
            val restoreNote = if (targetChange.createdNewNote) {
                currentNoteSnapshot.payload
            } else {
                val prevJson = targetChange.previousNoteSnapshotJson
                    ?: throw ExternalCallException("undo_snapshot_missing")
                NoteNormalizer.normalize(CanonicalJson.format.decodeFromString(Note.serializer(), prevJson))
            }
            val txId = TransactionId(session.idFactory())
            val noteSeq = session.nextActorSequence
            val noteRequest = NoteSnapshotTransactionRequest(
                objectId = targetChange.noteId,
                note = restoreNote,
                previousSnapshot = currentNoteSnapshot,
                actorId = session.actorId,
                actorSequence = noteSeq,
                transactionId = txId,
                hybridLogicalTime = session.hybridClock.next(),
                committedAt = committedAt,
                deleted = targetChange.createdNewNote,
            )
            val threadRequest = if (incognitoExisting != null) {
                null
            } else {
                AgentThreadSnapshotTransactionRequest(
                    objectId = updatedThread.id,
                    thread = updatedThread,
                    previousSnapshot = threadSnapshot,
                    actorId = session.actorId,
                    actorSequence = noteSeq + 1L,
                    transactionId = txId,
                    hybridLogicalTime = session.hybridClock.next(),
                    committedAt = committedAt,
                    deleted = false,
                )
            }
            val composite = AgentProposalCommitTransactionService(
                cryptoProvider = session.threadStore.cryptoProvider,
                workspaceManifestService = session.manifestService,
                transactionCoordinator = session.transactionCoordinator,
                noteTransactionService = session.noteTransactionService,
                threadTransactionService = session.threadStore.transactionService,
            )
            val commitResult = try {
                composite.commit(session.unlocked, noteRequest, threadRequest)
            } catch (error: Throwable) {
                runCatching { session.refreshManifest() }
                throw error
            }
            session.nextActorSequence += if (incognitoExisting != null) 1L else 2L
            session.refreshManifest(commitResult.encryptedManifest)
            onCommitted()
            return@withLock if (incognitoExisting != null) {
                incognitoThreads[threadId] = updatedThread
                WorkspaceAgentThreadEntry(updatedThread, incognito = true, revision = null)
            } else {
                val savedSnap = requireNotNull(commitResult.threadSnapshot)
                WorkspaceAgentThreadEntry(savedSnap.payload, incognito = false, revision = savedSnap.header.revision)
            }
        }

        // 若目标笔记已被手动删除，仅更新撤销标志避免悬空按钮
        if (incognitoExisting != null) {
            incognitoThreads[threadId] = updatedThread
            WorkspaceAgentThreadEntry(updatedThread, incognito = true, revision = null)
        } else {
            val saved = session.threadStore.save(
                unlocked = session.unlocked,
                thread = updatedThread,
                actorId = session.actorId,
                actorSequence = session.nextActorSequence++,
                transactionId = TransactionId(session.idFactory()),
                hybridLogicalTime = session.hybridClock.next(),
                committedAt = committedAt,
            )
            session.refreshManifest(saved.encryptedManifest)
            onCommitted()
            WorkspaceAgentThreadEntry(saved.snapshot.payload, incognito = false, revision = saved.snapshot.header.revision)
        }
    }
}

package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AgentContextBreakdown
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.external.ExternalCallException
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteNormalizer
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.TransactionId
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.transaction.NoteSnapshotTransactionRequest
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.platform.WorkspaceAgentTurnRollbackOutcome
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.withLock

/**
 * 负责撤回 Agent 会话最后一轮问答并安全回滚本轮 `AUTO_APPLY` 笔记改动的原子编排服务。
 *
 * 严格遵循以下安全边界：
 * 1. 仅允许撤回会话的最后一轮（禁止越过已有上下文压缩游标边界）；
 * 2. 对本轮产生的未撤销 `AUTO_APPLY` 直写按笔记聚合：仅当目标笔记当前 `revision` 仍等于本轮最后一次直写的 `committedRevision`
 *    且策略非 `LOCKED` 时才恢复至本轮修改前快照（或软删除本轮新建笔记），绝不覆盖用户事后的手动二次编辑；
 * 3. 本轮中已手动采纳的 `REVIEW` 提案保留用户已确认的笔记内容，仅在返回摘要中提示；
 * 4. 所有写盘均经由 `TransactionCoordinator` 确认并同步刷新 manifest 与无明文变更回调。
 *
 * @param session 当前已解锁的本地工作区会话。
 * @param onCommitted 笔记或会话发生确认写入后的无明文刷新回调。
 */
internal class DesktopAgentTurnRollbackService(
    private val session: DesktopWorkspaceSession,
    private val onCommitted: () -> Unit = {},
) {
    /**
     * 撤回指定会话的最后一轮消息、清理本轮提案并按冲突保护规则回滚本轮自动直写改动。
     *
     * @param threadId 目标会话对象 ID。
     * @param incognitoThreads 当前会话的无痕内存映射。
     * @return 更新后的会话条目、原提问与引用载荷以及回滚/跳过明细。
     */
    suspend fun rollbackLastTurn(
        threadId: ObjectId,
        incognitoThreads: ConcurrentHashMap<ObjectId, AgentThread>,
    ): WorkspaceAgentTurnRollbackOutcome = session.sessionMutex.withLock {
        session.requireWritable()
        val incognitoExisting = incognitoThreads[threadId]
        val threadSnapshot = if (incognitoExisting == null) {
            session.threadStore.loadAll(session.unlocked).rawById[threadId]?.takeUnless { it.header.deleted }
                ?: throw ExternalCallException("thread_not_found")
        } else {
            null
        }
        val currentThread = incognitoExisting ?: requireNotNull(threadSnapshot).payload
        val lastUserIdx = currentThread.messages.indexOfLast { it.role == AiChatRole.USER }
        if (lastUserIdx < 0) {
            throw IllegalStateException("no_turn_to_rollback")
        }

        // 1. 防止撤回越过压缩游标导致悬挂 compaction 引用
        val blocksCompaction = currentThread.compactions.any { comp ->
            val cursorIdx = currentThread.messages.indexOfFirst { it.id == comp.upToMessageId }
            cursorIdx >= lastUserIdx
        }
        if (blocksCompaction) {
            throw IllegalStateException("turn_already_compacted")
        }

        val removedMessages = currentThread.messages.subList(lastUserIdx, currentThread.messages.size)
        val removedIds = removedMessages.mapTo(linkedSetOf()) { it.id }
        val originalUserMessage = removedMessages.first()
        val remainingMessages = currentThread.messages.subList(0, lastUserIdx)

        // 2. 按笔记聚合本轮未撤销的 AUTO_APPLY 改动；仅当 revision 未被人工二次改写且未 LOCKED 时回滚到本轮前状态
        val turnAutoChanges = currentThread.autoAppliedChanges.filter { it.messageId in removedIds && !it.undone }
        val groupedByNote = turnAutoChanges.groupBy { it.noteId }
        val skippedManualEditNotes = linkedSetOf<String>()
        var revertedNoteCount = 0
        val committedAt = session.timestampProvider()

        groupedByNote.entries.toList().reversed().forEach { (noteId, changesForNote) ->
            val earliest = changesForNote.first()
            val latest = changesForNote.last()
            val currentNoteSnapshot = session.projection.loadSnapshots()
                .singleOrNull { it.header.objectId == noteId }
                ?.takeUnless { it.header.deleted }
            if (currentNoteSnapshot == null) {
                return@forEach
            }
            val policy = session.loadAiAccessPolicyResolver().resolveEffectiveNotePolicy(currentNoteSnapshot.payload)
            if (policy == AiAccessPolicy.LOCKED) {
                skippedManualEditNotes += latest.noteTitle.ifBlank { currentNoteSnapshot.payload.title.ifBlank { "未命名笔记" } }
                return@forEach
            }
            val currentRevision = currentNoteSnapshot.header.revision.externalText()
            if (currentRevision != latest.committedRevision) {
                // 目标笔记在本轮直写后已被用户手动二次编辑或另有写入：严格保留人工内容，绝不强行覆盖。
                skippedManualEditNotes += currentNoteSnapshot.payload.title.ifBlank { latest.noteTitle.ifBlank { "未命名笔记" } }
                return@forEach
            }
            val restoreNote = if (earliest.createdNewNote) {
                currentNoteSnapshot.payload
            } else {
                val prevJson = earliest.previousNoteSnapshotJson
                if (prevJson == null) {
                    skippedManualEditNotes += currentNoteSnapshot.payload.title.ifBlank { latest.noteTitle.ifBlank { "未命名笔记" } }
                    return@forEach
                }
                NoteNormalizer.normalize(CanonicalJson.format.decodeFromString(Note.serializer(), prevJson))
            }
            val noteResult = session.noteTransactionService.commit(
                unlocked = session.unlocked,
                request = NoteSnapshotTransactionRequest(
                    objectId = noteId,
                    note = restoreNote,
                    previousSnapshot = currentNoteSnapshot,
                    actorId = session.actorId,
                    actorSequence = session.nextActorSequence++,
                    transactionId = TransactionId(session.idFactory()),
                    hybridLogicalTime = session.hybridClock.next(),
                    committedAt = committedAt,
                    deleted = earliest.createdNewNote,
                ),
            )
            session.refreshManifest(noteResult.encryptedManifest)
            revertedNoteCount += 1
        }

        // 3. 记录本轮中已被手动采纳的提案并清理挂在本轮消息上的提案与自动直写台账
        val removedProposals = currentThread.proposals.filter { it.messageId in removedIds }
        val preservedAppliedProposalNotes = removedProposals
            .filter { it.status == AgentProposalStatus.APPLIED }
            .map { it.noteTitle.ifBlank { "未命名笔记" } }
            .distinct()

        val updatedDraft = currentThread.copy(
            lastMessageAt = remainingMessages.lastOrNull()?.createdAt ?: currentThread.createdAt,
            messages = remainingMessages,
            proposals = currentThread.proposals.filterNot { it.messageId in removedIds },
            autoAppliedChanges = currentThread.autoAppliedChanges.filterNot { it.messageId in removedIds },
            latestContextBreakdown = if (remainingMessages.isEmpty()) {
                AgentContextBreakdown()
            } else {
                currentThread.latestContextBreakdown
            },
        )
        val updatedThread = updatedDraft.copy(cumulativeUsage = updatedDraft.recomputeCumulativeUsage())

        // 4. 提交更新后的会话快照（无痕会话仅更新内存）
        val finalEntry = if (incognitoExisting != null) {
            incognitoThreads[threadId] = updatedThread
            if (revertedNoteCount > 0) onCommitted()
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

        WorkspaceAgentTurnRollbackOutcome(
            entry = finalEntry,
            originalPrompt = originalUserMessage.content,
            originalContextRefs = originalUserMessage.contextRefs,
            revertedNoteCount = revertedNoteCount,
            skippedManualEditNotes = skippedManualEditNotes.toList(),
            preservedAppliedProposalNotes = preservedAppliedProposalNotes,
        )
    }
}

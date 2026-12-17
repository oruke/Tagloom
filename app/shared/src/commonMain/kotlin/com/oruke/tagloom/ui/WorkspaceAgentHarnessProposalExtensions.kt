package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalKind
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.ai.AgentThreadMessage
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.editor.EditorDocument
import kotlinx.coroutines.CancellationException

/**
 * 描述待审阅修改提案与当前编辑器内目标笔记快照之间的乐观锁或未保存草稿冲突类型。
 */
internal enum class AgentProposalConflictKind {
    /** 基准一致（或属于新建笔记草稿提案），可直接原子提交所选变更。 */
    NONE,

    /** 目标笔记已确认的权威 `revision` 晚于提案冻结时的 `expectedRevision`。 */
    STALE_REVISION,

    /** 目标笔记在当前编辑器内存中存在尚未落盘的修改，禁止直接覆盖手写草稿。 */
    UNSAVED_EDITOR_DIRTY,

    /** 目标笔记在当前工作区中不存在或已被移除。 */
    TARGET_MISSING,
}

/**
 * 描述修改提案冲突检测结果，供提案卡片与原位对照审阅横幅统一渲染。
 */
internal data class AgentProposalConflictState(
    /** 冲突分类。 */
    val kind: AgentProposalConflictKind,
    /** 当前目标笔记在编辑器中的最新权威修订号文本（若存在）。 */
    val currentRevision: String? = null,
) {
    /** 当前是否处于阻止直接落盘覆盖的冲突拦截态。 */
    val hasConflict: Boolean
        get() = kind != AgentProposalConflictKind.NONE

    /** 当前冲突是否属于基准修订号已过期或目标笔记已移除的失效态（区别于内存未保存草稿）。 */
    val isExpired: Boolean
        get() = kind == AgentProposalConflictKind.STALE_REVISION ||
            kind == AgentProposalConflictKind.TARGET_MISSING
}

/**
 * 描述对话流中单条修改提案在当前上下文下的展示分级（ADR-022）。
 */
internal enum class AgentProposalDisplayMode {
    /** 当前活跃可执行（或仅因内存存在未保存草稿而暂缓），展开展示完整提案操作卡。 */
    ACTIVE_FULL,

    /** 属于当前最新一条消息且同篇笔记无更新提案的过期提案：温和展开提示重算/复制/放弃，不展示审阅 Diff 按钮。 */
    EXPIRED_LATEST_SOFT,

    /** 非最新轮次或同篇笔记已有更新提案的历史过期提案：默认折叠为低调灰色单行记录条，点击可展开重算/复制/放弃。 */
    EXPIRED_COLLAPSED,

    /** 已成功应用的结案提案：收口为简洁单行成功记录条。 */
    APPLIED_COMPACT,

    /** 已主动放弃的结案提案：收口为低调中性灰单行记录条。 */
    DISCARDED_COMPACT,
}

/**
 * 基于提案状态、实时修订号冲突、消息轮次位置与同篇笔记更新提案情况，计算该提案的展示分级（ADR-022）。
 *
 * @param proposal 待判定展示形态的结构化修改提案。
 * @param conflict 该提案与当前编辑器最新快照的实时冲突评估结果。
 * @param threadMessages 当前会话按时间排列的历史消息列表。
 * @param threadProposals 当前会话按生成顺序排列的全部提案列表。
 * @param isStreaming 当前所属助手回复是否仍在流式输出中。
 * @param hasPendingUserTurn 当前会话是否已有用户在途新提问（若有则此前所有回合均降级为历史轮次）。
 * @return 对应的 [AgentProposalDisplayMode]。
 */
internal fun resolveProposalDisplayMode(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    threadMessages: List<AgentThreadMessage>,
    threadProposals: List<AgentMutationProposal>,
    isStreaming: Boolean = false,
    hasPendingUserTurn: Boolean = false,
): AgentProposalDisplayMode = when (proposal.status) {
    AgentProposalStatus.APPLIED -> AgentProposalDisplayMode.APPLIED_COMPACT
    AgentProposalStatus.DISCARDED -> AgentProposalDisplayMode.DISCARDED_COMPACT
    AgentProposalStatus.PENDING -> when {
        isStreaming || !conflict.isExpired -> AgentProposalDisplayMode.ACTIVE_FULL
        else -> {
            val isLatestTurn = !hasPendingUserTurn &&
                (threadMessages.isEmpty() || threadMessages.last().id == proposal.messageId)
            val selfIndex = threadProposals.indexOfLast { it.id == proposal.id }
            val hasNewerProposalOnSameNote = proposal.kind == AgentProposalKind.PATCH_NOTE &&
                selfIndex >= 0 &&
                threadProposals.drop(selfIndex + 1).any { it.noteId == proposal.noteId }
            if (isLatestTurn && !hasNewerProposalOnSameNote) {
                AgentProposalDisplayMode.EXPIRED_LATEST_SOFT
            } else {
                AgentProposalDisplayMode.EXPIRED_COLLAPSED
            }
        }
    }
}

/**
 * 结合当前选中会话上下文计算指定提案的展示分级，供对话流卡片与旧审阅态清理逻辑共用。
 *
 * @param proposal 待判定展示形态的提案。
 * @param conflict 实时冲突评估结果。
 * @param isStreaming 当前消息是否仍在流式生成中。
 * @return 对应的 [AgentProposalDisplayMode]。
 */
internal fun WorkspaceAgentHarnessController.resolveProposalDisplayModeForSelectedThread(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    isStreaming: Boolean,
): AgentProposalDisplayMode {
    val thread = selectedThreadEntry?.thread
    return resolveProposalDisplayMode(
        proposal = proposal,
        conflict = conflict,
        threadMessages = thread?.messages.orEmpty(),
        threadProposals = thread?.proposals.orEmpty(),
        isStreaming = isStreaming,
        hasPendingUserTurn = pendingUserMessageForSelected != null,
    )
}

/** 当前会话内正在处于双方位共享 Diff 对照审阅态的待确认提案；无活动审阅或已结案时为空。 */
internal val WorkspaceAgentHarnessController.activeReviewProposal: AgentMutationProposal?
    get() {
        val targetId = activeReviewProposalId ?: return null
        return selectedThreadEntry?.thread?.proposals?.firstOrNull {
            it.id == targetId && it.status == AgentProposalStatus.PENDING
        }
    }

/**
 * 判断笔记编辑页左侧正文区当前是否应渲染指定文档的原位共享 Diff 审阅画布。
 *
 * 兼容两类来源：Agent 会话产生的待审阅提案，以及编辑页「✦ AI 整理」生成的独立整理提案。
 *
 * @param documentId 当前编辑器选中文档 ID。
 * @return 若处于非全屏伴随态且存在匹配该文档（或新建笔记提案）的活动审阅提案则返回该提案，否则为空。
 */
internal fun WorkspaceAgentHarnessController.activeReviewProposalForEditor(
    documentId: ObjectId,
): AgentMutationProposal? {
    if (fullScreenAgentActive || allNotesPageActive || memoryCenterPageActive) return null
    val standalone = standaloneReviewProposal
    if (standalone != null && standalone.status == AgentProposalStatus.PENDING && standalone.noteId == documentId) {
        return standalone
    }
    val proposal = activeReviewProposal ?: return null
    return when (proposal.kind) {
        AgentProposalKind.PATCH_NOTE -> proposal.takeIf { it.noteId == documentId }
        AgentProposalKind.CREATE_NOTE -> proposal
    }
}

/**
 * 查询某条助手消息关联的结构化修改提案列表（兼顾流式进行中预演态与已完成会话快照）。
 *
 * @param messageId 助手回复消息稳定 ID。
 * @param isStreaming 当前卡片是否处于流式生成态。
 * @return 按生成顺序排列的提案列表。
 */
internal fun WorkspaceAgentHarnessController.proposalsForMessage(
    messageId: String,
    isStreaming: Boolean,
): List<AgentMutationProposal> {
    if (isStreaming) {
        return liveProgress?.proposals?.filter { it.messageId == messageId }.orEmpty()
    }
    return selectedThreadEntry?.thread?.proposals?.filter { it.messageId == messageId }.orEmpty()
}

/**
 * 将长 UUID 形式的修订号（如 `0e847b9b-ff13-476f-b4af-6e1f26de7acf:3`）压缩为适合徽标展示的紧凑前缀（`0e847b9b:3`），
 * 不影响底层精确修订号比对。
 *
 * @param revision 原始修订号字符串。
 * @return 紧凑可读的展示修订号。
 */
internal fun formatShortRevision(revision: String?): String {
    if (revision.isNullOrBlank()) return "?"
    val colonIdx = revision.lastIndexOf(':')
    if (colonIdx <= 12) return revision
    return "${revision.substring(0, 8)}${revision.substring(colonIdx)}"
}

/**
 * 实时对比提案冻结的 `expectedRevision` 与编辑器内目标笔记的修订号及未保存脏状态。
 *
 * @param proposal 待评估的修改提案。
 * @return 精确冲突评估结果。
 */
internal fun WorkspaceAgentHarnessController.evaluateProposalConflict(
    proposal: AgentMutationProposal,
): AgentProposalConflictState {
    if (proposal.status != AgentProposalStatus.PENDING || proposal.kind == AgentProposalKind.CREATE_NOTE) {
        return AgentProposalConflictState(AgentProposalConflictKind.NONE)
    }
    val doc = workspace.editorState.documents.firstOrNull { it.id == proposal.noteId }
        ?: return AgentProposalConflictState(AgentProposalConflictKind.TARGET_MISSING)
    val currentRev = doc.revision?.let { "${it.actorId.value}:${it.sequence}" }
    if (doc.dirty) {
        return AgentProposalConflictState(AgentProposalConflictKind.UNSAVED_EDITOR_DIRTY, currentRev)
    }
    if (currentRev != proposal.expectedRevision) {
        return AgentProposalConflictState(AgentProposalConflictKind.STALE_REVISION, currentRev)
    }
    return AgentProposalConflictState(AgentProposalConflictKind.NONE, currentRev)
}

/**
 * 打开指定待确认提案的双方位共享 Diff 审阅视图：
 * - 全屏 Agent 工作台下在右侧滑出对照面板；
 * - 笔记编辑页伴随模式下自动切换左侧主舞台至目标笔记并原位展开 Diff。
 *
 * @param proposalId 目标提案稳定 ID。
 */
internal fun WorkspaceAgentHarnessController.openProposalDiff(proposalId: String) {
    val proposal = selectedThreadEntry?.thread?.proposals?.firstOrNull {
        it.id == proposalId && it.status == AgentProposalStatus.PENDING
    } ?: return
    proposalNoticeCode = null
    activeReviewProposalId = proposal.id
    if (!fullScreenAgentActive) {
        allNotesPageActive = false
        memoryCenterPageActive = false
        companionVisible = true
        showReturnToAgentPill = false
        if (proposal.kind == AgentProposalKind.PATCH_NOTE &&
            workspace.editorState.documents.any { it.id == proposal.noteId }
        ) {
            suppressNextCompanionSyncFor(proposal.noteId)
            workspace.editorState.selectDocument(proposal.noteId)
        }
    }
}

/** 退出当前共享 Diff 审阅视图（保留会话提案的逐项勾选状态，同时清除独立整理提案）。 */
internal fun WorkspaceAgentHarnessController.closeProposalDiff() {
    activeReviewProposalId = null
    standaloneReviewProposal = null
    proposalNoticeCode = null
}

/**
 * 执行全屏工作台右侧 Diff 面板的 `[↗ 在笔记页打开]` 无损穿透：
 * 切至笔记编辑页 + 右侧伴随栏形态，自动选中目标笔记并在左侧原位展示同一 Diff，100% 保留逐项勾选状态。
 *
 * @param proposalId 正在审阅的提案 ID。
 */
internal fun WorkspaceAgentHarnessController.openDiffInNotePage(proposalId: String) {
    val proposal = selectedThreadEntry?.thread?.proposals?.firstOrNull {
        it.id == proposalId && it.status == AgentProposalStatus.PENDING
    } ?: return
    proposalNoticeCode = null
    activeReviewProposalId = proposal.id
    fullScreenAgentActive = false
    allNotesPageActive = false
    memoryCenterPageActive = false
    companionVisible = true
    mediumSidebarExpandedOverride = false
    showReturnToAgentPill = false
    if (proposal.kind == AgentProposalKind.PATCH_NOTE &&
        workspace.editorState.documents.any { it.id == proposal.noteId }
    ) {
        suppressNextCompanionSyncFor(proposal.noteId)
        workspace.editorState.selectDocument(proposal.noteId)
        promoteRecentNote(proposal.noteId)
    } else {
        suppressCompanionContextSyncOnce = true
    }
}

/**
 * 切换提案内单个细粒度变更项的「采纳 / 跳过」状态，先乐观更新内存再持久化会话快照（同时支持编辑页独立整理提案）。
 *
 * @param proposalId 目标提案 ID。
 * @param itemId 目标变更项 ID。
 * @param accepted 为真表示采纳，为假表示跳过。
 */
internal suspend fun WorkspaceAgentHarnessController.toggleProposalItem(
    proposalId: String,
    itemId: String,
    accepted: Boolean,
) {
    val standalone = standaloneReviewProposal
    if (standalone != null && standalone.id == proposalId) {
        standaloneReviewProposal = standalone.copy(
            items = standalone.items.map { item -> if (item.id == itemId) item.copy(accepted = accepted) else item },
        )
        return
    }
    val entry = selectedThreadEntry ?: return
    val gateway = workspace.gateway.agentHarness ?: return
    val optimisticProposals = entry.thread.proposals.map { prop ->
        if (prop.id != proposalId) prop else prop.copy(
            items = prop.items.map { item -> if (item.id == itemId) item.copy(accepted = accepted) else item },
        )
    }
    replaceThreadInPlace(entry.copy(thread = entry.thread.copy(proposals = optimisticProposals)))
    runCatching {
        gateway.updateProposalItemAccepted(entry.id, proposalId, itemId, accepted)
    }.onSuccess(::replaceThreadInPlace)
}

/**
 * 主动放弃一条待确认提案（标记为 `DISCARDED`，不修改任何笔记快照与会话排序）。
 *
 * @param proposalId 待放弃提案 ID。
 */
internal suspend fun WorkspaceAgentHarnessController.discardProposal(proposalId: String) {
    val entry = selectedThreadEntry ?: return
    val gateway = workspace.gateway.agentHarness ?: return
    if (proposalBusy) return
    proposalBusy = true
    proposalNoticeCode = null
    try {
        val updated = gateway.discardProposal(entry.id, proposalId)
        replaceThreadInPlace(updated)
        if (activeReviewProposalId == proposalId) {
            activeReviewProposalId = null
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        proposalNoticeCode = "apply_failed"
    } finally {
        proposalBusy = false
    }
}

/**
 * 基于目标笔记最新已确认快照重算提案基准修订号与旧值对照预览（若当前编辑器存在未保存手写草稿则先触发保存）。
 *
 * @param proposalId 待重算提案 ID。
 */
internal suspend fun WorkspaceAgentHarnessController.recalculateProposal(proposalId: String) {
    val entry = selectedThreadEntry ?: return
    val gateway = workspace.gateway.agentHarness ?: return
    val proposal = entry.thread.proposals.firstOrNull { it.id == proposalId } ?: return
    if (proposalBusy) return
    proposalBusy = true
    proposalNoticeCode = null
    try {
        val targetDoc = workspace.editorState.documents.firstOrNull { it.id == proposal.noteId }
        if (targetDoc?.dirty == true) {
            workspace.flushPendingNotes()
        }
        val updated = gateway.recalculateProposal(entry.id, proposalId)
        replaceThreadInPlace(updated)
        refreshCitationStatuses(updated)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        proposalNoticeCode = "apply_failed"
    } finally {
        proposalBusy = false
    }
}

/**
 * 确认采纳当前提案中所有已勾选项（或 [applyAll] 为真时的全部变更项），通过单次 `TransactionCoordinator` 原子事务提交。
 *
 * @param proposalId 待提交提案 ID。
 * @param applyAll 为 `true` 时一键提交提案全部变更项（用于提案卡一键应用与 Diff 工具栏全部应用）。
 * @return 提交成功时返回 `true`。
 */
internal suspend fun WorkspaceAgentHarnessController.applyProposal(
    proposalId: String,
    applyAll: Boolean = false,
): Boolean {
    val gateway = workspace.gateway.agentHarness ?: return false
    val standalone = standaloneReviewProposal?.takeIf { it.id == proposalId }
    if (standalone != null) {
        return applyStandaloneReviewProposal(standalone, onlyItemId = null, applyAll = applyAll)
    }
    val entry = selectedThreadEntry ?: return false
    val proposal = entry.thread.proposals.firstOrNull { it.id == proposalId } ?: return false
    if (proposalBusy || (!applyAll && proposal.acceptedItemCount == 0) || proposal.items.isEmpty()) return false
    if (evaluateProposalConflict(proposal).hasConflict) {
        proposalNoticeCode = "conflict"
        return false
    }
    proposalBusy = true
    proposalNoticeCode = null
    return try {
        val outcome = gateway.applyProposal(entry.id, proposalId, applyAll = applyAll)
        acceptCommittedWorkspaceNote(outcome.committedNote)
        replaceThreadInPlace(outcome.entry)
        if (activeReviewProposalId == proposalId) {
            activeReviewProposalId = null
        }
        refreshCitationStatuses(outcome.entry)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        proposalNoticeCode = "apply_failed"
        false
    } finally {
        proposalBusy = false
    }
}

/**
 * 立即原子提交待审阅提案中的单个变更项：若为最后一项则退出审阅态，否则就地保留剩余项并刷新基准修订号。
 *
 * @param proposalId 所属提案 ID。
 * @param itemId 待立即提交的细粒度变更项 ID。
 * @return 提交成功时返回 `true`。
 */
internal suspend fun WorkspaceAgentHarnessController.applyProposalItem(
    proposalId: String,
    itemId: String,
): Boolean {
    val gateway = workspace.gateway.agentHarness ?: return false
    val standalone = standaloneReviewProposal?.takeIf { it.id == proposalId }
    if (standalone != null) {
        return applyStandaloneReviewProposal(standalone, onlyItemId = itemId, applyAll = false)
    }
    val entry = selectedThreadEntry ?: return false
    val proposal = entry.thread.proposals.firstOrNull { it.id == proposalId } ?: return false
    if (proposalBusy || proposal.items.none { it.id == itemId }) return false
    if (evaluateProposalConflict(proposal).hasConflict) {
        proposalNoticeCode = "conflict"
        return false
    }
    proposalBusy = true
    proposalNoticeCode = null
    return try {
        val outcome = gateway.applyProposalItem(entry.id, proposalId, itemId)
        acceptCommittedWorkspaceNote(outcome.committedNote)
        replaceThreadInPlace(outcome.entry)
        val refreshedProposal = outcome.entry.thread.proposals.firstOrNull { it.id == proposalId }
        if (activeReviewProposalId == proposalId &&
            (refreshedProposal == null || refreshedProposal.status != AgentProposalStatus.PENDING)
        ) {
            activeReviewProposalId = null
        }
        refreshCitationStatuses(outcome.entry)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        proposalNoticeCode = "apply_failed"
        false
    } finally {
        proposalBusy = false
    }
}

/** 将原子确认落盘后的权威笔记同步至共享编辑器状态并提升最近笔记排序。 */
internal fun WorkspaceAgentHarnessController.acceptCommittedWorkspaceNote(
    note: com.oruke.tagloom.platform.WorkspaceNote,
) {
    val persistedDoc = EditorDocument(
        id = note.id,
        note = note.note,
        revision = note.revision,
        createdAt = note.createdAt,
        updatedAt = note.updatedAt,
        persisted = true,
        dirty = false,
    )
    if (workspace.editorState.documents.any { it.id == note.id }) {
        workspace.editorState.acceptPersistedDocument(previousId = note.id, persistedDocument = persistedDoc)
    } else {
        workspace.editorState.documents += persistedDoc
        if (!fullScreenAgentActive) {
            workspace.editorState.selectDocument(note.id)
        }
    }
    promoteRecentNote(note.id)
}

/**
 * 将提案中的建议内容格式化为干净可读的 Markdown 文本，供修订冲突时点击「复制建议文本」兜底使用。
 *
 * @param proposal 目标修改提案。
 * @return 汇总建议文本。
 */
internal fun formatProposalSuggestedText(proposal: AgentMutationProposal): String {
    val chosen: List<AgentProposalItem> = proposal.items.filter { it.accepted }.ifEmpty { proposal.items }
    return buildString {
        appendLine("# ${proposal.noteTitle}")
        chosen.forEach { item ->
            appendLine()
            appendLine("## ${item.label}")
            val body = item.markdown?.takeIf { it.isNotBlank() } ?: item.newPreview
            if (body.isNotBlank()) {
                appendLine(body)
            }
        }
    }.trim()
}

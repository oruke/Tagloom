package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.editor.resolveNoteAiAccessPolicy
import com.oruke.tagloom.platform.WorkspaceSaveAssistantNoteOutcome
import kotlinx.coroutines.CancellationException

/**
 * 将助手回复 Markdown 经 AI 自动整理（匹配笔记类型、标签、属性与排版）存为新笔记；
 * 当工作区无可用模型或处于离线状态时自动降级为本地直接保存。
 *
 * @param markdown 助手回复原始 Markdown 文本。
 * @param fallbackTitle 本地兜底标题。
 * @param onLocalFallbackSave 网关不可用时回退本地保存的回调。
 * @return 新建笔记结果及是否经过 AI 整理的标记；失败时返回空。
 */
internal suspend fun WorkspaceAgentHarnessController.saveMessageAsNewNoteWithAi(
    markdown: String,
    fallbackTitle: String,
    onLocalFallbackSave: () -> Unit,
): WorkspaceSaveAssistantNoteOutcome? {
    val gateway = workspace.gateway.agentHarness
    if (gateway == null) {
        saveMessageAsNewNote(markdown, fallbackTitle, onLocalFallbackSave)
        return null
    }
    return try {
        val outcome = gateway.saveAssistantMarkdownAsNewNote(markdown, fallbackTitle)
        acceptCommittedWorkspaceNote(outcome.note)
        allNotesPageActive = false
        memoryCenterPageActive = false
        if (fullScreenAgentActive) {
            fullScreenAgentActive = false
            companionVisible = true
        }
        suppressNextCompanionSyncFor(outcome.note.id)
        workspace.editorState.selectDocument(outcome.note.id)
        outcome
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        saveMessageAsNewNote(markdown, fallbackTitle, onLocalFallbackSave)
        null
    }
}

/**
 * 响应编辑页顶部「✦ AI 整理」按钮：先确保当前未保存手写修改安全落盘，再零写入生成细粒度整理提案并打开原位 IDEA Diff 审阅。
 *
 * @param noteId 目标笔记稳定 ID。
 * @param noChangesToast 模型判断无需整理时的温和提示文案。
 * @param lockedToast 目标笔记处于禁读策略时的提示文案。
 */
internal suspend fun WorkspaceAgentHarnessController.organizeNoteInEditor(
    noteId: ObjectId,
    noChangesToast: String,
    lockedToast: String,
) {
    val gateway = workspace.gateway.agentHarness ?: return
    if (noteOrganizeBusy || proposalBusy) return
    val doc = workspace.editorState.documents.firstOrNull { it.id == noteId } ?: return
    val policy = workspace.editorState.resolveNoteAiAccessPolicy(doc.note).effectivePolicy
    if (policy == AiAccessPolicy.LOCKED) {
        editorToastMessage = lockedToast
        return
    }
    noteOrganizeBusy = true
    saveOrganizeBanner = null
    try {
        if (doc.dirty) {
            workspace.flushPendingNotes()
        }
        val outcome = gateway.organizeNoteAsProposal(
            noteId = noteId,
            allowStyleOptimization = true,
            backgroundSilent = false,
        )
        if (outcome == null || outcome.proposal.items.isEmpty()) {
            editorToastMessage = noChangesToast
        } else {
            proposalNoticeCode = null
            activeReviewProposalId = null
            standaloneReviewProposal = outcome.proposal
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        editorToastMessage = noChangesToast
    } finally {
        noteOrganizeBusy = false
    }
}

/**
 * 当用户手动保存笔记且开启了「保存后自动提示 AI 元数据整理」偏好时，后台静默分析 `ALLOW` 笔记并展示顶部轻横幅（绝不改写正文）。
 *
 * @param noteId 刚刚完成保存确认的笔记 ID。
 */
internal suspend fun WorkspaceAgentHarnessController.maybeTriggerSaveOrganizeBanner(noteId: ObjectId) {
    val gateway = workspace.gateway.agentHarness ?: return
    val prefs = workspace.agentSettings.snapshot?.config?.preferences ?: return
    if (!prefs.autoSuggestNoteOrganizeOnSave) return
    if (noteOrganizeBusy || proposalBusy || activeReviewProposalForEditor(noteId) != null) return
    val doc = workspace.editorState.documents.firstOrNull { it.id == noteId } ?: return
    val policy = workspace.editorState.resolveNoteAiAccessPolicy(doc.note).effectivePolicy
    if (policy != AiAccessPolicy.ALLOW) return

    try {
        val outcome = gateway.organizeNoteAsProposal(
            noteId = noteId,
            allowStyleOptimization = false,
            backgroundSilent = true,
        )
        // 仅当用户仍停留在同一篇笔记且尚未产生新脏改动时弹出非阻塞轻横幅
        val stillOnSameCleanNote = workspace.editorState.selectedDocumentId == noteId &&
            workspace.editorState.documents.firstOrNull { it.id == noteId }?.dirty == false
        if (outcome != null && outcome.proposal.items.isNotEmpty() && stillOnSameCleanNote) {
            saveOrganizeBanner = outcome
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        // 后台建议失败静默忽略，绝不干扰正常写作与保存
    }
}

/** 一键应用顶部保存建议轻横幅中的全部元数据变更（标题/类型/属性/标签）。 */
internal suspend fun WorkspaceAgentHarnessController.applySaveOrganizeBannerMetadata(appliedToast: String) {
    val banner = saveOrganizeBanner ?: return
    val ok = applyStandaloneReviewProposal(banner.proposal, onlyItemId = null, applyAll = true)
    if (ok) {
        saveOrganizeBanner = null
        editorToastMessage = appliedToast
    }
}

/** 点击顶部保存建议轻横幅的「审阅 Diff」，原地切入 IDEA 风格 Diff 视图逐项勾选或单块应用。 */
internal fun WorkspaceAgentHarnessController.openSaveOrganizeBannerDiff() {
    val banner = saveOrganizeBanner ?: return
    saveOrganizeBanner = null
    proposalNoticeCode = null
    activeReviewProposalId = null
    standaloneReviewProposal = banner.proposal
}

/** 关闭当前保存建议轻横幅。 */
internal fun WorkspaceAgentHarnessController.dismissSaveOrganizeBanner() {
    saveOrganizeBanner = null
}

/**
 * 原子提交编辑页独立整理提案（支持全量/已选提交与单块立即提交并推进剩余项基准修订号）。
 *
 * @param proposal 当前独立整理提案。
 * @param onlyItemId 非空时仅提交该单个变更项。
 * @param applyAll 是否一键应用全部变更项。
 * @return 提交成功时返回 `true`。
 */
internal suspend fun WorkspaceAgentHarnessController.applyStandaloneReviewProposal(
    proposal: AgentMutationProposal,
    onlyItemId: String?,
    applyAll: Boolean,
): Boolean {
    val gateway = workspace.gateway.agentHarness ?: return false
    if (proposalBusy) return false
    if (evaluateProposalConflict(proposal).hasConflict) {
        proposalNoticeCode = "conflict"
        return false
    }
    proposalBusy = true
    proposalNoticeCode = null
    return try {
        val committed = gateway.applyStandaloneProposal(
            proposal = proposal,
            onlyItemId = onlyItemId,
            applyAll = applyAll,
        )
        acceptCommittedWorkspaceNote(committed)
        if (onlyItemId != null) {
            val remaining = proposal.items.filterNot { it.id == onlyItemId }
            val newRevText = committed.revision?.let { "${it.actorId.value}:${it.sequence}" }
            standaloneReviewProposal = if (remaining.isEmpty()) {
                null
            } else {
                proposal.copy(
                    noteTitle = committed.note.title,
                    expectedRevision = newRevText,
                    status = AgentProposalStatus.PENDING,
                    items = remaining,
                )
            }
        } else {
            standaloneReviewProposal = null
        }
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

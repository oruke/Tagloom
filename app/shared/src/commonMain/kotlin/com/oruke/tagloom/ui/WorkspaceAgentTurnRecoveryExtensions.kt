package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.platform.WorkspaceAgentTurnRollbackOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/**
 * 撤回当前选中会话的最后一轮问答并自动回滚本轮未撤销的 `AUTO_APPLY` 直写笔记改动。
 *
 * 严格遵循 Codex 风格清爽输入约定：撤回完成后绝不把原提问与引用强行回填污染输入框；
 * 若某篇笔记在直写后已被用户手动二次编辑或设为 `LOCKED`，网关会保留手动内容并在返回摘要中告知。
 *
 * @return 撤回成功后的结果摘要（含原提问、回滚篇数与跳过提示）；无选中会话、正在生成或撤回失败时返回 `null`。
 */
internal suspend fun WorkspaceAgentHarnessController.withdrawLastTurn(): WorkspaceAgentTurnRollbackOutcome? {
    if (runningThreadId != null || turnRollbackBusy) return null
    val entry = selectedThreadEntry ?: return null
    if (entry.thread.messages.none { it.role == AiChatRole.USER }) return null
    val gateway = workspace.gateway.agentHarness ?: return null
    val marker = workspace.workspaceSessionMarker
    turnRollbackBusy = true
    return try {
        val outcome = gateway.rollbackLastTurn(entry.id)
        if (workspace.workspaceSessionMarker !== marker) return null
        turnErrorCode = null
        val updated = outcome.entry
        val remainingProposalIds = updated.thread.proposals.mapTo(hashSetOf()) { it.id }
        if (activeReviewProposalId != null && activeReviewProposalId !in remainingProposalIds) {
            activeReviewProposalId = null
        }
        threads = threads.map { existing -> if (existing.id == updated.id) updated else existing }
        selectedThreadId = updated.id
        if (outcome.revertedNoteCount > 0) {
            workspace.refreshConfirmedWorkspace()
        }
        refreshCitationStatuses(updated)
        ensureAutoCurrentNoteRefForCompanion()
        outcome
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    } finally {
        if (workspace.workspaceSessionMarker === marker) {
            turnRollbackBusy = false
        }
    }
}

/**
 * 原地重试当前选中会话的最后一轮问答：先原子撤回本轮全部改动（含自动回滚直写笔记），
 * 再用原提问与原 `@` 引用搭配作曲框当前选中的模型、思考档位与写模式立即重发，不污染输入框草稿。
 *
 * @param backgroundScope 可选宿主协程作用域，用于在首轮重试成功后异步生成会话标题。
 * @return 先行撤回阶段的结果摘要（供界面提示被保留的手动二次编辑笔记）；未执行时返回 `null`。
 */
internal suspend fun WorkspaceAgentHarnessController.retryLastTurn(
    backgroundScope: CoroutineScope? = null,
): WorkspaceAgentTurnRollbackOutcome? {
    if (runningThreadId != null || turnRollbackBusy) return null
    workspace.agentSettings.ensureLoaded()
    if (readiness != AgentReadinessStatus.READY) return null
    val outcome = withdrawLastTurn() ?: return null
    sendMessage(
        backgroundScope = backgroundScope,
        overridePrompt = outcome.originalPrompt,
        overrideContextRefs = outcome.originalContextRefs,
    )
    return outcome
}

package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentContextMeterMetrics
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentContextRefKind
import com.oruke.tagloom.core.ai.AgentTokenMetricsCalculator
import com.oruke.tagloom.core.ai.AgentTokenUsageMetrics
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiTokenUsage
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.editor.resolveNoteAiAccessPolicy
import kotlinx.coroutines.CancellationException

/**
 * 读取当前工作区生效的 Agent 自动压缩与上下文预算运行偏好。
 */
internal val WorkspaceAgentHarnessController.currentPreferences: AiAgentPreferences
    get() = workspace.agentSettings.snapshot?.config?.preferences ?: AiAgentPreferences()

/**
 * 计算当前选中会话的累计计费 Token 账单视图（`StatsPills` 口径，上下文压缩绝不清零）。
 */
internal val WorkspaceAgentHarnessController.currentUsageMetrics: AgentTokenUsageMetrics
    get() {
        val raw = selectedThreadEntry?.thread?.cumulativeUsage ?: AiTokenUsage()
        return AgentTokenMetricsCalculator.computeUsageMetrics(raw)
    }

/**
 * 计算当前选中会话叠加作曲框输入草稿与新增 `@` 引用后的实时三色分段上下文窗口水位（`ContextMeter` 口径）。
 */
internal val WorkspaceAgentHarnessController.currentContextMeterMetrics: AgentContextMeterMetrics
    get() {
        val thread = selectedThreadEntry?.thread
        val model = effectiveModel
        val prefs = currentPreferences
        val validRefs = activeContextRefs.filterNot { ref ->
            isContextRefLockedInEditor(ref, workspace.editorState, blockedRefIds)
        }
        val hasPersistedBaseline = thread != null &&
            (thread.messages.isNotEmpty() || thread.latestContextBreakdown.usedTokens > 0)
        val persistedRefIds = if (hasPersistedBaseline) {
            thread.activeContextRefs.mapTo(mutableSetOf()) { it.id }
        } else {
            emptySet()
        }
        val newlyAddedRefs = validRefs.filter { it.id !in persistedRefIds }
        val refPreviewText = estimateMountedRefsPreviewText(newlyAddedRefs)
        return AgentTokenMetricsCalculator.computeContextMeterMetrics(
            thread = thread,
            model = model,
            preferences = prefs,
            retrievalScope = coerceRetrievalScopeForModel(retrievalScope, model),
            composerDraft = promptDraft,
            activeContextRefs = validRefs,
            resolvedRefText = refPreviewText,
        )
    }

/**
 * 返回右侧伴随栏新建会话或首次展开时默认挂载的「当前笔记」上下文引用列表（严格排除 `LOCKED` 与系统页）。
 *
 * @return 非 `LOCKED` 普通笔记伴随栏返回单条自动当前笔记芯片；记忆中心/全部笔记页或用户已点 `×` 取消时返回空列表。
 */
internal fun WorkspaceAgentHarnessController.defaultCompanionNoteRefs(): List<AgentContextRef> {
    val targetNoteId = currentCompanionTargetNoteId() ?: return emptyList()
    if (autoAttachDismissedNoteId == targetNoteId) return emptyList()
    return buildAutoCurrentNoteRef(targetNoteId)?.let(::listOf).orEmpty()
}

/**
 * 返回当前编辑器正在查看的普通笔记稳定 ID，供 `runTurn` 注入轻量元数据与标题大纲提示并纳入伴随栏焦点范围（绝不整篇塞入正文）。
 *
 * 仅严格拦截 `LOCKED` 笔记；对 `ALLOW` 与 `REFERENCE_ONLY` 的当前打开笔记均允许在伴随栏中直接对话读写。
 *
 * @return 可访问的普通笔记 ID；处于全屏 Agent、系统数据库页或目标笔记为 `LOCKED` 时为空。
 */
internal fun WorkspaceAgentHarnessController.currentEditorActiveNoteIdForHint(): ObjectId? {
    if (fullScreenAgentActive || allNotesPageActive || memoryCenterPageActive) return null
    val doc = workspace.editorState.selectedDocument ?: return null
    if (SystemDatabaseDefinitions.isProtectedSystemPage(doc.id)) return null
    val effectivePolicy = workspace.editorState.resolveNoteAiAccessPolicy(doc.note).effectivePolicy
    return if (effectivePolicy != AiAccessPolicy.LOCKED) doc.id else null
}

/**
 * 从编辑器正文选区浮动栏（`SelectionFormattingToolbar`）或块手柄菜单（`EditorBlockHandle`）一键将精确划选文本或稳定段落挂载至右侧伴随栏并聚焦输入框。
 *
 * 智能会话规则（ADR-019）：
 * - 当 `startFreshThreadIfNonEmpty = true`（来自选区「✦ 询问 / 润色」）时：
 *   - 若当前选中会话已有历史消息，自动切换至干净的新会话草稿（`selectedThreadId = null`），仅挂载本次选区引用卡；
 *   - 若当前会话为空，直接复用并替换其引用列表为仅含本次选区引用卡，杜绝残留无关引用；
 * - 严格遵循 `AiAccessPolicy` 门禁：当当前笔记有效策略为 `LOCKED` 时拒绝挂载并弹出提示。
 *
 * @param noteId 当前编辑笔记稳定 ID。
 * @param blockIds 选中的一个或多个稳定段落 ID。
 * @param lockedMessage 禁读策略拦截时的本地化提示文本。
 * @param attachedMessage 成功挂载后的本地化提示文本。
 * @param quotedText 精准提取的划选原文内容；非空时在作曲框与消息气泡渲染可展开引用预览卡。
 * @param startFreshThreadIfNonEmpty 若当前会话已有消息是否自动开启干净新会话草稿。
 * @return 成功挂载时返回 `true`；被 `LOCKED` 门禁拦截或目标不存在时返回 `false`。
 */
internal fun WorkspaceAgentHarnessController.attachBlocksFromEditorQuickAction(
    noteId: ObjectId,
    blockIds: List<BlockId>,
    lockedMessage: String,
    attachedMessage: String,
    quotedText: String? = null,
    startFreshThreadIfNonEmpty: Boolean = false,
): Boolean {
    val cleanIds = blockIds.distinct()
    if (cleanIds.isEmpty()) return false
    val doc = workspace.editorState.documents.firstOrNull { it.id == noteId } ?: return false
    val policy = workspace.editorState.resolveNoteAiAccessPolicy(doc.note).effectivePolicy
    if (policy == AiAccessPolicy.LOCKED) {
        editorToastMessage = lockedMessage
        return false
    }
    val selectionRef = buildNoteContextRef(
        noteId = doc.id,
        title = doc.note.title,
        blockIds = cleanIds,
        quotedText = quotedText,
    )
    if (startFreshThreadIfNonEmpty) {
        val current = selectedThreadEntry
        val boundMatches = current != null && current.thread.resolvedBoundNoteId() == doc.id
        if (current != null && (current.thread.messages.isNotEmpty() || !boundMatches)) {
            // 当前会话已有消息或属于其他笔记：切至绑定本篇笔记的干净新对话草稿，发送时再原子落盘
            selectedThreadId = null
            draftBoundNoteId = doc.id
            promptDraft = ""
            turnErrorCode = null
            citationStatuses = emptyMap()
            activeReviewProposalId = null
            proposalNoticeCode = null
            retrievalScope = coerceRetrievalScopeForModel(currentPreferences.defaultScope, effectiveModel)
            writeMode = AgentWriteMode.REVIEW
        } else if (current == null) {
            draftBoundNoteId = doc.id
        }
        autoAttachDismissedNoteId = null
        blockedRefIds = emptySet()
        // 划选询问仅挂精确划选预览卡，不重复叠加当前笔记芯片。
        activeContextRefs = listOf(selectionRef)
        syncComposerDraftPublic()
    } else if (!quotedText.isNullOrBlank()) {
        upsertContextRef(selectionRef)
    } else {
        attachNoteRef(doc.id, doc.note.title, cleanIds)
    }
    fullScreenAgentActive = false
    allNotesPageActive = false
    memoryCenterPageActive = false
    companionVisible = true
    markCompanionSyncedToCurrentContext()
    mediumSidebarExpandedOverride = false
    showReturnToAgentPill = false
    composerFocusVersion += 1
    editorToastMessage = attachedMessage
    return true
}

/**
 * 在首轮问答完成后后台异步调用轻量模型生成会话标题，并在完成后原位刷新标题（绝不阻塞输入、绝不改变列表顺序）。
 *
 * @param threadId 目标会话对象 ID。
 * @param expectedCurrentTitle 触发前的派生标题快照，用于防覆盖并发保护。
 * @param expectedMarker 发起请求时的工作区会话标记。
 */
internal suspend fun WorkspaceAgentHarnessController.generateThreadTitleInBackground(
    threadId: ObjectId,
    expectedCurrentTitle: String,
    expectedMarker: Any,
) {
    val gateway = workspace.gateway.agentHarness ?: return
    runCatching {
        gateway.generateThreadTitle(threadId = threadId, expectedCurrentTitle = expectedCurrentTitle)
    }.onSuccess { updated ->
        if (workspace.workspaceSessionMarker === expectedMarker) {
            replaceThreadInPlace(updated)
        }
    }
}

/**
 * 撤销 `AUTO_APPLY` 模式下直接落盘的单条普通笔记变更，并同步刷新编辑器文档视图。
 *
 * @param changeId 待撤销的自动直写变更记录 ID。
 * @return 成功撤销并刷新时返回 `true`。
 */
internal suspend fun WorkspaceAgentHarnessController.undoAutoAppliedChange(changeId: String): Boolean {
    if (proposalBusy || runningThreadId != null) return false
    val entry = selectedThreadEntry ?: return false
    val gateway = workspace.gateway.agentHarness ?: return false
    val marker = workspace.workspaceSessionMarker
    proposalBusy = true
    return try {
        val updated = gateway.undoAutoAppliedChange(entry.id, changeId)
        if (workspace.workspaceSessionMarker === marker) {
            replaceThreadInPlace(updated)
            workspace.refreshConfirmedWorkspace()
            refreshCitationStatuses(updated)
        }
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        false
    } finally {
        if (workspace.workspaceSessionMarker === marker) {
            proposalBusy = false
        }
    }
}

/**
 * 从自动直写条目快捷打开目标笔记（若处于全屏会话则平滑切回右侧伴随模式）。
 *
 * @param noteId 目标笔记稳定 ID。
 * @param isCompactViewport 当前是否为窄屏视口。
 */
internal fun WorkspaceAgentHarnessController.openNoteFromAutoApplied(
    noteId: ObjectId,
    isCompactViewport: Boolean,
) {
    if (workspace.editorState.documents.none { it.id == noteId }) return
    allNotesPageActive = false
    memoryCenterPageActive = false
    if (fullScreenAgentActive) {
        fullScreenAgentActive = false
        companionVisible = !isCompactViewport
    }
    if (isCompactViewport) {
        companionVisible = false
        showReturnToAgentPill = true
    }
    suppressNextCompanionSyncFor(noteId)
    workspace.editorState.selectDocument(noteId)
    promoteRecentNote(noteId)
}

/**
 * 手动对当前选中会话执行两阶段无损上下文压缩（不修改 `lastMessageAt`，保留近期对话、活跃 `@` 引用与未决提案）。
 *
 * @return 成功生成新压缩节点时返回 `true`。
 */
internal suspend fun WorkspaceAgentHarnessController.compactSelectedThreadManually(): Boolean {
    if (compactionBusy || runningThreadId != null) return false
    val entry = selectedThreadEntry ?: return false
    if (entry.thread.messages.isEmpty()) return false
    val gateway = workspace.gateway.agentHarness ?: return false
    val marker = workspace.workspaceSessionMarker
    compactionBusy = true
    return try {
        val updated = gateway.compactThread(
            threadId = entry.id,
            activeContextRefs = activeContextRefs,
        )
        if (workspace.workspaceSessionMarker === marker) {
            replaceThreadInPlace(updated)
            applySelectedThreadToComposer(updated)
        }
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        false
    } finally {
        if (workspace.workspaceSessionMarker === marker) {
            compactionBusy = false
        }
    }
}

/**
 * 在纯前端内存中提取作曲框已挂载 `@` 引用对应的近似正文文本，用于实时更新 `ContextMeter` 预估水位。
 */
private fun WorkspaceAgentHarnessController.estimateMountedRefsPreviewText(
    refs: List<AgentContextRef>,
): String {
    if (refs.isEmpty()) return ""
    val docsById = workspace.editorState.documents.associateBy { it.id }
    return buildString {
        refs.forEach { ref ->
            when (ref.kind) {
                AgentContextRefKind.NOTE -> {
                    val doc = ref.noteId?.let(docsById::get)
                    if (doc != null) {
                        appendLine(doc.note.title)
                        doc.note.blocks
                            .filterNot { it.deleted || it.id in ref.excludedBlockIds }
                            .forEach { blk -> blk.extractPlainText()?.let(::appendLine) }
                    } else {
                        appendLine(ref.label)
                    }
                }
                AgentContextRefKind.BLOCKS -> {
                    val doc = ref.noteId?.let(docsById::get)
                    if (doc != null) {
                        val wanted = ref.blockIds.toSet()
                        appendLine(doc.note.title)
                        doc.note.blocks
                            .filter { !it.deleted && it.id in wanted }
                            .forEach { blk -> blk.extractPlainText()?.let(::appendLine) }
                    } else {
                        appendLine(ref.label)
                    }
                }
                AgentContextRefKind.TAG_SCOPE,
                AgentContextRefKind.SAVED_QUERY_SCOPE,
                -> appendLine(ref.label)
            }
        }
    }
}

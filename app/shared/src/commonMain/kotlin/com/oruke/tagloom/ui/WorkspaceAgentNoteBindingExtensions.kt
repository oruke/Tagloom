package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentContextRefKind
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.editor.resolveNoteAiAccessPolicy
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry

/**
 * 描述伴随栏顶部会话切换下拉菜单按当前笔记归属划分后的分组结果。
 */
internal data class CompanionThreadGroups(
    /** 归属当前打开笔记的未归档会话（按最近活动时间降序）；处于记忆中心/全部笔记页时为空。 */
    val noteThreads: List<WorkspaceAgentThreadEntry>,
    /** 其他未归档会话（跨笔记、全屏或记忆中心通用会话，按最近活动时间降序）。 */
    val otherThreads: List<WorkspaceAgentThreadEntry>,
)

/**
 * 返回当前右侧伴随栏对应的普通笔记稳定 ID。
 *
 * 处于全屏 Agent、全部笔记、记忆中心或受保护系统页时返回 `null`，确保普通笔记会话与通用/记忆会话严格隔离。
 *
 * @return 当前打开的普通笔记 ID 或 `null`。
 */
internal fun WorkspaceAgentHarnessController.currentCompanionTargetNoteId(): ObjectId? {
    if (fullScreenAgentActive || allNotesPageActive || memoryCenterPageActive) return null
    val doc = workspace.editorState.selectedDocument ?: return null
    if (SystemDatabaseDefinitions.isProtectedSystemPage(doc.id)) return null
    return doc.id
}

/**
 * 计算当前伴随栏所处页面上下文的稳定键值（用于检测用户何时切换到另一篇笔记或系统页）。
 *
 * @return 稳定上下文键（`note:<id>`、`page:memory-center`、`page:all-notes` 或 `page:none`）。
 */
internal fun WorkspaceAgentHarnessController.currentCompanionContextKey(): String = when {
    memoryCenterPageActive -> "page:memory-center"
    allNotesPageActive -> "page:all-notes"
    else -> currentCompanionTargetNoteId()?.let { "note:${it.value}" } ?: "page:none"
}

/**
 * 查找指定笔记归属的最新一条未归档会话（兼容升级前老会话的确定性归属推断）。
 *
 * @param noteId 目标笔记稳定 ID。
 * @return 匹配的最近会话条目；无历史会话时返回 `null`。
 */
internal fun WorkspaceAgentHarnessController.latestThreadForNote(noteId: ObjectId): WorkspaceAgentThreadEntry? =
    threads.firstOrNull { entry ->
        !entry.thread.archived && entry.thread.resolvedBoundNoteId() == noteId
    }

/**
 * 查找未绑定具体普通笔记的最新一条通用/记忆会话（`resolvedBoundNoteId() == null`）。
 *
 * @return 匹配的最近通用会话条目；无历史通用会话时返回 `null`。
 */
internal fun WorkspaceAgentHarnessController.latestGeneralThread(): WorkspaceAgentThreadEntry? =
    threads.firstOrNull { entry ->
        !entry.thread.archived && entry.thread.resolvedBoundNoteId() == null
    }

/**
 * 将所有未归档会话按「本篇笔记的会话 / 其他最近会话」分组，供伴随栏顶部下拉菜单展示。
 *
 * @return 分组后的会话集合。
 */
internal fun WorkspaceAgentHarnessController.companionThreadGroups(): CompanionThreadGroups {
    val activeThreads = threads.filterNot { it.thread.archived }
    val targetNoteId = currentCompanionTargetNoteId() ?: return CompanionThreadGroups(
        noteThreads = emptyList(),
        otherThreads = activeThreads,
    )
    val noteThreads = activeThreads.filter { it.thread.resolvedBoundNoteId() == targetNoteId }
    val otherThreads = activeThreads.filterNot { it.thread.resolvedBoundNoteId() == targetNoteId }
    return CompanionThreadGroups(noteThreads = noteThreads, otherThreads = otherThreads)
}

/**
 * 为指定普通笔记构造伴随栏自动挂载的「当前笔记」上下文芯片。
 *
 * 严格遵循 `LOCKED` 禁读门禁：仅当目标笔记存在、非系统页且有效策略不为 `LOCKED` 时返回芯片；`LOCKED` 笔记返回 `null`。
 *
 * @param noteId 目标普通笔记 ID。
 * @return 带 `autoAttached = true` 标记的上下文芯片或 `null`。
 */
internal fun WorkspaceAgentHarnessController.buildAutoCurrentNoteRef(noteId: ObjectId): AgentContextRef? {
    if (SystemDatabaseDefinitions.isProtectedSystemPage(noteId)) return null
    val doc = workspace.editorState.documents.firstOrNull { it.id == noteId } ?: return null
    val policy = workspace.editorState.resolveNoteAiAccessPolicy(doc.note).effectivePolicy
    if (policy == AiAccessPolicy.LOCKED) return null
    return AgentContextRef(
        id = "auto-note:${doc.id.value}",
        kind = AgentContextRefKind.NOTE,
        noteId = doc.id,
        label = doc.note.title.ifBlank { "未命名笔记" },
        autoAttached = true,
    )
}

/**
 * 根据当前伴随栏状态、当前笔记策略与用户手动取消标记，同步维护作曲框中的「当前笔记」自动引用芯片。
 *
 * 规则：
 * 1. 清理所有不再匹配当前打开笔记的旧自动芯片；
 * 2. 若当前笔记为 `LOCKED` 或用户在本篇手动点击 `×` 取消过自动引用，绝不重新挂载；
 * 3. 若作曲框中已存在指向同一笔记的划选预览卡或手动 `@` 引用，不重复叠加两张芯片；
 * 4. 否则将当前笔记芯片置于引用区首位（并在笔记标题变化时同步刷新展示标题）。
 */
internal fun WorkspaceAgentHarnessController.ensureAutoCurrentNoteRefForCompanion() {
    if (!companionVisible || fullScreenAgentActive) return
    val targetNoteId = currentCompanionTargetNoteId()
    val withoutStaleAuto = activeContextRefs.filterNot { ref ->
        ref.autoAttached && ref.noteId != targetNoteId
    }
    if (targetNoteId == null) {
        if (withoutStaleAuto != activeContextRefs) {
            activeContextRefs = withoutStaleAuto
            syncComposerDraftPublic()
        }
        return
    }
    val autoRef = buildAutoCurrentNoteRef(targetNoteId)
    if (autoRef == null) {
        // 目标笔记已设为 LOCKED 或不可用：强制移除任何自动芯片，绝不泄露。
        val cleaned = withoutStaleAuto.filterNot { it.autoAttached && it.noteId == targetNoteId }
        if (cleaned != activeContextRefs) {
            activeContextRefs = cleaned
            syncComposerDraftPublic()
        }
        return
    }
    if (autoAttachDismissedNoteId == targetNoteId) {
        if (withoutStaleAuto != activeContextRefs) {
            activeContextRefs = withoutStaleAuto
            syncComposerDraftPublic()
        }
        return
    }
    val hasExplicitSameNoteRef = withoutStaleAuto.any { !it.autoAttached && it.noteId == targetNoteId }
    val updated = if (hasExplicitSameNoteRef) {
        withoutStaleAuto.filterNot { it.autoAttached && it.noteId == targetNoteId }
    } else if (withoutStaleAuto.any { it.autoAttached && it.noteId == targetNoteId }) {
        withoutStaleAuto.map { ref -> if (ref.autoAttached && ref.noteId == targetNoteId) autoRef else ref }
    } else {
        listOf(autoRef) + withoutStaleAuto
    }
    if (updated != activeContextRefs) {
        activeContextRefs = updated
        syncComposerDraftPublic()
    }
}

/**
 * 切入绑定至指定笔记（或通用 `null`）的全新未落盘空白会话草稿，避免浏览笔记时刷出一堆空会话文件。
 *
 * @param boundNoteId 空白草稿首次发送落盘时应绑定的归属笔记 ID；通用会话为 `null`。
 */
internal fun WorkspaceAgentHarnessController.enterBlankCompanionDraft(boundNoteId: ObjectId?) {
    selectedThreadId = null
    draftBoundNoteId = boundNoteId
    promptDraft = ""
    turnErrorCode = null
    citationStatuses = emptyMap()
    activeReviewProposalId = null
    proposalNoticeCode = null
    blockedRefIds = emptySet()
    val model = effectiveModel
    selectedModelId = model?.id
    thinkingEffort = coerceThinkingEffortForModel(thinkingEffort, model)
    retrievalScope = coerceRetrievalScopeForModel(currentPreferences.defaultScope, model)
    writeMode = AgentWriteMode.REVIEW
    webSearchEnabled = false
    activeContextRefs = emptyList()
}

/**
 * 标记当前伴随栏已针对当前页面上下文完成同步（用于用户手动下拉切换会话、选区询问或引用跳转后防止被自动冲掉）。
 */
internal fun WorkspaceAgentHarnessController.markCompanionSyncedToCurrentContext() {
    lastSyncedCompanionContextKey = currentCompanionContextKey()
}

/**
 * 登记一次性同步跳过标记，确保从引用角标/引用卡片跳转到某篇笔记时右侧伴随栏保留原会话不被切走。
 *
 * @param targetNoteId 即将跳转打开的目标笔记 ID。
 */
internal fun WorkspaceAgentHarnessController.suppressNextCompanionSyncFor(targetNoteId: ObjectId) {
    suppressNextNoteSyncForNoteId = targetNoteId
}

/**
 * 同步执行伴随栏会话与「当前笔记」自动引用芯片状态切换，返回需要异步刷新角标状态的会话条目（若有）。
 *
 * 拆出同步内核，确保用户点击开关伴随栏或切换文档的同一帧即可立即显示正确会话与芯片，零首帧闪烁。
 *
 * @param forceSync 是否忽略 `lastSyncedCompanionContextKey` 缓存强制执行同步。
 * @return 切换后需异步刷新来源角标状态的会话条目；进入空白草稿或无需切换时返回 `null`。
 */
internal fun WorkspaceAgentHarnessController.syncCompanionThreadStateNow(
    forceSync: Boolean = false,
): WorkspaceAgentThreadEntry? {
    if (!companionVisible || fullScreenAgentActive) return null
    if (runningThreadId != null) return null

    val targetNoteId = currentCompanionTargetNoteId()
    val contextKey = currentCompanionContextKey()

    // 1. 消费一次性保留标记（引用角标跳转或全屏会话切回伴随栏时保留来源会话）
    if (suppressNextNoteSyncForNoteId != null &&
        (suppressNextNoteSyncForNoteId == targetNoteId || targetNoteId == null)
    ) {
        suppressNextNoteSyncForNoteId = null
        lastSyncedCompanionContextKey = contextKey
        ensureAutoCurrentNoteRefForCompanion()
        return null
    }
    if (suppressCompanionContextSyncOnce) {
        suppressCompanionContextSyncOnce = false
        lastSyncedCompanionContextKey = contextKey
        ensureAutoCurrentNoteRefForCompanion()
        return null
    }

    if (!forceSync && lastSyncedCompanionContextKey == contextKey) {
        ensureAutoCurrentNoteRefForCompanion()
        return null
    }

    val previousKey = lastSyncedCompanionContextKey
    lastSyncedCompanionContextKey = contextKey

    // 切换到了新笔记或离开了旧笔记时，重置上一篇的手动取消自动引用标记。
    if (previousKey != contextKey && autoAttachDismissedNoteId != targetNoteId) {
        autoAttachDismissedNoteId = null
    }

    var switchedEntry: WorkspaceAgentThreadEntry? = null
    if (targetNoteId != null) {
        val currentEntry = selectedThreadEntry
        val alreadyBoundToTarget = currentEntry != null &&
            !currentEntry.thread.archived &&
            currentEntry.thread.resolvedBoundNoteId() == targetNoteId
        if (!alreadyBoundToTarget) {
            val matched = latestThreadForNote(targetNoteId)
            if (matched != null) {
                draftBoundNoteId = targetNoteId
                applySelectedThreadToComposer(matched)
                switchedEntry = matched
            } else {
                enterBlankCompanionDraft(boundNoteId = targetNoteId)
            }
        }
        ensureAutoCurrentNoteRefForCompanion()
    } else {
        // 记忆中心 / 全部笔记页：仅匹配通用会话，绝不串入普通笔记专属会话或自动芯片。
        val currentEntry = selectedThreadEntry
        val alreadyGeneral = currentEntry != null &&
            !currentEntry.thread.archived &&
            currentEntry.thread.resolvedBoundNoteId() == null
        if (!alreadyGeneral) {
            val matched = latestGeneralThread()
            if (matched != null) {
                draftBoundNoteId = null
                applySelectedThreadToComposer(matched)
                switchedEntry = matched
            } else {
                enterBlankCompanionDraft(boundNoteId = null)
            }
        }
        ensureAutoCurrentNoteRefForCompanion()
    }
    return switchedEntry
}

/**
 * 在伴随栏打开或用户切换笔记/特殊页时，按当前上下文自动定位专属会话（或空白草稿）并异步刷新来源角标状态。
 *
 * @param forceSync 是否忽略 `lastSyncedCompanionContextKey` 缓存强制执行同步。
 */
internal suspend fun WorkspaceAgentHarnessController.syncCompanionThreadForCurrentContext(
    forceSync: Boolean = false,
) {
    val switched = syncCompanionThreadStateNow(forceSync = forceSync)
    if (switched != null) {
        refreshCitationStatuses(switched)
    }
}

/**
 * 解析本轮 `sendMessage` 发送给后端 `AgentHarness` 的最终 `activeNoteId`（严格遵循所见即所得）。
 *
 * 当用户在当前笔记伴随栏中主动点 `×` 取消了「当前笔记」自动引用、且本轮未手动重新挂载该笔记时，
 * 返回 `null` 以彻底不向模型注入该笔记大纲或授权作用域。
 *
 * @param refsSnapshot 本轮即将随消息发出的有效引用快照。
 * @return 应传入 `runTurn` 的 `activeNoteId` 或 `null`。
 */
internal fun WorkspaceAgentHarnessController.resolveEffectiveActiveNoteIdForTurn(
    refsSnapshot: List<AgentContextRef>,
): ObjectId? {
    val activeHintId = currentEditorActiveNoteIdForHint() ?: return null
    val explicitlyIncluded = refsSnapshot.any { it.noteId == activeHintId }
    if (autoAttachDismissedNoteId == activeHintId && !explicitlyIncluded) {
        return null
    }
    return activeHintId
}

package com.oruke.tagloom.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalStatus
import com.oruke.tagloom.core.ai.AgentThreadMessage
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.extractBlocksQuoteText
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.platform.WorkspaceNoteOrganizeOutcome
import com.oruke.tagloom.platform.WorkspaceSavedQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 统一编排双形态 Agent 界面（全屏工作台与右侧伴随栏）、单左栏「最近会话 / 最近笔记 Top 5」稳定排序及「全部笔记」系统页状态。
 *
 * 严格落实零跳序不变量：
 * 1. 点击侧栏「最近会话」或伴随栏下拉切换会话，仅切换 `selectedThreadId` 视图，绝不改动 `lastMessageAt` 或列表顺序；
 * 2. 点击侧栏「最近笔记」仅切换编辑器活动文档，绝不重排 `recentNoteOrder`。
 */
internal class WorkspaceAgentHarnessController(
    internal val workspace: WorkspaceUiController,
) {
    /** 当前平台是否装配了内置 Agent Harness 网关。 */
    val available: Boolean get() = workspace.gateway.agentHarness != null

    /** 当前是否处于中央全屏 Agent 会话形态。 */
    var fullScreenAgentActive: Boolean by mutableStateOf(false)

    /** 当前是否正在中央主舞台展示系统内置「全部笔记」Database 页面。 */
    var allNotesPageActive: Boolean by mutableStateOf(false)

    /** 当前是否正在中央主舞台展示系统内置「记忆中心」Database 页面。 */
    var memoryCenterPageActive: Boolean by mutableStateOf(false)

    /** 右侧 Agent 伴随分栏（或窄屏底部抽屉）是否展开。 */
    var companionVisible: Boolean by mutableStateOf(false)

    /** 中屏（720..1119.dp）打开右侧伴随栏时用户是否手动临时展开左侧导航栏。 */
    var mediumSidebarExpandedOverride: Boolean by mutableStateOf(false)

    /** 全部历史会话搜索与归档管理弹窗是否打开。 */
    var historyDialogOpen: Boolean by mutableStateOf(false)

    /** 窄屏（`< 720.dp`）点击引用角标跳转原文后，是否在左下角显示悬浮返回胶囊。 */
    var showReturnToAgentPill: Boolean by mutableStateOf(false)

    /** 当前会话列表（含持久化与无痕内存会话，按 `lastMessageAt` 降序稳定排列）。 */
    var threads: List<WorkspaceAgentThreadEntry> by mutableStateOf(emptyList())
        internal set

    /** 当前正在查看的会话 ID。 */
    var selectedThreadId: ObjectId? by mutableStateOf(null)
        internal set

    /** 空白未落盘伴随会话草稿预计绑定的归属笔记 ID（通用会话为 `null`）。 */
    internal var draftBoundNoteId: ObjectId? by mutableStateOf(null)

    /** 用户手动点 `×` 取消「当前笔记」自动引用的目标笔记 ID（切换其他笔记后自动重置）。 */
    internal var autoAttachDismissedNoteId: ObjectId? by mutableStateOf(null)

    /** 上一次已同步伴随栏归属会话的上下文键（避免同一笔记反复重入冲掉用户手动切换的会话）。 */
    internal var lastSyncedCompanionContextKey: String? = null

    /** 从引用角标或预览卡跳转至某篇笔记时的一次性同步跳过目标 ID，保留跳转来源会话。 */
    internal var suppressNextNoteSyncForNoteId: ObjectId? = null

    /** 从全屏工作台或窄屏返回胶囊切回伴随栏时的一次性保留原会话标记。 */
    internal var suppressCompanionContextSyncOnce: Boolean = false

    /** 作曲框草稿输入文本。 */
    var promptDraft: String by mutableStateOf("")

    /** 当前作曲框挂载的 `@` 上下文引用列表。 */
    var activeContextRefs: List<AgentContextRef> by mutableStateOf(emptyList())
        internal set

    /** 因策略收紧为 `LOCKED` 被拦截的引用 chip ID 集合。 */
    var blockedRefIds: Set<String> by mutableStateOf(emptySet())
        internal set

    /** 当前作曲框选中的模型复合 ID。 */
    var selectedModelId: String? by mutableStateOf(null)
        internal set

    /** 当前作曲框选中的思考强度档位。 */
    var thinkingEffort: AiThinkingEffort by mutableStateOf(AiThinkingEffort.OFF)
        internal set

    /** 当前作曲框选中的检索暴露范围（默认全工作区允许访问笔记自主探索）。 */
    var retrievalScope: AiRetrievalScope by mutableStateOf(AiRetrievalScope.ALL_NOTES)
        internal set

    /** 当前作曲框普通笔记写工具执行模式（审阅 Diff 提案或自动直写 + 一键撤销）。 */
    var writeMode: AgentWriteMode by mutableStateOf(AgentWriteMode.REVIEW)
        internal set

    /** 当前作曲框是否开启统一联网搜索（会话级默认关闭，点亮 🌐 开启）。 */
    var webSearchEnabled: Boolean by mutableStateOf(false)
        internal set

    /** 当前正在执行流式推理的会话 ID；空闲时为空。 */
    var runningThreadId: ObjectId? by mutableStateOf(null)
        private set

    /** 点击发送后立即乐观上屏的用户消息气泡（避免等待整轮结束才显示自己发出的问题）。 */
    var pendingUserMessage: AgentThreadMessage? by mutableStateOf(null)
        private set

    /** 流式推理进行期间的内存增量状态（零写盘，严格在主线程安全更新）。 */
    var liveProgress: AgentHarnessProgress? by mutableStateOf(null)
        private set

    /** 当前选中会话各来源角标与最新笔记比对后的实时状态映射。 */
    var citationStatuses: Map<Int, AgentCitationStatus> by mutableStateOf(emptyMap())
        internal set

    /** 点击角标定位原文时发出的滚动与段落高亮目标。 */
    var highlightedCitation: AgentCitationHighlight? by mutableStateOf(null)
        internal set

    /** 最近一次对话失败的脱敏错误编码。 */
    var turnErrorCode: String? by mutableStateOf(null)
        internal set

    /** 当前正在双方位共享 Diff 面板（全屏右侧或编辑页左侧正文）中对照审阅的提案 ID。 */
    var activeReviewProposalId: String? by mutableStateOf(null)
        internal set

    /** 当前是否正在提交或重算修改提案事务。 */
    var proposalBusy: Boolean by mutableStateOf(false)
        internal set

    /** 最近一次提案提交或重算的脱敏提示编码。 */
    var proposalNoticeCode: String? by mutableStateOf(null)
        internal set

    /** 每次从选区或块手柄快捷挂入后自增，驱动作曲框输入区自动获取键盘焦点。 */
    var composerFocusVersion: Int by mutableStateOf(0)
        internal set

    /** 当前是否正在执行手动上下文压缩。 */
    var compactionBusy: Boolean by mutableStateOf(false)
        internal set

    /** 当前是否正在撤回或重跑最后一轮问答。 */
    var turnRollbackBusy: Boolean by mutableStateOf(false)
        internal set

    /** 编辑器选区或块手柄快捷挂载触发的瞬时提示文案（如禁读拦截或成功挂载提示）。 */
    var editorToastMessage: String? by mutableStateOf(null)
        internal set

    /** 编辑页「✦ AI 整理」或保存建议横幅打开的独立待审阅提案（不污染聊天会话列表）。 */
    var standaloneReviewProposal: AgentMutationProposal? by mutableStateOf(null)
        internal set

    /** 当前是否正在对笔记执行 AI 智能整理分析。 */
    var noteOrganizeBusy: Boolean by mutableStateOf(false)
        internal set

    /** 手动保存后在后台静默生成的元数据整理建议轻横幅（不阻断编辑）。 */
    var saveOrganizeBanner: WorkspaceNoteOrganizeOutcome? by mutableStateOf(null)
        internal set

    private var recentNoteOrder: List<ObjectId> by mutableStateOf(emptyList())
    private var loadedForMarker: Any? = null
    internal var highlightCounter: Int = 0

    /** 当前选中的会话条目。 */
    val selectedThreadEntry: WorkspaceAgentThreadEntry?
        get() = threads.firstOrNull { it.id == selectedThreadId }

    /** 返回属于当前选中会话的乐观上屏用户消息（仅在对应会话生成期间非空）。 */
    val pendingUserMessageForSelected: AgentThreadMessage?
        get() = pendingUserMessage?.takeIf {
            runningThreadId != null && (runningThreadId == selectedThreadId || selectedThreadId == null)
        }

    /** 当前工作区已启用的模型列表。 */
    val enabledModels: List<AiModelConfig>
        get() = workspace.agentSettings.snapshot?.config?.models?.filter { it.enabled }.orEmpty()

    /** 当前工作区已确认的保存查询列表。 */
    val savedQueriesSnapshot: List<WorkspaceSavedQuery>
        get() = workspace.savedQueries

    /** 侧栏「最近会话」默认展示的 Top 5 非归档会话（纯浏览点击零跳序）。 */
    val recentTopThreads: List<WorkspaceAgentThreadEntry>
        get() = threads.filterNot { it.thread.archived }.take(5)

    /** 侧栏「最近笔记」默认展示的 Top 5 普通笔记（排除受保护系统页与内置「记忆」类型避免刷屏，点击零跳序）。 */
    val recentTopNotes: List<EditorDocument>
        get() {
            val tagDefs = workspace.editorState.tagDefinitions
            val allDocs = workspace.editorState.visibleDocuments
                .filterNot { doc ->
                    SystemDatabaseDefinitions.isProtectedSystemPage(doc.id) ||
                        MemoryNoteSchemas.isMemoryNote(doc.note, tagDefs)
                }
            if (workspace.editorState.filterText.isNotBlank()) return allDocs.take(5)
            val orderedIds = syncStableRecentNoteOrder(recentNoteOrder, allDocs)
            val byId = allDocs.associateBy { it.id }
            return orderedIds.mapNotNull(byId::get).take(5)
        }

    /** 当前解析出的有效启用模型配置。 */
    val effectiveModel: AiModelConfig?
        get() = resolveEffectiveAgentModel(workspace.agentSettings.snapshot, selectedModelId)

    /** 当前模型与本机凭据的就绪状态。 */
    val readiness: AgentReadinessStatus
        get() = evaluateAgentReadiness(workspace.agentSettings.snapshot, effectiveModel)

    /** 在工作区打开后按需初始化配置快照、会话列表与最近笔记初始顺序。 */
    suspend fun ensureInitialized() {
        val marker = workspace.workspaceSessionMarker
        syncRecentNotes()
        if (!available || loadedForMarker === marker) return
        workspace.agentSettings.ensureLoaded()
        val gateway = workspace.gateway.agentHarness ?: return
        try {
            val loaded = gateway.listThreads()
            if (workspace.workspaceSessionMarker !== marker) return
            threads = loaded
            loadedForMarker = marker
            val explicitSelected = selectedThreadId?.let { id -> loaded.firstOrNull { it.id == id } }
            val activeNoteTarget = if (!fullScreenAgentActive) currentCompanionTargetNoteId() else null
            val currentSelected = explicitSelected ?: if (activeNoteTarget != null) {
                latestThreadForNote(activeNoteTarget)
            } else {
                loaded.firstOrNull { !it.thread.archived }
            }
            if (currentSelected != null) {
                draftBoundNoteId = currentSelected.thread.resolvedBoundNoteId()
                applySelectedThreadToComposer(currentSelected)
                refreshCitationStatuses(currentSelected)
            } else if (activeNoteTarget != null) {
                enterBlankCompanionDraft(boundNoteId = activeNoteTarget)
            } else {
                selectedModelId = effectiveModel?.id
                retrievalScope = coerceRetrievalScopeForModel(currentPreferences.defaultScope, effectiveModel)
                writeMode = AgentWriteMode.REVIEW
            }
            if (companionVisible && !fullScreenAgentActive) {
                markCompanionSyncedToCurrentContext()
                ensureAutoCurrentNoteRefForCompanion()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // 初始化列表失败不阻塞笔记主界面。
        }
    }

    /** 在外部同步或事务刷新后静默同步持久化与无痕会话列表。 */
    suspend fun reloadThreadsIfLoaded(expectedMarker: Any) {
        syncRecentNotes()
        val gateway = workspace.gateway.agentHarness ?: return
        if (loadedForMarker !== expectedMarker || workspace.workspaceSessionMarker !== expectedMarker) return
        runCatching { gateway.listThreads() }.onSuccess { fresh ->
            if (workspace.workspaceSessionMarker === expectedMarker) {
                threads = fresh
                selectedThreadEntry?.let { entry ->
                    if (runningThreadId != entry.id) refreshCitationStatuses(entry)
                }
            }
        }
    }

    /** 同步最近笔记稳定列表，保留已有顺序并剔除已删除项及「记忆」类型笔记。 */
    fun syncRecentNotes() {
        val tagDefs = workspace.editorState.tagDefinitions
        val cleanDocs = workspace.editorState.documents
            .filterNot { doc ->
                SystemDatabaseDefinitions.isProtectedSystemPage(doc.id) ||
                    MemoryNoteSchemas.isMemoryNote(doc.note, tagDefs)
            }
        recentNoteOrder = syncStableRecentNoteOrder(recentNoteOrder, cleanDocs)
    }

    /** 从侧栏「最近笔记」点击切换文档：仅切换选中笔记，严禁重排 `recentNoteOrder`。 */
    fun selectNoteFromSidebarRecent(noteId: ObjectId) {
        fullScreenAgentActive = false
        allNotesPageActive = false
        memoryCenterPageActive = false
        showReturnToAgentPill = false
        workspace.editorState.selectDocument(noteId)
    }

    /** 在新建笔记、从「全部笔记」/搜索弹窗/引用角标打开或保存编辑时将目标笔记提升至「最近笔记」首位。 */
    fun promoteRecentNote(noteId: ObjectId) {
        if (SystemDatabaseDefinitions.isProtectedSystemPage(noteId)) return
        val tagDefs = workspace.editorState.tagDefinitions
        val targetDoc = workspace.editorState.documents.firstOrNull { it.id == noteId }
        if (targetDoc != null && MemoryNoteSchemas.isMemoryNote(targetDoc.note, tagDefs)) return
        val cleanDocs = workspace.editorState.documents.filterNot { doc ->
            SystemDatabaseDefinitions.isProtectedSystemPage(doc.id) ||
                MemoryNoteSchemas.isMemoryNote(doc.note, tagDefs)
        }
        val base = syncStableRecentNoteOrder(recentNoteOrder, cleanDocs)
        recentNoteOrder = listOf(noteId) + base.filterNot { it == noteId }
    }

    /** 打开系统内置「全部笔记」Database 页面。 */
    fun openAllNotesPage() {
        fullScreenAgentActive = false
        allNotesPageActive = true
        memoryCenterPageActive = false
        showReturnToAgentPill = false
    }

    /** 打开系统内置「记忆中心」Database 页面。 */
    fun openMemoryCenterPage() {
        fullScreenAgentActive = false
        allNotesPageActive = false
        memoryCenterPageActive = true
        showReturnToAgentPill = false
    }

    /** 纯浏览切换会话（用于侧栏「最近会话」、历史弹窗或伴随栏下拉）：严禁修改 `lastMessageAt` 或列表排序。 */
    suspend fun selectThreadForViewing(threadId: ObjectId, openFullScreen: Boolean) {
        val target = threads.firstOrNull { it.id == threadId } ?: return
        turnErrorCode = null
        draftBoundNoteId = target.thread.resolvedBoundNoteId()
        applySelectedThreadToComposer(target)
        if (openFullScreen) {
            allNotesPageActive = false
            memoryCenterPageActive = false
            companionVisible = false
            fullScreenAgentActive = true
        } else {
            companionVisible = true
            markCompanionSyncedToCurrentContext()
            ensureAutoCurrentNoteRefForCompanion()
        }
        refreshCitationStatuses(target)
    }

    /** 切换右侧 Agent 伴随栏（或从全屏 Agent 切回右侧伴随模式）。 */
    fun toggleCompanionPane() {
        if (fullScreenAgentActive) {
            fullScreenAgentActive = false
            companionVisible = true
            mediumSidebarExpandedOverride = false
            // 从全屏对话切回右侧伴随栏时保留当前正在查看的会话，不强行冲掉。
            suppressCompanionContextSyncOnce = true
            markCompanionSyncedToCurrentContext()
            ensureAutoCurrentNoteRefForCompanion()
            return
        }
        companionVisible = !companionVisible
        if (companionVisible) {
            mediumSidebarExpandedOverride = false
            showReturnToAgentPill = false
            syncCompanionThreadStateNow(forceSync = true)
        }
    }

    /** 从右侧伴随栏展开为中央全屏 Agent 会话形态。 */
    fun expandCompanionToFullScreen() {
        companionVisible = false
        allNotesPageActive = false
        memoryCenterPageActive = false
        showReturnToAgentPill = false
        fullScreenAgentActive = true
    }

    /** 新建一条持久化或无痕会话并定位至对应形态（新建会话自带最新 `lastMessageAt` 排在首位）。 */
    suspend fun startNewThread(
        incognito: Boolean = false,
        openFullScreen: Boolean = true,
        initialRefs: List<AgentContextRef> = emptyList(),
        boundNoteId: ObjectId? = if (openFullScreen) null else currentCompanionTargetNoteId(),
    ) {
        val gateway = workspace.gateway.agentHarness ?: return
        workspace.agentSettings.ensureLoaded()
        val model = effectiveModel
        val created = gateway.createThread(
            incognito = incognito,
            selectedModelId = model?.id,
            thinkingEffort = coerceThinkingEffortForModel(thinkingEffort, model),
            retrievalScope = coerceRetrievalScopeForModel(currentPreferences.defaultScope, model),
            initialContextRefs = initialRefs,
            writeMode = if (incognito) AgentWriteMode.REVIEW else AgentWriteMode.REVIEW,
            boundNoteId = boundNoteId,
        )
        threads = listOf(created) + threads.filterNot { it.id == created.id }
        draftBoundNoteId = boundNoteId
        if (boundNoteId != null && autoAttachDismissedNoteId == boundNoteId) {
            autoAttachDismissedNoteId = null
        }
        applySelectedThreadToComposer(created)
        promptDraft = ""
        turnErrorCode = null
        citationStatuses = emptyMap()
        if (openFullScreen) {
            allNotesPageActive = false
            memoryCenterPageActive = false
            companionVisible = false
            fullScreenAgentActive = true
        } else {
            companionVisible = true
            markCompanionSyncedToCurrentContext()
            ensureAutoCurrentNoteRefForCompanion()
        }
    }

    /** 更新作曲框选中的模型与思考强度（仅更新内存草稿，遵循低频落盘纪律，保持 `lastMessageAt` 不变）。 */
    fun updateModelAndThinking(modelId: String?, effort: AiThinkingEffort) {
        val model = resolveEffectiveAgentModel(workspace.agentSettings.snapshot, modelId)
        selectedModelId = model?.id ?: modelId
        thinkingEffort = coerceThinkingEffortForModel(effort, model)
        retrievalScope = coerceRetrievalScopeForModel(retrievalScope, model)
        if (model?.toolsState == AiModelToolsState.CHAT_ONLY) {
            webSearchEnabled = false
        }
        syncComposerDraftInMemory()
    }

    /** 切换作曲框检索暴露范围（`仅引用` / `全部笔记`，仅更新内存草稿，保持 `lastMessageAt` 不变）。 */
    fun toggleRetrievalScope() {
        val next = if (retrievalScope == AiRetrievalScope.CITED_ONLY) AiRetrievalScope.ALL_NOTES else AiRetrievalScope.CITED_ONLY
        retrievalScope = coerceRetrievalScopeForModel(next, effectiveModel)
        syncComposerDraftInMemory()
    }

    /** 切换当前会话的联网搜索开关（仅支持工具调用的模型可启用，默认关闭）。 */
    fun toggleWebSearch() {
        if (effectiveModel?.toolsState == AiModelToolsState.CHAT_ONLY) {
            webSearchEnabled = false
        } else {
            webSearchEnabled = !webSearchEnabled
        }
        syncComposerDraftInMemory()
    }

    /** 切换当前会话普通笔记写工具执行模式（`审阅提案` / `自动直写`，无痕或纯问答模式强制审阅）。 */
    fun toggleWriteMode() {
        val isIncognito = selectedThreadEntry?.incognito == true
        if (isIncognito || effectiveModel?.toolsState == AiModelToolsState.CHAT_ONLY) {
            writeMode = AgentWriteMode.REVIEW
        } else {
            writeMode = if (writeMode == AgentWriteMode.REVIEW) AgentWriteMode.AUTO_APPLY else AgentWriteMode.REVIEW
        }
        syncComposerDraftInMemory()
    }

    /** 向当前作曲框添加或更新一条 `@` 上下文引用（仅更新内存草稿，发送完成时随会话统一落盘）。 */
    fun upsertContextRef(ref: AgentContextRef) {
        val cleaned = if (!ref.autoAttached && ref.noteId != null) {
            if (autoAttachDismissedNoteId == ref.noteId) {
                autoAttachDismissedNoteId = null
            }
            activeContextRefs.filterNot { it.autoAttached && it.noteId == ref.noteId && it.id != ref.id }
        } else {
            activeContextRefs
        }
        activeContextRefs = if (cleaned.any { it.id == ref.id }) {
            cleaned.map { if (it.id == ref.id) ref else it }
        } else {
            cleaned + ref
        }
        syncComposerDraftInMemory()
    }

    /** 移除一条已挂载的 `@` 上下文引用（若取消的是当前笔记自动芯片则在本篇记住取消态，不再强制弹回）。 */
    fun removeContextRef(refId: String) {
        val removed = activeContextRefs.firstOrNull { it.id == refId }
        val targetNoteId = currentCompanionTargetNoteId()
        if (removed != null && removed.autoAttached && removed.noteId != null && removed.noteId == targetNoteId) {
            autoAttachDismissedNoteId = removed.noteId
        }
        activeContextRefs = activeContextRefs.filterNot { it.id == refId }
        blockedRefIds = blockedRefIds - refId
        // 若用户移除的是划选卡片或手动引用且未取消当前笔记自动挂载，自动恢复当前笔记默认芯片。
        if (removed != null && !removed.autoAttached && removed.noteId == targetNoteId) {
            ensureAutoCurrentNoteRefForCompanion()
        } else {
            syncComposerDraftInMemory()
        }
    }

    /** 快捷挂载一篇笔记或指定段落列表（同篇多次挂载段落自动合并并同步提取原文摘录）。 */
    fun attachNoteRef(noteId: ObjectId, title: String, blockIds: List<BlockId> = emptyList()) {
        if (autoAttachDismissedNoteId == noteId) {
            autoAttachDismissedNoteId = null
        }
        val withoutAutoSameNote = activeContextRefs.filterNot { it.autoAttached && it.noteId == noteId }
        activeContextRefs = mergeNoteOrBlocksContextRef(
            existing = withoutAutoSameNote,
            noteId = noteId,
            title = title,
            blockIds = blockIds,
            quoteResolver = { mergedIds -> extractBlocksQuoteText(workspace.editorState, noteId, mergedIds) },
        )
        syncComposerDraftInMemory()
    }

    /**
     * 返回当前作曲框活跃引用中正指向目标文档的稳定段落 ID 集合，供左侧编辑器实时绘制联动引用竖条标记。
     *
     * @param documentId 编辑器当前展示的文档 ID。
     * @return 正被作曲框引用的段落 ID 集合；未伴随展示或无引用时为空集。
     */
    fun activeQuotedBlockIdsFor(documentId: ObjectId?): Set<BlockId> {
        if (documentId == null || activeContextRefs.isEmpty()) return emptySet()
        return activeContextRefs
            .asSequence()
            .filter { it.noteId == documentId && it.blockIds.isNotEmpty() }
            .flatMap { it.blockIds.asSequence() }
            .toSet()
    }

    /** 挂载笔记类型范围引用（严格不带 `#` 前缀）。 */
    fun attachTagScopeRef(tagId: TagId, tagName: String) {
        upsertContextRef(buildTagScopeContextRef(tagId, tagName))
    }

    /** 挂载已保存查询范围引用。 */
    fun attachSavedQueryRef(queryId: ObjectId, queryName: String) {
        upsertContextRef(buildSavedQueryContextRef(queryId, queryName))
    }

    /**
     * 发送提问并启动内置 AgentHarness 流式推理；遵循单轮清爽输入语义（发送即清空作曲框且失败绝不强行回填污染输入框），
     * 并支持由「重试」显式传入 [overridePrompt] 与 [overrideContextRefs] 原样重发而不触碰当前作曲框草稿。
     *
     * @param backgroundScope 可选宿主协程作用域，用于在回答结束后异步生成会话标题而不阻塞当前回合收尾。
     * @param overridePrompt 可选显式覆盖提问文本（用于「重试」重发原提问，不改动输入框草稿）。
     * @param overrideContextRefs 可选显式覆盖本轮 `@` 上下文引用列表（与 [overridePrompt] 配套使用）。
     */
    suspend fun sendMessage(
        backgroundScope: CoroutineScope? = null,
        overridePrompt: String? = null,
        overrideContextRefs: List<AgentContextRef>? = null,
    ) {
        val isFromComposer = overridePrompt == null
        val prompt = (overridePrompt ?: promptDraft).trim()
        if (prompt.isEmpty() || runningThreadId != null) return
        val gateway = workspace.gateway.agentHarness ?: return
        workspace.agentSettings.ensureLoaded()
        if (readiness != AgentReadinessStatus.READY) return

        val marker = workspace.workspaceSessionMarker
        turnErrorCode = null
        val sourceRefs = overrideContextRefs ?: activeContextRefs
        val refsSnapshot = sourceRefs.filterNot { isContextRefLockedInEditor(it, workspace.editorState, emptySet()) }
        val effectiveWebSearch = webSearchEnabled && effectiveModel?.toolsState != AiModelToolsState.CHAT_ONLY
        val effectiveScope = coerceRetrievalScopeForModel(retrievalScope, effectiveModel)
        val pendingBoundNoteId = if (fullScreenAgentActive) null else (draftBoundNoteId ?: currentCompanionTargetNoteId())
        val targetEntry = selectedThreadEntry ?: gateway.createThread(
            incognito = false,
            selectedModelId = effectiveModel?.id,
            thinkingEffort = thinkingEffort,
            retrievalScope = effectiveScope,
            initialContextRefs = emptyList(),
            writeMode = writeMode,
            boundNoteId = pendingBoundNoteId,
        ).also { created ->
            threads = listOf(created) + threads
            selectedThreadId = created.id
            draftBoundNoteId = created.thread.boundNoteId
        }
        val effectiveWriteMode = if (targetEntry.incognito || effectiveModel?.toolsState == AiModelToolsState.CHAT_ONLY) {
            AgentWriteMode.REVIEW
        } else {
            writeMode
        }
        val activeNoteIdHint = resolveEffectiveActiveNoteIdForTurn(refsSnapshot)

        // 1. 立即乐观上屏本轮用户提问；仅当来自作曲框输入时清空草稿与引用（重试场景不触碰用户当前输入）
        if (isFromComposer) {
            promptDraft = ""
            activeContextRefs = emptyList()
        }
        blockedRefIds = emptySet()
        runningThreadId = targetEntry.id
        pendingUserMessage = AgentThreadMessage(
            id = "pending-user-${targetEntry.id.value}-${targetEntry.thread.messages.size}",
            role = AiChatRole.USER,
            content = prompt,
            createdAt = "",
            contextRefs = refsSnapshot,
        )
        liveProgress = AgentHarnessProgress(
            threadId = targetEntry.id,
            assistantMessageId = "pending-assistant-${targetEntry.id.value}",
            streamingContent = "",
            streamingThinking = "",
            toolTraces = emptyList(),
            sources = emptyList(),
            stage = AgentTurnStage.CONNECTING,
        )

        // 2. 使用 CONFLATED Channel 将 IO 线程的流式进度切回调用方 UI 主线程原子提交，杜绝跨线程丢帧或延迟重组
        val progressChannel = Channel<AgentHarnessProgress>(Channel.CONFLATED)
        try {
            val result = coroutineScope {
                val collectorJob = launch {
                    for (progress in progressChannel) {
                        if (workspace.workspaceSessionMarker === marker) {
                            liveProgress = progress
                            if (progress.blockedRefIds.isNotEmpty()) {
                                blockedRefIds = blockedRefIds + progress.blockedRefIds
                            }
                        }
                    }
                }
                try {
                    gateway.runTurn(
                        threadId = targetEntry.id,
                        userPrompt = prompt,
                        contextRefs = refsSnapshot,
                        selectedModelId = effectiveModel?.id ?: selectedModelId,
                        thinkingEffort = thinkingEffort,
                        retrievalScope = effectiveScope,
                        webSearchEnabled = effectiveWebSearch,
                        activeNoteId = activeNoteIdHint,
                        writeMode = effectiveWriteMode,
                        onProgress = { progress -> progressChannel.trySend(progress) },
                    )
                } finally {
                    progressChannel.close()
                    collectorJob.join()
                }
            }
            if (workspace.workspaceSessionMarker !== marker) return
            blockedRefIds = result.output.blockedRefIds
            if (isFromComposer) {
                activeContextRefs = result.entry.thread.activeContextRefs
            }
            webSearchEnabled = result.entry.thread.webSearchEnabled
            writeMode = result.entry.thread.writeMode
            threads = (listOf(result.entry) + threads.filterNot { it.id == result.entry.id }).sortedWith(
                compareByDescending<WorkspaceAgentThreadEntry> { it.thread.lastMessageAt }
                    .thenByDescending { it.thread.createdAt }
                    .thenBy { it.id.value },
            )
            selectedThreadId = result.entry.id
            ensureAutoCurrentNoteRefForCompanion()
            if (result.output.autoAppliedChanges.isNotEmpty()) {
                workspace.refreshConfirmedWorkspace()
            }
            refreshCitationStatuses(result.entry)
            if (result.output.shouldGenerateTitle && backgroundScope != null) {
                val targetId = result.entry.id
                val expectedTitle = result.entry.thread.title
                backgroundScope.launch {
                    generateThreadTitleInBackground(targetId, expectedTitle, marker)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // 仅在调用前置校验或守护进程 RPC 异常导致未能落盘消息时在顶部横幅展示，绝不把草稿与引用强行回填输入框
            if (workspace.workspaceSessionMarker === marker) {
                turnErrorCode = classifyAgentTurnError(error)
                ensureAutoCurrentNoteRefForCompanion()
            }
        } finally {
            progressChannel.close()
            if (workspace.workspaceSessionMarker === marker) {
                runningThreadId = null
                pendingUserMessage = null
                liveProgress = null
            }
        }
    }

    /** 关闭顶部脱敏错误提示横幅。 */
    fun dismissTurnError() {
        turnErrorCode = null
    }

    /** 用户主动点击红色方块停止当前流式生成。 */
    fun stopGeneration() {
        workspace.gateway.agentHarness?.stopActiveTurn(runningThreadId)
    }

    /** 在工作区锁定时彻底销毁内存中的会话列表、无痕草稿与流式进度。 */
    fun clear() {
        fullScreenAgentActive = false; allNotesPageActive = false; memoryCenterPageActive = false; companionVisible = false
        mediumSidebarExpandedOverride = false; historyDialogOpen = false; showReturnToAgentPill = false
        threads = emptyList(); selectedThreadId = null; promptDraft = ""
        draftBoundNoteId = null; autoAttachDismissedNoteId = null
        lastSyncedCompanionContextKey = null; suppressNextNoteSyncForNoteId = null
        suppressCompanionContextSyncOnce = false
        activeContextRefs = emptyList(); blockedRefIds = emptySet(); selectedModelId = null
        thinkingEffort = AiThinkingEffort.OFF; retrievalScope = AiRetrievalScope.ALL_NOTES
        writeMode = AgentWriteMode.REVIEW; webSearchEnabled = false
        runningThreadId = null; pendingUserMessage = null; liveProgress = null; citationStatuses = emptyMap()
        highlightedCitation = null; turnErrorCode = null; activeReviewProposalId = null
        proposalBusy = false; proposalNoticeCode = null; composerFocusVersion = 0
        compactionBusy = false; turnRollbackBusy = false; editorToastMessage = null
        standaloneReviewProposal = null; noteOrganizeBusy = false; saveOrganizeBanner = null
        recentNoteOrder = emptyList(); loadedForMarker = null
    }

    /** 将选中会话的模型、思考、检索范围、写模式与活跃草稿引用同步至作曲框。 */
    internal fun applySelectedThreadToComposer(entry: WorkspaceAgentThreadEntry) {
        selectedThreadId = entry.id
        if (activeReviewProposalId != null &&
            entry.thread.proposals.none { it.id == activeReviewProposalId && it.status == AgentProposalStatus.PENDING }
        ) {
            activeReviewProposalId = null
            proposalNoticeCode = null
        }
        val model = resolveEffectiveAgentModel(workspace.agentSettings.snapshot, entry.thread.selectedModelId)
        selectedModelId = model?.id ?: entry.thread.selectedModelId
        thinkingEffort = coerceThinkingEffortForModel(entry.thread.thinkingEffort, model)
        retrievalScope = coerceRetrievalScopeForModel(entry.thread.retrievalScope, model)
        writeMode = if (entry.incognito || model?.toolsState == AiModelToolsState.CHAT_ONLY) {
            AgentWriteMode.REVIEW
        } else {
            entry.thread.writeMode
        }
        webSearchEnabled = entry.thread.webSearchEnabled && model?.toolsState != AiModelToolsState.CHAT_ONLY
        activeContextRefs = entry.thread.activeContextRefs
    }

    /** 原位更新会话条目而不改变列表顺序；若当前打开的旧 Diff 审阅提案已结案或降级为历史过期态，则自动退出审阅避免滞留。 */
    internal fun replaceThreadInPlace(updated: WorkspaceAgentThreadEntry) {
        threads = threads.map { if (it.id == updated.id) updated else it }
        val reviewingId = activeReviewProposalId
        if (reviewingId != null && updated.id == selectedThreadId) {
            val activeProp = updated.thread.proposals.firstOrNull { it.id == reviewingId }
            val shouldCloseReview = activeProp == null ||
                activeProp.status != AgentProposalStatus.PENDING ||
                resolveProposalDisplayMode(
                    proposal = activeProp,
                    conflict = evaluateProposalConflict(activeProp),
                    threadMessages = updated.thread.messages,
                    threadProposals = updated.thread.proposals,
                    isStreaming = false,
                    hasPendingUserTurn = pendingUserMessageForSelected != null,
                ) == AgentProposalDisplayMode.EXPIRED_COLLAPSED
            if (shouldCloseReview) {
                activeReviewProposalId = null
                proposalNoticeCode = null
            }
        }
    }

    /** 供同包扩展函数触发内存草稿同步。 */
    internal fun syncComposerDraftPublic() = syncComposerDraftInMemory()

    /** 在内存中同步当前会话的作曲框模型、思考强度、检索范围、写模式与草稿引用，零磁盘写入且保持 `lastMessageAt` 不变。 */
    private fun syncComposerDraftInMemory() {
        val current = selectedThreadEntry ?: return
        replaceThreadInPlace(
            current.copy(
                thread = current.thread.copy(
                    selectedModelId = selectedModelId,
                    thinkingEffort = thinkingEffort,
                    retrievalScope = retrievalScope,
                    writeMode = writeMode,
                    webSearchEnabled = webSearchEnabled,
                    activeContextRefs = activeContextRefs,
                ),
            ),
        )
    }

    /** 实时评估会话中已登记角标与最新笔记快照的修订状态。 */
    internal suspend fun refreshCitationStatuses(entry: WorkspaceAgentThreadEntry) {
        val gateway = workspace.gateway.agentHarness ?: return
        val allSources = entry.thread.messages.flatMap { it.sources }
        if (allSources.isEmpty()) {
            citationStatuses = emptyMap()
            return
        }
        runCatching { gateway.evaluateCitations(allSources) }.onSuccess { citationStatuses = it }
    }
}

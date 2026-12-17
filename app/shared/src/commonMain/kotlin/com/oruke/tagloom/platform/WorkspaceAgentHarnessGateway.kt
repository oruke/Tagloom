package com.oruke.tagloom.platform

import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AgentHarnessTurnOutput
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import kotlinx.serialization.Serializable

/**
 * 表示共享 UI 可消费的一条持久化或无痕内存 Agent 会话条目。
 */
@Serializable
data class WorkspaceAgentThreadEntry(
    /** 会话完整载荷。 */
    val thread: AgentThread,
    /** 是否为仅驻留已解锁内存、不落盘且不同步的无痕会话。 */
    val incognito: Boolean = false,
    /** 持久化会话的当前权威 revision；无痕会话为空。 */
    val revision: ObjectRevision? = null,
) {
    /** 会话稳定对象 ID 快捷读取属性。 */
    val id: ObjectId
        get() = thread.id
}

/**
 * 描述单轮内置 Agent 问答或被用户主动停止后的完成结果。
 */
@Serializable
data class WorkspaceAgentTurnResult(
    /** 已完成持久化确认（或无痕内存更新）的最新会话条目。 */
    val entry: WorkspaceAgentThreadEntry,
    /** 单轮模型生成与防幻觉引用核验结果。 */
    val output: AgentHarnessTurnOutput,
)

/**
 * 描述用户确认采纳修改提案并经单次原子事务提交后的目标笔记与会话更新结果。
 */
@Serializable
data class WorkspaceAgentProposalCommitOutcome(
    /** 已标记该提案为 `APPLIED`（或推进剩余项修订）并完成确认的最新会话条目。 */
    val entry: WorkspaceAgentThreadEntry,
    /** 同一事务中新建或更新确认的权威笔记快照视图。 */
    val committedNote: WorkspaceNote,
)

/**
 * 描述「将 Agent 助手回复存为新笔记」执行完成后的新建笔记与 AI 整理状态结果。
 */
@Serializable
data class WorkspaceSaveAssistantNoteOutcome(
    /** 已持久化确认的新建笔记快照视图。 */
    val note: WorkspaceNote,
    /** 本次保存是否成功经 AI 整理并自动匹配标题、类型、属性或优化排版。 */
    val organizedByAi: Boolean,
    /** 面向用户展示的一行中文整理说明；未触发 AI 或降级保存时为空。 */
    val summary: String? = null,
)

/**
 * 描述对已有笔记执行「✦ AI 整理」或保存后静默建议得到的无盘写入待审阅提案结果。
 */
@Serializable
data class WorkspaceNoteOrganizeOutcome(
    /** 面向用户展示的一行中文整理摘要。 */
    val summary: String,
    /** 遵循与 Agent 提案完全一致结构的细粒度待审阅提案（不落盘、不污染会话列表）。 */
    val proposal: AgentMutationProposal,
    /** 是否包含标题、笔记类型或属性/标签等元数据变更项。 */
    val hasMetadataChanges: Boolean,
    /** 是否包含正文段落结构或排版优化变更项。 */
    val hasStyleChanges: Boolean,
)

/**
 * 描述撤回会话最后一轮问答（及自动回滚该轮直写笔记改动）后的权威状态与原问题载荷。
 */
@Serializable
data class WorkspaceAgentTurnRollbackOutcome(
    /** 已移除最后一轮消息、提案与直写记录的最新会话条目。 */
    val entry: WorkspaceAgentThreadEntry,
    /** 被撤回那一轮的原用户提问文本（供「重试」直接原样重发）。 */
    val originalPrompt: String,
    /** 被撤回那一轮的原 `@` 上下文引用快照（供「重试」直接原样重发）。 */
    val originalContextRefs: List<AgentContextRef> = emptyList(),
    /** 本次撤回中自动逆向恢复（或软删除新建）的普通笔记篇数。 */
    val revertedNoteCount: Int = 0,
    /** 因事后已被用户手工二次编辑或锁定而保留现态未强行覆盖的笔记标题列表。 */
    val skippedManualEditNotes: List<String> = emptyList(),
    /** 本轮中已由用户手动采纳落盘的审阅提案所涉及笔记标题列表（已保留其落盘内容）。 */
    val preservedAppliedProposalNotes: List<String> = emptyList(),
)

/**
 * 抽象共享双形态 Agent UI（全屏工作台与右侧伴随栏）所需的会话管理与流式推理网关。
 *
 * 实现必须保证：
 * 1. 纯浏览点击、切换模型、挂载引用或重命名绝不修改 `lastMessageAt`，杜绝侧栏「最近会话」跳动；
 * 2. 流式生成与中间工具步期间零磁盘写入，仅在持久化会话创建、单轮完成/用户停止或元数据变更时单次提交事务；
 * 3. 无痕会话仅驻留已解锁内存，工作区锁定时立即取消在途请求并清空无痕状态。
 */
interface WorkspaceAgentHarnessGateway {
    /**
     * 读取当前已解锁会话内的全部未删除持久化会话与无痕会话（纯只读，不修改任何排序时间戳）。
     *
     * @return 按 `lastMessageAt` 降序稳定排列的会话条目列表。
     */
    suspend fun listThreads(): List<WorkspaceAgentThreadEntry>

    /**
     * 创建一条新的持久化或无痕会话。
     *
     * @param incognito 为 `true` 时仅驻留已解锁会话内存，不写入 `threads/` 或加密同步目录。
     * @param selectedModelId 初始选中模型复合 ID；为空时回退至工作区默认模型或首个启用模型。
     * @param thinkingEffort 初始思考强度档位。
     * @param retrievalScope 初始检索暴露范围（默认全工作区允许访问笔记自主探索）。
     * @param initialContextRefs 初始挂载的 `@` 上下文引用列表。
     * @param initialTitle 初始占位标题。
     * @param writeMode 初始普通笔记写工具执行模式（默认审阅 Diff 提案）。
     * @param boundNoteId 可选伴随栏专属归属笔记 ID；通用全屏、记忆中心或全部笔记页会话为 `null`。
     * @return 新建会话条目。
     */
    suspend fun createThread(
        incognito: Boolean = false,
        selectedModelId: String? = null,
        thinkingEffort: AiThinkingEffort = AiThinkingEffort.OFF,
        retrievalScope: AiRetrievalScope = AiRetrievalScope.ALL_NOTES,
        initialContextRefs: List<AgentContextRef> = emptyList(),
        initialTitle: String = "新对话",
        writeMode: AgentWriteMode = AgentWriteMode.REVIEW,
        boundNoteId: ObjectId? = null,
    ): WorkspaceAgentThreadEntry

    /**
     * 更新会话标题、归档状态或作曲框模型/思考/范围/写模式/引用配置，严格保持 `lastMessageAt` 不变。
     *
     * @param threadId 目标会话 ID。
     * @param title 新标题；为空时不修改。
     * @param archived 新归档状态；为空时不修改。
     * @param selectedModelId 新选中模型 ID；仅在 `updateSelectedModel = true` 时生效。
     * @param updateSelectedModel 是否显式更新 `selectedModelId`。
     * @param thinkingEffort 新思考档位；为空时不修改。
     * @param retrievalScope 新检索范围；为空时不修改。
     * @param activeContextRefs 新活跃引用列表；为空时不修改。
     * @param writeMode 新写工具执行模式；为空时不修改。
     * @return 更新后的会话条目。
     */
    suspend fun updateThreadState(
        threadId: ObjectId,
        title: String? = null,
        archived: Boolean? = null,
        selectedModelId: String? = null,
        updateSelectedModel: Boolean = false,
        thinkingEffort: AiThinkingEffort? = null,
        retrievalScope: AiRetrievalScope? = null,
        activeContextRefs: List<AgentContextRef>? = null,
        writeMode: AgentWriteMode? = null,
    ): WorkspaceAgentThreadEntry

    /**
     * 删除指定会话（持久化会话写入加密 tombstone，无痕会话从内存移除）。
     *
     * @param threadId 待删除会话对象 ID。
     */
    suspend fun deleteThread(threadId: ObjectId)

    /**
     * 执行一轮用户提问与受控知识库/联网工具循环，完成后单次持久化更新（无痕会话仅更新内存）。
     *
     * @param threadId 目标会话 ID。
     * @param userPrompt 用户输入文本。
     * @param contextRefs 本轮挂载的 `@` 引用列表。
     * @param selectedModelId 本轮选中的模型复合 ID。
     * @param thinkingEffort 本轮选中的思考强度。
     * @param retrievalScope 本轮激活的检索范围。
     * @param webSearchEnabled 本轮是否开启统一联网搜索工具（默认关闭）。
     * @param activeNoteId 当前编辑器打开的笔记 ID（仅提供轻量定位提示，不整篇注入正文）。
     * @param writeMode 本轮普通笔记写工具执行模式；为空时跟随会话当前配置。
     * @param onProgress 流式增量内存回调（禁止写盘）。
     * @return 完成或被用户手动停止后的结果。
     */
    suspend fun runTurn(
        threadId: ObjectId,
        userPrompt: String,
        contextRefs: List<AgentContextRef>,
        selectedModelId: String?,
        thinkingEffort: AiThinkingEffort,
        retrievalScope: AiRetrievalScope,
        webSearchEnabled: Boolean = false,
        activeNoteId: ObjectId? = null,
        writeMode: AgentWriteMode? = null,
        onProgress: (AgentHarnessProgress) -> Unit = {},
    ): WorkspaceAgentTurnResult

    /**
     * 由用户主动点击「停止」按钮终止当前在途生成，保留已流式接收的部分正文并正常落盘。
     *
     * @param threadId 可选限定会话 ID；为空时停止当前活动生成。
     */
    fun stopActiveTurn(threadId: ObjectId? = null)

    /**
     * 针对给定来源台账列表实时核对当前工作区中的最新笔记与段落状态。
     *
     * @param entries 待核验的来源条目列表。
     * @return `sourceIndex -> AgentCitationStatus` 映射表。
     */
    suspend fun evaluateCitations(entries: List<AgentSourceEntry>): Map<Int, AgentCitationStatus>

    /**
     * 切换待审阅提案中单个细粒度变更项的「采纳 / 跳过」勾选状态（不修改 `lastMessageAt`）。
     *
     * @param threadId 所属会话 ID。
     * @param proposalId 目标提案 ID。
     * @param itemId 目标变更项 ID。
     * @param accepted 为真表示采纳，为假表示跳过。
     * @return 更新后的会话条目。
     */
    suspend fun updateProposalItemAccepted(
        threadId: ObjectId,
        proposalId: String,
        itemId: String,
        accepted: Boolean,
    ): WorkspaceAgentThreadEntry

    /**
     * 放弃指定待确认修改提案（标记为 `DISCARDED`，不改动目标笔记与 `lastMessageAt`）。
     *
     * @param threadId 所属会话 ID。
     * @param proposalId 目标提案 ID。
     * @return 更新后的会话条目。
     */
    suspend fun discardProposal(
        threadId: ObjectId,
        proposalId: String,
    ): WorkspaceAgentThreadEntry

    /**
     * 当目标笔记在提案冻结后发生手动编辑导致 `expectedRevision` 过期时，基于最新已确认快照重新校验并刷新提案基准。
     *
     * @param threadId 所属会话 ID。
     * @param proposalId 目标提案 ID。
     * @return 刷新 `expectedRevision` 与旧值预览后的会话条目。
     */
    suspend fun recalculateProposal(
        threadId: ObjectId,
        proposalId: String,
    ): WorkspaceAgentThreadEntry

    /**
     * 将提案中所有勾选采纳的变更项（或 [applyAll] 为真时的全部变更项）与会话提案 `APPLIED` 状态在单次 `TransactionCoordinator` 原子事务中一并落盘确认。
     *
     * @param threadId 所属会话 ID。
     * @param proposalId 目标提案 ID。
     * @param applyAll 为 `true` 时忽略单项跳过状态一键应用提案全部变更项；默认 `false` 仅应用已勾选项。
     * @return 新确认的权威笔记与会话条目。
     */
    suspend fun applyProposal(
        threadId: ObjectId,
        proposalId: String,
        applyAll: Boolean = false,
    ): WorkspaceAgentProposalCommitOutcome

    /**
     * 立即原子应用指定待审阅提案中的单个变更项：若为最后一项则完结提案为 `APPLIED`，否则移除该项并推进剩余项的 `expectedRevision`。
     *
     * @param threadId 所属会话 ID。
     * @param proposalId 目标提案 ID。
     * @param itemId 待立即落盘的单个变更项 ID。
     * @return 新确认的权威笔记与更新后的会话条目。
     */
    suspend fun applyProposalItem(
        threadId: ObjectId,
        proposalId: String,
        itemId: String,
    ): WorkspaceAgentProposalCommitOutcome = applyProposal(threadId, proposalId, applyAll = false)

    /**
     * 将助手回复 Markdown 存为新笔记：当工作区存在可用模型时自动调用 AI 匹配已有笔记类型、补齐属性/标签并优化排版，不可用时自动降级本地直接保存。
     *
     * @param markdown 助手回复原始 Markdown 正文。
     * @param fallbackTitle 未能使用 AI 生成标题时的本地兜底标题。
     * @return 已落盘的新笔记与 AI 整理标记。
     */
    suspend fun saveAssistantMarkdownAsNewNote(
        markdown: String,
        fallbackTitle: String,
    ): WorkspaceSaveAssistantNoteOutcome = error("save-assistant-note-unsupported")

    /**
     * 在零磁盘写入前提下调用 AI 分析目标笔记，生成包含元数据与可选正文排版建议的独立待审阅 [AgentMutationProposal]。
     *
     * 门禁约定：`LOCKED` 笔记一律返回 `null`；[backgroundSilent] 为真时仅对 `ALLOW` 笔记执行，绝不发送 `REFERENCE_ONLY` 笔记。
     *
     * @param noteId 目标笔记稳定 ID。
     * @param allowStyleOptimization 是否一并输出正文排版优化项（保存后后台静默建议传 `false`）。
     * @param backgroundSilent 是否为保存后后台静默触发。
     * @return 非空整理提案；无建议、被策略拦截或模型不可用时返回 `null`。
     */
    suspend fun organizeNoteAsProposal(
        noteId: ObjectId,
        allowStyleOptimization: Boolean = true,
        backgroundSilent: Boolean = false,
    ): WorkspaceNoteOrganizeOutcome? = null

    /**
     * 原子提交由编辑页「✦ AI 整理」或保存建议横幅生成的独立待审阅提案（支持应用已选、一键全量应用或单块立即应用）。
     *
     * @param proposal 独立待审阅提案（不归属任何聊天会话）。
     * @param onlyItemId 非空时仅立即提交该单个变更项。
     * @param applyAll 为 `true` 时一键提交提案全部变更项。
     * @return 新确认的权威笔记快照。
     */
    suspend fun applyStandaloneProposal(
        proposal: AgentMutationProposal,
        onlyItemId: String? = null,
        applyAll: Boolean = false,
    ): WorkspaceNote = error("apply-standalone-proposal-unsupported")

    /**
     * 手动对指定会话执行一次两阶段无损上下文压缩（保持 `lastMessageAt` 不变，保留近期 `retainPercent` 对话、活跃 `@` 引用与待审提案）。
     *
     * @param threadId 目标会话 ID。
     * @param activeContextRefs 当前作曲框挂载的活跃 `@` 引用快照；为空时沿用会话已存引用。
     * @return 追加了手动压缩节点并更新活跃窗口水位后的最新会话条目。
     */
    suspend fun compactThread(
        threadId: ObjectId,
        activeContextRefs: List<AgentContextRef>? = null,
    ): WorkspaceAgentThreadEntry

    /**
     * 在首轮对话完成后异步调用轻量模型生成会话标题（严格不改动 `lastMessageAt`，绝不覆盖用户手动重命名）。
     *
     * @param threadId 目标会话对象 ID。
     * @param expectedCurrentTitle 触发异步生成时的会话标题快照；若期间已被用户修改则跳过写回。
     * @return 更新后或未改动的会话条目。
     */
    suspend fun generateThreadTitle(
        threadId: ObjectId,
        expectedCurrentTitle: String? = null,
    ): WorkspaceAgentThreadEntry = listThreads().first { it.id == threadId }

    /**
     * 对 `AUTO_APPLY` 模式下落盘的单次普通笔记直写记录执行原子一键撤销（不改动 `lastMessageAt`）。
     *
     * @param threadId 所属会话对象 ID。
     * @param changeId 待撤销的自动直写记录 ID。
     * @return 更新 `undone = true` 后的最新会话条目。
     */
    suspend fun undoAutoAppliedChange(
        threadId: ObjectId,
        changeId: String,
    ): WorkspaceAgentThreadEntry = listThreads().first { it.id == threadId }

    /**
     * 撤回指定会话的最后一轮问答，自动回滚该轮未撤销的 `AUTO_APPLY` 直写笔记改动（若笔记事后已被手动二次编辑或锁定则跳过保留不强覆盖），
     * 并返回原提问与原引用以支持「重试 = 撤回本轮改动 + 原样重发」。
     *
     * @param threadId 目标会话对象 ID。
     * @return 更新后的会话条目、原提问载荷与回滚摘要。
     */
    suspend fun rollbackLastTurn(
        threadId: ObjectId,
    ): WorkspaceAgentTurnRollbackOutcome = error("rollback-last-turn-unsupported")
}

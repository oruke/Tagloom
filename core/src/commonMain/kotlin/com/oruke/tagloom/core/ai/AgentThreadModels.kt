package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.TagId
import kotlinx.serialization.Serializable

/**
 * 定义内置 Agent 执行普通笔记修改时的写入模式。
 */
@Serializable
enum class AgentWriteMode {
    /** 审阅模式（默认）：新建、局部补丁与元数据更新先生成待确认 Diff 提案，用户采纳后落盘。 */
    REVIEW,

    /** 自动直写模式：普通笔记写入直接通过事务协调器原子落盘，并在轨迹中提供单步一键撤销。 */
    AUTO_APPLY,
}

/**
 * 定义作曲框通过 `@` 挂载的上下文引用类别。
 */
@Serializable
enum class AgentContextRefKind {
    /** 单篇笔记（支持二次勾选或排除具体稳定 [BlockId]）。 */
    NOTE,

    /** 从选区或块手柄精确挂载的一组正文段落。 */
    BLOCKS,

    /** 笔记类型及其子类型闭包检索范围（自动排除 `REFERENCE_ONLY` 与 `LOCKED`）。 */
    TAG_SCOPE,

    /** 已保存查询结果范围（自动排除 `REFERENCE_ONLY` 与 `LOCKED`）。 */
    SAVED_QUERY_SCOPE,
}

/**
 * 描述一条挂载在会话作曲框或已发送用户消息上的 `@` 上下文引用。
 */
@Serializable
data class AgentContextRef(
    /** 引用 chip 稳定标识。 */
    val id: String,
    /** 引用类别。 */
    val kind: AgentContextRefKind,
    /** 目标笔记 ID（`NOTE` 与 `BLOCKS` 必填）。 */
    val noteId: ObjectId? = null,
    /** 显式限定包含的稳定段落 ID 列表；在 `NOTE` 模式下为空表示包含整篇笔记活动段落。 */
    val blockIds: List<BlockId> = emptyList(),
    /** 在 `NOTE` 二次勾选面板中显式排除的稳定段落 ID 列表。 */
    val excludedBlockIds: List<BlockId> = emptyList(),
    /** 目标笔记类型 ID（`TAG_SCOPE` 必填）。 */
    val tagId: TagId? = null,
    /** 目标保存查询 ID（`SAVED_QUERY_SCOPE` 必填）。 */
    val queryId: ObjectId? = null,
    /** 位于加密会话快照内的展示标题快照。 */
    val label: String,
    /** 从编辑器精确划选摘录的原文内容（单段切片或跨段选区）；用于界面预览卡与发送给模型的精准锚定。 */
    val quotedText: String? = null,
    /** 是否由伴随栏为当前打开笔记自动挂载的默认上下文芯片（便于界面展示「当前笔记」徽标及区分手动 `@` 引用生命周期）。 */
    val autoAttached: Boolean = false,
)

/**
 * 描述 `SourceLedger` 登记并随加密会话持久化的单条真实来源证据。
 */
@Serializable
data class AgentSourceEntry(
    /** 从 `1` 开始的角标序号，对应回答正文中的 `[1]`、`[2]`。 */
    val sourceIndex: Int,
    /** 来源笔记稳定对象 ID。 */
    val noteId: ObjectId,
    /** 读取时的笔记标题。 */
    val noteTitle: String,
    /** 来源精确段落 ID；整篇摘要级引用时可为空。 */
    val blockId: BlockId? = null,
    /** 读取时的笔记协议 revision（`actorId:sequence`）。 */
    val revision: String,
    /** 脱敏截断后的原段落摘录预览（仅存于加密快照与已解锁内存）。 */
    val excerpt: String,
)

/**
 * 描述点击或悬浮来源角标时与当前工作区最新笔记快照实时核对后的状态。
 */
@Serializable
enum class AgentCitationStatus {
    /** 目标笔记与段落仍然存在且内容未发生实质变更。 */
    VERIFIED,

    /** 目标笔记或对应段落已在对话后被编辑更新。 */
    UPDATED,

    /** 目标笔记或对应段落已被删除。 */
    REMOVED,
}

/**
 * 描述工具调用轨迹条目的实时执行状态，用于流式过程时间线与结束后摘要复查。
 */
@Serializable
enum class AgentToolTraceStatus {
    /** 工具正在执行中（仅存于内存流式进度，落盘前必收敛为终态）。 */
    RUNNING,

    /** 工具已成功执行完毕。 */
    SUCCEEDED,

    /** 工具因权限门禁、网络错误或参数校验失败。 */
    FAILED,
}

/**
 * 描述内置 [AgentHarness] 在单轮流式推理期间所处的实时阶段，用于界面即时状态反馈。
 */
@Serializable
enum class AgentTurnStage {
    /** 已发出请求，正在建立连接并等待模型首帧响应。 */
    CONNECTING,

    /** 首字到达前遇到瞬时故障（如 503/429 或连接中断），正在执行短退避自动重试。 */
    RETRYING,

    /** 正在接收模型深度思考推理流。 */
    THINKING,

    /** 模型正在组装工具调用请求。 */
    TOOL_PREPARING,

    /** 正在执行本地知识库检索、提案预演或联网搜索工具。 */
    TOOL_RUNNING,

    /** 正在流式输出最终回复正文。 */
    GENERATING,
}

/**
 * 标识工具调用轨迹的功能类别，供极简左侧时间轴按类别渲染图标与视觉分组。
 */
@Serializable
enum class AgentToolCategory {
    /** 工作区全文、条件或保存查询检索。 */
    SEARCH,

    /** 笔记、段落或反向链接读取。 */
    READ,

    /** 笔记标题大纲与结构/Schema 探查。 */
    OUTLINE,

    /** 长期记忆中心召回与写入。 */
    MEMORY,

    /** 普通笔记新建、局部补丁与元数据更新。 */
    WRITE,

    /** 联网搜索与公开网页读取。 */
    WEB,

    /** 其他或扩展工具。 */
    OTHER,
}

/**
 * 描述工具调用轨迹中可直接点击跳转到编辑器的脱敏笔记关联项。
 */
@Serializable
data class AgentTraceNoteLink(
    /** 目标笔记稳定对象 ID。 */
    val noteId: ObjectId,
    /** 目标笔记展示标题（仅存于加密会话快照中）。 */
    val title: String,
)

/**
 * 描述助手回复前执行的一次知识库或联网工具调用摘要。
 */
@Serializable
data class AgentToolTrace(
    /** 工具调用唯一标识。 */
    val callId: String,
    /** 稳定 snake_case 工具名称（如 `search_notes`、`get_note`、`web_search`）。 */
    val toolName: String,
    /** 面向可折叠轨迹条的单行摘要说明。 */
    val summary: String,
    /** 本次调用精读或命中的笔记篇数。 */
    val readNoteCount: Int = 0,
    /** 本次调用读取的正文段落数。 */
    val readBlockCount: Int = 0,
    /** 因 `AiAccessPolicy`（`REFERENCE_ONLY` / `LOCKED`）自动跳过的受保护笔记篇数。 */
    val skippedProtectedCount: Int = 0,
    /** 调用是否成功完成。 */
    val succeeded: Boolean = true,
    /** 本次调用的实时/最终执行状态（旧快照反序列化默认回退为成功）。 */
    val status: AgentToolTraceStatus = if (succeeded) AgentToolTraceStatus.SUCCEEDED else AgentToolTraceStatus.FAILED,
    /** 本次调用实际耗时毫秒数；进行中或历史快照为空。 */
    val durationMillis: Long? = null,
    /** 面向展开时间线展示的脱敏参数或结果补充说明（如检索词或域名）。 */
    val detail: String? = null,
    /** 当处于 `AUTO_APPLY` 自动直写模式并完成落盘时，关联的单步可撤销记录 ID。 */
    val autoAppliedChangeId: String? = null,
    /** 工具功能类别，用于时间轴分类图标展示。 */
    val category: AgentToolCategory = AgentToolCategory.OTHER,
    /** 脱敏后的紧凑参数摘要（如搜索词、分页区间或目标域名），供点击单步展开查看。 */
    val argumentPreview: String? = null,
    /** 本次调用命中或写入的关联笔记列表，供时间轴单步展开后直接点击跳转。 */
    val targetNotes: List<AgentTraceNoteLink> = emptyList(),
)

/**
 * 标识助手回合真实交错执行步骤的类型。
 */
@Serializable
enum class AgentExecutionStepKind {
    /** 模型深度思考片段。 */
    THINKING,

    /** 单步或同轮并行的一组工具调用节点。 */
    TOOL_GROUP,
}

/**
 * 描述助手回合按真实发生顺序记录的单个交错执行步骤（思考片段或单步/并行工具组）。
 *
 * 旧会话快照缺失此字段时默认为空列表，UI 自动无损回退展示 `thinkingSummary + toolTraces`。
 */
@Serializable
data class AgentExecutionStep(
    /** 步骤稳定标识。 */
    val id: String,
    /** 步骤类型（思考片段或工具调用组）。 */
    val kind: AgentExecutionStepKind,
    /** 当 [kind] 为 [AgentExecutionStepKind.THINKING] 时承载的该段思考推理文本。 */
    val thinkingText: String = "",
    /** 当 [kind] 为 [AgentExecutionStepKind.TOOL_GROUP] 时承载的一条或多条（并行）工具轨迹。 */
    val traces: List<AgentToolTrace> = emptyList(),
    /** 该步骤总耗时毫秒数；进行中时可为空。 */
    val durationMillis: Long? = null,
)

/**
 * 描述 `AUTO_APPLY` 模式下直接通过事务协调器落盘的一次普通笔记写入记录，供过程轨迹提供跳转与一键撤销。
 */
@Serializable
data class AgentAutoAppliedChange(
    /** 变更记录稳定不透明 ID。 */
    val id: String,
    /** 所属助手回复消息稳定 ID。 */
    val messageId: String,
    /** 触发本次直写的工具名称（`create_note` / `patch_note_blocks` / `update_note_metadata`）。 */
    val toolName: String,
    /** 目标笔记稳定对象 ID。 */
    val noteId: ObjectId,
    /** 写入后的笔记标题快照。 */
    val noteTitle: String,
    /** 面向界面的单行改动摘要（如修改字段与段落数）。 */
    val summary: String,
    /** 是否为本次新建的笔记（撤销时将执行 tombstone 软删除）。 */
    val createdNewNote: Boolean = false,
    /** 修改前笔记权威快照的规范化 JSON（位于加密会话快照内，供一键撤销精准还原）。 */
    val previousNoteSnapshotJson: String? = null,
    /** 本次直写确认后的目标笔记 revision。 */
    val committedRevision: String,
    /** 写入完成时间（UTC ISO-8601）。 */
    val createdAt: String,
    /** 是否已被用户点击一键撤销。 */
    val undone: Boolean = false,
)

/**
 * 描述 `AgentThread` 中的单条用户提问或助手回复消息。
 */
@Serializable
data class AgentThreadMessage(
    /** 消息稳定不透明 ID，用于多端三方合并保序并集。 */
    val id: String,
    /** 消息角色（`USER` 或 `ASSISTANT`）。 */
    val role: AiChatRole,
    /** 消息 Markdown 正文。 */
    val content: String,
    /** 模型思考过程摘要（不支持或关闭思考时为空串）。 */
    val thinkingSummary: String = "",
    /** 消息创建或完成时间（UTC ISO-8601）。 */
    val createdAt: String,
    /** 用户提问时挂载的 `@` 上下文引用列表。 */
    val contextRefs: List<AgentContextRef> = emptyList(),
    /** 助手回复关联的只读工具调用轨迹列表。 */
    val toolTraces: List<AgentToolTrace> = emptyList(),
    /** 助手回复按真实发生时序记录的交错执行步骤流（思考片段与单步/并行工具组；旧快照为空时回退渲染）。 */
    val executionSteps: List<AgentExecutionStep> = emptyList(),
    /** 助手回复登记的防幻觉本地笔记来源台账条目列表。 */
    val sources: List<AgentSourceEntry> = emptyList(),
    /** 助手回复通过联网工具真实读取到的公开网页外链来源列表。 */
    val webSources: List<AgentWebSource> = emptyList(),
    /** 该回合（含中间工具步）消耗的真实或估算 Token 用量明细。 */
    val usage: AiTokenUsage? = null,
    /** 该回复是否由用户主动点击「停止」提前终止并保留已生成内容。 */
    val stoppedByUser: Boolean = false,
    /** 触发单轮步数或上下文预算护栏时的温和说明。 */
    val guardrailNotice: String? = null,
    /** 本轮在自动重试耗尽后仍因上游或网络异常中断时的脱敏错误编码（如 `server:http_503_UNAVAILABLE`）；正常完成或手动停止时为空。 */
    val errorCode: String? = null,
)

/**
 * 描述非破坏性存储在会话中的自动或手动上下文压缩摘要节点。
 */
@Serializable
data class AgentCompactionItem(
    /** 压缩节点稳定不透明 ID。 */
    val id: String,
    /** 压缩完成时间（UTC ISO-8601）。 */
    val createdAt: String,
    /** 被折叠进本摘要的最后一条早期消息 ID（压缩游标边界）。 */
    val upToMessageId: String,
    /** 触发压缩时的上下文窗口阈值百分比（手动触发时为 `0`）。 */
    val triggerPercent: Int,
    /** 本次压缩释放的近似活跃窗口 Token 数。 */
    val freedTokens: Int,
    /** 结构化保留脉络摘要正文。 */
    val summary: String,
    /** 生成摘要请求自身消耗的计费 Token 明细，照常计入累计账单。 */
    val compactionUsage: AiTokenUsage? = null,
)

/**
 * 描述当前活跃上下文窗口的三色分段 Token 占用明细。
 */
@Serializable
data class AgentContextBreakdown(
    /** 系统提示词占用的 Token 数。 */
    val systemTokens: Int = 0,
    /** 工具 Schema 与注入笔记上下文占用的 Token 数。 */
    val toolsTokens: Int = 0,
    /** 近期对话与思考消息占用的 Token 数。 */
    val messageTokens: Int = 0,
) {
    /** 当前活跃上下文总占用 Token 数。 */
    val usedTokens: Int
        get() = systemTokens + toolsTokens + messageTokens
}

/**
 * 表示持久化 Agent 会话的权威加密快照载荷（对应 `ObjectType.AGENT_THREAD`）。
 *
 * 外层受 HKDF `WrappingKeyPurpose.SNAPSHOT` + 随机 DEK 的双层 XChaCha20-Poly1305 信封保护；
 * 无痕会话仅驻留已解锁内存，不写入此快照。
 */
@Serializable
data class AgentThread(
    /** 会话载荷 schema 版本号。 */
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    /** 会话稳定不透明对象 ID（与 `SnapshotHeader.objectId` 一致）。 */
    val id: ObjectId,
    /** 面向用户展示的会话标题（仅存在于密文中）。 */
    val title: String,
    /** 会话首次创建时间（UTC ISO-8601）。 */
    val createdAt: String,
    /** 最近一次新建或实际发送/完成消息的活动时间（纯浏览点击严禁修改，保障侧栏零跳动）。 */
    val lastMessageAt: String,
    /** 会话是否已归档（归档后移出侧栏「最近会话 Top 5」与默认下拉列表）。 */
    val archived: Boolean = false,
    /** 伴随栏专属归属笔记 ID；全屏独立会话、记忆中心与全部笔记页会话为 `null`。 */
    val boundNoteId: ObjectId? = null,
    /** 当前会话选中的模型复合 ID（对应 `AiModelConfig.id`）。 */
    val selectedModelId: String? = null,
    /** 当前会话选中的深度思考档位。 */
    val thinkingEffort: AiThinkingEffort = AiThinkingEffort.OFF,
    /** 当前会话激活的检索暴露范围（默认全工作区允许访问笔记自主探索）。 */
    val retrievalScope: AiRetrievalScope = AiRetrievalScope.ALL_NOTES,
    /** 当前会话普通笔记写工具的执行模式（默认审阅 Diff 提案，可切换为全自动直写 + 一键撤销）。 */
    val writeMode: AgentWriteMode = AgentWriteMode.REVIEW,
    /** 当前会话是否由用户手动开启联网搜索（默认关闭，严格遵循隐私优先原则）。 */
    val webSearchEnabled: Boolean = false,
    /** 当前作曲框挂载但尚未发送的活跃 `@` 引用列表。 */
    val activeContextRefs: List<AgentContextRef> = emptyList(),
    /** 按时间与因果顺序排列的完整历史消息列表（自动压缩后仍无损保留）。 */
    val messages: List<AgentThreadMessage> = emptyList(),
    /** 会话中由内置写工具生成的待审阅、已应用或已放弃细粒度修改提案列表。 */
    val proposals: List<AgentMutationProposal> = emptyList(),
    /** 会话中处于 `AUTO_APPLY` 模式下直接落盘并可单步撤销的普通笔记写入记录列表。 */
    val autoAppliedChanges: List<AgentAutoAppliedChange> = emptyList(),
    /** 历次自动或手动上下文压缩生成的摘要节点列表。 */
    val compactions: List<AgentCompactionItem> = emptyList(),
    /** 当前生效的最新压缩节点 ID；为空表示尚未执行过压缩。 */
    val activeCompactionId: String? = null,
    /** 会话全生命周期累计计费 Token 账单（压缩上下文绝不清零此账单）。 */
    val cumulativeUsage: AiTokenUsage = AiTokenUsage(),
    /** 最近一轮完成后的活跃上下文三色分段基准。 */
    val latestContextBreakdown: AgentContextBreakdown = AgentContextBreakdown(),
) {
    /**
     * 根据会话中所有消息与压缩节点的 `usage` 记录确定性汇总累计计费账单。
     *
     * 多端三方合并后调用此方法，可确保两端独立对话消耗的 Token 被精确累加而非单侧覆盖。
     *
     * @return 汇总后的 [AiTokenUsage]。
     */
    fun recomputeCumulativeUsage(): AiTokenUsage {
        var total = AiTokenUsage()
        messages.forEach { message ->
            message.usage?.let { usage -> total += usage }
        }
        compactions.forEach { item ->
            item.compactionUsage?.let { usage -> total += usage }
        }
        return total
    }

    /**
     * 解析当前会话归属的笔记 ID：优先返回持久化的 [boundNoteId]，并对升级前缺少该字段的历史会话按确定性规则兜底推断。
     *
     * 老会话兜底规则：
     * - 排除仅调用记忆中心梳理工具（如 `memory_bootstrap`）而无单篇笔记修改/显式引用的通用会话；
     * - 当会话中的提案、自动直写记录与用户显式挂载的笔记/段落引用全部指向同一篇笔记时，归属该笔记，否则返回 `null`。
     *
     * @return 归属的笔记稳定 ID；通用全屏或跨笔记会话返回 `null`。
     */
    fun resolvedBoundNoteId(): ObjectId? {
        if (boundNoteId != null) return boundNoteId
        val noteIds = linkedSetOf<ObjectId>()
        proposals.forEach { proposal -> noteIds += proposal.noteId }
        autoAppliedChanges.forEach { change -> noteIds += change.noteId }
        messages.forEach { message ->
            if (message.role == AiChatRole.USER) {
                message.contextRefs.forEach { ref ->
                    if (ref.kind == AgentContextRefKind.NOTE || ref.kind == AgentContextRefKind.BLOCKS) {
                        ref.noteId?.let { noteIds += it }
                    }
                }
            }
        }
        activeContextRefs.forEach { ref ->
            if (ref.kind == AgentContextRefKind.NOTE || ref.kind == AgentContextRefKind.BLOCKS) {
                ref.noteId?.let { noteIds += it }
            }
        }
        return noteIds.singleOrNull()
    }

    companion object {
        /** 当前 `AgentThread` 协议 schema 版本。 */
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

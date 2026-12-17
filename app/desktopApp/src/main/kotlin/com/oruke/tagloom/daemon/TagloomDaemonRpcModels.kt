package com.oruke.tagloom.daemon

import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiRemoteModelInfo
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.ai.AiToolProbeResult
import com.oruke.tagloom.core.index.MemoryAccessStat
import com.oruke.tagloom.core.index.NoteBlockVectorRecord
import com.oruke.tagloom.core.index.NoteIndexDocument
import com.oruke.tagloom.core.index.SearchIndexCheckpoint
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.DatabaseDefinition
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.SavedQuery
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.ViewDefinition
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import com.oruke.tagloom.platform.WorkspaceAgentTurnResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 桌面 GUI 瘦客户端与本机 `tagloom-daemon` 内部回环 RPC 共享的 JSON 编解码器。
 */
internal val daemonRpcJson: Json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    explicitNulls = false
}

/**
 * 描述本机回环 RPC 统一错误响应（仅含脱敏错误分类与提示，绝不回显密钥或敏感笔记正文）。
 */
@Serializable
internal data class DaemonRpcError(
    /** 稳定错误码。 */
    val code: String,
    /** 面向调用方的脱敏错误说明。 */
    val message: String,
    /** 原始异常简短分类，便于瘦客户端还原预期异常类型。 */
    val exceptionKind: String = "IllegalStateException",
)

/**
 * 描述 Daemon 通过 `/v1/daemon/events` SSE 推送的轻量工作区刷新信号（不携带笔记明文）。
 */
@Serializable
internal data class DaemonWorkspaceEvent(
    /** 事件类型（如 `external_change`、`sync_updated`、`workspace_locked`）。 */
    val kind: String,
    /** 产生事件的 UTC ISO-8601 时间戳。 */
    val timestamp: String,
)

/** 承载仅包含单个可空值结果的简单包装。 */
@Serializable
internal data class DaemonNullableWrapper<T>(
    /** 可空返回值载荷。 */
    val value: T? = null,
)

/** 承载仅需传递单个可选 PIN 的请求。 */
@Serializable
internal data class DaemonPinRequest(
    /** 用户输入的本机 PIN。 */
    val pin: String? = null,
)

/** 承载在显式路径准备创建工作区的请求。 */
@Serializable
internal data class DaemonPrepareCreationAtRequest(
    /** 客户端原生目录选择器选定的空目录路径。 */
    val rootPath: String,
    /** 可选本机 PIN。 */
    val pin: String? = null,
)

/** 承载在显式路径使用 Recovery Key 恢复本机入口的请求。 */
@Serializable
internal data class DaemonUnlockWithRecoveryAtRequest(
    /** 客户端选定的既有工作区目录路径。 */
    val rootPath: String,
    /** Recovery Key 文本。 */
    val recoveryKeyText: String,
    /** 可选本机 PIN。 */
    val pin: String? = null,
)

/** 承载备份到显式文件路径的请求。 */
@Serializable
internal data class DaemonCreateBackupAtRequest(
    /** 目标备份文件路径。 */
    val destinationPath: String,
)

/** 承载从显式备份文件恢复到目标空目录的请求。 */
@Serializable
internal data class DaemonRestoreBackupAtRequest(
    /** 密文备份文件路径。 */
    val archivePath: String,
    /** 空恢复目录路径。 */
    val targetPath: String,
    /** Recovery Key 文本。 */
    val recoveryKeyText: String,
    /** 可选本机 PIN。 */
    val pin: String? = null,
)

/** 承载修改本机 PIN 的请求。 */
@Serializable
internal data class DaemonChangePinRequest(
    /** 当前本机 PIN。 */
    val currentPin: String,
    /** 新本机 PIN。 */
    val newPin: String,
)

/** 承载保存单篇 Note 的请求。 */
@Serializable
internal data class DaemonSaveNoteRequest(
    /** 既有 Note ID；新建时为空。 */
    val objectId: ObjectId? = null,
    /** 完整 Note 载荷。 */
    val note: Note,
    /** 期望乐观并发 revision。 */
    val expectedRevision: ObjectRevision? = null,
)

/** 承载单个对象 ID 的请求。 */
@Serializable
internal data class DaemonObjectIdRequest(
    /** 目标对象稳定 ID。 */
    val objectId: ObjectId,
)

/** 承载单个标签 ID 的请求。 */
@Serializable
internal data class DaemonTagIdRequest(
    /** 目标标签稳定 ID。 */
    val tagId: TagId,
)

/** 承载单个字符串标识（如连接 ID、模型复合 ID 或 principalId）的请求。 */
@Serializable
internal data class DaemonStringIdRequest(
    /** 目标不透明 ID。 */
    val id: String,
)

/** 承载原子创建 Database 与初始 View 的请求。 */
@Serializable
internal data class DaemonCreateDatabaseRequest(
    /** Database 权威定义。 */
    val database: DatabaseDefinition,
    /** 初始 View 权威定义。 */
    val initialView: ViewDefinition,
)

/** 承载重建索引的请求。 */
@Serializable
internal data class DaemonIndexRebuildRequest(
    /** 权威文档集合。 */
    val documents: List<NoteIndexDocument>,
    /** 权威边界 checkpoint。 */
    val checkpoint: SearchIndexCheckpoint,
)

/** 承载反向链接查询的请求。 */
@Serializable
internal data class DaemonBacklinksRequest(
    /** 目标 Note ID。 */
    val targetNoteId: ObjectId,
    /** 可选目标 Block ID。 */
    val targetBlockId: BlockId? = null,
    /** 允许的 AI 访问策略集合；为空表示持有者全量视图。 */
    val allowedAiPolicies: Set<AiAccessPolicy>? = null,
)

/** 承载记录记忆访问统计的请求。 */
@Serializable
internal data class DaemonRecordMemoryAccessRequest(
    /** 命中的记忆 ID 列表。 */
    val noteIds: List<ObjectId>,
    /** 访问 UTC 时间戳。 */
    val accessedAt: String,
)

/** 承载读取记忆访问统计的请求。 */
@Serializable
internal data class DaemonReadMemoryAccessStatsRequest(
    /** 目标记忆 ID 集合。 */
    val noteIds: Set<ObjectId>,
)

/** 承载读取记忆访问统计的响应。 */
@Serializable
internal data class DaemonReadMemoryAccessStatsResponse(
    /** 以 `noteId.value` 为键的统计映射。 */
    val stats: Map<String, MemoryAccessStat>,
)

/** 承载写入笔记派生向量的请求。 */
@Serializable
internal data class DaemonUpsertNoteVectorsRequest(
    /** 目标笔记 ID。 */
    val noteId: ObjectId,
    /** 模型指纹。 */
    val modelFingerprint: String,
    /** 向量记录列表。 */
    val vectors: List<NoteBlockVectorRecord>,
)

/** 承载读取笔记已有块向量哈希的请求。 */
@Serializable
internal data class DaemonReadVectorHashesRequest(
    /** 目标笔记 ID。 */
    val noteId: ObjectId,
    /** 模型指纹。 */
    val modelFingerprint: String,
)

/** 承载向量近邻检索的请求。 */
@Serializable
internal data class DaemonSearchVectorsRequest(
    /** 查询向量。 */
    val queryVector: List<Float>,
    /** 激活模型指纹。 */
    val modelFingerprint: String,
    /** 返回上限。 */
    val limit: Int,
    /** 允许的 AI 访问策略集合。 */
    val allowedAiPolicies: Set<AiAccessPolicy>? = null,
    /** 可选候选笔记 ID 白名单。 */
    val allowedNoteIds: Set<ObjectId>? = null,
)

/** 承载批量导入远端模型的请求。 */
@Serializable
internal data class DaemonImportRemoteModelsRequest(
    /** 所属连接 ID。 */
    val connectionId: String,
    /** 远端模型候选列表。 */
    val remoteModels: List<AiRemoteModelInfo>,
)

/** 承载保存或清除联网搜索 API Key 的请求。 */
@Serializable
internal data class DaemonSaveWebSearchApiKeyRequest(
    /** 新密钥明文（仅走本机回环 owner 通道）。 */
    val newApiKeyInput: String = "",
    /** 是否清除已保存密钥。 */
    val clearSaved: Boolean = false,
)

/** 承载模型工具调用探针组合响应。 */
@Serializable
internal data class DaemonToolProbeResponse(
    /** 探针实测结果。 */
    val probe: AiToolProbeResult,
    /** 更新后的配置快照。 */
    val snapshot: WorkspaceAgentConfigSnapshot,
)

/** 承载创建内置 Agent 会话的请求。 */
@Serializable
internal data class DaemonCreateThreadRequest(
    /** 是否为无痕会话。 */
    val incognito: Boolean = false,
    /** 初始选中模型复合 ID。 */
    val selectedModelId: String? = null,
    /** 初始思考档位。 */
    val thinkingEffort: AiThinkingEffort = AiThinkingEffort.OFF,
    /** 初始检索范围。 */
    val retrievalScope: AiRetrievalScope = AiRetrievalScope.ALL_NOTES,
    /** 初始挂载 `@` 引用。 */
    val initialContextRefs: List<AgentContextRef> = emptyList(),
    /** 初始标题。 */
    val initialTitle: String = "新对话",
    /** 初始普通笔记写工具模式。 */
    val writeMode: AgentWriteMode = AgentWriteMode.REVIEW,
    /** 伴随栏专属归属笔记 ID；通用全屏、记忆中心或全部笔记页会话为 `null`。 */
    val boundNoteId: ObjectId? = null,
)

/** 承载更新内置 Agent 会话元数据的请求。 */
@Serializable
internal data class DaemonUpdateThreadStateRequest(
    /** 目标会话 ID。 */
    val threadId: ObjectId,
    /** 可选新标题。 */
    val title: String? = null,
    /** 可选归档标记。 */
    val archived: Boolean? = null,
    /** 可选选中模型复合 ID。 */
    val selectedModelId: String? = null,
    /** 是否显式更新 `selectedModelId`。 */
    val updateSelectedModel: Boolean = false,
    /** 可选思考档位。 */
    val thinkingEffort: AiThinkingEffort? = null,
    /** 可选检索范围。 */
    val retrievalScope: AiRetrievalScope? = null,
    /** 可选活跃引用列表。 */
    val activeContextRefs: List<AgentContextRef>? = null,
    /** 可选普通笔记写工具执行模式。 */
    val writeMode: AgentWriteMode? = null,
)

/** 承载执行单轮内置 Agent 问答与流式 SSE 推送的请求。 */
@Serializable
internal data class DaemonRunAgentTurnRequest(
    /** 目标会话 ID。 */
    val threadId: ObjectId,
    /** 用户提问文本。 */
    val userPrompt: String,
    /** 本轮挂载的 `@` 引用。 */
    val contextRefs: List<AgentContextRef> = emptyList(),
    /** 本轮选中的模型复合 ID。 */
    val selectedModelId: String? = null,
    /** 本轮思考档位。 */
    val thinkingEffort: AiThinkingEffort = AiThinkingEffort.OFF,
    /** 本轮检索范围。 */
    val retrievalScope: AiRetrievalScope = AiRetrievalScope.ALL_NOTES,
    /** 本轮是否启用联网搜索。 */
    val webSearchEnabled: Boolean = false,
    /** 当前编辑器打开的笔记轻量定位提示 ID。 */
    val activeNoteId: ObjectId? = null,
    /** 本轮写工具执行模式。 */
    val writeMode: AgentWriteMode? = null,
)

/** 承载异步生成会话标题的请求。 */
@Serializable
internal data class DaemonGenerateThreadTitleRequest(
    /** 目标会话 ID。 */
    val threadId: ObjectId,
    /** 触发生成前的标题快照，用于并发防覆盖校验。 */
    val expectedCurrentTitle: String? = null,
)

/** 承载撤销单条自动直写变更的请求。 */
@Serializable
internal data class DaemonUndoAutoAppliedChangeRequest(
    /** 所属会话 ID。 */
    val threadId: ObjectId,
    /** 待撤销的自动直写变更记录 ID。 */
    val changeId: String,
)

/** 承载停止当前在途内置 Agent 生成的请求。 */
@Serializable
internal data class DaemonStopAgentTurnRequest(
    /** 可选目标会话 ID。 */
    val threadId: ObjectId? = null,
)

/** 承载核验来源引用状态的请求与响应。 */
@Serializable
internal data class DaemonEvaluateCitationsRequest(
    /** 待核验来源条目列表。 */
    val entries: List<AgentSourceEntry>,
)

/** 承载来源引用核验结果映射。 */
@Serializable
internal data class DaemonEvaluateCitationsResponse(
    /** 以来源角标序号字符串为键的核验状态映射。 */
    val statuses: Map<String, AgentCitationStatus>,
)

/** 承载提案项勾选变更的请求。 */
@Serializable
internal data class DaemonProposalItemAcceptedRequest(
    /** 所属会话 ID。 */
    val threadId: ObjectId,
    /** 提案 ID。 */
    val proposalId: String,
    /** 细粒度变更项 ID。 */
    val itemId: String,
    /** 是否采纳。 */
    val accepted: Boolean,
)

/** 承载提案丢弃/重算/采纳操作的请求。 */
@Serializable
internal data class DaemonProposalActionRequest(
    /** 所属会话 ID。 */
    val threadId: ObjectId,
    /** 提案 ID。 */
    val proposalId: String,
    /** 采纳时是否忽略单项跳过状态应用全部变更项。 */
    val applyAll: Boolean = false,
)

/** 承载提案单项立即应用的请求。 */
@Serializable
internal data class DaemonProposalApplyItemRequest(
    /** 所属会话 ID。 */
    val threadId: ObjectId,
    /** 提案 ID。 */
    val proposalId: String,
    /** 待立即提交的细粒度变更项 ID。 */
    val itemId: String,
)

/** 承载将助手回复存为新笔记（带 AI 自动整理）的请求。 */
@Serializable
internal data class DaemonSaveAssistantNoteRequest(
    /** 助手回复 Markdown 原文。 */
    val markdown: String,
    /** AI 不可用时的本地兜底标题。 */
    val fallbackTitle: String,
)

/** 承载对目标笔记发起 AI 整理分析的请求。 */
@Serializable
internal data class DaemonOrganizeNoteRequest(
    /** 目标笔记稳定 ID。 */
    val noteId: ObjectId,
    /** 是否一并输出正文排版优化项。 */
    val allowStyleOptimization: Boolean = true,
    /** 是否为保存后后台静默建议。 */
    val backgroundSilent: Boolean = false,
)

/** 承载提交编辑页独立整理提案的请求。 */
@Serializable
internal data class DaemonApplyStandaloneProposalRequest(
    /** 独立待审阅提案对象。 */
    val proposal: AgentMutationProposal,
    /** 非空时仅立即提交单个变更项。 */
    val onlyItemId: String? = null,
    /** 是否一键应用全部变更项。 */
    val applyAll: Boolean = false,
)

/** 承载手动上下文压缩的请求。 */
@Serializable
internal data class DaemonCompactThreadRequest(
    /** 目标会话 ID。 */
    val threadId: ObjectId,
    /** 可选当前活跃 `@` 引用列表。 */
    val activeContextRefs: List<AgentContextRef>? = null,
)

/** 承载服务器恢复准备创建工作区的请求。 */
@Serializable
internal data class DaemonServerPrepareCreationRequest(
    /** 服务器 HTTPS 地址。 */
    val serverUrl: String,
    /** 可选本机 PIN。 */
    val pin: String? = null,
)

/** 承载服务器恢复发布请求的载荷。 */
@Serializable
internal data class DaemonServerPublishRequest(
    /** 服务器 HTTPS 地址。 */
    val serverUrl: String,
    /** 首次登记访问码。 */
    val bootstrapToken: String,
    /** Recovery Key 文本。 */
    val recoveryKeyText: String,
)

/** 承载服务器恢复下载还原的请求。 */
@Serializable
internal data class DaemonServerRestoreRequest(
    /** 服务器 HTTPS 地址。 */
    val serverUrl: String,
    /** Recovery Key 文本。 */
    val recoveryKeyText: String,
    /** 可选本机 PIN。 */
    val pin: String? = null,
)

/** 承载同步冲突解决请求。 */
@Serializable
internal data class DaemonResolveConflictRequest(
    /** 冲突稳定 ID。 */
    val conflictId: String,
    /** 是否采纳远端版本。 */
    val useRemote: Boolean,
    /** 审阅时的当前对象 revision。 */
    val expectedRevision: ObjectRevision,
    /** 可选单字段标识。 */
    val fieldId: String? = null,
)

/** 承载流式 Agent 回合 SSE 推送的多态事件载荷。 */
@Serializable
internal data class DaemonAgentTurnStreamFrame(
    /** 帧类型：`progress` / `result` / `error`。 */
    val kind: String,
    /** 流式进度增量（`kind == "progress"` 时非空）。 */
    val progress: AgentHarnessProgress? = null,
    /** 回合完成结果（`kind == "result"` 时非空）。 */
    val result: WorkspaceAgentTurnResult? = null,
    /** 错误详情（`kind == "error"` 时非空）。 */
    val error: DaemonRpcError? = null,
)

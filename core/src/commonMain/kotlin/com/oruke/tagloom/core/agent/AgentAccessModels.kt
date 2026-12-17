package com.oruke.tagloom.core.agent

import com.oruke.tagloom.core.model.ObjectId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** 定义外部 Agent 可以被单独授予的最小权限 scope。 */
@Serializable
enum class AgentPermissionScope {
    /** 读取授权 Note。 */
    READ_NOTES,

    /** 使用全文与结构化索引。 */
    SEARCH_NOTES,

    /** 生成但不直接应用修改建议。 */
    SUGGEST_CHANGES,

    /** 创建或更新 Note。 */
    WRITE_NOTES,

    /** 创建 tombstone 或删除 Note。 */
    DELETE_NOTES,

    /** 导出授权内容。 */
    EXPORT_NOTES,
}

/** 定义 CLI、MCP 与内置 Agent 共享的稳定知识工具名称。 */
@Serializable
enum class AgentToolName {
    /** 全文搜索 Note。 */
    SEARCH_NOTES,

    /** 按标签和属性查询 Note。 */
    QUERY_NOTES,

    /** 获取一篇 Note。 */
    GET_NOTE,

    /** 获取一个 Block。 */
    GET_BLOCK,

    /** 获取反向链接。 */
    GET_BACKLINKS,

    /** 获取 Tag 列表。 */
    GET_TAGS,

    /** 获取 Tag 属性 schema。 */
    GET_TAG_SCHEMA,

    /** 读取当前授权可见的类型与属性 schema。 */
    GET_WORKSPACE_SCHEMA,

    /** 分页列出授权笔记摘要。 */
    LIST_NOTES,

    /** 分页列出保存查询。 */
    GET_SAVED_QUERIES,

    /** 读取一个保存查询定义。 */
    GET_SAVED_QUERY,

    /** 执行一个已确认保存查询。 */
    RUN_SAVED_QUERY,

    /** 建议 Tag，不直接写入。 */
    SUGGEST_TAGS,

    /** 建议属性，不直接写入。 */
    SUGGEST_PROPERTIES,

    /** 创建 Note。 */
    CREATE_NOTE,

    /** 更新 Note。 */
    UPDATE_NOTE,

    /** 给 Note 添加 Tag。 */
    ADD_TAG_TO_NOTE,

    /** 按稳定 BlockId 局部增删改 Note 段落，保留其余未改动 Block 稳定 ID。 */
    PATCH_NOTE_BLOCKS,

    /** 更新 Note 标题、单自定义笔记类型与结构化属性值。 */
    UPDATE_NOTE_METADATA,

    /** 删除 Note 或 Block。 */
    DELETE_NOTE,

    /** 导出 Note。 */
    EXPORT_NOTE,

    /** 开场加载核心常驻记忆、指定作用域摘要与紧凑记忆目录。 */
    MEMORY_BOOTSTRAP,

    /** 按语义/关键词与结构化属性召回相关记忆，可选联查普通 ALLOW 笔记。 */
    MEMORY_RECALL,

    /** 写入或按 memoryKey 原位更新一条记忆，支持取代旧记忆与重复提示。 */
    MEMORY_REMEMBER,

    /** 软标记一条记忆为已过时或已取代，绝不物理删除。 */
    MEMORY_FORGET,

    /** 列出 Tagloom 内置与扩展 Agent Skill 目录摘要。 */
    LIST_SKILLS,

    /** 按名称与可选小节读取指定 Agent Skill 的权威规范正文。 */
    READ_SKILL,
}

/** 定义工具执行前需要的用户确认强度。 */
@Serializable
enum class AgentConfirmationLevel {
    /** 权限校验通过后可直接执行。 */
    NONE,

    /** 展示预览后需要一次明确确认。 */
    SINGLE,

    /** 批量、删除或导出需要二次确认。 */
    SECOND,
}

/** 定义稳定且不泄露内容的授权拒绝原因。 */
@Serializable
enum class AgentDenialCode {
    /** 缺少工具基础 scope。 */
    MISSING_SCOPE,

    /** 目标 Note 超出 principal allow-list。 */
    TARGET_OUT_OF_SCOPE,

    /** 请求条目数超过 principal 单次上限。 */
    ITEM_LIMIT_EXCEEDED,

    /** 目标笔记或其继承笔记类型处于 `LOCKED` 禁读保护态。 */
    AI_ACCESS_POLICY_LOCKED,

    /** 目标笔记处于 `REFERENCE_ONLY` 保护态，未获显式单篇挂载或白名单授权。 */
    AI_ACCESS_POLICY_REFERENCE_ONLY,
}

/** 描述一个外部 Agent 的稳定身份与最小授权范围。 */
@Serializable
data class AgentPrincipal(
    /** 随机且不含应用名、账号或邮箱的 principal ID。 */
    val principalId: String,
    /** 明确授予的最小权限集合。 */
    val scopes: Set<AgentPermissionScope>,
    /** 可访问 Note allow-list；为空表示 scope 覆盖整个当前工作区。 */
    val allowedNoteIds: Set<ObjectId>? = null,
    /** 单次工具调用最大返回或修改条目数。 */
    val maxItemsPerCall: Int = 100,
    /** 是否允许对非删除/导出类写入工具免审批直接落盘（仍遵守 AiAccessPolicy 与加密审计）。 */
    val trustedDirectWrite: Boolean = false,
    /** 可选记忆作用域白名单（例如仅限 `global` 与指定项目）；为空表示全域记忆互通。 */
    val allowedScopes: Set<String>? = null,
) {
    init {
        require(principalId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "Agent principal ID 格式无效" }
        require(maxItemsPerCall in 1..500) { "Agent 单次条目上限必须在 1 到 500 之间" }
    }
}

/** 描述一次待授权的 Agent 工具调用。 */
@Serializable
data class AgentToolRequest(
    /** 调用方生成的随机请求 ID，用于审计幂等关联。 */
    val requestId: String,
    /** 待调用工具。 */
    val tool: AgentToolName,
    /** 请求直接访问或修改的随机 Note IDs。 */
    val targetNoteIds: Set<ObjectId> = emptySet(),
    /** 预计读取、返回或修改的条目数。 */
    val itemCount: Int = 1,
    /** 工具协议参数；只在解锁客户端内存和加密审计中存在。 */
    val arguments: JsonElement? = null,
) {
    init {
        require(requestId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) { "Agent 请求 ID 格式无效" }
        require(itemCount in 1..500) { "Agent 请求条目数必须在 1 到 500 之间" }
    }
}

/** 描述授权判定及执行前确认要求。 */
@Serializable
data class AgentAuthorizationDecision(
    /** 当前请求是否在 principal 权限范围内。 */
    val allowed: Boolean,
    /** 允许时执行前所需确认强度。 */
    val confirmationLevel: AgentConfirmationLevel,
    /** 工具要求的基础 scope。 */
    val requiredScope: AgentPermissionScope,
    /** 拒绝时的稳定原因；允许时为空。 */
    val denialCode: AgentDenialCode? = null,
)

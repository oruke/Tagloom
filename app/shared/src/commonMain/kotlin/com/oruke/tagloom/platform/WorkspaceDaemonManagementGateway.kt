package com.oruke.tagloom.platform

import com.oruke.tagloom.core.agent.AgentPermissionScope
import kotlinx.serialization.Serializable

/**
 * 描述常驻 `tagloom-daemon` 的当前运行态、监听地址、远程反代白名单与后台同步状态。
 */
@Serializable
data class WorkspaceDaemonStatus(
    /** Daemon 是否正在运行。 */
    val running: Boolean,
    /** Daemon 当前操作系统进程 ID。 */
    val pid: Long,
    /** 本机回环 API 根地址（如 `http://127.0.0.1:18742`）。 */
    val baseUrl: String,
    /** Streamable HTTP MCP 完整地址（如 `http://127.0.0.1:18742/mcp`）。 */
    val streamableMcpUrl: String,
    /** 当前绑定监听主机（默认 `127.0.0.1`）。 */
    val bindHost: String,
    /** 当前监听端口。 */
    val port: Int,
    /** 除本机回环外显式信任的反向代理、Tailscale 或局域网主机列表。 */
    val allowedHosts: List<String> = emptyList(),
    /** 是否允许来自受信任主机的 HTTPS Origin 请求。 */
    val allowHttpsOrigins: Boolean = true,
    /** 后台自动双向密文同步间隔（秒；0 表示暂停自动轮询）。 */
    val autoSyncIntervalSeconds: Int = 60,
    /** 当前 Daemon 内的工作区是否处于已解锁状态。 */
    val workspaceUnlocked: Boolean = false,
    /** 后台双向同步调度器是否已激活。 */
    val backgroundSyncActive: Boolean = false,
)

/**
 * 描述设置页展示的单个外部 Agent 长期或临时授权摘要（绝不包含 Token 明文或哈希）。
 */
@Serializable
data class WorkspaceExternalAgentGrant(
    /** 随机 principal ID，用于吊销。 */
    val principalId: String,
    /** 人类可读 Agent 名称（如 `claude-code-win`、`codex-ssh`）。 */
    val label: String,
    /** 是否为可跨重启和重新解锁恢复的持久化 Token。 */
    val persistent: Boolean,
    /** 已授予的权限集合。 */
    val scopes: Set<AgentPermissionScope>,
    /** 是否开启全库受信任直写（记忆与 ALLOW 笔记免审批落盘，仍遵守 AiAccessPolicy 与删除二次确认）。 */
    val trustedDirectWrite: Boolean,
    /** 可选记忆作用域白名单；为空表示全域记忆互通。 */
    val allowedScopes: Set<String>? = null,
    /** 签发 UTC 时间戳。 */
    val createdAt: String = "",
)

/**
 * 描述在设置页签发新外部 Agent 凭据的输入草稿。
 */
@Serializable
data class WorkspaceExternalAgentGrantCreateRequest(
    /** 人类可读 Agent 名称。 */
    val label: String,
    /** 待授予的权限 scope 集合。 */
    val scopes: Set<AgentPermissionScope> = setOf(
        AgentPermissionScope.READ_NOTES,
        AgentPermissionScope.SEARCH_NOTES,
        AgentPermissionScope.WRITE_NOTES,
    ),
    /** 是否开启全库受信任直写。 */
    val trustedDirectWrite: Boolean = true,
    /** 可选记忆作用域白名单；为空表示全域互通。 */
    val allowedScopes: Set<String>? = null,
    /** 是否持久化保存（默认开启）。 */
    val persistent: Boolean = true,
)

/**
 * 描述签发成功后仅展示一次的外部 Agent 凭据及推荐接入地址。
 */
@Serializable
data class WorkspaceExternalAgentGrantCreated(
    /** 随机 principal ID。 */
    val principalId: String,
    /** Agent 名称。 */
    val label: String,
    /** 仅展示一次的高熵 Bearer Token，关闭提示后不再回显。 */
    val token: String,
    /** 是否持久化。 */
    val persistent: Boolean,
    /** 是否开启受信任直写。 */
    val trustedDirectWrite: Boolean,
    /** Streamable HTTP MCP 地址。 */
    val streamableMcpUrl: String,
)

/**
 * 描述更新 `tagloom-daemon` 网络与后台同步偏好的请求。
 */
@Serializable
data class WorkspaceDaemonConfigUpdate(
    /** 监听端口（1024..65535）。 */
    val port: Int,
    /** 绑定主机（默认 `127.0.0.1`）。 */
    val bindHost: String = "127.0.0.1",
    /** 信任的反代 / Tailscale / 局域网主机列表。 */
    val allowedHosts: List<String> = emptyList(),
    /** 是否允许来自受信任主机的 HTTPS Origin。 */
    val allowHttpsOrigins: Boolean = true,
    /** 后台自动双向密文同步间隔（秒；0 表示暂停）。 */
    val autoSyncIntervalSeconds: Int = 60,
)

/**
 * 面向桌面共享 UI 暴露常驻 `tagloom-daemon` 状态查询、持久化 Agent 凭据管理与远程安全接入配置。
 */
interface WorkspaceDaemonManagementGateway {
    /** 读取当前 Daemon 运行状态与配置。 */
    suspend fun status(): WorkspaceDaemonStatus

    /** 列出全部有效外部 Agent 授权摘要。 */
    suspend fun listGrants(): List<WorkspaceExternalAgentGrant>

    /** 签发一个新的持久化或临时外部 Agent Token（明文 Token 仅返回一次）。 */
    suspend fun createGrant(request: WorkspaceExternalAgentGrantCreateRequest): WorkspaceExternalAgentGrantCreated

    /** 立即吊销指定外部 Agent 凭据并清理其在途缓存。 */
    suspend fun revokeGrant(principalId: String)

    /** 更新 Daemon 监听与可信反代 Host 配置（端口/主机变更将在下次重启 Daemon 生效，Host 白名单即时生效）。 */
    suspend fun updateConfig(config: WorkspaceDaemonConfigUpdate): WorkspaceDaemonStatus

    /** 显式停止常驻 Daemon 并锁定工作区。 */
    suspend fun shutdownDaemon()
}

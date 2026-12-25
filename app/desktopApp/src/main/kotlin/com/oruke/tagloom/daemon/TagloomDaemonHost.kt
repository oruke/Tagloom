package com.oruke.tagloom.daemon

import com.oruke.tagloom.automation.LocalApiException
import com.oruke.tagloom.automation.LocalApiHostPolicy
import com.oruke.tagloom.automation.LocalApiServer
import com.oruke.tagloom.automation.LocalGrantInput
import com.oruke.tagloom.platform.WorkspaceDaemonConfigUpdate
import com.oruke.tagloom.platform.WorkspaceDaemonStatus
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrant
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreateRequest
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreated
import com.oruke.tagloom.platform.WorkspaceStorageMode
import com.oruke.tagloom.workspace.DesktopWorkspaceGateway
import com.oruke.tagloom.workspace.JvmWorkspaceIndexEngine
import com.oruke.tagloom.workspace.createDesktopWorkspaceGateway
import com.oruke.tagloom.workspace.isWorkspaceUnlocked
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 常驻无头 `tagloom-daemon` 的核心宿主，作为本机唯一的工作区单写入者、加密会话持有者与对外协议入口。
 *
 * 职责边界：
 * 1. 唯一持有 [DesktopWorkspaceGateway] 与 [JvmWorkspaceIndexEngine]（含加密快照事务锁与 SQLCipher 索引）；
 * 2. 在无 PIN 本机登记模式下启动即通过系统凭据保护器（Windows DPAPI）自动解锁工作区；
 * 3. 在同一监听端口提供标准 Streamable HTTP MCP（`/mcp`）、REST API（`/v1/`）与仅限本机回环 owner 通道（`/v1/daemon/`）；
 * 4. 在工作区处于服务器同步模式时，定期后台执行双向密文同步并将变更通过 SSE 广播至已连接桌面 GUI。
 */
class TagloomDaemonHost(
    /** Daemon 状态与凭据配置存储。 */
    val configStore: TagloomDaemonConfigStore = TagloomDaemonConfigStore(),
    /** 本机唯一工作区网关实现。 */
    val gateway: DesktopWorkspaceGateway = createDefaultDesktopWorkspaceGateway(),
    /** 本机唯一派生索引与搜索引擎。 */
    val indexAndSearch: JvmWorkspaceIndexEngine = JvmWorkspaceIndexEngine(gateway),
    /** 可选覆盖监听端口（供测试使用 `0` 分配随机端口或命令行 `--port` 覆盖）。 */
    private val portOverride: Int? = null,
    /** 是否在启动时尝试无 PIN 自动解锁最近登记的工作区。 */
    private val autoUnlockOnStart: Boolean = true,
    /** 收到显式关机指令后的额外进程退出回调。 */
    private val onShutdownRequested: () -> Unit = {},
) {
    /** 当前持久化网络与同步配置快照（允许运行期更新）。 */
    private val configRef = AtomicReference(configStore.loadConfig())

    /** 当前实时生效的外部 Host/Origin 白名单策略（修改后立刻生效）。 */
    private val hostPolicyRef = AtomicReference(configRef.get().toHostPolicy())

    /** 当前用户私有的高熵 owner Token。 */
    val ownerToken: String = configStore.loadOrCreateOwnerToken()

    /** 受 DPAPI 保护的持久化外部 Agent 授权存储。 */
    private val persistentGrantStore = configStore.createPersistentGrantStore()

    /** Daemon 生命周期后台协程作用域。 */
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 面向已连接桌面 GUI 客户端的轻量 SSE 变更事件流。 */
    private val _events = MutableSharedFlow<DaemonWorkspaceEvent>(extraBufferCapacity = 32)

    /** 只读 SSE 变更事件流。 */
    internal val events: SharedFlow<DaemonWorkspaceEvent> = _events.asSharedFlow()

    /** 防止重复关闭或并发关机的原子标记。 */
    private val closed = AtomicBoolean(false)

    /** 标记后台双向同步循环当前是否激活。 */
    private val backgroundSyncActive = AtomicBoolean(false)

    /** 已启动的底层 HTTP / Streamable HTTP MCP 监听器。 */
    private var apiServer: LocalApiServer? = null

    /** 启动后真实绑定的监听端口。 */
    @Volatile
    var actualPort: Int = portOverride ?: configRef.get().port
        private set

    /** 启动后对外用于本机回环连接的根地址。 */
    val loopbackBaseUrl: String
        get() = "http://127.0.0.1:$actualPort"

    /** 启动时间 UTC 时间戳。 */
    private val startedAt: String = Instant.now().toString()

    /** 当前进程 PID。 */
    val pid: Long = ProcessHandle.current().pid()

    /**
     * 启动常驻守护进程：自动解锁无 PIN 工作区、启动 HTTP/MCP 服务、写出发现文件并开启后台监听循环。
     */
    suspend fun start() {
        check(apiServer == null) { "tagloom-daemon 已处于运行状态" }
        // 步骤 1：若本机登记为无 PIN 模式，先通过系统凭据保护器静默自动解锁工作区。
        if (autoUnlockOnStart) {
            runCatching {
                val recent = gateway.recentWorkspaceOrNull()
                if (recent != null && !recent.requiresPin && !gateway.isWorkspaceUnlocked()) {
                    gateway.openRecentWorkspace()
                }
            }.onFailure { error ->
                // 仅输出脱敏异常类型，严禁打印路径、口令、密钥或任何笔记内容。
                System.err.println(
                    "tagloom-daemon auto-unlock skipped: ${error::class.simpleName}: ${error.message?.take(120)}",
                )
            }
        }
        // 步骤 2：启动同一端口上的自动化 API、Streamable HTTP MCP 与本机回环 GUI RPC 通道。
        val config = configRef.get()
        val bindPort = portOverride ?: config.port
        val server = LocalApiServer(
            sessionProvider = gateway::externalSessionOrNull,
            ownerToken = ownerToken,
            port = bindPort,
            persistentGrantStore = persistentGrantStore,
            bindHost = config.bindHost,
            hostPolicy = hostPolicyRef.get(),
            hostPolicyProvider = { hostPolicyRef.get() },
            extraRoutes = { installDaemonRpcRoutes(this@TagloomDaemonHost) },
        )
        server.start()
        apiServer = server
        actualPort = server.port()
        // 步骤 3：原子写出不含任何密钥的运行态发现文件供桌面 GUI 与 CLI 连接。
        configStore.writeRuntimeInfo(
            TagloomDaemonRuntimeInfo(
                pid = pid,
                baseUrl = loopbackBaseUrl,
                port = actualPort,
                bindHost = config.bindHost,
                startedAt = startedAt,
            ),
        )
        // 步骤 4：桥接外部 MCP/REST 变更事件并开启后台周期双向密文同步循环。
        startExternalChangeBridge()
        startBackgroundSyncLoop()
    }

    /**
     * 严格校验当前请求来自本机回环 Host 且携带有效的本机 owner Bearer Token。
     *
     * `/v1/daemon/` 属于本机桌面 GUI 专用管理与工作区全权 RPC 通道，
     * 严禁通过反向代理、Tailscale 或局域网 `allowedHosts` 访问，也严禁外部 Agent Token 调用。
     *
     * @param call 当前 Ktor HTTP 请求上下文。
     */
    fun requireOwnerLoopback(call: ApplicationCall) {
        val port = call.request.local.serverPort
        val hostHeader = call.request.headers[HttpHeaders.Host]?.trim().orEmpty().lowercase()
        val allowedLoopback = setOf("127.0.0.1:$port", "localhost:$port", "[::1]:$port")
        if (hostHeader !in allowedLoopback) {
            throw LocalApiException(403, "daemon_loopback_only")
        }
        val authHeader = call.request.headers[HttpHeaders.Authorization].orEmpty()
        if (!authHeader.startsWith("Bearer ")) {
            throw LocalApiException(401, "daemon_owner_required")
        }
        val provided = authHeader.removePrefix("Bearer ").toByteArray(Charsets.UTF_8)
        val expected = ownerToken.toByteArray(Charsets.UTF_8)
        if (!MessageDigest.isEqual(provided, expected)) {
            throw LocalApiException(401, "daemon_owner_required")
        }
    }

    /**
     * 广播一条轻量工作区变更通知给全部已连接桌面窗口（不携带任何笔记明文）。
     *
     * @param kind 事件分类标识。
     */
    fun notifyWorkspaceChanged(kind: String) {
        _events.tryEmit(DaemonWorkspaceEvent(kind = kind, timestamp = Instant.now().toString()))
    }

    /**
     * 返回当前 Daemon 运行态、网络配置、可信反代白名单与后台同步状态摘要。
     *
     * @return 面向设置页和 CLI 的状态快照。
     */
    fun daemonStatus(): WorkspaceDaemonStatus {
        val config = configRef.get()
        return WorkspaceDaemonStatus(
            running = !closed.get() && apiServer != null,
            pid = pid,
            baseUrl = loopbackBaseUrl,
            streamableMcpUrl = "$loopbackBaseUrl/mcp",
            bindHost = config.bindHost,
            port = actualPort,
            allowedHosts = config.allowedHosts,
            allowHttpsOrigins = config.allowHttpsOrigins,
            autoSyncIntervalSeconds = config.autoSyncIntervalSeconds,
            workspaceUnlocked = gateway.isWorkspaceUnlocked(),
            backgroundSyncActive = backgroundSyncActive.get(),
        )
    }

    /**
     * 列出当前所有有效持久化与临时外部 Agent 授权摘要（不含 Token 明文或哈希）。
     *
     * @return 授权摘要列表。
     */
    suspend fun listGrants(): List<WorkspaceExternalAgentGrant> {
        val controller = requireNotNull(apiServer) { "daemon_not_started" }.controller
        return controller.grants(ownerToken).map { summary ->
            WorkspaceExternalAgentGrant(
                principalId = summary.principalId,
                label = summary.label,
                persistent = summary.persistent,
                scopes = summary.scopes,
                trustedDirectWrite = summary.trustedDirectWrite,
                allowedScopes = summary.allowedScopes,
                createdAt = summary.createdAt,
            )
        }
    }

    /**
     * 签发一条新的外部 Agent 授权并仅本次返回明文 Token。
     *
     * @param request 签发参数。
     * @return 仅展示一次的明文 Token 与 MCP 接入地址。
     */
    suspend fun createGrant(
        request: WorkspaceExternalAgentGrantCreateRequest,
    ): WorkspaceExternalAgentGrantCreated {
        val controller = requireNotNull(apiServer) { "daemon_not_started" }.controller
        val created = controller.grant(
            token = ownerToken,
            input = LocalGrantInput(
                label = request.label.trim().ifEmpty { "external-agent" },
                scopes = request.scopes,
                trustedDirectWrite = request.trustedDirectWrite,
                allowedScopes = request.allowedScopes?.takeIf { it.isNotEmpty() },
                persistent = request.persistent,
            ),
        )
        return WorkspaceExternalAgentGrantCreated(
            principalId = created.principalId,
            label = request.label.trim().ifEmpty { "external-agent" },
            token = created.token,
            persistent = created.persistent,
            trustedDirectWrite = created.trustedDirectWrite,
            streamableMcpUrl = "$loopbackBaseUrl/mcp",
        )
    }

    /**
     * 立即吊销指定外部 Agent 凭据。
     *
     * @param principalId 待吊销的随机身份 ID。
     */
    suspend fun revokeGrant(principalId: String) {
        val controller = requireNotNull(apiServer) { "daemon_not_started" }.controller
        controller.revoke(ownerToken, principalId)
    }

    /**
     * 更新并持久化 Daemon 网络与后台同步配置；`allowedHosts` 与 `allowHttpsOrigins` 立即热生效。
     *
     * @param update 用户提交的新配置。
     * @return 更新后的运行态摘要。
     */
    fun updateConfig(update: WorkspaceDaemonConfigUpdate): WorkspaceDaemonStatus {
        val saved = configStore.saveConfig(
            TagloomDaemonConfig(
                port = update.port,
                bindHost = update.bindHost,
                allowedHosts = update.allowedHosts,
                allowHttpsOrigins = update.allowHttpsOrigins,
                autoSyncIntervalSeconds = update.autoSyncIntervalSeconds,
            ),
        )
        configRef.set(saved)
        hostPolicyRef.set(saved.toHostPolicy())
        return daemonStatus()
    }

    /**
     * 异步触发安全关机流程（用于 `/v1/daemon/shutdown` 响应发出后再释放监听器与工作区）。
     *
     * 必须在独立于 [hostScope] 的线程中执行关闭，避免 `close()` 取消 [hostScope] 时中断自身及 [onShutdownRequested]。
     */
    fun requestShutdownAsync() {
        Thread({
            runCatching { Thread.sleep(120) }
            try {
                closeBlocking()
            } finally {
                onShutdownRequested()
            }
        }, "tagloom-daemon-shutdown").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * 幂等停止 Daemon：终止后台任务、关闭 HTTP/MCP 监听、安全锁定工作区并清理发现文件。
     */
    suspend fun close() {
        if (!closed.compareAndSet(false, true)) return
        backgroundSyncActive.set(false)
        hostScope.cancel()
        runCatching { apiServer?.close() }
        apiServer = null
        runCatching { gateway.lock() }
        configStore.clearRuntimeInfoIfOwned(pid)
    }

    /** 供 JVM shutdown hook 使用的阻塞关闭辅助方法。 */
    fun closeBlocking() {
        runBlocking { close() }
    }

    /** 监听工作区外部确认写入通知并转发到 SSE 事件流。 */
    private fun startExternalChangeBridge() {
        hostScope.launch {
            try {
                gateway.externalChanges.collect {
                    notifyWorkspaceChanged("external_change")
                }
            } catch (_: CancellationException) {
                // 正常关闭取消。
            }
        }
    }

    /** 在服务器模式下周期执行后台双向密文同步，保持 Windows 守护进程与移动设备记忆一致。 */
    private fun startBackgroundSyncLoop() {
        hostScope.launch {
            var elapsedSeconds = 0
            while (isActive) {
                delay(SYNC_POLL_TICK_MILLIS)
                val interval = configRef.get().autoSyncIntervalSeconds
                if (interval <= 0 || !gateway.isWorkspaceUnlocked()) {
                    backgroundSyncActive.set(false)
                    elapsedSeconds = 0
                    continue
                }
                backgroundSyncActive.set(true)
                elapsedSeconds += (SYNC_POLL_TICK_MILLIS / 1_000L).toInt()
                if (elapsedSeconds < interval) continue
                elapsedSeconds = 0
                runCatching {
                    val status = gateway.serverRecovery.status()
                    if (status?.mode == WorkspaceStorageMode.SERVER) {
                        val updated = gateway.serverRecovery.updateIfChanged()
                        if (updated != null) {
                            notifyWorkspaceChanged("sync_updated")
                        }
                    }
                }
            }
        }
    }

    companion object {
        /** 后台同步循环检查配置变更的最小轮询步长（毫秒）。 */
        private const val SYNC_POLL_TICK_MILLIS: Long = 5_000L

        /**
         * 使用默认桌面加密存储实现构造独立工作区网关实例。
         *
         * @return 仅由 `tagloom-daemon` 独占的 [DesktopWorkspaceGateway]。
         */
        fun createDefaultDesktopWorkspaceGateway(): DesktopWorkspaceGateway = createDesktopWorkspaceGateway()
    }
}

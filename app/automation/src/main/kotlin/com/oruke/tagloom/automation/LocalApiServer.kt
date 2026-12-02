package com.oruke.tagloom.automation

import com.oruke.tagloom.core.external.AgentWorkspaceSession
import io.ktor.server.application.Application
import io.ktor.server.engine.*
import io.ktor.server.netty.Netty

/** 管理本机（及可选受控反代/TLS）自动化 API 与 Streamable HTTP MCP 生命周期，不自行解锁工作区。 */
class LocalApiServer(
    /** 当前进程唯一工作区会话提供者，锁定时为空。 */
    sessionProvider: () -> AgentWorkspaceSession?,
    /** 显式配置的 owner Token，不能由 Agent 自行获取。 */
    ownerToken: String,
    /** 显式监听端口；测试可使用 0 请求系统随机端口。 */
    port: Int,
    /** 单调毫秒源；验收可推进时钟验证有效期，而不等待真实十分钟。 */
    now: () -> Long = { System.nanoTime() / 1_000_000 },
    /** 可选持久化可撤销 Agent Token 存储。 */
    persistentGrantStore: PersistentAgentGrantStore? = null,
    /** 监听主机地址；默认仅绑定回环 `127.0.0.1`。 */
    bindHost: String = "127.0.0.1",
    /** 扩展可信 Host/Origin 策略（用于 SSH 隧道、Tailscale 或 HTTPS 反向代理）。 */
    hostPolicy: LocalApiHostPolicy = LocalApiHostPolicy(),
    /** 可选动态 Host/Origin 策略提供器；默认返回静态 [hostPolicy]，供 Daemon 热更新可信反代白名单。 */
    hostPolicyProvider: () -> LocalApiHostPolicy = { hostPolicy },
    /** 可选附加 Ktor 路由安装器（供 `tagloom-daemon` 在同一端口挂载桌面客户端通道）。 */
    extraRoutes: Application.() -> Unit = {},
) {
    /** 统一权限、审批和请求去重控制器。 */
    val controller = LocalAutomationController(ownerToken, sessionProvider, now, persistentGrantStore)

    /** 唯一 HTTP 监听器。 */
    private val engine = embeddedServer(Netty, host = bindHost, port = port) {
        localAutomationApi(controller, hostPolicyProvider)
        extraRoutes()
    }

    init { require(port in 0..65535) { "api_port_invalid" } }

    /** 启动监听，不等待用户打开或解锁工作区。 */
    fun start() { engine.start(wait = false) }

    /** @return 已绑定的实际端口，供随机端口集成测试使用。 */
    suspend fun port(): Int = engine.engine.resolvedConnectors().single().port

    /** 停止接收调用并清除所有内存态 Token 摘要、审批和明文结果缓存。 */
    suspend fun close() { engine.stop(500, 2_000); controller.close() }
}

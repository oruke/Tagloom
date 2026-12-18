package com.oruke.tagloom.daemon

import com.oruke.tagloom.enableDesktopSystemProxy
import com.oruke.tagloom.workspace.DesktopRuntimeEnvironment
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/**
 * 独立无头常驻 `tagloom-daemon` 的命令行入口。
 *
 * 启动后不初始化任何 Compose 或 AWT 窗口，只持有本机唯一工作区单写入者与加密会话、
 * 暴露 Streamable HTTP MCP（`/mcp`）、REST API（`/v1/`）与仅限本机回环的 GUI RPC 通道（`/v1/daemon/`）。
 *
 * 支持参数：
 * - `--port <端口>`：临时覆盖监听端口（`0` 表示系统随机端口）。
 * - `--no-auto-unlock`：禁止启动时自动通过 DPAPI 解锁无 PIN 工作区。
 *
 * @param args 命令行参数。
 */
fun main(args: Array<String>) {
    runTagloomDaemon(args)
    exitProcess(0)
}

/**
 * 以阻塞方式运行常驻无头 `tagloom-daemon`，直至收到 `/v1/daemon/shutdown` 或系统终止信号。
 *
 * @param args 命令行参数（支持 `--port <N>` 与 `--no-auto-unlock`）。
 */
fun runTagloomDaemon(args: Array<String>) {
    // 步骤 1：在初始化网络客户端之前启用系统代理，并设置 headless 模式避免触发桌面图形初始化。
    System.setProperty("java.awt.headless", "true")
    enableDesktopSystemProxy()
    val parsed = parseDaemonCliArgs(args)

    // 步骤 2：启动本机唯一工作区宿主并注册退出钩子，确保进程终止前释放锁与会话密钥。
    val shutdownLatch = CountDownLatch(1)
    val host = TagloomDaemonHost(
        portOverride = parsed.portOverride,
        autoUnlockOnStart = parsed.autoUnlockOnStart,
        onShutdownRequested = { shutdownLatch.countDown() },
    )
    val hook = Thread {
        host.closeBlocking()
        shutdownLatch.countDown()
    }
    Runtime.getRuntime().addShutdownHook(hook)

    runBlocking { host.start() }
    val status = host.daemonStatus()
    val profile = DesktopRuntimeEnvironment.activeProfile() ?: "prod"
    println(
        "tagloom-daemon started profile=$profile pid=${status.pid} url=${status.baseUrl} " +
            "mcp=${status.streamableMcpUrl} unlocked=${status.workspaceUnlocked}",
    )

    // 步骤 3：阻塞等待显式关机指令或进程信号，退出前执行确定性清理。
    try {
        shutdownLatch.await()
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } finally {
        runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
        host.closeBlocking()
    }
}

/** 描述从命令行解析的 Daemon 启动覆盖选项。 */
private data class DaemonCliOptions(
    /** 可选覆盖监听端口。 */
    val portOverride: Int?,
    /** 是否在启动时尝试自动解锁无 PIN 工作区。 */
    val autoUnlockOnStart: Boolean,
)

/**
 * 解析无头守护进程命令行参数。
 *
 * @param args 原始命令行参数数组。
 * @return 解析后的选项结构。
 */
private fun parseDaemonCliArgs(args: Array<String>): DaemonCliOptions {
    var portOverride: Int? = DesktopRuntimeEnvironment.explicitDaemonPortOverride()
    var autoUnlock = true
    var index = 0
    while (index < args.size) {
        when (args[index]) {
            "--port" -> {
                val raw = args.getOrNull(index + 1)?.toIntOrNull()
                    ?: throw IllegalArgumentException("--port 参数需要有效端口号")
                require(raw in 0..65535) { "端口号超出有效范围：$raw" }
                portOverride = raw
                index += 2
            }
            "--no-auto-unlock" -> {
                autoUnlock = false
                index += 1
            }
            "--daemon" -> index += 1
            else -> index += 1
        }
    }
    return DaemonCliOptions(portOverride = portOverride, autoUnlockOnStart = autoUnlock)
}

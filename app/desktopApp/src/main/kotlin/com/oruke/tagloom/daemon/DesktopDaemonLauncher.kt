package com.oruke.tagloom.daemon

import com.oruke.tagloom.capability.TagloomCapabilities
import com.oruke.tagloom.filesystem.createWorkspaceFileSystem
import com.oruke.tagloom.sync.createSyncEngine
import com.oruke.tagloom.workspace.DesktopRuntimeEnvironment
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * 表示桌面 GUI 进程已成功连接到的本机 `tagloom-daemon` 瘦客户端会话句柄。
 */
data class DesktopDaemonConnection(
    /** 已切换为 Daemon RPC + SSE 代理的跨平台能力容器。 */
    val capabilities: TagloomCapabilities,
    /** 底层本机回环 owner HTTP/SSE 客户端。 */
    val client: DaemonRpcHttpClient,
    /** 连接到的 Daemon 根地址。 */
    val baseUrl: String,
    /** 仅当子进程无法拉起而降级为进程内宿主时非空；正常独立 Daemon 模式下为空。 */
    val embeddedHost: TagloomDaemonHost? = null,
) {
    /** 关闭 GUI 瘦客户端的 HTTP 连接池（不停止独立运行的 Daemon）。 */
    fun closeClientOnly() {
        client.close()
    }

    /** 显式停止 Daemon（锁定工作区、终止常驻服务）并关闭客户端连接。 */
    fun shutdownDaemonAndClose() {
        runBlocking {
            runCatching { client.requestShutdown() }
            runCatching { embeddedHost?.close() }
        }
        client.close()
    }
}

/**
 * 负责在桌面 GUI 启动时发现本机已运行的 `tagloom-daemon`，若尚未运行则按需拉起独立无头守护进程并建立瘦客户端连接。
 */
object DesktopDaemonLauncher {
    /** 等待新拉起的独立 Daemon 监听就绪的最长耗时（毫秒）。 */
    private const val STARTUP_WAIT_TIMEOUT_MILLIS: Long = 15_000L

    /** 就绪探测轮询间隔（毫秒）。 */
    private const val STARTUP_POLL_INTERVAL_MILLIS: Long = 200L

    /**
     * 确保本机存在可用的 `tagloom-daemon` 并返回已连接的桌面瘦客户端能力容器。
     *
     * 执行顺序：
     * 1. 先检查 `daemon-runtime.json` 指向的既有 Daemon 与默认配置端口是否存活且通过 owner 认证；
     * 2. 若未运行，则拉起独立无头子进程 `tagloom-daemon` 并轮询等待 `/v1/daemon/status` 就绪；
     * 3. 若当前运行环境禁止拉起子进程，则安全回退至进程内 [TagloomDaemonHost] 保持同一协议栈可用。
     *
     * @param configStore Daemon 状态目录与凭据配置存储。
     * @return 已就绪的瘦客户端连接句柄。
     */
    fun ensureRunningAndConnect(
        configStore: TagloomDaemonConfigStore = TagloomDaemonConfigStore(),
    ): DesktopDaemonConnection = runBlocking {
        val ownerToken = configStore.loadOrCreateOwnerToken()
        val config = configStore.loadConfig()
        val explicitPortOverride = DesktopRuntimeEnvironment.explicitDaemonPortOverride()
        val targetPort = explicitPortOverride ?: config.port

        // 步骤 1：优先复用已运行的常驻 tagloom-daemon（包括由系统自启或上一次 GUI 留下的后台实例）。
        val existingUrl = probeExistingDaemonUrl(configStore, targetPort, ownerToken)
        if (existingUrl != null) {
            return@runBlocking createConnection(existingUrl, ownerToken, embeddedHost = null)
        }

        // 步骤 2：拉起独立无头 tagloom-daemon 子进程，并等待其完成端口绑定与运行态写出。
        val spawned = spawnDetachedDaemonProcess(configStore.daemonDir)
        if (spawned) {
            val deadline = System.currentTimeMillis() + STARTUP_WAIT_TIMEOUT_MILLIS
            while (System.currentTimeMillis() < deadline) {
                val readyUrl = probeExistingDaemonUrl(configStore, targetPort, ownerToken)
                if (readyUrl != null) {
                    return@runBlocking createConnection(readyUrl, ownerToken, embeddedHost = null)
                }
                delay(STARTUP_POLL_INTERVAL_MILLIS)
            }
        }

        // 步骤 3：仅在受限环境无法拉起独立子进程时回退到同进程宿主，依然统一走本机回环 RPC 与 Streamable HTTP MCP。
        val fallbackHost = TagloomDaemonHost(
            configStore = configStore,
            portOverride = explicitPortOverride,
        )
        fallbackHost.start()
        createConnection(fallbackHost.loopbackBaseUrl, fallbackHost.ownerToken, embeddedHost = fallbackHost)
    }

    /**
     * 探测运行态文件与默认端口上是否存在响应正常的本机 owner Daemon。
     *
     * @param configStore 状态存储。
     * @param targetPort 目标探测端口（已融合环境变量覆盖与配置端口）。
     * @param ownerToken 本机 owner Token。
     * @return 探测成功的本机回环根地址；未就绪时为空。
     */
    private suspend fun probeExistingDaemonUrl(
        configStore: TagloomDaemonConfigStore,
        targetPort: Int,
        ownerToken: String,
    ): String? {
        val candidates = buildList {
            configStore.readRuntimeInfo()?.baseUrl?.let(::add)
            if (targetPort > 0) {
                add("http://127.0.0.1:$targetPort")
            }
        }.distinct()
        for (url in candidates) {
            val probeClient = DaemonRpcHttpClient(url, ownerToken)
            val alive = runCatching { probeClient.fetchStatus().running }.getOrDefault(false)
            probeClient.close()
            if (alive) return url
        }
        return null
    }

    /**
     * 拉起脱离终端 I/O 的独立无头 `tagloom-daemon` 子进程（关闭 GUI 进程后继续存活）。
     *
     * 显式透传 `TAGLOOM_DAEMON_HOME`、`TAGLOOM_HOME`、`TAGLOOM_PROFILE` 与 `TAGLOOM_DAEMON_PORT`，
     * 确保以 Gradle `-Dtagloom.profile=dev` 启动的开发态 GUI 拉起的独立子进程严格隔离在同一开发环境中。
     *
     * @param daemonDir Daemon 状态目录，用于透传 `TAGLOOM_DAEMON_HOME` 与丢弃子进程阻塞输出。
     * @return 子进程是否成功启动。
     */
    private fun spawnDetachedDaemonProcess(daemonDir: Path): Boolean {
        val command = buildDaemonCommand() ?: return false
        return runCatching {
            Files.createDirectories(daemonDir)
            val logFile = daemonDir.resolve("daemon.log").toFile()
            ProcessBuilder(command)
                .apply {
                    environment()["TAGLOOM_DAEMON_HOME"] = daemonDir.toAbsolutePath().toString()
                    DesktopRuntimeEnvironment.explicitHomeOverride()?.let { home ->
                        environment()[DesktopRuntimeEnvironment.ENV_HOME] = home
                    }
                    DesktopRuntimeEnvironment.activeProfile()?.let { profile ->
                        environment()[DesktopRuntimeEnvironment.ENV_PROFILE] = profile
                    }
                    DesktopRuntimeEnvironment.explicitDaemonPortOverride()?.let { port ->
                        environment()[DesktopRuntimeEnvironment.ENV_DAEMON_PORT] = port.toString()
                    }
                    redirectInput(ProcessBuilder.Redirect.from(File(nullDevicePath())))
                    redirectErrorStream(true)
                    redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
                }
                .start()
            true
        }.getOrDefault(false)
    }

    /**
     * 构造当前运行形态（原生打包发行版或 JVM 开发态）对应的无头 Daemon 启动命令。
     *
     * @return 完整命令行参数列表；无法识别启动介质时为空。
     */
    private fun buildDaemonCommand(): List<String>? {
        val currentCommand = ProcessHandle.current().info().command().orElse(null)
        val isNativeLauncher = currentCommand != null &&
            !currentCommand.endsWith("java", ignoreCase = true) &&
            !currentCommand.endsWith("java.exe", ignoreCase = true) &&
            !currentCommand.endsWith("javaw.exe", ignoreCase = true)
        if (isNativeLauncher) {
            return listOf(currentCommand, "--daemon")
        }
        val javaHome = System.getProperty("java.home").orEmpty()
        val classpath = System.getProperty("java.class.path").orEmpty()
        if (javaHome.isBlank() || classpath.isBlank()) return null
        val isWindows = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)
        val javaBin = Path.of(javaHome, "bin", if (isWindows) "javaw.exe" else "java")
            .takeIf { Files.isRegularFile(it) }
            ?: Path.of(javaHome, "bin", if (isWindows) "java.exe" else "java")
        if (!Files.isRegularFile(javaBin)) return null
        return listOf(
            javaBin.toAbsolutePath().toString(),
            "-Djava.awt.headless=true",
            "-Djava.net.useSystemProxies=true",
            "-cp",
            classpath,
            "com.oruke.tagloom.daemon.TagloomDaemonMainKt",
        )
    }

    /**
     * 根据已验证的 Daemon 地址构造瘦客户端 [TagloomCapabilities] 连接句柄。
     *
     * @param baseUrl Daemon 回环地址。
     * @param ownerToken owner 凭据。
     * @param embeddedHost 可选回退嵌入式宿主。
     * @return 桌面瘦客户端连接对象。
     */
    private fun createConnection(
        baseUrl: String,
        ownerToken: String,
        embeddedHost: TagloomDaemonHost?,
    ): DesktopDaemonConnection {
        val client = DaemonRpcHttpClient(baseUrl, ownerToken)
        val workspaceGateway = DaemonWorkspaceGateway(client)
        val indexAndSearch = DaemonIndexAndSearchEngine(client)
        val capabilities = TagloomCapabilities(
            workspace = workspaceGateway,
            fileSystem = createWorkspaceFileSystem(),
            indexEngine = indexAndSearch,
            searchEngine = indexAndSearch,
            syncEngine = createSyncEngine(),
        )
        return DesktopDaemonConnection(
            capabilities = capabilities,
            client = client,
            baseUrl = baseUrl,
            embeddedHost = embeddedHost,
        )
    }

    /** 返回当前操作系统空设备路径，避免子进程因等待 stdin 阻塞。 */
    private fun nullDevicePath(): String =
        if (System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) "NUL" else "/dev/null"
}

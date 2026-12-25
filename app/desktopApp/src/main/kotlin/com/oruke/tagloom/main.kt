package com.oruke.tagloom

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.oruke.tagloom.daemon.DesktopDaemonConnection
import com.oruke.tagloom.daemon.DesktopDaemonLauncher
import com.oruke.tagloom.daemon.runTagloomDaemon
import com.oruke.tagloom.platform.JvmDocumentFileGateway
import com.oruke.tagloom.workspace.DesktopRuntimeEnvironment
import java.awt.Dimension
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.painterResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.app_logo

/** 桌面主窗口最小可用尺寸，避免窄窗口挤压基础编辑与导航区域。 */
private val DESKTOP_WINDOW_MIN_SIZE: Dimension = Dimension(900, 640)

/**
 * 启动桌面宿主或无头常驻守护进程。
 *
 * - 当传入 `--daemon` 参数时，直接以无头模式运行 [runTagloomDaemon]（不初始化 AWT/Compose）；
 * - 默认 GUI 模式先通过 [DesktopDaemonLauncher.ensureRunningAndConnect] 连接或按需拉起本机唯一
 *   `tagloom-daemon`，桌面窗口作为瘦客户端通过本机回环 owner 通道与 Daemon 通讯；
 * - 点击窗口关闭按钮默认隐藏至系统托盘，保持后台记忆中心 MCP 与自动同步持续运行。
 *
 * @param args 命令行参数。
 */
fun main(args: Array<String>) {
    if ("--daemon" in args) {
        runTagloomDaemon(args)
        kotlin.system.exitProcess(0)
    }

    // 步骤 1：在网络与能力初始化前启用系统代理，并连接（或拉起）本机对应环境的 tagloom-daemon。
    enableDesktopSystemProxy()
    val appDisplayName = DesktopRuntimeEnvironment.displayAppName()
    val connection = DesktopDaemonLauncher.ensureRunningAndConnect()
    val capabilities = connection.capabilities
    val exiting = AtomicBoolean(false)

    // 步骤 2：启动瘦客户端主窗口，挂载品牌图标与系统托盘；窗口关闭默认最小化至托盘而不锁库。
    application {
        var windowVisible by remember { mutableStateOf(true) }
        var trayInstalled by remember { mutableStateOf(false) }

        val closeWindowKeepDaemon = {
            closeDesktopGuiOnly(exiting, connection, ::exitApplication)
        }
        val shutdownAll = {
            shutdownDesktopAndDaemon(exiting, connection, ::exitApplication)
        }

        Window(
            visible = windowVisible,
            onCloseRequest = {
                if (trayInstalled) {
                    windowVisible = false
                } else {
                    closeWindowKeepDaemon()
                }
            },
            title = appDisplayName,
            icon = painterResource(Res.drawable.app_logo),
            state = rememberWindowState(width = 1_280.dp, height = 820.dp),
        ) {
            DisposableEffect(window) {
                window.minimumSize = DESKTOP_WINDOW_MIN_SIZE
                val trayIcon = DesktopSystemTray.install(
                    window = window,
                    appName = appDisplayName,
                    onOpenWindow = { windowVisible = true },
                    onLockWorkspace = {
                        runBlocking { runCatching { capabilities.workspace.lock() } }
                    },
                    onCloseWindowKeepDaemon = if (connection.embeddedHost == null) {
                        closeWindowKeepDaemon
                    } else {
                        null
                    },
                    onExit = shutdownAll,
                )
                trayInstalled = trayIcon != null
                onDispose {
                    DesktopSystemTray.remove(trayIcon)
                }
            }
            val documentFileGateway = remember { JvmDocumentFileGateway() }
            App(capabilities = capabilities, documentFileGateway = documentFileGateway)
        }
    }
}

/**
 * 仅关闭桌面 GUI 窗口进程并释放客户端 HTTP 连接池，保持独立 `tagloom-daemon` 在后台继续服务外部 Agent。
 *
 * @param exiting 防止并发重复退出的原子标记。
 * @param connection 当前 Daemon 客户端连接句柄。
 * @param exitApplication Compose 桌面宿主提供的退出回调。
 */
private fun closeDesktopGuiOnly(
    exiting: AtomicBoolean,
    connection: DesktopDaemonConnection,
    exitApplication: () -> Unit,
) {
    if (!exiting.compareAndSet(false, true)) return
    if (connection.embeddedHost != null) {
        connection.shutdownDaemonAndClose()
    } else {
        connection.closeClientOnly()
    }
    exitApplication()
}

/**
 * 显式彻底退出：向本机 `tagloom-daemon` 发送安全关机指令（锁库并停止服务）后结束桌面 GUI 进程。
 *
 * @param exiting 防止并发重复退出的原子标记。
 * @param connection 当前 Daemon 客户端连接句柄。
 * @param exitApplication Compose 桌面宿主提供的退出回调。
 */
private fun shutdownDesktopAndDaemon(
    exiting: AtomicBoolean,
    connection: DesktopDaemonConnection,
    exitApplication: () -> Unit,
) {
    if (!exiting.compareAndSet(false, true)) return
    connection.shutdownDaemonAndClose()
    exitApplication()
}

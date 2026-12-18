package com.oruke.tagloom

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Frame
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.imageio.ImageIO

/**
 * 管理桌面宿主的系统托盘图标与窗口恢复交互。
 *
 * 托盘属于纯桌面宿主装配，不承载任何工作区业务规则；在不支持系统托盘的桌面环境下静默跳过，
 * 且在应用退出时主动卸载托盘项，避免 Windows 通知区域残留无效图标。
 */
internal object DesktopSystemTray {
    /** 托盘图标在 classpath 中的固定资源路径。 */
    private const val TRAY_ICON_RESOURCE: String = "/tray-logo.png"

    /** 托盘悬浮提示与应用名称。 */
    private const val APP_NAME: String = "Tagloom"

    /**
     * 向操作系统托盘注册 Tagloom 图标，并提供打开主窗口、锁定工作区、仅关窗口保活守护进程与彻底退出菜单。
     *
     * @param window 宿主主窗口，用于菜单和双击动作恢复显示并置前。
     * @param appName 托盘菜单与悬浮提示中展示的应用名称（正式版为 `Tagloom`，开发态为 `Tagloom [DEV]`）。
     * @param onOpenWindow 恢复主窗口显示时的额外同步回调（例如同步 Compose `visible` 状态）。
     * @param onLockWorkspace 用户点击「锁定工作区」时执行的回调；为空时不显示该项。
     * @param onCloseWindowKeepDaemon 用户点击「关闭窗口（保持后台记忆服务）」时的回调；为空时不显示该项。
     * @param onExit 用户从托盘点击彻底退出时执行的关闭回调。
     * @return 成功注册后的托盘句柄；环境不支持或资源不可用时为空。
     */
    fun install(
        window: ComposeWindow,
        appName: String = APP_NAME,
        onOpenWindow: () -> Unit = {},
        onLockWorkspace: (() -> Unit)? = null,
        onCloseWindowKeepDaemon: (() -> Unit)? = null,
        onExit: () -> Unit,
    ): TrayIcon? {
        if (!SystemTray.isSupported()) return null
        val iconImage = loadTrayIconImage() ?: return null
        val showWindow = {
            onOpenWindow()
            restoreWindow(window)
        }
        val menu = PopupMenu().apply {
            add(
                MenuItem("打开 $appName").apply {
                    addActionListener { showWindow() }
                },
            )
            if (onLockWorkspace != null) {
                add(
                    MenuItem("锁定工作区").apply {
                        addActionListener { onLockWorkspace() }
                    },
                )
            }
            addSeparator()
            if (onCloseWindowKeepDaemon != null) {
                add(
                    MenuItem("关闭窗口（保持后台记忆服务）").apply {
                        addActionListener { onCloseWindowKeepDaemon() }
                    },
                )
            }
            add(
                MenuItem("彻底退出（停止守护进程并锁库）").apply {
                    addActionListener { onExit() }
                },
            )
        }
        val trayIcon = TrayIcon(iconImage, "$appName（记忆中心运行中）", menu).apply {
            isImageAutoSize = true
            addMouseListener(
                object : MouseAdapter() {
                    override fun mouseClicked(event: MouseEvent) {
                        if (event.clickCount >= 2 && event.button == MouseEvent.BUTTON1) {
                            showWindow()
                        }
                    }
                },
            )
        }
        return try {
            SystemTray.getSystemTray().add(trayIcon)
            trayIcon
        } catch (_: Exception) {
            // 平台托盘注册受限或资源竞争时不影响主窗口正常使用。
            null
        }
    }

    /**
     * 从操作系统托盘卸载既有图标，防止进程退出后在 Windows 托盘区残留死图标。
     *
     * @param trayIcon 此前由 [install] 注册的托盘句柄；为空时直接忽略。
     */
    fun remove(trayIcon: TrayIcon?) {
        if (trayIcon == null || !SystemTray.isSupported()) return
        runCatching { SystemTray.getSystemTray().remove(trayIcon) }
    }

    /**
     * 从 desktopApp 模块 classpath 读取系统托盘使用的品牌图标图像。
     *
     * @return 解码后的图像对象；资源缺失或无法解码时为空。
     */
    internal fun loadTrayIconImage(): Image? =
        DesktopSystemTray::class.java.getResourceAsStream(TRAY_ICON_RESOURCE)?.use { stream ->
            ImageIO.read(stream)
        }

    /**
     * 将隐藏或最小化的主窗口恢复并置前。
     *
     * @param window 需要恢复显示的桌面主窗口。
     */
    private fun restoreWindow(window: ComposeWindow) {
        if ((window.extendedState and Frame.ICONIFIED) != 0) {
            window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
        }
        window.isVisible = true
        window.toFront()
        window.requestFocus()
    }
}

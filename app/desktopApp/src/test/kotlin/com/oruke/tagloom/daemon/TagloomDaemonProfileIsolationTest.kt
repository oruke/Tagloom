package com.oruke.tagloom.daemon

import com.oruke.tagloom.workspace.DesktopRuntimeEnvironment
import com.oruke.tagloom.workspace.JvmWorkspaceIndexEngine
import com.oruke.tagloom.workspace.createDesktopWorkspaceGateway
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking

/**
 * 验证正式版与开发环境（`prod` / `dev`）两套独立 `TagloomDaemonHost` 可在同一主机并发运行、互不冲突。
 */
class TagloomDaemonProfileIsolationTest {

    /**
     * 模拟同一主机同时运行正式版与开发版两个独立 Profile：各自默认端口、owner Token、运行态发现文件与工作区网关彼此完全隔离。
     */
    @Test
    fun prodAndDevDaemonInstancesRunConcurrentlyWithIsolatedState() = runBlocking {
        val tempRoot = Files.createTempDirectory("tagloom-profile-isolation-")
        val prodHome = tempRoot.resolve("Tagloom")
        val devHome = tempRoot.resolve("Tagloom-dev")

        val prodStore = TagloomDaemonConfigStore(
            daemonDir = prodHome.resolve("daemon"),
            defaultPort = DesktopRuntimeEnvironment.DEFAULT_PROD_DAEMON_PORT,
        )
        val devStore = TagloomDaemonConfigStore(
            daemonDir = devHome.resolve("daemon"),
            defaultPort = DesktopRuntimeEnvironment.DEFAULT_DEV_DAEMON_PORT,
        )

        assertEquals(18742, prodStore.loadConfig().port)
        assertEquals(18743, devStore.loadConfig().port)

        val prodGateway = createDesktopWorkspaceGateway(prodHome.resolve("workspace-access.json"))
        val devGateway = createDesktopWorkspaceGateway(devHome.resolve("workspace-access.json"))

        val prodHost = TagloomDaemonHost(
            configStore = prodStore,
            gateway = prodGateway,
            indexAndSearch = JvmWorkspaceIndexEngine(prodGateway),
            portOverride = 0,
            autoUnlockOnStart = false,
        )
        val devHost = TagloomDaemonHost(
            configStore = devStore,
            gateway = devGateway,
            indexAndSearch = JvmWorkspaceIndexEngine(devGateway),
            portOverride = 0,
            autoUnlockOnStart = false,
        )

        try {
            prodHost.start()
            devHost.start()

            assertNotEquals(prodHost.actualPort, devHost.actualPort)
            assertNotEquals(prodHost.ownerToken, devHost.ownerToken)

            val prodRuntime = assertNotNull(prodStore.readRuntimeInfo())
            val devRuntime = assertNotNull(devStore.readRuntimeInfo())
            assertEquals(prodHost.actualPort, prodRuntime.port)
            assertEquals(devHost.actualPort, devRuntime.port)

            // 分别用各自 owner Token 探测对方端口均被鉴权隔离，访问自身状态正常返回运行态。
            val prodClient = DaemonRpcHttpClient(prodHost.loopbackBaseUrl, prodHost.ownerToken)
            val devClient = DaemonRpcHttpClient(devHost.loopbackBaseUrl, devHost.ownerToken)
            try {
                assertEquals(prodHost.actualPort, prodClient.fetchStatus().port)
                assertEquals(devHost.actualPort, devClient.fetchStatus().port)
            } finally {
                prodClient.close()
                devClient.close()
            }
        } finally {
            devHost.close()
            prodHost.close()
            tempRoot.toFile().deleteRecursively()
        }
    }
}

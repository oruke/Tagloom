package com.oruke.tagloom.workspace

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证 [DesktopRuntimeEnvironment] 对正式版与开发环境（`TAGLOOM_PROFILE`、`TAGLOOM_HOME`、`TAGLOOM_DAEMON_PORT`）的解析规则。
 */
class DesktopRuntimeEnvironmentTest {

    /** 默认无环境变量与属性时保持正式版目录、端口 `18742` 与展示名 `Tagloom`。 */
    @Test
    fun defaultsToProductionPathsPortAndDisplayName() {
        val env = mapOf("LOCALAPPDATA" to "X:/AppData/Local")
        val props = mapOf("user.home" to "X:/Users/sample")

        assertNull(DesktopRuntimeEnvironment.activeProfile(env::get, props::get))
        assertFalse(DesktopRuntimeEnvironment.isDevProfile(env::get, props::get))
        assertEquals(
            Path.of("X:/AppData/Local", "Tagloom"),
            DesktopRuntimeEnvironment.resolveHomeDirectory(env::get, props::get),
        )
        assertEquals(
            DesktopRuntimeEnvironment.DEFAULT_PROD_DAEMON_PORT,
            DesktopRuntimeEnvironment.defaultDaemonPort(env::get, props::get),
        )
        assertEquals("Tagloom", DesktopRuntimeEnvironment.displayAppName(env::get, props::get))
    }

    /** Gradle 注入 `-Dtagloom.profile=dev` 时自动切至 `Tagloom-dev`、`18743` 端口与 `Tagloom [DEV]` 标识。 */
    @Test
    fun devSystemPropertyIsolatesDirectoryPortAndDisplayName() {
        val env = mapOf("LOCALAPPDATA" to "X:/AppData/Local")
        val props = mapOf("tagloom.profile" to "dev", "user.home" to "X:/Users/sample")

        assertEquals("dev", DesktopRuntimeEnvironment.activeProfile(env::get, props::get))
        assertTrue(DesktopRuntimeEnvironment.isDevProfile(env::get, props::get))
        assertEquals(
            Path.of("X:/AppData/Local", "Tagloom-dev"),
            DesktopRuntimeEnvironment.resolveHomeDirectory(env::get, props::get),
        )
        assertEquals(
            DesktopRuntimeEnvironment.DEFAULT_DEV_DAEMON_PORT,
            DesktopRuntimeEnvironment.defaultDaemonPort(env::get, props::get),
        )
        assertEquals("Tagloom [DEV]", DesktopRuntimeEnvironment.displayAppName(env::get, props::get))
    }

    /** 环境变量优先级高于 JVM 属性，支持在命令行显式切回 `prod` 或指定自定义 `TAGLOOM_HOME`。 */
    @Test
    fun environmentVariablesOverrideSystemProperties() {
        val envProdOverride = mapOf(
            "LOCALAPPDATA" to "X:/AppData/Local",
            DesktopRuntimeEnvironment.ENV_PROFILE to "prod",
            DesktopRuntimeEnvironment.ENV_DAEMON_PORT to "19000",
        )
        val devProps = mapOf("tagloom.profile" to "dev")

        assertNull(DesktopRuntimeEnvironment.activeProfile(envProdOverride::get, devProps::get))
        assertEquals(
            Path.of("X:/AppData/Local", "Tagloom"),
            DesktopRuntimeEnvironment.resolveHomeDirectory(envProdOverride::get, devProps::get),
        )
        assertEquals(19000, DesktopRuntimeEnvironment.explicitDaemonPortOverride(envProdOverride::get, devProps::get))
        assertEquals("Tagloom", DesktopRuntimeEnvironment.displayAppName(envProdOverride::get, devProps::get))

        val envHomeOverride = mapOf(
            DesktopRuntimeEnvironment.ENV_HOME to "X:/Custom/TagloomSandbox",
            DesktopRuntimeEnvironment.ENV_PROFILE to "staging",
        )
        assertEquals(
            Path.of("X:/Custom/TagloomSandbox").toAbsolutePath().normalize(),
            DesktopRuntimeEnvironment.resolveHomeDirectory(envHomeOverride::get, devProps::get),
        )
        assertEquals("Tagloom [STAGING]", DesktopRuntimeEnvironment.displayAppName(envHomeOverride::get, devProps::get))
    }

    /** 无 `LOCALAPPDATA`（Linux/macOS）时按 `~/.tagloom` 与 `~/.tagloom-dev` 规则隔离，并拒绝路径穿越字符。 */
    @Test
    fun supportsPosixFallbackAndRejectsInvalidProfileNames() {
        val posixEnv = emptyMap<String, String>()
        val posixDevProps = mapOf("user.home" to "/opt/sample-home", "tagloom.profile" to "dev")

        assertEquals(
            Path.of("/opt/sample-home", ".tagloom-dev"),
            DesktopRuntimeEnvironment.resolveHomeDirectory(posixEnv::get, posixDevProps::get),
        )

        val maliciousEnv = mapOf(DesktopRuntimeEnvironment.ENV_PROFILE to "../escape")
        assertFailsWith<IllegalArgumentException> {
            DesktopRuntimeEnvironment.activeProfile(maliciousEnv::get, posixDevProps::get)
        }
    }
}

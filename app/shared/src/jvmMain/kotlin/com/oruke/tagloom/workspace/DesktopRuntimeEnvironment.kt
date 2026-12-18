package com.oruke.tagloom.workspace

import java.nio.file.Path

/**
 * 统一解析桌面端（JVM GUI 与无头 `tagloom-daemon`）的运行环境配置，实现正式安装版与开发环境的彻底隔离。
 *
 * 优先级约定（高 → 低）：
 * 1. 应用数据根目录：环境变量 `TAGLOOM_HOME` → JVM 属性 `tagloom.home` → 按 Profile 派生的默认用户目录；
 * 2. 运行 Profile：环境变量 `TAGLOOM_PROFILE` → JVM 属性 `tagloom.profile` → 默认正式态（无后缀）；
 * 3. Daemon 端口覆盖：环境变量 `TAGLOOM_DAEMON_PORT` → JVM 属性 `tagloom.daemon.port` → 按 Profile 选定默认端口
 *    （正式态 `18742`，开发态 `dev` 为 `18743`）。
 */
object DesktopRuntimeEnvironment {
    /** 显式覆写桌面端私有数据根目录的环境变量名。 */
    const val ENV_HOME: String = "TAGLOOM_HOME"

    /** 显式覆写桌面端私有数据根目录的 JVM 系统属性名。 */
    const val PROP_HOME: String = "tagloom.home"

    /** 显式指定运行环境 Profile（例如 `dev`）的环境变量名。 */
    const val ENV_PROFILE: String = "TAGLOOM_PROFILE"

    /** 显式指定运行环境 Profile 的 JVM 系统属性名（Gradle 开发任务自动注入 `dev`）。 */
    const val PROP_PROFILE: String = "tagloom.profile"

    /** 显式覆写 Daemon 监听端口的环境变量名。 */
    const val ENV_DAEMON_PORT: String = "TAGLOOM_DAEMON_PORT"

    /** 显式覆写 Daemon 监听端口的 JVM 系统属性名。 */
    const val PROP_DAEMON_PORT: String = "tagloom.daemon.port"

    /** 正式安装版默认 Daemon 监听端口。 */
    const val DEFAULT_PROD_DAEMON_PORT: Int = 18742

    /** 开发环境（`dev` Profile）默认 Daemon 监听端口，避免与正式版 `18742` 冲突。 */
    const val DEFAULT_DEV_DAEMON_PORT: Int = 18743

    /** 生产态标识别名集合，解析时统一归一化为无后缀正式环境。 */
    private val PRODUCTION_PROFILE_ALIASES: Set<String> = setOf("prod", "production", "release", "default")

    /** Profile 允许字符校验（仅保留 ASCII 字母、数字、连字符与下划线，防路径穿越）。 */
    private val PROFILE_PATTERN: Regex = Regex("^[a-z0-9][a-z0-9_-]{0,31}$")

    /**
     * 解析当前生效的非正式 Profile 标识；正式环境返回 `null`。
     *
     * @param env 可选环境变量读取函数（默认 [System.getenv]，便于单测注入）。
     * @param property 可选 JVM 系统属性读取函数（默认 [System.getProperty]，便于单测注入）。
     * @return 规范化后的小写 Profile 名称（如 `"dev"`），正式环境为 `null`。
     */
    fun activeProfile(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): String? {
        val raw = env(ENV_PROFILE)?.trim()?.takeIf(String::isNotEmpty)
            ?: property(PROP_PROFILE)?.trim()?.takeIf(String::isNotEmpty)
            ?: return null
        val normalized = raw.lowercase()
        if (normalized in PRODUCTION_PROFILE_ALIASES) return null
        require(PROFILE_PATTERN.matches(normalized)) {
            "无效的 TAGLOOM_PROFILE 标识（仅允许字母、数字、-、_ 且长度不超过 32）：$raw"
        }
        return normalized
    }

    /**
     * 判断当前是否处于开发环境（`dev` Profile）。
     *
     * @param env 可选环境变量读取函数。
     * @param property 可选 JVM 系统属性读取函数。
     * @return 当前 Profile 为 `dev` 时返回 `true`。
     */
    fun isDevProfile(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): Boolean = activeProfile(env, property) == "dev"

    /**
     * 返回显式指定的 `TAGLOOM_HOME`（或 `tagloom.home`）覆盖路径文本；未指定时返回 `null`。
     *
     * @param env 可选环境变量读取函数。
     * @param property 可选 JVM 系统属性读取函数。
     * @return 显式覆写路径文本，未覆写时为空。
     */
    fun explicitHomeOverride(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): String? = env(ENV_HOME)?.trim()?.takeIf(String::isNotEmpty)
        ?: property(PROP_HOME)?.trim()?.takeIf(String::isNotEmpty)

    /**
     * 解析当前进程对应的本机私有状态根目录。
     *
     * 正式态保持与历史版本 100% 兼容（Windows `%LOCALAPPDATA%\Tagloom`，其他平台 `~/.tagloom`）；
     * 非正式 Profile 自动隔离至 `%LOCALAPPDATA%\Tagloom-<profile>`（其他平台 `~/.tagloom-<profile>`）。
     *
     * @param env 可选环境变量读取函数。
     * @param property 可选 JVM 系统属性读取函数。
     * @return 规范化后的本机私有根目录绝对路径。
     */
    fun resolveHomeDirectory(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): Path {
        explicitHomeOverride(env, property)?.let { explicit ->
            return Path.of(explicit).toAbsolutePath().normalize()
        }
        val profile = activeProfile(env, property)
        val suffix = profile?.let { "-$it" }.orEmpty()
        val localAppData = env("LOCALAPPDATA")?.trim()?.takeIf(String::isNotEmpty)
        return if (localAppData != null) {
            Path.of(localAppData, "Tagloom$suffix")
        } else {
            val userHome = property("user.home")?.trim()?.takeIf(String::isNotEmpty) ?: "."
            Path.of(userHome, ".tagloom$suffix")
        }
    }

    /**
     * 返回显式通过环境变量或系统属性覆写的 Daemon 监听端口；未覆写时返回 `null`。
     *
     * @param env 可选环境变量读取函数。
     * @param property 可选 JVM 系统属性读取函数。
     * @return 有效覆写端口号（`0..65535`），未设置或非法时返回 `null`。
     */
    fun explicitDaemonPortOverride(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): Int? {
        val raw = env(ENV_DAEMON_PORT)?.trim()?.takeIf(String::isNotEmpty)
            ?: property(PROP_DAEMON_PORT)?.trim()?.takeIf(String::isNotEmpty)
            ?: return null
        return raw.toIntOrNull()?.takeIf { it in 0..65535 }
    }

    /**
     * 返回当前运行环境对应的默认 Daemon 监听端口（正式态 `18742`，开发态 `18743`）。
     *
     * @param env 可选环境变量读取函数。
     * @param property 可选 JVM 系统属性读取函数。
     * @return 默认监听端口号。
     */
    fun defaultDaemonPort(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): Int = if (isDevProfile(env, property)) DEFAULT_DEV_DAEMON_PORT else DEFAULT_PROD_DAEMON_PORT

    /**
     * 返回用于窗口标题与系统托盘区分正式版与开发态的应用展示名称。
     *
     * @param env 可选环境变量读取函数。
     * @param property 可选 JVM 系统属性读取函数。
     * @return 正式态返回 `"Tagloom"`，其他 Profile 返回 `"Tagloom [DEV]"` 等带环境角标的名称。
     */
    fun displayAppName(
        env: (String) -> String? = System::getenv,
        property: (String) -> String? = System::getProperty,
    ): String {
        val profile = activeProfile(env, property) ?: return "Tagloom"
        return "Tagloom [${profile.uppercase()}]"
    }
}

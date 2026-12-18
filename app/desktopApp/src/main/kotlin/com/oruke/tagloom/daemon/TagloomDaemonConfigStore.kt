package com.oruke.tagloom.daemon

import com.oruke.tagloom.automation.LocalApiHostPolicy
import com.oruke.tagloom.automation.LocalBytesProtector
import com.oruke.tagloom.automation.PersistentAgentGrantStore
import com.oruke.tagloom.workspace.DesktopRuntimeEnvironment
import com.oruke.tagloom.workspace.defaultTagloomDaemonDirectory
import com.oruke.tagloom.workspace.protectDesktopDaemonBytes
import com.oruke.tagloom.workspace.unprotectDesktopDaemonBytes
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 描述持久保存在本机用户私有目录的 `tagloom-daemon` 网络、反代白名单与后台同步配置。
 */
@Serializable
data class TagloomDaemonConfig(
    /** Daemon HTTP / Streamable HTTP MCP 监听端口（默认 `18742`）。 */
    val port: Int = DEFAULT_DAEMON_PORT,
    /** Daemon 监听绑定主机（默认仅回环 `127.0.0.1`）。 */
    val bindHost: String = DEFAULT_BIND_HOST,
    /** 除本机回环外显式信任的反向代理、Tailscale 或局域网主机列表（支持 `host` 或 `host:port`）。 */
    val allowedHosts: List<String> = emptyList(),
    /** 是否允许来自受信任主机的 HTTPS Origin 请求。 */
    val allowHttpsOrigins: Boolean = true,
    /** 后台自动双向密文同步间隔（秒；0 表示暂停自动同步）。 */
    val autoSyncIntervalSeconds: Int = DEFAULT_AUTO_SYNC_SECONDS,
) {
    /**
     * 将当前网络白名单配置转换为本机 API 校验策略。
     *
     * @return 动态 Host/Origin 策略对象。
     */
    fun toHostPolicy(): LocalApiHostPolicy = LocalApiHostPolicy(
        allowedHosts = allowedHosts.map(String::trim).filter(String::isNotEmpty).toSet(),
        allowHttpsOrigins = allowHttpsOrigins,
    )

    companion object {
        /** 默认监听端口。 */
        const val DEFAULT_DAEMON_PORT: Int = 18742

        /** 默认仅回环监听地址。 */
        const val DEFAULT_BIND_HOST: String = "127.0.0.1"

        /** 默认后台自动双向同步周期（秒）。 */
        const val DEFAULT_AUTO_SYNC_SECONDS: Int = 60
    }
}

/**
 * 描述当前运行中 `tagloom-daemon` 写出的非敏感发现文件（绝不包含任何 Token 或工作区密钥）。
 */
@Serializable
data class TagloomDaemonRuntimeInfo(
    /** Daemon 操作系统进程 ID。 */
    val pid: Long,
    /** 供本机 GUI 与 CLI 连接的回环根地址（如 `http://127.0.0.1:18742`）。 */
    val baseUrl: String,
    /** 实际已绑定的监听端口。 */
    val port: Int,
    /** 实际监听主机地址。 */
    val bindHost: String,
    /** Daemon 启动 UTC 时间戳。 */
    val startedAt: String,
    /** 内部 GUI RPC 协议版本。 */
    val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
) {
    companion object {
        /** 当前内部 RPC 协议版本号。 */
        const val CURRENT_PROTOCOL_VERSION: Int = 1
    }
}

/**
 * 管理 `tagloom-daemon` 的配置文件、DPAPI 保护 owner Token、持久化 Agent Grant 存储与运行态发现文件。
 *
 * 所有文件均落在本机操作系统用户私有目录下，不进入工作区目录，也不参与加密同步。
 */
class TagloomDaemonConfigStore(
    /** Daemon 本机私有状态目录。 */
    val daemonDir: Path = defaultTagloomDaemonDirectory(),
    /** 配置文件尚未创建时使用的默认监听端口（正式态 `18742`，开发态 `18743`）。 */
    private val defaultPort: Int = DesktopRuntimeEnvironment.defaultDaemonPort(),
) {
    /** 配置文件路径。 */
    private val configFile: Path = daemonDir.resolve("daemon-config.json")

    /** 受系统凭据保护器（Windows DPAPI）加密封装的 owner Token 文件。 */
    private val ownerTokenFile: Path = daemonDir.resolve("owner-token.bin")

    /** 受系统凭据保护器加密封装的持久化外部 Agent 授权摘要文件。 */
    private val grantsFile: Path = daemonDir.resolve("agent-grants.bin")

    /** 当前运行态进程与端口发现文件。 */
    private val runtimeFile: Path = daemonDir.resolve("daemon-runtime.json")

    /** 严格格式化的配置 JSON 编解码器。 */
    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    /**
     * 读取持久化 Daemon 配置；文件不存在或损坏时安全回退到默认值。
     *
     * @return 当前有效配置对象。
     */
    fun loadConfig(): TagloomDaemonConfig {
        val fallback = TagloomDaemonConfig(port = defaultPort)
        if (!Files.isRegularFile(configFile)) return fallback
        return runCatching {
            val raw = Files.readString(configFile, Charsets.UTF_8)
            sanitizeConfig(json.decodeFromString(TagloomDaemonConfig.serializer(), raw))
        }.getOrElse { fallback }
    }

    /**
     * 校验并原子保存新的 Daemon 配置。
     *
     * @param config 待保存配置。
     * @return 规范化后的配置对象。
     */
    fun saveConfig(config: TagloomDaemonConfig): TagloomDaemonConfig {
        val normalized = sanitizeConfig(config)
        ensurePrivateDirectory()
        val encoded = json.encodeToString(TagloomDaemonConfig.serializer(), normalized)
        atomicWriteBytes(configFile, encoded.toByteArray(Charsets.UTF_8))
        return normalized
    }

    /**
     * 读取或首次生成高熵 Daemon owner Token。
     *
     * 若显式设置了环境变量 `TAGLOOM_API_OWNER_TOKEN`（长度至少 32 字节），则优先采用以兼容高级运维脚本；
     * 否则从 DPAPI 保护的 `owner-token.bin` 读取或首次随机生成 32 字节 Base64URL Token。
     *
     * @return 当前用户私有的高熵 owner Token。
     */
    fun loadOrCreateOwnerToken(): String {
        val envOverride = System.getenv("TAGLOOM_API_OWNER_TOKEN")?.trim().orEmpty()
        if (envOverride.length >= 32) return envOverride
        ensurePrivateDirectory()
        if (Files.isRegularFile(ownerTokenFile)) {
            val existing = runCatching {
                unprotectDesktopDaemonBytes(OWNER_TOKEN_PURPOSE, Files.readAllBytes(ownerTokenFile))
                    .decodeToString()
                    .trim()
            }.getOrNull()
            if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        bytes.fill(0)
        val encrypted = protectDesktopDaemonBytes(OWNER_TOKEN_PURPOSE, generated.toByteArray(Charsets.UTF_8))
        atomicWriteBytes(ownerTokenFile, encrypted)
        return generated
    }

    /**
     * 构造受 DPAPI 保护的持久化外部 Agent 授权存储实例。
     *
     * @return 与当前 Daemon 目录绑定的持久化授权存储。
     */
    fun createPersistentGrantStore(): PersistentAgentGrantStore {
        ensurePrivateDirectory()
        return PersistentAgentGrantStore(
            file = grantsFile,
            protector = object : LocalBytesProtector {
                override fun protect(plaintext: ByteArray): ByteArray =
                    protectDesktopDaemonBytes(GRANTS_PURPOSE, plaintext)

                override fun unprotect(protectedBytes: ByteArray): ByteArray =
                    unprotectDesktopDaemonBytes(GRANTS_PURPOSE, protectedBytes)
            },
        )
    }

    /**
     * 原子写出当前运行态发现文件，供本机 GUI 与 CLI 发现活跃 Daemon。
     *
     * @param info 进程与端口运行信息。
     */
    fun writeRuntimeInfo(info: TagloomDaemonRuntimeInfo) {
        ensurePrivateDirectory()
        val encoded = json.encodeToString(TagloomDaemonRuntimeInfo.serializer(), info)
        atomicWriteBytes(runtimeFile, encoded.toByteArray(Charsets.UTF_8))
    }

    /**
     * 读取当前运行态发现文件；不存在或解析失败时返回空。
     *
     * @return 运行态信息，或为空。
     */
    fun readRuntimeInfo(): TagloomDaemonRuntimeInfo? {
        if (!Files.isRegularFile(runtimeFile)) return null
        return runCatching {
            json.decodeFromString(TagloomDaemonRuntimeInfo.serializer(), Files.readString(runtimeFile, Charsets.UTF_8))
        }.getOrNull()
    }

    /**
     * 仅在运行态文件中的 PID 归属当前进程时清理发现文件，防止误删新重启 Daemon 的状态文件。
     *
     * @param ownerPid 当前进程 PID。
     */
    fun clearRuntimeInfoIfOwned(ownerPid: Long) {
        val current = readRuntimeInfo() ?: return
        if (current.pid == ownerPid) {
            runCatching { Files.deleteIfExists(runtimeFile) }
        }
    }

    /**
     * 对用户提交的配置参数执行范围与去重规范化校验。
     *
     * @param raw 原始配置对象。
     * @return 校验通过并规范化后的配置。
     */
    private fun sanitizeConfig(raw: TagloomDaemonConfig): TagloomDaemonConfig {
        require(raw.port in 1024..65535) { "监听端口必须位于 1024..65535 之间" }
        val bindHost = raw.bindHost.trim().ifEmpty { TagloomDaemonConfig.DEFAULT_BIND_HOST }
        require(bindHost.none(Char::isWhitespace) && bindHost.length <= 128) { "绑定主机地址格式无效" }
        require(raw.autoSyncIntervalSeconds in 0..86_400) { "后台同步间隔必须在 0..86400 秒之间" }
        val hosts = raw.allowedHosts
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
        return raw.copy(
            bindHost = bindHost,
            allowedHosts = hosts,
        )
    }

    /** 确保私有状态目录存在，并在支持 POSIX 权限的系统上收紧为 `700`。 */
    private fun ensurePrivateDirectory() {
        Files.createDirectories(daemonDir)
        runCatching {
            Files.setPosixFilePermissions(daemonDir, PosixFilePermissions.fromString("rwx------"))
        }
    }

    /**
     * 通过同目录临时文件原子替换写入目标文件，并在 POSIX 系统收紧为 `600`。
     *
     * @param target 目标文件路径。
     * @param bytes 待写入字节内容。
     */
    private fun atomicWriteBytes(target: Path, bytes: ByteArray) {
        val temp = target.resolveSibling("${target.fileName}.tmp")
        Files.write(temp, bytes)
        runCatching {
            Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"))
        }
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** owner Token 系统加密绑定用途标签。 */
        private const val OWNER_TOKEN_PURPOSE: String = "owner-token"

        /** 持久化 Agent Grant 存储系统加密绑定用途标签。 */
        private const val GRANTS_PURPOSE: String = "persistent-agent-grants"
    }
}

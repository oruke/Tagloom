package com.oruke.tagloom.automation

import com.oruke.tagloom.core.agent.AgentPermissionScope
import com.oruke.tagloom.core.agent.AgentPrincipal
import com.oruke.tagloom.core.model.ObjectId
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 描述落盘在本机私有目录中的单条持久化 Agent 授权记录（绝不保存明文 Token，仅保存 SHA-256 摘要）。
 */
@Serializable
data class PersistentAgentGrantRecord(
    /** 随机 principal 身份，用于列表展示与撤销。 */
    val principalId: String,
    /** 人类可读的 Agent 标识名（如 `claude-code-win`、`codex-ssh`）。 */
    val label: String,
    /** 十六进制编码的不可逆 SHA-256 Token 摘要。 */
    val tokenDigestHex: String,
    /** 授予的权限 scope 集合。 */
    val scopes: Set<AgentPermissionScope>,
    /** 可选单篇笔记白名单；为空表示覆盖当前工作区。 */
    val allowedNoteIds: Set<ObjectId>? = null,
    /** 单次调用最大条目上限。 */
    val maxItemsPerCall: Int = 100,
    /** 是否显式暴露高风险删除工具。 */
    val includeDangerous: Boolean = false,
    /** 是否启用受信任直写（免审批落盘非删除/导出类写入，仍受 `AiAccessPolicy` 硬约束）。 */
    val trustedDirectWrite: Boolean = false,
    /** 可选记忆作用域白名单；为空表示全域互通。 */
    val allowedScopes: Set<String>? = null,
    /** 创建授权时的 UTC ISO-8601 时间戳。 */
    val createdAt: String = Instant.now().toString(),
) {
    /**
     * 将持久化记录还原为运行态 [LocalAccess]。
     *
     * @return 不含明文凭据的运行态访问身份。
     */
    internal fun toLocalAccess(): LocalAccess = LocalAccess(
        principal = AgentPrincipal(
            principalId = principalId,
            scopes = scopes,
            allowedNoteIds = allowedNoteIds,
            maxItemsPerCall = maxItemsPerCall,
            trustedDirectWrite = trustedDirectWrite,
            allowedScopes = allowedScopes,
        ),
        owner = false,
        includeDangerous = includeDangerous,
        persistent = true,
        label = label,
        createdAt = createdAt,
    )
}

/** 持久化授权文件外层版本化容器。 */
@Serializable
private data class PersistentAgentGrantCatalog(
    /** 文件协议版本号。 */
    val version: Int = 1,
    /** 当前有效的持久化 Agent 授权列表。 */
    val grants: List<PersistentAgentGrantRecord> = emptyList(),
)

/**
 * 抽象本机持久化字节保护器（Windows 上可对接 DPAPI，其他环境提供安全文件权限存储或内存测试替身）。
 */
interface LocalBytesProtector {
    /**
     * 加密或封装本机登记字节流。
     *
     * @param plaintext 明文 UTF-8 字节。
     * @return 落盘字节。
     */
    fun protect(plaintext: ByteArray): ByteArray

    /**
     * 解开本机落盘字节流。
     *
     * @param protectedBytes 落盘字节。
     * @return 明文 UTF-8 字节。
     */
    fun unprotect(protectedBytes: ByteArray): ByteArray

    /** 默认透明直通保护器（用于测试或不含原生密钥库的环境，文件仅含不可逆哈希摘要）。 */
    object PassThrough : LocalBytesProtector {
        override fun protect(plaintext: ByteArray): ByteArray = plaintext.copyOf()
        override fun unprotect(protectedBytes: ByteArray): ByteArray = protectedBytes.copyOf()
    }
}

/**
 * 持久化管理可撤销长期 Agent Token 摘要的文件存储。
 *
 * 仅保存不可逆 SHA-256 摘要与权限配置，绝不存储明文 Token、工作区密钥或笔记正文；
 * 通过临时文件原子替换防止写入中断损坏登记文件。
 */
class PersistentAgentGrantStore(
    /** 持久化登记文件路径。 */
    private val file: Path,
    /** 本机字节保护器（Windows 桌面/Daemon 注入 DPAPI）。 */
    private val protector: LocalBytesProtector = LocalBytesProtector.PassThrough,
) {
    /** 容错读取新旧版本的内部 JSON 编解码器。 */
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    /**
     * 读取全部有效持久化授权记录。
     *
     * @return 授权列表；文件不存在时返回空列表。
     */
    fun load(): List<PersistentAgentGrantRecord> {
        if (!Files.isRegularFile(file)) return emptyList()
        val raw = Files.readAllBytes(file)
        val decoded = protector.unprotect(raw)
        return try {
            json.decodeFromString(PersistentAgentGrantCatalog.serializer(), decoded.decodeToString()).grants
        } finally {
            decoded.fill(0)
        }
    }

    /**
     * 原子写入完整授权目录。
     *
     * @param grants 当前全部有效持久化授权。
     */
    fun save(grants: List<PersistentAgentGrantRecord>) {
        file.parent?.let { Files.createDirectories(it) }
        val plaintext = json.encodeToString(
            PersistentAgentGrantCatalog.serializer(),
            PersistentAgentGrantCatalog(grants = grants),
        ).toByteArray(Charsets.UTF_8)
        val wrapped = try {
            protector.protect(plaintext)
        } finally {
            plaintext.fill(0)
        }
        val tmp = file.resolveSibling("${file.fileName}.tmp.${System.nanoTime()}")
        try {
            Files.write(tmp, wrapped)
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(tmp) }
            wrapped.fill(0)
        }
    }
}

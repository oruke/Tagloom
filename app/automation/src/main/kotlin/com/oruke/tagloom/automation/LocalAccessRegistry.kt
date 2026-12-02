package com.oruke.tagloom.automation

import com.oruke.tagloom.core.agent.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** 表示已认证的外部调用权限与持久化身份元数据。 */
internal data class LocalAccess(
    /** 不含凭据的最小身份与 scope。 */
    val principal: AgentPrincipal,
    /** 是否为具备批准和授权能力的工作区持有者。 */
    val owner: Boolean,
    /** 是否显式发现高风险删除工具。 */
    val includeDangerous: Boolean,
    /** 是否属于可跨锁定与重启恢复的持久化 Token（锁定时仍严格拒访）。 */
    val persistent: Boolean = false,
    /** 人类可读标签名称。 */
    val label: String = "",
    /** 签发 UTC 时间戳。 */
    val createdAt: String = "",
)

/** 维护短期会话授权与可选持久化可撤销长期授权的 Token 摘要注册表，不把明文 Token 写入磁盘或日志。 */
internal class LocalAccessRegistry(
    /** 由宿主显式配置的高熵持有者凭据。 */
    ownerToken: String,
    /** 可选本机持久化授权存储；为空时仅在当前进程内存保存。 */
    private val persistentStore: PersistentAgentGrantStore? = null,
) {
    /** 用固定时间比较的 owner Token 摘要。 */
    private val ownerDigest = digest(ownerToken)

    /** 本服务生命周期内的随机 owner 身份。 */
    private val ownerId = UUID.randomUUID().toString()

    /** 当前解锁会话内有效的临时授权（锁定时全部清空）。 */
    private val ephemeralGrants = linkedMapOf<String, Pair<ByteArray, LocalAccess>>()

    /** 可跨锁定与重启恢复的持久化授权（工作区锁定时仍由控制器返回 423 拒访）。 */
    private val persistentGrants = linkedMapOf<String, Pair<ByteArray, PersistentAgentGrantRecord>>()

    init {
        require(ownerToken.length >= 32 && ownerToken.length <= 1024) { "owner_token_invalid" }
        persistentStore?.load()?.forEach { record ->
            val bytes = runCatching { hexToBytes(record.tokenDigestHex) }.getOrNull()
            if (bytes != null && bytes.size == 32) {
                persistentGrants[record.principalId] = bytes to record
            }
        }
    }

    /**
     * 校验凭据并获取当前权限身份。
     * @param token Bearer 凭据，不用于显示或日志。
     * @return 可信身份；无匹配时返回 401。
     */
    @Synchronized
    fun authenticate(token: String): LocalAccess {
        if (token.length !in 32..1024) throw LocalApiException(401, "unauthorized")
        val actual = digest(token)
        return try {
            if (MessageDigest.isEqual(ownerDigest, actual)) {
                LocalAccess(
                    principal = AgentPrincipal(ownerId, AgentPermissionScope.entries.toSet(), trustedDirectWrite = false),
                    owner = true,
                    includeDangerous = true,
                    persistent = false,
                    label = "owner",
                )
            } else {
                ephemeralGrants.values.firstOrNull { MessageDigest.isEqual(it.first, actual) }?.second
                    ?: persistentGrants.values.firstOrNull { MessageDigest.isEqual(it.first, actual) }?.second?.toLocalAccess()
                    ?: throw LocalApiException(401, "unauthorized")
            }
        } finally {
            actual.fill(0)
        }
    }

    /**
     * 创建一个新的外部 Agent 授权（支持会话临时授权或持久化可撤销长期授权）。
     * @param input 持有者明确授予的 scope、Note 范围、直写开关与持久化标志。
     * @param sessionId 当前随机解锁会话。
     * @return 只显示一次的随机 Token 和身份。
     */
    @Synchronized
    fun grant(input: LocalGrantInput, sessionId: String): LocalGrantResponse {
        if (ephemeralGrants.size + persistentGrants.size >= 128) throw LocalApiException(429, "grant_limit")
        if (input.scopes.isEmpty() ||
            input.allowedNoteIds?.size?.let { it > 500 } == true ||
            input.allowedScopes?.size?.let { it > 100 } == true
        ) {
            throw LocalApiException(400, "invalid_arguments")
        }
        val normalizedScopes = input.allowedScopes
            ?.map { it.trim() }
            ?.filter(String::isNotEmpty)
            ?.toSet()
        val id = UUID.randomUUID().toString()
        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = try { Base64.getUrlEncoder().withoutPadding().encodeToString(random) } finally { random.fill(0) }
        val tokenDigest = digest(token)
        val createdAt = Instant.now().toString()
        val label = input.label?.trim()?.take(64).orEmpty().ifEmpty { "agent-${id.take(8)}" }

        if (input.persistent) {
            val record = PersistentAgentGrantRecord(
                principalId = id,
                label = label,
                tokenDigestHex = bytesToHex(tokenDigest),
                scopes = input.scopes,
                allowedNoteIds = input.allowedNoteIds,
                maxItemsPerCall = input.maxItemsPerCall,
                includeDangerous = input.includeDangerous,
                trustedDirectWrite = input.trustedDirectWrite,
                allowedScopes = normalizedScopes,
                createdAt = createdAt,
            )
            persistentGrants[id] = tokenDigest to record
            persistLocked()
        } else {
            val access = LocalAccess(
                principal = AgentPrincipal(
                    principalId = id,
                    scopes = input.scopes,
                    allowedNoteIds = input.allowedNoteIds,
                    maxItemsPerCall = input.maxItemsPerCall,
                    trustedDirectWrite = input.trustedDirectWrite,
                    allowedScopes = normalizedScopes,
                ),
                owner = false,
                includeDangerous = input.includeDangerous,
                persistent = false,
                label = label,
                createdAt = createdAt,
            )
            ephemeralGrants[id] = tokenDigest to access
        }
        return LocalGrantResponse(
            principalId = id,
            token = token,
            sessionId = sessionId,
            persistent = input.persistent,
            label = label,
            trustedDirectWrite = input.trustedDirectWrite,
        )
    }

    /**
     * 列出当前所有有效临时授权与持久化授权的脱敏摘要（绝不返回 Token）。
     *
     * @return 按创建时间降序排列的授权摘要列表。
     */
    @Synchronized
    fun listGrants(): List<LocalGrantSummary> {
        val ephemeral = ephemeralGrants.values.map { (_, access) ->
            LocalGrantSummary(
                principalId = access.principal.principalId,
                label = access.label,
                persistent = false,
                scopes = access.principal.scopes,
                trustedDirectWrite = access.principal.trustedDirectWrite,
                allowedScopes = access.principal.allowedScopes,
                allowedNoteCount = access.principal.allowedNoteIds?.size,
                maxItemsPerCall = access.principal.maxItemsPerCall,
                includeDangerous = access.includeDangerous,
                createdAt = access.createdAt,
            )
        }
        val persistent = persistentGrants.values.map { (_, record) ->
            LocalGrantSummary(
                principalId = record.principalId,
                label = record.label,
                persistent = true,
                scopes = record.scopes,
                trustedDirectWrite = record.trustedDirectWrite,
                allowedScopes = record.allowedScopes,
                allowedNoteCount = record.allowedNoteIds?.size,
                maxItemsPerCall = record.maxItemsPerCall,
                includeDangerous = record.includeDangerous,
                createdAt = record.createdAt,
            )
        }
        return (persistent + ephemeral).sortedByDescending(LocalGrantSummary::createdAt)
    }

    /**
     * 撤销一个 principal（无论是临时还是持久化），之后调用和待确认写入均被拒绝。
     * @param principalId 待撤销的随机身份。
     */
    @Synchronized
    fun revoke(principalId: String) {
        ephemeralGrants.remove(principalId)?.first?.fill(0)
        val removedPersistent = persistentGrants.remove(principalId)
        if (removedPersistent != null) {
            removedPersistent.first.fill(0)
            persistLocked()
        }
    }

    /** 清除上一解锁会话的全部临时授权摘要；持久化授权保留摘要，但在锁定期间仍受会话门禁拦截。 */
    @Synchronized
    fun clearEphemeral() {
        ephemeralGrants.values.forEach { it.first.fill(0) }
        ephemeralGrants.clear()
    }

    /** 清除全部内存摘要（宿主退出时调用，不删除磁盘持久化登记）。 */
    @Synchronized
    fun clearAllInMemory() {
        clearEphemeral()
        persistentGrants.values.forEach { it.first.fill(0) }
        persistentGrants.clear()
    }

    /**
     * 检查请求所属授权是否仍有效。
     * @param principalId 请求身份。
     * @return owner 或未被撤销授权时为真。
     */
    @Synchronized
    fun active(principalId: String): Boolean =
        principalId == ownerId || principalId in ephemeralGrants || principalId in persistentGrants

    /** 将持久化授权目录同步原子落盘。 */
    private fun persistLocked() {
        persistentStore?.save(persistentGrants.values.map { it.second })
    }

    /**
     * 生成不可用于恢复原 Token 的摘要。
     * @param token 输入凭据。
     * @return 固定长度 SHA-256 摘要。
     */
    private fun digest(token: String): ByteArray {
        val bytes = token.toByteArray(Charsets.UTF_8)
        return try { MessageDigest.getInstance("SHA-256").digest(bytes) } finally { bytes.fill(0) }
    }

    /** 将字节数组转为小写十六进制字符串。 */
    private fun bytesToHex(bytes: ByteArray): String = bytes.joinToString("") { b -> "%02x".format(b.toInt() and 0xFF) }

    /** 将十六进制字符串解析为字节数组。 */
    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0)
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}

/** 对外返回稳定 HTTP 失败，不包含异常堆栈或业务参数。 */
class LocalApiException(
    /** 适配器映射的 HTTP 状态。 */
    val status: Int,
    /** 稳定错误码。 */
    val code: String,
) : IllegalStateException(code)

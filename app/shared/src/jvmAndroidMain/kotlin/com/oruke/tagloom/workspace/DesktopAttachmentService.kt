package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.crypto.EnvelopeCryptoService
import com.oruke.tagloom.core.crypto.EnvelopeDecryptionContext
import com.oruke.tagloom.core.crypto.EnvelopeEncryptionRequest
import com.oruke.tagloom.core.crypto.EnvelopeIdentity
import com.oruke.tagloom.core.crypto.EncryptionEnvelopeCodec
import com.oruke.tagloom.core.crypto.WrappingKeyPurpose
import com.oruke.tagloom.core.model.BlobId
import com.oruke.tagloom.core.model.BlobIdGenerator
import com.oruke.tagloom.core.model.TransactionId
import com.oruke.tagloom.core.transaction.EncryptedTransactionArtifact
import com.oruke.tagloom.core.transaction.EncryptedTransactionPlan
import com.oruke.tagloom.core.transaction.WorkspaceRelativePath
import com.oruke.tagloom.core.workspace.ManifestObjectKind
import com.oruke.tagloom.core.workspace.ManifestObjectRecord
import com.oruke.tagloom.filesystem.jvm.crypto.LibsodiumCryptoProvider
import com.oruke.tagloom.platform.ImportedAttachment
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway
import com.oruke.tagloom.platform.readSystemClipboardAttachments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * 负责工作区加密 Blob 附件的导入、认证解密、安全导出与锁定清零。
 *
 * 严格遵循 Tagloom 安全原则：
 * 1. 所有附件均生成随机不透明 [BlobId]，按 `blobs/<blobId>.blob.enc` 经 `TransactionCoordinator` 原子落盘；
 * 2. 密文自动进入 `manifest.enc`（[ManifestObjectKind.BLOB]），天然参与密文备份、服务器同步与主密钥轮换；
 * 3. 解密字节仅保存在受容量限制的会话内存 LRU 缓存中，工作区锁定时立即覆写清零，绝不落盘到临时目录。
 */
internal class DesktopAttachmentService(
    /** 提供当前已解锁会话的管理器。 */
    private val manager: DesktopWorkspaceManager,
    /** 宿主文件与导出选择器入口。 */
    private val documents: WorkspaceDocumentAccess,
    /** 成功写入新 Blob 后的外部变更通知回调（不含明文）。 */
    private val onWorkspaceChanged: () -> Unit = {},
) : WorkspaceAttachmentGateway {
    /** 当前平台密码实现（与主事务共用 XChaCha20-Poly1305 + HKDF）。 */
    private val crypto = LibsodiumCryptoProvider()

    /** 标准信封加解密服务。 */
    private val envelopes = EnvelopeCryptoService(crypto)

    /** 随机不透明 Blob ID 生成器。 */
    private val blobIdGenerator = BlobIdGenerator(crypto)

    /** 按会话隔离的内存 LRU 解密缓存锁。 */
    private val cacheLock = Any()

    /** 当前已绑定锁定清零监听的会话 Actor ID。 */
    private var boundSessionId: String? = null

    /** 最近使用有序缓存（key 为 BlobId 字符串，value 为独立明文副本）。 */
    private val cache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)

    /** 当前内存缓存已占用的明文字节总量。 */
    private var cachedBytesTotal: Long = 0L

    /**
     * 打开系统文件选择器并加密导入单个附件。
     *
     * @param imagesOnly 是否优先过滤常见位图格式。
     * @return 导入成功的附件元数据；取消返回 null。
     */
    override suspend fun pickAndImportAttachment(imagesOnly: Boolean): ImportedAttachment? {
        val selected = documents.pickAttachmentFile(imagesOnly) ?: return null
        return importBytes(selected.fileName, selected.mimeType, selected.bytes)
    }

    /**
     * 读取系统剪贴板中的图片截图或复制文件并逐一加密写入工作区。
     *
     * @return 成功导入的附件元数据列表。
     */
    override suspend fun importFromClipboard(): List<ImportedAttachment> {
        val payloads = readSystemClipboardAttachments()
        if (payloads.isEmpty()) return emptyList()
        return payloads.map { item -> importBytes(item.fileName, item.mimeType, item.bytes) }
    }

    /**
     * 将原始字节经随机 DEK 与 `WrappingKeyPurpose.BLOB` 加密并通过 `TransactionCoordinator` 原子落盘。
     *
     * @param fileName 原始文件名。
     * @param mimeType 可选 MIME 类型。
     * @param bytes 原始明文字节。
     * @return 已确认落盘的附件元数据。
     */
    override suspend fun importBytes(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
    ): ImportedAttachment = withContext(Dispatchers.IO) {
        val sanitizedName = sanitizeFileName(fileName)
        require(bytes.isNotEmpty()) { "附件内容不能为空" }
        require(bytes.size <= WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES) {
            "单个附件大小不能超过 ${WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES / (1024 * 1024)} MB"
        }

        val session = requireNotNull(manager.sessionOrNull()) { "工作区尚未解锁" }
        bindSessionLifecycle(session)
        crypto.initialize()

        val resolvedMime = mimeType?.trim()?.takeIf(String::isNotBlank)
            ?: WorkspaceAttachmentGateway.guessMimeType(sanitizedName)
        val isImage = WorkspaceAttachmentGateway.isImageAttachment(sanitizedName, resolvedMime)

        val blobId = session.sessionMutex.withLock {
            session.requireWritable()
            val generatedId = blobIdGenerator.generate()
            val path = WorkspaceRelativePath("blobs/${generatedId.value}.blob.enc")
            val activeKeyId = session.unlocked.file.publicHeader.activeKeyId
            val envelope = envelopes.encrypt(
                request = EnvelopeEncryptionRequest(
                    identity = EnvelopeIdentity(
                        workspaceId = session.workspaceId,
                        objectType = BLOB_ENVELOPE_OBJECT_TYPE,
                        objectId = generatedId.value,
                        revision = BLOB_ENVELOPE_REVISION,
                    ),
                    keyId = activeKeyId,
                    wrappingKeyPurpose = WrappingKeyPurpose.BLOB,
                    plaintext = bytes,
                ),
                workspaceMasterKey = session.unlocked.workspaceMasterKey,
            )
            val encryptedBytes = EncryptionEnvelopeCodec.encode(envelope)
            val encryptedSha = crypto.sha256(encryptedBytes).serverRecoveryHex()
            val record = ManifestObjectRecord(
                kind = ManifestObjectKind.BLOB,
                objectId = generatedId.value,
                revision = BLOB_ENVELOPE_REVISION,
                path = path,
                encryptedSha256 = encryptedSha,
                keyId = activeKeyId,
            )
            val transactionId = TransactionId(session.idFactory())
            val nextManifest = session.manifestService.confirmTransaction(
                unlocked = session.unlocked,
                transactionId = transactionId,
                upserts = listOf(record),
                removedPaths = emptySet(),
            )
            val plan = EncryptedTransactionPlan(
                transactionId = transactionId,
                baseManifestRevision = session.unlocked.payload.revision,
                targetManifestRevision = session.unlocked.payload.revision + 1,
                artifacts = listOf(EncryptedTransactionArtifact(path, encryptedBytes, encryptedSha)),
                encryptedManifest = nextManifest,
                manifestSha256 = crypto.sha256(nextManifest).serverRecoveryHex(),
            )
            withContext(NonCancellable) {
                try {
                    session.transactionCoordinator.commit(plan)
                } catch (error: Throwable) {
                    val recovered = session.transactionCoordinator.recoverOnStartup()
                    if (recovered.requiresReadOnlyMode) session.readOnly = true
                    throw error
                } finally {
                    session.refreshManifest()
                }
            }
            generatedId
        }

        // 仅在事务确认落盘后放入受控内存缓存，立即可供编辑器渲染而无需二次解密。
        putCache(blobId, bytes.copyOf())
        onWorkspaceChanged()
        ImportedAttachment(
            blobId = blobId,
            fileName = sanitizedName,
            mimeType = resolvedMime,
            byteSize = bytes.size,
            isImage = isImage,
        )
    }

    /**
     * 校验 manifest 摘要与 AEAD 信封后，在内存中返回指定加密 Blob 的明文副本。
     *
     * @param blobId 加密 Blob 标识。
     * @return 明文字节副本；未解锁、缺失或校验失败时返回 null。
     */
    override suspend fun readBlobBytes(blobId: BlobId): ByteArray? = withContext(Dispatchers.IO) {
        val session = manager.sessionOrNull() ?: return@withContext null
        bindSessionLifecycle(session)
        getCachedCopy(blobId)?.let { return@withContext it }
        crypto.initialize()

        val decrypted = session.sessionMutex.withLock {
            if (session.closed) return@withLock null
            val record = session.unlocked.payload.objects.firstOrNull { obj ->
                obj.kind == ManifestObjectKind.BLOB && obj.objectId == blobId.value
            } ?: return@withLock null
            val target = session.paths.target(record.path)
            if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) return@withLock null
            val encryptedBytes = Files.readAllBytes(target)
            if (crypto.sha256(encryptedBytes).serverRecoveryHex() != record.encryptedSha256) {
                return@withLock null
            }
            val envelope = EncryptionEnvelopeCodec.decode(encryptedBytes)
            envelopes.decrypt(
                envelope = envelope,
                context = EnvelopeDecryptionContext(
                    expectedIdentity = EnvelopeIdentity(
                        workspaceId = session.workspaceId,
                        objectType = BLOB_ENVELOPE_OBJECT_TYPE,
                        objectId = record.objectId,
                        revision = record.revision,
                    ),
                    expectedKeyId = record.keyId,
                    expectedWrappingKeyPurpose = WrappingKeyPurpose.BLOB,
                ),
                workspaceMasterKey = session.unlocked.workspaceMasterKey,
            )
        } ?: return@withContext null

        putCache(blobId, decrypted.copyOf())
        decrypted
    }

    /**
     * 内存中解密附件并直接写出到用户显式选择的目标路径，绝不经由系统临时目录。
     *
     * @param blobId 加密 Blob 标识。
     * @param suggestedFileName 建议保存文件名。
     * @return 用户确认且写入完成返回 `true`，取消返回 `false`。
     */
    override suspend fun exportBlobToUserFile(
        blobId: BlobId,
        suggestedFileName: String,
    ): Boolean {
        val plaintext = readBlobBytes(blobId) ?: return false
        return try {
            documents.saveAttachmentBytes(sanitizeFileName(suggestedFileName), plaintext)
        } finally {
            plaintext.fill(0)
        }
    }

    /**
     * 覆写清零全部已缓存明文字节并释放映射表。
     */
    override fun clearMemoryCache() {
        synchronized(cacheLock) {
            cache.values.forEach { bytes -> bytes.fill(0) }
            cache.clear()
            cachedBytesTotal = 0L
            boundSessionId = null
        }
    }

    /**
     * 向当前解锁会话登记关闭前清理回调，确保锁定时自动清空全部明文缓存。
     *
     * @param session 当前已解锁会话。
     */
    private fun bindSessionLifecycle(session: DesktopWorkspaceSession) {
        val currentId = session.actorId.value
        val shouldRegister = synchronized(cacheLock) {
            if (boundSessionId == currentId) {
                false
            } else {
                cache.values.forEach { bytes -> bytes.fill(0) }
                cache.clear()
                cachedBytesTotal = 0L
                boundSessionId = currentId
                true
            }
        }
        if (shouldRegister) {
            session.onExternalClosed { clearMemoryCache() }
        }
    }

    /** 读取缓存副本，避免调用方修改或清零影响缓存自身。 */
    private fun getCachedCopy(blobId: BlobId): ByteArray? = synchronized(cacheLock) {
        cache[blobId.value]?.copyOf()
    }

    /** 写入受总容量约束的内存 LRU 缓存，超限时按最久未使用顺序覆写清零淘汰。 */
    private fun putCache(blobId: BlobId, bytes: ByteArray) {
        if (bytes.size > MAX_MEMORY_CACHE_BYTES) return
        synchronized(cacheLock) {
            cache.remove(blobId.value)?.let { old ->
                cachedBytesTotal -= old.size
                old.fill(0)
            }
            while (cachedBytesTotal + bytes.size > MAX_MEMORY_CACHE_BYTES && cache.isNotEmpty()) {
                val eldestKey = cache.keys.first()
                cache.remove(eldestKey)?.let { evicted ->
                    cachedBytesTotal -= evicted.size
                    evicted.fill(0)
                }
            }
            cache[blobId.value] = bytes
            cachedBytesTotal += bytes.size
        }
    }

    /** 去除文件名中的路径分隔符与控制字符，避免跨平台导出或显示异常。 */
    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.filter { ch -> ch >= ' ' && ch !in "<>:\"|?*" }.take(180)
        return cleaned.ifBlank { "attachment.bin" }
    }

    private companion object {
        /** 与 `JvmArtifactRole` 对齐的 Blob 信封对象类型。 */
        const val BLOB_ENVELOPE_OBJECT_TYPE: String = "blob"

        /** Blob 不可变内容信封版本标识。 */
        const val BLOB_ENVELOPE_REVISION: String = "blob:v1"

        /** 解锁会话内允许驻留的最大解密附件缓存容量（64 MiB）。 */
        const val MAX_MEMORY_CACHE_BYTES: Long = 64L * 1024L * 1024L
    }
}

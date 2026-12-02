package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiEmbeddingConfig
import com.oruke.tagloom.core.ai.AiEmbeddingPort
import com.oruke.tagloom.core.ai.AiEmbeddingRequest
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.WorkspaceConfig
import com.oruke.tagloom.core.index.NoteBlockVectorRecord
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.core.vector.VectorSearchHit
import java.security.MessageDigest
import java.time.Instant

/**
 * 协调可选 Embedding 模型与加密 SQLite 派生向量表的增量同步及近邻召回。
 *
 * 核心安全与成本约束：
 * 1. 仅在工作区 `WORKSPACE_CONFIG` 显式启用 `preferences.embedding` 时调用外部或本地 Embedding 端点；
 * 2. 严格只向 Embedding 模型发送 `aiAccessPolicy == ALLOW` 且非系统受保护页的笔记文本；
 *    一旦发现笔记变为 `REFERENCE_ONLY` 或 `LOCKED`，立即从加密 SQLite 中物理清除其全部旧向量；
 * 3. 基于 SHA-256 原文内容哈希做按篇增量更新，未变动笔记零重复调用 API，切换模型指纹自动清理旧向量。
 */
internal class DesktopSemanticVectorService(
    /** 本机隔离 API Key 存储（用于按连接模式解析请求密钥）。 */
    private val apiKeyStore: AgentApiKeyStore,
    /** 跨平台文本 Embedding 计算端口。 */
    private val embeddingPort: AiEmbeddingPort,
) : SemanticVectorSearchDelegate {
    /**
     * 先按需增量同步当前候选 `ALLOW` 笔记的语义向量，再对 [queryText] 执行加密 SQLite 余弦相似度检索。
     *
     * 调用约束：所有上游调用方（`DesktopAgentReadService` 与 `DesktopAgentHarnessWorkspaceAdapter`）均已持有
     * 不可重入的 `session.sessionMutex`；因此本方法直接操作锁内原语（`configStore`、`loadActiveNotes` 与
     * 自带连接锁的 `projection.index`），严禁再次加 `session.sessionMutex` 避免自死锁。
     *
     * @param session 当前已解锁且已持锁的工作区会话。
     * @param queryText 自然语言查询文本。
     * @param allowedNoteIds 可选笔记范围白名单。
     * @return 按余弦相似度降序排列的候选命中；未配置或未启用时返回空列表。
     */
    override suspend fun search(
        session: DesktopWorkspaceSession,
        queryText: String,
        allowedNoteIds: Set<ObjectId>?,
    ): List<VectorSearchHit> {
        session.requireOpen()
        val trimmedQuery = queryText.trim()
        if (trimmedQuery.isEmpty()) return emptyList()
        val resolved = resolveActiveEmbedding(session) ?: return emptyList()

        // 步骤 1：清理切换模型后的过期向量，并增量同步新增或变更的 ALLOW 笔记向量（同时清除非 ALLOW 残留）。
        val index = session.projection.index
        index.pruneVectorsForModel(resolved.modelFingerprint)
        syncIncrementalVectors(session, resolved, allowedNoteIds)

        // 步骤 2：计算自然语言查询向量并在本地加密 SQLite 中执行策略预过滤余弦检索。
        val queryVectors = embeddingPort.embed(
            AiEmbeddingRequest(
                connection = resolved.connection,
                modelId = resolved.config.modelId!!.trim(),
                inputs = listOf(trimmedQuery),
                resolvedApiKey = resolved.apiKey,
                dimensions = resolved.config.dimensions,
            ),
        )
        val queryVector = queryVectors.firstOrNull() ?: return emptyList()
        return index.searchVectors(
            queryVector = queryVector,
            modelFingerprint = resolved.modelFingerprint,
            limit = MAX_VECTOR_CANDIDATES,
            allowedNoteIds = allowedNoteIds,
            allowedAiPolicies = setOf(AiAccessPolicy.ALLOW),
        )
    }

    /**
     * 对当前工作区所有候选笔记执行增量向量同步与隐私策略清扫（锁内执行，不重复获取 `sessionMutex`）。
     *
     * @param session 当前已解锁工作区会话。
     * @param resolved 已校验的激活 Embedding 连接与指纹上下文。
     * @param allowedNoteIds 可选笔记范围白名单。
     */
    private suspend fun syncIncrementalVectors(
        session: DesktopWorkspaceSession,
        resolved: ActiveEmbeddingContext,
        allowedNoteIds: Set<ObjectId>?,
    ) {
        // 先确保主派生索引与当前已确认 manifest 对齐，避免后续 ensureCurrent 重建主表时冲刷刚写入的向量。
        session.projection.ensureCurrent()
        val index = session.projection.index
        val policyResolver = session.loadAiAccessPolicyResolver()
        val notes = session.loadActiveNotes()
        val pending = mutableListOf<PendingVectorItem>()
        for (stored in notes) {
            val noteId = stored.id
            if (SystemDatabaseDefinitions.isProtectedSystemPage(noteId)) continue
            if (allowedNoteIds != null && noteId !in allowedNoteIds) continue
            val note = stored.snapshot.payload
            val effectivePolicy = policyResolver.resolveEffectiveNotePolicy(note)
            if (effectivePolicy != AiAccessPolicy.ALLOW) {
                // 有效策略（含类型继承与单篇覆写）非 ALLOW 时立即清除可能残留的任何派生向量。
                index.removeNoteVectors(noteId)
                continue
            }
            val text = buildEmbeddableNoteText(note.title, note.blocks.joinToString("\n") { it.extractPlainText().orEmpty() })
            if (text.isBlank()) {
                index.removeNoteVectors(noteId)
                continue
            }
            val contentHash = sha256Hex(text)
            val existingHashes = index.readNoteVectorHashes(noteId, resolved.modelFingerprint)
            if (existingHashes[NOTE_VECTOR_BLOCK_ID] == contentHash) continue
            pending += PendingVectorItem(noteId = noteId, text = text, contentHash = contentHash)
        }
        if (pending.isEmpty()) return

        val nowIso = Instant.now().toString()
        pending.chunked(EMBED_BATCH_SIZE).forEach { batch ->
            val vectors = embeddingPort.embed(
                AiEmbeddingRequest(
                    connection = resolved.connection,
                    modelId = resolved.config.modelId!!.trim(),
                    inputs = batch.map(PendingVectorItem::text),
                    resolvedApiKey = resolved.apiKey,
                    dimensions = resolved.config.dimensions,
                ),
            )
            batch.forEachIndexed { indexPos, item ->
                val vector = vectors.getOrNull(indexPos) ?: return@forEachIndexed
                index.upsertNoteVectors(
                    noteId = item.noteId,
                    modelFingerprint = resolved.modelFingerprint,
                    vectors = listOf(
                        NoteBlockVectorRecord(
                            noteId = item.noteId,
                            blockId = NOTE_VECTOR_BLOCK_ID,
                            contentHash = item.contentHash,
                            vector = vector,
                            updatedAt = nowIso,
                        ),
                    ),
                )
            }
        }
    }

    /**
     * 解析当前工作区已启用的 Embedding 配置、所属连接与可用凭据；未启用或凭据缺失时返回空。
     *
     * @param session 当前已解锁且已持锁的工作区会话。
     * @return 就绪的 Embedding 上下文，或为空。
     */
    private suspend fun resolveActiveEmbedding(session: DesktopWorkspaceSession): ActiveEmbeddingContext? {
        val workspaceConfig: WorkspaceConfig = session.configStore.load(session.unlocked).snapshot?.payload ?: return null
        val embedding = workspaceConfig.preferences.embedding
        if (!embedding.enabled) return null
        val connectionId = embedding.connectionId?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val modelId = embedding.modelId?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val connection = workspaceConfig.connections.firstOrNull { it.connectionId == connectionId } ?: return null
        val apiKey = apiKeyStore.resolveForRequest(session.workspaceId, connection)
        if (connection.authMode != AiAuthMode.NONE && apiKey.isNullOrBlank()) return null
        val fingerprint = "$connectionId::$modelId::${embedding.dimensions ?: 0}"
        return ActiveEmbeddingContext(
            config = embedding,
            connection = connection,
            apiKey = apiKey,
            modelFingerprint = fingerprint,
        )
    }

    /**
     * 规范化并有界截断用于生成笔记聚合语义向量的标题与正文文本。
     *
     * @param title 笔记标题。
     * @param bodyText 笔记块拼接后的纯文本正文。
     * @return 适合送入 Embedding 模型的紧凑纯文本。
     */
    private fun buildEmbeddableNoteText(title: String, bodyText: String): String {
        val cleanTitle = title.trim()
        val cleanBody = bodyText.replace(Regex("\\s+"), " ").trim()
        val combined = listOf(cleanTitle, cleanBody).filter(String::isNotEmpty).joinToString("\n")
        return if (combined.length <= MAX_EMBED_CHARS) combined else combined.take(MAX_EMBED_CHARS)
    }

    /** 计算 UTF-8 文本的十六进制 SHA-256 摘要，用于增量变更检测。 */
    private fun sha256Hex(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.encodeToByteArray())
        .joinToString("") { byte -> (byte.toInt() and 0xFF).toString(16).padStart(2, '0') }

    /** 描述已解析就绪的 Embedding 调用上下文。 */
    private data class ActiveEmbeddingContext(
        /** 工作区 Embedding 偏好配置。 */
        val config: AiEmbeddingConfig,
        /** 绑定的 Provider 连接。 */
        val connection: AiProviderConnection,
        /** 按需解析的内存态 API Key（免密模式为空）。 */
        val apiKey: String?,
        /** 用于隔离不同模型与维度的稳定指纹。 */
        val modelFingerprint: String,
    )

    /** 描述单篇待计算向量的 `ALLOW` 笔记条目。 */
    private data class PendingVectorItem(
        /** 笔记稳定 ID。 */
        val noteId: ObjectId,
        /** 规范化可向量化纯文本。 */
        val text: String,
        /** 对应原文的 SHA-256 哈希。 */
        val contentHash: String,
    )

    companion object {
        /** 笔记级聚合向量使用的固定哨兵 Block ID。 */
        internal val NOTE_VECTOR_BLOCK_ID: BlockId = BlockId("__note__")

        /** 单次批量调用 Embedding API 的最大文本条数。 */
        private const val EMBED_BATCH_SIZE: Int = 16

        /** 单篇笔记送入 Embedding 模型的最大字符数。 */
        private const val MAX_EMBED_CHARS: Int = 6_000

        /** 单次语义近邻召回的最大候选条数。 */
        private const val MAX_VECTOR_CANDIDATES: Int = 20
    }
}

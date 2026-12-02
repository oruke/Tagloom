package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.index.MemoryAccessStat
import com.oruke.tagloom.core.index.NoteBlockVectorRecord
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.WorkspaceId
import com.oruke.tagloom.core.vector.VectorSearchHit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.withLock

/**
 * 封装工作区级语义向量检索挂钩；当工作区未配置或未启用 Embedding 模型时安全返回空列表，无缝回退增强 FTS5。
 */
internal fun interface SemanticVectorSearchDelegate {
    /**
     * 将自然语言查询编码为向量并在本地加密 SQLite 向量派生表中召回候选段落。
     *
     * @param session 当前已解锁工作区会话。
     * @param queryText 查询自然语言文本。
     * @param allowedNoteIds 可选笔记范围白名单。
     * @return 按余弦相似度降序排列的命中列表。
     */
    suspend fun search(
        session: DesktopWorkspaceSession,
        queryText: String,
        allowedNoteIds: Set<ObjectId>?,
    ): List<VectorSearchHit>
}

/**
 * 按工作区稳定 ID 隔离管理的语义向量召回注册表（避免隔离集成测试与多工作区互相污染）。
 */
internal object DesktopSemanticVectorRegistry {
    /** 按 `workspaceId.value` 绑定的语义向量服务映射。 */
    private val delegatesByWorkspace = ConcurrentHashMap<String, SemanticVectorSearchDelegate>()

    /** 可选全局兜底委托（仅供显式注入）。 */
    @Volatile
    var delegate: SemanticVectorSearchDelegate? = null

    /**
     * 为指定已解锁工作区注册语义向量检索委托。
     *
     * @param workspaceId 工作区稳定 ID。
     * @param service 对应网关装配的语义向量服务。
     */
    fun register(workspaceId: WorkspaceId, service: SemanticVectorSearchDelegate) {
        delegatesByWorkspace[workspaceId.value] = service
    }

    /**
     * 在工作区锁定时移除对应语义向量检索委托。
     *
     * @param workspaceId 工作区稳定 ID。
     */
    fun unregister(workspaceId: WorkspaceId) {
        delegatesByWorkspace.remove(workspaceId.value)
    }

    /**
     * 解析当前工作区适用的语义向量检索委托。
     *
     * @param workspaceId 目标工作区 ID。
     * @return 对应委托；未注册时回退至全局委托或为空。
     */
    fun resolve(workspaceId: WorkspaceId): SemanticVectorSearchDelegate? =
        delegatesByWorkspace[workspaceId.value] ?: delegate
}

/**
 * 在当前会话上尝试执行语义向量召回；任何未配置、离线或外部端点故障均安全降级返回空列表，不阻断记忆召回。
 *
 * @param queryText 查询文本。
 * @param allowedNoteIds 可选笔记白名单。
 * @return 语义向量命中列表；未启用或失败时为空。
 */
internal suspend fun DesktopWorkspaceSession.searchSemanticVectorsOrEmpty(
    queryText: String,
    allowedNoteIds: Set<ObjectId>? = null,
): List<VectorSearchHit> {
    val active = DesktopSemanticVectorRegistry.resolve(workspaceId) ?: return emptyList()
    if (queryText.isBlank()) return emptyList()
    return runCatching { active.search(this, queryText, allowedNoteIds) }.getOrDefault(emptyList())
}

/**
 * 在会话互斥锁内记录一批记忆的派生命中统计（不触发权威快照提交）。
 *
 * @param noteIds 命中的记忆 ID 列表。
 * @param accessedAt UTC ISO-8601 访问时间。
 */
internal suspend fun DesktopWorkspaceSession.recordMemoryAccess(
    noteIds: List<ObjectId>,
    accessedAt: String,
) = sessionMutex.withLock {
    requireOpen()
    projection.index.recordMemoryAccess(noteIds, accessedAt)
}

/**
 * 在会话互斥锁内批量读取记忆的本地派生命中统计。
 *
 * @param noteIds 待查询记忆 ID 集合。
 * @return 按记忆 ID 索引的访问统计。
 */
internal suspend fun DesktopWorkspaceSession.readMemoryAccessStats(
    noteIds: Set<ObjectId>,
): Map<ObjectId, MemoryAccessStat> = sessionMutex.withLock {
    requireOpen()
    projection.index.readMemoryAccessStats(noteIds)
}

/**
 * 在会话互斥锁内写入或替换单篇 `ALLOW` 笔记的派生语义向量记录。
 *
 * @param noteId 目标笔记 ID。
 * @param modelFingerprint Embedding 模型指纹。
 * @param vectors 向量记录列表。
 */
internal suspend fun DesktopWorkspaceSession.upsertNoteVectors(
    noteId: ObjectId,
    modelFingerprint: String,
    vectors: List<NoteBlockVectorRecord>,
) = sessionMutex.withLock {
    requireOpen()
    projection.index.upsertNoteVectors(noteId, modelFingerprint, vectors)
}

/**
 * 在会话互斥锁内删除指定笔记的全部派生语义向量。
 *
 * @param noteId 目标笔记 ID。
 */
internal suspend fun DesktopWorkspaceSession.removeNoteVectors(noteId: ObjectId) = sessionMutex.withLock {
    requireOpen()
    projection.index.removeNoteVectors(noteId)
}

/**
 * 在会话互斥锁内读取指定笔记在当前模型指纹下已存在的块内容哈希映射。
 *
 * @param noteId 目标笔记 ID。
 * @param modelFingerprint 模型指纹。
 * @return `BlockId -> contentHash` 映射。
 */
internal suspend fun DesktopWorkspaceSession.readNoteVectorHashes(
    noteId: ObjectId,
    modelFingerprint: String,
): Map<BlockId, String> = sessionMutex.withLock {
    requireOpen()
    projection.index.readNoteVectorHashes(noteId, modelFingerprint)
}

/**
 * 在会话互斥锁内清理非当前激活模型指纹的陈旧向量记录。
 *
 * @param activeModelFingerprint 当前激活模型指纹；为空时清空全部向量。
 */
internal suspend fun DesktopWorkspaceSession.pruneVectorsForModel(activeModelFingerprint: String?) = sessionMutex.withLock {
    requireOpen()
    projection.index.pruneVectorsForModel(activeModelFingerprint)
}

/**
 * 在会话互斥锁内执行加密 SQLite 派生向量的余弦相似度近邻召回。
 *
 * @param queryVector 查询向量。
 * @param modelFingerprint 模型指纹。
 * @param limit 返回数量上限。
 * @param allowedNoteIds 可选笔记范围白名单。
 * @param allowedAiPolicies 允许参与语义召回的 AI 策略集合。
 * @return 按余弦相似度降序排列的候选命中。
 */
internal suspend fun DesktopWorkspaceSession.searchVectors(
    queryVector: FloatArray,
    modelFingerprint: String,
    limit: Int = 20,
    allowedNoteIds: Set<ObjectId>? = null,
    allowedAiPolicies: Set<AiAccessPolicy>? = setOf(AiAccessPolicy.ALLOW),
): List<VectorSearchHit> = sessionMutex.withLock {
    requireOpen()
    projection.index.searchVectors(queryVector, modelFingerprint, limit, allowedNoteIds, allowedAiPolicies)
}

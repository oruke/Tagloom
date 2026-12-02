package com.oruke.tagloom.core.index

import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.vector.VectorSearchHit
import kotlinx.serialization.Serializable

/**
 * 描述存储在可重建加密 SQLite 派生索引中的单条 Block 语义向量记录。
 */
@Serializable
data class NoteBlockVectorRecord(
    /** 所属笔记 ID。 */
    val noteId: ObjectId,
    /** 对应段落 Block ID（整篇聚合向量可使用固定哨兵 ID）。 */
    val blockId: BlockId,
    /** 原文摘要哈希，用于增量跳过未变动内容的重复向量化。 */
    val contentHash: String,
    /** 规范化浮点向量数组。 */
    val vector: FloatArray,
    /** 写入向量时的 UTC 时间戳。 */
    val updatedAt: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NoteBlockVectorRecord) return false
        return noteId == other.noteId &&
            blockId == other.blockId &&
            contentHash == other.contentHash &&
            vector.contentEquals(other.vector) &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = noteId.hashCode()
        result = 31 * result + blockId.hashCode()
        result = 31 * result + contentHash.hashCode()
        result = 31 * result + vector.contentHashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}

/**
 * 描述可重建派生索引中记录的一条记忆命中统计。
 */
@Serializable
data class MemoryAccessStat(
    /** 记忆笔记 ID。 */
    val noteId: ObjectId,
    /** 累计召回命中次数。 */
    val accessCount: Long,
    /** 最近一次命中时间（UTC ISO-8601）。 */
    val lastAccessedAt: String,
)

/**
 * 定义可删除、可从已确认快照重建的本地搜索索引边界。
 *
 * 实现不得参与权威快照提交；索引失败只能降级搜索能力，不能回滚已经确认的业务事务。
 */
interface SearchIndexPort {
    /**
     * 原子替换一篇笔记的全部全文、标签、属性和出链索引。
     *
     * @param document 从已确认快照投影的完整文档；tombstone 会删除旧索引。
     */
    suspend fun replace(document: NoteIndexDocument)

    /**
     * 从派生索引移除一篇笔记。
     *
     * @param noteId 待移除的权威 Note 标识。
     */
    suspend fun remove(noteId: ObjectId)

    /**
     * 执行全文、标签和属性组合查询。
     *
     * @param query 已校验的组合查询。
     * @return 按全文相关度或更新时间排序的命中列表。
     */
    suspend fun search(query: SearchIndexQuery): List<SearchIndexHit>

    /**
     * 统计在相同文本、标签、属性与 `allowedNoteIds` 条件下，因不满足 [SearchIndexQuery.allowedAiPolicies] 而被分页前排除的笔记篇数。
     *
     * @param query 包含 `allowedAiPolicies` 约束的查询。
     * @return 被策略保护排除的命中篇数。
     */
    suspend fun countExcludedByPolicy(query: SearchIndexQuery): Int = 0

    /**
     * 查询指向目标 Note 或指定 Block 的反向链接。
     *
     * @param targetNoteId 目标 Note。
     * @param targetBlockId 可选目标 Block；为空时返回指向整篇 Note 与其任意 Block 的链接。
     * @param allowedAiPolicies 来源笔记允许的 AI 访问策略集合；为空表示人类持有者查看全部反向链接。
     * @return 稳定排序的反向链接列表。
     */
    suspend fun backlinks(
        targetNoteId: ObjectId,
        targetBlockId: BlockId? = null,
        allowedAiPolicies: Set<AiAccessPolicy>? = null,
    ): List<BacklinkIndexHit>

    /**
     * 在单个数据库事务中从零重建派生索引。
     *
     * 取消或异常必须回滚整个事务，保留重建前的完整索引和 checkpoint。
     *
     * @param documents 当前已确认 Note 快照投影出的文档。
     * @param checkpoint 重建成功后写入的新权威边界。
     * @param onProgress 每完成一篇文档后的进度回调。
     */
    suspend fun rebuild(
        documents: List<NoteIndexDocument>,
        checkpoint: SearchIndexCheckpoint,
        onProgress: (SearchIndexRebuildProgress) -> Unit = {},
    )

    /**
     * 读取索引当前覆盖的权威边界。
     *
     * @return 尚未完整重建时返回空，否则返回最后一次成功 checkpoint。
     */
    suspend fun readCheckpoint(): SearchIndexCheckpoint?

    /**
     * 删除全部派生数据和 checkpoint，但保留数据库结构。
     */
    suspend fun clear()

    /**
     * 在本地可重建派生表中记录记忆召回命中时间与次数，绝不触发权威 Note 快照或 Change 写入。
     *
     * @param noteIds 本次命中的记忆笔记 ID 列表。
     * @param accessedAt 本次命中 UTC 时间戳。
     */
    suspend fun recordMemoryAccess(
        noteIds: List<ObjectId>,
        accessedAt: String,
    ) {}

    /**
     * 批量读取指定记忆的本地派生命中统计。
     *
     * @param noteIds 待查询记忆 ID 集合。
     * @return 按笔记 ID 映射的命中统计。
     */
    suspend fun readMemoryAccessStats(noteIds: Set<ObjectId>): Map<ObjectId, MemoryAccessStat> = emptyMap()

    /**
     * 为有效 `AiAccessPolicy == ALLOW` 的笔记原子替换其派生语义向量记录。
     *
     * @param noteId 目标笔记 ID。
     * @param modelFingerprint 当前激活的 Embedding 模型指纹。
     * @param vectors 该笔记对应的向量记录列表。
     */
    suspend fun upsertNoteVectors(
        noteId: ObjectId,
        modelFingerprint: String,
        vectors: List<NoteBlockVectorRecord>,
    ) {}

    /**
     * 移除指定笔记的所有派生语义向量（笔记删除或 `AiAccessPolicy` 收紧为 `REFERENCE_ONLY`/`LOCKED` 时必须立即调用）。
     *
     * @param noteId 待清理笔记 ID。
     */
    suspend fun removeNoteVectors(noteId: ObjectId) {}

    /**
     * 读取指定笔记在特定模型指纹下已缓存的 `(blockId -> contentHash)`，用于增量跳过未改动段落。
     *
     * @param noteId 目标笔记 ID。
     * @param modelFingerprint 当前激活模型指纹。
     * @return 已存在向量的内容哈希映射。
     */
    suspend fun readNoteVectorHashes(
        noteId: ObjectId,
        modelFingerprint: String,
    ): Map<BlockId, String> = emptyMap()

    /**
     * 清理不属于当前模型指纹的旧向量记录，避免不同维度/空间的向量混用。
     *
     * @param activeModelFingerprint 当前激活模型指纹；为空时清空全部向量。
     */
    suspend fun pruneVectorsForModel(activeModelFingerprint: String?) {}

    /**
     * 在分页前遵守 `allowedNoteIds` 与 `allowedAiPolicies` 门禁的前提下执行本地加密向量余弦相似度召回。
     *
     * @param queryVector 查询语句的嵌入向量。
     * @param modelFingerprint 当前激活模型指纹。
     * @param limit 最大返回 Block 命中数。
     * @param allowedNoteIds 可选笔记白名单。
     * @param allowedAiPolicies 可选 AI 访问策略白名单（Agent 召回必须限定为 `ALLOW`）。
     * @return 按余弦相似度降序排列的命中列表。
     */
    suspend fun searchVectors(
        queryVector: FloatArray,
        modelFingerprint: String,
        limit: Int = 50,
        allowedNoteIds: Set<ObjectId>? = null,
        allowedAiPolicies: Set<AiAccessPolicy>? = setOf(AiAccessPolicy.ALLOW),
    ): List<VectorSearchHit> = emptyList()

    /**
     * 关闭底层索引连接并销毁适配器持有的会话密钥。
     *
     * 关闭后所有业务操作必须稳定失败，直到工作区重新解锁并创建新实例。
     */
    suspend fun close()
}

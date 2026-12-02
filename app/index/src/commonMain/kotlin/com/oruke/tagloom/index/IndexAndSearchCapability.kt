package com.oruke.tagloom.index

import com.oruke.tagloom.core.index.BacklinkIndexHit
import com.oruke.tagloom.core.index.MemoryAccessStat
import com.oruke.tagloom.core.index.NoteBlockVectorRecord
import com.oruke.tagloom.core.index.NoteIndexDocument
import com.oruke.tagloom.core.index.SearchIndexCheckpoint
import com.oruke.tagloom.core.index.SearchIndexHit
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.index.SearchIndexRebuildProgress
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.vector.VectorSearchHit

/**
 * 定义可删除、可从已确认快照重建的跨平台索引能力。
 *
 * 索引永远是派生状态；实现失败不得回滚已经确认的权威快照。
 */
interface IndexEngine {
    /**
     * 原子替换一篇 Note 的全部派生索引内容。
     *
     * @param document 从已确认快照生成的完整文档；tombstone 应移除旧投影。
     */
    suspend fun replace(document: NoteIndexDocument)

    /**
     * 从派生索引移除一篇 Note。
     *
     * @param noteId 待移除的权威 Note ID。
     */
    suspend fun remove(noteId: ObjectId)

    /**
     * 从权威快照集合重建整个索引。
     *
     * @param documents 当前确认点的 Note 文档。
     * @param checkpoint 重建完成后要记录的权威边界。
     * @param onProgress 每完成一个文档后的进度回调。
     */
    suspend fun rebuild(
        documents: List<NoteIndexDocument>,
        checkpoint: SearchIndexCheckpoint,
        onProgress: (SearchIndexRebuildProgress) -> Unit = {},
    )

    /**
     * 读取索引覆盖的权威边界。
     *
     * @return 尚未完整重建时为空。
     */
    suspend fun readCheckpoint(): SearchIndexCheckpoint?

    /**
     * 删除全部派生索引数据，但保留实现所需的结构。
     */
    suspend fun clear()

    /**
     * 关闭索引并销毁其持有的会话材料。
     */
    suspend fun close()
}

/**
 * 定义全文、标签、属性和双链查询能力，与具体数据库或搜索库无关。
 */
interface SearchEngine {
    /**
     * 执行已校验的组合查询。
     *
     * @param query 平台无关的全文、标签、属性过滤条件。
     * @return 按实现约定稳定排序的命中列表。
     */
    suspend fun search(query: SearchIndexQuery): List<SearchIndexHit>

    /**
     * 统计在相同查询条件下因不满足 `allowedAiPolicies` 而在分页前被排除的笔记篇数。
     *
     * @param query 包含 `allowedAiPolicies` 约束的查询。
     * @return 被策略保护排除的命中篇数。
     */
    suspend fun countExcludedByPolicy(query: SearchIndexQuery): Int = 0

    /**
     * 查询指向目标 Note 或 Block 的反向链接。
     *
     * @param targetNoteId 目标 Note ID。
     * @param targetBlockId 可选目标 Block ID；为空时查询整篇 Note。
     * @param allowedAiPolicies 来源笔记允许的 AI 访问策略集合；为空表示人类持有者查看全部反向链接。
     * @return 稳定排序的反向链接。
     */
    suspend fun backlinks(
        targetNoteId: ObjectId,
        targetBlockId: BlockId? = null,
        allowedAiPolicies: Set<AiAccessPolicy>? = null,
    ): List<BacklinkIndexHit>

    /** 在派生表中记录记忆命中时间与次数，绝不触发权威快照变更。 */
    suspend fun recordMemoryAccess(noteIds: List<ObjectId>, accessedAt: String) {}

    /** 批量读取记忆本地派生命中统计。 */
    suspend fun readMemoryAccessStats(noteIds: Set<ObjectId>): Map<ObjectId, MemoryAccessStat> = emptyMap()

    /** 原子写入或替换单篇 `ALLOW` 笔记的派生语义向量记录。 */
    suspend fun upsertNoteVectors(noteId: ObjectId, modelFingerprint: String, vectors: List<NoteBlockVectorRecord>) {}

    /** 清除指定笔记的全部派生语义向量。 */
    suspend fun removeNoteVectors(noteId: ObjectId) {}

    /** 读取指定笔记在当前模型指纹下已存在的块内容哈希映射。 */
    suspend fun readNoteVectorHashes(noteId: ObjectId, modelFingerprint: String): Map<BlockId, String> = emptyMap()

    /** 清理非当前激活模型指纹的旧向量记录。 */
    suspend fun pruneVectorsForModel(activeModelFingerprint: String?) {}

    /** 在本地加密 SQLite 派生向量表中按余弦相似度召回候选段落。 */
    suspend fun searchVectors(
        queryVector: FloatArray,
        modelFingerprint: String,
        limit: Int = 50,
        allowedNoteIds: Set<ObjectId>? = null,
        allowedAiPolicies: Set<AiAccessPolicy>? = setOf(AiAccessPolicy.ALLOW),
    ): List<VectorSearchHit> = emptyList()

    /**
     * 关闭搜索会话并销毁其持有的会话材料。
     */
    suspend fun close()
}

/**
 * 创建当前宿主的派生索引能力。
 *
 * @return 当前宿主的索引实现。
 */
expect fun createIndexEngine(): IndexEngine

/**
 * 创建当前宿主的查询能力。
 *
 * @return 当前宿主的搜索实现。
 */
expect fun createSearchEngine(): SearchEngine

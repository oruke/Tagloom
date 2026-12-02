package com.oruke.tagloom.daemon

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
import com.oruke.tagloom.index.IndexEngine
import com.oruke.tagloom.index.SearchEngine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * 桌面 GUI 瘦客户端使用的 [IndexEngine] 与 [SearchEngine] 实现，将查询与派生索引维护请求转发给唯一 `tagloom-daemon`。
 *
 * 客户端进程本身不打开本地 SQLCipher 文件，从而消除多进程锁竞争并保证索引始终由 Daemon 统一维护。
 */
class DaemonIndexAndSearchEngine(
    /** 与本机 `tagloom-daemon` 通讯的 owner 回环 HTTP 客户端。 */
    private val client: DaemonRpcHttpClient,
) : IndexEngine, SearchEngine {
    override suspend fun replace(document: NoteIndexDocument) {
        client.callUnit("index.replace", document, NoteIndexDocument.serializer())
    }

    override suspend fun remove(noteId: ObjectId) {
        client.callUnit("index.remove", DaemonObjectIdRequest(noteId), DaemonObjectIdRequest.serializer())
    }

    override suspend fun rebuild(
        documents: List<NoteIndexDocument>,
        checkpoint: SearchIndexCheckpoint,
        onProgress: (SearchIndexRebuildProgress) -> Unit,
    ) {
        client.callUnit(
            op = "index.rebuild",
            request = DaemonIndexRebuildRequest(documents = documents, checkpoint = checkpoint),
            reqSerializer = DaemonIndexRebuildRequest.serializer(),
        )
        onProgress(SearchIndexRebuildProgress(documents.size, documents.size))
    }

    override suspend fun readCheckpoint(): SearchIndexCheckpoint? = client.call(
        op = "index.readCheckpoint",
        resSerializer = DaemonNullableWrapper.serializer(SearchIndexCheckpoint.serializer()),
    ).value

    override suspend fun clear() {
        client.callUnit("index.clear")
    }

    override suspend fun close() {
        client.callUnit("index.close")
    }

    override suspend fun search(query: SearchIndexQuery): List<SearchIndexHit> = client.call(
        op = "search.search",
        request = query,
        reqSerializer = SearchIndexQuery.serializer(),
        resSerializer = ListSerializer(SearchIndexHit.serializer()),
    )

    override suspend fun countExcludedByPolicy(query: SearchIndexQuery): Int = client.call(
        op = "search.countExcludedByPolicy",
        request = query,
        reqSerializer = SearchIndexQuery.serializer(),
        resSerializer = DaemonNullableWrapper.serializer(Int.serializer()),
    ).value ?: 0

    override suspend fun backlinks(
        targetNoteId: ObjectId,
        targetBlockId: BlockId?,
        allowedAiPolicies: Set<AiAccessPolicy>?,
    ): List<BacklinkIndexHit> = client.call(
        op = "search.backlinks",
        request = DaemonBacklinksRequest(targetNoteId, targetBlockId, allowedAiPolicies),
        reqSerializer = DaemonBacklinksRequest.serializer(),
        resSerializer = ListSerializer(BacklinkIndexHit.serializer()),
    )

    override suspend fun recordMemoryAccess(noteIds: List<ObjectId>, accessedAt: String) {
        if (noteIds.isEmpty()) return
        client.callUnit(
            op = "search.recordMemoryAccess",
            request = DaemonRecordMemoryAccessRequest(noteIds, accessedAt),
            reqSerializer = DaemonRecordMemoryAccessRequest.serializer(),
        )
    }

    override suspend fun readMemoryAccessStats(noteIds: Set<ObjectId>): Map<ObjectId, MemoryAccessStat> {
        if (noteIds.isEmpty()) return emptyMap()
        val response = client.call(
            op = "search.readMemoryAccessStats",
            request = DaemonReadMemoryAccessStatsRequest(noteIds),
            reqSerializer = DaemonReadMemoryAccessStatsRequest.serializer(),
            resSerializer = DaemonReadMemoryAccessStatsResponse.serializer(),
        )
        return response.stats.mapKeys { (key, _) -> ObjectId(key) }
    }

    override suspend fun upsertNoteVectors(
        noteId: ObjectId,
        modelFingerprint: String,
        vectors: List<NoteBlockVectorRecord>,
    ) {
        client.callUnit(
            op = "search.upsertNoteVectors",
            request = DaemonUpsertNoteVectorsRequest(noteId, modelFingerprint, vectors),
            reqSerializer = DaemonUpsertNoteVectorsRequest.serializer(),
        )
    }

    override suspend fun removeNoteVectors(noteId: ObjectId) {
        client.callUnit("search.removeNoteVectors", DaemonObjectIdRequest(noteId), DaemonObjectIdRequest.serializer())
    }

    override suspend fun readNoteVectorHashes(
        noteId: ObjectId,
        modelFingerprint: String,
    ): Map<BlockId, String> {
        val raw = client.call(
            op = "search.readNoteVectorHashes",
            request = DaemonReadVectorHashesRequest(noteId, modelFingerprint),
            reqSerializer = DaemonReadVectorHashesRequest.serializer(),
            resSerializer = MapSerializer(String.serializer(), String.serializer()),
        )
        return raw.mapKeys { (key, _) -> BlockId(key) }
    }

    override suspend fun pruneVectorsForModel(activeModelFingerprint: String?) {
        client.callUnit(
            op = "search.pruneVectorsForModel",
            request = DaemonNullableWrapper(activeModelFingerprint),
            reqSerializer = DaemonNullableWrapper.serializer(String.serializer()),
        )
    }

    override suspend fun searchVectors(
        queryVector: FloatArray,
        modelFingerprint: String,
        limit: Int,
        allowedNoteIds: Set<ObjectId>?,
        allowedAiPolicies: Set<AiAccessPolicy>?,
    ): List<VectorSearchHit> = client.call(
        op = "search.searchVectors",
        request = DaemonSearchVectorsRequest(
            queryVector = queryVector.toList(),
            modelFingerprint = modelFingerprint,
            limit = limit,
            allowedAiPolicies = allowedAiPolicies,
            allowedNoteIds = allowedNoteIds,
        ),
        reqSerializer = DaemonSearchVectorsRequest.serializer(),
        resSerializer = ListSerializer(VectorSearchHit.serializer()),
    )
}

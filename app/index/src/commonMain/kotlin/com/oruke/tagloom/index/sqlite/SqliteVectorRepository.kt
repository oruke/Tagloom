package com.oruke.tagloom.index.sqlite

import com.oruke.tagloom.core.index.MemoryAccessStat
import com.oruke.tagloom.core.index.NoteBlockVectorRecord
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.vector.VectorSearchHit
import kotlin.math.sqrt

/**
 * 描述 `note_vectors` 表中的原始持久化行，用于 `ALLOW` 笔记在原位替换索引时安全保活未变块的派生向量。
 */
internal data class RawNoteVectorRow(
    /** 对应段落或聚合哨兵 Block ID。 */
    val blockId: String,
    /** 产生向量的 Embedding 模型指纹。 */
    val modelFingerprint: String,
    /** 原文摘要哈希。 */
    val contentHash: String,
    /** 向量维度。 */
    val dimensions: Int,
    /** Base64 编码的 IEEE-754 小端序浮点向量。 */
    val vectorData: String,
    /** 写入 UTC 时间戳。 */
    val updatedAt: String,
)

/**
 * 封装加密 SQLite 中可删重建的语义向量表（`note_vectors`）与记忆命中热度表（`memory_access_stats`）存取与余弦相似度检索。
 *
 * 严格遵循跨平台 `commonMain` 边界，不依赖 JVM/Android 专有类库；在写入与检索两层均强制执行
 * `AiAccessPolicy` 隔离，绝不为非 `ALLOW` 笔记持久化或召回任何向量。
 */
internal class SqliteVectorRepository(
    /** 外层已串行化访问的加密 SQL 会话。 */
    private val connection: SqliteDriver,
) {
    /**
     * 在外层事务中累加一批记忆的本地命中次数并更新最近命中时间（忽略已删除或未入库的 ID）。
     *
     * @param noteIds 本次召回命中的笔记 ID 列表。
     * @param accessedAt 本次访问 UTC ISO-8601 时间戳。
     */
    fun recordMemoryAccess(noteIds: List<ObjectId>, accessedAt: String) {
        if (noteIds.isEmpty()) return
        val distinctIds = noteIds.map(ObjectId::value).distinct()
        for (noteId in distinctIds) {
            val exists = connection.query(
                "SELECT 1 AS ok FROM note_documents WHERE note_id = ?",
                listOf(noteId),
            ) { rows -> rows.next() }
            if (!exists) continue
            connection.execute(
                """
                INSERT INTO memory_access_stats(note_id, access_count, last_accessed_at)
                VALUES(?, 1, ?)
                ON CONFLICT(note_id) DO UPDATE SET
                    access_count = memory_access_stats.access_count + 1,
                    last_accessed_at = excluded.last_accessed_at
                """.trimIndent(),
                listOf(noteId, accessedAt),
            )
        }
    }

    /**
     * 批量读取指定笔记的本地派生命中统计。
     *
     * @param noteIds 待查询笔记 ID 集合。
     * @return 按 [ObjectId] 索引的访问统计映射。
     */
    fun readMemoryAccessStats(noteIds: Set<ObjectId>): Map<ObjectId, MemoryAccessStat> {
        if (noteIds.isEmpty()) return emptyMap()
        val ids = noteIds.map(ObjectId::value).sorted()
        val placeholders = ids.joinToString(",") { "?" }
        return connection.query(
            "SELECT note_id, access_count, last_accessed_at FROM memory_access_stats WHERE note_id IN ($placeholders)",
            ids,
        ) { rows ->
            buildMap {
                while (rows.next()) {
                    val id = ObjectId(requireNotNull(rows.text("note_id")))
                    val count = rows.number("access_count").toLong()
                    val lastAt = rows.text("last_accessed_at").orEmpty()
                    put(id, MemoryAccessStat(noteId = id, accessCount = count, lastAccessedAt = lastAt))
                }
            }
        }
    }

    /**
     * 读取当前索引中所有记忆的本地访问热度记录，供主表重建时无损保留。
     *
     * @return 按笔记 ID 索引的全部访问统计映射。
     */
    fun readAllMemoryAccessStats(): Map<ObjectId, MemoryAccessStat> = connection.query(
        "SELECT note_id, access_count, last_accessed_at FROM memory_access_stats",
    ) { rows ->
        buildMap {
            while (rows.next()) {
                val id = ObjectId(requireNotNull(rows.text("note_id")))
                val count = rows.number("access_count").toLong()
                val lastAt = rows.text("last_accessed_at").orEmpty()
                put(id, MemoryAccessStat(noteId = id, accessCount = count, lastAccessedAt = lastAt))
            }
        }
    }

    /**
     * 读取当前索引中全部原始向量行，供主表重建时仅为仍处于 `ALLOW` 策略的笔记保活未变向量。
     *
     * @return 按笔记 ID 分组的原始向量行映射。
     */
    fun readAllRawVectors(): Map<ObjectId, List<RawNoteVectorRow>> = connection.query(
        """
        SELECT note_id, block_id, model_fingerprint, content_hash, dimensions, vector_data, updated_at
        FROM note_vectors
        """.trimIndent(),
    ) { rows ->
        val grouped = linkedMapOf<ObjectId, MutableList<RawNoteVectorRow>>()
        while (rows.next()) {
            val id = ObjectId(requireNotNull(rows.text("note_id")))
            grouped.getOrPut(id) { mutableListOf() }.add(
                RawNoteVectorRow(
                    blockId = requireNotNull(rows.text("block_id")),
                    modelFingerprint = requireNotNull(rows.text("model_fingerprint")),
                    contentHash = requireNotNull(rows.text("content_hash")),
                    dimensions = rows.number("dimensions").toInt(),
                    vectorData = requireNotNull(rows.text("vector_data")),
                    updatedAt = requireNotNull(rows.text("updated_at")),
                ),
            )
        }
        grouped
    }

    /**
     * 恢复单篇笔记在索引原位重建前的访问热度记录。
     *
     * @param stat 此前暂存的统计记录。
     */
    fun restoreMemoryAccessStat(stat: MemoryAccessStat) {
        connection.execute(
            """
            INSERT OR REPLACE INTO memory_access_stats(note_id, access_count, last_accessed_at)
            VALUES(?, ?, ?)
            """.trimIndent(),
            listOf(stat.noteId.value, stat.accessCount, stat.lastAccessedAt),
        )
    }

    /**
     * 读取单篇笔记当前全部原始向量行，用于 `ALLOW` 笔记刷新主文档行时保留未变更向量。
     *
     * @param noteId 目标笔记 ID。
     * @return 原始向量行列表。
     */
    fun readRawVectors(noteId: ObjectId): List<RawNoteVectorRow> = connection.query(
        """
        SELECT block_id, model_fingerprint, content_hash, dimensions, vector_data, updated_at
        FROM note_vectors WHERE note_id = ?
        """.trimIndent(),
        listOf(noteId.value),
    ) { rows ->
        buildList {
            while (rows.next()) {
                add(
                    RawNoteVectorRow(
                        blockId = requireNotNull(rows.text("block_id")),
                        modelFingerprint = requireNotNull(rows.text("model_fingerprint")),
                        contentHash = requireNotNull(rows.text("content_hash")),
                        dimensions = rows.number("dimensions").toInt(),
                        vectorData = requireNotNull(rows.text("vector_data")),
                        updatedAt = requireNotNull(rows.text("updated_at")),
                    ),
                )
            }
        }
    }

    /**
     * 将先前暂存的原始向量行重新写回（仅允许在目标笔记策略确认为 `ALLOW` 时调用）。
     *
     * @param noteId 目标笔记 ID。
     * @param rows 待恢复的原始向量行列表。
     */
    fun restoreRawVectors(noteId: ObjectId, rows: List<RawNoteVectorRow>) {
        for (row in rows) {
            connection.execute(
                """
                INSERT OR REPLACE INTO note_vectors(
                    note_id, block_id, model_fingerprint, content_hash, dimensions, vector_data, updated_at
                ) VALUES(?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                listOf(
                    noteId.value,
                    row.blockId,
                    row.modelFingerprint,
                    row.contentHash,
                    row.dimensions,
                    row.vectorData,
                    row.updatedAt,
                ),
            )
        }
    }

    /**
     * 原子写入或替换单篇笔记在指定 Embedding 模型指纹下的全部派生向量。
     *
     * 写入前强制复核 `note_documents.ai_access_policy`：仅当笔记存在且策略为 `ALLOW` 时落盘，
     * 否则立刻清空该笔记可能残留的全部向量记录。
     *
     * @param noteId 目标笔记 ID。
     * @param modelFingerprint 当前激活 Embedding 模型指纹。
     * @param vectors 新生成的向量记录集合。
     */
    fun upsertNoteVectors(
        noteId: ObjectId,
        modelFingerprint: String,
        vectors: List<NoteBlockVectorRecord>,
    ) {
        val policy = connection.query(
            "SELECT ai_access_policy FROM note_documents WHERE note_id = ?",
            listOf(noteId.value),
        ) { rows ->
            if (rows.next()) rows.text("ai_access_policy") else null
        }
        if (policy != AiAccessPolicy.ALLOW.name) {
            removeNoteVectors(noteId)
            return
        }
        connection.execute(
            "DELETE FROM note_vectors WHERE note_id = ? AND model_fingerprint = ?",
            listOf(noteId.value, modelFingerprint),
        )
        for (record in vectors) {
            if (record.vector.isEmpty() || record.vector.any { !it.isFinite() }) continue
            val encoded = encodeFloatArrayBase64(record.vector)
            connection.execute(
                """
                INSERT INTO note_vectors(
                    note_id, block_id, model_fingerprint, content_hash, dimensions, vector_data, updated_at
                ) VALUES(?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                listOf(
                    noteId.value,
                    record.blockId.value,
                    modelFingerprint,
                    record.contentHash,
                    record.vector.size,
                    encoded,
                    record.updatedAt,
                ),
            )
        }
    }

    /**
     * 删除指定笔记的全部派生向量。
     *
     * @param noteId 目标笔记 ID。
     */
    fun removeNoteVectors(noteId: ObjectId) {
        connection.execute("DELETE FROM note_vectors WHERE note_id = ?", listOf(noteId.value))
    }

    /**
     * 读取指定笔记在特定模型指纹下已存在的块内容哈希映射，用于增量跳过未变动内容。
     *
     * @param noteId 目标笔记 ID。
     * @param modelFingerprint 模型指纹。
     * @return `BlockId -> contentHash` 映射。
     */
    fun readNoteVectorHashes(noteId: ObjectId, modelFingerprint: String): Map<BlockId, String> = connection.query(
        "SELECT block_id, content_hash FROM note_vectors WHERE note_id = ? AND model_fingerprint = ?",
        listOf(noteId.value, modelFingerprint),
    ) { rows ->
        buildMap {
            while (rows.next()) {
                val blockId = BlockId(requireNotNull(rows.text("block_id")))
                val hash = requireNotNull(rows.text("content_hash"))
                put(blockId, hash)
            }
        }
    }

    /**
     * 清理不属于当前激活 Embedding 模型指纹的陈旧向量；当 [activeModelFingerprint] 为空时清空全部向量。
     *
     * @param activeModelFingerprint 当前激活模型指纹；为空时清空整张 `note_vectors` 表。
     */
    fun pruneVectorsForModel(activeModelFingerprint: String?) {
        if (activeModelFingerprint.isNullOrBlank()) {
            connection.execute("DELETE FROM note_vectors")
        } else {
            connection.execute(
                "DELETE FROM note_vectors WHERE model_fingerprint <> ?",
                listOf(activeModelFingerprint),
            )
        }
    }

    /**
     * 在本地加密 SQLite 派生向量表中执行策略预过滤与余弦相似度近邻检索。
     *
     * @param queryVector 查询向量。
     * @param modelFingerprint 当前激活模型指纹。
     * @param limit 最大返回条数。
     * @param allowedNoteIds 可选候选笔记白名单；空集合直接返回空。
     * @param allowedAiPolicies 允许参与语义召回的 AI 访问策略集合（默认仅允许 `ALLOW`）。
     * @return 按相似度降序、ID 稳定破平的 [VectorSearchHit] 列表。
     */
    fun searchVectors(
        queryVector: FloatArray,
        modelFingerprint: String,
        limit: Int,
        allowedNoteIds: Set<ObjectId>?,
        allowedAiPolicies: Set<AiAccessPolicy>?,
    ): List<VectorSearchHit> {
        if (queryVector.isEmpty() || limit <= 0 || modelFingerprint.isBlank()) return emptyList()
        if (allowedNoteIds != null && allowedNoteIds.isEmpty()) return emptyList()
        val effectivePolicies = (allowedAiPolicies ?: setOf(AiAccessPolicy.ALLOW)).map { it.name }.sorted()
        if (effectivePolicies.isEmpty()) return emptyList()

        val queryNorm = vectorNorm(queryVector)
        if (queryNorm <= 0.0) return emptyList()

        val conditions = mutableListOf("v.model_fingerprint = ?", "v.dimensions = ?")
        val params = mutableListOf<Any?>(modelFingerprint, queryVector.size)

        conditions += "d.ai_access_policy IN (${effectivePolicies.joinToString(",") { "?" }})"
        params.addAll(effectivePolicies)

        if (allowedNoteIds != null) {
            val sortedIds = allowedNoteIds.map(ObjectId::value).sorted()
            conditions += "v.note_id IN (${sortedIds.joinToString(",") { "?" }})"
            params.addAll(sortedIds)
        }

        val sql = """
            SELECT v.note_id, v.block_id, v.vector_data, d.title, d.body_text
            FROM note_vectors v
            JOIN note_documents d ON d.note_id = v.note_id
            WHERE ${conditions.joinToString(" AND ")}
        """.trimIndent()

        val scored = connection.query(sql, params) { rows ->
            buildList {
                while (rows.next()) {
                    val encoded = rows.text("vector_data") ?: continue
                    val candidate = decodeFloatArrayBase64(encoded)
                    if (candidate.size != queryVector.size) continue
                    val similarity = cosineSimilarity(queryVector, queryNorm, candidate)
                    if (!similarity.isFinite() || similarity < MIN_COSINE_SIMILARITY) continue
                    val noteId = ObjectId(requireNotNull(rows.text("note_id")))
                    val blockId = BlockId(requireNotNull(rows.text("block_id")))
                    val title = rows.text("title").orEmpty()
                    val body = rows.text("body_text").orEmpty()
                    val snippet = buildPreviewSnippet(title, body)
                    add(
                        VectorSearchHit(
                            noteId = noteId,
                            blockId = blockId,
                            snippet = snippet,
                            similarity = similarity,
                        ),
                    )
                }
            }
        }
        return scored
            .sortedWith(
                compareByDescending<VectorSearchHit> { it.similarity }
                    .thenBy { it.noteId.value }
                    .thenBy { it.blockId.value },
            )
            .take(limit)
    }

    /**
     * 从标题与正文生成有界截断预览文本。
     *
     * @param title 笔记标题。
     * @param bodyText 笔记正文纯文本。
     * @return 最长 240 字符的紧凑预览。
     */
    private fun buildPreviewSnippet(title: String, bodyText: String): String {
        val compact = bodyText.replace(Regex("\\s+"), " ").trim()
        val text = if (compact.isNotEmpty()) compact else title.trim()
        return if (text.length <= MAX_SNIPPET_LENGTH) text else text.take(MAX_SNIPPET_LENGTH - 1) + "…"
    }

    companion object {
        /** 向量近邻召回最低余弦相似度阈值，过滤近乎正交的无关噪声候选。 */
        private const val MIN_COSINE_SIMILARITY: Double = 0.25

        /** 向量命中预览片段上限字符数。 */
        private const val MAX_SNIPPET_LENGTH: Int = 240

        /** 标准 Base64 编码字母表。 */
        private const val BASE64_ALPHABET: String = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        /** Base64 解码查找表（非法字符映射为 `-1`）。 */
        private val BASE64_DECODE: IntArray = IntArray(128) { -1 }.apply {
            BASE64_ALPHABET.forEachIndexed { idx, ch -> this[ch.code] = idx }
        }

        /**
         * 计算浮点向量的 L2 欧氏范数。
         *
         * @param vector 目标浮点向量。
         * @return 范数值。
         */
        internal fun vectorNorm(vector: FloatArray): Double {
            var sum = 0.0
            for (v in vector) {
                if (!v.isFinite()) return 0.0
                val d = v.toDouble()
                sum += d * d
            }
            return sqrt(sum)
        }

        /**
         * 计算两个等长向量的余弦相似度。
         *
         * @param a 查询向量。
         * @param aNorm 查询向量的预计算范数。
         * @param b 候选向量。
         * @return `[-1.0, 1.0]` 区间的余弦相似度；范数为零时返回 `0.0`。
         */
        internal fun cosineSimilarity(a: FloatArray, aNorm: Double, b: FloatArray): Double {
            if (a.size != b.size || aNorm <= 0.0) return 0.0
            var dot = 0.0
            var bSum = 0.0
            for (i in a.indices) {
                val bv = b[i].toDouble()
                if (!bv.isFinite()) return 0.0
                dot += a[i].toDouble() * bv
                bSum += bv * bv
            }
            val bNorm = sqrt(bSum)
            if (bNorm <= 0.0) return 0.0
            return dot / (aNorm * bNorm)
        }

        /**
         * 将 `FloatArray` 按 IEEE-754 小端序打包为紧凑无换行 Base64 字符串（纯跨平台实现）。
         *
         * @param values 待编码浮点数组。
         * @return Base64 字符串。
         */
        internal fun encodeFloatArrayBase64(values: FloatArray): String {
            val bytes = ByteArray(values.size * 4)
            for (i in values.indices) {
                val bits = values[i].toRawBits()
                val offset = i * 4
                bytes[offset] = (bits and 0xFF).toByte()
                bytes[offset + 1] = ((bits ushr 8) and 0xFF).toByte()
                bytes[offset + 2] = ((bits ushr 16) and 0xFF).toByte()
                bytes[offset + 3] = ((bits ushr 24) and 0xFF).toByte()
            }
            return encodeBase64(bytes)
        }

        /**
         * 将 [encodeFloatArrayBase64] 编码的 Base64 字符串还原为 `FloatArray`。
         *
         * @param encoded Base64 文本。
         * @return 解码后的浮点数组；长度非 4 字节对齐时返回空数组。
         */
        internal fun decodeFloatArrayBase64(encoded: String): FloatArray {
            val bytes = decodeBase64(encoded)
            if (bytes.isEmpty() || bytes.size % 4 != 0) return FloatArray(0)
            val result = FloatArray(bytes.size / 4)
            for (i in result.indices) {
                val offset = i * 4
                val bits = (bytes[offset].toInt() and 0xFF) or
                    ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                    ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                    ((bytes[offset + 3].toInt() and 0xFF) shl 24)
                result[i] = Float.fromBits(bits)
            }
            return result
        }

        /** 将字节数组编码为标准 Base64 文本。 */
        private fun encodeBase64(data: ByteArray): String {
            if (data.isEmpty()) return ""
            val out = StringBuilder(((data.size + 2) / 3) * 4)
            var i = 0
            while (i < data.size) {
                val b0 = data[i].toInt() and 0xFF
                val has1 = i + 1 < data.size
                val has2 = i + 2 < data.size
                val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
                val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
                val triple = (b0 shl 16) or (b1 shl 8) or b2
                out.append(BASE64_ALPHABET[(triple ushr 18) and 0x3F])
                out.append(BASE64_ALPHABET[(triple ushr 12) and 0x3F])
                out.append(if (has1) BASE64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
                out.append(if (has2) BASE64_ALPHABET[triple and 0x3F] else '=')
                i += 3
            }
            return out.toString()
        }

        /** 将标准 Base64 文本解码为字节数组。 */
        private fun decodeBase64(text: String): ByteArray {
            if (text.isEmpty() || text.length % 4 != 0) return ByteArray(0)
            var padding = 0
            if (text.endsWith("==")) padding = 2 else if (text.endsWith("=")) padding = 1
            val out = ByteArray((text.length / 4) * 3 - padding)
            var outIdx = 0
            var i = 0
            while (i < text.length) {
                val c0 = decodeBase64Char(text[i])
                val c1 = decodeBase64Char(text[i + 1])
                val c2 = if (text[i + 2] == '=') 0 else decodeBase64Char(text[i + 2])
                val c3 = if (text[i + 3] == '=') 0 else decodeBase64Char(text[i + 3])
                if (c0 < 0 || c1 < 0 || c2 < 0 || c3 < 0) return ByteArray(0)
                val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
                out[outIdx++] = ((triple ushr 16) and 0xFF).toByte()
                if (outIdx < out.size) out[outIdx++] = ((triple ushr 8) and 0xFF).toByte()
                if (outIdx < out.size) out[outIdx++] = (triple and 0xFF).toByte()
                i += 4
            }
            return out
        }

        /** 查询单个 Base64 字符的 6 位编码值。 */
        private fun decodeBase64Char(ch: Char): Int =
            if (ch.code in BASE64_DECODE.indices) BASE64_DECODE[ch.code] else -1
    }
}

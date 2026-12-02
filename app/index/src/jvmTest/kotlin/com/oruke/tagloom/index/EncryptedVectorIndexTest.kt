package com.oruke.tagloom.index

import com.oruke.tagloom.core.crypto.SecretKeyKind
import com.oruke.tagloom.core.crypto.SecretKeyMaterial
import com.oruke.tagloom.core.index.NoteBlockVectorRecord
import com.oruke.tagloom.core.index.NoteIndexDocument
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.index.jvm.JvmSqliteIndexEngine
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * 在真实加密 SQLite 文件上验证 `note_vectors` 派生语义向量存储、余弦检索、`AiAccessPolicy` 硬隔离与 `memory_access_stats`。
 */
class EncryptedVectorIndexTest {
    /** 生成确定性 32 字节测试索引密钥。 */
    private fun testIndexKey(): SecretKeyMaterial =
        SecretKeyMaterial.from(SecretKeyKind.INDEX, ByteArray(32) { (it + 7).toByte() })

    /**
     * 验证向量持久化、跨连接重开读取、余弦排序、策略收紧自动清零以及记忆访问统计保留与级联删除。
     */
    @Test
    fun persistsVectorsEnforcesAiPolicyPurgeAndTracksAccessStats() = runBlocking {
        val dir = Files.createTempDirectory("tagloom-vec-idx-")
        val dbPath = dir.resolve("search-index.db")
        val modelFp = "conn-1::text-embedding-3-small::3"
        val allowNoteId = ObjectId("mem-allow-1")
        val secondAllowId = ObjectId("mem-allow-2")
        val lockedNoteId = ObjectId("mem-locked-1")

        try {
            val engine = JvmSqliteIndexEngine.open(dbPath, testIndexKey())
            try {
                // 步骤 1：写入三篇不同访问策略的笔记投影。
                engine.replace(sampleDoc(allowNoteId, "容器网络配置", "使用 Docker Compose 与反向代理部署服务", AiAccessPolicy.ALLOW))
                engine.replace(sampleDoc(secondAllowId, "前端样式偏好", "统一使用紧凑卡片与暗色模式", AiAccessPolicy.ALLOW))
                engine.replace(sampleDoc(lockedNoteId, "私密密钥备忘", "禁止外发的敏感配置", AiAccessPolicy.LOCKED))

                // 步骤 2：为三篇尝试写入向量——LOCKED 笔记必须被拒绝写入，ALLOW 笔记成功落盘。
                engine.upsertNoteVectors(
                    allowNoteId,
                    modelFp,
                    listOf(NoteBlockVectorRecord(allowNoteId, BlockId("__note__"), "h1", floatArrayOf(0.95f, 0.1f, 0.0f), "2026-11-30T10:00:00Z")),
                )
                engine.upsertNoteVectors(
                    secondAllowId,
                    modelFp,
                    listOf(NoteBlockVectorRecord(secondAllowId, BlockId("__note__"), "h2", floatArrayOf(0.45f, 0.89f, 0.0f), "2026-11-30T10:00:00Z")),
                )
                engine.upsertNoteVectors(
                    lockedNoteId,
                    modelFp,
                    listOf(NoteBlockVectorRecord(lockedNoteId, BlockId("__note__"), "h3", floatArrayOf(1.0f, 0.0f, 0.0f), "2026-11-30T10:00:00Z")),
                )

                assertEquals(mapOf(BlockId("__note__") to "h1"), engine.readNoteVectorHashes(allowNoteId, modelFp))
                assertTrue(engine.readNoteVectorHashes(lockedNoteId, modelFp).isEmpty(), "LOCKED 笔记绝不允许保存向量")

                // 步骤 3：余弦检索验证最相似项排首位且完全不返回 LOCKED 笔记。
                val hits = engine.searchVectors(
                    queryVector = floatArrayOf(1.0f, 0.0f, 0.0f),
                    modelFingerprint = modelFp,
                    limit = 5,
                    allowedNoteIds = null,
                    allowedAiPolicies = setOf(AiAccessPolicy.ALLOW),
                )
                assertEquals(listOf(allowNoteId, secondAllowId), hits.map { it.noteId })
                assertTrue(hits.first().similarity > hits.last().similarity)

                // 步骤 4：记录记忆访问热度，并验证更新 ALLOW 笔记正文时保留热度且不丢向量。
                engine.recordMemoryAccess(listOf(allowNoteId, allowNoteId), "2026-11-30T10:01:00Z")
                engine.recordMemoryAccess(listOf(allowNoteId), "2026-11-30T10:05:00Z")
                engine.replace(sampleDoc(allowNoteId, "容器网络配置（已修订）", "使用 Caddy HTTPS 反代", AiAccessPolicy.ALLOW))
                val stats = engine.readMemoryAccessStats(setOf(allowNoteId))
                assertEquals(2L, stats[allowNoteId]?.accessCount)
                assertEquals("2026-11-30T10:05:00Z", stats[allowNoteId]?.lastAccessedAt)
                assertEquals(mapOf(BlockId("__note__") to "h1"), engine.readNoteVectorHashes(allowNoteId, modelFp))

                // 步骤 5：当笔记策略收紧为 REFERENCE_ONLY 时，其已有向量必须在同一事务内立刻清零！
                engine.replace(sampleDoc(allowNoteId, "容器网络配置（受限）", "仅允许引用", AiAccessPolicy.REFERENCE_ONLY))
                assertTrue(engine.readNoteVectorHashes(allowNoteId, modelFp).isEmpty(), "策略收紧后必须立即清除旧向量")
                val afterTighten = engine.searchVectors(
                    queryVector = floatArrayOf(1.0f, 0.0f, 0.0f),
                    modelFingerprint = modelFp,
                    limit = 5,
                    allowedNoteIds = null,
                    allowedAiPolicies = setOf(AiAccessPolicy.ALLOW),
                )
                assertEquals(listOf(secondAllowId), afterTighten.map { it.noteId })
            } finally {
                engine.close()
            }

            // 步骤 6：重新打开加密数据库，确认剩余 ALLOW 向量持久化完好，且切换模型指纹时旧向量被清理。
            val reopened = JvmSqliteIndexEngine.open(dbPath, testIndexKey())
            try {
                assertEquals(mapOf(BlockId("__note__") to "h2"), reopened.readNoteVectorHashes(secondAllowId, modelFp))
                reopened.pruneVectorsForModel("conn-2::bge-m3::1024")
                assertTrue(reopened.readNoteVectorHashes(secondAllowId, modelFp).isEmpty())
            } finally {
                reopened.close()
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    /** 构造最小测试文档投影。 */
    private fun sampleDoc(
        noteId: ObjectId,
        title: String,
        body: String,
        policy: AiAccessPolicy,
    ): NoteIndexDocument = NoteIndexDocument(
        noteId = noteId,
        revision = "actor-1:1",
        title = title,
        bodyText = body,
        updatedAt = "2026-11-30T10:00:00Z",
        directTagIds = emptyList(),
        propertyValues = emptyMap(),
        outboundLinks = emptyList(),
        deleted = false,
        aiAccessPolicy = policy,
    )
}

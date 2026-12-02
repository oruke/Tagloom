package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.agent.AgentPermissionScope
import com.oruke.tagloom.core.agent.AgentPrincipal
import com.oruke.tagloom.core.agent.AgentToolName
import com.oruke.tagloom.core.external.ExternalToolRequestFactory
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiEmbeddingConfig
import com.oruke.tagloom.core.ai.AiEmbeddingPort
import com.oruke.tagloom.core.ai.AiEmbeddingRequest
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.filesystem.jvm.crypto.LibsodiumCryptoProvider
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 在真实加密工作区与真实加密 SQLite 派生索引上验证可选 Embedding 混合向量检索、增量缓存、
 * `AiAccessPolicy` 硬隔离与未启用时的 FTS5 无缝降级。
 */
class MemoryHybridVectorRecallIntegrationTest {
    /**
     * 验证：
     * 1. 开启 Embedding 后，零字面重叠的同义语义查询经由 `HybridSearchService` 成功召回目标记忆；
     * 2. `LOCKED` 笔记内容绝不会发送给 Embedding 端口；
     * 3. 重复查询命中内容哈希缓存，不重复为未变更笔记调用 Embedding；
     * 4. 将记忆策略从 `ALLOW` 收紧为 `REFERENCE_ONLY` 后，其向量立即清零且不再被语义召回；
     * 5. 关闭 Embedding 开关后零报错无缝回退增强 FTS5 检索。
     */
    @Test
    fun hybridVectorRecallRespectsAiPolicyIncrementalCacheAndCleanFallback() = runBlocking {
        val tempRoot = Files.createTempDirectory("tagloom-hybrid-vec-")
        val workspaceDir = tempRoot.resolve("ws")
        Files.createDirectories(workspaceDir)

        val embeddedTexts = CopyOnWriteArrayList<String>()
        val deterministicEmbeddingPort = object : AiEmbeddingPort {
            override suspend fun embed(request: AiEmbeddingRequest): List<FloatArray> {
                request.inputs.forEach(embeddedTexts::add)
                return request.inputs.map { text ->
                    when {
                        text.contains("CrashLoopBackOff") || text.contains("容器崩溃") -> floatArrayOf(0.99f, 0.05f, 0.0f)
                        text.contains("数据库迁移") -> floatArrayOf(0.05f, 0.99f, 0.0f)
                        else -> floatArrayOf(0.0f, 0.0f, 1.0f)
                    }
                }
            }
        }

        val crypto = LibsodiumCryptoProvider()
        val gateway = DesktopWorkspaceGateway(
            manager = DesktopWorkspaceManager(cryptoProvider = crypto),
            localAccessService = DesktopWorkspaceLocalAccessService(
                accessStore = DesktopWorkspaceAccessStore(
                    registryFile = tempRoot.resolve("access.json"),
                    cryptoProvider = crypto,
                ),
            ),
            documents = FixedWorkspaceDirAccess(workspaceDir),
            recoveryAccessDirectory = tempRoot.resolve("recovery"),
            agentEmbeddingPort = deterministicEmbeddingPort,
        )

        val principal = AgentPrincipal(
            principalId = "agent-hybrid-test",
            scopes = setOf(
                AgentPermissionScope.READ_NOTES,
                AgentPermissionScope.SEARCH_NOTES,
                AgentPermissionScope.WRITE_NOTES,
            ),
            trustedDirectWrite = true,
        )

        try {
            // 步骤 1：创建真实加密工作区，并写入 2 条 ALLOW 记忆 + 1 条 LOCKED 私密笔记。
            gateway.prepareCreation(pin = null)
            gateway.confirmCreation()
            val external = assertNotNull(gateway.externalSessionOrNull())

            suspend fun callTool(tool: AgentToolName, args: kotlinx.serialization.json.JsonObject, reqId: String) =
                external.prepare(principal, ExternalToolRequestFactory.create(tool, args, reqId)).let { prepared ->
                    assertTrue(prepared.decision.allowed, "工具应放行：$tool")
                    external.execute(prepared, null)
                }

            val k8sMem = callTool(
                AgentToolName.MEMORY_REMEMBER,
                buildJsonObject {
                    put("title", "Kubernetes 节点排障")
                    put("content", "Pod 出现 CrashLoopBackOff 时检查 livenessProbe 和 OOMKilled")
                    put("tier", "regular")
                    put("category", "lesson")
                    put("scope", "project:infra")
                    put("memoryKey", "lesson.k8s.crashloop")
                },
                "req-1",
            )
            assertTrue(k8sMem.succeeded)
            val k8sNoteId = ObjectId(k8sMem.payload!!.jsonObject["noteId"]!!.jsonPrimitive.content)

            val dbMem = callTool(
                AgentToolName.MEMORY_REMEMBER,
                buildJsonObject {
                    put("title", "数据库迁移规范")
                    put("content", "生产环境新增字段必须提供默认值并向后兼容")
                    put("tier", "regular")
                    put("category", "decision")
                    put("scope", "global")
                    put("memoryKey", "decision.db.migration")
                },
                "req-2",
            )
            assertTrue(dbMem.succeeded)

            val lockedMem = callTool(
                AgentToolName.MEMORY_REMEMBER,
                buildJsonObject {
                    put("title", "私密集群凭证备忘")
                    put("content", "绝密条目禁止外发至任何模型或向量接口")
                    put("tier", "regular")
                    put("category", "fact")
                    put("scope", "global")
                },
                "req-3",
            )
            assertTrue(lockedMem.succeeded)
            val lockedNoteId = ObjectId(lockedMem.payload!!.jsonObject["noteId"]!!.jsonPrimitive.content)
            val lockedLoaded = gateway.reload().notes.first { it.id == lockedNoteId }
            gateway.saveNote(
                objectId = lockedNoteId,
                note = lockedLoaded.note.copy(aiAccessPolicy = AiAccessPolicy.LOCKED),
                expectedRevision = lockedLoaded.revision,
            )

            // 步骤 2：在工作区配置中启用免密本地 Ollama 兼容 Embedding 连接。
            val savedConnSnapshot = gateway.agentConfig.saveConnection(
                WorkspaceConnectionSaveDraft(
                    name = "Local Ollama",
                    baseUrl = "http://127.0.0.1:11434/v1",
                    protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                    authMode = AiAuthMode.NONE,
                ),
            )
            val connectionId = savedConnSnapshot.config.connections.single().connectionId
            gateway.agentConfig.savePreferences(
                savedConnSnapshot.config.preferences.copy(
                    embedding = AiEmbeddingConfig(
                        enabled = true,
                        connectionId = connectionId,
                        modelId = "nomic-embed-text",
                        dimensions = null,
                    ),
                ),
            )

            // 步骤 3：使用零字面重合的同义语义查询召回，验证混合排序首位命中 k8s 排障记忆且 LOCKED 未外发。
            val firstRecall = callTool(
                AgentToolName.MEMORY_RECALL,
                buildJsonObject {
                    put("query", "容器崩溃反复重启怎么排查")
                    put("limit", 5)
                },
                "req-4",
            )
            assertTrue(firstRecall.succeeded)
            val firstItems = firstRecall.payload!!.jsonObject["memories"]!!.jsonArray
            assertTrue(firstItems.isNotEmpty(), "同义语义查询应命中向量召回结果")
            assertEquals(k8sNoteId.value, firstItems.first().jsonObject["noteId"]!!.jsonPrimitive.content)
            assertFalse(
                embeddedTexts.any { it.contains("绝密条目") || it.contains("私密集群凭证") },
                "LOCKED 笔记绝不能被发送至 Embedding 模型：$embeddedTexts",
            )

            // 步骤 4：重复查询应命中 SHA-256 内容哈希缓存，仅对查询文本本身调用 1 次 Embedding。
            embeddedTexts.clear()
            val secondRecall = callTool(
                AgentToolName.MEMORY_RECALL,
                buildJsonObject {
                    put("query", "容器崩溃反复重启怎么排查")
                    put("limit", 5)
                },
                "req-5",
            )
            assertTrue(secondRecall.succeeded)
            assertEquals(listOf("容器崩溃反复重启怎么排查"), embeddedTexts.toList())

            // 步骤 5：收紧 k8s 记忆策略为 REFERENCE_ONLY 后，加密 SQLite 向量必须清零且不再被召回。
            val k8sStored = gateway.reload().notes.first { it.id == k8sNoteId }
            gateway.saveNote(
                objectId = k8sNoteId,
                note = k8sStored.note.copy(aiAccessPolicy = AiAccessPolicy.REFERENCE_ONLY),
                expectedRevision = k8sStored.revision,
            )
            val afterTightenRecall = callTool(
                AgentToolName.MEMORY_RECALL,
                buildJsonObject {
                    put("query", "容器崩溃反复重启怎么排查")
                    put("limit", 5)
                },
                "req-6",
            )
            assertTrue(afterTightenRecall.succeeded)
            val tightenedIds = afterTightenRecall.payload!!.jsonObject["memories"]!!.jsonArray
                .map { it.jsonObject["noteId"]!!.jsonPrimitive.content }
            assertFalse(k8sNoteId.value in tightenedIds, "策略收紧为 REFERENCE_ONLY 后绝不可再被语义召回")

            // 步骤 6：关闭 Embedding 开关，验证零报错平滑退回增强 FTS5 检索且不再调用 Embedding。
            embeddedTexts.clear()
            val latestConfig = gateway.agentConfig.load().config
            gateway.agentConfig.savePreferences(
                latestConfig.preferences.copy(embedding = latestConfig.preferences.embedding.copy(enabled = false)),
            )
            val ftsFallbackRecall = callTool(
                AgentToolName.MEMORY_RECALL,
                buildJsonObject {
                    put("query", "数据库迁移")
                    put("limit", 5)
                },
                "req-7",
            )
            assertTrue(ftsFallbackRecall.succeeded)
            assertTrue(embeddedTexts.isEmpty(), "关闭 Embedding 后不得再调用 Embedding 端口")
            assertTrue(
                ftsFallbackRecall.payload!!.jsonObject["memories"]!!.jsonArray.any {
                    it.jsonObject["title"]!!.jsonPrimitive.content == "数据库迁移规范"
                },
            )
        } finally {
            gateway.lock()
            tempRoot.toFile().deleteRecursively()
        }
    }

    /** 仅用于无头测试的固定路径目录选择器。 */
    private class FixedWorkspaceDirAccess(
        /** 预置目标工作区路径。 */
        private val dir: Path,
    ) : WorkspaceDocumentAccess {
        override suspend fun creationDirectory(): Path = dir
        override suspend fun recoveryDirectory(): Path = dir
        override suspend fun exportBackup(writeArchive: suspend (Path) -> Unit): Boolean = false
        override suspend fun <T> importBackup(restore: suspend (Path, Path) -> T): T? = null
    }
}

package com.oruke.tagloom.daemon

import com.oruke.tagloom.core.agent.AgentPermissionScope
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.platform.WorkspaceDaemonConfigUpdate
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreateRequest
import com.oruke.tagloom.workspace.DesktopWorkspaceGateway
import com.oruke.tagloom.workspace.JvmWorkspaceIndexEngine
import com.oruke.tagloom.workspace.WorkspaceDocumentAccess
import com.oruke.tagloom.workspace.createDesktopWorkspaceGateway
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 在真实加密工作区、真实 SQLCipher 派生索引与真实 HTTP/SSE 网络监听下验证常驻 `tagloom-daemon` 与桌面瘦客户端完整闭环。
 */
class TagloomDaemonIntegrationTest {
    /** JSON 解析器。 */
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 验证瘦客户端建库、持久化 Token 签发、Streamable HTTP MCP 记忆写入触发 SSE 刷新、
     * 反代 Host 白名单热生效、`/v1/daemon/` 回环与 owner 隔离，以及 Daemon 重启自动解锁与持久 Token 恢复。
     */
    @Test
    fun thinClientStreamableMcpSseAndRestartRecoveryWorkEndToEnd() = runBlocking {
        val tempRoot = Files.createTempDirectory("tagloom-daemon-it-")
        val daemonDir = tempRoot.resolve("daemon-home")
        val workspaceDir = tempRoot.resolve("workspace")
        val registryFile = tempRoot.resolve("local-access.json")
        Files.createDirectories(workspaceDir)

        fun createIsolatedGateway(): DesktopWorkspaceGateway = createDesktopWorkspaceGateway(registryFile)

        val configStore = TagloomDaemonConfigStore(daemonDir)
        val host1Gateway = createIsolatedGateway()
        val host1 = TagloomDaemonHost(
            configStore = configStore,
            gateway = host1Gateway,
            indexAndSearch = JvmWorkspaceIndexEngine(host1Gateway),
            portOverride = 0,
            autoUnlockOnStart = true,
        )
        val rawHttp = HttpClient(CIO)
        try {
            // 步骤 1：启动首个 Daemon 并建立瘦客户端连接（测试用自定义目录选择器指向隔离临时目录）。
            host1.start()
            val runtime = assertNotNull(configStore.readRuntimeInfo())
            assertEquals(host1.actualPort, runtime.port)

            val rpcClient1 = DaemonRpcHttpClient(host1.loopbackBaseUrl, host1.ownerToken)
            val thinGateway1 = DaemonWorkspaceGateway(
                client = rpcClient1,
                documents = FixedPathDocumentAccess(workspaceDir),
            )
            val thinSearch1 = DaemonIndexAndSearchEngine(rpcClient1)

            try {
                // 步骤 2：通过瘦客户端完成加密工作区准备、确认建库与写入普通笔记。
                val prepared = assertNotNull(thinGateway1.prepareCreation(pin = null))
                assertTrue(prepared.recoveryKeyText.isNotBlank())
                val opened = thinGateway1.confirmCreation()
                assertFalse(opened.readOnly)
                val savedNote = thinGateway1.saveNote(
                    objectId = null,
                    note = Note(
                        title = "架构备忘",
                        directTagIds = emptyList(),
                        blocks = listOf(
                            Block(
                                id = BlockId("blk-1"),
                                type = "paragraph",
                                parentId = null,
                                orderKey = "a0",
                                content = RichTextBlockContent(RichText(listOf(InlineRun("Tagloom Daemon 端到端测试")))),
                            ),
                        ),
                    ),
                )
                assertEquals("架构备忘", savedNote.note.title)

                // 步骤 3：通过瘦客户端 Daemon 管理网关签发持久化受信任直写外部 Agent Token。
                val grant = thinGateway1.daemonManagement.createGrant(
                    WorkspaceExternalAgentGrantCreateRequest(
                        label = "codex-daemon-test",
                        scopes = setOf(
                            AgentPermissionScope.READ_NOTES,
                            AgentPermissionScope.SEARCH_NOTES,
                            AgentPermissionScope.WRITE_NOTES,
                        ),
                        trustedDirectWrite = true,
                        persistent = true,
                    ),
                )
                assertTrue(grant.persistent)
                assertTrue(grant.trustedDirectWrite)
                assertEquals(1, thinGateway1.daemonManagement.listGrants().size)

                // 步骤 4：订阅桌面瘦客户端 SSE 变更流，并经由 Streamable HTTP /mcp 直接写入核心记忆。
                val sseReceived = async {
                    withTimeout(5_000) { thinGateway1.externalChanges.first() }
                }

                val initRes = rawHttp.post("${host1.loopbackBaseUrl}/mcp") {
                    header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                    contentType(ContentType.Application.Json)
                    setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""")
                }
                assertEquals(HttpStatusCode.OK, initRes.status)
                val initJson = json.parseToJsonElement(initRes.bodyAsText()).jsonObject
                assertTrue(
                    initJson["result"]!!.jsonObject["instructions"]!!.jsonPrimitive.content.contains("memory_bootstrap"),
                )

                val rememberRes = rawHttp.post("${host1.loopbackBaseUrl}/mcp") {
                    header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                    contentType(ContentType.Application.Json)
                    setBody(
                        """
                        {
                          "jsonrpc": "2.0",
                          "id": 2,
                          "method": "tools/call",
                          "params": {
                            "name": "memory_remember",
                            "arguments": {
                              "title": "默认沟通语言偏好",
                              "content": "所有文档、代码注释和回复一律使用简体中文。",
                              "tier": "core",
                              "category": "preference",
                              "scope": "global",
                              "importance": "high",
                              "memoryKey": "user.pref.language",
                              "sourceAgent": "codex-daemon-test"
                            }
                          }
                        }
                        """.trimIndent(),
                    )
                }
                assertEquals(HttpStatusCode.OK, rememberRes.status)
                val rememberBody = rememberRes.bodyAsText()
                assertTrue(rememberBody.contains("\"isError\":false"), "memory_remember 应免审批直接成功：$rememberBody")

                // 验证 SSE 变更通知即时到达瘦客户端，且重载和搜索均可见新记忆。
                sseReceived.await()
                val reloaded = assertNotNull(thinGateway1.reload())
                assertTrue(reloaded.notes.any { it.note.title == "默认沟通语言偏好" })
                val hits = thinSearch1.search(SearchIndexQuery(text = "简体中文", limit = 10))
                assertTrue(hits.any { it.title == "默认沟通语言偏好" })

                // 步骤 5：安全隔离检查——Agent Token 绝不可访问 /v1/daemon/*；热更新 allowedHosts 后，
                // 外部域名仅可访问 /mcp，严禁访问 /v1/daemon/*！
                val agentHitDaemon = rawHttp.get("${host1.loopbackBaseUrl}/v1/daemon/status") {
                    header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                }
                assertEquals(HttpStatusCode.Unauthorized, agentHitDaemon.status)

                val updatedStatus = thinGateway1.daemonManagement.updateConfig(
                    WorkspaceDaemonConfigUpdate(
                        port = host1.actualPort,
                        bindHost = "127.0.0.1",
                        allowedHosts = listOf("memory.example.internal"),
                        allowHttpsOrigins = true,
                        autoSyncIntervalSeconds = 0,
                    ),
                )
                assertEquals(listOf("memory.example.internal"), updatedStatus.allowedHosts)

                val remoteHostMcp = rawHttp.post("${host1.loopbackBaseUrl}/mcp") {
                    header(HttpHeaders.Host, "memory.example.internal")
                    header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                    contentType(ContentType.Application.Json)
                    setBody("""{"jsonrpc":"2.0","id":3,"method":"tools/list","params":{}}""")
                }
                assertEquals(HttpStatusCode.OK, remoteHostMcp.status)
                val toolNames = json.parseToJsonElement(remoteHostMcp.bodyAsText())
                    .jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
                    .map { it.jsonObject["name"]!!.jsonPrimitive.content }
                    .toSet()
                // 未授 EXPORT_NOTES 与危险删除权限时，应精确暴露 25 个工具（含 list_skills / read_skill）且隐藏 delete_note / export_note。
                assertEquals(25, toolNames.size)
                assertTrue("memory_bootstrap" in toolNames && "memory_recall" in toolNames)
                assertTrue("memory_remember" in toolNames && "memory_forget" in toolNames)
                assertTrue("list_skills" in toolNames && "read_skill" in toolNames)
                assertFalse("delete_note" in toolNames || "export_note" in toolNames)

                // 验证 Streamable HTTP /mcp 可实时读取 tagloom-note-authoring 官方写作 Skill 规范。
                val readSkillRes = rawHttp.post("${host1.loopbackBaseUrl}/mcp") {
                    header(HttpHeaders.Host, "memory.example.internal")
                    header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                    contentType(ContentType.Application.Json)
                    setBody("""{"jsonrpc":"2.0","id":31,"method":"tools/call","params":{"name":"read_skill","arguments":{"name":"tagloom-note-authoring","section":"examples"}}}""")
                }
                assertEquals(HttpStatusCode.OK, readSkillRes.status)
                val readSkillBody = readSkillRes.bodyAsText()
                assertTrue(readSkillBody.contains(""""isError":false""") && readSkillBody.contains("callout"))

                val remoteHostDaemon = rawHttp.get("${host1.loopbackBaseUrl}/v1/daemon/status") {
                    header(HttpHeaders.Host, "memory.example.internal")
                    header(HttpHeaders.Authorization, "Bearer ${host1.ownerToken}")
                }
                assertEquals(HttpStatusCode.Forbidden, remoteHostDaemon.status)

                // 步骤 5.5：验证瘦客户端经由 /v1/daemon/rpc/agentHarness.rollbackLastTurn 透传撤回最后一轮问答（无痕/持久化协议畅通）。
                val daemonThread = thinGateway1.agentHarness.createThread(
                    incognito = false,
                    initialTitle = "Daemon 撤回联调",
                )
                val noTurnError = runCatching {
                    thinGateway1.agentHarness.rollbackLastTurn(daemonThread.id)
                }.exceptionOrNull()
                assertNotNull(noTurnError, "空会话调用 rollbackLastTurn 应经 RPC 返回明确无轮次可撤回错误")
                assertTrue(noTurnError.message.orEmpty().contains("no_turn_to_rollback"))

                // 步骤 6：锁定工作区后，Agent 调用 MCP 必须收到明确 workspace_locked 错误。
                thinGateway1.lock()
                val lockedCall = rawHttp.post("${host1.loopbackBaseUrl}/mcp") {
                    header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                    contentType(ContentType.Application.Json)
                    setBody("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"memory_bootstrap","arguments":{}}}""")
                }
                assertEquals(HttpStatusCode.OK, lockedCall.status)
                val lockedText = lockedCall.bodyAsText()
                assertTrue(lockedText.contains("workspace_locked"), "锁库态应返回 workspace_locked：$lockedText")

                // 步骤 7：关闭旧 Daemon 并重启新 Daemon，验证无 PIN 自动解锁 + 同一持久化 Agent Token 无需重签即可召回核心记忆！
                rpcClient1.close()
                host1.close()

                val host2Gateway = createIsolatedGateway()
                val host2 = TagloomDaemonHost(
                    configStore = TagloomDaemonConfigStore(daemonDir),
                    gateway = host2Gateway,
                    indexAndSearch = JvmWorkspaceIndexEngine(host2Gateway),
                    portOverride = 0,
                    autoUnlockOnStart = true,
                )
                try {
                    host2.start()
                    assertTrue(host2.daemonStatus().workspaceUnlocked, "无 PIN 工作区应在 Daemon 启动时自动解锁")
                    val bootstrapAfterRestart = rawHttp.post("${host2.loopbackBaseUrl}/mcp") {
                        header(HttpHeaders.Authorization, "Bearer ${grant.token}")
                        contentType(ContentType.Application.Json)
                        setBody("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"memory_bootstrap","arguments":{"scope":"global"}}}""")
                    }
                    assertEquals(HttpStatusCode.OK, bootstrapAfterRestart.status)
                    val bootstrapText = bootstrapAfterRestart.bodyAsText()
                    assertTrue(bootstrapText.contains("默认沟通语言偏好"), "重启后持久化 Token 应直接恢复读取核心记忆：$bootstrapText")
                } finally {
                    host2.close()
                }
            } finally {
                rpcClient1.close()
            }
        } finally {
            host1.close()
            rawHttp.close()
            tempRoot.toFile().deleteRecursively()
        }
    }

    /** 仅用于无头集成测试的固定目录文档选择器，避免触发真实桌面文件对话框。 */
    private class FixedPathDocumentAccess(
        /** 预置的工作区目标目录。 */
        private val targetDir: Path,
    ) : WorkspaceDocumentAccess {
        override suspend fun creationDirectory(): Path = targetDir
        override suspend fun recoveryDirectory(): Path = targetDir
        override suspend fun exportBackup(writeArchive: suspend (Path) -> Unit): Boolean = false
        override suspend fun <T> importBackup(restore: suspend (Path, Path) -> T): T? = null
    }
}

package com.oruke.tagloom.automation

import com.oruke.tagloom.core.agent.AgentConfirmationLevel
import com.oruke.tagloom.core.agent.AgentPermissionScope
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.workspace.DesktopAgentWorkspaceService
import com.oruke.tagloom.workspace.DesktopWorkspaceSession
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 针对真实加密工作区验证记忆中心全闭环：4 项高层语义工具、明文密钥拦截、持久可撤销 Agent Token、
 * 全库受信任直写、`AiAccessPolicy` 硬门禁以及 Streamable HTTP MCP (`/mcp`) 与可信反代 Host 校验。
 */
class MemoryCenterAutomationIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }

    /** 构造绑定当前管理器会话的外部业务服务提供者。 */
    private fun sessionProviderFor(fixture: AutomationTestWorkspace): () -> DesktopAgentWorkspaceService? {
        var cachedSession: DesktopWorkspaceSession? = null
        var cachedService: DesktopAgentWorkspaceService? = null
        return {
            val session = fixture.manager.sessionOrNull()
            if (session == null) {
                cachedSession = null
                cachedService = null
                null
            } else {
                if (cachedSession !== session) {
                    cachedSession = session
                    cachedService = DesktopAgentWorkspaceService(session)
                }
                cachedService
            }
        }
    }

    /** 验证持久化直写 Token 跨锁库与服务重启有效，且完整执行记忆读写、取代、去重提示、软失效与安全拦截。 */
    @Test
    fun memoryToolsTrustedDirectWriteAndPersistentTokenLifecycle() = runBlocking {
        val workspace = AutomationTestWorkspace.create()
        val grantFile = Files.createTempDirectory("tagloom-grants").resolve("grants.json")
        val grantStore = PersistentAgentGrantStore(grantFile)
        val ownerToken = "owner-token-for-memory-center-test-0123456789"
        try {
            // 准备一篇可联查的普通 ALLOW 笔记与一篇 LOCKED 笔记。
            val allowNote = workspace.session().saveNote(
                objectId = null,
                note = Note(
                    title = "群晖部署记录",
                    directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                    blocks = listOf(
                        Block(
                            id = BlockId("blk-allow-1"),
                            type = BlockTypes.PARAGRAPH,
                            orderKey = "a0",
                            content = RichTextBlockContent(RichText(listOf(InlineRun("家用服务器使用 Docker Compose 发布 Tagloom")))),
                        ),
                    ),
                    aiAccessPolicy = AiAccessPolicy.ALLOW,
                ),
            )
            val lockedNote = workspace.session().saveNote(
                objectId = null,
                note = Note(
                    title = "私密保险库",
                    directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                    blocks = listOf(
                        Block(
                            id = BlockId("blk-locked-1"),
                            type = BlockTypes.PARAGRAPH,
                            orderKey = "a0",
                            content = RichTextBlockContent(RichText(listOf(InlineRun("绝密口令不应被召回")))),
                        ),
                    ),
                    aiAccessPolicy = AiAccessPolicy.LOCKED,
                ),
            )

            val server1 = LocalApiServer(
                sessionProvider = sessionProviderFor(workspace),
                ownerToken = ownerToken,
                port = 0,
                persistentGrantStore = grantStore,
            )
            server1.start()
            val baseUrl1 = "http://127.0.0.1:${server1.port()}"
            val grantedToken: String
            val principalId: String
            try {
                LocalApiClient(baseUrl1, ownerToken).use { ownerClient ->
                    val granted = ownerClient.grant(
                        LocalGrantInput(
                            scopes = setOf(
                                AgentPermissionScope.READ_NOTES,
                                AgentPermissionScope.SEARCH_NOTES,
                                AgentPermissionScope.WRITE_NOTES,
                                AgentPermissionScope.DELETE_NOTES,
                            ),
                            label = "claude-code-win",
                            trustedDirectWrite = true,
                            persistent = true,
                            includeDangerous = true,
                        ),
                    )
                    grantedToken = granted.token
                    principalId = granted.principalId
                    assertTrue(granted.persistent)
                    assertTrue(granted.trustedDirectWrite)

                    val grants = ownerClient.grants()
                    assertEquals(1, grants.size)
                    assertEquals("claude-code-win", grants.single().label)
                    assertTrue(grants.single().persistent)
                }

                LocalApiClient(baseUrl1, grantedToken).use { agentClient ->
                    // 1. 验证明文 API Key 被确定性拦截。
                    val secretRejected = assertFailsWith<LocalApiException> {
                        agentClient.call(
                            LocalCallInput(
                                tool = "memory_remember",
                                arguments = buildJsonObject {
                                    put("title", "测试密钥")
                                    put("content", "OPENAI_API_KEY=sk-proj-1234567890abcdefghijklmnop")
                                },
                            ),
                        )
                    }
                    assertEquals("memory_secret_rejected", secretRejected.code)

                    // 2. 直写一条核心常驻记忆（免审批，直接 completed）。
                    val coreCreated = agentClient.call(
                        LocalCallInput(
                            tool = "memory_remember",
                            arguments = buildJsonObject {
                                put("title", "编码与沟通偏好")
                                put("content", "回复使用简体中文，所有业务函数补齐中文 KDoc 注释。")
                                put("memoryKey", "pref:coding-style")
                                put("tier", "core")
                                put("category", "preference")
                                put("scope", "global")
                                put("importance", "high")
                                put("sourceAgent", "claude-code")
                                put("tags", JsonArray(listOf(JsonPrimitive("规范"), JsonPrimitive("偏好"))))
                            },
                        ),
                    )
                    assertEquals("completed", coreCreated.state)
                    assertEquals(AgentConfirmationLevel.NONE, coreCreated.confirmationLevel)
                    assertEquals(true, coreCreated.result?.succeeded)
                    val corePayload = coreCreated.result!!.payload!!.jsonObject
                    val coreNoteId = corePayload["noteId"]!!.jsonPrimitive.content
                    assertEquals("created", corePayload["action"]!!.jsonPrimitive.content)
                    workspace.assertAuditedTransaction(ObjectId(coreNoteId), coreCreated.callId)
                    workspace.assertEncrypted("所有业务函数补齐中文 KDoc 注释")

                    // 3. 相同 memoryKey 再次写入 -> 原位更新，ID 不变。
                    val coreUpdated = agentClient.call(
                        LocalCallInput(
                            tool = "memory_remember",
                            arguments = buildJsonObject {
                                put("title", "编码与沟通偏好")
                                put("content", "回复使用简体中文，所有业务函数补齐中文 KDoc 注释，优先使用不可变数据结构。")
                                put("memoryKey", "pref:coding-style")
                                put("tier", "core")
                                put("category", "preference")
                                put("scope", "global")
                            },
                        ),
                    )
                    assertEquals(coreNoteId, coreUpdated.result!!.payload!!.jsonObject["noteId"]!!.jsonPrimitive.content)
                    assertEquals("updated", coreUpdated.result!!.payload!!.jsonObject["action"]!!.jsonPrimitive.content)

                    // 4. 写入项目作用域记忆并取代旧记忆，同时关联普通 ALLOW 笔记。
                    val projectOld = agentClient.call(
                        LocalCallInput(
                            tool = "memory_remember",
                            arguments = buildJsonObject {
                                put("title", "Tagloom 本地发布方式")
                                put("content", "旧方案通过桌面环境变量手动拉起本机 API。")
                                put("scope", "Tagloom")
                                put("category", "decision")
                                put("tier", "regular")
                            },
                        ),
                    )
                    val oldProjectId = projectOld.result!!.payload!!.jsonObject["noteId"]!!.jsonPrimitive.content

                    val projectNew = agentClient.call(
                        LocalCallInput(
                            tool = "memory_remember",
                            arguments = buildJsonObject {
                                put("title", "Tagloom Daemon 与远程 MCP 方案")
                                put("content", "改由常驻 tagloom-daemon 作为唯一宿主，远程 SSH 开发机走 Streamable HTTP /mcp。")
                                put("scope", "Tagloom")
                                put("category", "decision")
                                put("tier", "regular")
                                put("importance", "high")
                                put("supersedesMemoryId", oldProjectId)
                                put("relatedNoteIds", JsonArray(listOf(JsonPrimitive(allowNote.id.value))))
                            },
                        ),
                    )
                    val newPayload = projectNew.result!!.payload!!.jsonObject
                    val newProjectId = newPayload["noteId"]!!.jsonPrimitive.content
                    assertEquals("superseded", newPayload["action"]!!.jsonPrimitive.content)
                    assertEquals(oldProjectId, newPayload["supersededNoteId"]!!.jsonPrimitive.content)

                    // 5. 测试 memory_bootstrap 与 memory_recall（含 includeNotes=true，且严禁泄露 LOCKED 笔记）。
                    val bootstrap = agentClient.call(
                        LocalCallInput(
                            tool = "memory_bootstrap",
                            arguments = buildJsonObject { put("scope", "Tagloom") },
                        ),
                    )
                    val bootPayload = bootstrap.result!!.payload!!.jsonObject
                    assertEquals(1, bootPayload["coreMemories"]!!.jsonArray.size)
                    assertEquals(2, bootPayload["totalActiveMemories"]!!.jsonPrimitive.content.toInt())

                    val recall = agentClient.call(
                        LocalCallInput(
                            tool = "memory_recall",
                            arguments = buildJsonObject {
                                put("query", "Docker Compose Tagloom")
                                put("scope", "Tagloom")
                                put("includeNotes", true)
                            },
                        ),
                    )
                    val recallPayload = recall.result!!.payload!!.jsonObject
                    assertTrue(recallPayload["memories"]!!.jsonArray.any {
                        it.jsonObject["noteId"]!!.jsonPrimitive.content == newProjectId
                    })
                    assertFalse(recallPayload["memories"]!!.jsonArray.any {
                        it.jsonObject["noteId"]!!.jsonPrimitive.content == oldProjectId
                    })
                    assertTrue(recallPayload["relatedNotes"]!!.jsonArray.any {
                        it.jsonObject["noteId"]!!.jsonPrimitive.content == allowNote.id.value
                    })
                    assertFalse(recallPayload["relatedNotes"]!!.jsonArray.any {
                        it.jsonObject["noteId"]!!.jsonPrimitive.content == lockedNote.id.value
                    })

                    // 6. 验证全库受信任直写普通 ALLOW 笔记立即生效，而 DELETE_NOTE 仍强制二次确认。
                    val directNote = agentClient.call(
                        LocalCallInput(
                            tool = "create_note",
                            arguments = buildJsonObject {
                                put("title", "Agent 直写工作记录")
                                put("markdown", "- 已核对构建环境")
                            },
                        ),
                    )
                    assertEquals("completed", directNote.state)
                    val createdNoteId = directNote.result!!.payload!!.jsonObject["noteId"]!!.jsonPrimitive.content
                    val createdRev = directNote.result!!.payload!!.jsonObject["revision"]!!.jsonPrimitive.content

                    val deletePending = agentClient.call(
                        LocalCallInput(
                            tool = "delete_note",
                            arguments = buildJsonObject {
                                put("noteId", createdNoteId)
                                put("expectedRevision", createdRev)
                            },
                        ),
                    )
                    assertEquals("pending", deletePending.state)
                    assertEquals(AgentConfirmationLevel.SECOND, deletePending.confirmationLevel)

                    // 7. 软失效记忆（memory_forget）不物理删除，且退出默认召回。
                    val forgot = agentClient.call(
                        LocalCallInput(
                            tool = "memory_forget",
                            arguments = buildJsonObject {
                                put("noteId", newProjectId)
                                put("reason", "测试软失效")
                            },
                        ),
                    )
                    assertEquals("forgotten", forgot.result!!.payload!!.jsonObject["action"]!!.jsonPrimitive.content)
                    assertEquals("outdated", forgot.result!!.payload!!.jsonObject["status"]!!.jsonPrimitive.content)

                    // 8. 锁定工作区后，持久化 Token 必须严格返回 423 workspace_locked。
                    workspace.manager.lock()
                    val lockedErr = assertFailsWith<LocalApiException> { agentClient.tools() }
                    assertEquals(423, lockedErr.status)
                    assertEquals("workspace_locked", lockedErr.code)
                }
            } finally {
                server1.close()
            }

            // 9. 重新解锁工作区并模拟重启新服务实例：同一持久化 Token 自动恢复工作，且撤销后立即 401。
            workspace.reopen()
            val server2 = LocalApiServer(
                sessionProvider = sessionProviderFor(workspace),
                ownerToken = ownerToken,
                port = 0,
                persistentGrantStore = grantStore,
            )
            server2.start()
            val baseUrl2 = "http://127.0.0.1:${server2.port()}"
            try {
                LocalApiClient(baseUrl2, grantedToken).use { agentClient ->
                    val rediscovered = agentClient.tools()
                    assertTrue(rediscovered.persistent)
                    assertTrue(rediscovered.tools.any { it.name == "memory_remember" })
                }
                LocalApiClient(baseUrl2, ownerToken).use { ownerClient ->
                    ownerClient.revoke(principalId)
                }
                LocalApiClient(baseUrl2, grantedToken).use { revokedClient ->
                    val err = assertFailsWith<LocalApiException> { revokedClient.tools() }
                    assertEquals(401, err.status)
                }
            } finally {
                server2.close()
            }
        } finally {
            workspace.close()
            runCatching { Files.deleteIfExists(grantFile) }
            runCatching { Files.deleteIfExists(grantFile.parent) }
        }
    }

    /** 验证 Streamable HTTP MCP (`/mcp`) 的远程反代 Host 白名单、握手指引、工具调用与 `memory://core` 资源读取。 */
    @Test
    fun streamableHttpMcpSupportsRemoteProxyHostAndMemoryTools() = runBlocking {
        val workspace = AutomationTestWorkspace.create()
        val ownerToken = "owner-token-for-streamable-mcp-test-9876543210"
        val server = LocalApiServer(
            sessionProvider = sessionProviderFor(workspace),
            ownerToken = ownerToken,
            port = 0,
            hostPolicy = LocalApiHostPolicy(
                allowedHosts = setOf("memory.example.internal"),
                allowHttpsOrigins = true,
            ),
        )
        server.start()
        val baseUrl = "http://127.0.0.1:${server.port()}"
        val http = HttpClient(CIO)
        try {
            val agentToken = LocalApiClient(baseUrl, ownerToken).use { owner ->
                owner.grant(
                    LocalGrantInput(
                        scopes = setOf(
                            AgentPermissionScope.READ_NOTES,
                            AgentPermissionScope.SEARCH_NOTES,
                            AgentPermissionScope.WRITE_NOTES,
                        ),
                        label = "ssh-dev-box",
                        trustedDirectWrite = true,
                        persistent = true,
                    ),
                ).token
            }

            // 1. 非信任 Host 头被 403 invalid_host 拒绝。
            val badHostResp = http.post("$baseUrl/mcp") {
                header(HttpHeaders.Host, "evil.example.invalid")
                header(HttpHeaders.Authorization, "Bearer $agentToken")
                contentType(ContentType.Application.Json)
                setBody("""{"jsonrpc":"2.0","id":1,"method":"ping"}""")
            }
            assertEquals(HttpStatusCode.Forbidden, badHostResp.status)

            // 2. 通过配置的可信反代 Host 完成 initialize（携带标准 instructions 与 Mcp-Session-Id）。
            val initResp = http.post("$baseUrl/mcp") {
                header(HttpHeaders.Host, "memory.example.internal")
                header(HttpHeaders.Authorization, "Bearer $agentToken")
                contentType(ContentType.Application.Json)
                setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"remote-ssh-agent","version":"1.0"}}}""")
            }
            assertEquals(HttpStatusCode.OK, initResp.status)
            assertNotNull(initResp.headers["Mcp-Session-Id"])
            val initJson = json.parseToJsonElement(initResp.bodyAsText()).jsonObject
            val instructions = initJson["result"]!!.jsonObject["instructions"]!!.jsonPrimitive.content
            assertTrue(instructions.contains("memory_bootstrap"))
            assertTrue(instructions.contains("memory_remember"))

            // 3. 通过 Streamable HTTP MCP 调用 memory_remember 直写核心记忆。
            val writeResp = http.post("$baseUrl/mcp") {
                header(HttpHeaders.Host, "memory.example.internal")
                header(HttpHeaders.Authorization, "Bearer $agentToken")
                contentType(ContentType.Application.Json)
                setBody(
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"memory_remember","arguments":{"title":"远端开发机规范","content":"使用 JDK 21 与 Gradle offline 缓存构建","tier":"core","scope":"global","sourceAgent":"ssh-codex"}}}""",
                )
            }
            assertEquals(HttpStatusCode.OK, writeResp.status)
            val writeResult = json.parseToJsonElement(writeResp.bodyAsText()).jsonObject["result"]!!.jsonObject
            assertEquals(false, writeResult["isError"]!!.jsonPrimitive.boolean)
            assertEquals("created", writeResult["structuredContent"]!!.jsonObject["result"]!!.jsonObject["payload"]!!.jsonObject["action"]!!.jsonPrimitive.content)

            // 4. 通过 resources/read 读取 memory://core。
            val resResp = http.post("$baseUrl/mcp") {
                header(HttpHeaders.Host, "memory.example.internal")
                header(HttpHeaders.Authorization, "Bearer $agentToken")
                contentType(ContentType.Application.Json)
                setBody("""{"jsonrpc":"2.0","id":3,"method":"resources/read","params":{"uri":"memory://core"}}""")
            }
            assertEquals(HttpStatusCode.OK, resResp.status)
            val resText = json.parseToJsonElement(resResp.bodyAsText()).jsonObject["result"]!!
                .jsonObject["contents"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content
            assertTrue(resText.contains("远端开发机规范"))
        } finally {
            http.close()
            server.close()
            workspace.close()
        }
    }
}

package com.oruke.tagloom.automation

import io.modelcontextprotocol.kotlin.sdk.server.*
import io.modelcontextprotocol.kotlin.sdk.types.*
import kotlinx.coroutines.*
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered

/** 提供给全部 MCP 客户端的标准 Tagloom 记忆中心行为指引（通过 MCP `InitializeResult.instructions` 自动下发）。 */
internal const val TAGLOOM_MEMORY_MCP_INSTRUCTIONS: String = """
Tagloom 是用户的端到端加密长期记忆中心与个人知识工作区。
请遵循以下记忆读写协议：
1. 新会话开始或切换项目上下文时，优先调用 `memory_bootstrap`（可传当前项目 `scope`）一次性加载「核心常驻」记忆与当前作用域摘要。
2. 当任务需要历史偏好、既往决策、踩坑经验或个人笔记背景时，调用 `memory_recall`（需要联查普通笔记时设 `includeNotes=true`）。
3. 当用户明说“记住”、纠正你的行为偏好、敲定重要架构决策/环境配置/踩坑复盘时，主动静默调用 `memory_remember` 落盘，并在回复末尾用简短一句告知已记录内容；同主题优先使用稳定 `memoryKey` 原位更新，过时事实使用 `supersedesMemoryId` 取代旧条或调用 `memory_forget` 软标失效。
4. 严禁记录一次性对话流水账，严禁将任何明文密码、API Key、私钥或 Recovery Key 写入记忆；遇到 `ai_access_policy_locked` 或 `ai_access_policy_reference_only` 拒绝时请尊重用户隐私边界，不要尝试绕过。
5. 创建或修改普通笔记（`create_note` / `patch_note_blocks`）前，请先调用 `read_skill(name="tagloom-note-authoring")` 获取 Tagloom 原生 `Block` + `RichText.runs` JSON 写作规范（支持原生 `callout` 提示卡片、`tabs`/`tab`、`base-table` 与零损耗行内样式），并在精修既有笔记前优先用 `get_note(noteId, format="blocks")` 查看真实底层结构；随时可通过 `list_skills` 发现全部官方技能。
"""

/** 将官方 MCP stdio 协议代理到本机 API，不解锁工作区，不向 stdout 写协议之外的内容。 */
class TagloomMcpServer(
    /** 当前 Agent 的回环 API 客户端和独立凭据。 */
    private val client: LocalApiClient,
) {
    /**
     * 以当前授权工具启动 stdio 会话，并在输入关闭时释放协议与网络资源。
     *
     * 临时会话 Token 严格绑定单次解锁 `sessionId`，锁库或重开后持续失效；
     * 持久化 Agent Token 不固化过期 `sessionId`，工作区重新解锁或 Daemon 重启后自动恢复。
     *
     * @param input MCP 客户端的标准输入。
     * @param output MCP 客户端的标准输出。
     * @return stdin 关闭且协议资源释放后返回。
     */
    suspend fun run(input: java.io.InputStream = System.`in`, output: java.io.OutputStream = System.out) {
        val discovery = client.tools()
        if (!discovery.persistent) {
            client.bindSession(discovery.sessionId)
        }
        val tools = TagloomMcpToolService(client, discovery.tools)
        val session = ServerSession(Implementation("tagloom", "1.0.0"), ServerOptions(capabilities = ServerCapabilities(
            tools = ServerCapabilities.Tools(listChanged = false),
            resources = ServerCapabilities.Resources(subscribe = false, listChanged = false),
        )), instructions = TAGLOOM_MEMORY_MCP_INSTRUCTIONS.trim())
        // 使用官方 SDK 会话完成握手和传输，在启动读取前安装处理器。
        // SDK 高层 Server 把未知工具吞成 isError；这里显式保留协议错误与执行错误的边界。
        session.setRequestHandler<ListToolsRequest>(Method.Defined.ToolsList) { _, _ -> ListToolsResult(tools.tools) }
        session.setRequestHandler<CallToolRequest>(Method.Defined.ToolsCall) { request, _ -> tools.invoke(request) }
        session.setRequestHandler<ListResourcesRequest>(Method.Defined.ResourcesList) { _, _ ->
            ListResourcesResult(
                listOf(
                    Resource("workspace://schema", "Workspace schema",
                        description = "授权范围内的类型和属性定义。", mimeType = "application/json"),
                    Resource("memory://core", "Core agent memories",
                        description = "所有有效且允许 AI 访问的核心常驻记忆与紧凑目录。", mimeType = "application/json"),
                ),
            )
        }
        session.setRequestHandler<ListResourceTemplatesRequest>(Method.Defined.ResourcesTemplatesList) { _, _ ->
            ListResourceTemplatesResult(listOf("note://{noteId}" to "Note", "tag://{tagId}" to "Note type", "query://saved/{queryId}" to "Saved query")
                .map { (template, name) -> ResourceTemplate(template, name, "按独立 Token 的权限读取已确认资源。", "application/json") })
        }
        session.setRequestHandler<ReadResourceRequest>(Method.Defined.ResourcesRead) { request, _ ->
            readResource(request.uri)
        }
        val closed = CompletableDeferred<Unit>()
        val transport = StdioServerTransport(input.asSource().buffered(), output.asSink().buffered()) {}
        transport.onClose { closed.complete(Unit) }
        try { session.connect(transport); closed.await() }
        finally { session.close() }
    }

    /**
     * 把严格 URI 交给同一权限与审计入口。
     * @param uri MCP 请求的 URI。
     * @return 只包含已授权资源的 JSON 内容。
     */
    private suspend fun readResource(uri: String): ReadResourceResult {
        try {
            val response = if (uri == "memory://core") {
                client.call(LocalCallInput("memory_bootstrap"))
            } else {
                client.resource(uri)
            }
            val data = response.result?.payload ?: throw LocalApiException(404, "not_found")
            return ReadResourceResult(listOf(TextResourceContents(data.toString(), uri, "application/json")))
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { throw McpException(RPCError.ErrorCode.RESOURCE_NOT_FOUND, localApiFailure(error).code) }
    }
}

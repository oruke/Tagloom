package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AgentReadToolCatalog
import com.oruke.tagloom.core.ai.AgentWebToolCatalog
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiChatMessage
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiFinishReason
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.ai.AiStreamEvent
import com.oruke.tagloom.core.ai.AiStreamRequest
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.ai.AiToolCall
import com.oruke.tagloom.core.ai.AiToolDefinition
import com.oruke.tagloom.core.external.ExternalToolArguments
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 通过真实回环 TCP HTTP/SSE 服务验证 Google Gemini 原生协议与 Anthropic Messages 原生协议的
 * 认证头隔离、流式思考与正文分离、工具调用及 `thoughtSignature` 透传、缓存 Token 统计与模型目录拉取。
 */
class GeminiAndAnthropicStreamAdaptersTest {
    /** 验证 Gemini 2.5 原生流式解析思考链、正文、工具调用与 `thoughtSignature`，并在续轮原样回传。 */
    @Test
    fun streamsGeminiNativeThinkingToolCallThoughtSignatureAndFollowupTurn() = runBlocking {
        withLoopbackServer { server, baseUrl ->
            var firstRequestAuthHeader: String? = null
            var firstRequestGoogKey: String? = null
            var firstRequestQuery: String? = null
            val capturedBodies = mutableListOf<String>()

            server.createContext("/v1beta/models/gemini-2.5-pro:streamGenerateContent") { exchange ->
                val bodyText = exchange.requestBody.readBytes().decodeToString()
                capturedBodies += bodyText
                if (capturedBodies.size == 1) {
                    firstRequestAuthHeader = exchange.requestHeaders.getFirst("Authorization")
                    firstRequestGoogKey = exchange.requestHeaders.getFirst("x-goog-api-key")
                    firstRequestQuery = exchange.requestURI.rawQuery
                    val sse = buildString {
                        appendLine("""data: {"candidates":[{"content":{"role":"model","parts":[{"text":"先检索知识库","thought":true}]}}]}""")
                        appendLine()
                        appendLine("""data: {"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"gcall_1","name":"search_notes","args":{"query":"同步"}},"thoughtSignature":"sig_gemini_opaque_v3"}]}}]}""")
                        appendLine()
                        appendLine("""data: {"candidates":[{"content":{"role":"model","parts":[]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":1200,"cachedContentTokenCount":800,"candidatesTokenCount":90,"thoughtsTokenCount":30}}""")
                        appendLine()
                    }
                    sendSse(exchange, sse)
                } else {
                    val sse = buildString {
                        appendLine("""data: {"candidates":[{"content":{"role":"model","parts":[{"text":"根据检索结果完成整理。"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":1500,"cachedContentTokenCount":1000,"candidatesTokenCount":60,"thoughtsTokenCount":0}}""")
                        appendLine()
                    }
                    sendSse(exchange, sse)
                }
            }

            val port = JvmKtorAiStreamPortFactory.create()
            try {
                val connection = AiProviderConnection(
                    connectionId = "conn-gemini",
                    name = "Google Gemini",
                    baseUrl = "$baseUrl/v1beta",
                    protocol = AiProtocolKind.GEMINI_NATIVE,
                    authMode = AiAuthMode.KEYSTORE,
                )
                val tool = AiToolDefinition(
                    name = "search_notes",
                    description = "Search workspace notes",
                    parametersSchema = buildJsonObject {
                        put("\$schema", "https://json-schema.org/draft/2020-12/schema")
                        put("type", "object")
                        put("additionalProperties", false)
                        put("properties", buildJsonObject {
                            put("query", buildJsonObject { put("type", "string") })
                        })
                    },
                )

                val firstEvents = mutableListOf<AiStreamEvent>()
                port.stream(
                    AiStreamRequest(
                        connection = connection,
                        resolvedApiKey = "sample-gemini-token",
                        modelId = "models/gemini-2.5-pro",
                        messages = listOf(
                            AiChatMessage(AiChatRole.SYSTEM, "你是谨慎的知识库助手"),
                            AiChatMessage(AiChatRole.USER, "查一下同步方案"),
                        ),
                        tools = listOf(tool),
                        thinkingEffort = AiThinkingEffort.MEDIUM,
                    ),
                ).collect { firstEvents += it }

                assertNull(firstRequestAuthHeader)
                assertEquals("sample-gemini-token", firstRequestGoogKey)
                assertEquals("alt=sse", firstRequestQuery)

                val firstPayload = CanonicalJson.format.parseToJsonElement(capturedBodies[0]).jsonObject
                val genConfig = firstPayload["generationConfig"]?.jsonObject
                val thinkingConfig = genConfig?.get("thinkingConfig")?.jsonObject
                assertEquals(8_192, (thinkingConfig?.get("thinkingBudget") as? JsonPrimitive)?.intOrNull)
                assertEquals(
                    "true",
                    (thinkingConfig?.get("includeThoughts") as? JsonPrimitive)?.contentOrNull,
                )
                val declParams = firstPayload["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!
                    .jsonArray[0].jsonObject["parameters"]!!.jsonObject
                assertFalse("\$schema" in declParams)
                assertFalse("additionalProperties" in declParams)

                assertEquals(
                    listOf("先检索知识库"),
                    firstEvents.filterIsInstance<AiStreamEvent.ThinkingDelta>().map { it.text },
                )
                val readyCall = firstEvents.filterIsInstance<AiStreamEvent.ToolCallReady>().single().toolCall
                assertEquals("gcall_1", readyCall.callId)
                assertEquals("search_notes", readyCall.name)
                assertEquals("sig_gemini_opaque_v3", readyCall.thoughtSignature)
                val completed = firstEvents.filterIsInstance<AiStreamEvent.Completed>().single()
                assertEquals(AiFinishReason.TOOL_CALLS, completed.finishReason)
                assertEquals(400, completed.usage?.uncachedInputTokens)
                assertEquals(800, completed.usage?.cacheReadTokens)
                assertEquals(120, completed.usage?.outputTokens)
                assertEquals(30, completed.usage?.reasoningTokens)

                // 步骤 2：验证续轮请求原样回传 thoughtSignature，且多条连续工具结果合并进同一 user 轮次。
                val secondEvents = mutableListOf<AiStreamEvent>()
                port.stream(
                    AiStreamRequest(
                        connection = connection,
                        resolvedApiKey = "sample-gemini-token",
                        modelId = "gemini-2.5-pro",
                        messages = listOf(
                            AiChatMessage(AiChatRole.USER, "查一下同步方案"),
                            AiChatMessage(AiChatRole.ASSISTANT, "", toolCalls = listOf(readyCall)),
                            AiChatMessage(AiChatRole.TOOL, """{"hits":2}""", toolCallId = "gcall_1", toolName = "search_notes"),
                            AiChatMessage(AiChatRole.TOOL, "plain summary", toolCallId = "gcall_2", toolName = "read_note"),
                        ),
                        tools = listOf(tool),
                    ),
                ).collect { secondEvents += it }

                val secondPayload = CanonicalJson.format.parseToJsonElement(capturedBodies[1]).jsonObject
                val contents = secondPayload["contents"]!!.jsonArray
                assertEquals(3, contents.size)
                val modelPart = contents[1].jsonObject["parts"]!!.jsonArray[0].jsonObject
                assertEquals(
                    "sig_gemini_opaque_v3",
                    (modelPart["thoughtSignature"] as? JsonPrimitive)?.contentOrNull,
                )
                val toolTurnParts = contents[2].jsonObject["parts"]!!.jsonArray
                assertEquals("user", (contents[2].jsonObject["role"] as? JsonPrimitive)?.contentOrNull)
                assertEquals(2, toolTurnParts.size)
                assertEquals(
                    "根据检索结果完成整理。",
                    secondEvents.filterIsInstance<AiStreamEvent.TextDelta>().joinToString("") { it.text },
                )
            } finally {
                port.close()
            }
        }
    }

    /** 验证 Gemini 3 使用 `thinkingLevel` 参数，且 `/models` 原生目录正确读取 `inputTokenLimit` 并过滤非生成模型。 */
    @Test
    fun listsGeminiNativeModelsWithNativeContextLimitAndEncodesGemini3ThinkingLevel() = runBlocking {
        withLoopbackServer { server, baseUrl ->
            var capturedLevel: String? = null
            server.createContext("/v1beta/models") { exchange ->
                val payload = """
                    {
                      "models": [
                        {
                          "name": "models/gemini-3-flash-preview",
                          "displayName": "Gemini 3 Flash Preview",
                          "inputTokenLimit": 1048576,
                          "thinking": true,
                          "supportedGenerationMethods": ["generateContent", "countTokens"]
                        },
                        {
                          "name": "models/text-embedding-004",
                          "displayName": "Text Embedding 004",
                          "inputTokenLimit": 2048,
                          "supportedGenerationMethods": ["embedContent"]
                        }
                      ]
                    }
                """.trimIndent()
                sendJson(exchange, payload)
            }
            server.createContext("/v1beta/models/gemini-3-flash-preview:streamGenerateContent") { exchange ->
                val body = CanonicalJson.format.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
                capturedLevel = (body["generationConfig"]?.jsonObject?.get("thinkingConfig")
                    ?.jsonObject?.get("thinkingLevel") as? JsonPrimitive)?.contentOrNull
                sendSse(
                    exchange,
                    """data: {"candidates":[{"content":{"role":"model","parts":[{"text":"ok"}]},"finishReason":"STOP"}]}""" + "\n\n",
                )
            }

            val port = JvmKtorAiStreamPortFactory.create()
            try {
                val connection = AiProviderConnection(
                    connectionId = "conn-gemini-3",
                    name = "Gemini Proxy",
                    baseUrl = "$baseUrl/v1beta",
                    protocol = AiProtocolKind.GEMINI_NATIVE,
                    authMode = AiAuthMode.KEYSTORE,
                )
                val models = port.listModels(connection, "sample-gemini-token")
                assertEquals(1, models.size)
                assertEquals("gemini-3-flash-preview", models.single().modelId)
                assertEquals("Gemini 3 Flash Preview", models.single().displayName)
                assertEquals(1_048_576, models.single().suggestedContextWindowTokens)
                assertEquals(3, models.single().suggestedThinkingEfforts.size)

                port.stream(
                    AiStreamRequest(
                        connection = connection,
                        resolvedApiKey = "sample-gemini-token",
                        modelId = "gemini-3-flash-preview",
                        messages = listOf(AiChatMessage(AiChatRole.USER, "ping")),
                        thinkingEffort = AiThinkingEffort.HIGH,
                    ),
                ).collect { }
                assertEquals("HIGH", capturedLevel)
            } finally {
                port.close()
            }
        }
    }

    /** 验证 Anthropic Messages 原生流式适配器、请求头、扩展思考约束、分片工具入参与 `/models` 拉取。 */
    @Test
    fun streamsAnthropicMessagesWithThinkingToolUseCachedUsageAndModelListing() = runBlocking {
        withLoopbackServer { server, baseUrl ->
            var capturedApiKey: String? = null
            var capturedVersion: String? = null
            var capturedAuthHeader: String? = null
            var capturedRequestBody: JsonObject? = null

            server.createContext("/v1/messages") { exchange ->
                capturedApiKey = exchange.requestHeaders.getFirst("x-api-key")
                capturedVersion = exchange.requestHeaders.getFirst("anthropic-version")
                capturedAuthHeader = exchange.requestHeaders.getFirst("Authorization")
                capturedRequestBody = CanonicalJson.format
                    .parseToJsonElement(exchange.requestBody.readBytes().decodeToString())
                    .jsonObject
                val sse = buildString {
                    appendLine("event: message_start")
                    appendLine("""data: {"type":"message_start","message":{"usage":{"input_tokens":300,"cache_creation_input_tokens":100,"cache_read_input_tokens":600,"output_tokens":1}}}""")
                    appendLine()
                    appendLine("event: content_block_start")
                    appendLine("""data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""")
                    appendLine()
                    appendLine("event: content_block_delta")
                    appendLine("""data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"检查笔记引用范围"}}""")
                    appendLine()
                    appendLine("event: content_block_stop")
                    appendLine("""data: {"type":"content_block_stop","index":0}""")
                    appendLine()
                    appendLine("event: content_block_start")
                    appendLine("""data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""")
                    appendLine()
                    appendLine("event: content_block_delta")
                    appendLine("""data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"马上检索。"}}""")
                    appendLine()
                    appendLine("event: content_block_stop")
                    appendLine("""data: {"type":"content_block_stop","index":1}""")
                    appendLine()
                    appendLine("event: content_block_start")
                    appendLine("""data: {"type":"content_block_start","index":2,"content_block":{"type":"tool_use","id":"toolu_01","name":"search_notes","input":{}}}""")
                    appendLine()
                    appendLine("event: content_block_delta")
                    appendLine("""data: {"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{\"q\":"}}""")
                    appendLine()
                    appendLine("event: content_block_delta")
                    appendLine("""data: {"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"\"tagloom\"}"}}""")
                    appendLine()
                    appendLine("event: content_block_stop")
                    appendLine("""data: {"type":"content_block_stop","index":2}""")
                    appendLine()
                    appendLine("event: message_delta")
                    appendLine("""data: {"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":85}}""")
                    appendLine()
                    appendLine("event: message_stop")
                    appendLine("""data: {"type":"message_stop"}""")
                    appendLine()
                }
                sendSse(exchange, sse)
            }
            server.createContext("/v1/models") { exchange ->
                sendJson(
                    exchange,
                    """{"data":[{"id":"claude-sonnet-4-5","display_name":"Claude Sonnet 4.5"}]}""",
                )
            }

            val port = JvmKtorAiStreamPortFactory.create()
            try {
                val connection = AiProviderConnection(
                    connectionId = "conn-anthropic",
                    name = "Anthropic",
                    baseUrl = "$baseUrl/v1",
                    protocol = AiProtocolKind.ANTHROPIC_MESSAGES,
                    authMode = AiAuthMode.KEYSTORE,
                )
                val models = port.listModels(connection, "sample-anthropic-key")
                assertEquals(1, models.size)
                assertEquals("claude-sonnet-4-5", models.single().modelId)
                assertEquals("Claude Sonnet 4.5", models.single().displayName)
                assertEquals(200_000, models.single().suggestedContextWindowTokens)

                val events = mutableListOf<AiStreamEvent>()
                port.stream(
                    AiStreamRequest(
                        connection = connection,
                        resolvedApiKey = "sample-anthropic-key",
                        modelId = "claude-sonnet-4-5",
                        messages = listOf(
                            AiChatMessage(AiChatRole.SYSTEM, "保持引用可追溯"),
                            AiChatMessage(AiChatRole.USER, "找一下 Tagloom 架构"),
                            AiChatMessage(
                                AiChatRole.ASSISTANT,
                                "",
                                toolCalls = listOf(AiToolCall("toolu_prev", "list_tags", "{}")),
                            ),
                            AiChatMessage(AiChatRole.TOOL, "[]", toolCallId = "toolu_prev", toolName = "list_tags"),
                        ),
                        thinkingEffort = AiThinkingEffort.LOW,
                        temperature = 0.2,
                    ),
                ).collect { events += it }

                assertEquals("sample-anthropic-key", capturedApiKey)
                assertEquals(AnthropicMessagesCodec.ANTHROPIC_VERSION, capturedVersion)
                assertNull(capturedAuthHeader)
                assertFalse("temperature" in capturedRequestBody!!)
                assertTrue("thinking" in capturedRequestBody!!)

                assertEquals(
                    listOf("检查笔记引用范围"),
                    events.filterIsInstance<AiStreamEvent.ThinkingDelta>().map { it.text },
                )
                assertEquals(
                    listOf("马上检索。"),
                    events.filterIsInstance<AiStreamEvent.TextDelta>().map { it.text },
                )
                val toolCall = events.filterIsInstance<AiStreamEvent.ToolCallReady>().single().toolCall
                assertEquals("toolu_01", toolCall.callId)
                assertEquals("search_notes", toolCall.name)
                assertEquals("""{"q":"tagloom"}""", toolCall.argumentsJson)

                val completed = events.filterIsInstance<AiStreamEvent.Completed>().single()
                assertEquals(AiFinishReason.TOOL_CALLS, completed.finishReason)
                assertEquals(400, completed.usage?.uncachedInputTokens)
                assertEquals(600, completed.usage?.cacheReadTokens)
                assertEquals(85, completed.usage?.outputTokens)
            } finally {
                port.close()
            }
        }
    }

    /** 验证内置全部工具目录编码为 Gemini 原生声明时不含 `uniqueItems`、空 `OBJECT.properties` 或误删 `title` 参数，并兼容 JSON 字符串属性入参。 */
    @Test
    fun encodesAllBuiltinAgentToolsForGeminiWithoutSchemaViolations() {
        val allTools = AgentReadToolCatalog.allDefinitions +
            AgentReadToolCatalog.directMemoryWriteDefinitions +
            AgentWebToolCatalog.definitions
        val encoded = GeminiNativeCodec.encodeRequest(
            AiStreamRequest(
                connection = AiProviderConnection(
                    connectionId = "conn-gemini",
                    name = "Gemini",
                    baseUrl = "https://generativelanguage.googleapis.com/v1beta",
                    protocol = AiProtocolKind.GEMINI_NATIVE,
                    authMode = AiAuthMode.KEYSTORE,
                ),
                resolvedApiKey = "sample-token",
                modelId = "gemini-3-pro",
                messages = listOf(AiChatMessage(AiChatRole.USER, "优化这段笔记")),
                tools = allTools,
                thinkingEffort = AiThinkingEffort.HIGH,
            ),
        )
        val root = CanonicalJson.format.parseToJsonElement(encoded).jsonObject
        val declarations = root["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals(allTools.size, declarations.size)

        val byName = declarations.associate {
            val obj = it.jsonObject
            (obj["name"] as JsonPrimitive).content to obj
        }

        // 1. 零参工具 get_workspace_schema 必须省略 parameters
        assertFalse("parameters" in byName.getValue("get_workspace_schema"))

        // 2. create_note 与 update_note_metadata 的参数名 "title" 必须原样保留在 properties 中
        val createProps = byName.getValue("create_note")["parameters"]!!.jsonObject["properties"]!!.jsonObject
        assertTrue("title" in createProps)
        assertEquals("string", (createProps["propertyUpdates"]!!.jsonObject["type"] as JsonPrimitive).content)
        val metaProps = byName.getValue("update_note_metadata")["parameters"]!!.jsonObject["properties"]!!.jsonObject
        assertTrue("title" in metaProps)
        assertEquals("string", (metaProps["propertyUpdates"]!!.jsonObject["type"] as JsonPrimitive).content)
        val queryProps = byName.getValue("query_notes")["parameters"]!!.jsonObject["properties"]!!.jsonObject
        assertEquals("string", (queryProps["properties"]!!.jsonObject["type"] as JsonPrimitive).content)

        // 3. 递归巡检所有函数声明：禁止出现 uniqueItems / additionalProperties / default / 空 object
        val forbiddenKeys = setOf("uniqueItems", "additionalProperties", "\$schema", "default")
        fun assertValidGeminiSchemaNode(node: JsonElement, path: String) {
            if (node is JsonObject) {
                forbiddenKeys.forEach { bad ->
                    assertFalse(bad in node, "Found unsupported Gemini key '$bad' at $path")
                }
                val typeStr = (node["type"] as? JsonPrimitive)?.contentOrNull?.lowercase()
                if (typeStr == "object") {
                    val props = node["properties"] as? JsonObject
                    assertTrue(props != null && props.isNotEmpty(), "Found empty OBJECT properties at $path")
                    props.forEach { (propName, propSchema) ->
                        assertValidGeminiSchemaNode(propSchema, "$path.properties.$propName")
                    }
                }
                node["items"]?.let { assertValidGeminiSchemaNode(it, "$path.items") }
            }
        }
        declarations.forEach { elem ->
            val decl = elem.jsonObject
            val name = (decl["name"] as JsonPrimitive).content
            decl["parameters"]?.let { assertValidGeminiSchemaNode(it, name) }
        }

        // 4. 验证 ExternalToolArguments.optionalJsonObject 同时兼容原生对象与 JSON 字符串
        val fromObject = ExternalToolArguments.optionalJsonObject(
            buildJsonObject { put("propertyUpdates", buildJsonObject { put("p1", "done") }) },
            "propertyUpdates",
        )
        assertNotNull(fromObject)
        assertEquals("done", (fromObject["p1"] as JsonPrimitive).content)

        val fromJsonString = ExternalToolArguments.optionalJsonObject(
            buildJsonObject { put("propertyUpdates", """{"p1":"done"}""") },
            "propertyUpdates",
        )
        assertNotNull(fromJsonString)
        assertEquals("done", (fromJsonString["p1"] as JsonPrimitive).content)
    }

    /** 验证非 2xx 错误响应仅提取严格白名单内的上游错误标签（如 `INVALID_ARGUMENT`），绝不泄露自由文本正文。 */
    @Test
    fun extractsSanitizedUpstreamErrorTagOnNon2xxWithoutLeakingBody() = runBlocking {
        withLoopbackServer { server, baseUrl ->
            server.createContext("/v1beta/models/gemini-4:streamGenerateContent") { exchange ->
                val body = """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"SECRET_NOTE_TEXT_MUST_NOT_LEAK"}}""".encodeToByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
                exchange.sendResponseHeaders(400, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }

            val port = JvmKtorAiStreamPortFactory.create()
            try {
                val error = assertFailsWith<AiProviderException> {
                    port.stream(
                        AiStreamRequest(
                            connection = AiProviderConnection(
                                connectionId = "conn-gemini",
                                name = "Gemini",
                                baseUrl = "$baseUrl/v1beta",
                                protocol = AiProtocolKind.GEMINI_NATIVE,
                                authMode = AiAuthMode.KEYSTORE,
                            ),
                            resolvedApiKey = "sample-token",
                            modelId = "gemini-4",
                            messages = listOf(AiChatMessage(AiChatRole.USER, "hello")),
                        ),
                    ).collect {}
                }
                assertEquals(AiErrorKind.INVALID_REQUEST, error.kind)
                assertEquals(400, error.statusCode)
                assertEquals("http_400_INVALID_ARGUMENT", error.diagnosticCode)
                assertFalse(error.message.orEmpty().contains("SECRET_NOTE_TEXT"))
            } finally {
                port.close()
            }
        }
    }

    /**
     * 启动仅监听 `127.0.0.1` 的临时回环 HTTP 服务并在测试结束时关闭。
     *
     * @param block 接收服务端实例与基础地址的测试回调。
     */
    private suspend fun withLoopbackServer(block: suspend (HttpServer, String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.start()
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        try {
            block(server, baseUrl)
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    /**
     * 返回标准 UTF-8 SSE 响应流。
     *
     * @param exchange HTTP 交换上下文。
     * @param body 完整 SSE 文本。
     */
    private fun sendSse(exchange: HttpExchange, body: String) {
        val bytes = body.encodeToByteArray()
        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    /**
     * 返回标准 UTF-8 JSON 响应。
     *
     * @param exchange HTTP 交换上下文。
     * @param body JSON 正文。
     */
    private fun sendJson(exchange: HttpExchange, body: String) {
        val bytes = body.encodeToByteArray()
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }
}

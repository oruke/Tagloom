package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiEmbeddingRequest
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * 使用真实本机回环 HTTP 服务器验证 [KtorAiEmbeddingPort] 对 OpenAI 兼容与 Gemini 原生 Embedding 协议的适配。
 */
class KtorAiEmbeddingPortTest {
    /**
     * 验证 OpenAI 兼容 `/embeddings`（含乱序 `index` 还原与本地免密模式）以及 Gemini `:batchEmbedContents` 与 `x-goog-api-key`。
     */
    @Test
    fun supportsOpenAiCompatibleAndGeminiBatchEmbeddings() = runBlocking {
        var lastOpenAiBody = ""
        var lastGeminiKey = ""
        var lastGeminiBody = ""

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/embeddings") { exchange ->
            lastOpenAiBody = exchange.requestBody.readBytes().decodeToString()
            // 故意乱序返回 index=1 在前、index=0 在后，验证客户端按 index 严格对齐输入顺序。
            val payload = """
                {
                  "data": [
                    {"index": 1, "embedding": [0.0, 1.0, 0.5]},
                    {"index": 0, "embedding": [1.0, 0.0, 0.25]}
                  ]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.createContext("/v1beta/models/text-embedding-004:batchEmbedContents") { exchange ->
            lastGeminiKey = exchange.requestHeaders.getFirst("x-goog-api-key").orEmpty()
            lastGeminiBody = exchange.requestBody.readBytes().decodeToString()
            val payload = """
                {
                  "embeddings": [
                    {"values": [0.2, 0.8]},
                    {"values": [0.9, 0.1]}
                  ]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            val port = server.address.port
            val embeddingPort = JvmKtorAiStreamPortFactory.createEmbeddingPort()

            // 步骤 1：验证本地免密 OpenAI 兼容端点（如 Ollama /v1）与乱序 index 对齐。
            val openAiConn = AiProviderConnection(
                connectionId = "conn-ollama",
                name = "Local Ollama",
                baseUrl = "http://127.0.0.1:$port/v1",
                protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                authMode = AiAuthMode.NONE,
            )
            val openAiVectors = embeddingPort.embed(
                AiEmbeddingRequest(
                    connection = openAiConn,
                    modelId = "nomic-embed-text",
                    inputs = listOf("第一条记忆", "第二条记忆"),
                    resolvedApiKey = null,
                    dimensions = 3,
                ),
            )
            assertEquals(2, openAiVectors.size)
            assertContentEquals(floatArrayOf(1.0f, 0.0f, 0.25f), openAiVectors[0])
            assertContentEquals(floatArrayOf(0.0f, 1.0f, 0.5f), openAiVectors[1])
            assertTrue(lastOpenAiBody.contains("\"dimensions\":3"))

            // 步骤 2：验证 Gemini 原生批量接口、`x-goog-api-key` 请求头与 `outputDimensionality`。
            val geminiConn = AiProviderConnection(
                connectionId = "conn-gemini",
                name = "Gemini Local Mock",
                baseUrl = "http://127.0.0.1:$port/v1beta",
                protocol = AiProtocolKind.GEMINI_NATIVE,
                authMode = AiAuthMode.KEYSTORE,
            )
            val geminiVectors = embeddingPort.embed(
                AiEmbeddingRequest(
                    connection = geminiConn,
                    modelId = "text-embedding-004",
                    inputs = listOf("偏好 A", "偏好 B"),
                    resolvedApiKey = "test-placeholder-gemini-key",
                    dimensions = 2,
                ),
            )
            assertEquals("test-placeholder-gemini-key", lastGeminiKey)
            assertTrue(lastGeminiBody.contains("\"outputDimensionality\":2"))
            assertContentEquals(floatArrayOf(0.2f, 0.8f), geminiVectors[0])
            assertContentEquals(floatArrayOf(0.9f, 0.1f), geminiVectors[1])
        } finally {
            server.stop(0)
        }
    }
}

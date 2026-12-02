package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiEmbeddingPort
import com.oruke.tagloom.core.ai.AiEmbeddingRequest
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.ai.WorkspaceConfigValidator
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Url
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 基于 Ktor 实现的跨平台文本 Embedding 适配器。
 *
 * 自动复用用户已配置的 [AiProviderConnection]：
 * - `OPENAI_CHAT_COMPLETIONS` / `OPENAI_RESPONSES`：调用 `$baseUrl/embeddings`（覆盖 OpenAI、Ollama `/v1`、SiliconFlow 等兼容服务）；
 * - `GEMINI_NATIVE`：调用 `$baseUrl/models/{model}:embedContent` 或 `:batchEmbedContents`；
 * - 绝不在异常消息中携带 API Key、URL 或明文笔记正文。
 */
class KtorAiEmbeddingPort(
    /** 已关闭重定向并配置超时的 Ktor 客户端。 */
    private val httpClient: HttpClient,
) : AiEmbeddingPort {
    /**
     * 为输入文本批量计算浮点语义向量，返回列表顺序与 [request.inputs] 严格一致。
     *
     * @param request 经隐私策略检查后的 Embedding 请求。
     * @return 与输入等长的浮点向量数组列表。
     */
    override suspend fun embed(request: AiEmbeddingRequest): List<FloatArray> {
        if (request.inputs.isEmpty()) return emptyList()
        require(request.modelId.isNotBlank()) { "Embedding 模型 ID 不能为空" }
        val baseUrl = validateAndNormalizeBaseUrl(request.connection, request.resolvedApiKey)
        return when (request.connection.protocol) {
            AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            AiProtocolKind.OPENAI_RESPONSES,
            -> embedOpenAiCompatible(baseUrl, request)

            AiProtocolKind.GEMINI_NATIVE -> embedGeminiNative(baseUrl, request)
            AiProtocolKind.ANTHROPIC_MESSAGES -> throw AiProviderException(
                kind = AiErrorKind.INVALID_REQUEST,
                diagnosticCode = "anthropic_embedding_unsupported",
            )
        }
    }

    /**
     * 调用 OpenAI 兼容 `/embeddings` 接口并按响应 `index` 字段稳定排序。
     *
     * @param baseUrl 已校验规范化的端点根地址。
     * @param request Embedding 请求。
     * @return 按输入顺序排列的向量列表。
     */
    private suspend fun embedOpenAiCompatible(
        baseUrl: String,
        request: AiEmbeddingRequest,
    ): List<FloatArray> {
        val body = buildJsonObject {
            put("model", request.modelId.trim())
            put(
                "input",
                buildJsonArray {
                    request.inputs.forEach { add(JsonPrimitive(it)) }
                },
            )
            request.dimensions?.let { put("dimensions", it) }
        }
        val responseText = executeJsonPost(
            url = "$baseUrl/embeddings",
            connection = request.connection,
            resolvedApiKey = request.resolvedApiKey,
            bodyJson = Json.encodeToString(JsonObject.serializer(), body),
        )
        val root = parseJsonObject(responseText)
        val dataArray = root["data"] as? JsonArray
            ?: throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "embedding_data_missing")
        val indexed = dataArray.mapIndexed { fallbackIdx, element ->
            val obj = element.jsonObject
            val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: fallbackIdx
            val values = parseFloatArray(obj["embedding"] as? JsonArray)
            idx to values
        }.sortedBy { it.first }
        if (indexed.size != request.inputs.size) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "embedding_count_mismatch")
        }
        return indexed.map { it.second }
    }

    /**
     * 调用 Google Gemini 原生 `:embedContent`（单条）或 `:batchEmbedContents`（多条）。
     *
     * @param baseUrl 已校验规范化的 Gemini 端点根地址。
     * @param request Embedding 请求。
     * @return 按输入顺序排列的向量列表。
     */
    private suspend fun embedGeminiNative(
        baseUrl: String,
        request: AiEmbeddingRequest,
    ): List<FloatArray> {
        val normalizedModel = request.modelId.trim().removePrefix("models/")
        val fullModelPath = "models/$normalizedModel"
        if (request.inputs.size == 1) {
            val body = buildGeminiEmbedEntry(fullModelPath, request.inputs.first(), request.dimensions)
            val responseText = executeJsonPost(
                url = "$baseUrl/$fullModelPath:embedContent",
                connection = request.connection,
                resolvedApiKey = request.resolvedApiKey,
                bodyJson = Json.encodeToString(JsonObject.serializer(), body),
            )
            val root = parseJsonObject(responseText)
            val values = parseFloatArray(root["embedding"]?.jsonObject?.get("values") as? JsonArray)
            return listOf(values)
        }
        val body = buildJsonObject {
            put(
                "requests",
                buildJsonArray {
                    request.inputs.forEach { text ->
                        add(buildGeminiEmbedEntry(fullModelPath, text, request.dimensions))
                    }
                },
            )
        }
        val responseText = executeJsonPost(
            url = "$baseUrl/$fullModelPath:batchEmbedContents",
            connection = request.connection,
            resolvedApiKey = request.resolvedApiKey,
            bodyJson = Json.encodeToString(JsonObject.serializer(), body),
        )
        val root = parseJsonObject(responseText)
        val embeddings = root["embeddings"] as? JsonArray
            ?: throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "gemini_embeddings_missing")
        if (embeddings.size != request.inputs.size) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "gemini_embedding_count_mismatch")
        }
        return embeddings.map { item ->
            parseFloatArray(item.jsonObject["values"] as? JsonArray)
        }
    }

    /** 构造单条 Gemini EmbedContent 请求体。 */
    private fun buildGeminiEmbedEntry(
        fullModelPath: String,
        text: String,
        dimensions: Int?,
    ): JsonObject = buildJsonObject {
        put("model", fullModelPath)
        put(
            "content",
            buildJsonObject {
                put(
                    "parts",
                    buildJsonArray {
                        add(buildJsonObject { put("text", text) })
                    },
                )
            },
        )
        dimensions?.let { put("outputDimensionality", it) }
    }

    /**
     * 发送受超时和脱敏错误映射保护的 JSON POST 请求。
     *
     * @param url 完整端点 URL。
     * @param connection Provider 连接配置。
     * @param resolvedApiKey 可选凭据。
     * @param bodyJson 规范化 JSON 请求体。
     * @return 成功响应正文文本。
     */
    private suspend fun executeJsonPost(
        url: String,
        connection: AiProviderConnection,
        resolvedApiKey: String?,
        bodyJson: String,
    ): String {
        val response = try {
            httpClient.post(url) {
                applyHeaders(connection, resolvedApiKey)
                contentType(ContentType.Application.Json)
                setBody(bodyJson)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: HttpRequestTimeoutException) {
            throw AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = "embedding_timeout")
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "embedding_network_error")
        }
        ensureSuccessStatus(response)
        return response.bodyAsText()
    }

    /** 校验连接 Base URL 安全策略与必需凭据。 */
    private fun validateAndNormalizeBaseUrl(
        connection: AiProviderConnection,
        resolvedApiKey: String?,
    ): String {
        if (!WorkspaceConfigValidator.isValidEndpointBaseUrl(connection.baseUrl)) {
            throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "embedding_invalid_base_url")
        }
        val trimmedKey = resolvedApiKey?.trim()?.takeIf { it.isNotEmpty() }
        if (connection.authMode != AiAuthMode.NONE && trimmedKey == null) {
            throw AiProviderException(AiErrorKind.UNAUTHORIZED, diagnosticCode = "embedding_api_key_missing")
        }
        val parsed = Url(connection.baseUrl.trim())
        val isLoopback = parsed.host.lowercase() in setOf("127.0.0.1", "localhost", "::1", "[::1]")
        if (parsed.protocol.name == "http" && !isLoopback && (connection.authMode != AiAuthMode.NONE || trimmedKey != null)) {
            throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "cleartext_http_forbidden_with_credentials")
        }
        return connection.baseUrl.trim().trimEnd('/')
    }

    /** 应用连接超时、协议认证头及非敏感自定义头。 */
    private fun HttpRequestBuilder.applyHeaders(
        connection: AiProviderConnection,
        resolvedApiKey: String?,
    ) {
        val timeoutMillis = connection.timeoutSeconds.coerceIn(5, 120) * 1_000L
        timeout {
            connectTimeoutMillis = minOf(timeoutMillis, 15_000L)
            socketTimeoutMillis = timeoutMillis
            requestTimeoutMillis = timeoutMillis
        }
        if (connection.authMode != AiAuthMode.NONE && !resolvedApiKey.isNullOrBlank()) {
            when (connection.protocol) {
                AiProtocolKind.GEMINI_NATIVE -> header("x-goog-api-key", resolvedApiKey)
                else -> bearerAuth(resolvedApiKey)
            }
        }
        connection.customHeaders.forEach { (key, value) ->
            val trimmedKey = key.trim()
            if (trimmedKey.isNotEmpty() && !trimmedKey.equals("Authorization", ignoreCase = true)) {
                header(trimmedKey, value)
            }
        }
    }

    /** 校验 HTTP 状态码并映射为脱敏 [AiProviderException]。 */
    private fun ensureSuccessStatus(response: HttpResponse) {
        val code = response.status.value
        if (code in 200..299) return
        val kind = when (code) {
            401 -> AiErrorKind.UNAUTHORIZED
            403 -> AiErrorKind.FORBIDDEN
            404 -> AiErrorKind.NOT_FOUND
            429 -> AiErrorKind.RATE_LIMITED
            in 400..499 -> AiErrorKind.INVALID_REQUEST
            else -> AiErrorKind.SERVER_ERROR
        }
        throw AiProviderException(kind = kind, statusCode = code, diagnosticCode = "embedding_http_$code")
    }

    /** 解析 JSON 对象并拦截非法响应体。 */
    private fun parseJsonObject(text: String): JsonObject = try {
        Json.parseToJsonElement(text).jsonObject
    } catch (_: Throwable) {
        throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "embedding_invalid_json")
    }

    /** 将 JSON 数值数组解析为非空有限 `FloatArray`。 */
    private fun parseFloatArray(array: JsonArray?): FloatArray {
        if (array == null || array.isEmpty()) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "embedding_empty_vector")
        }
        val result = FloatArray(array.size)
        for (i in array.indices) {
            val value = array[i].jsonPrimitive.doubleOrNull?.toFloat()
            if (value == null || !value.isFinite()) {
                throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "embedding_invalid_float")
            }
            result[i] = value
        }
        return result
    }
}

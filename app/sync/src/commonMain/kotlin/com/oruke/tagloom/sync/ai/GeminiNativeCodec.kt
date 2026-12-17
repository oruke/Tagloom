package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiChatMessage
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.ai.AiConnectionPresets
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiFinishReason
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.ai.AiRemoteModelInfo
import com.oruke.tagloom.core.ai.AiStreamEvent
import com.oruke.tagloom.core.ai.AiStreamRequest
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.ai.AiTokenUsage
import com.oruke.tagloom.core.ai.AiToolCall
import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 负责 `Google Gemini 原生协议`（`v1beta` `streamGenerateContent?alt=sse` 与 `/models`）的请求编码、
 * 模型目录解析与 SSE 增量状态机。
 *
 * 支持官方端点与自定义反代地址，使用 `x-goog-api-key` 请求头认证，完整透传多步工具调用所需的
 * `thoughtSignature` 思考签名并兼容 Gemini 2.5（`thinkingBudget`）与 Gemini 3+（`thinkingLevel`）。
 */
internal object GeminiNativeCodec {
    /** 本地合成的临时工具调用 ID 前缀；发送回 Gemini 时不伪造远端未下发的 `functionCall.id`。 */
    internal const val SYNTHETIC_CALL_ID_PREFIX: String = "gemini_synth_"

    /** Gemini Schema 协议不支持的 JSON Schema 关键字集合，编码工具声明时递归剔除。 */
    private val UNSUPPORTED_SCHEMA_KEYS: Set<String> = setOf(
        "\$schema",
        "\$id",
        "\$defs",
        "\$ref",
        "additionalProperties",
        "default",
        "title",
        "uniqueItems",
        "exclusiveMinimum",
        "exclusiveMaximum",
        "const",
    )

    /**
     * 规范化 Gemini 模型标识，移除可能携带的 `models/` 前缀。
     *
     * @param rawModelId 原始模型 ID（如 `gemini-2.5-pro` 或 `models/gemini-2.5-pro`）。
     * @return 不含 `models/` 前缀的干净模型标识。
     */
    fun normalizeModelId(rawModelId: String): String =
        rawModelId.trim().removePrefix("models/")

    /**
     * 拼装 Gemini 原生 SSE 流式推理请求地址。
     *
     * @param normalizedBaseUrl 已校验并去除尾斜杠的基础地址（如 `https://generativelanguage.googleapis.com/v1beta`）。
     * @param rawModelId 目标模型标识。
     * @return 完整的 `:streamGenerateContent?alt=sse` 请求地址。
     */
    fun streamEndpoint(normalizedBaseUrl: String, rawModelId: String): String =
        "$normalizedBaseUrl/models/${normalizeModelId(rawModelId)}:streamGenerateContent?alt=sse"

    /**
     * 拼装 Gemini 原生模型目录拉取地址。
     *
     * @param normalizedBaseUrl 已校验并去除尾斜杠的基础地址。
     * @return 完整的 `/models?pageSize=1000` 地址。
     */
    fun modelsEndpoint(normalizedBaseUrl: String): String =
        "$normalizedBaseUrl/models?pageSize=1000"

    /**
     * 将标准化 [AiStreamRequest] 编码为 Gemini `generateContent` JSON 请求体。
     *
     * @param request 标准化流式推理请求。
     * @return 紧凑 JSON 请求体字符串。
     */
    fun encodeRequest(request: AiStreamRequest): String {
        val systemText = request.messages
            .filter { it.role == AiChatRole.SYSTEM && it.content.isNotBlank() }
            .joinToString("\n\n") { it.content }

        val contents = buildContents(request.messages.filter { it.role != AiChatRole.SYSTEM })

        val payload = buildJsonObject {
            if (systemText.isNotBlank()) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", systemText) })
                    })
                })
            }
            put("contents", contents)
            if (request.tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            request.tools.forEach { tool ->
                                val sanitizedParams = sanitizeRootParameters(tool.parametersSchema)
                                add(buildJsonObject {
                                    put("name", tool.name)
                                    put("description", tool.description)
                                    // Gemini v1beta 禁止对无参函数传入空的 parameters.properties，必须整段省略 parameters。
                                    if (sanitizedParams != null) {
                                        put("parameters", sanitizedParams)
                                    }
                                })
                            }
                        })
                    })
                })
            }
            val genConfig = buildGenerationConfig(request)
            if (genConfig.isNotEmpty()) {
                put("generationConfig", genConfig)
            }
        }
        return CanonicalJson.format.encodeToString(JsonElement.serializer(), payload)
    }

    /**
     * 解析 Gemini `/models` 响应体，优先使用官方返回的 `inputTokenLimit` 填充上下文窗口。
     *
     * @param rawBody 远端 JSON 响应正文。
     * @return 按 `modelId` 排序的候选模型列表。
     */
    fun parseModelsResponse(rawBody: String): List<AiRemoteModelInfo> {
        val root = try {
            CanonicalJson.format.parseToJsonElement(rawBody).jsonObject
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "gemini_models_invalid_json")
        }
        val items = (root["models"] as? JsonArray).orEmpty()
        return items.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val supportedMethods = (obj["supportedGenerationMethods"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (supportedMethods != null && "generateContent" !in supportedMethods) {
                return@mapNotNull null
            }
            val rawName = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val modelId = normalizeModelId(rawName)
            if (modelId.isEmpty()) return@mapNotNull null
            val displayName = (obj["displayName"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() } ?: modelId
            val nativeLimit = (obj["inputTokenLimit"] as? JsonPrimitive)?.intOrNull
                ?.takeIf { it in AiModelConfig.MIN_CONTEXT_WINDOW_TOKENS..AiModelConfig.MAX_CONTEXT_WINDOW_TOKENS }
            val thinkingFlag = (obj["thinking"] as? JsonPrimitive)?.booleanOrNull
            val thinkingEfforts = if (thinkingFlag == true) {
                listOf(AiThinkingEffort.LOW, AiThinkingEffort.MEDIUM, AiThinkingEffort.HIGH)
            } else {
                AiConnectionPresets.inferSupportedThinkingEfforts(modelId)
            }
            AiRemoteModelInfo(
                modelId = modelId,
                displayName = displayName,
                suggestedContextWindowTokens = nativeLimit
                    ?: AiConnectionPresets.inferRecommendedContextWindowTokens(modelId),
                suggestedThinkingEfforts = thinkingEfforts,
            )
        }.distinctBy(AiRemoteModelInfo::modelId).sortedBy(AiRemoteModelInfo::modelId)
    }

    /**
     * 将对话消息序列整理为 Gemini 要求的严格 `user` / `model` 交替 `contents` 数组。
     *
     * 连续的多条工具结果消息（`AiChatRole.TOOL`）必须合并进同一条 `role = "user"` 轮次，
     * 否则 Gemini 服务端会在并行工具调用回传时拒绝请求。
     *
     * @param messages 剔除系统消息后的对话消息列表。
     * @return 符合 Gemini `contents` 规范的 JSON 数组。
     */
    private fun buildContents(messages: List<AiChatMessage>): JsonArray {
        val turns = mutableListOf<Pair<String, MutableList<JsonObject>>>()

        fun appendParts(role: String, parts: List<JsonObject>) {
            if (parts.isEmpty()) return
            val last = turns.lastOrNull()
            if (last != null && last.first == role) {
                last.second.addAll(parts)
            } else {
                turns += role to parts.toMutableList()
            }
        }

        messages.forEach { message ->
            when (message.role) {
                AiChatRole.USER -> {
                    if (message.content.isNotEmpty()) {
                        appendParts("user", listOf(buildJsonObject { put("text", message.content) }))
                    }
                }

                AiChatRole.ASSISTANT -> {
                    val parts = mutableListOf<JsonObject>()
                    if (message.content.isNotEmpty()) {
                        parts += buildJsonObject { put("text", message.content) }
                    }
                    message.toolCalls.forEach { call ->
                        parts += encodeFunctionCallPart(call)
                    }
                    appendParts("model", parts)
                }

                AiChatRole.TOOL -> {
                    val name = message.toolName?.takeIf { it.isNotBlank() } ?: return@forEach
                    val responseObj = parseToolResultObject(message.content)
                    val functionResponse = buildJsonObject {
                        val callId = message.toolCallId?.takeIf {
                            it.isNotBlank() && !it.startsWith(SYNTHETIC_CALL_ID_PREFIX)
                        }
                        if (callId != null) {
                            put("id", callId)
                        }
                        put("name", name)
                        put("response", responseObj)
                    }
                    appendParts("user", listOf(buildJsonObject { put("functionResponse", functionResponse) }))
                }

                AiChatRole.SYSTEM -> Unit
            }
        }

        return buildJsonArray {
            turns.forEach { (role, parts) ->
                add(buildJsonObject {
                    put("role", role)
                    put("parts", buildJsonArray { parts.forEach(::add) })
                })
            }
        }
    }

    /**
     * 将单次工具调用编码为 Gemini `model` 轮次 `part`，并在存在时原样附带 `thoughtSignature`。
     *
     * @param call 领域层工具调用对象。
     * @return 包含 `functionCall` 与可选 `thoughtSignature` 的 JSON 对象。
     */
    private fun encodeFunctionCallPart(call: AiToolCall): JsonObject {
        val argsObject = parseArgumentsObject(call.argumentsJson)
        return buildJsonObject {
            put("functionCall", buildJsonObject {
                if (call.callId.isNotBlank() && !call.callId.startsWith(SYNTHETIC_CALL_ID_PREFIX)) {
                    put("id", call.callId)
                }
                put("name", call.name)
                put("args", argsObject)
            })
            call.thoughtSignature?.takeIf { it.isNotBlank() }?.let { signature ->
                put("thoughtSignature", signature)
            }
        }
    }

    /**
     * 构造 Gemini `generationConfig`，按模型系列分别映射 `thinkingBudget`（2.5）与 `thinkingLevel`（3+）。
     *
     * @param request 标准化流请求。
     * @return 生成配置 JSON 对象（无额外配置时为空对象）。
     */
    private fun buildGenerationConfig(request: AiStreamRequest): JsonObject = buildJsonObject {
        request.temperature?.let { put("temperature", it) }
        request.maxOutputTokens?.let { put("maxOutputTokens", it) }
        if (request.thinkingEffort != AiThinkingEffort.OFF) {
            val normalizedModel = normalizeModelId(request.modelId).lowercase()
            put("thinkingConfig", buildJsonObject {
                put("includeThoughts", true)
                if (normalizedModel.contains("gemini-2.5")) {
                    val budget = when (request.thinkingEffort) {
                        AiThinkingEffort.LOW -> 2_048
                        AiThinkingEffort.MEDIUM -> 8_192
                        AiThinkingEffort.HIGH -> 24_576
                        AiThinkingEffort.OFF -> 0
                    }
                    put("thinkingBudget", budget)
                } else {
                    val level = when (request.thinkingEffort) {
                        AiThinkingEffort.LOW -> "LOW"
                        AiThinkingEffort.MEDIUM -> "MEDIUM"
                        AiThinkingEffort.HIGH -> "HIGH"
                        AiThinkingEffort.OFF -> "LOW"
                    }
                    put("thinkingLevel", level)
                }
            })
        }
    }

    /**
     * 清洗函数声明根级 `parameters` Schema；当清洗后不含任何字段属性（零参工具）时返回 `null` 以便省略整个 `parameters`。
     *
     * @param schema 工具原始 JSON Schema。
     * @return 符合 Gemini `v1beta` 规范的根级 `JsonObject`；零参函数返回 `null`。
     */
    private fun sanitizeRootParameters(schema: JsonObject): JsonObject? {
        val cleaned = sanitizeSchema(schema, isRoot = true) as? JsonObject ?: return null
        val props = cleaned["properties"] as? JsonObject
        return if (props == null || props.isEmpty()) null else cleaned
    }

    /**
     * 递归清理工具参数 JSON Schema 中不被 Gemini 原生协议接受的字段，并将无明确属性的嵌套自由 `object`
     * 降级为可携带 JSON 字符串的 `string` 类型，避免触发 `properties should be non-empty for OBJECT type`。
     *
     * @param element 原始 JSON Schema 元素。
     * @param isRoot 是否为函数声明根级对象。
     * @return 清洗后的 JSON Schema 元素。
     */
    private fun sanitizeSchema(
        element: JsonElement,
        isRoot: Boolean = false,
    ): JsonElement = when (element) {
        is JsonObject -> {
            val typeStr = (element["type"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            val rawProps = element["properties"] as? JsonObject
            if (!isRoot && typeStr == "object" && (rawProps == null || rawProps.isEmpty())) {
                val baseDesc = (element["description"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val jsonHint = if (baseDesc.isNotEmpty()) {
                    "$baseDesc (JSON object string, e.g. {\"key\": \"value\"})"
                } else {
                    "JSON object string mapping keys to values, e.g. {\"key\": \"value\"}"
                }
                buildJsonObject {
                    put("type", "string")
                    put("description", jsonHint)
                }
            } else {
                buildJsonObject {
                    element.forEach { (key, value) ->
                        if (key !in UNSUPPORTED_SCHEMA_KEYS) {
                            if (key == "properties" && value is JsonObject) {
                                put(
                                    key,
                                    buildJsonObject {
                                        value.forEach { (propName, propSchema) ->
                                            put(propName, sanitizeSchema(propSchema, isRoot = false))
                                        }
                                    },
                                )
                            } else {
                                put(key, sanitizeSchema(value, isRoot = false))
                            }
                        }
                    }
                }
            }
        }

        is JsonArray -> buildJsonArray {
            element.forEach { item -> add(sanitizeSchema(item, isRoot = false)) }
        }

        else -> element
    }

    /**
     * 解析工具调用参数 JSON；非法或非对象时安全降级为空对象。
     *
     * @param argumentsJson 工具入参 JSON 字符串。
     * @return 合法 `JsonObject`。
     */
    private fun parseArgumentsObject(argumentsJson: String): JsonObject =
        runCatching {
            CanonicalJson.format.parseToJsonElement(argumentsJson) as? JsonObject
        }.getOrNull() ?: buildJsonObject {}

    /**
     * 将工具执行输出文本包装为 Gemini `functionResponse.response` 要求的 JSON 对象。
     *
     * @param content 工具返回的原始文本或 JSON。
     * @return 顶层为 `JsonObject` 的响应对象。
     */
    private fun parseToolResultObject(content: String): JsonObject {
        val parsed = runCatching { CanonicalJson.format.parseToJsonElement(content) }.getOrNull()
        return if (parsed is JsonObject) {
            parsed
        } else {
            buildJsonObject { put("result", content) }
        }
    }
}

/**
 * 维护单次 `Google Gemini 原生` SSE 流的工具调用提取、思考流分离与精确缓存 Token 统计状态机。
 */
internal class GeminiNativeStreamAccumulator {
    /** 当前轮次已发出的工具调用数量，用于生成有序槽位索引与合成回退 ID。 */
    private var toolCallCounter: Int = 0

    /** 最近解析到的结束原因。 */
    private var finishReason: AiFinishReason = AiFinishReason.UNKNOWN

    /** 最近解析到的精确 Token 账单。 */
    private var latestUsage: AiTokenUsage? = null

    /**
     * 处理单帧 Gemini SSE JSON 数据并转换为标准化 [AiStreamEvent] 列表。
     *
     * @param data SSE 帧 `data` 文本。
     * @return 本帧产生的标准化增量事件。
     */
    fun onDataFrame(data: String): List<AiStreamEvent> {
        val root = try {
            CanonicalJson.format.parseToJsonElement(data).jsonObject
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "gemini_chunk_invalid_json")
        }
        if ("error" in root && root["error"] !is JsonNull) {
            throw AiProviderException(AiErrorKind.SERVER_ERROR, diagnosticCode = "gemini_stream_error_frame")
        }

        val events = mutableListOf<AiStreamEvent>()
        (root["usageMetadata"] as? JsonObject)?.let { usageObj ->
            latestUsage = parseUsageMetadata(usageObj)
        }

        val candidates = root["candidates"] as? JsonArray
        val firstCandidate = candidates?.firstOrNull() as? JsonObject ?: return events
        val content = firstCandidate["content"] as? JsonObject
        val parts = content?.get("parts") as? JsonArray
        parts?.forEach { element ->
            val part = element as? JsonObject ?: return@forEach
            val isThought = (part["thought"] as? JsonPrimitive)?.booleanOrNull == true
            val text = (part["text"] as? JsonPrimitive)?.contentOrNull
            if (!text.isNullOrEmpty()) {
                events += if (isThought) {
                    AiStreamEvent.ThinkingDelta(text)
                } else {
                    AiStreamEvent.TextDelta(text)
                }
            }
            val functionCall = part["functionCall"] as? JsonObject
            if (functionCall != null) {
                val name = (functionCall["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    val slotIndex = toolCallCounter++
                    val callId = (functionCall["id"] as? JsonPrimitive)?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: "${GeminiNativeCodec.SYNTHETIC_CALL_ID_PREFIX}$slotIndex"
                    val argsObj = functionCall["args"] as? JsonObject ?: buildJsonObject {}
                    val argsJson = CanonicalJson.format.encodeToString(JsonElement.serializer(), argsObj)
                    val thoughtSignature = (part["thoughtSignature"] as? JsonPrimitive)?.contentOrNull
                        ?: (part["thought_signature"] as? JsonPrimitive)?.contentOrNull
                    events += AiStreamEvent.ToolCallStarted(
                        index = slotIndex,
                        callId = callId,
                        name = name,
                    )
                    events += AiStreamEvent.ToolCallReady(
                        AiToolCall(
                            callId = callId,
                            name = name,
                            argumentsJson = argsJson,
                            thoughtSignature = thoughtSignature,
                        ),
                    )
                }
            }
        }

        val rawFinish = (firstCandidate["finishReason"] as? JsonPrimitive)?.contentOrNull
        if (!rawFinish.isNullOrBlank()) {
            finishReason = mapFinishReason(rawFinish)
        }
        return events
    }

    /**
     * 在 SSE 流自然收尾时发出最终 [AiStreamEvent.Completed] 事件。
     *
     * @return 包含最终账单与结束原因的收尾事件列表。
     */
    fun finish(): List<AiStreamEvent> {
        val resolvedReason = when {
            toolCallCounter > 0 -> AiFinishReason.TOOL_CALLS
            finishReason != AiFinishReason.UNKNOWN -> finishReason
            else -> AiFinishReason.STOP
        }
        return listOf(
            AiStreamEvent.Completed(
                usage = latestUsage,
                finishReason = resolvedReason,
            ),
        )
    }

    /**
     * 解析 Gemini `usageMetadata`，把 `cachedContentTokenCount` 与 `thoughtsTokenCount` 映射到统一账单。
     *
     * @param usageObj Gemini `usageMetadata` JSON 对象。
     * @return 标准化非负 Token 账单。
     */
    private fun parseUsageMetadata(usageObj: JsonObject): AiTokenUsage {
        val promptTokens = ((usageObj["promptTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
        val cachedTokens = ((usageObj["cachedContentTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0)
            .coerceIn(0, promptTokens)
        val candidatesTokens = ((usageObj["candidatesTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
        val thoughtsTokens = ((usageObj["thoughtsTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
        return AiTokenUsage(
            uncachedInputTokens = (promptTokens - cachedTokens).coerceAtLeast(0),
            cacheReadTokens = cachedTokens,
            outputTokens = candidatesTokens + thoughtsTokens,
            reasoningTokens = thoughtsTokens,
        )
    }

    /**
     * 将 Gemini 原始 `finishReason` 枚举映射为领域层结束原因。
     *
     * @param raw 远端 `finishReason` 文本。
     * @return 标准化 [AiFinishReason]。
     */
    private fun mapFinishReason(raw: String): AiFinishReason = when (raw.uppercase()) {
        "STOP" -> AiFinishReason.STOP
        "MAX_TOKENS" -> AiFinishReason.LENGTH
        "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY" ->
            AiFinishReason.CONTENT_FILTER
        else -> AiFinishReason.UNKNOWN
    }
}

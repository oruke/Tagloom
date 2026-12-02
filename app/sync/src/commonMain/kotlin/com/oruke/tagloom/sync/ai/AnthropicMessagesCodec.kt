package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiChatMessage
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.ai.AiConnectionPresets
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiFinishReason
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 负责 `Anthropic Claude Messages API`（`/messages` 与 `/models`）的请求编码、模型列表解析与 SSE 事件流状态机。
 *
 * 使用 `x-api-key` 与 `anthropic-version` 头认证，支持官方与自定义反代地址、流式扩展思考（`thinking_delta`）、
 * `tool_use` / `tool_result` 多步工具调用与 `cache_read_input_tokens` 精确缓存计量。
 */
internal object AnthropicMessagesCodec {
    /** Anthropic Messages API 固定协议版本头值。 */
    const val ANTHROPIC_VERSION: String = "2023-06-01"

    /** Anthropic 请求强制要求 `max_tokens`，调用方未指定时使用的安全默认值。 */
    private const val DEFAULT_MAX_TOKENS: Int = 8_192

    /**
     * 拼装 Anthropic `/messages` 流式端点地址。
     *
     * @param normalizedBaseUrl 已规范化且去除尾斜杠的基础地址（如 `https://api.anthropic.com/v1`）。
     * @return `/messages` 请求地址。
     */
    fun streamEndpoint(normalizedBaseUrl: String): String = "$normalizedBaseUrl/messages"

    /**
     * 拼装 Anthropic `/models` 目录地址。
     *
     * @param normalizedBaseUrl 已规范化且去除尾斜杠的基础地址。
     * @return `/models?limit=100` 请求地址。
     */
    fun modelsEndpoint(normalizedBaseUrl: String): String = "$normalizedBaseUrl/models?limit=100"

    /**
     * 将标准化 [AiStreamRequest] 编码为 Anthropic Messages 流式 JSON 请求体。
     *
     * @param request 标准化流请求。
     * @return 紧凑 JSON 字符串。
     */
    fun encodeRequest(request: AiStreamRequest): String {
        val systemText = request.messages
            .filter { it.role == AiChatRole.SYSTEM && it.content.isNotBlank() }
            .joinToString("\n\n") { it.content }
        val thinkingBudget = thinkingBudgetFor(request.thinkingEffort)
        val minRequiredMaxTokens = if (thinkingBudget != null) thinkingBudget + 4_096 else DEFAULT_MAX_TOKENS
        val maxTokens = maxOf(request.maxOutputTokens ?: DEFAULT_MAX_TOKENS, minRequiredMaxTokens)

        val payload = buildJsonObject {
            put("model", request.modelId)
            put("stream", true)
            put("max_tokens", maxTokens)
            if (systemText.isNotBlank()) {
                put("system", systemText)
            }
            put("messages", buildMessages(request.messages.filter { it.role != AiChatRole.SYSTEM }))
            if (request.tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    request.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("input_schema", tool.parametersSchema)
                        })
                    }
                })
            }
            if (thinkingBudget != null) {
                put("thinking", buildJsonObject {
                    put("type", "enabled")
                    put("budget_tokens", thinkingBudget)
                })
            } else {
                // Anthropic 规范在启用 Extended Thinking 时不允许显式传递非 1.0 temperature。
                request.temperature?.let { put("temperature", it) }
            }
        }
        return CanonicalJson.format.encodeToString(JsonElement.serializer(), payload)
    }

    /**
     * 解析 Anthropic `/models` 列表响应。
     *
     * @param rawBody 远端 JSON 正文。
     * @return 按 `modelId` 排序的候选模型列表。
     */
    fun parseModelsResponse(rawBody: String): List<AiRemoteModelInfo> {
        val root = try {
            CanonicalJson.format.parseToJsonElement(rawBody).jsonObject
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "anthropic_models_invalid_json")
        }
        val items = (root["data"] as? JsonArray).orEmpty()
        return items.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val displayName = (obj["display_name"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() } ?: id
            AiRemoteModelInfo(
                modelId = id,
                displayName = displayName,
                suggestedContextWindowTokens = AiConnectionPresets.inferRecommendedContextWindowTokens(id),
                suggestedThinkingEfforts = AiConnectionPresets.inferSupportedThinkingEfforts(id),
            )
        }.distinctBy(AiRemoteModelInfo::modelId).sortedBy(AiRemoteModelInfo::modelId)
    }

    /**
     * 将标准化消息列表编码为 Anthropic 要求的交替 `user` / `assistant` 消息数组。
     *
     * @param messages 剔除系统消息后的消息列表。
     * @return Anthropic `messages` JSON 数组。
     */
    private fun buildMessages(messages: List<AiChatMessage>): JsonArray {
        val turns = mutableListOf<Pair<String, MutableList<JsonObject>>>()

        fun appendBlocks(role: String, blocks: List<JsonObject>) {
            if (blocks.isEmpty()) return
            val last = turns.lastOrNull()
            if (last != null && last.first == role) {
                last.second.addAll(blocks)
            } else {
                turns += role to blocks.toMutableList()
            }
        }

        messages.forEach { message ->
            when (message.role) {
                AiChatRole.USER -> {
                    if (message.content.isNotEmpty()) {
                        appendBlocks("user", listOf(buildJsonObject {
                            put("type", "text")
                            put("text", message.content)
                        }))
                    }
                }

                AiChatRole.ASSISTANT -> {
                    val blocks = mutableListOf<JsonObject>()
                    if (message.content.isNotEmpty()) {
                        blocks += buildJsonObject {
                            put("type", "text")
                            put("text", message.content)
                        }
                    }
                    message.toolCalls.forEach { call ->
                        val inputObj = runCatching {
                            CanonicalJson.format.parseToJsonElement(call.argumentsJson) as? JsonObject
                        }.getOrNull() ?: buildJsonObject {}
                        blocks += buildJsonObject {
                            put("type", "tool_use")
                            put("id", call.callId)
                            put("name", call.name)
                            put("input", inputObj)
                        }
                    }
                    appendBlocks("assistant", blocks)
                }

                AiChatRole.TOOL -> {
                    val callId = message.toolCallId?.takeIf { it.isNotBlank() } ?: return@forEach
                    appendBlocks("user", listOf(buildJsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", callId)
                        put("content", message.content)
                    }))
                }

                AiChatRole.SYSTEM -> Unit
            }
        }

        return buildJsonArray {
            turns.forEach { (role, blocks) ->
                add(buildJsonObject {
                    put("role", role)
                    put("content", buildJsonArray { blocks.forEach(::add) })
                })
            }
        }
    }

    /**
     * 将深度思考档位映射为 Anthropic Extended Thinking 预算 Token 数。
     *
     * @param effort 请求的思考档位。
     * @return 关闭时为空，开启时返回合法 `budget_tokens`。
     */
    private fun thinkingBudgetFor(effort: AiThinkingEffort): Int? = when (effort) {
        AiThinkingEffort.OFF -> null
        AiThinkingEffort.LOW -> 2_048
        AiThinkingEffort.MEDIUM -> 8_192
        AiThinkingEffort.HIGH -> 16_384
    }
}

/**
 * 维护单次 `Anthropic Messages API` SSE 流的内容块装配、工具参数流拼接与精确缓存 Token 计量。
 */
internal class AnthropicMessagesStreamAccumulator {
    /** 正在组装的 `tool_use` 内容块槽位（按 `index` 索引）。 */
    private val toolSlots = linkedMapOf<Int, MutableAnthropicToolSlot>()

    /** 已发出 `ToolCallReady` 的内容块索引集合，避免重复推送。 */
    private val emittedSlots = mutableSetOf<Int>()

    /** 是否已发出最终 [AiStreamEvent.Completed] 事件。 */
    private var completedEmitted: Boolean = false

    /** 输入未命中缓存 Token 统计（含 `cache_creation_input_tokens`）。 */
    private var uncachedInputTokens: Int = 0

    /** 输入前缀缓存读取命中 Token 统计。 */
    private var cacheReadTokens: Int = 0

    /** 累计输出 Token 统计。 */
    private var outputTokens: Int = 0

    /** 是否观测到任何有效用量字段。 */
    private var hasUsage: Boolean = false

    /** 最近收到的结束原因。 */
    private var finishReason: AiFinishReason = AiFinishReason.UNKNOWN

    /**
     * 处理单帧 Anthropic SSE 事件。
     *
     * @param frame SSE 原始帧。
     * @return 本帧产生的标准化增量事件。
     */
    fun onFrame(frame: SseEventFrame): List<AiStreamEvent> {
        val root = try {
            CanonicalJson.format.parseToJsonElement(frame.data).jsonObject
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "anthropic_frame_invalid_json")
        }
        val eventType = frame.event?.takeIf { it.isNotBlank() }
            ?: (root["type"] as? JsonPrimitive)?.contentOrNull.orEmpty()

        val events = mutableListOf<AiStreamEvent>()
        when (eventType) {
            "message_start" -> {
                val messageObj = root["message"] as? JsonObject
                (messageObj?.get("usage") as? JsonObject)?.let(::mergeUsage)
            }

            "content_block_start" -> {
                val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: 0
                val block = root["content_block"] as? JsonObject
                if ((block?.get("type") as? JsonPrimitive)?.contentOrNull == "tool_use") {
                    val callId = (block["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: "anthropic_call_$index"
                    val name = (block["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val initialInput = (block["input"] as? JsonObject)?.takeIf { it.isNotEmpty() }
                        ?.let { CanonicalJson.format.encodeToString(JsonElement.serializer(), it) }
                        .orEmpty()
                    val slot = MutableAnthropicToolSlot(index = index, callId = callId, name = name)
                    if (initialInput.isNotEmpty()) {
                        slot.arguments.append(initialInput)
                    }
                    toolSlots[index] = slot
                    if (name.isNotBlank()) {
                        events += AiStreamEvent.ToolCallStarted(
                            index = index,
                            callId = callId,
                            name = name,
                        )
                    }
                }
            }

            "content_block_delta" -> {
                val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: 0
                val delta = root["delta"] as? JsonObject ?: return events
                when ((delta["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text_delta" -> {
                        val text = (delta["text"] as? JsonPrimitive)?.contentOrNull
                        if (!text.isNullOrEmpty()) {
                            events += AiStreamEvent.TextDelta(text)
                        }
                    }

                    "thinking_delta" -> {
                        val thinking = (delta["thinking"] as? JsonPrimitive)?.contentOrNull
                        if (!thinking.isNullOrEmpty()) {
                            events += AiStreamEvent.ThinkingDelta(thinking)
                        }
                    }

                    "input_json_delta" -> {
                        val partial = (delta["partial_json"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        if (partial.isNotEmpty()) {
                            val slot = toolSlots[index]
                            if (slot != null) {
                                slot.arguments.append(partial)
                                events += AiStreamEvent.ToolCallArgumentsDelta(
                                    index = index,
                                    callId = slot.callId,
                                    argumentsDelta = partial,
                                )
                            }
                        }
                    }
                }
            }

            "content_block_stop" -> {
                val index = (root["index"] as? JsonPrimitive)?.intOrNull ?: 0
                val slot = toolSlots[index]
                if (slot != null && emittedSlots.add(index) && slot.name.isNotBlank()) {
                    events += AiStreamEvent.ToolCallReady(
                        AiToolCall(
                            callId = slot.callId,
                            name = slot.name,
                            argumentsJson = slot.arguments.toString().ifBlank { "{}" },
                        ),
                    )
                }
            }

            "message_delta" -> {
                val delta = root["delta"] as? JsonObject
                val rawStop = (delta?.get("stop_reason") as? JsonPrimitive)?.contentOrNull
                if (!rawStop.isNullOrBlank()) {
                    finishReason = mapStopReason(rawStop)
                }
                (root["usage"] as? JsonObject)?.let(::mergeUsage)
            }

            "message_stop" -> {
                events += finishIfNeeded()
            }

            "error" -> {
                throw AiProviderException(AiErrorKind.SERVER_ERROR, diagnosticCode = "anthropic_stream_error")
            }
        }
        return events
    }

    /**
     * 在流收尾时补发未关闭的工具调用和最终 [AiStreamEvent.Completed] 事件。
     *
     * @return 收尾事件列表（若此前已收尾则为空）。
     */
    fun finishIfNeeded(): List<AiStreamEvent> {
        if (completedEmitted) return emptyList()
        completedEmitted = true
        val events = mutableListOf<AiStreamEvent>()
        toolSlots.values.forEach { slot ->
            if (emittedSlots.add(slot.index) && slot.name.isNotBlank()) {
                events += AiStreamEvent.ToolCallReady(
                    AiToolCall(
                        callId = slot.callId,
                        name = slot.name,
                        argumentsJson = slot.arguments.toString().ifBlank { "{}" },
                    ),
                )
            }
        }
        val resolvedReason = when {
            finishReason != AiFinishReason.UNKNOWN -> finishReason
            emittedSlots.isNotEmpty() -> AiFinishReason.TOOL_CALLS
            else -> AiFinishReason.STOP
        }
        val usage = if (hasUsage) {
            AiTokenUsage(
                uncachedInputTokens = uncachedInputTokens,
                cacheReadTokens = cacheReadTokens,
                outputTokens = outputTokens,
                reasoningTokens = 0,
            )
        } else {
            null
        }
        events += AiStreamEvent.Completed(usage = usage, finishReason = resolvedReason)
        return events
    }

    /**
     * 合并 `message_start` 与 `message_delta` 携带的增量 Token 统计字段。
     *
     * @param usageObj Anthropic `usage` JSON 对象。
     */
    private fun mergeUsage(usageObj: JsonObject) {
        val rawInput = (usageObj["input_tokens"] as? JsonPrimitive)?.intOrNull
        val rawCacheCreation = (usageObj["cache_creation_input_tokens"] as? JsonPrimitive)?.intOrNull
        val rawCacheRead = (usageObj["cache_read_input_tokens"] as? JsonPrimitive)?.intOrNull
        val rawOutput = (usageObj["output_tokens"] as? JsonPrimitive)?.intOrNull

        if (rawInput != null || rawCacheCreation != null) {
            uncachedInputTokens = ((rawInput ?: 0) + (rawCacheCreation ?: 0)).coerceAtLeast(0)
            hasUsage = true
        }
        if (rawCacheRead != null) {
            cacheReadTokens = rawCacheRead.coerceAtLeast(0)
            hasUsage = true
        }
        if (rawOutput != null) {
            outputTokens = rawOutput.coerceAtLeast(0)
            hasUsage = true
        }
    }

    /**
     * 映射 Anthropic `stop_reason` 至领域层结束原因。
     *
     * @param raw 原始停止原因文本。
     * @return 标准化 [AiFinishReason]。
     */
    private fun mapStopReason(raw: String): AiFinishReason = when (raw.lowercase()) {
        "end_turn", "stop_sequence" -> AiFinishReason.STOP
        "tool_use" -> AiFinishReason.TOOL_CALLS
        "max_tokens" -> AiFinishReason.LENGTH
        "refusal" -> AiFinishReason.CONTENT_FILTER
        else -> AiFinishReason.UNKNOWN
    }
}

/**
 * 追踪单个 Anthropic `tool_use` 内容块的增量 JSON 拼装状态。
 */
private class MutableAnthropicToolSlot(
    /** 内容块索引。 */
    val index: Int,
    /** 工具调用唯一标识。 */
    val callId: String,
    /** 工具函数名称。 */
    val name: String,
    /** 增量拼接的入参 JSON 文本缓冲。 */
    val arguments: StringBuilder = StringBuilder(),
)

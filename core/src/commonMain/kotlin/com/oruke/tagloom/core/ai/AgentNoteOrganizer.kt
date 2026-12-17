package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.model.BlockDraft
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.BlockDraftParseResult
import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 描述供 AI 笔记整理引擎参考的工作区已有笔记类型候选（脱敏最小字段）。
 */
@Serializable
data class NoteOrganizeCandidateTag(
    /** 笔记类型稳定 ID。 */
    val tagId: String,
    /** 笔记类型名称（不含 `#`）。 */
    val name: String,
    /** 可选类型说明。 */
    val description: String = "",
)

/**
 * 描述供 AI 笔记整理引擎参考的工作区可写属性定义候选。
 */
@Serializable
data class NoteOrganizeCandidateProperty(
    /** 属性稳定 ID。 */
    val propertyId: String,
    /** 属性展示名称。 */
    val name: String,
    /** 属性类型编码（如 `text`、`select`、`multi-select`、`tags`、`number`、`boolean`、`date`）。 */
    val type: String,
    /** 枚举或标签类属性当前已有候选选项列表。 */
    val options: List<String> = emptyList(),
    /** 绑定该属性的笔记类型 ID 列表。 */
    val ownerTagIds: List<String> = emptyList(),
)

/**
 * 封装一次笔记 AI 整理请求的完整结构化输入。
 */
data class NoteOrganizeInput(
    /** 当前笔记标题（新建笔记时可为初步派生标题）。 */
    val currentTitle: String,
    /** 待整理的 Markdown 或纯文本摘要正文（新建自助手回复时为助手回复原文）。 */
    val markdownBody: String,
    /** 可选现有笔记原生 `BlockDraft` JSON 快照（整理已有笔记时传入，便于无损保留 `callout`/`tabs`/`RichText.runs`）。 */
    val existingBlocksJson: String? = null,
    /** 当前笔记已应用的笔记类型 ID 列表。 */
    val currentTagIds: List<String>,
    /** 当前笔记已填写的属性摘要映射（`propertyId -> 可读值文本`）。 */
    val existingPropertyValues: Map<String, String>,
    /** 工作区当前全部可选的自定义笔记类型目录（严格限定只从已有类型中匹配）。 */
    val availableTags: List<NoteOrganizeCandidateTag>,
    /** 工作区当前可写的属性定义目录。 */
    val availableProperties: List<NoteOrganizeCandidateProperty>,
    /** 是否请求一并输出优化后的 Markdown 排版正文（后台静默建议仅整理元数据时可为 `false`）。 */
    val allowStyleOptimization: Boolean = true,
    /** 是否源自「将 Agent 回复存为新笔记」流程。 */
    val isNewNoteFromAssistant: Boolean = false,
)

/**
 * 描述 AI 笔记整理引擎解析并经白名单校验后的确定性整理建议方案。
 */
@Serializable
data class NoteOrganizePlan(
    /** 建议的新标题；无需改动时为空。 */
    val suggestedTitle: String? = null,
    /** 匹配到的工作区已有自定义笔记类型 ID；无需变更或无合适匹配时为空。 */
    val suggestedTagId: String? = null,
    /** 建议补全或更新的属性映射（`propertyId -> 规范化 JSON 值`，已剔除未知或非法属性键）。 */
    val suggestedProperties: Map<String, JsonElement> = emptyMap(),
    /** 排版优化后的 Tagloom 原生 `BlockDraft` 数组（ADR-023 权威输出）；未开启样式优化或无需改动时为空。 */
    val optimizedBlocks: List<BlockDraft>? = null,
    /** 历史兼容字段：仅在旧调用或兼容响应仅返回 Markdown 时保留。 */
    val optimizedMarkdown: String? = null,
    /** 面向用户展示的一行中文整理说明（如「匹配类型「技术笔记」，补充 3 个标签并优化小节标题层级」）。 */
    val summary: String = "",
) {
    /** 当前整理方案是否包含任意可执行的元数据或正文变更。 */
    val hasAnyChanges: Boolean
        get() = !suggestedTitle.isNullOrBlank() ||
            !suggestedTagId.isNullOrBlank() ||
            suggestedProperties.isNotEmpty() ||
            !optimizedBlocks.isNullOrEmpty() ||
            !optimizedMarkdown.isNullOrBlank()
}

/**
 * 面向 ADR-020 双入口（Agent 存为新笔记 / 编辑页「✦ AI 整理」/ 保存后静默建议）的跨平台笔记 AI 整理引擎。
 *
 * 严格约束：
 * 1. 无工具调用、关闭深度思考、低温度 JSON 协议输出，响应快速稳定；
 * 2. 所有返回的 `suggestedTagId` 与 `suggestedProperties` 键必须命中工作区真实已有 Schema 白名单，绝不幻觉捏造或污染全局类型树；
 * 3. 网络异常或非 JSON 输出一律安全返回 `null`，绝不阻断用户的正常保存流程。
 */
object AgentNoteOrganizer {
    /** 整理正文输入字符保护上限，避免超长笔记撑爆轻量整理请求。 */
    private const val MAX_BODY_CHARS: Int = 14_000

    /** 仅整理元数据时的最大输出 Token 上限。 */
    private const val METADATA_ONLY_MAX_TOKENS: Int = 640

    /** 包含原生块排版优化时的最大输出 Token 上限。 */
    private const val FULL_ORGANIZE_MAX_TOKENS: Int = 4_800

    /**
     * 调用模型分析笔记内容并返回经 Schema 白名单校验的 [NoteOrganizePlan]；异常或无有效建议时返回 `null`。
     *
     * @param input 笔记内容与工作区脱敏 Schema 目录输入。
     * @param model 执行整理的模型配置。
     * @param connection 模型所属 Provider 连接。
     * @param resolvedApiKey 当前会话按需内存解析的 API Key；免密模式为空。
     * @param streamPort 底层可取消流式模型端口。
     * @return 合法且非空的整理方案；无需修改或调用失败时返回 `null`。
     */
    suspend fun organize(
        input: NoteOrganizeInput,
        model: AiModelConfig,
        connection: AiProviderConnection,
        resolvedApiKey: String?,
        streamPort: AiStreamPort,
    ): NoteOrganizePlan? {
        val bodyTrimmed = input.markdownBody.trim()
        if (bodyTrimmed.isEmpty() && input.currentTitle.isBlank()) return null

        val messages = buildPromptMessages(input, bodyTrimmed.take(MAX_BODY_CHARS))
        val maxTokens = if (input.allowStyleOptimization) FULL_ORGANIZE_MAX_TOKENS else METADATA_ONLY_MAX_TOKENS

        return try {
            val buffer = StringBuilder()
            streamPort.stream(
                AiStreamRequest(
                    connection = connection,
                    resolvedApiKey = resolvedApiKey,
                    modelId = model.modelId,
                    messages = messages,
                    tools = emptyList(),
                    thinkingEffort = AiThinkingEffort.OFF,
                    temperature = 0.2,
                    maxOutputTokens = maxTokens,
                ),
            ).collect { event ->
                if (event is AiStreamEvent.TextDelta) {
                    buffer.append(event.text)
                }
            }
            parseAndValidatePlan(buffer.toString(), input)?.takeIf { it.hasAnyChanges }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 解析模型返回的 JSON 文本并按工作区真实 Schema 白名单严格清洗，剔除不存在的类型与属性键。
     *
     * @param rawOutput 模型原始输出文本（兼容被 Markdown 代码围栏包裹的 JSON）。
     * @param input 本次整理请求上下文，用于白名单校验与去重。
     * @return 校验后的 [NoteOrganizePlan]；解析失败返回 `null`。
     */
    internal fun parseAndValidatePlan(
        rawOutput: String,
        input: NoteOrganizeInput,
    ): NoteOrganizePlan? {
        val jsonText = extractJsonObjectText(rawOutput) ?: return null
        val root = runCatching {
            CanonicalJson.format.parseToJsonElement(jsonText).jsonObject
        }.getOrNull() ?: return null

        val validTagIds = input.availableTags.mapTo(hashSetOf()) { it.tagId }
        val propsById = input.availableProperties.associateBy { it.propertyId }

        val rawTitle = (root["suggestedTitle"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val suggestedTitle = rawTitle
            ?.takeIf { it.isNotEmpty() && it.length <= 120 && it != input.currentTitle.trim() }

        val rawTagId = (root["suggestedTagId"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val suggestedTagId = rawTagId
            ?.takeIf { it.isNotEmpty() && it in validTagIds && it !in input.currentTagIds }

        val validatedProps = linkedMapOf<String, JsonElement>()
        val rawProps = root["suggestedProperties"] as? JsonObject
        rawProps?.forEach { (propId, rawValue) ->
            val def = propsById[propId] ?: return@forEach
            if (rawValue is JsonNull) return@forEach
            val sanitized = sanitizePropertyValue(def, rawValue) ?: return@forEach
            validatedProps[propId] = sanitized
        }

        val optimizedBlocks: List<BlockDraft>? = if (input.allowStyleOptimization && root["optimizedBlocks"] != null && root["optimizedBlocks"] !is JsonNull) {
            when (val parsed = BlockDraftCodec.parseDraftList(root["optimizedBlocks"], pathPrefix = "optimizedBlocks")) {
                is BlockDraftParseResult.Success -> parsed.drafts.takeIf { it.isNotEmpty() }
                is BlockDraftParseResult.Failure -> null
            }
        } else {
            null
        }

        val rawMarkdown = if (input.allowStyleOptimization && optimizedBlocks == null) {
            (root["optimizedMarkdown"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        } else {
            null
        }
        val optimizedMarkdown = rawMarkdown?.takeIf { candidate ->
            candidate.isNotEmpty() && candidate != input.markdownBody.trim()
        }

        val summary = (root["summary"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            .ifEmpty {
                buildFallbackSummary(
                    suggestedTitle,
                    suggestedTagId,
                    validatedProps,
                    optimizedBlocks != null || optimizedMarkdown != null,
                    input,
                )
            }

        return NoteOrganizePlan(
            suggestedTitle = suggestedTitle,
            suggestedTagId = suggestedTagId,
            suggestedProperties = validatedProps,
            optimizedBlocks = optimizedBlocks,
            optimizedMarkdown = optimizedMarkdown,
            summary = summary,
        )
    }

    /** 组装发给模型的无工具结构化 JSON 整理提示消息。 */
    private fun buildPromptMessages(input: NoteOrganizeInput, bodySnippet: String): List<AiChatMessage> {
        val systemText = buildString {
            appendLine("你是 Tagloom 加密知识库的智能笔记整理助手。请分析用户提供的笔记标题、正文以及工作区已有「笔记类型」和「属性定义」目录，仅输出一个合法 JSON 对象，不要输出任何额外说明或 Markdown 围栏。")
            appendLine("JSON 结构：")
            appendLine("""{"suggestedTitle": string|null, "suggestedTagId": string|null, "suggestedProperties": { "<propertyId>": value }, "optimizedBlocks": BlockDraft[]|null, "summary": string}""")
            appendLine("严格规则：")
            appendLine("1. suggestedTagId 只能从下方「已有笔记类型」列表的 tagId 中选择最贴切的一个；若当前已合适或没有匹配类型则填 null，绝不可编造新 tagId。")
            appendLine("2. suggestedProperties 的键只能来自下方「可写属性」的 propertyId；type 为 tags/multi-select 时传字符串数组，select/text/date 传字符串，boolean 传布尔值，number 传数字；仅补充有明确依据的属性，不臆造。")
            if (input.allowStyleOptimization) {
                appendLine("3. optimizedBlocks 必须严格遵循 Tagloom 原生 BlockDraft 数组格式（零 Markdown 标记）：")
                appendLine("   - 每个块只含 type、content（必须带匹配 _contentType）与可选 children（禁止手写 id/parentId/orderKey）。")
                appendLine("   - 支持类型：paragraph/bulleted-list/numbered-list/quote(_contentType=\"rich-text\", richText:{runs:[{text, marks?:[{type, attributes?}]}]})、heading(_contentType=\"heading\", level:1..6, richText)、todo(_contentType=\"todo\", checked, richText)、callout(_contentType=\"callout\", tone:\"info\"|\"tip\"|\"warning\"|\"danger\", title:{runs}, children:[...])、code(_contentType=\"code\", language?, text)、divider(_contentType=\"divider\")、tabs/tab、base-table。")
                appendLine("   - 行内标记 marks 支持 bold/italic/underline/strikethrough/code/highlight/text-color/link；严禁把 **粗体** 或 `代码` 等 Markdown 符号直接写进 run.text。")
                appendLine("   - 多条提示/警告/注意事项优先结构化为 callout 容器 + bulleted-list 子块；必须 100% 保留原文全部事实、命令与链接不删减不篡改；若原文排版已清晰请填 null。")
            } else {
                appendLine("3. 本次仅整理元数据，optimizedBlocks 必须填 null。")
            }
            appendLine("4. suggestedTitle 仅在当前标题为空、过长或过于模糊（如「未命名笔记」）时给出 6–28 字清晰标题，否则填 null。")
            appendLine("5. summary 用一句不超过 40 字的简洁中文概括本次整理建议。")
        }

        val userText = buildString {
            appendLine("【当前标题】${input.currentTitle.ifBlank { "(空)" }}")
            if (input.currentTagIds.isNotEmpty()) {
                appendLine("【当前已选类型】${input.currentTagIds.joinToString(", ")}")
            }
            if (input.existingPropertyValues.isNotEmpty()) {
                val propsText = input.existingPropertyValues.entries.joinToString("；") { (k, v) -> "$k=$v" }
                appendLine("【当前已有属性】$propsText")
            }
            appendLine("【工作区已有笔记类型】")
            if (input.availableTags.isEmpty()) {
                appendLine("（无自定义类型，suggestedTagId 请填 null）")
            } else {
                input.availableTags.take(40).forEach { tag ->
                    val desc = tag.description.trim().takeIf(String::isNotEmpty)?.let { " - $it" }.orEmpty()
                    appendLine("- tagId=${tag.tagId} | 名称=${tag.name}$desc")
                }
            }
            appendLine("【工作区可写属性目录】")
            if (input.availableProperties.isEmpty()) {
                appendLine("（无可写属性，suggestedProperties 请填 {}）")
            } else {
                input.availableProperties.take(40).forEach { prop ->
                    val opts = if (prop.options.isNotEmpty()) " | 已有选项=${prop.options.take(16).joinToString("/")}" else ""
                    val owners = if (prop.ownerTagIds.isNotEmpty()) " | 归属类型=${prop.ownerTagIds.joinToString(",")}" else ""
                    appendLine("- propertyId=${prop.propertyId} | 名称=${prop.name} | type=${prop.type}$opts$owners")
                }
            }
            appendLine("【待整理正文】")
            append(bodySnippet)
            input.existingBlocksJson?.trim()?.takeIf(String::isNotEmpty)?.let { blocksJson ->
                appendLine()
                appendLine("【当前原生 Block 结构快照（参考保留 callout/tabs/marks）】")
                append(blocksJson.take(MAX_BODY_CHARS))
            }
        }

        return listOf(
            AiChatMessage(role = AiChatRole.SYSTEM, content = systemText),
            AiChatMessage(role = AiChatRole.USER, content = userText),
        )
    }

    /** 按属性定义类型清洗单个属性值，阻断与类型不匹配的非法 JSON 形态。 */
    private fun sanitizePropertyValue(
        def: NoteOrganizeCandidateProperty,
        raw: JsonElement,
    ): JsonElement? = when (def.type.lowercase()) {
        "multi-select", "tags" -> {
            val items = when (raw) {
                is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty) }
                is JsonPrimitive -> raw.content.split(',', '，', ';', '；').map(String::trim).filter(String::isNotEmpty)
                else -> emptyList()
            }.distinct().take(12)
            if (items.isEmpty()) null else JsonArray(items.map(::JsonPrimitive))
        }
        "boolean", "checkbox" -> {
            val boolVal = (raw as? JsonPrimitive)?.content?.trim()?.lowercase()?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> null
                }
            }
            boolVal?.let(::JsonPrimitive)
        }
        "number" -> {
            val num = (raw as? JsonPrimitive)?.content?.trim()?.toDoubleOrNull()
            num?.let(::JsonPrimitive)
        }
        else -> {
            val str = (raw as? JsonPrimitive)?.content?.trim().orEmpty()
            if (str.isEmpty() || str.length > 500) null else JsonPrimitive(str)
        }
    }

    /** 从可能含 Markdown 围栏或前后闲聊的输出中提取最外层 JSON 对象文本。 */
    private fun extractJsonObjectText(raw: String): String? {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return trimmed.substring(start, end + 1)
    }

    /** 当模型未返回 `summary` 时根据有效建议自动生成简洁中文摘要。 */
    private fun buildFallbackSummary(
        title: String?,
        tagId: String?,
        props: Map<String, JsonElement>,
        hasStyleOptimization: Boolean,
        input: NoteOrganizeInput,
    ): String {
        val parts = mutableListOf<String>()
        if (title != null) parts += "优化标题"
        if (tagId != null) {
            val tagName = input.availableTags.firstOrNull { it.tagId == tagId }?.name ?: tagId
            parts += "匹配笔记类型「$tagName」"
        }
        if (props.isNotEmpty()) parts += "补充 ${props.size} 项属性/标签"
        if (hasStyleOptimization) parts += "优化正文排版"
        return if (parts.isEmpty()) "已完成智能整理分析" else "建议：${parts.joinToString("、")}"
    }
}

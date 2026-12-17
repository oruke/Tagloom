package com.oruke.tagloom.core.ai

import kotlinx.coroutines.CancellationException

/**
 * 描述异步会话标题生成的结果与计费明细。
 */
data class AgentTitleGenerationResult(
    /** 生成并清洗后的最终单行会话标题。 */
    val title: String,
    /** 是否由模型实时生成（为 `false` 表示已优雅回退为首句摘要）。 */
    val fromModel: Boolean,
    /** 模型生成标题消耗的少量计费 Token（回退或未返回时为空）。 */
    val usage: AiTokenUsage? = null,
)

/**
 * 为内置 Agent 会话提供无工具、关闭深度思考、低输出上限的异步智能标题生成服务。
 *
 * 在首轮问答完成后后台调用，不阻塞用户输入；若接口异常或返回无效文本则静默回退至首句裁剪标题。
 */
object AgentTitleGenerator {
    /** 标题生成最大输出 Token 上限，保持极低延迟与极低费用。 */
    private const val TITLE_MAX_OUTPUT_TOKENS: Int = 48

    /** 清洗后标题最大字符长度。 */
    private const val MAX_TITLE_CHARS: Int = 24

    /** 传给标题模型的用户提问最大截取字符数。 */
    private const val MAX_PROMPT_SNIPPET_CHARS: Int = 360

    /** 传给标题模型的助手回复最大截取字符数。 */
    private const val MAX_REPLY_SNIPPET_CHARS: Int = 360

    /** 剥离模型可能附带的引导前缀正则。 */
    private val LEADING_LABEL_REGEX: Regex = Regex("^(?:标题|会话标题|Title)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)

    /** 剥离 Markdown 装饰与成对引号字符集。 */
    private val WRAPPER_CHARS: Set<Char> = setOf('"', '\'', '`', '*', '#', '《', '》', '「', '」', '“', '”', '‘', '’')

    /**
     * 基于首轮用户提问与助手回复异步生成简洁准确的会话标题。
     *
     * @param userPrompt 首轮用户提问文本（可包含划选引用摘要）。
     * @param assistantReply 首轮助手回复正文。
     * @param model 执行标题生成的模型配置（优先 `titleModelId`，回退当前会话模型）。
     * @param connection 对应模型所属的 Provider 连接配置。
     * @param resolvedApiKey 当前会话内存中按需解析的 API Key；免密端点为空。
     * @param streamPort 可取消的流式模型通信端口。
     * @return 生成结果（包含清洗后的标题、是否来自模型与可选计费明细）。
     */
    suspend fun generateTitle(
        userPrompt: String,
        assistantReply: String,
        model: AiModelConfig,
        connection: AiProviderConnection,
        resolvedApiKey: String?,
        streamPort: AiStreamPort,
    ): AgentTitleGenerationResult {
        val fallbackTitle = AgentHarnessPromptService.deriveInitialTitle(userPrompt)
        val promptClipped = userPrompt.trim().take(MAX_PROMPT_SNIPPET_CHARS)
        val replyClipped = assistantReply.trim().take(MAX_REPLY_SNIPPET_CHARS)
        if (promptClipped.isEmpty()) {
            return AgentTitleGenerationResult(title = fallbackTitle, fromModel = false)
        }

        val messages = listOf(
            AiChatMessage(
                role = AiChatRole.SYSTEM,
                content = "你是会话标题生成器。请根据用户的提问和助手的回答，提炼一个 6 到 18 个字左右的简短会话标题，与用户提问使用相同语言。只输出标题纯文本，不要带引号、书名号、序号、Markdown 符号、标点结尾或任何解释。",
            ),
            AiChatMessage(
                role = AiChatRole.USER,
                content = buildString {
                    appendLine("用户提问：$promptClipped")
                    if (replyClipped.isNotEmpty()) {
                        appendLine("助手回复摘要：$replyClipped")
                    }
                    append("请直接输出标题：")
                },
            ),
        )

        return try {
            val buffer = StringBuilder()
            var reportedUsage: AiTokenUsage? = null
            streamPort.stream(
                AiStreamRequest(
                    connection = connection,
                    resolvedApiKey = resolvedApiKey,
                    modelId = model.modelId,
                    messages = messages,
                    tools = emptyList(),
                    thinkingEffort = AiThinkingEffort.OFF,
                    temperature = 0.3,
                    maxOutputTokens = TITLE_MAX_OUTPUT_TOKENS,
                ),
            ).collect { event ->
                when (event) {
                    is AiStreamEvent.TextDelta -> buffer.append(event.text)
                    is AiStreamEvent.Completed -> reportedUsage = event.usage
                    else -> Unit
                }
            }
            val cleaned = sanitizeGeneratedTitle(buffer.toString())
            if (cleaned.isEmpty() || AgentHarnessPromptService.isDefaultPlaceholderTitle(cleaned)) {
                AgentTitleGenerationResult(title = fallbackTitle, fromModel = false, usage = reportedUsage)
            } else {
                AgentTitleGenerationResult(title = cleaned, fromModel = true, usage = reportedUsage)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            AgentTitleGenerationResult(title = fallbackTitle, fromModel = false)
        }
    }

    /**
     * 判断给定会话标题是否仍为初始默认占位标题。
     *
     * @param title 当前会话标题。
     * @return 仍为默认占位标题时返回 `true`。
     */
    fun isDefaultPlaceholderTitle(title: String): Boolean =
        AgentHarnessPromptService.isDefaultPlaceholderTitle(title)

    /**
     * 从首轮提问派生紧凑兜底会话标题（离线或模型异常时使用）。
     *
     * @param prompt 首轮用户提问文本。
     * @return 紧凑单行兜底标题。
     */
    fun deriveFallbackTitle(prompt: String): String =
        AgentHarnessPromptService.deriveInitialTitle(prompt)

    /**
     * 清洗模型返回的原始标题文本，去除换行、Markdown 标记、引号、冗余前缀与句末标点。
     *
     * @param raw 模型原始输出字符串。
     * @return 清洗后的单行紧凑标题；无效时返回空串。
     */
    internal fun sanitizeGeneratedTitle(raw: String): String {
        val firstLine = raw.lineSequence()
            .map(String::trim)
            .firstOrNull(String::isNotEmpty)
            .orEmpty()
        if (firstLine.isEmpty()) return ""
        val withoutLabel = LEADING_LABEL_REGEX.replace(firstLine, "").trim()
        val unwrapped = withoutLabel
            .trimEnd('。', '.', '！', '!', '？', '?', '；', ';', '，', ',', ' ')
            .trim { ch -> ch.isWhitespace() || ch in WRAPPER_CHARS }
            .trimEnd('。', '.', '！', '!', '？', '?', '；', ';', '，', ',')
            .trim()
        if (unwrapped.isEmpty()) return ""
        return if (unwrapped.length <= MAX_TITLE_CHARS) unwrapped else unwrapped.take(MAX_TITLE_CHARS) + "…"
    }
}

package com.oruke.tagloom.core.ai

/**
 * 定义常用 AI 服务商与自定义连接的一键预设类别。
 */
enum class AiConnectionPresetKind {
    /** Google Gemini 官方原生端点（默认绑定 `Gemini 原生` 协议）。 */
    GEMINI,

    /** OpenAI 官方端点（默认绑定 `OpenAI Responses` 协议）。 */
    OPENAI,

    /** Anthropic Claude 官方原生端点（默认绑定 `Anthropic Messages` 协议）。 */
    ANTHROPIC,

    /** DeepSeek 官方端点（`OpenAI Chat Completions` 兼容协议）。 */
    DEEPSEEK,

    /** OpenRouter 聚合路由端点（`OpenAI Chat Completions` 兼容协议）。 */
    OPENROUTER,

    /** 阿里云百炼 / 通义千问 DashScope 兼容端点。 */
    DASHSCOPE_QWEN,

    /** 智谱 BigModel GLM 兼容端点。 */
    ZHIPU_GLM,

    /** 月之暗面 Moonshot / Kimi 兼容端点。 */
    MOONSHOT_KIMI,

    /** 硅基流动 SiliconFlow 兼容端点。 */
    SILICONFLOW,

    /** xAI Grok 官方兼容端点。 */
    XAI_GROK,

    /** Ollama 本机免密端点（`http://127.0.0.1:11434/v1`）。 */
    OLLAMA_LOCAL,

    /** LM Studio 本机免密端点（`http://127.0.0.1:1234/v1`）。 */
    LM_STUDIO_LOCAL,

    /** 自定义 OpenAI 兼容或自定义反代中转端点。 */
    OPENAI_COMPATIBLE,
}

/**
 * 描述内置服务商推荐的常用模型条目，供用户在未拉取 `/models` 前快速一键启用。
 */
data class AiPresetModelSuggestion(
    /** 远端原始模型标识符。 */
    val modelId: String,
    /** 便于识别的界面展示名称。 */
    val displayName: String,
    /** 推荐的上下文窗口 Token 容量。 */
    val contextWindowTokens: Int,
    /** 推荐支持的深度思考档位列表。 */
    val supportedThinkingEfforts: List<AiThinkingEffort> = emptyList(),
)

/**
 * 描述一个服务商预设模板的默认连接标识、地址、协议与推荐模型清单，不含任何真实密钥。
 */
data class AiConnectionPresetTemplate(
    /** 预设枚举标识。 */
    val kind: AiConnectionPresetKind,
    /** 内置服务商在设置列表中使用的稳定建议 `connectionId`（自定义模板可生成独立 ID）。 */
    val suggestedConnectionId: String,
    /** 预设默认连接显示名称。 */
    val defaultName: String,
    /** 预设默认 Base URL。 */
    val defaultBaseUrl: String,
    /** 预设绑定的底层流式协议。 */
    val protocol: AiProtocolKind,
    /** 预设默认认证方式。 */
    val authMode: AiAuthMode,
    /** 推荐的桌面环境变量名提示。 */
    val suggestedEnvVarName: String? = null,
    /** 是否属于可直接在左栏展示的固定内置厂商（`OPENAI_COMPATIBLE` 为自定义新建模板）。 */
    val builtInProvider: Boolean = true,
    /** 常用推荐模型列表，供未拉取远端目录时快捷一键加入。 */
    val suggestedModels: List<AiPresetModelSuggestion> = emptyList(),
)

/**
 * 提供 12 个主流 AI 服务商 + 自定义 OpenAI 兼容预设，以及常见模型上下文窗口与深度思考推断规则。
 */
object AiConnectionPresets {
    /** 标准低/中/高三档深度思考预算列表。 */
    private val STANDARD_THINKING_EFFORTS: List<AiThinkingEffort> = listOf(
        AiThinkingEffort.LOW,
        AiThinkingEffort.MEDIUM,
        AiThinkingEffort.HIGH,
    )

    /** 全部服务商连接预设模板列表（按常用优先级排序）。 */
    val templates: List<AiConnectionPresetTemplate> = listOf(
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.GEMINI,
            suggestedConnectionId = "provider-gemini",
            defaultName = "Google Gemini",
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            protocol = AiProtocolKind.GEMINI_NATIVE,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "GEMINI_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "gemini-2.5-pro",
                    displayName = "Gemini 2.5 Pro",
                    contextWindowTokens = 1_000_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "gemini-2.5-flash",
                    displayName = "Gemini 2.5 Flash",
                    contextWindowTokens = 1_000_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "gemini-2.5-flash-lite",
                    displayName = "Gemini 2.5 Flash-Lite",
                    contextWindowTokens = 1_000_000,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.OPENAI,
            suggestedConnectionId = "provider-openai",
            defaultName = "OpenAI",
            defaultBaseUrl = "https://api.openai.com/v1",
            protocol = AiProtocolKind.OPENAI_RESPONSES,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "OPENAI_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "gpt-5",
                    displayName = "GPT-5",
                    contextWindowTokens = 256_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "gpt-4.1",
                    displayName = "GPT-4.1",
                    contextWindowTokens = 1_000_000,
                ),
                AiPresetModelSuggestion(
                    modelId = "o4-mini",
                    displayName = "o4-mini",
                    contextWindowTokens = 200_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.ANTHROPIC,
            suggestedConnectionId = "provider-anthropic",
            defaultName = "Anthropic",
            defaultBaseUrl = "https://api.anthropic.com/v1",
            protocol = AiProtocolKind.ANTHROPIC_MESSAGES,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "ANTHROPIC_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "claude-sonnet-4-5",
                    displayName = "Claude Sonnet 4.5",
                    contextWindowTokens = 200_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "claude-opus-4-1",
                    displayName = "Claude Opus 4.1",
                    contextWindowTokens = 200_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "claude-haiku-4-5",
                    displayName = "Claude Haiku 4.5",
                    contextWindowTokens = 200_000,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.DEEPSEEK,
            suggestedConnectionId = "provider-deepseek",
            defaultName = "DeepSeek",
            defaultBaseUrl = "https://api.deepseek.com/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "DEEPSEEK_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "deepseek-chat",
                    displayName = "DeepSeek Chat",
                    contextWindowTokens = 128_000,
                ),
                AiPresetModelSuggestion(
                    modelId = "deepseek-reasoner",
                    displayName = "DeepSeek Reasoner",
                    contextWindowTokens = 128_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.OPENROUTER,
            suggestedConnectionId = "provider-openrouter",
            defaultName = "OpenRouter",
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "OPENROUTER_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "google/gemini-2.5-pro",
                    displayName = "Gemini 2.5 Pro",
                    contextWindowTokens = 1_000_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "anthropic/claude-sonnet-4",
                    displayName = "Claude Sonnet 4",
                    contextWindowTokens = 200_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.DASHSCOPE_QWEN,
            suggestedConnectionId = "provider-dashscope-qwen",
            defaultName = "阿里云百炼 (Qwen)",
            defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "DASHSCOPE_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "qwen-max",
                    displayName = "Qwen Max",
                    contextWindowTokens = 128_000,
                ),
                AiPresetModelSuggestion(
                    modelId = "qwen-plus",
                    displayName = "Qwen Plus",
                    contextWindowTokens = 128_000,
                ),
                AiPresetModelSuggestion(
                    modelId = "qwq-plus",
                    displayName = "QwQ Plus",
                    contextWindowTokens = 128_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.ZHIPU_GLM,
            suggestedConnectionId = "provider-zhipu-glm",
            defaultName = "智谱 GLM",
            defaultBaseUrl = "https://open.bigmodel.cn/api/paas/v4",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "ZHIPU_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "glm-4.5",
                    displayName = "GLM-4.5",
                    contextWindowTokens = 128_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "glm-4.5-air",
                    displayName = "GLM-4.5 Air",
                    contextWindowTokens = 128_000,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.MOONSHOT_KIMI,
            suggestedConnectionId = "provider-moonshot-kimi",
            defaultName = "月之暗面 (Kimi)",
            defaultBaseUrl = "https://api.moonshot.cn/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "MOONSHOT_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "kimi-k2-0905-preview",
                    displayName = "Kimi K2",
                    contextWindowTokens = 256_000,
                ),
                AiPresetModelSuggestion(
                    modelId = "moonshot-v1-128k",
                    displayName = "Moonshot v1 128K",
                    contextWindowTokens = 128_000,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.SILICONFLOW,
            suggestedConnectionId = "provider-siliconflow",
            defaultName = "硅基流动 (SiliconFlow)",
            defaultBaseUrl = "https://api.siliconflow.cn/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "SILICONFLOW_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "deepseek-ai/DeepSeek-V3",
                    displayName = "DeepSeek-V3",
                    contextWindowTokens = 128_000,
                ),
                AiPresetModelSuggestion(
                    modelId = "deepseek-ai/DeepSeek-R1",
                    displayName = "DeepSeek-R1",
                    contextWindowTokens = 128_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.XAI_GROK,
            suggestedConnectionId = "provider-xai-grok",
            defaultName = "xAI Grok",
            defaultBaseUrl = "https://api.x.ai/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "XAI_API_KEY",
            suggestedModels = listOf(
                AiPresetModelSuggestion(
                    modelId = "grok-4",
                    displayName = "Grok 4",
                    contextWindowTokens = 256_000,
                    supportedThinkingEfforts = STANDARD_THINKING_EFFORTS,
                ),
                AiPresetModelSuggestion(
                    modelId = "grok-3",
                    displayName = "Grok 3",
                    contextWindowTokens = 128_000,
                ),
            ),
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.OLLAMA_LOCAL,
            suggestedConnectionId = "provider-ollama-local",
            defaultName = "Ollama (本地)",
            defaultBaseUrl = "http://127.0.0.1:11434/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.NONE,
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.LM_STUDIO_LOCAL,
            suggestedConnectionId = "provider-lm-studio-local",
            defaultName = "LM Studio (本地)",
            defaultBaseUrl = "http://127.0.0.1:1234/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.NONE,
        ),
        AiConnectionPresetTemplate(
            kind = AiConnectionPresetKind.OPENAI_COMPATIBLE,
            suggestedConnectionId = "provider-openai-compatible",
            defaultName = "OpenAI 兼容",
            defaultBaseUrl = "https://api.deepseek.com/v1",
            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
            authMode = AiAuthMode.KEYSTORE,
            suggestedEnvVarName = "OPENAI_API_KEY",
            builtInProvider = false,
        ),
    )

    /** 可直接展示在 AI 设置左栏的 12 个内置主流服务商列表。 */
    val builtInProviders: List<AiConnectionPresetTemplate>
        get() = templates.filter(AiConnectionPresetTemplate::builtInProvider)

    /**
     * 按预设类型获取对应的默认模板配置。
     *
     * @param kind 目标预设类别。
     * @return 对应的连接预设模板。
     */
    fun templateFor(kind: AiConnectionPresetKind): AiConnectionPresetTemplate =
        templates.first { template -> template.kind == kind }

    /**
     * 按连接 ID 或默认地址反查匹配的内置服务商模板，用于回显推荐模型与恢复默认地址。
     *
     * @param connection 已保存的 Provider 连接。
     * @return 匹配到的内置预设；无法唯一归属时返回空。
     */
    fun matchBuiltInTemplate(connection: AiProviderConnection): AiConnectionPresetTemplate? {
        val byId = builtInProviders.firstOrNull { it.suggestedConnectionId == connection.connectionId }
        if (byId != null) return byId
        val normalizedUrl = connection.baseUrl.trim().trimEnd('/').lowercase()
        return builtInProviders.firstOrNull { preset ->
            preset.defaultBaseUrl.trimEnd('/').lowercase() == normalizedUrl && preset.protocol == connection.protocol
        }
    }

    /**
     * 根据远端拉取或手动输入的 `modelId` 推断合理的初始上下文窗口大小（用户可随时手动调整）。
     *
     * @param modelId 原始模型标识。
     * @return 落在合法区间内的推荐 `contextWindowTokens`。
     */
    fun inferRecommendedContextWindowTokens(modelId: String): Int {
        val normalized = modelId.trim().lowercase()
        return when {
            normalized.contains("gpt-4.1") ||
                normalized.contains("gemini-4") ||
                normalized.contains("gemini-3") ||
                normalized.contains("gemini-2.5") ||
                normalized.contains("gemini-2.0") ||
                normalized.contains("gemini-1.5") -> 1_000_000
            normalized.contains("gpt-5") ||
                normalized.contains("kimi-k2") ||
                normalized.contains("grok-4") -> 256_000
            normalized.startsWith("o1") ||
                normalized.startsWith("o3") ||
                normalized.startsWith("o4") ||
                normalized.contains("/o3") ||
                normalized.contains("/o4") ||
                normalized.contains("claude") -> 200_000
            normalized.contains("deepseek") ||
                normalized.contains("gpt-4o") ||
                normalized.contains("qwen") ||
                normalized.contains("qwq") ||
                normalized.contains("glm-4") ||
                normalized.contains("glm-z1") ||
                normalized.contains("moonshot-v1-128k") ||
                normalized.contains("grok-3") ||
                normalized.contains("llama-3") ||
                normalized.contains("llama3") ||
                normalized.contains("gemma-3") -> 128_000
            normalized.contains("mistral-small") || normalized.contains("yi-") -> 32_000
            else -> AiModelConfig.DEFAULT_CONTEXT_WINDOW_TOKENS
        }
    }

    /**
     * 根据常见推理模型命名推断初始可选深度思考档位列表。
     *
     * @param modelId 原始模型标识。
     * @return 若识别为推理模型则返回低/中/高三档，否则返回空列表。
     */
    fun inferSupportedThinkingEfforts(modelId: String): List<AiThinkingEffort> {
        val normalized = modelId.trim().lowercase()
        val isReasoning = normalized.startsWith("o1") ||
            normalized.startsWith("o3") ||
            normalized.startsWith("o4") ||
            normalized.contains("/o3") ||
            normalized.contains("/o4") ||
            normalized.contains("gpt-5") ||
            normalized.contains("gemini-2.5") ||
            normalized.contains("gemini-3") ||
            normalized.contains("gemini-4") ||
            normalized.contains("claude-3-7") ||
            normalized.contains("claude-3.7") ||
            normalized.contains("claude-sonnet-4") ||
            normalized.contains("claude-opus-4") ||
            normalized.contains("claude-4") ||
            normalized.contains("reasoner") ||
            normalized.contains("deepseek-r1") ||
            normalized.contains("deepseek-v3.2") ||
            normalized.contains("qwq") ||
            normalized.contains("qwen3") ||
            normalized.contains("glm-4.5") ||
            normalized.contains("glm-z1") ||
            normalized.contains("grok-4") ||
            normalized.contains("thinking")
        return if (isReasoning) STANDARD_THINKING_EFFORTS else emptyList()
    }

    /**
     * 将整数 Token 容量格式化为紧凑可读文案（如 `128K`、`102.4K`、`1M`）。
     *
     * @param tokens Token 整数值。
     * @return 紧凑人类可读字符串。
     */
    fun formatTokenCount(tokens: Int): String {
        if (tokens >= 1_000_000 && tokens % 1_000_000 == 0) {
            return "${tokens / 1_000_000}M"
        }
        if (tokens >= 1_000) {
            val tenths = (tokens * 10L) / 1_000L
            return if (tenths % 10L == 0L) {
                "${tenths / 10L}K"
            } else {
                "${tenths / 10L}.${tenths % 10L}K"
            }
        }
        return tokens.toString()
    }
}

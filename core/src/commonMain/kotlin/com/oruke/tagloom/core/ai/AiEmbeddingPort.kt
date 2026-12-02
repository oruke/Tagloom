package com.oruke.tagloom.core.ai

/**
 * 描述调用已配置 Embedding 模型对一批受控 `ALLOW` 文本或自然语言查询生成稠密语义向量的请求。
 */
data class AiEmbeddingRequest(
    /** 目标 Provider 连接配置（支持 OpenAI 兼容、本地 Ollama `/v1` 与 Gemini 原生协议）。 */
    val connection: AiProviderConnection,
    /** 目标 Embedding 模型 ID（如 `text-embedding-3-small`、`nomic-embed-text`、`text-embedding-004`）。 */
    val modelId: String,
    /** 待向量化的纯文本列表；严禁包含任何 `REFERENCE_ONLY` 或 `LOCKED` 笔记内容。 */
    val inputs: List<String>,
    /** 仅在已解锁会话内存中按需解析的 API Key；免密模式（如本地 Ollama）为空。 */
    val resolvedApiKey: String?,
    /** 可选目标输出维度（用于支持 Matryoshka 截断维度的模型）；为空时采用模型默认维度。 */
    val dimensions: Int? = null,
)

/**
 * 抽象跨平台文本 Embedding 计算端口，供可选语义向量索引与混合检索使用。
 */
interface AiEmbeddingPort {
    /**
     * 为 [request.inputs] 批量生成与输入顺序严格一一对应的浮点语义向量。
     *
     * @param request 已校验隐私边界的 Embedding 请求。
     * @return 与输入等长的浮点向量列表。
     */
    suspend fun embed(request: AiEmbeddingRequest): List<FloatArray>
}

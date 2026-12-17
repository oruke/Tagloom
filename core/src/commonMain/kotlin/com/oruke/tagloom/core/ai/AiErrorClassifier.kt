package com.oruke.tagloom.core.ai

/**
 * 提供跨平台一致的流式模型异常脱敏分类与首字前瞬时可重试判定。
 *
 * 严格约束：任何分类输出仅包含受控错误大类与脱敏诊断码，严禁包含 API Key、请求头、端点 URL 或笔记明文。
 */
object AiErrorClassifier {
    /** 允许作为非 [AiProviderException] 兜底诊断标签的安全标识符字符集。 */
    private val SAFE_FALLBACK_TAG_REGEX: Regex = Regex("[A-Za-z0-9_.:-]{1,48}")

    /** 首字到达前允许短退避自动重试的上游瞬时 HTTP 5xx 状态码集合。 */
    private val RETRYABLE_SERVER_STATUS_CODES: Set<Int> = setOf(502, 503, 504)

    /**
     * 将单轮模型调用期间捕获到的非取消异常归一化为「错误大类:脱敏诊断码」编码。
     *
     * @param error 运行期间捕获的异常实例。
     * @return 形如 `server:http_503_UNAVAILABLE`、`timeout:first_byte_timeout`、`network:connection_reset` 的脱敏编码。
     */
    fun classify(error: Throwable): String {
        if (error is AiProviderException) {
            val category = when (error.kind) {
                AiErrorKind.UNAUTHORIZED, AiErrorKind.FORBIDDEN -> "auth"
                AiErrorKind.RATE_LIMITED -> "rate_limit"
                AiErrorKind.INVALID_REQUEST -> "invalid_request"
                AiErrorKind.NOT_FOUND -> "not_found"
                AiErrorKind.SERVER_ERROR -> "server"
                AiErrorKind.TIMEOUT -> "timeout"
                AiErrorKind.NETWORK -> "network"
                AiErrorKind.PROTOCOL -> "protocol"
                AiErrorKind.CANCELLED -> "turn_failed"
            }
            val diag = error.diagnosticCode.trim().take(48).ifEmpty { error.kind.name.lowercase() }
            return "$category:$diag"
        }
        val raw = error.message.orEmpty().trim()
        val safeTag = SAFE_FALLBACK_TAG_REGEX.find(raw)?.value
            ?: error::class.simpleName?.take(32)
            ?: "unknown"
        return when {
            raw.contains("api-key", ignoreCase = true) || raw.contains("key", ignoreCase = true) -> "auth:$safeTag"
            raw.contains("model-not-configured", ignoreCase = true) -> "invalid_request:$safeTag"
            else -> "turn_failed:$safeTag"
        }
    }

    /**
     * 判断给定 [AiProviderException] 是否属于在**尚未收到任何正文/思考/工具事件前**可安全自动退避重试的瞬时故障。
     *
     * 仅放行 `502`/`503`/`504`、`429` 及首字前建连超时/读超时/网络断连；
     * 鉴权失败（401/403）、参数拒绝（400/422）、端点不存在（404）与协议解析错绝不无意义重试。
     *
     * @param error 上游模型通信异常。
     * @return 适合在首字到达前短退避重试时返回 `true`。
     */
    fun isPreFirstByteRetryable(error: AiProviderException): Boolean = when (error.kind) {
        AiErrorKind.RATE_LIMITED -> true
        AiErrorKind.SERVER_ERROR -> error.statusCode in RETRYABLE_SERVER_STATUS_CODES
        AiErrorKind.TIMEOUT, AiErrorKind.NETWORK -> true
        AiErrorKind.UNAUTHORIZED,
        AiErrorKind.FORBIDDEN,
        AiErrorKind.NOT_FOUND,
        AiErrorKind.INVALID_REQUEST,
        AiErrorKind.PROTOCOL,
        AiErrorKind.CANCELLED,
        -> false
    }
}

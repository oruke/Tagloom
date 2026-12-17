package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProviderException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException

/**
 * 控制 [KtorAiStreamPort] 在首字到达前遇到瞬时故障时的短退避重试策略。
 */
data class AiStreamRetryPolicy(
    /** 首字到达前允许的最大自动重试次数（默认 `2` 次；`0` 表示关闭自动重试）。 */
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    /** 第 `1..N` 次重试前的默认退避等待毫秒数序列（默认 `1.5s -> 3s`）。 */
    val backoffDelaysMillis: List<Long> = DEFAULT_BACKOFF_DELAYS_MILLIS,
    /** 当上游响应头携带 `Retry-After` 时允许的最小等待毫秒数。 */
    val minRetryAfterMillis: Long = DEFAULT_MIN_RETRY_AFTER_MILLIS,
    /** 当上游响应头携带 `Retry-After` 时允许的最大等待毫秒数上限，防止异常长等待阻塞界面。 */
    val maxRetryAfterMillis: Long = DEFAULT_MAX_RETRY_AFTER_MILLIS,
) {
    init {
        require(maxRetries >= 0) { "最大重试次数不能为负数" }
        require(minRetryAfterMillis >= 0L && maxRetryAfterMillis >= minRetryAfterMillis) {
            "Retry-After 毫秒范围配置无效"
        }
    }

    /**
     * 计算第 [attempt] 次重试前应等待的退避毫秒数；若上游提供合法 `Retry-After` 则在安全区间内优先遵循。
     *
     * @param attempt 当前即将执行的重试序号（从 `1` 开始）。
     * @param retryAfterMillis 上游响应头解析出的可选建议毫秒数。
     * @return 实际应等待的毫秒数。
     */
    fun resolveDelayMillis(attempt: Int, retryAfterMillis: Long?): Long {
        if (retryAfterMillis != null && retryAfterMillis > 0L) {
            return retryAfterMillis.coerceIn(minRetryAfterMillis, maxRetryAfterMillis)
        }
        val idx = (attempt - 1).coerceAtLeast(0)
        return backoffDelaysMillis.getOrNull(idx)
            ?: backoffDelaysMillis.lastOrNull()
            ?: DEFAULT_BACKOFF_DELAYS_MILLIS.last()
    }

    companion object {
        /** 默认首字前最大自动重试次数。 */
        const val DEFAULT_MAX_RETRIES: Int = 2

        /** 默认指数短退避序列（1.5 秒、3 秒）。 */
        val DEFAULT_BACKOFF_DELAYS_MILLIS: List<Long> = listOf(1_500L, 3_000L)

        /** 遵守 `Retry-After` 的最小等待下限（1 秒）。 */
        const val DEFAULT_MIN_RETRY_AFTER_MILLIS: Long = 1_000L

        /** 遵守 `Retry-After` 的最大等待上限（10 秒）。 */
        const val DEFAULT_MAX_RETRY_AFTER_MILLIS: Long = 10_000L

        /** 默认生产策略实例。 */
        val DEFAULT: AiStreamRetryPolicy = AiStreamRetryPolicy()
    }
}

/**
 * 将 Ktor 跨平台底层网络、超时与 TLS 异常归一化为脱敏且可精确归因的 [AiProviderException]。
 *
 * 严格遵循零明文泄露原则：仅依据异常类型层级与安全类名关键字分类，绝不读取或回显底层异常消息中的主机名、路径或载荷。
 */
internal object AiStreamErrorClassifier {
    /** 遍历异常因果链的最大深度保护上限，防止循环引用。 */
    private const val MAX_CAUSE_DEPTH: Int = 6

    /**
     * 将任意非取消传输层异常映射为带精准脱敏诊断码的 [AiProviderException]。
     *
     * @param error Ktor 客户端抛出的异常。
     * @param receivedFirstEvent 发生异常前是否已经收到并向下游发出过任意有效事件。
     * @return 标准化 [AiProviderException]。
     */
    fun classifyTransportFailure(
        error: Throwable,
        receivedFirstEvent: Boolean,
    ): AiProviderException {
        if (error is AiProviderException) return error

        val chain = collectCauseChain(error)
        for (cause in chain) {
            val simpleName = cause::class.simpleName.orEmpty()
            val message = cause.message.orEmpty()
            when {
                cause is ConnectTimeoutException ||
                    simpleName.contains("ConnectTimeout", ignoreCase = true) ||
                    message.contains("Connect timeout", ignoreCase = true) -> {
                    return AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = "connect_timeout")
                }

                cause is SocketTimeoutException ||
                    simpleName.contains("SocketTimeout", ignoreCase = true) ||
                    simpleName.contains("ReadTimeout", ignoreCase = true) ||
                    simpleName.contains("InterruptedByTimeout", ignoreCase = true) ||
                    message.contains("Socket timeout", ignoreCase = true) ||
                    message.contains("Read timed out", ignoreCase = true) -> {
                    val diag = if (receivedFirstEvent) "stream_read_timeout" else "first_byte_timeout"
                    return AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = diag)
                }

                cause is HttpRequestTimeoutException ||
                    message.contains("Request timeout", ignoreCase = true) -> {
                    return AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = "request_timeout")
                }

                simpleName.contains("Timeout", ignoreCase = true) ||
                    message.contains("timed out", ignoreCase = true) -> {
                    val diag = if (receivedFirstEvent) "stream_read_timeout" else "first_byte_timeout"
                    return AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = diag)
                }
            }
        }

        for (cause in chain) {
            val simpleName = cause::class.simpleName.orEmpty()
            when {
                simpleName.contains("UnresolvedAddress", ignoreCase = true) ||
                    simpleName.contains("UnknownHost", ignoreCase = true) -> {
                    return AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "dns_unresolved")
                }

                simpleName.contains("TLS", ignoreCase = true) ||
                    simpleName.contains("SSL", ignoreCase = true) ||
                    simpleName.contains("Cert", ignoreCase = true) ||
                    simpleName.contains("Handshake", ignoreCase = true) -> {
                    return AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "tls_handshake_failed")
                }

                simpleName.contains("ConnectException", ignoreCase = true) -> {
                    return AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "connection_refused")
                }

                simpleName.contains("EOF", ignoreCase = true) ||
                    simpleName.contains("ClosedReceiveChannel", ignoreCase = true) ||
                    simpleName.contains("ClosedByteChannel", ignoreCase = true) ||
                    simpleName.contains("ClosedChannel", ignoreCase = true) ||
                    simpleName.contains("SocketException", ignoreCase = true) -> {
                    return AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "connection_reset")
                }
            }
        }

        return AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "network_transport_failed")
    }

    /**
     * 解析 HTTP `Retry-After` 响应头中的整数秒值，仅接受有限正整数，避免非法头值影响控制流。
     *
     * @param headerValue 原始 `Retry-After` 请求头值。
     * @return 解析后的毫秒数；缺失或无法解析时返回 `null`。
     */
    fun parseRetryAfterMillis(headerValue: String?): Long? {
        val trimmed = headerValue?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val seconds = trimmed.toLongOrNull() ?: return null
        if (seconds <= 0L) return null
        return seconds.coerceAtMost(3_600L) * 1_000L
    }

    /**
     * 展开有界异常因果链，同时防重避免异常自环死循环。
     *
     * @param root 顶层异常。
     * @return 从外到内的异常序列。
     */
    private fun collectCauseChain(root: Throwable): List<Throwable> {
        val result = mutableListOf<Throwable>()
        var current: Throwable? = root
        while (current != null && result.size < MAX_CAUSE_DEPTH && result.none { it === current }) {
            result += current
            current = current.cause
        }
        return result
    }
}

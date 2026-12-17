package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProviderException
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readLineStrict
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * 表示从 SSE（Server-Sent Events）字节流中解析出的一帧完整事件。
 */
internal data class SseEventFrame(
    /** 可选 `event:` 字段声明的事件类型名称。 */
    val event: String?,
    /** 合并多行 `data:` 后的载荷文本。 */
    val data: String,
)

/**
 * 从 Ktor [ByteReadChannel] 按行解析受容量上限保护的 SSE 事件流。
 *
 * 严格限制单行长度与单帧累积字符数，防止异常服务端通过无限长无换行响应耗尽客户端内存；
 * 当外层协程取消时，底层通道读取立即挂起取消并释放连接。
 */
internal object SseLineReader {
    /** 单行 SSE 文本允许的最大 UTF-16 字符数（512 KiB 级别）。 */
    private const val MAX_LINE_CHARS: Int = 512 * 1024

    /** 单帧 SSE 事件允许的最大累计字符数（2 MiB 级别）。 */
    private const val MAX_EVENT_DATA_CHARS: Int = 2 * 1024 * 1024

    /** OpenAI 兼容协议约定的流结束哨兵。 */
    const val DONE_SENTINEL: String = "[DONE]"

    /**
     * 逐帧读取 SSE 事件并回调 [onFrame]，遇到 `[DONE]` 或 EOF 时正常返回。
     *
     * 当指定 [readTimeoutMillis] 时，对每行读取施加显式协程读超时，避免 Ktor CIO 分块解码器在底层套接字超时后
     * 仅关闭通道而丢失 `SocketTimeoutException` 根因；同时严格区分「首帧到达前超时」与「流式输出中途超时」。
     *
     * @param channel HTTP 响应字节通道。
     * @param readTimeoutMillis 可选单行空闲读超时毫秒数；为空时不额外施加协程级读超时。
     * @param onFrame 每解析出一帧非空事件时触发的挂起回调。
     */
    suspend fun readFrames(
        channel: ByteReadChannel,
        readTimeoutMillis: Long? = null,
        onFrame: suspend (SseEventFrame) -> Unit,
    ) {
        var currentEvent: String? = null
        val dataBuilder = StringBuilder()
        var hasDataLine = false
        var hasEmittedFrame = false

        suspend fun flushCurrent(): Boolean {
            if (!hasDataLine) {
                currentEvent = null
                return false
            }
            val payload = dataBuilder.toString()
            val eventType = currentEvent
            currentEvent = null
            dataBuilder.setLength(0)
            hasDataLine = false
            if (payload.trim() == DONE_SENTINEL) {
                return true
            }
            hasEmittedFrame = true
            onFrame(SseEventFrame(event = eventType, data = payload))
            return false
        }

        while (!channel.isClosedForRead) {
            val line = try {
                if (readTimeoutMillis != null && readTimeoutMillis > 0L) {
                    withTimeout(readTimeoutMillis) {
                        channel.readLineStrict(limit = MAX_LINE_CHARS.toLong())
                    }
                } else {
                    channel.readLineStrict(limit = MAX_LINE_CHARS.toLong())
                }
            } catch (_: TimeoutCancellationException) {
                val diag = if (hasEmittedFrame) "stream_read_timeout" else "first_byte_timeout"
                throw AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = diag)
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (isSseLineFormatOrLimitError(error)) {
                    throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "sse_line_invalid_or_too_large")
                }
                // 传输超时与套接字断连原样上抛，交由 KtorAiStreamPort 精准归类为 TIMEOUT / NETWORK 并支持首字前重试。
                throw error
            } ?: break

            when {
                line.isEmpty() -> {
                    if (flushCurrent()) return
                }

                line.startsWith(':') -> Unit

                line.startsWith("event:") -> {
                    currentEvent = line.substringAfter("event:").trim()
                }

                line.startsWith("data:") -> {
                    val value = line.substringAfter("data:").let { raw ->
                        if (raw.startsWith(' ')) raw.substring(1) else raw
                    }
                    val addedLength = value.length + if (hasDataLine) 1 else 0
                    if (dataBuilder.length + addedLength > MAX_EVENT_DATA_CHARS) {
                        throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "sse_frame_too_large")
                    }
                    if (hasDataLine) dataBuilder.append('\n')
                    dataBuilder.append(value)
                    hasDataLine = true
                }
            }
        }
        flushCurrent()
    }

    /**
     * 判断底层行读取异常是否属于单行超长或 UTF-8 编码损坏（区别于网络断连与读超时）。
     *
     * @param error `readLineStrict` 抛出的异常。
     * @return 属于协议行格式或长度超限时返回 `true`。
     */
    private fun isSseLineFormatOrLimitError(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 4) {
            val name = current::class.simpleName.orEmpty()
            if (name.contains("TooLongLine", ignoreCase = true) ||
                name.contains("MalformedInput", ignoreCase = true) ||
                name.contains("CharacterCoding", ignoreCase = true)
            ) {
                return true
            }
            current = current.cause
            depth += 1
        }
        return false
    }
}

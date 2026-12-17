package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiChatMessage
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.ai.AiStreamEvent
import com.oruke.tagloom.core.ai.AiStreamRequest
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * 基于真实回环 HTTP 服务器验证 [KtorAiStreamPort] 首字前自动退避重试、首字后禁重试、
 * `Retry-After` 遵循、超时精准归类与取消中断契约。
 */
class KtorAiStreamPortRetryAndTimeoutTest {
    @Test
    fun retriesTransient503BeforeFirstByteAndRecoversOnThirdAttempt() = runBlocking {
        val attempts = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/gemini-test:streamGenerateContent") { exchange ->
            val current = attempts.incrementAndGet()
            if (current <= 2) {
                if (current == 1) {
                    exchange.responseHeaders.add("Retry-After", "1")
                }
                val errorJson = """{"error":{"code":503,"status":"UNAVAILABLE","message":"overloaded"}}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(503, errorJson.size.toLong())
                exchange.responseBody.use { it.write(errorJson) }
            } else {
                val sse = """
                    data: {"candidates":[{"content":{"role":"model","parts":[{"text":"恢复成功"}]},"finishReason":"STOP"}]}

                """.trimIndent().toByteArray()
                exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
                exchange.sendResponseHeaders(200, sse.size.toLong())
                exchange.responseBody.use { it.write(sse) }
            }
        }
        server.start()
        val port = JvmKtorAiStreamPortFactory.create(
            retryPolicy = AiStreamRetryPolicy(
                maxRetries = 2,
                backoffDelaysMillis = listOf(20L, 40L),
                minRetryAfterMillis = 30L,
                maxRetryAfterMillis = 80L,
            ),
        )
        try {
            val connection = testConnection(server.address.port, AiProtocolKind.GEMINI_NATIVE)
            val events = port.stream(testRequest(connection, "gemini-test")).toList()
            val retryEvents = events.filterIsInstance<AiStreamEvent.Retrying>()
            assertEquals(3, attempts.get())
            assertEquals(2, retryEvents.size)
            assertEquals(1, retryEvents[0].attempt)
            assertEquals(2, retryEvents[0].maxAttempts)
            assertEquals(80L, retryEvents[0].delayMillis)
            assertEquals("http_503_UNAVAILABLE", retryEvents[0].reasonCode)
            assertEquals(2, retryEvents[1].attempt)
            assertEquals(40L, retryEvents[1].delayMillis)
            val text = events.filterIsInstance<AiStreamEvent.TextDelta>().joinToString("") { it.text }
            assertEquals("恢复成功", text)
        } finally {
            port.close()
            server.stop(0)
        }
    }

    @Test
    fun stopsAfterMaxRetriesAndDoesNotRetryNonRetryable400() = runBlocking {
        val attempts503 = AtomicInteger(0)
        val attempts400 = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/always-503:streamGenerateContent") { exchange ->
            attempts503.incrementAndGet()
            val body = """{"error":{"code":503,"status":"UNAVAILABLE"}}""".toByteArray()
            exchange.sendResponseHeaders(503, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/v1beta/models/bad-400:streamGenerateContent") { exchange ->
            attempts400.incrementAndGet()
            val body = """{"error":{"code":400,"status":"INVALID_ARGUMENT"}}""".toByteArray()
            exchange.sendResponseHeaders(400, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val port = JvmKtorAiStreamPortFactory.create(
            retryPolicy = AiStreamRetryPolicy(maxRetries = 2, backoffDelaysMillis = listOf(10L, 10L)),
        )
        try {
            val connection = testConnection(server.address.port, AiProtocolKind.GEMINI_NATIVE)
            val err503 = assertFailsWith<AiProviderException> {
                port.stream(testRequest(connection, "always-503")).toList()
            }
            assertEquals(3, attempts503.get())
            assertEquals(AiErrorKind.SERVER_ERROR, err503.kind)
            assertEquals(503, err503.statusCode)
            assertEquals("http_503_UNAVAILABLE", err503.diagnosticCode)

            val err400 = assertFailsWith<AiProviderException> {
                port.stream(testRequest(connection, "bad-400")).toList()
            }
            assertEquals(1, attempts400.get())
            assertEquals(AiErrorKind.INVALID_REQUEST, err400.kind)
            assertEquals("http_400_INVALID_ARGUMENT", err400.diagnosticCode)
        } finally {
            port.close()
            server.stop(0)
        }
    }

    @Test
    fun classifiesFirstByteSseTimeoutWithoutFallingBackToProtocolError() = runBlocking {
        val attempts = AtomicInteger(0)
        val releaseServer = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            attempts.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.flush()
            releaseServer.await(15, TimeUnit.SECONDS)
            runCatching { exchange.responseBody.close() }
        }
        server.start()
        val port = JvmKtorAiStreamPortFactory.create(
            retryPolicy = AiStreamRetryPolicy(maxRetries = 0),
        )
        try {
            val connection = testConnection(
                port = server.address.port,
                protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                timeoutSeconds = 5,
            )
            val err = assertFailsWith<AiProviderException> {
                port.stream(testRequest(connection, "slow-model")).toList()
            }
            assertEquals(1, attempts.get())
            assertEquals(AiErrorKind.TIMEOUT, err.kind, "actualKind=${err.kind}, actualDiag=${err.diagnosticCode}")
            assertTrue(
                err.diagnosticCode == "first_byte_timeout" || err.diagnosticCode == "request_timeout",
                "期望归类为首字超时，实际=${err.diagnosticCode}",
            )
        } finally {
            releaseServer.countDown()
            port.close()
            server.stop(0)
        }
    }

    @Test
    fun neverRetriesAfterFirstTokenHasAlreadyBeenEmitted() = runBlocking {
        val attempts = AtomicInteger(0)
        val releaseServer = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            attempts.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
            exchange.sendResponseHeaders(200, 0)
            val firstChunk = "data: {\"choices\":[{\"delta\":{\"content\":\"前半段\"}}]}\n\n".toByteArray()
            exchange.responseBody.write(firstChunk)
            exchange.responseBody.flush()
            // 首字发出后刻意静默至读超时，验证绝不重复发起第二轮请求
            releaseServer.await(15, TimeUnit.SECONDS)
            runCatching { exchange.responseBody.close() }
        }
        server.start()
        val port = JvmKtorAiStreamPortFactory.create(
            retryPolicy = AiStreamRetryPolicy(maxRetries = 2, backoffDelaysMillis = listOf(10L, 10L)),
        )
        try {
            val connection = testConnection(
                port = server.address.port,
                protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                timeoutSeconds = 5,
            )
            val received = mutableListOf<AiStreamEvent>()
            val err = assertFailsWith<AiProviderException> {
                port.stream(testRequest(connection, "mid-stall")).collect { received += it }
            }
            assertEquals(1, attempts.get(), "首字发出后严禁自动重试")
            assertTrue(received.none { it is AiStreamEvent.Retrying })
            assertEquals("前半段", received.filterIsInstance<AiStreamEvent.TextDelta>().joinToString("") { it.text })
            assertEquals(AiErrorKind.TIMEOUT, err.kind)
            assertEquals("stream_read_timeout", err.diagnosticCode)
        } finally {
            releaseServer.countDown()
            port.close()
            server.stop(0)
        }
    }

    @Test
    fun cancelsImmediatelyDuringRetryBackoffWithoutIssuingSecondRequest() = runBlocking {
        val attempts = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1beta/models/cancel-test:streamGenerateContent") { exchange ->
            attempts.incrementAndGet()
            val body = """{"error":{"code":503,"status":"UNAVAILABLE"}}""".toByteArray()
            exchange.sendResponseHeaders(503, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val port = JvmKtorAiStreamPortFactory.create(
            retryPolicy = AiStreamRetryPolicy(maxRetries = 2, backoffDelaysMillis = listOf(10_000L, 10_000L)),
        )
        try {
            val connection = testConnection(server.address.port, AiProtocolKind.GEMINI_NATIVE)
            val sawRetry = CompletableDeferred<Unit>()
            val job = async(Dispatchers.IO) {
                port.stream(testRequest(connection, "cancel-test")).collect { event ->
                    if (event is AiStreamEvent.Retrying) {
                        sawRetry.complete(Unit)
                    }
                }
            }
            withTimeout(5_000L) { sawRetry.await() }
            job.cancel(CancellationException("user-stopped"))
            delay(80)
            assertEquals(1, attempts.get())
        } finally {
            port.close()
            server.stop(0)
        }
    }

    /** 构造指向本地回环测试服务器的连接配置。 */
    private fun testConnection(
        port: Int,
        protocol: AiProtocolKind,
        timeoutSeconds: Int = 15,
    ): AiProviderConnection = AiProviderConnection(
        connectionId = "test-conn",
        name = "Test Loopback",
        baseUrl = if (protocol == AiProtocolKind.GEMINI_NATIVE) "http://127.0.0.1:$port/v1beta" else "http://127.0.0.1:$port/v1",
        protocol = protocol,
        authMode = AiAuthMode.NONE,
        timeoutSeconds = timeoutSeconds,
    )

    /** 构造最小流式测试请求。 */
    private fun testRequest(
        connection: AiProviderConnection,
        modelId: String,
    ): AiStreamRequest = AiStreamRequest(
        connection = connection,
        resolvedApiKey = null,
        modelId = modelId,
        messages = listOf(AiChatMessage(role = AiChatRole.USER, content = "ping")),
    )
}

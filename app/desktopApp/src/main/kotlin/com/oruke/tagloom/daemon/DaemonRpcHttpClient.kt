package com.oruke.tagloom.daemon

import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.platform.WorkspaceAgentTurnResult
import com.oruke.tagloom.platform.WorkspaceDaemonStatus
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.KSerializer

/**
 * 桌面瘦客户端与本机 `tagloom-daemon` 通信的 owner 回环 HTTP + SSE 客户端。
 *
 * 仅连接 `127.0.0.1` 回环地址，并自动携带当前用户的 DPAPI owner Token。
 */
class DaemonRpcHttpClient(
    /** Daemon 本机回环根地址（如 `http://127.0.0.1:18742`）。 */
    val baseUrl: String,
    /** 当前用户私有的高熵 owner Token。 */
    private val ownerToken: String,
) {
    /** 专用于本机回环通讯的 CIO HTTP 客户端（长连接 SSE 禁用单次读取超时限制）。 */
    private val http: HttpClient = HttpClient(CIO) {
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            requestTimeoutMillis = Long.MAX_VALUE
            socketTimeoutMillis = Long.MAX_VALUE
        }
    }

    /** 规范化后的无尾斜杠基础地址。 */
    private val normalizedBaseUrl: String = baseUrl.trimEnd('/')

    /**
     * 探测本机 Daemon 健康状态与配置摘要。
     *
     * @return 当前运行的 [WorkspaceDaemonStatus]。
     */
    suspend fun fetchStatus(): WorkspaceDaemonStatus {
        val response = http.get("$normalizedBaseUrl/v1/daemon/status") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw decodeRpcException(text, response.status.value)
        }
        return daemonRpcJson.decodeFromString(WorkspaceDaemonStatus.serializer(), text)
    }

    /**
     * 调用无入参、无返回值的本机回环 RPC 操作。
     *
     * @param op RPC 操作名。
     */
    suspend fun callUnit(op: String) {
        postRaw(op, "{}")
    }

    /**
     * 调用带请求体、无返回值的本机回环 RPC 操作。
     *
     * @param op RPC 操作名。
     * @param request 请求载荷。
     * @param reqSerializer 请求序列化器。
     */
    suspend fun <Req> callUnit(
        op: String,
        request: Req,
        reqSerializer: KSerializer<Req>,
    ) {
        postRaw(op, daemonRpcJson.encodeToString(reqSerializer, request))
    }

    /**
     * 调用无入参、有返回值的本机回环 RPC 操作。
     *
     * @param op RPC 操作名。
     * @param resSerializer 响应序列化器。
     * @return 反序列化后的响应对象。
     */
    suspend fun <Res> call(
        op: String,
        resSerializer: KSerializer<Res>,
    ): Res {
        val raw = postRaw(op, "{}")
        return daemonRpcJson.decodeFromString(resSerializer, raw)
    }

    /**
     * 调用带请求体和返回值的本机回环 RPC 操作。
     *
     * @param op RPC 操作名。
     * @param request 请求载荷。
     * @param reqSerializer 请求序列化器。
     * @param resSerializer 响应序列化器。
     * @return 反序列化后的响应对象。
     */
    suspend fun <Req, Res> call(
        op: String,
        request: Req,
        reqSerializer: KSerializer<Req>,
        resSerializer: KSerializer<Res>,
    ): Res {
        val raw = postRaw(op, daemonRpcJson.encodeToString(reqSerializer, request))
        return daemonRpcJson.decodeFromString(resSerializer, raw)
    }

    /**
     * 通过 SSE 流式执行一轮内置 Agent 问答，实时回调中间流式进度并返回最终持久化结果。
     *
     * @param request 单轮问答参数。
     * @param onProgress 流式进度回调。
     * @return 完成后的回合结果。
     */
    internal suspend fun runAgentTurnStream(
        request: DaemonRunAgentTurnRequest,
        onProgress: (AgentHarnessProgress) -> Unit,
    ): WorkspaceAgentTurnResult {
        val encodedBody = daemonRpcJson.encodeToString(DaemonRunAgentTurnRequest.serializer(), request)
        var finalResult: WorkspaceAgentTurnResult? = null
        http.preparePost("$normalizedBaseUrl/v1/daemon/agent/turn") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            header(HttpHeaders.Accept, "text/event-stream")
            contentType(ContentType.Application.Json)
            setBody(encodedBody)
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw decodeRpcException(response.bodyAsText(), response.status.value)
            }
            val channel = response.bodyAsChannel()
            while (true) {
                val line = channel.readUTF8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty()) continue
                val frame = daemonRpcJson.decodeFromString(DaemonAgentTurnStreamFrame.serializer(), payload)
                when (frame.kind) {
                    "progress" -> frame.progress?.let(onProgress)
                    "result" -> finalResult = frame.result
                    "error" -> {
                        val err = frame.error ?: DaemonRpcError("agent_turn_failed", "Agent 执行失败")
                        throw buildRpcException(err)
                    }
                }
            }
        }
        return requireNotNull(finalResult) { "Agent 流式响应提前结束，未返回最终结果" }
    }

    /**
     * 发送停止当前在途内置 Agent 生成的指令。
     *
     * @param request 可选指定会话 ID。
     */
    internal suspend fun stopAgentTurn(request: DaemonStopAgentTurnRequest) {
        val response = http.post("$normalizedBaseUrl/v1/daemon/agent/stop") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(daemonRpcJson.encodeToString(DaemonStopAgentTurnRequest.serializer(), request))
        }
        if (!response.status.isSuccess()) {
            throw decodeRpcException(response.bodyAsText(), response.status.value)
        }
    }

    /** 请求本机 Daemon 安全锁定工作区并退出进程。 */
    suspend fun requestShutdown() {
        val response = http.post("$normalizedBaseUrl/v1/daemon/shutdown") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
        }
        if (!response.status.isSuccess()) {
            throw decodeRpcException(response.bodyAsText(), response.status.value)
        }
    }

    /**
     * 订阅 Daemon 推送的工作区外部变更 SSE 事件流，并在连接中断后自动退避重连。
     *
     * @return 每当外部 Agent 或后台同步确认写入后触发的轻量刷新流。
     */
    fun workspaceChangeEvents(): Flow<Unit> = flow {
        while (true) {
            try {
                http.prepareGet("$normalizedBaseUrl/v1/daemon/events") {
                    header(HttpHeaders.Authorization, "Bearer $ownerToken")
                    header(HttpHeaders.Accept, "text/event-stream")
                }.execute { response ->
                    if (!response.status.isSuccess()) return@execute
                    val channel = response.bodyAsChannel()
                    while (true) {
                        val line = channel.readUTF8Line() ?: break
                        if (line.startsWith("data:")) {
                            emit(Unit)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                // Daemon 暂未就绪或短暂重连时静默退避等待。
            }
            delay(EVENT_RECONNECT_DELAY_MILLIS)
        }
    }

    /** 关闭底层 HTTP 连接池。 */
    fun close() {
        http.close()
    }

    /**
     * 发送标准 JSON POST 请求到 `/v1/daemon/rpc/{op}` 并返回成功响应文本。
     *
     * @param op 操作名。
     * @param body JSON 请求体。
     * @return JSON 响应体。
     */
    private suspend fun postRaw(op: String, body: String): String {
        val response = http.post("$normalizedBaseUrl/v1/daemon/rpc/$op") {
            header(HttpHeaders.Authorization, "Bearer $ownerToken")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        val text = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw decodeRpcException(text, response.status.value)
        }
        return text
    }

    /**
     * 解析 Daemon 返回的脱敏错误 JSON 并还原合适的 Kotlin 异常类型。
     *
     * @param text HTTP 错误响应体。
     * @param statusCode HTTP 状态码。
     * @return 可被调用方 UI 捕获展示的异常实例。
     */
    private fun decodeRpcException(text: String, statusCode: Int): RuntimeException {
        val parsed = runCatching {
            daemonRpcJson.decodeFromString(DaemonRpcError.serializer(), text)
        }.getOrNull()
        if (parsed != null) return buildRpcException(parsed)
        return IllegalStateException("daemon_rpc_http_$statusCode")
    }

    /**
     * 根据错误类型元数据构造对应的 Kotlin 异常（无损还原 [AiProviderException] 脱敏错误分类与状态码）。
     *
     * @param error 反序列化后的错误描述。
     * @return 还原后的运行时异常。
     */
    private fun buildRpcException(error: DaemonRpcError): RuntimeException = when (error.exceptionKind) {
        "AiProviderException" -> decodeAiProviderException(error)
        "IllegalArgumentException" -> IllegalArgumentException(error.message)
        "SecurityException" -> SecurityException(error.message)
        else -> IllegalStateException(error.message)
    }

    /**
     * 将 Daemon 编码的 `ai:<kind>:<statusCode>:<diagnosticCode>` 还原为领域层 [AiProviderException]。
     *
     * @param error Daemon RPC 错误对象。
     * @return 还原后的 [AiProviderException]。
     */
    private fun decodeAiProviderException(error: DaemonRpcError): AiProviderException {
        val parts = error.code.split(':', limit = 4)
        val kind = parts.getOrNull(1)?.let { raw ->
            runCatching { AiErrorKind.valueOf(raw) }.getOrNull()
        } ?: AiErrorKind.SERVER_ERROR
        val statusCode = parts.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }
        val diagnosticCode = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
            ?: error.message.take(64).ifBlank { kind.name.lowercase() }
        return AiProviderException(
            kind = kind,
            statusCode = statusCode,
            diagnosticCode = diagnosticCode,
        )
    }

    companion object {
        /** SSE 断开后的自动重连退避时间（毫秒）。 */
        private const val EVENT_RECONNECT_DELAY_MILLIS: Long = 1_500L
    }
}

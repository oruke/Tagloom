package com.oruke.tagloom.daemon

import com.oruke.tagloom.automation.LocalApiException
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.model.DatabaseDefinition
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.SavedQuery
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.ViewDefinition
import com.oruke.tagloom.platform.WorkspaceDaemonStatus
import com.oruke.tagloom.platform.WorkspaceDatabaseCatalog
import com.oruke.tagloom.platform.WorkspaceDatabaseDefinition
import com.oruke.tagloom.platform.WorkspaceMasterKeyRotationResult
import com.oruke.tagloom.platform.WorkspaceNote
import com.oruke.tagloom.platform.WorkspaceOpenResult
import com.oruke.tagloom.platform.WorkspacePreparedCreation
import com.oruke.tagloom.platform.WorkspacePropertyDefinition
import com.oruke.tagloom.platform.WorkspaceRecentWorkspace
import com.oruke.tagloom.platform.WorkspaceSavedQuery
import com.oruke.tagloom.platform.WorkspaceTagDefinition
import com.oruke.tagloom.platform.WorkspaceViewDefinition
import com.oruke.tagloom.workspace.createBackupAt
import com.oruke.tagloom.workspace.isWorkspaceUnlocked
import com.oruke.tagloom.workspace.prepareCreationAt
import com.oruke.tagloom.workspace.restoreBackupAt
import com.oruke.tagloom.workspace.unlockWithRecoveryAt
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.nio.file.Path
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 在 Daemon 的 HTTP 服务器上安装仅限本机回环 + owner 独占的桌面 GUI 通道路由（`/v1/daemon/`）。
 *
 * 所有路由都必须先通过 [TagloomDaemonHost.requireOwnerLoopback] 校验，拒绝外部反代 Host 与任何普通 Agent Token。
 *
 * @param host 当前进程唯一 [TagloomDaemonHost] 实例。
 */
internal fun Application.installDaemonRpcRoutes(host: TagloomDaemonHost) {
    routing {
        route("/v1/daemon") {
            get("/status") {
                host.requireOwnerLoopback(call)
                call.respondText(
                    daemonRpcJson.encodeToString(WorkspaceDaemonStatus.serializer(), host.daemonStatus()),
                    ContentType.Application.Json,
                )
            }

            get("/events") {
                host.requireOwnerLoopback(call)
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.response.headers.append("X-Accel-Buffering", "no")
                call.respondTextWriter(contentType = ContentType.Text.EventStream) {
                    write(": connected\n\n")
                    flush()
                    coroutineScope {
                        val lock = Any()
                        val heartbeat = launch {
                            while (isActive) {
                                delay(SSE_KEEPALIVE_MILLIS)
                                synchronized(lock) {
                                    write(": keepalive\n\n")
                                    flush()
                                }
                            }
                        }
                        try {
                            host.events.collect { event ->
                                val payload = daemonRpcJson.encodeToString(DaemonWorkspaceEvent.serializer(), event)
                                synchronized(lock) {
                                    write("event: workspace_changed\n")
                                    write("data: $payload\n\n")
                                    flush()
                                }
                            }
                        } finally {
                            heartbeat.cancel()
                        }
                    }
                }
            }

            post("/rpc/{op}") {
                host.requireOwnerLoopback(call)
                val op = call.parameters["op"].orEmpty()
                val body = call.receiveText()
                try {
                    val responseJson = dispatchWorkspaceRpc(host, op, body)
                        ?: TagloomDaemonSubRpcDispatcher.dispatch(host, op, body)
                        ?: throw IllegalArgumentException("未知的 Daemon RPC 操作：$op")
                    call.respondText(responseJson, ContentType.Application.Json, HttpStatusCode.OK)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: LocalApiException) {
                    throw error
                } catch (error: Throwable) {
                    call.respondDaemonRpcError(error)
                }
            }

            post("/agent/turn") {
                host.requireOwnerLoopback(call)
                val body = call.receiveText()
                val request = daemonRpcJson.decodeFromString(DaemonRunAgentTurnRequest.serializer(), body)
                call.response.headers.append(HttpHeaders.CacheControl, "no-store")
                call.response.headers.append("X-Accel-Buffering", "no")
                call.respondTextWriter(contentType = ContentType.Text.EventStream) {
                    val channel = Channel<DaemonAgentTurnStreamFrame>(Channel.BUFFERED)
                    coroutineScope {
                        val runner = launch {
                            try {
                                val result = host.gateway.agentHarness.runTurn(
                                    threadId = request.threadId,
                                    userPrompt = request.userPrompt,
                                    contextRefs = request.contextRefs,
                                    selectedModelId = request.selectedModelId,
                                    thinkingEffort = request.thinkingEffort,
                                    retrievalScope = request.retrievalScope,
                                    webSearchEnabled = request.webSearchEnabled,
                                    activeNoteId = request.activeNoteId,
                                    writeMode = request.writeMode,
                                    onProgress = { progress ->
                                        channel.trySend(DaemonAgentTurnStreamFrame(kind = "progress", progress = progress))
                                    },
                                )
                                result.output.errorCode?.let { errorCode ->
                                    // 本轮重试耗尽并已按 Codex 断点模式落盘时，仍向 daemon.log 输出脱敏时间戳与精准错误码便于排障。
                                    System.err.println(
                                        "[${Instant.now()}] tagloom-daemon agent/turn interrupted: errorCode=$errorCode",
                                    )
                                }
                                channel.send(DaemonAgentTurnStreamFrame(kind = "result", result = result))
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Throwable) {
                                val rpcError = error.toDaemonRpcError()
                                // 仅向 daemon.log 记录脱敏时间戳、异常类型与诊断码，严禁输出任何密钥、提示词或笔记明文。
                                System.err.println(
                                    "[${Instant.now()}] tagloom-daemon agent/turn failed: kind=${rpcError.exceptionKind} code=${rpcError.code}",
                                )
                                channel.send(
                                    DaemonAgentTurnStreamFrame(
                                        kind = "error",
                                        error = rpcError,
                                    ),
                                )
                            } finally {
                                channel.close()
                            }
                        }
                        try {
                            for (frame in channel) {
                                val encoded = daemonRpcJson.encodeToString(DaemonAgentTurnStreamFrame.serializer(), frame)
                                write("data: $encoded\n\n")
                                flush()
                            }
                        } finally {
                            runner.cancel()
                        }
                    }
                }
            }

            post("/agent/stop") {
                host.requireOwnerLoopback(call)
                val body = call.receiveText()
                val request = if (body.isBlank()) {
                    DaemonStopAgentTurnRequest()
                } else {
                    daemonRpcJson.decodeFromString(DaemonStopAgentTurnRequest.serializer(), body)
                }
                host.gateway.agentHarness.stopActiveTurn(request.threadId)
                call.respondText("{}", ContentType.Application.Json, HttpStatusCode.OK)
            }

            post("/shutdown") {
                host.requireOwnerLoopback(call)
                call.respondText("{\"stopping\":true}", ContentType.Application.Json, HttpStatusCode.Accepted)
                host.requestShutdownAsync()
            }
        }
    }
}

/**
 * 分发核心工作区生命周期与权威对象写入 RPC 操作。
 *
 * @param host 当前 Daemon 宿主。
 * @param op 操作名。
 * @param body 请求 JSON。
 * @return 响应 JSON；不属于 `workspace.*` 命名空间时返回空。
 */
private suspend fun dispatchWorkspaceRpc(
    host: TagloomDaemonHost,
    op: String,
    body: String,
): String? {
    if (!op.startsWith("workspace.")) return null
    val gw = host.gateway
    return when (op) {
        "workspace.recentWorkspaceOrNull" -> daemonRpcJson.encodeToString(
            DaemonNullableWrapper.serializer(WorkspaceRecentWorkspace.serializer()),
            DaemonNullableWrapper(gw.recentWorkspaceOrNull()),
        )
        "workspace.reload" -> daemonRpcJson.encodeToString(
            DaemonNullableWrapper.serializer(WorkspaceOpenResult.serializer()),
            DaemonNullableWrapper(gw.reload()),
        )
        "workspace.openRecentWorkspace" -> {
            // 若 Daemon 启动时已静默解锁，直接返回最新权威快照，避免重复加锁同一目录。
            val opened = if (gw.isWorkspaceUnlocked()) {
                gw.reload()
            } else {
                gw.openRecentWorkspace()
            }
            daemonRpcJson.encodeToString(WorkspaceOpenResult.serializer(), opened)
        }
        "workspace.unlockRecentWorkspace" -> {
            val req = daemonRpcJson.decodeFromString(DaemonPinRequest.serializer(), body)
            val opened = if (gw.isWorkspaceUnlocked()) {
                gw.reload()
            } else {
                gw.unlockRecentWorkspace(requireNotNull(req.pin))
            }
            daemonRpcJson.encodeToString(WorkspaceOpenResult.serializer(), opened)
        }
        "workspace.prepareCreationAt" -> {
            val req = daemonRpcJson.decodeFromString(DaemonPrepareCreationAtRequest.serializer(), body)
            daemonRpcJson.encodeToString(
                WorkspacePreparedCreation.serializer(),
                gw.prepareCreationAt(Path.of(req.rootPath), req.pin),
            )
        }
        "workspace.confirmCreation" -> daemonRpcJson.encodeToString(
            WorkspaceOpenResult.serializer(),
            gw.confirmCreation(),
        )
        "workspace.cancelCreation" -> {
            gw.cancelCreation()
            "{}"
        }
        "workspace.unlockWithRecoveryAt" -> {
            val req = daemonRpcJson.decodeFromString(DaemonUnlockWithRecoveryAtRequest.serializer(), body)
            daemonRpcJson.encodeToString(
                WorkspaceOpenResult.serializer(),
                gw.unlockWithRecoveryAt(Path.of(req.rootPath), req.recoveryKeyText, req.pin),
            )
        }
        "workspace.createBackupAt" -> {
            val req = daemonRpcJson.decodeFromString(DaemonCreateBackupAtRequest.serializer(), body)
            gw.createBackupAt(Path.of(req.destinationPath))
            "{}"
        }
        "workspace.restoreBackupAt" -> {
            val req = daemonRpcJson.decodeFromString(DaemonRestoreBackupAtRequest.serializer(), body)
            daemonRpcJson.encodeToString(
                WorkspaceOpenResult.serializer(),
                gw.restoreBackupAt(
                    archive = Path.of(req.archivePath),
                    target = Path.of(req.targetPath),
                    recoveryKeyText = req.recoveryKeyText,
                    pin = req.pin,
                ),
            )
        }
        "workspace.enablePin" -> {
            val req = daemonRpcJson.decodeFromString(DaemonPinRequest.serializer(), body)
            gw.enablePin(requireNotNull(req.pin))
            "{}"
        }
        "workspace.changePin" -> {
            val req = daemonRpcJson.decodeFromString(DaemonChangePinRequest.serializer(), body)
            gw.changePin(req.currentPin, req.newPin)
            "{}"
        }
        "workspace.disablePin" -> {
            val req = daemonRpcJson.decodeFromString(DaemonPinRequest.serializer(), body)
            gw.disablePin(requireNotNull(req.pin))
            "{}"
        }
        "workspace.rotateMasterKey" -> {
            val req = daemonRpcJson.decodeFromString(DaemonPinRequest.serializer(), body)
            daemonRpcJson.encodeToString(
                WorkspaceMasterKeyRotationResult.serializer(),
                gw.rotateMasterKey(req.pin),
            )
        }
        "workspace.saveNote" -> {
            val req = daemonRpcJson.decodeFromString(DaemonSaveNoteRequest.serializer(), body)
            daemonRpcJson.encodeToString(
                WorkspaceNote.serializer(),
                gw.saveNote(req.objectId, req.note, req.expectedRevision),
            )
        }
        "workspace.deleteNote" -> {
            val req = daemonRpcJson.decodeFromString(DaemonObjectIdRequest.serializer(), body)
            gw.deleteNote(req.objectId)
            "{}"
        }
        "workspace.saveQuery" -> {
            val query = daemonRpcJson.decodeFromString(SavedQuery.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceSavedQuery.serializer(), gw.saveQuery(query))
        }
        "workspace.saveTagDefinition" -> {
            val def = daemonRpcJson.decodeFromString(TagDefinition.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceTagDefinition.serializer(), gw.saveTagDefinition(def))
        }
        "workspace.deleteTagDefinition" -> {
            val req = daemonRpcJson.decodeFromString(DaemonTagIdRequest.serializer(), body)
            gw.deleteTagDefinition(req.tagId)
            "{}"
        }
        "workspace.savePropertyDefinition" -> {
            val def = daemonRpcJson.decodeFromString(PropertyDefinition.serializer(), body)
            daemonRpcJson.encodeToString(WorkspacePropertyDefinition.serializer(), gw.savePropertyDefinition(def))
        }
        "workspace.createDatabase" -> {
            val req = daemonRpcJson.decodeFromString(DaemonCreateDatabaseRequest.serializer(), body)
            daemonRpcJson.encodeToString(
                WorkspaceDatabaseCatalog.serializer(),
                gw.createDatabase(req.database, req.initialView),
            )
        }
        "workspace.saveDatabaseDefinition" -> {
            val def = daemonRpcJson.decodeFromString(DatabaseDefinition.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceDatabaseDefinition.serializer(), gw.saveDatabaseDefinition(def))
        }
        "workspace.createViewDefinition" -> {
            val def = daemonRpcJson.decodeFromString(ViewDefinition.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceViewDefinition.serializer(), gw.createViewDefinition(def))
        }
        "workspace.saveViewDefinition" -> {
            val def = daemonRpcJson.decodeFromString(ViewDefinition.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceViewDefinition.serializer(), gw.saveViewDefinition(def))
        }
        "workspace.lock" -> {
            gw.lock()
            host.notifyWorkspaceChanged("workspace_locked")
            "{}"
        }
        else -> throw IllegalArgumentException("未知的工作区 RPC 操作：$op")
    }
}

/**
 * 将宿主抛出的业务异常转换为脱敏的 [DaemonRpcError] HTTP 响应，保留异常类型供瘦客户端还原。
 *
 * @param error 捕获到的非取消异常。
 */
private suspend fun ApplicationCall.respondDaemonRpcError(error: Throwable) {
    val payload = error.toDaemonRpcError()
    val status = when (error) {
        is IllegalArgumentException -> HttpStatusCode.BadRequest
        is SecurityException -> HttpStatusCode.Forbidden
        else -> HttpStatusCode.Conflict
    }
    respondText(
        daemonRpcJson.encodeToString(DaemonRpcError.serializer(), payload),
        ContentType.Application.Json,
        status,
    )
}

/**
 * 将异常映射为有界、安全的 [DaemonRpcError] 结构，完整保留 [AiProviderException] 的脱敏分类与状态码。
 *
 * @return 可跨本机回环传输的错误对象。
 */
private fun Throwable.toDaemonRpcError(): DaemonRpcError {
    if (this is AiProviderException) {
        val safeDiag = diagnosticCode.take(64).ifBlank { kind.name.lowercase() }
        return DaemonRpcError(
            code = "ai:${kind.name}:${statusCode ?: 0}:$safeDiag",
            message = safeDiag,
            exceptionKind = "AiProviderException",
        )
    }
    val kind = this::class.simpleName ?: "IllegalStateException"
    val safeMessage = message?.take(128)?.ifBlank { kind } ?: kind
    return DaemonRpcError(
        code = kind.lowercase(),
        message = safeMessage,
        exceptionKind = kind,
    )
}

/** SSE 保活心跳周期（毫秒）。 */
private const val SSE_KEEPALIVE_MILLIS: Long = 25_000L

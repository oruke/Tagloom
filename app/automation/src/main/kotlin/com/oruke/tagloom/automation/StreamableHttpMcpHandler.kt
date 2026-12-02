package com.oruke.tagloom.automation

import com.oruke.tagloom.core.external.ExternalToolDefinition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 为本机、局域网及远程 SSH 开发机提供符合 MCP Streamable HTTP 规范的 `/mcp` 端点。
 *
 * 所有工具发现、执行、资源读取均复用同一 [LocalAutomationController] 认证、限流、`AiAccessPolicy` 与加密审计，
 * 无需在远程开发机安装 JDK 或 CLI 二进制，配好 URL + 持久化 Agent Token 即可直连。
 */
internal class StreamableHttpMcpHandler(
    /** 共享本地自动化控制器。 */
    private val controller: LocalAutomationController,
) {
    /** 活跃 HTTP MCP 会话标识映射（`mcpSessionId -> principalId`），用于会话级追踪与 `DELETE /mcp` 清理。 */
    private val activeSessions = ConcurrentHashMap<String, String>()

    /**
     * 在 Ktor 路由上挂载 `/mcp` 的 `POST`、`GET` 与 `DELETE` 处理器。
     *
     * @param route 目标根路由。
     */
    fun install(route: Route) {
        route.post("/mcp") { handlePost(call) }
        route.get("/mcp") { handleGetSse(call) }
        route.delete("/mcp") { handleDelete(call) }
    }

    /** 处理标准 JSON-RPC 2.0 `POST /mcp` 请求或通知。 */
    private suspend fun handlePost(call: ApplicationCall) {
        val token = call.localBearer()
        val body = call.receiveLocalJson(JsonObject.serializer())
        val jsonrpc = (body["jsonrpc"] as? JsonPrimitive)?.content
        val method = (body["method"] as? JsonPrimitive)?.content
        val id = body["id"]
        val params = body["params"] as? JsonObject

        if (jsonrpc != "2.0" || method.isNullOrBlank()) {
            call.respondJsonRpc(jsonRpcError(id ?: JsonNull, -32600, "invalid_request"))
            return
        }
        // JSON-RPC 通知不含 id（如 notifications/initialized），返回 202 Accepted。
        if (id == null) {
            call.respond(HttpStatusCode.Accepted)
            return
        }

        if (method == "initialize") {
            val mcpSessionId = UUID.randomUUID().toString()
            // 校验凭据有效性（即使当前工作区处于锁定状态，也允许通过有效持久化/owner 凭据完成握手并返回说明）。
            val discovery = runCatching { controller.tools(token) }.getOrNull()
            val principalId = discovery?.principal?.principalId ?: "authenticated"
            if (discovery == null) {
                // 若当前工作区锁定，仍需确认 Token 本身合法，避免未认证握手。
                try {
                    controller.verifyAuthenticated(token)
                } catch (err: LocalApiException) {
                    throw err
                }
            }
            activeSessions[mcpSessionId] = principalId
            val clientProtocol = (params?.get("protocolVersion") as? JsonPrimitive)?.content
            val negotiatedProtocol = when (clientProtocol) {
                "2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05" -> clientProtocol
                else -> DEFAULT_MCP_PROTOCOL_VERSION
            }
            call.response.header(MCP_SESSION_HEADER, mcpSessionId)
            call.respondJsonRpc(
                jsonRpcResult(
                    id = id,
                    result = buildJsonObject {
                        put("protocolVersion", negotiatedProtocol)
                        put(
                            "capabilities",
                            buildJsonObject {
                                put("tools", buildJsonObject { put("listChanged", false) })
                                put("resources", buildJsonObject { put("subscribe", false); put("listChanged", false) })
                            },
                        )
                        put(
                            "serverInfo",
                            buildJsonObject {
                                put("name", "tagloom")
                                put("version", "1.0.0")
                            },
                        )
                        put("instructions", TAGLOOM_MEMORY_MCP_INSTRUCTIONS.trim())
                    },
                ),
            )
            return
        }

        val response = when (method) {
            "ping" -> jsonRpcResult(id, JsonObject(emptyMap()))
            "tools/list" -> handleToolsList(id, token)
            "tools/call" -> handleToolsCall(id, token, params)
            "resources/list" -> handleResourcesList(id, token)
            "resources/templates/list" -> handleResourceTemplatesList(id, token)
            "resources/read" -> handleResourceRead(id, token, params)
            else -> jsonRpcError(id, -32601, "method_not_found")
        }
        call.respondJsonRpc(response)
    }

    /** 处理可选的 `GET /mcp` SSE 保持通道（非 SSE 客户端按规范返回 405）。 */
    private suspend fun handleGetSse(call: ApplicationCall) {
        val token = call.localBearer()
        controller.verifyAuthenticated(token)
        val accept = call.request.headers[HttpHeaders.Accept].orEmpty()
        if (!accept.contains("text/event-stream", ignoreCase = true)) {
            call.respond(HttpStatusCode.MethodNotAllowed)
            return
        }
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondTextWriter(contentType = ContentType.Text.EventStream) {
            write(": connected\n\n")
            flush()
            repeat(60) {
                delay(15_000)
                write(": ping\n\n")
                flush()
            }
        }
    }

    /** 处理 `DELETE /mcp` 结束指定 MCP 会话。 */
    private suspend fun handleDelete(call: ApplicationCall) {
        val token = call.localBearer()
        controller.verifyAuthenticated(token)
        call.request.headers[MCP_SESSION_HEADER]?.let(activeSessions::remove)
        call.respond(HttpStatusCode.NoContent)
    }

    /** 列出当前凭据可见的 MCP 工具集合。 */
    private suspend fun handleToolsList(id: JsonElement, token: String): JsonObject {
        val discovery = try {
            controller.tools(token)
        } catch (err: Exception) {
            return jsonRpcError(id, -32000, localApiFailure(err).code)
        }
        val toolItems = discovery.tools.map(::toMcpToolJson) + listOf(
            statusManagementToolJson("tagloom_get_call_result", "读取本身份调用的审批状态和确认后的结果。"),
            statusManagementToolJson("tagloom_cancel_call", "取消本身份尚未确认的调用，不执行笔记变更。"),
        )
        return jsonRpcResult(id, buildJsonObject { put("tools", JsonArray(toolItems)) })
    }

    /** 分发 MCP `tools/call`，区分未知/未授权工具协议错误（-32602）与业务执行错误（`isError: true`）。 */
    private suspend fun handleToolsCall(id: JsonElement, token: String, params: JsonObject?): JsonObject {
        val toolName = (params?.get("name") as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            ?: return jsonRpcError(id, -32602, "invalid_params")
        val arguments = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
        val discovery = try {
            controller.tools(token)
        } catch (err: Exception) {
            val code = localApiFailure(err).code
            val failure = buildJsonObject { put("errorCode", code) }
            return jsonRpcResult(id, mcpToolCallResult(failure, isError = true))
        }
        val allowedNames = discovery.tools.map(ExternalToolDefinition::name).toSet() +
            setOf("tagloom_get_call_result", "tagloom_cancel_call")
        if (toolName !in allowedNames) {
            return jsonRpcError(id, -32602, "tool_unavailable")
        }
        return try {
            val response = when (toolName) {
                "tagloom_get_call_result" -> controller.result(token, McpCallArguments.callId(arguments))
                "tagloom_cancel_call" -> controller.cancel(token, McpCallArguments.callId(arguments))
                else -> controller.call(token, LocalCallInput(toolName, arguments))
            }
            val payload = localApiJson.encodeToJsonElement(LocalCallResponse.serializer(), response).jsonObject
            val failed = response.result?.succeeded == false
            jsonRpcResult(id, mcpToolCallResult(payload, isError = failed))
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            val failure = buildJsonObject { put("errorCode", localApiFailure(err).code) }
            jsonRpcResult(id, mcpToolCallResult(failure, isError = true))
        }
    }

    /** 返回静态 MCP 资源目录（`workspace://schema` 与 `memory://core`）。 */
    private suspend fun handleResourcesList(id: JsonElement, token: String): JsonObject {
        controller.verifyAuthenticated(token)
        return jsonRpcResult(
            id,
            buildJsonObject {
                put(
                    "resources",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("uri", "workspace://schema")
                                put("name", "Workspace schema")
                                put("description", "授权范围内的类型和属性定义。")
                                put("mimeType", "application/json")
                            },
                        )
                        add(
                            buildJsonObject {
                                put("uri", "memory://core")
                                put("name", "Core agent memories")
                                put("description", "所有有效且允许 AI 访问的核心常驻记忆与紧凑目录。")
                                put("mimeType", "application/json")
                            },
                        )
                    },
                )
            },
        )
    }

    /** 返回参数化 MCP 资源模板列表。 */
    private suspend fun handleResourceTemplatesList(id: JsonElement, token: String): JsonObject {
        controller.verifyAuthenticated(token)
        val templates = listOf(
            "note://{noteId}" to "Note",
            "tag://{tagId}" to "Note type",
            "query://saved/{queryId}" to "Saved query",
        )
        return jsonRpcResult(
            id,
            buildJsonObject {
                put(
                    "resourceTemplates",
                    JsonArray(
                        templates.map { (uriTemplate, name) ->
                            buildJsonObject {
                                put("uriTemplate", uriTemplate)
                                put("name", name)
                                put("description", "按独立 Token 权限读取已确认工作区资源。")
                                put("mimeType", "application/json")
                            }
                        },
                    ),
                )
            },
        )
    }

    /** 读取指定 MCP 资源 URI 并经过同一权限、策略与审计通道。 */
    private suspend fun handleResourceRead(id: JsonElement, token: String, params: JsonObject?): JsonObject {
        val uri = (params?.get("uri") as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
            ?: return jsonRpcError(id, -32602, "invalid_params")
        return try {
            val input = if (uri == "memory://core") LocalCallInput("memory_bootstrap") else resourceCall(uri)
            val response = controller.call(token, input)
            val data = response.result?.payload ?: throw LocalApiException(404, "not_found")
            jsonRpcResult(
                id,
                buildJsonObject {
                    put(
                        "contents",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("uri", uri)
                                    put("mimeType", "application/json")
                                    put("text", data.toString())
                                },
                            )
                        },
                    )
                },
            )
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            jsonRpcError(id, -32002, localApiFailure(err).code)
        }
    }

    /** 将领域工具定义序列化为标准 MCP Tool JSON。 */
    private fun toMcpToolJson(definition: ExternalToolDefinition): JsonObject = buildJsonObject {
        put("name", definition.name)
        put("description", definition.description)
        put(
            "inputSchema",
            buildJsonObject {
                put("type", "object")
                put("properties", definition.properties)
                if (definition.required.isNotEmpty()) {
                    put("required", JsonArray(definition.required.map(::JsonPrimitive)))
                }
                put("additionalProperties", false)
            },
        )
        put(
            "annotations",
            buildJsonObject {
                put("readOnlyHint", definition.readOnly)
                put("destructiveHint", definition.destructive)
                put("idempotentHint", definition.readOnly)
                put("openWorldHint", false)
            },
        )
    }

    /** 构造调用状态管理辅助工具的 MCP Tool JSON。 */
    private fun statusManagementToolJson(name: String, description: String): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put(
            "inputSchema",
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        put("callId", buildJsonObject { put("type", "string"); put("pattern", "^[A-Za-z0-9_-]{1,128}$") })
                    },
                )
                put("required", JsonArray(listOf(JsonPrimitive("callId"))))
                put("additionalProperties", false)
            },
        )
    }

    /** 构造标准 MCP `tools/call` 结果对象（文本与 `structuredContent` 保持一致）。 */
    private fun mcpToolCallResult(payload: JsonObject, isError: Boolean): JsonObject = buildJsonObject {
        put(
            "content",
            buildJsonArray {
                add(buildJsonObject { put("type", "text"); put("text", payload.toString()) })
            },
        )
        put("structuredContent", payload)
        put("isError", isError)
    }

    /** 构造标准 JSON-RPC 2.0 成功响应。 */
    private fun jsonRpcResult(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    /** 构造标准 JSON-RPC 2.0 错误响应。 */
    private fun jsonRpcError(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", buildJsonObject { put("code", code); put("message", message) })
    }

    /** 以标准 `application/json` 写出 JSON-RPC 响应。 */
    private suspend fun ApplicationCall.respondJsonRpc(payload: JsonObject) {
        respondText(payload.toString(), ContentType.Application.Json, HttpStatusCode.OK)
    }

    private companion object {
        /** MCP Streamable HTTP 会话响应头名称。 */
        const val MCP_SESSION_HEADER: String = "Mcp-Session-Id"

        /** 默认协商的 MCP 协议版本。 */
        const val DEFAULT_MCP_PROTOCOL_VERSION: String = "2025-03-26"
    }
}

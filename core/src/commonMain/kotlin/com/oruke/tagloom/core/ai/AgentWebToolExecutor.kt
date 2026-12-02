package com.oruke.tagloom.core.ai

import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 描述一次统一联网工具（`web_search` 或 `fetch_webpage`）执行后的回传结果、网页外链来源与轨迹摘要。
 */
internal data class AgentWebToolExecutionOutcome(
    /** 返回给模型的结构化 JSON 工具输出。 */
    val resultJson: String,
    /** 本次联网调用真实获取的公开网页来源列表（用于渲染防伪造外链胶囊）。 */
    val webSources: List<AgentWebSource>,
    /** 面向界面时间线的单步轨迹摘要。 */
    val trace: AgentToolTrace,
)

/**
 * 负责在内置 [AgentHarness] 内执行 `web_search` 与 `fetch_webpage` 工具并生成防伪造 [AgentWebSource]。
 *
 * 独立于工作区笔记只读工具，严格控制输入参数解析、字符裁剪上限及脱敏错误提示，不向模型暴露原始密钥或内网信息。
 */
internal object AgentWebToolExecutor {
    /**
     * 按模型请求分发执行 `web_search` 或 `fetch_webpage`。
     *
     * @param callId 模型工具调用 ID。
     * @param toolName 模型请求的工具函数名。
     * @param argumentsJson 模型传入的原始参数 JSON 文本。
     * @param preferences 工作区当前搜索引擎与结果上限偏好。
     * @param resolvedWebSearchApiKey 从设备安全凭据库按需解析的搜索 API Key；免 Key 模式为空。
     * @param maxResultCharacters 单次工具回传字符保护上限。
     * @param webSearchPort 底层跨平台联网搜索与防 SSRF 网页抓取端口。
     * @return 工具回传 JSON、真实网页来源及轨迹记录。
     */
    suspend fun execute(
        callId: String,
        toolName: String,
        argumentsJson: String,
        preferences: AiAgentPreferences,
        resolvedWebSearchApiKey: String?,
        maxResultCharacters: Int,
        webSearchPort: AiWebSearchPort,
    ): AgentWebToolExecutionOutcome {
        val args = parseArguments(argumentsJson)
        return when (toolName) {
            AgentWebToolCatalog.TOOL_WEB_SEARCH -> executeSearch(
                callId = callId,
                args = args,
                preferences = preferences,
                resolvedWebSearchApiKey = resolvedWebSearchApiKey,
                webSearchPort = webSearchPort,
            )
            AgentWebToolCatalog.TOOL_FETCH_WEBPAGE -> executeFetch(
                callId = callId,
                args = args,
                maxResultCharacters = maxResultCharacters,
                webSearchPort = webSearchPort,
            )
            else -> AgentWebToolExecutionOutcome(
                resultJson = """{"error":"web_tool_unsupported"}""",
                webSources = emptyList(),
                trace = AgentToolTrace(
                    callId = callId,
                    toolName = toolName,
                    summary = "拒绝未开放的联网工具 $toolName",
                    succeeded = false,
                    status = AgentToolTraceStatus.FAILED,
                ),
            )
        }
    }

    /**
     * 执行 `web_search` 关键词检索并将公开结果序列化回模型。
     *
     * @param callId 工具调用 ID。
     * @param args 解析后的参数对象。
     * @param preferences 搜索偏好。
     * @param resolvedWebSearchApiKey 内存搜索密钥。
     * @param webSearchPort 联网端口。
     * @return 执行结果与网页来源。
     */
    private suspend fun executeSearch(
        callId: String,
        args: JsonObject?,
        preferences: AiAgentPreferences,
        resolvedWebSearchApiKey: String?,
        webSearchPort: AiWebSearchPort,
    ): AgentWebToolExecutionOutcome {
        val query = (args?.get("query") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) {
            return failedOutcome(
                callId = callId,
                toolName = AgentWebToolCatalog.TOOL_WEB_SEARCH,
                errorCode = "missing_query",
                summary = "联网搜索缺少关键词参数",
            )
        }
        val requestedMax = (args?.get("max_results") as? JsonPrimitive)?.intOrNull
        val limit = (requestedMax ?: preferences.webSearchMaxResults).coerceIn(1, 10)
        return try {
            val response = webSearchPort.search(
                AiWebSearchRequest(
                    provider = preferences.webSearchProvider,
                    query = query.take(240),
                    maxResults = limit,
                    baseUrl = preferences.webSearchBaseUrl,
                    resolvedApiKey = resolvedWebSearchApiKey,
                ),
            )
            val sources = response.items.map { item ->
                AgentWebSource(
                    url = item.url,
                    title = item.title,
                    domain = item.domain,
                    snippet = item.snippet,
                )
            }
            val resultJson = buildJsonObject {
                put("provider", response.provider.name.lowercase())
                put("query", response.query)
                put("resultCount", sources.size)
                put(
                    "results",
                    buildJsonArray {
                        sources.forEach { src ->
                            add(
                                buildJsonObject {
                                    put("title", src.title)
                                    put("url", src.url)
                                    put("domain", src.domain)
                                    put("snippet", src.snippet)
                                },
                            )
                        }
                    },
                )
            }.toString()
            val summary = if (sources.isEmpty()) {
                "联网搜索「${query.take(32)}」未命中结果"
            } else {
                "联网搜索「${query.take(32)}」返回 ${sources.size} 条网页结果"
            }
            AgentWebToolExecutionOutcome(
                resultJson = resultJson,
                webSources = sources,
                trace = AgentToolTrace(
                    callId = callId,
                    toolName = AgentWebToolCatalog.TOOL_WEB_SEARCH,
                    summary = summary,
                    succeeded = true,
                    status = AgentToolTraceStatus.SUCCEEDED,
                    detail = sources.take(3).joinToString(" · ") { it.domain }.takeIf { it.isNotEmpty() },
                ),
            )
        } catch (error: AiProviderException) {
            failedOutcome(
                callId = callId,
                toolName = AgentWebToolCatalog.TOOL_WEB_SEARCH,
                errorCode = error.diagnosticCode.ifBlank { error.kind.name.lowercase() },
                summary = "联网搜索失败（${friendlyErrorReason(error)}）",
                detail = query.take(40),
            )
        } catch (_: Throwable) {
            failedOutcome(
                callId = callId,
                toolName = AgentWebToolCatalog.TOOL_WEB_SEARCH,
                errorCode = "web_search_failed",
                summary = "联网搜索暂时不可用",
                detail = query.take(40),
            )
        }
    }

    /**
     * 执行 `fetch_webpage` 公开网页正文读取并登记该网页为已核验外部来源。
     *
     * @param callId 工具调用 ID。
     * @param args 解析后的参数对象。
     * @param maxResultCharacters 字符预算上限。
     * @param webSearchPort 联网端口。
     * @return 执行结果与网页来源。
     */
    private suspend fun executeFetch(
        callId: String,
        args: JsonObject?,
        maxResultCharacters: Int,
        webSearchPort: AiWebSearchPort,
    ): AgentWebToolExecutionOutcome {
        val rawUrl = (args?.get("url") as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (rawUrl.isEmpty() || !AgentWebToolCatalog.isSafeExternalWebUrl(rawUrl)) {
            return failedOutcome(
                callId = callId,
                toolName = AgentWebToolCatalog.TOOL_FETCH_WEBPAGE,
                errorCode = "invalid_url",
                summary = "拒绝无效或非 HTTP/HTTPS 网页地址",
            )
        }
        val domain = AgentWebToolCatalog.extractDisplayDomain(rawUrl)
        val charLimit = maxResultCharacters.coerceIn(1_000, AiWebSearchPort.DEFAULT_FETCH_MAX_CHARS)
        return try {
            val fetched = webSearchPort.fetchPage(url = rawUrl, maxCharacters = charLimit)
            val source = AgentWebSource(
                url = fetched.url,
                title = fetched.title,
                domain = fetched.domain,
                snippet = fetched.content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(200),
            )
            val resultJson = buildJsonObject {
                put("url", fetched.url)
                put("domain", fetched.domain)
                put("title", fetched.title)
                put("truncated", fetched.truncated)
                put("content", fetched.content)
            }.toString()
            AgentWebToolExecutionOutcome(
                resultJson = resultJson,
                webSources = listOf(source),
                trace = AgentToolTrace(
                    callId = callId,
                    toolName = AgentWebToolCatalog.TOOL_FETCH_WEBPAGE,
                    summary = "已读取网页 ${fetched.domain}",
                    succeeded = true,
                    status = AgentToolTraceStatus.SUCCEEDED,
                    detail = fetched.title.take(48),
                ),
            )
        } catch (error: AiProviderException) {
            failedOutcome(
                callId = callId,
                toolName = AgentWebToolCatalog.TOOL_FETCH_WEBPAGE,
                errorCode = error.diagnosticCode.ifBlank { error.kind.name.lowercase() },
                summary = "读取网页 $domain 失败（${friendlyErrorReason(error)}）",
                detail = domain,
            )
        } catch (_: Throwable) {
            failedOutcome(
                callId = callId,
                toolName = AgentWebToolCatalog.TOOL_FETCH_WEBPAGE,
                errorCode = "web_fetch_failed",
                summary = "读取网页 $domain 暂时失败",
                detail = domain,
            )
        }
    }

    /**
     * 安全解析工具参数 JSON 对象。
     *
     * @param raw 原始参数 JSON 字符串。
     * @return 解析后的 [JsonObject]；格式非法时返回空。
     */
    private fun parseArguments(raw: String): JsonObject? = runCatching {
        CanonicalJson.format.parseToJsonElement(raw) as? JsonObject
    }.getOrNull()

    /**
     * 构造统一脱敏的联网失败结果对象。
     *
     * @param callId 调用 ID。
     * @param toolName 工具名。
     * @param errorCode 稳定脱敏错误码。
     * @param summary 面向界面的中文摘要。
     * @param detail 可选补充细节。
     * @return 失败态 [AgentWebToolExecutionOutcome]。
     */
    private fun failedOutcome(
        callId: String,
        toolName: String,
        errorCode: String,
        summary: String,
        detail: String? = null,
    ): AgentWebToolExecutionOutcome = AgentWebToolExecutionOutcome(
        resultJson = buildJsonObject {
            put("error", errorCode)
            put("message", summary)
        }.toString(),
        webSources = emptyList(),
        trace = AgentToolTrace(
            callId = callId,
            toolName = toolName,
            summary = summary,
            succeeded = false,
            status = AgentToolTraceStatus.FAILED,
            detail = detail,
        ),
    )

    /**
     * 将脱敏网络异常枚举转换为面向用户时间线的简短中文原因。
     *
     * @param error 底层脱敏异常。
     * @return 简短中文说明。
     */
    private fun friendlyErrorReason(error: AiProviderException): String = when {
        error.diagnosticCode == "web_search_missing_api_key" -> "未配置搜索 API Key"
        error.diagnosticCode == "web_search_missing_base_url" -> "未配置 SearXNG 地址"
        error.diagnosticCode == "web_url_private_host_blocked" -> "安全策略已拦截内网或本机地址"
        error.kind == AiErrorKind.UNAUTHORIZED -> "搜索凭据无效"
        error.kind == AiErrorKind.RATE_LIMITED -> "请求触发限流"
        error.kind == AiErrorKind.TIMEOUT -> "网络请求超时"
        error.kind == AiErrorKind.FORBIDDEN -> "目标拒绝访问"
        else -> "网络连接失败"
    }
}

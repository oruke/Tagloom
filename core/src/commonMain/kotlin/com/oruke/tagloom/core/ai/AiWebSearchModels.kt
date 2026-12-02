package com.oruke.tagloom.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 定义 Agent 联网搜索可选的底层搜索引擎适配器类型。
 */
@Serializable
enum class AiWebSearchProviderKind {
    /** 内置免 API Key 轻量网页搜索（开箱即用，无需额外配置）。 */
    BUILTIN_FREE,

    /** Tavily AI Search API（需在本机系统凭据库配置 API Key）。 */
    TAVILY,

    /** Brave Web Search API（需在本机系统凭据库配置 Subscription Token）。 */
    BRAVE,

    /** 用户自建 SearXNG JSON 搜索实例（需配置实例 Base URL，可选配认证密钥）。 */
    SEARXNG,
}

/**
 * 描述联网搜索或网页正文抓取真实返回的外部公开来源，随助手消息加密持久化并渲染为外链胶囊。
 */
@Serializable
data class AgentWebSource(
    /** 公开网页绝对 URL（仅允许 `http` / `https`）。 */
    val url: String,
    /** 网页标题（为空时回退域名展示）。 */
    val title: String,
    /** 提取后的展示域名（如 `rclone.org`），便于与本地笔记角标视觉区分。 */
    val domain: String,
    /** 搜索结果或网页正文摘录片段。 */
    val snippet: String = "",
)

/**
 * 描述向底层联网搜索端口发起的一次结构化查询请求。
 */
data class AiWebSearchRequest(
    /** 本次搜索使用的引擎类型。 */
    val provider: AiWebSearchProviderKind,
    /** 脱敏提炼后的公开搜索关键词。 */
    val query: String,
    /** 期望返回的最大结果条数（`1..10`）。 */
    val maxResults: Int = DEFAULT_MAX_RESULTS,
    /** 自建引擎（如 SearXNG）的 Base URL；官方 SaaS 引擎可为空。 */
    val baseUrl: String? = null,
    /** 仅在已解锁会话内存中按需解析的搜索服务 API Key；免 Key 模式为空。 */
    val resolvedApiKey: String? = null,
) {
    companion object {
        /** 默认每次联网搜索返回的结果上限。 */
        const val DEFAULT_MAX_RESULTS: Int = 5
    }
}

/**
 * 描述一次联网搜索返回的单条结构化网页结果。
 */
data class AiWebSearchResultItem(
    /** 网页绝对 URL。 */
    val url: String,
    /** 网页标题。 */
    val title: String,
    /** 展示域名。 */
    val domain: String,
    /** 摘要片段。 */
    val snippet: String,
)

/**
 * 描述联网搜索端口返回的完整查询结果集。
 */
data class AiWebSearchResponse(
    /** 实际执行查询的搜索引擎标识。 */
    val provider: AiWebSearchProviderKind,
    /** 实际提交的查询关键词。 */
    val query: String,
    /** 过滤安全协议后的有序结果列表。 */
    val items: List<AiWebSearchResultItem>,
)

/**
 * 描述 `fetch_webpage` 抓取并清洗 HTML 后的公开网页正文结果。
 */
data class AiWebPageFetchResult(
    /** 最终访问的规范化 URL。 */
    val url: String,
    /** 提取到的网页标题。 */
    val title: String,
    /** 展示域名。 */
    val domain: String,
    /** 清洗标签并按上限裁剪后的纯文本/结构化正文。 */
    val content: String,
    /** 正文是否因长度上限被截断。 */
    val truncated: Boolean,
)

/**
 * 抽象 Agent 统一联网工具（`web_search` 与 `fetch_webpage`）的跨平台网络传输端口。
 *
 * 所有实现必须在发起真实请求前强制执行 SSRF 防护（禁止内网、回环及非 HTTP/HTTPS 协议），
 * 并施加响应体积与超时上限，绝不向外部泄露工作区私密数据或用户凭据。
 */
interface AiWebSearchPort {
    /**
     * 使用指定引擎执行实时联网检索。
     *
     * @param request 联网查询请求与内存凭据。
     * @return 结构化公开搜索结果。
     */
    suspend fun search(request: AiWebSearchRequest): AiWebSearchResponse

    /**
     * 安全抓取并提取指定公开网页的纯文本正文内容。
     *
     * @param url 目标公开网页 URL（仅允许公网 `http` / `https`）。
     * @param maxCharacters 返回正文的最大字符数保护上限。
     * @return 清洗后的标题与正文文本。
     */
    suspend fun fetchPage(
        url: String,
        maxCharacters: Int = DEFAULT_FETCH_MAX_CHARS,
    ): AiWebPageFetchResult

    companion object {
        /** 单次网页正文提取默认最大字符数。 */
        const val DEFAULT_FETCH_MAX_CHARS: Int = 8_000
    }
}

/**
 * 维护内置 Agent Harness 统一联网工具（`web_search` / `fetch_webpage`）的 JSON Schema 定义与解析规则。
 *
 * 仅当当前会话由用户主动开启 `webSearchEnabled = true` 时才向模型暴露，确保默认离线与零隐式外发。
 */
object AgentWebToolCatalog {
    /** 联网关键词检索工具名。 */
    const val TOOL_WEB_SEARCH: String = "web_search"

    /** 公开网页正文读取工具名。 */
    const val TOOL_FETCH_WEBPAGE: String = "fetch_webpage"

    /** 联网工具完整标准 JSON Schema 定义列表。 */
    val definitions: List<AiToolDefinition> = listOf(
        AiToolDefinition(
            name = TOOL_WEB_SEARCH,
            description = "搜索公开互联网获取最新资料、官方文档或技术步骤。严禁将用户工作区笔记中的私密原文放入搜索词，仅提炼公开技术术语与实体关键词。",
            parametersSchema = buildJsonObject {
                put("type", JsonPrimitive("object"))
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "query",
                            buildJsonObject {
                                put("type", JsonPrimitive("string"))
                                put("description", JsonPrimitive("简洁精准的公开搜索关键词（如 rclone google drive config）。"))
                            },
                        )
                        put(
                            "max_results",
                            buildJsonObject {
                                put("type", JsonPrimitive("integer"))
                                put("description", JsonPrimitive("可选，返回结果条数（1-10，默认使用设置值）。"))
                            },
                        )
                    },
                )
                put("required", JsonArray(listOf(JsonPrimitive("query"))))
                put("additionalProperties", JsonPrimitive(false))
            },
        ),
        AiToolDefinition(
            name = TOOL_FETCH_WEBPAGE,
            description = "读取指定公开 HTTP/HTTPS 网页的主要正文内容（例如搜索结果中的官方文档页面）。禁止访问本地回环或内网地址。",
            parametersSchema = buildJsonObject {
                put("type", JsonPrimitive("object"))
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "url",
                            buildJsonObject {
                                put("type", JsonPrimitive("string"))
                                put("description", JsonPrimitive("目标公开网页的完整 http:// 或 https:// 地址。"))
                            },
                        )
                    },
                )
                put("required", JsonArray(listOf(JsonPrimitive("url"))))
                put("additionalProperties", JsonPrimitive(false))
            },
        ),
    )

    /**
     * 判断给定工具名称是否属于联网工具集。
     *
     * @param name 模型调用的函数名。
     * @return 属于 `web_search` 或 `fetch_webpage` 时返回真。
     */
    fun isWebTool(name: String): Boolean = name == TOOL_WEB_SEARCH || name == TOOL_FETCH_WEBPAGE

    /**
     * 从任意 URL 中提取简洁可读的主机域名（自动剥离 `www.` 前缀），用于外链胶囊与执行步骤展示。
     *
     * @param rawUrl 原始网页地址。
     * @return 规范化小写域名；解析失败时返回脱敏裁剪后的原字符串。
     */
    fun extractDisplayDomain(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val afterScheme = trimmed.substringAfter("://", missingDelimiterValue = trimmed)
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        val host = if (hostPort.startsWith("[")) {
            hostPort.substringBefore(']') + "]"
        } else {
            hostPort.substringBefore(':')
        }
        return host.lowercase().removePrefix("www.").ifBlank { trimmed.take(32) }
    }

    /**
     * 安全校验外部链接是否为允许点击或展示的 `http://` / `https://` 公开协议。
     *
     * @param rawUrl 待校验链接字符串。
     * @return 协议安全合法时返回真。
     */
    fun isSafeExternalWebUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2_048 || trimmed.any { it.isWhitespace() || it.isISOControl() }) {
            return false
        }
        val lower = trimmed.lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }
}

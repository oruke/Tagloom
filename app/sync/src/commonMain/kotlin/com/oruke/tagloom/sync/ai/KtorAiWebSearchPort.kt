package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AgentWebToolCatalog
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.ai.AiWebPageFetchResult
import com.oruke.tagloom.core.ai.AiWebSearchPort
import com.oruke.tagloom.core.ai.AiWebSearchProviderKind
import com.oruke.tagloom.core.ai.AiWebSearchRequest
import com.oruke.tagloom.core.ai.AiWebSearchResponse
import com.oruke.tagloom.core.ai.AiWebSearchResultItem
import com.oruke.tagloom.core.protocol.CanonicalJson
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 封装联网搜索各引擎端点与安全校验开关（生产默认使用官方公网端点并强制开启 SSRF 防护）。
 */
data class KtorAiWebSearchEndpoints(
    /** 内置免 Key 搜索 HTML 端点地址。 */
    val builtinFreeSearchUrl: String = DEFAULT_BUILTIN_FREE_URL,
    /** Tavily Search API 地址。 */
    val tavilySearchUrl: String = DEFAULT_TAVILY_URL,
    /** Brave Web Search API 地址。 */
    val braveSearchUrl: String = DEFAULT_BRAVE_URL,
    /** 是否强制执行 `fetch_webpage` 公网主机与 DNS SSRF 拦截（生产必须为 `true`）。 */
    val enforcePublicHostOnFetch: Boolean = true,
) {
    companion object {
        /** DuckDuckGo HTML 轻量检索端点。 */
        const val DEFAULT_BUILTIN_FREE_URL: String = "https://html.duckduckgo.com/html/"

        /** Tavily 官方搜索端点。 */
        const val DEFAULT_TAVILY_URL: String = "https://api.tavily.com/search"

        /** Brave Web Search 官方端点。 */
        const val DEFAULT_BRAVE_URL: String = "https://api.search.brave.com/res/v1/web/search"
    }
}

/**
 * 基于 Ktor [HttpClient] 实现的跨平台统一联网搜索与防 SSRF 公开网页正文抓取端口。
 *
 * 严格遵循以下安全边界：
 * 1. `followRedirects = false`，在 `fetchPage` 中最多手动跟随 3 次重定向且每跳前重新校验公网主机；
 * 2. 响应读取受严格字节上限（512 KiB）与超时控制，防止大文件拖垮客户端；
 * 3. 错误统一脱敏为 [AiProviderException]，绝不泄露请求头密钥或内部网络细节。
 */
class KtorAiWebSearchPort(
    /** 底层非重定向 HTTP 客户端。 */
    private val httpClient: HttpClient,
    /** 引擎端点与测试覆盖配置。 */
    private val endpoints: KtorAiWebSearchEndpoints = KtorAiWebSearchEndpoints(),
) : AiWebSearchPort {
    /**
     * 按配置引擎执行实时联网检索并返回结构化公开结果列表。
     *
     * @param request 联网检索请求。
     * @return 过滤安全协议后的检索结果。
     */
    override suspend fun search(request: AiWebSearchRequest): AiWebSearchResponse {
        val query = request.query.trim()
        if (query.isEmpty()) {
            throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "web_search_empty_query")
        }
        val limit = request.maxResults.coerceIn(1, 10)
        return try {
            val items = when (request.provider) {
                AiWebSearchProviderKind.BUILTIN_FREE -> searchBuiltinFree(query, limit)
                AiWebSearchProviderKind.TAVILY -> searchTavily(query, limit, request.resolvedApiKey)
                AiWebSearchProviderKind.BRAVE -> searchBrave(query, limit, request.resolvedApiKey)
                AiWebSearchProviderKind.SEARXNG -> searchSearxng(query, limit, request.baseUrl, request.resolvedApiKey)
            }
            AiWebSearchResponse(
                provider = request.provider,
                query = query,
                items = items.take(limit),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (providerError: AiProviderException) {
            throw providerError
        } catch (_: HttpRequestTimeoutException) {
            throw AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = "web_search_timeout")
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "web_search_network_failed")
        }
    }

    /**
     * 安全抓取并提取公开网页的标题与主要正文，每跳重定向均强制执行 SSRF 防护。
     *
     * @param url 目标网页绝对 URL。
     * @param maxCharacters 返回正文的最大字符保护上限。
     * @return 清洗后的 [AiWebPageFetchResult]。
     */
    override suspend fun fetchPage(
        url: String,
        maxCharacters: Int,
    ): AiWebPageFetchResult {
        var currentUrl = WebUrlSafetyGuard.requireSafeWebUrl(url, endpoints.enforcePublicHostOnFetch)
        try {
            var hop = 0
            while (true) {
                val response = httpClient.get(currentUrl) {
                    applyBrowserHeaders()
                    timeout {
                        connectTimeoutMillis = 12_000L
                        socketTimeoutMillis = 20_000L
                        requestTimeoutMillis = 25_000L
                    }
                }
                val code = response.status.value
                if (code in 300..399) {
                    val location = response.headers[HttpHeaders.Location]?.trim().orEmpty()
                    if (location.isEmpty() || hop >= MAX_REDIRECT_HOPS) {
                        throw AiProviderException(AiErrorKind.PROTOCOL, statusCode = code, diagnosticCode = "web_fetch_redirect_limit")
                    }
                    val nextUrl = resolveRedirectTarget(currentUrl, location)
                    currentUrl = WebUrlSafetyGuard.requireSafeWebUrl(nextUrl, endpoints.enforcePublicHostOnFetch)
                    hop += 1
                    continue
                }
                ensureSuccess(response, "web_fetch")
                val body = readBoundedText(response, MAX_PAGE_BYTES)
                val extracted = HtmlTextExtractor.extractDocument(
                    rawContent = body,
                    contentType = response.headers[HttpHeaders.ContentType],
                    maxCharacters = maxCharacters,
                )
                val domain = AgentWebToolCatalog.extractDisplayDomain(currentUrl)
                return AiWebPageFetchResult(
                    url = currentUrl,
                    title = extracted.title.ifBlank { domain },
                    domain = domain,
                    content = extracted.bodyText,
                    truncated = extracted.truncated,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (providerError: AiProviderException) {
            throw providerError
        } catch (_: HttpRequestTimeoutException) {
            throw AiProviderException(AiErrorKind.TIMEOUT, diagnosticCode = "web_fetch_timeout")
        } catch (_: Throwable) {
            throw AiProviderException(AiErrorKind.NETWORK, diagnosticCode = "web_fetch_network_failed")
        }
    }

    /**
     * 通过内置免 Key HTML 搜索引擎执行公开查询。
     *
     * @param query 公开搜索词。
     * @param maxResults 最大结果数。
     * @return 解析后的公开网页结果列表。
     */
    private suspend fun searchBuiltinFree(query: String, maxResults: Int): List<AiWebSearchResultItem> {
        val response = httpClient.get(endpoints.builtinFreeSearchUrl) {
            applyBrowserHeaders()
            parameter("q", query)
            timeout {
                connectTimeoutMillis = 12_000L
                socketTimeoutMillis = 20_000L
                requestTimeoutMillis = 25_000L
            }
        }
        ensureSuccess(response, "web_search_free")
        val html = readBoundedText(response, MAX_PAGE_BYTES)
        return HtmlTextExtractor.parseDuckDuckGoHtmlResults(html, maxResults)
    }

    /**
     * 调用 Tavily Search API 执行结构化联网检索。
     *
     * @param query 搜索关键词。
     * @param maxResults 最大结果条数。
     * @param resolvedApiKey 系统安全凭据库解析的 Tavily API Key。
     * @return 解析后的结果列表。
     */
    private suspend fun searchTavily(
        query: String,
        maxResults: Int,
        resolvedApiKey: String?,
    ): List<AiWebSearchResultItem> {
        val token = resolvedApiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw AiProviderException(AiErrorKind.UNAUTHORIZED, diagnosticCode = "web_search_missing_api_key")
        val payload = buildJsonObject {
            put("query", query)
            put("max_results", maxResults)
            put("search_depth", "basic")
            put("include_answer", false)
        }.toString()
        val response = httpClient.post(endpoints.tavilySearchUrl) {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "application/json")
            contentType(ContentType.Application.Json)
            setBody(payload)
            timeout {
                connectTimeoutMillis = 12_000L
                socketTimeoutMillis = 25_000L
                requestTimeoutMillis = 30_000L
            }
        }
        ensureSuccess(response, "web_search_tavily")
        val root = parseJsonObject(readBoundedText(response, MAX_JSON_BYTES))
        val results = root["results"] as? JsonArray ?: return emptyList()
        return parseStructuredItems(results, urlKey = "url", titleKey = "title", snippetKey = "content", maxResults = maxResults)
    }

    /**
     * 调用 Brave Web Search API 执行结构化联网检索。
     *
     * @param query 搜索关键词。
     * @param maxResults 最大结果条数。
     * @param resolvedApiKey 系统安全凭据库解析的 Brave Subscription Token。
     * @return 解析后的结果列表。
     */
    private suspend fun searchBrave(
        query: String,
        maxResults: Int,
        resolvedApiKey: String?,
    ): List<AiWebSearchResultItem> {
        val token = resolvedApiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw AiProviderException(AiErrorKind.UNAUTHORIZED, diagnosticCode = "web_search_missing_api_key")
        val response = httpClient.get(endpoints.braveSearchUrl) {
            header("X-Subscription-Token", token)
            header(HttpHeaders.Accept, "application/json")
            parameter("q", query)
            parameter("count", maxResults)
            timeout {
                connectTimeoutMillis = 12_000L
                socketTimeoutMillis = 25_000L
                requestTimeoutMillis = 30_000L
            }
        }
        ensureSuccess(response, "web_search_brave")
        val root = parseJsonObject(readBoundedText(response, MAX_JSON_BYTES))
        val webObj = root["web"] as? JsonObject
        val results = webObj?.get("results") as? JsonArray ?: return emptyList()
        return parseStructuredItems(results, urlKey = "url", titleKey = "title", snippetKey = "description", maxResults = maxResults)
    }

    /**
     * 调用用户自建 SearXNG JSON 端点执行联网检索。
     *
     * @param query 搜索关键词。
     * @param maxResults 最大结果条数。
     * @param baseUrl 用户在 AI 设置中配置的 SearXNG Base URL。
     * @param resolvedApiKey 可选 Bearer 访问令牌。
     * @return 解析后的结果列表。
     */
    private suspend fun searchSearxng(
        query: String,
        maxResults: Int,
        baseUrl: String?,
        resolvedApiKey: String?,
    ): List<AiWebSearchResultItem> {
        val trimmedBase = baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
            ?: throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "web_search_missing_base_url")
        val endpoint = if (trimmedBase.endsWith("/search")) trimmedBase else "$trimmedBase/search"
        val response = httpClient.get(endpoint) {
            header(HttpHeaders.Accept, "application/json")
            resolvedApiKey?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            parameter("q", query)
            parameter("format", "json")
            timeout {
                connectTimeoutMillis = 12_000L
                socketTimeoutMillis = 25_000L
                requestTimeoutMillis = 30_000L
            }
        }
        ensureSuccess(response, "web_search_searxng")
        val root = parseJsonObject(readBoundedText(response, MAX_JSON_BYTES))
        val results = root["results"] as? JsonArray ?: return emptyList()
        return parseStructuredItems(results, urlKey = "url", titleKey = "title", snippetKey = "content", maxResults = maxResults)
    }

    /**
     * 从结构化 JSON 结果数组提取并过滤安全协议网页条目。
     *
     * @param array JSON 结果数组。
     * @param urlKey 链接字段名。
     * @param titleKey 标题字段名。
     * @param snippetKey 摘要字段名。
     * @param maxResults 最大条数。
     * @return 去重且协议合法的 [AiWebSearchResultItem] 列表。
     */
    private fun parseStructuredItems(
        array: JsonArray,
        urlKey: String,
        titleKey: String,
        snippetKey: String,
        maxResults: Int,
    ): List<AiWebSearchResultItem> {
        val items = mutableListOf<AiWebSearchResultItem>()
        val seen = linkedSetOf<String>()
        for (elem in array) {
            if (items.size >= maxResults) break
            val obj = elem as? JsonObject ?: continue
            val url = (obj[urlKey] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (!AgentWebToolCatalog.isSafeExternalWebUrl(url) || !seen.add(url)) continue
            val domain = AgentWebToolCatalog.extractDisplayDomain(url)
            val title = (obj[titleKey] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                .ifBlank { domain }
                .take(180)
            val snippet = (obj[snippetKey] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                .let(HtmlTextExtractor::stripTagsAndDecode)
                .take(360)
            items += AiWebSearchResultItem(
                url = url,
                title = title,
                domain = domain,
                snippet = snippet,
            )
        }
        return items
    }

    /**
     * 为 HTTP 请求附加标准现代浏览器标识头，提高公开文档与搜索页面的兼容性。
     */
    private fun io.ktor.client.request.HttpRequestBuilder.applyBrowserHeaders() {
        header(
            HttpHeaders.UserAgent,
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        )
        header(HttpHeaders.Accept, "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain;q=0.8,*/*;q=0.5")
        header(HttpHeaders.AcceptLanguage, "zh-CN,zh;q=0.9,en;q=0.8")
    }

    /**
     * 解析相对或绝对重定向 `Location` 头为完整目标 URL。
     *
     * @param baseUrl 当前页面绝对 URL。
     * @param location 服务端返回的 `Location` 头。
     * @return 拼装后的目标绝对 URL。
     */
    private fun resolveRedirectTarget(baseUrl: String, location: String): String {
        val lower = location.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return location
        val scheme = baseUrl.substringBefore("://")
        val afterScheme = baseUrl.substringAfter("://")
        val origin = "$scheme://${afterScheme.substringBefore('/')}"
        return when {
            location.startsWith("//") -> "$scheme:$location"
            location.startsWith("/") -> "$origin$location"
            else -> "${baseUrl.substringBeforeLast('/')}/$location"
        }
    }

    /**
     * 解析受保护大小的 JSON 响应对象。
     *
     * @param text UTF-8 JSON 字符串。
     * @return 顶层 [JsonObject]。
     */
    private fun parseJsonObject(text: String): JsonObject = try {
        CanonicalJson.format.parseToJsonElement(text).jsonObject
    } catch (_: Throwable) {
        throw AiProviderException(AiErrorKind.PROTOCOL, diagnosticCode = "web_search_invalid_json")
    }

    /**
     * 将非 2xx HTTP 状态码映射为脱敏 [AiProviderException]。
     *
     * @param response HTTP 响应头。
     * @param prefix 诊断前缀。
     */
    private fun ensureSuccess(response: HttpResponse, prefix: String) {
        val status = response.status.value
        if (status in 200..299) return
        val kind = when (status) {
            401 -> AiErrorKind.UNAUTHORIZED
            403 -> AiErrorKind.FORBIDDEN
            404 -> AiErrorKind.NOT_FOUND
            408, 504 -> AiErrorKind.TIMEOUT
            429 -> AiErrorKind.RATE_LIMITED
            in 500..599 -> AiErrorKind.SERVER_ERROR
            else -> AiErrorKind.PROTOCOL
        }
        throw AiProviderException(kind = kind, statusCode = status, diagnosticCode = "${prefix}_http_$status")
    }

    /**
     * 按最大字节上限读取响应正文，防止超大响应体导致内存溢出。
     *
     * @param response HTTP 响应。
     * @param maxBytes 允许读取的最大字节数。
     * @return UTF-8 文本（超出部分安全截断）。
     */
    private suspend fun readBoundedText(response: HttpResponse, maxBytes: Int): String {
        val buffer = ByteArray(maxBytes)
        val channel = response.bodyAsChannel()
        var total = 0
        while (total < buffer.size) {
            val read = channel.readAvailable(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return buffer.decodeToString(0, total)
    }

    private companion object {
        /** 网页抓取最多允许手动跟随的 3xx 重定向次数。 */
        const val MAX_REDIRECT_HOPS: Int = 3

        /** 单次公开网页读取最大字节上限（512 KiB）。 */
        const val MAX_PAGE_BYTES: Int = 512 * 1024

        /** 单次搜索 API JSON 响应最大字节上限（256 KiB）。 */
        const val MAX_JSON_BYTES: Int = 256 * 1024
    }
}

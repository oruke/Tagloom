package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProviderException
import com.oruke.tagloom.core.ai.AiWebSearchProviderKind
import com.oruke.tagloom.core.ai.AiWebSearchRequest
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 通过真实回环 HTTP 服务端验证内置免 Key 搜索、Tavily / Brave / SearXNG 协议适配、
 * HTML 正文提取与 SSRF 私网/回环安全拦截。
 */
class KtorAiWebSearchPortTest {
    /** 验证内置免 Key、Tavily、Brave、SearXNG 搜索解析与 HTML 正文提取均真实闭环可用。 */
    @Test
    fun searchesAcrossAllProvidersAndExtractsCleanHtmlPage() = runBlocking {
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            this.executor = executor
            createContext("/ddg") { ex ->
                val html = """
                    <html><body>
                    <a class="result__a" href="https://duckduckgo.com/y.js?ad_domain=ads.example">Sponsored</a>
                    <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Frclone.org%2Fdrive%2F&amp;rut=1">Google drive - Rclone</a>
                    <a class="result__snippet">Configure Google Drive with rclone config and OAuth.</a>
                    </body></html>
                """.trimIndent().encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                ex.sendResponseHeaders(200, html.size.toLong())
                ex.responseBody.use { it.write(html) }
            }
            createContext("/tavily") { ex ->
                assertEquals("Bearer tvly-test-secret", ex.requestHeaders.getFirst("Authorization"))
                val json = """{"results":[{"url":"https://rclone.org/drive/","title":"Rclone Drive","content":"Run rclone config to link Google Drive."}]}""".encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, json.size.toLong())
                ex.responseBody.use { it.write(json) }
            }
            createContext("/brave") { ex ->
                assertEquals("brave-test-token", ex.requestHeaders.getFirst("X-Subscription-Token"))
                val json = """{"web":{"results":[{"url":"https://rclone.org/docs/","title":"Rclone Docs","description":"Official <b>documentation</b> &amp; flags."}]}}""".encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, json.size.toLong())
                ex.responseBody.use { it.write(json) }
            }
            createContext("/searx/search") { ex ->
                val json = """{"results":[{"url":"https://example.org/guide","title":"Guide","content":"Self-hosted SearXNG result."}]}""".encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, json.size.toLong())
                ex.responseBody.use { it.write(json) }
            }
            createContext("/redirect") { ex ->
                ex.responseHeaders.add("Location", "/article")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            createContext("/article") { ex ->
                val html = """
                    <html><head><title>Rclone &amp; Drive Guide</title><script>var secret='ignore';</script><style>.x{color:red}</style></head>
                    <body><h1>Setup</h1><p>Run rclone config to add a remote.</p></body></html>
                """.trimIndent().encodeToByteArray()
                ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                ex.sendResponseHeaders(200, html.size.toLong())
                ex.responseBody.use { it.write(html) }
            }
            start()
        }
        val base = "http://127.0.0.1:${server.address.port}"
        try {
            val port = JvmKtorAiWebSearchPortFactory.create(
                KtorAiWebSearchEndpoints(
                    builtinFreeSearchUrl = "$base/ddg",
                    tavilySearchUrl = "$base/tavily",
                    braveSearchUrl = "$base/brave",
                    enforcePublicHostOnFetch = false,
                ),
            )

            val freeRes = port.search(AiWebSearchRequest(AiWebSearchProviderKind.BUILTIN_FREE, "rclone drive"))
            assertEquals(1, freeRes.items.size)
            assertEquals("https://rclone.org/drive/", freeRes.items.single().url)
            assertEquals("rclone.org", freeRes.items.single().domain)
            assertTrue(freeRes.items.single().snippet.contains("OAuth"))

            val tavilyRes = port.search(AiWebSearchRequest(AiWebSearchProviderKind.TAVILY, "rclone", resolvedApiKey = "tvly-test-secret"))
            assertEquals("https://rclone.org/drive/", tavilyRes.items.single().url)

            val braveRes = port.search(AiWebSearchRequest(AiWebSearchProviderKind.BRAVE, "rclone", resolvedApiKey = "brave-test-token"))
            assertEquals("Official documentation & flags.", braveRes.items.single().snippet)

            val searxRes = port.search(AiWebSearchRequest(AiWebSearchProviderKind.SEARXNG, "rclone", baseUrl = "$base/searx"))
            assertEquals("https://example.org/guide", searxRes.items.single().url)

            val page = port.fetchPage("$base/redirect", maxCharacters = 2_000)
            assertEquals("Rclone & Drive Guide", page.title)
            assertTrue(page.content.contains("Run rclone config to add a remote."))
            assertFalse(page.content.contains("ignore"), "脚本噪声必须被彻底清除")
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    /** 验证生产默认开启 SSRF 防护时，回环、私网、云元数据与非 HTTP 协议均被强制拦截。 */
    @Test
    fun blocksPrivateLoopbackAndMetadataTargetsByDefault() = runBlocking {
        val port = JvmKtorAiWebSearchPortFactory.create()
        val blockedUrls = listOf(
            "http://127.0.0.1:8080/secret",
            "http://localhost/admin",
            "http://169.254.169.254/latest/meta-data/",
            "http://192.168.1.1/router",
            "http://10.0.0.1/internal",
        )
        blockedUrls.forEach { target ->
            val ex = assertFailsWith<AiProviderException>("应拦截内网地址: $target") {
                port.fetchPage(target)
            }
            assertEquals(AiErrorKind.FORBIDDEN, ex.kind)
        }
        val badScheme = assertFailsWith<AiProviderException> {
            port.fetchPage("file:///etc/passwd")
        }
        assertEquals(AiErrorKind.INVALID_REQUEST, badScheme.kind)
    }
}

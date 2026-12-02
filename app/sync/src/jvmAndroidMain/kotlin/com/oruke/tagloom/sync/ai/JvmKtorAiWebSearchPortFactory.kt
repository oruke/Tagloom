package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AiWebSearchPort
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout

/**
 * 为 JVM 桌面与 Android 客户端创建禁用自动重定向、受超时保护的 [KtorAiWebSearchPort]。
 */
object JvmKtorAiWebSearchPortFactory {
    /**
     * 创建用于 Agent 统一联网工具的 [AiWebSearchPort] 实例。
     *
     * @param endpoints 可选覆盖端点（生产调用保持默认值）。
     * @return 配置了 SSRF 防护与有界读取的联网搜索端口。
     */
    fun create(
        endpoints: KtorAiWebSearchEndpoints = KtorAiWebSearchEndpoints(),
    ): AiWebSearchPort = KtorAiWebSearchPort(
        httpClient = HttpClient(CIO) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 12_000L
                socketTimeoutMillis = 25_000L
                requestTimeoutMillis = 30_000L
            }
        },
        endpoints = endpoints,
    )
}

package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AgentWebToolCatalog
import com.oruke.tagloom.core.ai.AiErrorKind
import com.oruke.tagloom.core.ai.AiProviderException

/**
 * 在发起外部联网或网页抓取前校验目标主机名是否属于允许访问的公网地址，阻断 SSRF 探测内网与回环服务。
 *
 * @param host 已剥离端口与方括号的目标主机名或 IP 字面量。
 * @return 主机安全且不指向回环、私网、链路本地或云元数据地址时返回真。
 */
internal expect fun isPublicWebHostSafe(host: String): Boolean

/**
 * 为 `fetch_webpage` 与公开网页重定向跳数提供协议层和主机层的统一 SSRF 防护校验。
 */
internal object WebUrlSafetyGuard {
    /** 明确禁止直接访问的内网或本机保留主机名。 */
    private val BLOCKED_HOSTNAMES: Set<String> = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "metadata.google.internal",
        "metadata",
    )

    /** 明确禁止访问的局域网/内部专用域名后缀。 */
    private val BLOCKED_SUFFIXES: List<String> = listOf(
        ".localhost",
        ".local",
        ".internal",
        ".lan",
        ".home.arpa",
    )

    /**
     * 校验给定 URL 是否为安全的公网 `http://` 或 `https://` 地址，否则抛出脱敏 [AiProviderException]。
     *
     * @param rawUrl 待抓取或重定向的目标 URL。
     * @param enforcePublicHost 是否执行公网主机与 DNS SSRF 防护（测试回环桩可显式关闭，生产始终开启）。
     * @return 校验通过后的去空白 URL 字符串。
     */
    fun requireSafeWebUrl(rawUrl: String, enforcePublicHost: Boolean = true): String {
        val trimmed = rawUrl.trim()
        if (!AgentWebToolCatalog.isSafeExternalWebUrl(trimmed)) {
            throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "web_url_invalid_scheme")
        }
        val afterScheme = trimmed.substringAfter("://")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || '@' in authority) {
            throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "web_url_invalid_authority")
        }
        val rawHost = if (authority.startsWith("[")) {
            val end = authority.indexOf(']')
            if (end <= 1) {
                throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "web_url_invalid_ipv6")
            }
            authority.substring(1, end)
        } else {
            authority.substringBefore(':')
        }.trim().lowercase()
        if (rawHost.isEmpty()) {
            throw AiProviderException(AiErrorKind.INVALID_REQUEST, diagnosticCode = "web_url_empty_host")
        }
        if (enforcePublicHost) {
            if (!isHostNameSyntacticallyPublic(rawHost) || !isPublicWebHostSafe(rawHost)) {
                throw AiProviderException(AiErrorKind.FORBIDDEN, diagnosticCode = "web_url_private_host_blocked")
            }
        }
        return trimmed
    }

    /**
     * 纯字符串层面的私网主机名与 IP 字面量快速初筛（跨所有 KMP 平台一致生效）。
     *
     * @param host 已转为小写的纯主机名或 IP 字面量。
     * @return 初筛未命中明显内网/回环特征时返回真。
     */
    fun isHostNameSyntacticallyPublic(host: String): Boolean {
        if (host in BLOCKED_HOSTNAMES) return false
        if (BLOCKED_SUFFIXES.any { suffix -> host.endsWith(suffix) }) return false
        if (host == "::1" || host == "::" || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) {
            return false
        }
        // 拦截常见 IPv4 私有、回环、链路本地、CGNAT 与未指定网段字面量
        val octets = host.split('.')
        if (octets.size == 4 && octets.all { part -> part.isNotEmpty() && part.all(Char::isDigit) }) {
            val nums = octets.map { it.toIntOrNull() ?: return false }
            if (nums.any { it !in 0..255 }) return false
            val a = nums[0]
            val b = nums[1]
            if (a == 0 || a == 10 || a == 127) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 100 && b in 64..127) return false
            if (a >= 224) return false
        }
        return true
    }
}

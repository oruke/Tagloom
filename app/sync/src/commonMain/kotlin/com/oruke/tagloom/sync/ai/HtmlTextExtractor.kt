package com.oruke.tagloom.sync.ai

import com.oruke.tagloom.core.ai.AgentWebToolCatalog
import com.oruke.tagloom.core.ai.AiWebSearchResultItem

/**
 * 封装从清洗后的 HTML 文档中提取出的标题与正文纯文本。
 */
internal data class ExtractedHtmlDocument(
    /** 解析出的 `<title>` 文本；未包含时为空串。 */
    val title: String,
    /** 去除脚本样式噪声并整理换行后的正文纯文本。 */
    val bodyText: String,
    /** 是否因达到最大字符保护上限发生裁剪。 */
    val truncated: Boolean,
)

/**
 * 面向 KMP `commonMain` 的纯函数 HTML 正文清洗与 DuckDuckGo 轻量搜索结果解析器。
 *
 * 无额外重型 DOM 依赖，严格有界扫描，避免异常大网页或畸形标签导致回溯卡死。
 */
internal object HtmlTextExtractor {
    private val TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NOISE_BLOCK_REGEX = Regex(
        "<(script|style|noscript|svg|iframe|template|head)[^>]*>.*?</\\1>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val COMMENT_REGEX = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    private val BLOCK_TAG_REGEX = Regex(
        "</?(?:p|div|section|article|main|header|footer|aside|nav|h[1-6]|li|ul|ol|tr|blockquote|pre|br|hr)[^>]*>",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_TAG_REGEX = Regex("<[^>]+>")
    private val HORIZONTAL_WS_REGEX = Regex("[\\t\\u000B\\f\\r ]+")
    private val EXCESS_NEWLINES_REGEX = Regex("\\n{3,}")

    // 匹配 DuckDuckGo HTML 版结果链接与摘要
    private val DDG_RESULT_LINK_REGEX = Regex(
        "<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val DDG_RESULT_SNIPPET_REGEX = Regex(
        "<(?:a|div)[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(?:a|div)>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    /**
     * 将 HTML 文档或纯文本响应提取为简洁的标题与正文，并按字符上限安全裁剪。
     *
     * @param rawContent 原始 HTTP 响应正文文本。
     * @param contentType HTTP `Content-Type` 响应头（用于区分纯文本/JSON 与 HTML）。
     * @param maxCharacters 允许返回的最大正文字符数。
     * @return 清洗后的 [ExtractedHtmlDocument]。
     */
    fun extractDocument(
        rawContent: String,
        contentType: String?,
        maxCharacters: Int,
    ): ExtractedHtmlDocument {
        val safeLimit = maxCharacters.coerceIn(500, 32_000)
        val isPlainOrJson = contentType?.lowercase()?.let {
            it.contains("text/plain") || it.contains("application/json") || it.contains("text/markdown")
        } == true
        if (isPlainOrJson) {
            val cleaned = rawContent.trim()
            val truncated = cleaned.length > safeLimit
            return ExtractedHtmlDocument(
                title = "",
                bodyText = if (truncated) cleaned.take(safeLimit) else cleaned,
                truncated = truncated,
            )
        }
        val title = TITLE_REGEX.find(rawContent)?.groupValues?.getOrNull(1)
            ?.let(::stripTagsAndDecode)
            ?.replace('\n', ' ')
            ?.trim()
            ?.take(180)
            .orEmpty()

        val withoutNoise = rawContent
            .replace(COMMENT_REGEX, " ")
            .replace(NOISE_BLOCK_REGEX, "\n")
            .replace(BLOCK_TAG_REGEX, "\n")
            .replace(ANY_TAG_REGEX, " ")

        val decoded = decodeHtmlEntities(withoutNoise)
        val normalized = decoded
            .lineSequence()
            .map { line -> line.replace(HORIZONTAL_WS_REGEX, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .replace(EXCESS_NEWLINES_REGEX, "\n\n")
            .trim()

        val truncated = normalized.length > safeLimit
        return ExtractedHtmlDocument(
            title = title,
            bodyText = if (truncated) normalized.take(safeLimit) else normalized,
            truncated = truncated,
        )
    }

    /**
     * 解析 DuckDuckGo HTML 端点返回的搜索结果列表，自动展开 `uddg` 重定向真实目标链接并过滤不安全协议。
     *
     * @param html DuckDuckGo HTML 响应源码。
     * @param maxResults 最大返回条数。
     * @return 去重且协议合法的结构化搜索结果列表。
     */
    fun parseDuckDuckGoHtmlResults(html: String, maxResults: Int): List<AiWebSearchResultItem> {
        val links = DDG_RESULT_LINK_REGEX.findAll(html).toList()
        if (links.isEmpty()) return emptyList()
        val snippets = DDG_RESULT_SNIPPET_REGEX.findAll(html).toList()
        val results = mutableListOf<AiWebSearchResultItem>()
        val seenUrls = linkedSetOf<String>()
        for ((idx, linkMatch) in links.withIndex()) {
            if (results.size >= maxResults) break
            val rawHref = decodeHtmlEntities(linkMatch.groupValues[1]).trim()
            val resolvedUrl = resolveDuckDuckGoHref(rawHref) ?: continue
            if (!AgentWebToolCatalog.isSafeExternalWebUrl(resolvedUrl)) continue
            if (!seenUrls.add(resolvedUrl)) continue

            val title = stripTagsAndDecode(linkMatch.groupValues[2]).trim()
            if (title.isEmpty()) continue
            // 就近匹配位于当前链接之后的第一个摘要节点，避免广告条错位
            val nextLinkStart = links.getOrNull(idx + 1)?.range?.first ?: html.length
            val snippet = snippets.firstOrNull { snip ->
                snip.range.first > linkMatch.range.last && snip.range.first < nextLinkStart
            }?.groupValues?.getOrNull(1)?.let(::stripTagsAndDecode)?.trim().orEmpty()

            results += AiWebSearchResultItem(
                url = resolvedUrl,
                title = title.take(180),
                domain = AgentWebToolCatalog.extractDisplayDomain(resolvedUrl),
                snippet = snippet.take(360),
            )
        }
        return results
    }

    /**
     * 解包 DuckDuckGo `/l/?uddg=...` 跳转链接，过滤站内广告链接并返回真实公开 URL。
     *
     * @param href HTML 中的原始 `href` 属性值。
     * @return 真实目标公开 URL；属于广告或无效地址时返回空。
     */
    internal fun resolveDuckDuckGoHref(href: String): String? {
        if (href.contains("duckduckgo.com/y.js") || href.contains("ad_domain=")) return null
        val normalized = when {
            href.startsWith("//") -> "https:$href"
            href.startsWith("/l/?") -> "https://duckduckgo.com$href"
            else -> href
        }
        val queryStart = normalized.indexOf("uddg=")
        if (queryStart >= 0) {
            val encoded = normalized.substring(queryStart + 5).substringBefore('&')
            return percentDecodeUtf8(encoded).trim().takeIf { it.isNotEmpty() }
        }
        return normalized.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    /**
     * 去除片段内的 HTML 标签并解码实体，压缩为单行文本。
     *
     * @param raw HTML 片段。
     * @return 清洗后的单行纯文本。
     */
    fun stripTagsAndDecode(raw: String): String = decodeHtmlEntities(raw.replace(ANY_TAG_REGEX, " "))
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * 解码常见命名与数字 HTML 实体字符。
     *
     * @param input 含 HTML 实体的文本。
     * @return 解码后的文本。
     */
    fun decodeHtmlEntities(input: String): String {
        if ('&' !in input) return input
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            if (input[i] == '&') {
                val semi = input.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val entity = input.substring(i + 1, semi)
                    val decoded = decodeSingleEntity(entity)
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(input[i])
            i += 1
        }
        return sb.toString()
    }

    /**
     * 解析单个不含 `&` 与 `;` 的实体标识。
     *
     * @param entity 实体名称或数字码点（如 `amp`、`#39`、`#x2F`）。
     * @return 对应字符串；无法识别时返回空。
     */
    private fun decodeSingleEntity(entity: String): String? = when (entity) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        "mdash" -> "—"
        "ndash" -> "–"
        "hellip" -> "…"
        "middot" -> "·"
        else -> when {
            entity.startsWith("#x", ignoreCase = true) ->
                entity.substring(2).toIntOrNull(16)?.takeIf { it in 1..0xFFFF }?.toChar()?.toString()
            entity.startsWith("#") ->
                entity.substring(1).toIntOrNull(10)?.takeIf { it in 1..0xFFFF }?.toChar()?.toString()
            else -> null
        }
    }

    /**
     * 解码 URL query 中的 UTF-8 百分号编码。
     *
     * @param encoded 百分号编码字符串。
     * @return 解码后的 UTF-8 字符串。
     */
    internal fun percentDecodeUtf8(encoded: String): String {
        val bytes = ByteArray(encoded.length)
        var outIdx = 0
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            if (ch == '%' && i + 2 < encoded.length) {
                val hi = encoded[i + 1].digitToIntOrNull(16)
                val lo = encoded[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    bytes[outIdx++] = ((hi shl 4) or lo).toByte()
                    i += 3
                    continue
                }
            }
            if (ch == '+') {
                bytes[outIdx++] = ' '.code.toByte()
            } else {
                val charBytes = ch.toString().encodeToByteArray()
                // 若遇到非 ASCII 原字符，回退安全处理
                if (outIdx + charBytes.size > bytes.size) break
                charBytes.copyInto(bytes, outIdx)
                outIdx += charBytes.size
            }
            i += 1
        }
        return bytes.decodeToString(0, outIdx)
    }
}

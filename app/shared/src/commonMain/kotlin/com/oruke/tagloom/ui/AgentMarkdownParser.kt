package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentWebToolCatalog

/**
 * 表示 GFM 表格列对齐方式。
 */
internal enum class MarkdownTableAlign {
    /** 默认左对齐。 */
    LEFT,

    /** 居中对齐。 */
    CENTER,

    /** 右对齐。 */
    RIGHT,
}

/**
 * 描述无序、有序或任务列表中的单条列表项。
 */
internal data class AgentMarkdownListItem(
    /** 列表项展示标记（如 `1.`、`•`）。 */
    val marker: String,
    /** 缩进层级（每 2 个空格计 1 级，上限 4 级）。 */
    val indentLevel: Int,
    /** 任务列表勾选态；非任务项时为空。 */
    val checked: Boolean? = null,
    /** 列表项行内 Markdown 原文。 */
    val content: String,
)

/**
 * 描述可供 Compose 流式渲染的块级 Markdown 语义节点。
 */
internal sealed interface AgentMarkdownBlock {
    /** 标题块（`H1`..`H4`）。 */
    data class Heading(
        /** 标题级别（`1..4`）。 */
        val level: Int,
        /** 标题行内 Markdown 原文。 */
        val content: String,
    ) : AgentMarkdownBlock

    /** 围栏代码块（支持流式尚未闭合的尾部代码块平滑展示）。 */
    data class CodeBlock(
        /** 可选语言标识或别名（如 `bash`、`kt`、`json`）。 */
        val language: String?,
        /** 原始代码文本。 */
        val code: String,
        /** 代码围栏是否已闭合。 */
        val closed: Boolean,
    ) : AgentMarkdownBlock

    /** 引用块（`> ...`）。 */
    data class BlockQuote(
        /** 合并后的引用行内 Markdown 正文。 */
        val content: String,
    ) : AgentMarkdownBlock

    /** 列表块（无序、有序或任务列表）。 */
    data class ListBlock(
        /** 有序排列的列表项集合。 */
        val items: List<AgentMarkdownListItem>,
    ) : AgentMarkdownBlock

    /** GFM 管道表格块。 */
    data class Table(
        /** 表头单元格列表。 */
        val headers: List<String>,
        /** 各列对齐方式。 */
        val alignments: List<MarkdownTableAlign>,
        /** 数据行矩阵。 */
        val rows: List<List<String>>,
    ) : AgentMarkdownBlock

    /** 水平分割线（`---` / `***` / `___`）。 */
    data object HorizontalRule : AgentMarkdownBlock

    /** 普通文本段落。 */
    data class Paragraph(
        /** 段落行内 Markdown 原文。 */
        val content: String,
    ) : AgentMarkdownBlock
}

/**
 * 描述经行内 Markdown 解析器切分出的无嵌套或轻量样式片段。
 */
internal sealed interface MarkdownInlinePart {
    /** 普通文本。 */
    data class Text(val text: String) : MarkdownInlinePart

    /** 粗体文本（`**...**` 或 `__...__`）。 */
    data class Bold(val text: String) : MarkdownInlinePart

    /** 斜体文本（`*...*` 或 `_..._`）。 */
    data class Italic(val text: String) : MarkdownInlinePart

    /** 粗斜体文本（`***...***`）。 */
    data class BoldItalic(val text: String) : MarkdownInlinePart

    /** 删除线文本（`~~...~~`）。 */
    data class Strike(val text: String) : MarkdownInlinePart

    /** 行内代码片段（`` `...` ``）。 */
    data class InlineCode(val code: String) : MarkdownInlinePart

    /** 安全协议外部超链接（`[label](https://...)`）。 */
    data class Link(val label: String, val url: String) : MarkdownInlinePart
}

/**
 * 面向 Agent 聊天消息的 GFM 流式容错 Markdown 块级与行内解析器。
 *
 * 设计特点：
 * 1. 线性单遍扫描，无回溯指数爆炸风险，适合流式逐 token 高频重组；
 * 2. 天然容忍流式尚未闭合的代码块、未写完的表格行和半截行内星号，不出现闪烁或乱码；
 * 3. 原样保留 `[1]`、`[2]` 笔记来源角标，供 `SourceLedger` 二次替换为可点击核验胶囊。
 */
internal object AgentMarkdownParser {
    private val HEADING_REGEX = Regex("^(#{1,6})\\s+(.*)$")
    private val HR_REGEX = Regex("^\\s*(?:(-\\s*){3,}|(\\*\\s*){3,}|(_\\s*){3,})\\s*$")
    private val FENCE_START_REGEX = Regex("^\\s*(`{3,}|~{3,})\\s*([^\\s`~]*)?.*$")
    private val TASK_ITEM_REGEX = Regex("^(\\s*)[-*+]\\s+\\[([ xX])]\\s+(.*)$")
    private val BULLET_ITEM_REGEX = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val ORDERED_ITEM_REGEX = Regex("^(\\s*)(\\d+[.)])\\s+(.*)$")
    private val TABLE_DIVIDER_CELL_REGEX = Regex("^:?-{3,}:?$")

    /**
     * 将完整或流式进行中的 Markdown 文本解析为块级节点列表。
     *
     * @param markdown 原始或流式增量 Markdown 文本。
     * @return 按出现顺序排列的 [AgentMarkdownBlock] 列表。
     */
    fun parseBlocks(markdown: String): List<AgentMarkdownBlock> {
        if (markdown.isEmpty()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<AgentMarkdownBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                i += 1
                continue
            }

            // 1. 围栏代码块（``` 或 ~~~，支持流式未闭合尾部平滑渲染）
            val fenceMatch = FENCE_START_REGEX.matchEntire(line)
            if (fenceMatch != null) {
                val fenceChars = fenceMatch.groupValues[1]
                val fenceChar = fenceChars.first()
                val fenceLen = fenceChars.length
                val language = fenceMatch.groupValues.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
                val codeLines = mutableListOf<String>()
                var closed = false
                i += 1
                while (i < lines.size) {
                    val candidate = lines[i].trim()
                    if (candidate.length >= fenceLen && candidate.all { it == fenceChar }) {
                        closed = true
                        i += 1
                        break
                    }
                    codeLines += lines[i]
                    i += 1
                }
                blocks += AgentMarkdownBlock.CodeBlock(
                    language = language,
                    code = codeLines.joinToString("\n"),
                    closed = closed,
                )
                continue
            }

            // 2. 水平分割线
            if (HR_REGEX.matches(line)) {
                blocks += AgentMarkdownBlock.HorizontalRule
                i += 1
                continue
            }

            // 3. 标题（H1..H4，更深层级归并到 H4）
            val headingMatch = HEADING_REGEX.matchEntire(line.trimStart())
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length.coerceIn(1, 4)
                val titleText = headingMatch.groupValues[2].trim().trimEnd('#').trim()
                if (titleText.isNotEmpty()) {
                    blocks += AgentMarkdownBlock.Heading(level = level, content = titleText)
                }
                i += 1
                continue
            }

            // 4. GFM 管道表格（当前行含 `|` 且下一行为合法分隔线）
            if (i + 1 < lines.size && isTableHeaderAndDivider(lines[i], lines[i + 1])) {
                val headers = splitTableCells(lines[i])
                val dividerCells = splitTableCells(lines[i + 1])
                val alignments = headers.indices.map { idx -> parseColumnAlign(dividerCells.getOrNull(idx)) }
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].isNotBlank() && '|' in lines[i]) {
                    val rawCells = splitTableCells(lines[i])
                    if (rawCells.isNotEmpty()) {
                        val padded = List(headers.size) { col -> rawCells.getOrNull(col).orEmpty() }
                        rows += padded
                    }
                    i += 1
                }
                blocks += AgentMarkdownBlock.Table(headers = headers, alignments = alignments, rows = rows)
                continue
            }

            // 5. 引用块（合并连续 `>` 行）
            if (line.trimStart().startsWith(">")) {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    quoteLines += lines[i].trimStart().removePrefix(">").removePrefix(" ")
                    i += 1
                }
                blocks += AgentMarkdownBlock.BlockQuote(content = quoteLines.joinToString("\n").trim())
                continue
            }

            // 6. 列表块（任务列表、无序列表、有序列表）
            val firstListItem = parseListItem(line)
            if (firstListItem != null) {
                val items = mutableListOf(firstListItem)
                i += 1
                while (i < lines.size) {
                    val nextLine = lines[i]
                    if (nextLine.isBlank()) break
                    val nextItem = parseListItem(nextLine)
                    if (nextItem != null) {
                        items += nextItem
                        i += 1
                    } else if (nextLine.startsWith("  ") && !FENCE_START_REGEX.matches(nextLine)) {
                        // 列表项续行自然拼回上一项
                        val last = items.removeAt(items.lastIndex)
                        items += last.copy(content = "${last.content}\n${nextLine.trim()}")
                        i += 1
                    } else {
                        break
                    }
                }
                blocks += AgentMarkdownBlock.ListBlock(items = items)
                continue
            }

            // 7. 普通段落（合并连续非特殊语法的文本行）
            val paraLines = mutableListOf(line)
            i += 1
            while (i < lines.size) {
                val next = lines[i]
                if (next.isBlank() ||
                    FENCE_START_REGEX.matches(next) ||
                    HR_REGEX.matches(next) ||
                    HEADING_REGEX.matches(next.trimStart()) ||
                    next.trimStart().startsWith(">") ||
                    parseListItem(next) != null ||
                    (i + 1 < lines.size && isTableHeaderAndDivider(next, lines[i + 1]))
                ) {
                    break
                }
                paraLines += next
                i += 1
            }
            blocks += AgentMarkdownBlock.Paragraph(content = paraLines.joinToString("\n"))
        }
        return blocks
    }

    /**
     * 解析单段普通文本中的行内 Markdown 样式，保留所有未闭合符号为原文本以兼容流式渲染。
     *
     * @param input 待解析的纯文本片段（应已与 `[1]` 笔记引用角标分片隔离）。
     * @return 有序行内片段列表。
     */
    fun parseInline(input: String): List<MarkdownInlinePart> {
        if (input.isEmpty()) return emptyList()
        val parts = mutableListOf<MarkdownInlinePart>()
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                parts += MarkdownInlinePart.Text(plain.toString())
                plain.setLength(0)
            }
        }

        var i = 0
        val n = input.length
        while (i < n) {
            val ch = input[i]
            // 转义字符
            if (ch == '\\' && i + 1 < n && input[i + 1] in "\\`*_{}[]()#+-.!~|") {
                plain.append(input[i + 1])
                i += 2
                continue
            }
            // 行内代码 `code`
            if (ch == '`') {
                val close = input.indexOf('`', i + 1)
                if (close > i + 1) {
                    flushPlain()
                    parts += MarkdownInlinePart.InlineCode(input.substring(i + 1, close))
                    i = close + 1
                    continue
                }
            }
            // Markdown 外链 [label](url)（仅匹配圆括号紧随方括号且 URL 合法安全协议，绝不误伤 [1] 笔记角标）
            if (ch == '[') {
                val closeBracket = input.indexOf(']', i + 1)
                if (closeBracket > i + 1 && closeBracket + 1 < n && input[closeBracket + 1] == '(') {
                    val closeParen = input.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket + 2) {
                        val label = input.substring(i + 1, closeBracket)
                        val url = input.substring(closeBracket + 2, closeParen).trim()
                        if (AgentWebToolCatalog.isSafeExternalWebUrl(url)) {
                            flushPlain()
                            parts += MarkdownInlinePart.Link(label = label, url = url)
                            i = closeParen + 1
                            continue
                        }
                    }
                }
            }
            // 粗斜体 ***text***
            if (input.startsWith("***", i)) {
                val close = input.indexOf("***", i + 3)
                if (close > i + 3) {
                    flushPlain()
                    parts += MarkdownInlinePart.BoldItalic(input.substring(i + 3, close))
                    i = close + 3
                    continue
                }
            }
            // 粗体 **text** 或 __text__
            if (input.startsWith("**", i) || input.startsWith("__", i)) {
                val delim = input.substring(i, i + 2)
                val close = input.indexOf(delim, i + 2)
                if (close > i + 2) {
                    flushPlain()
                    parts += MarkdownInlinePart.Bold(input.substring(i + 2, close))
                    i = close + 2
                    continue
                }
            }
            // 删除线 ~~text~~
            if (input.startsWith("~~", i)) {
                val close = input.indexOf("~~", i + 2)
                if (close > i + 2) {
                    flushPlain()
                    parts += MarkdownInlinePart.Strike(input.substring(i + 2, close))
                    i = close + 2
                    continue
                }
            }
            // 斜体 *text*（避开无闭合或左右空白的乘号）
            if (ch == '*' && i + 1 < n && !input[i + 1].isWhitespace()) {
                val close = findClosingSingleStar(input, i + 1)
                if (close > i + 1) {
                    flushPlain()
                    parts += MarkdownInlinePart.Italic(input.substring(i + 1, close))
                    i = close + 1
                    continue
                }
            }
            plain.append(ch)
            i += 1
        }
        flushPlain()
        return parts
    }

    /**
     * 尝试将单行解析为任务列表、无序列表或有序列表项。
     *
     * @param line 原始文本行。
     * @return 解析成功返回 [AgentMarkdownListItem]，否则返回空。
     */
    private fun parseListItem(line: String): AgentMarkdownListItem? {
        TASK_ITEM_REGEX.matchEntire(line)?.let { match ->
            val indent = (match.groupValues[1].length / 2).coerceIn(0, 4)
            val checked = match.groupValues[2].equals("x", ignoreCase = true)
            return AgentMarkdownListItem(
                marker = if (checked) "☑" else "☐",
                indentLevel = indent,
                checked = checked,
                content = match.groupValues[3],
            )
        }
        BULLET_ITEM_REGEX.matchEntire(line)?.let { match ->
            val indent = (match.groupValues[1].length / 2).coerceIn(0, 4)
            return AgentMarkdownListItem(
                marker = if (indent == 0) "•" else "◦",
                indentLevel = indent,
                checked = null,
                content = match.groupValues[2],
            )
        }
        ORDERED_ITEM_REGEX.matchEntire(line)?.let { match ->
            val indent = (match.groupValues[1].length / 2).coerceIn(0, 4)
            return AgentMarkdownListItem(
                marker = match.groupValues[2],
                indentLevel = indent,
                checked = null,
                content = match.groupValues[3],
            )
        }
        return null
    }

    /**
     * 判断连续两行是否构成合法 GFM 表格表头与对齐分隔行。
     *
     * @param headerLine 候选表头行。
     * @param dividerLine 候选分隔线行。
     * @return 符合 GFM 表格结构时返回真。
     */
    private fun isTableHeaderAndDivider(headerLine: String, dividerLine: String): Boolean {
        if ('|' !in headerLine || '|' !in dividerLine) return false
        val headers = splitTableCells(headerLine)
        val dividers = splitTableCells(dividerLine)
        if (headers.size < 2 || dividers.size < headers.size) return false
        return dividers.take(headers.size).all { cell -> TABLE_DIVIDER_CELL_REGEX.matches(cell) }
    }

    /**
     * 按非转义管道符切分单行 GFM 表格单元格。
     *
     * @param line 表格行文本。
     * @return 去首尾空白后的单元格文本列表。
     */
    private fun splitTableCells(line: String): List<String> {
        var trimmed = line.trim()
        if (trimmed.startsWith("|")) trimmed = trimmed.substring(1)
        if (trimmed.endsWith("|") && !trimmed.endsWith("\\|")) trimmed = trimmed.dropLast(1)
        val cells = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < trimmed.length) {
            if (trimmed[i] == '\\' && i + 1 < trimmed.length && trimmed[i + 1] == '|') {
                sb.append('|')
                i += 2
            } else if (trimmed[i] == '|') {
                cells += sb.toString().trim()
                sb.setLength(0)
                i += 1
            } else {
                sb.append(trimmed[i])
                i += 1
            }
        }
        cells += sb.toString().trim()
        return cells
    }

    /**
     * 解析 GFM 对齐单元（`:---:` / `---:` / `:---`）。
     *
     * @param cell 分隔线单元格文本。
     * @return 对应的列对齐方式。
     */
    private fun parseColumnAlign(cell: String?): MarkdownTableAlign {
        val trimmed = cell?.trim().orEmpty()
        val left = trimmed.startsWith(":")
        val right = trimmed.endsWith(":")
        return when {
            left && right -> MarkdownTableAlign.CENTER
            right -> MarkdownTableAlign.RIGHT
            else -> MarkdownTableAlign.LEFT
        }
    }

    /**
     * 查找单个斜体结束 `*`（跳过 `**` 双星号且不以空白紧前结尾）。
     *
     * @param input 源文本。
     * @param startIndex 起始查找索引。
     * @return 找到的闭合位置；未找到返回 `-1`。
     */
    private fun findClosingSingleStar(input: String, startIndex: Int): Int {
        var idx = startIndex
        while (idx < input.length) {
            if (input[idx] == '*') {
                val prevIsStar = idx > 0 && input[idx - 1] == '*'
                val nextIsStar = idx + 1 < input.length && input[idx + 1] == '*'
                if (!prevIsStar && !nextIsStar && !input[idx - 1].isWhitespace()) {
                    return idx
                }
            }
            idx += 1
        }
        return -1
    }
}

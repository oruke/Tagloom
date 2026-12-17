package com.oruke.tagloom.core.diagram

/**
 * 专职解析 Mermaid `flowchart` 与 `graph` 语法的纯 Kotlin 解析器。
 *
 * 支持单行链式边（`A --> B --> C`）、七种常用节点形状、带引号标签、
 * `-->|label|` 与 `-- label -->` 双标签写法，以及 `subgraph ... end` 分组。
 */
internal object MermaidFlowParser {
    /**
     * 解析去掉首行声明后的流程图主体。
     *
     * @param headerLine 首行（如 `flowchart TD` 或 `graph LR`）。
     * @param bodyLines 含原始 1-based 行号的剩余源码行。
     * @return 解析结果或精准行号错误。
     */
    fun parse(
        headerLine: String,
        bodyLines: List<Pair<Int, String>>,
    ): MermaidParseResult {
        val direction = parseDirection(headerLine)
        val nodes = linkedMapOf<String, FlowNode>()
        val edges = mutableListOf<FlowEdge>()
        val subgraphs = mutableListOf<MutableSubgraph>()
        val subgraphStack = ArrayDeque<MutableSubgraph>()

        for ((lineNo, rawLine) in bodyLines) {
            val line = stripInlineComment(rawLine).trim()
            if (line.isEmpty() || isDirectiveLine(line)) continue

            if (line.equals("end", ignoreCase = true)) {
                if (subgraphStack.isNotEmpty()) {
                    subgraphStack.removeLast()
                }
                continue
            }

            if (line.startsWith("subgraph ", ignoreCase = true) || line.equals("subgraph", ignoreCase = true)) {
                val (subId, subTitle) = parseSubgraphHeader(line, subgraphs.size + 1)
                val group = MutableSubgraph(id = subId, title = subTitle)
                subgraphs += group
                subgraphStack.addLast(group)
                continue
            }

            // 忽略样式辅助指令，避免因 classDef / style / linkStyle / click 导致整图降级。
            if (isStylingStatement(line)) continue

            val statements = line.split(';').map(String::trim).filter(String::isNotEmpty)
            for (stmt in statements) {
                val parsed = parseEdgeChainOrNode(
                    statement = stmt,
                    currentSubgraph = subgraphStack.lastOrNull(),
                    nodes = nodes,
                    edges = edges,
                )
                if (!parsed) {
                    return MermaidParseResult(
                        errorLine = lineNo,
                        errorMessage = "第 $lineNo 行流程图语法无法解析：$stmt",
                    )
                }
            }
        }

        if (nodes.isEmpty()) {
            return MermaidParseResult(
                errorLine = bodyLines.firstOrNull()?.first ?: 1,
                errorMessage = "流程图未包含任何有效节点",
            )
        }
        return MermaidParseResult(
            diagram = MermaidFlowchart(
                direction = direction,
                nodes = nodes.values.toList(),
                edges = edges,
                subgraphs = subgraphs.map { group ->
                    FlowSubgraph(
                        id = group.id,
                        title = group.title,
                        nodeIds = group.nodeIds.distinct(),
                    )
                },
            ),
        )
    }

    /**
     * 解析单条节点声明或链式边语句（支持 `A & B --> C` 与 `A --> B --> C`）。
     *
     * @param statement 单条流程图语句。
     * @param currentSubgraph 当前嵌套子图；顶层为空。
     * @param nodes 节点注册表。
     * @param edges 边输出列表。
     * @return 成功解析时返回 `true`。
     */
    private fun parseEdgeChainOrNode(
        statement: String,
        currentSubgraph: MutableSubgraph?,
        nodes: LinkedHashMap<String, FlowNode>,
        edges: MutableList<FlowEdge>,
    ): Boolean {
        val tokens = tokenizeChain(statement) ?: return false
        if (tokens.isEmpty()) return false
        if (tokens.size == 1) {
            val single = tokens.first() as? ChainToken.NodeGroup ?: return false
            single.specs.forEach { spec -> registerNode(spec, currentSubgraph, nodes) }
            return true
        }
        var index = 0
        var leftGroup = (tokens[index] as? ChainToken.NodeGroup) ?: return false
        leftGroup.specs.forEach { spec -> registerNode(spec, currentSubgraph, nodes) }
        index += 1

        while (index < tokens.size) {
            val edgeToken = tokens.getOrNull(index) as? ChainToken.Edge ?: return false
            val rightGroup = tokens.getOrNull(index + 1) as? ChainToken.NodeGroup ?: return false
            rightGroup.specs.forEach { spec -> registerNode(spec, currentSubgraph, nodes) }
            for (from in leftGroup.specs) {
                for (to in rightGroup.specs) {
                    edges += FlowEdge(
                        fromId = from.id,
                        toId = to.id,
                        style = edgeToken.style,
                        label = edgeToken.label,
                    )
                }
            }
            leftGroup = rightGroup
            index += 2
        }
        return true
    }

    /**
     * 按括号与引号深度安全拆分一条链式流程图语句为「节点组 / 边 / 节点组」序列。
     *
     * @param statement 单条流程图语句。
     * @return 拆分后的 token 序列；遇到无法识别片段时返回 null。
     */
    private fun tokenizeChain(statement: String): List<ChainToken>? {
        val result = mutableListOf<ChainToken>()
        var cursor = 0
        val len = statement.length

        while (cursor < len) {
            while (cursor < len && statement[cursor].isWhitespace()) cursor += 1
            if (cursor >= len) break

            val edgeMatch = matchEdgeAt(statement, cursor)
            if (edgeMatch != null) {
                result += ChainToken.Edge(edgeMatch.style, edgeMatch.label)
                cursor = edgeMatch.nextIndex
                continue
            }

            // 读取直到下一条顶层边运算符为止的节点组（可含 `&` 并列节点）。
            val nodeStart = cursor
            var inQuote = false
            var depthBracket = 0
            var depthParen = 0
            var depthBrace = 0
            while (cursor < len) {
                val ch = statement[cursor]
                if (ch == '"' && (cursor == 0 || statement[cursor - 1] != '\\')) {
                    inQuote = !inQuote
                    cursor += 1
                    continue
                }
                if (!inQuote) {
                    when (ch) {
                        '[' -> depthBracket += 1
                        ']' -> depthBracket = (depthBracket - 1).coerceAtLeast(0)
                        '(' -> depthParen += 1
                        ')' -> depthParen = (depthParen - 1).coerceAtLeast(0)
                        '{' -> depthBrace += 1
                        '}' -> depthBrace = (depthBrace - 1).coerceAtLeast(0)
                    }
                    if (depthBracket == 0 && depthParen == 0 && depthBrace == 0 && cursor > nodeStart) {
                        if (matchEdgeAt(statement, cursor) != null) break
                    }
                }
                cursor += 1
            }

            val rawNodeGroup = statement.substring(nodeStart, cursor).trim()
            if (rawNodeGroup.isEmpty()) return null
            val specs = splitTopLevelAmpersand(rawNodeGroup).mapNotNull(::parseNodeSpec)
            if (specs.isEmpty()) return null
            result += ChainToken.NodeGroup(specs)
        }
        return result
    }

    /**
     * 在指定偏移尝试匹配 Mermaid 流程图连线运算符与可选标签（支持 `-->|label|` 与 `-- label -->`）。
     *
     * @param text 语句文本。
     * @param index 当前扫描下标。
     * @return 命中时返回边匹配结果，否则返回 null。
     */
    private fun matchEdgeAt(text: String, index: Int): EdgeMatch? {
        val slice = text.substring(index)

        // 先匹配中置文字边：`-- label -->` / `-. label .->` / `== label ==>`
        val inlineText = INLINE_LABELED_EDGE.find(slice)
        if (inlineText != null && inlineText.range.first == 0) {
            val prefix = inlineText.groupValues[1]
            val label = cleanLabel(inlineText.groupValues[2])
            val suffix = inlineText.groupValues[3]
            val style = when {
                prefix.startsWith("==") || suffix.contains("==") -> FlowEdgeStyle.THICK_ARROW
                prefix.startsWith("-.") || suffix.contains(".-") -> FlowEdgeStyle.DOTTED_ARROW
                suffix.endsWith(">") -> FlowEdgeStyle.SOLID_ARROW
                else -> FlowEdgeStyle.OPEN_LINE
            }
            return EdgeMatch(style, label, index + inlineText.range.last + 1)
        }

        // 再匹配常规运算符加可选 `|label|`
        val simple = SIMPLE_EDGE.find(slice) ?: return null
        if (simple.range.first != 0) return null
        val op = simple.groupValues[1]
        val style = when {
            op.startsWith("<") && op.endsWith(">") -> FlowEdgeStyle.BIDIRECTIONAL_ARROW
            op.contains("=") && op.endsWith(">") -> FlowEdgeStyle.THICK_ARROW
            op.contains(".") && op.endsWith(">") -> FlowEdgeStyle.DOTTED_ARROW
            op.endsWith(">") -> FlowEdgeStyle.SOLID_ARROW
            else -> FlowEdgeStyle.OPEN_LINE
        }
        var nextIndex = index + simple.range.last + 1
        var label: String? = null
        val afterOp = text.substring(nextIndex).trimStart()
        val skippedSpaces = text.length - nextIndex - afterOp.length
        if (afterOp.startsWith("|")) {
            val closingPipe = afterOp.indexOf('|', startIndex = 1)
            if (closingPipe > 1) {
                label = cleanLabel(afterOp.substring(1, closingPipe))
                nextIndex += skippedSpaces + closingPipe + 1
            }
        }
        return EdgeMatch(style, label, nextIndex)
    }

    /**
     * 解析单个节点声明（如 `A[开始]`、`B{是否有效?}`、`C((结束))`、`db[(数据库)]`、`plainId`）。
     *
     * @param raw 单个节点文本。
     * @return 解析出的节点规格；非法时返回 null。
     */
    private fun parseNodeSpec(raw: String): NodeSpec? {
        val trimmed = raw.trim().substringBefore(":::") // 剥离 `:::className` 后缀
        if (trimmed.isEmpty()) return null
        val idEnd = trimmed.indexOfFirst { ch -> ch == '[' || ch == '(' || ch == '{' }
        if (idEnd < 0) {
            val cleanId = trimmed.trim()
            if (!VALID_ID.matches(cleanId)) return null
            return NodeSpec(id = cleanId, label = cleanId, shape = FlowNodeShape.RECT, explicitShape = false)
        }
        val id = trimmed.substring(0, idEnd).trim()
        if (!VALID_ID.matches(id)) return null
        val shapeBody = trimmed.substring(idEnd).trim()
        val (shape, rawLabel) = when {
            shapeBody.startsWith("([") && shapeBody.endsWith("])") && shapeBody.length >= 4 ->
                FlowNodeShape.STADIUM to shapeBody.substring(2, shapeBody.length - 2)
            shapeBody.startsWith("[(") && shapeBody.endsWith(")]") && shapeBody.length >= 4 ->
                FlowNodeShape.CYLINDER to shapeBody.substring(2, shapeBody.length - 2)
            shapeBody.startsWith("((") && shapeBody.endsWith("))") && shapeBody.length >= 4 ->
                FlowNodeShape.CIRCLE to shapeBody.substring(2, shapeBody.length - 2)
            shapeBody.startsWith("{{") && shapeBody.endsWith("}}") && shapeBody.length >= 4 ->
                FlowNodeShape.HEXAGON to shapeBody.substring(2, shapeBody.length - 2)
            shapeBody.startsWith("[") && shapeBody.endsWith("]") && shapeBody.length >= 2 ->
                FlowNodeShape.RECT to shapeBody.substring(1, shapeBody.length - 1)
            shapeBody.startsWith("(") && shapeBody.endsWith(")") && shapeBody.length >= 2 ->
                FlowNodeShape.ROUNDED to shapeBody.substring(1, shapeBody.length - 1)
            shapeBody.startsWith("{") && shapeBody.endsWith("}") && shapeBody.length >= 2 ->
                FlowNodeShape.DIAMOND to shapeBody.substring(1, shapeBody.length - 1)
            else -> return null
        }
        return NodeSpec(
            id = id,
            label = cleanLabel(rawLabel).ifEmpty { id },
            shape = shape,
            explicitShape = true,
        )
    }

    /**
     * 将节点规格合并入注册表：已存在且后续仅以裸 ID 引用时保留首次显式形状与文案。
     *
     * @param spec 节点规格。
     * @param currentSubgraph 当前所在子图。
     * @param nodes 节点注册表。
     */
    private fun registerNode(
        spec: NodeSpec,
        currentSubgraph: MutableSubgraph?,
        nodes: LinkedHashMap<String, FlowNode>,
    ) {
        val existing = nodes[spec.id]
        val subgraphId = existing?.subgraphId ?: currentSubgraph?.id
        if (existing == null) {
            nodes[spec.id] = FlowNode(
                id = spec.id,
                label = spec.label,
                shape = spec.shape,
                subgraphId = subgraphId,
            )
        } else if (spec.explicitShape) {
            nodes[spec.id] = existing.copy(
                label = spec.label,
                shape = spec.shape,
                subgraphId = subgraphId,
            )
        }
        currentSubgraph?.nodeIds?.add(spec.id)
    }

    /**
     * 拆分顶层 `&` 并列节点列表，不误切括号或引号内的 `&`。
     *
     * @param text 节点组文本。
     * @return 拆分后的单节点文本列表。
     */
    private fun splitTopLevelAmpersand(text: String): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        var inQuote = false
        var depth = 0
        text.forEachIndexed { idx, ch ->
            when {
                ch == '"' -> inQuote = !inQuote
                !inQuote && ch in "[({" -> depth += 1
                !inQuote && ch in "])}" -> depth = (depth - 1).coerceAtLeast(0)
                !inQuote && depth == 0 && ch == '&' -> {
                    parts += text.substring(start, idx).trim()
                    start = idx + 1
                }
            }
        }
        parts += text.substring(start).trim()
        return parts.filter(String::isNotEmpty)
    }

    /**
     * 从首行提取流程图布局方向，缺省为 `TOP_DOWN`。
     *
     * @param headerLine 流程图首行。
     * @return 布局方向枚举。
     */
    private fun parseDirection(headerLine: String): FlowDirection {
        val token = headerLine.trim().split(Regex("\\s+")).getOrNull(1)?.uppercase()
        return when (token) {
            "LR" -> FlowDirection.LEFT_RIGHT
            "RL" -> FlowDirection.RIGHT_LEFT
            "BT" -> FlowDirection.BOTTOM_TOP
            else -> FlowDirection.TOP_DOWN
        }
    }

    /**
     * 解析 `subgraph id [Title]` 或 `subgraph Title` 声明。
     *
     * @param line 子图声明行。
     * @param fallbackIndex 缺省子图序号。
     * @return `(subId, title)`。
     */
    private fun parseSubgraphHeader(line: String, fallbackIndex: Int): Pair<String, String> {
        val rest = line.removePrefix("subgraph").removePrefix("SUBGRAPH").trim()
        if (rest.isEmpty()) return "subgraph_$fallbackIndex" to "分组 $fallbackIndex"
        val bracketStart = rest.indexOf('[')
        if (bracketStart > 0 && rest.endsWith(']')) {
            val id = rest.substring(0, bracketStart).trim()
            val title = cleanLabel(rest.substring(bracketStart + 1, rest.length - 1))
            return id to title.ifEmpty { id }
        }
        val clean = cleanLabel(rest)
        return "subgraph_$fallbackIndex" to clean
    }

    /**
     * 清理节点或连线标签外侧双引号与 `<br/>` 换行标记。
     *
     * @param raw 原始标签文本。
     * @return 规范化后的多行纯文本标签。
     */
    private fun cleanLabel(raw: String): String = raw
        .trim()
        .removeSurrounding("\"")
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .trim()

    /**
     * 去除行尾 `%%` 注释（保留引号内部内容）。
     *
     * @param line 单行源码。
     * @return 去除注释后的文本。
     */
    private fun stripInlineComment(line: String): String {
        val idx = line.indexOf("%%")
        return if (idx >= 0) line.substring(0, idx) else line
    }

    /**
     * 判断是否为流程图辅助方向或样式指令。
     *
     * @param line 已裁剪的源码行。
     * @return 需要静默忽略时返回 `true`。
     */
    private fun isStylingStatement(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("classdef ") ||
            lower.startsWith("class ") ||
            lower.startsWith("style ") ||
            lower.startsWith("linkstyle ") ||
            lower.startsWith("click ") ||
            lower.startsWith("direction ")
    }

    /**
     * 判断是否为 Mermaid 初始化配置行。
     *
     * @param line 已裁剪行。
     * @return 为配置指令时返回 `true`。
     */
    private fun isDirectiveLine(line: String): Boolean = line.startsWith("%%{")

    /** 内部链式 token 抽象。 */
    private sealed interface ChainToken {
        /** 节点组 token。 */
        data class NodeGroup(
            /** 该位置的全部并列节点规格。 */
            val specs: List<NodeSpec>,
        ) : ChainToken

        /** 连线 token。 */
        data class Edge(
            /** 连线样式。 */
            val style: FlowEdgeStyle,
            /** 可选连线标签。 */
            val label: String?,
        ) : ChainToken
    }

    /** 解析阶段的单个节点规格。 */
    private data class NodeSpec(
        /** 节点 ID。 */
        val id: String,
        /** 节点展示文案。 */
        val label: String,
        /** 节点形状。 */
        val shape: FlowNodeShape,
        /** 本次出现是否带有显式形状括号。 */
        val explicitShape: Boolean,
    )

    /** 单次边运算符匹配结果。 */
    private data class EdgeMatch(
        /** 连线样式。 */
        val style: FlowEdgeStyle,
        /** 可选标签。 */
        val label: String?,
        /** 匹配结束后的下一字符索引。 */
        val nextIndex: Int,
    )

    /** 可变子图构建缓冲。 */
    private class MutableSubgraph(
        /** 子图 ID。 */
        val id: String,
        /** 子图标题。 */
        val title: String,
        /** 归属该子图的节点 ID 列表。 */
        val nodeIds: MutableList<String> = mutableListOf(),
    )

    /** 合法流程图节点 ID（支持字母、数字、下划线、连字符与中文）。 */
    private val VALID_ID: Regex = Regex("^[\\p{L}\\p{N}_.-]+$")

    /** 中置标签连线正则：`-- text -->` / `-. text .->` / `== text ==>`。 */
    private val INLINE_LABELED_EDGE: Regex = Regex("^(==|--|-\\.)\\s+([^\\n]+?)\\s+(==>|\\.->|-->|---|===|-\\.-)")

    /** 常规连线运算符正则。 */
    private val SIMPLE_EDGE: Regex = Regex("^(<-->|<==>|<-\\.->|==+>|-{1,3}\\.-+>|-{2,}>|==+|--+|-\\.-)")
}

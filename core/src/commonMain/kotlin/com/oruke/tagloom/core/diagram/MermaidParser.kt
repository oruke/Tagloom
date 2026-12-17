package com.oruke.tagloom.core.diagram

/**
 * Tagloom 纯 KMP Mermaid 统一解析入口。
 *
 * 覆盖七大高频技术图种：`flowchart`/`graph`、`sequenceDiagram`、`stateDiagram-v2`、
 * `classDiagram`、`erDiagram`、`pie`、`mindmap`；对未知图种或非法语法返回精确定位错误以便 UI 优雅降级源码。
 */
object MermaidParser {
    /**
     * 解析 Mermaid 源码文本为结构化 [MermaidDiagram]。
     *
     * @param source 原始 Mermaid 源码文本。
     * @return 解析结果；成功时携带图表 AST，失败时携带行号与说明。
     */
    fun parse(source: String): MermaidParseResult {
        val rawLines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val indexed = rawLines.mapIndexed { idx, line -> (idx + 1) to line }
        val nonEmpty = indexed.dropWhile { (_, line) ->
            val t = line.trim()
            t.isEmpty() || t.startsWith("%%")
        }
        if (nonEmpty.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "Mermaid 源码为空")
        }

        val (headerLineNo, headerRaw) = nonEmpty.first()
        val header = headerRaw.trim()
        val body = nonEmpty.drop(1)
        val firstWord = header.split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()

        return when {
            firstWord == "flowchart" || firstWord == "graph" -> MermaidFlowParser.parse(header, body)
            firstWord == "sequencediagram" -> parseSequence(body)
            firstWord == "statediagram" || firstWord == "statediagram-v2" -> parseState(body)
            firstWord == "classdiagram" -> parseClass(body)
            firstWord == "erdiagram" -> parseEr(body)
            firstWord == "pie" -> parsePie(header, body)
            firstWord == "mindmap" -> parseMindmap(body)
            else -> MermaidParseResult(
                errorLine = headerLineNo,
                errorMessage = "当前离线引擎暂不支持 Mermaid 图种「$firstWord」，已切换源码视图",
            )
        }
    }

    /**
     * 解析 `sequenceDiagram` 时序图。
     *
     * @param bodyLines 去除首行后的源码行。
     * @return 解析结果。
     */
    private fun parseSequence(bodyLines: List<Pair<Int, String>>): MermaidParseResult {
        val participants = linkedMapOf<String, SequenceParticipant>()
        val events = mutableListOf<SequenceEvent>()

        fun ensureParticipant(id: String, label: String = id, isActor: Boolean = false) {
            val cleanId = id.trim()
            if (cleanId.isEmpty()) return
            val existing = participants[cleanId]
            if (existing == null) {
                participants[cleanId] = SequenceParticipant(cleanId, label.trim().ifEmpty { cleanId }, isActor)
            } else if (label.trim().isNotEmpty() && label.trim() != cleanId) {
                participants[cleanId] = existing.copy(label = label.trim(), isActor = existing.isActor || isActor)
            }
        }

        for ((_, raw) in bodyLines) {
            val line = raw.substringBefore("%%").trim()
            if (line.isEmpty() || line.startsWith("autonumber", ignoreCase = true)) continue

            val decl = SEQ_PARTICIPANT.matchEntire(line)
            if (decl != null) {
                val isActor = decl.groupValues[1].equals("actor", ignoreCase = true)
                val id = decl.groupValues[2].trim()
                val alias = decl.groupValues[3].trim().ifEmpty { id }
                ensureParticipant(id, alias, isActor)
                continue
            }

            if (line.equals("end", ignoreCase = true)) {
                events += SequenceGroupEnd
                continue
            }

            val group = SEQ_GROUP.matchEntire(line)
            if (group != null) {
                events += SequenceGroupStart(
                    kind = group.groupValues[1].lowercase(),
                    label = group.groupValues[2].trim(),
                )
                continue
            }

            val note = SEQ_NOTE.matchEntire(line)
            if (note != null) {
                val targets = note.groupValues[2].split(',').map(String::trim).filter(String::isNotEmpty)
                targets.forEach { target -> ensureParticipant(target) }
                events += SequenceNote(participantIds = targets, text = note.groupValues[3].trim())
                continue
            }

            val msg = SEQ_MESSAGE.matchEntire(line)
            if (msg != null) {
                val from = msg.groupValues[1].trim()
                val arrow = msg.groupValues[2]
                val to = msg.groupValues[3].trim().removePrefix("+").removePrefix("-")
                val label = msg.groupValues[4].trim()
                ensureParticipant(from)
                ensureParticipant(to)
                events += SequenceMessage(
                    fromId = from,
                    toId = to,
                    label = label,
                    dashed = arrow.startsWith("--"),
                    hasArrow = arrow.endsWith(">") || arrow.endsWith(")"),
                )
            }
        }

        if (participants.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "时序图未包含任何参与者或消息")
        }
        return MermaidParseResult(
            diagram = MermaidSequenceDiagram(
                participants = participants.values.toList(),
                events = events,
            ),
        )
    }

    /**
     * 解析 `stateDiagram` / `stateDiagram-v2` 状态图。
     *
     * @param bodyLines 去除首行后的源码行。
     * @return 解析结果。
     */
    private fun parseState(bodyLines: List<Pair<Int, String>>): MermaidParseResult {
        val states = linkedMapOf<String, StateNode>()
        val transitions = mutableListOf<StateTransition>()

        fun ensureState(rawId: String, isTarget: Boolean): String {
            val trimmed = rawId.trim()
            if (trimmed == "[*]") {
                val id = if (isTarget) "__end__" else "__start__"
                states.putIfAbsent(
                    id,
                    StateNode(
                        id = id,
                        label = if (isTarget) "结束" else "开始",
                        isStart = !isTarget,
                        isEnd = isTarget,
                    ),
                )
                return id
            }
            states.putIfAbsent(trimmed, StateNode(id = trimmed, label = trimmed))
            return trimmed
        }

        for ((_, raw) in bodyLines) {
            val line = raw.substringBefore("%%").trim()
            if (line.isEmpty() || line.startsWith("direction ", ignoreCase = true)) continue

            val alias = STATE_ALIAS.matchEntire(line)
            if (alias != null) {
                val desc = alias.groupValues[1].trim()
                val id = alias.groupValues[2].trim()
                states[id] = StateNode(id = id, label = desc.ifEmpty { id })
                continue
            }

            val trans = STATE_TRANSITION.matchEntire(line)
            if (trans != null) {
                val fromId = ensureState(trans.groupValues[1], isTarget = false)
                val toId = ensureState(trans.groupValues[2], isTarget = true)
                val label = trans.groupValues[3].trim().ifEmpty { null }
                transitions += StateTransition(fromId, toId, label)
                continue
            }

            val descLine = STATE_DESC.matchEntire(line)
            if (descLine != null) {
                val id = descLine.groupValues[1].trim()
                val label = descLine.groupValues[2].trim()
                states[id] = StateNode(id = id, label = label.ifEmpty { id })
            }
        }

        if (states.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "状态图未包含任何有效状态")
        }
        return MermaidParseResult(
            diagram = MermaidStateDiagram(
                states = states.values.toList(),
                transitions = transitions,
            ),
        )
    }

    /**
     * 解析 `classDiagram` 类图。
     *
     * @param bodyLines 去除首行后的源码行。
     * @return 解析结果。
     */
    private fun parseClass(bodyLines: List<Pair<Int, String>>): MermaidParseResult {
        val classes = linkedMapOf<String, MutableClassNode>()
        val relations = mutableListOf<ClassRelation>()
        var openClass: MutableClassNode? = null

        fun ensureClass(name: String): MutableClassNode =
            classes.getOrPut(name.trim()) { MutableClassNode(name.trim()) }

        for ((_, raw) in bodyLines) {
            val line = raw.substringBefore("%%").trim()
            if (line.isEmpty() || line.startsWith("direction ", ignoreCase = true)) continue

            if (openClass != null) {
                if (line == "}") {
                    openClass = null
                } else if (line.startsWith("<<") && line.endsWith(">>")) {
                    openClass.stereotype = line
                } else if (line.contains('(')) {
                    openClass.methods += line
                } else {
                    openClass.fields += line
                }
                continue
            }

            val classOpen = CLASS_BLOCK_START.matchEntire(line)
            if (classOpen != null) {
                val node = ensureClass(classOpen.groupValues[1])
                if (line.endsWith("{")) {
                    openClass = node
                }
                continue
            }

            val rel = CLASS_RELATION.matchEntire(line)
            if (rel != null) {
                val from = rel.groupValues[1].trim()
                val symbol = rel.groupValues[2].trim()
                val to = rel.groupValues[3].trim()
                val label = rel.groupValues[4].trim().ifEmpty { null }
                ensureClass(from)
                ensureClass(to)
                relations += ClassRelation(from, to, symbol, label)
                continue
            }

            val member = CLASS_INLINE_MEMBER.matchEntire(line)
            if (member != null) {
                val node = ensureClass(member.groupValues[1])
                val content = member.groupValues[2].trim()
                if (content.startsWith("<<") && content.endsWith(">>")) {
                    node.stereotype = content
                } else if (content.contains('(')) {
                    node.methods += content
                } else {
                    node.fields += content
                }
            }
        }

        if (classes.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "类图未包含任何有效类定义")
        }
        return MermaidParseResult(
            diagram = MermaidClassDiagram(
                classes = classes.values.map { node ->
                    ClassNode(node.name, node.stereotype, node.fields.toList(), node.methods.toList())
                },
                relations = relations,
            ),
        )
    }

    /**
     * 解析 `erDiagram` 实体关系图。
     *
     * @param bodyLines 去除首行后的源码行。
     * @return 解析结果。
     */
    private fun parseEr(bodyLines: List<Pair<Int, String>>): MermaidParseResult {
        val entities = linkedMapOf<String, MutableList<String>>()
        val relations = mutableListOf<ErRelation>()
        var openEntity: String? = null

        for ((_, raw) in bodyLines) {
            val line = raw.substringBefore("%%").trim()
            if (line.isEmpty()) continue

            if (openEntity != null) {
                if (line == "}") {
                    openEntity = null
                } else {
                    entities.getOrPut(openEntity) { mutableListOf() } += line
                }
                continue
            }

            val entityOpen = ER_ENTITY_OPEN.matchEntire(line)
            if (entityOpen != null) {
                val name = entityOpen.groupValues[1].trim()
                entities.getOrPut(name) { mutableListOf() }
                openEntity = name
                continue
            }

            val rel = ER_RELATION.matchEntire(line)
            if (rel != null) {
                val leftEntity = rel.groupValues[1].trim()
                val leftCard = rel.groupValues[2].trim()
                val connector = rel.groupValues[3].trim()
                val rightCard = rel.groupValues[4].trim()
                val rightEntity = rel.groupValues[5].trim()
                val label = rel.groupValues[6].trim().removeSurrounding("\"").ifEmpty { null }
                entities.getOrPut(leftEntity) { mutableListOf() }
                entities.getOrPut(rightEntity) { mutableListOf() }
                relations += ErRelation(
                    fromEntity = leftEntity,
                    toEntity = rightEntity,
                    leftCardinality = leftCard,
                    rightCardinality = rightCard,
                    dashed = connector == "..",
                    label = label,
                )
            }
        }

        if (entities.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "ER 图未包含任何实体定义")
        }
        return MermaidParseResult(
            diagram = MermaidErDiagram(
                entities = entities.map { (name, attrs) -> ErEntity(name, attrs.toList()) },
                relations = relations,
            ),
        )
    }

    /**
     * 解析 `pie` 饼图。
     *
     * @param header 首行声明（可能包含 `showData` 或 `title ...`）。
     * @param bodyLines 剩余源码行。
     * @return 解析结果。
     */
    private fun parsePie(header: String, bodyLines: List<Pair<Int, String>>): MermaidParseResult {
        val showData = header.contains("showData", ignoreCase = true)
        var title = PIE_INLINE_TITLE.find(header)?.groupValues?.get(1)?.trim()
        val slices = mutableListOf<PieSlice>()

        for ((lineNo, raw) in bodyLines) {
            val line = raw.substringBefore("%%").trim()
            if (line.isEmpty()) continue
            if (line.startsWith("title ", ignoreCase = true)) {
                title = line.substring(6).trim()
                continue
            }
            val slice = PIE_SLICE.matchEntire(line)
            if (slice != null) {
                val label = slice.groupValues[1].trim()
                val value = slice.groupValues[2].trim().toDoubleOrNull()
                if (value == null || !value.isFinite() || value < 0.0) {
                    return MermaidParseResult(errorLine = lineNo, errorMessage = "第 $lineNo 行饼图数值无效：$line")
                }
                slices += PieSlice(label = label, value = value)
            }
        }

        if (slices.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "饼图未包含任何数据切片")
        }
        return MermaidParseResult(
            diagram = MermaidPieChart(title = title, showData = showData, slices = slices),
        )
    }

    /**
     * 按缩进层级解析 `mindmap` 思维导图。
     *
     * @param bodyLines 去除首行后的源码行。
     * @return 解析结果。
     */
    private fun parseMindmap(bodyLines: List<Pair<Int, String>>): MermaidParseResult {
        val items = bodyLines.mapNotNull { (_, raw) ->
            val cleaned = raw.substringBefore("%%")
            if (cleaned.isBlank()) return@mapNotNull null
            val indent = cleaned.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4 else 1 }
            val (label, shape) = parseMindmapLabel(cleaned.trim())
            MindmapLine(indent = indent, node = MutableMindmapNode(label = label, shape = shape))
        }
        if (items.isEmpty()) {
            return MermaidParseResult(errorLine = 1, errorMessage = "思维导图未包含根节点")
        }
        val stack = ArrayDeque<MindmapLine>()
        val root = items.first()
        stack.addLast(root)
        items.drop(1).forEach { entry ->
            while (stack.size > 1 && stack.last().indent >= entry.indent) {
                stack.removeLast()
            }
            stack.last().node.children += entry.node
            stack.addLast(entry)
        }
        return MermaidParseResult(diagram = MermaidMindmap(root = root.node.freeze()))
    }

    /**
     * 剥离思维导图节点的可选形状括号（如 `root((主题))`、`[矩形]`、`(圆角)`）。
     *
     * @param raw 单行裁剪文本。
     * @return `(label, shape)`。
     */
    private fun parseMindmapLabel(raw: String): Pair<String, FlowNodeShape> {
        val startIdx = raw.indexOfFirst { it == '(' || it == '[' || it == '{' }
        val candidate = if (startIdx > 0) raw.substring(startIdx) else raw
        return when {
            candidate.startsWith("((") && candidate.endsWith("))") && candidate.length >= 4 ->
                candidate.substring(2, candidate.length - 2).trim() to FlowNodeShape.CIRCLE
            candidate.startsWith("{{") && candidate.endsWith("}}") && candidate.length >= 4 ->
                candidate.substring(2, candidate.length - 2).trim() to FlowNodeShape.HEXAGON
            candidate.startsWith("[") && candidate.endsWith("]") && candidate.length >= 2 ->
                candidate.substring(1, candidate.length - 1).trim() to FlowNodeShape.RECT
            candidate.startsWith("(") && candidate.endsWith(")") && candidate.length >= 2 ->
                candidate.substring(1, candidate.length - 1).trim() to FlowNodeShape.ROUNDED
            else -> raw.trim() to FlowNodeShape.ROUNDED
        }
    }

    /** 可变类节点构建缓冲。 */
    private class MutableClassNode(
        /** 类名。 */
        val name: String,
        /** 构造型。 */
        var stereotype: String? = null,
        /** 属性列表。 */
        val fields: MutableList<String> = mutableListOf(),
        /** 方法列表。 */
        val methods: MutableList<String> = mutableListOf(),
    )

    /** 可变思维导图节点构建缓冲。 */
    private class MutableMindmapNode(
        /** 节点文案。 */
        val label: String,
        /** 节点形状。 */
        val shape: FlowNodeShape,
        /** 子节点列表。 */
        val children: MutableList<MutableMindmapNode> = mutableListOf(),
    ) {
        /** 冻结为不可变 [MindmapNode]。 */
        fun freeze(): MindmapNode = MindmapNode(
            label = label,
            shape = shape,
            children = children.map(MutableMindmapNode::freeze),
        )
    }

    /** 携带缩进深度的思维导图解析行。 */
    private data class MindmapLine(
        /** 缩进空格数。 */
        val indent: Int,
        /** 节点缓冲。 */
        val node: MutableMindmapNode,
    )

    private val SEQ_PARTICIPANT: Regex = Regex("^(participant|actor)\\s+([^\\s]+)(?:\\s+as\\s+(.+))?$", RegexOption.IGNORE_CASE)
    private val SEQ_GROUP: Regex = Regex("^(alt|else|opt|loop|par|and|critical|break)\\b(.*)$", RegexOption.IGNORE_CASE)
    private val SEQ_NOTE: Regex = Regex("^Note\\s+(left of|right of|over)\\s+([^:]+):\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val SEQ_MESSAGE: Regex = Regex("^([^\\s-:]+)\\s*(--?>>?|--?\\)|--?x|--?-)\\s*([+-]?[^\\s:]+)\\s*:\\s*(.*)$")
    private val STATE_ALIAS: Regex = Regex("^state\\s+\"([^\"]+)\"\\s+as\\s+([^\\s]+)$", RegexOption.IGNORE_CASE)
    private val STATE_TRANSITION: Regex = Regex("^(\\[\\*]|[^\\s:-]+)\\s*-->\\s*(\\[\\*]|[^\\s:]+)(?:\\s*:\\s*(.*))?$")
    private val STATE_DESC: Regex = Regex("^([^\\s:]+)\\s*:\\s*(.+)$")
    private val CLASS_BLOCK_START: Regex = Regex("^class\\s+([^\\s{]+)\\s*\\{?$", RegexOption.IGNORE_CASE)
    private val CLASS_RELATION: Regex = Regex("^([^\\s<.*o-]+)\\s*(<\\|--|--\\|>|\\*--|--\\*|o--|--o|<\\.\\.|\\.\\.>|-->|<--|--|\\.\\.)\\s*([^\\s:]+)(?:\\s*:\\s*(.*))?$")
    private val CLASS_INLINE_MEMBER: Regex = Regex("^([^\\s:]+)\\s*:\\s*(.+)$")
    private val ER_ENTITY_OPEN: Regex = Regex("^([A-Za-z0-9_\\-\\u4e00-\\u9fff]+)\\s*\\{$")
    private val ER_RELATION: Regex = Regex("^([A-Za-z0-9_\\-\\u4e00-\\u9fff]+)\\s+([|}o]{2})(--|\\.\\.)([|{o]{2})\\s+([A-Za-z0-9_\\-\\u4e00-\\u9fff]+)(?:\\s*:\\s*(.*))?$")
    private val PIE_INLINE_TITLE: Regex = Regex("title\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val PIE_SLICE: Regex = Regex("^\"([^\"]+)\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)$")
}

package com.oruke.tagloom.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.diagram.FlowDirection
import com.oruke.tagloom.core.diagram.FlowEdgeStyle
import com.oruke.tagloom.core.diagram.FlowNode
import com.oruke.tagloom.core.diagram.FlowNodeShape
import com.oruke.tagloom.core.diagram.MermaidClassDiagram
import com.oruke.tagloom.core.diagram.MermaidDiagram
import com.oruke.tagloom.core.diagram.MermaidErDiagram
import com.oruke.tagloom.core.diagram.MermaidFlowchart
import com.oruke.tagloom.core.diagram.MermaidMindmap
import com.oruke.tagloom.core.diagram.MermaidPieChart
import com.oruke.tagloom.core.diagram.MermaidSequenceDiagram
import com.oruke.tagloom.core.diagram.MermaidStateDiagram
import com.oruke.tagloom.core.diagram.MindmapNode
import com.oruke.tagloom.core.diagram.SequenceGroupEnd
import com.oruke.tagloom.core.diagram.SequenceGroupStart
import com.oruke.tagloom.core.diagram.SequenceMessage
import com.oruke.tagloom.core.diagram.SequenceNote
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 纯 KMP Compose Canvas 离线 Mermaid 矢量渲染器。
 *
 * 直接绘制 7 类高频 Mermaid 图种（流程图、时序图、状态图、类图、ER 图、饼图、思维导图），
 * 与当前 Material3 明暗主题无缝联动，无任何 WebView 或外部网络依赖。
 *
 * @param diagram 已解析的 [MermaidDiagram] AST。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun MermaidDiagramCanvas(
    diagram: MermaidDiagram,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val palette = MermaidPalette(
        primary = MaterialTheme.colorScheme.primary,
        nodeFill = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        nodeHeaderFill = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        subgraphFill = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
        stroke = MaterialTheme.colorScheme.outline,
        accentStroke = MaterialTheme.colorScheme.primary,
        text = MaterialTheme.colorScheme.onSurface,
        mutedText = MaterialTheme.colorScheme.onSurfaceVariant,
        surface = MaterialTheme.colorScheme.surface,
        noteFill = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("mermaid-canvas-${diagram::class.simpleName}"),
    ) {
        when (diagram) {
            is MermaidFlowchart -> RenderFlowchart(diagram, measurer, palette)
            is MermaidSequenceDiagram -> RenderSequenceDiagram(diagram, measurer, palette)
            is MermaidStateDiagram -> RenderStateDiagram(diagram, measurer, palette)
            is MermaidClassDiagram -> RenderClassDiagram(diagram, measurer, palette)
            is MermaidErDiagram -> RenderErDiagram(diagram, measurer, palette)
            is MermaidPieChart -> RenderPieChart(diagram, palette)
            is MermaidMindmap -> RenderMindmap(diagram, measurer, palette)
        }
    }
}

/** 渲染 `flowchart` / `graph` 拓扑分层流程图。 */
@Composable
private fun RenderFlowchart(
    diagram: MermaidFlowchart,
    measurer: TextMeasurer,
    palette: MermaidPalette,
) {
    val horizontal = diagram.direction == FlowDirection.LEFT_RIGHT || diagram.direction == FlowDirection.RIGHT_LEFT
    val reversed = diagram.direction == FlowDirection.RIGHT_LEFT || diagram.direction == FlowDirection.BOTTOM_TOP

    val layout = remember(diagram) { computeFlowLayout(diagram, horizontal, reversed) }
    val labelStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.text)
    val edgeLabelStyle = TextStyle(fontSize = 10.sp, color = palette.mutedText)
    val subTitleStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = palette.mutedText)

    Canvas(modifier = Modifier.size(layout.widthDp.dp, layout.heightDp.dp)) {
        val px = density

        // 1. 绘制子图分组底框。
        diagram.subgraphs.forEach { group ->
            val rects = group.nodeIds.mapNotNull(layout.rects::get)
            if (rects.isNotEmpty()) {
                val minX = rects.minOf { it.left } - 16f
                val minY = rects.minOf { it.top } - 28f
                val maxX = rects.maxOf { it.right } + 16f
                val maxY = rects.maxOf { it.bottom } + 14f
                drawRoundRect(
                    color = palette.subgraphFill,
                    topLeft = Offset(minX * px, minY * px),
                    size = Size((maxX - minX) * px, (maxY - minY) * px),
                    cornerRadius = CornerRadius(10f * px, 10f * px),
                )
                drawRoundRect(
                    color = palette.stroke.copy(alpha = 0.55f),
                    topLeft = Offset(minX * px, minY * px),
                    size = Size((maxX - minX) * px, (maxY - minY) * px),
                    cornerRadius = CornerRadius(10f * px, 10f * px),
                    style = Stroke(width = 1.2f * px, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * px, 4f * px))),
                )
                val titleRes = measurer.measure(group.title, style = subTitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                drawText(titleRes, topLeft = Offset((minX + 10f) * px, (minY + 6f) * px))
            }
        }

        // 2. 绘制连线与箭头。
        diagram.edges.forEach { edge ->
            val fromRect = layout.rects[edge.fromId] ?: return@forEach
            val toRect = layout.rects[edge.toId] ?: return@forEach
            val (start, end) = connectRects(fromRect, toRect, horizontal)
            val s = Offset(start.x * px, start.y * px)
            val e = Offset(end.x * px, end.y * px)
            val strokeWidth = if (edge.style == FlowEdgeStyle.THICK_ARROW) 2.6f * px else 1.5f * px
            val dash = if (edge.style == FlowEdgeStyle.DOTTED_ARROW) {
                PathEffect.dashPathEffect(floatArrayOf(6f * px, 4f * px))
            } else {
                null
            }
            val lineColor = if (edge.style == FlowEdgeStyle.THICK_ARROW) palette.accentStroke else palette.stroke
            drawLine(lineColor, s, e, strokeWidth = strokeWidth, pathEffect = dash)
            if (edge.style != FlowEdgeStyle.OPEN_LINE) {
                drawArrowHead(s, e, lineColor, 7.5f * px)
            }
            if (edge.style == FlowEdgeStyle.BIDIRECTIONAL_ARROW) {
                drawArrowHead(e, s, lineColor, 7.5f * px)
            }
            edge.label?.takeIf(String::isNotBlank)?.let { label ->
                val mid = Offset((s.x + e.x) / 2f, (s.y + e.y) / 2f)
                drawEdgePillLabel(measurer, label, edgeLabelStyle, mid, palette.surface, palette.stroke.copy(alpha = 0.25f))
            }
        }

        // 3. 绘制节点几何形状与居中文字。
        diagram.nodes.forEach { node ->
            val rectDp = layout.rects[node.id] ?: return@forEach
            val rect = Rect(rectDp.left * px, rectDp.top * px, rectDp.right * px, rectDp.bottom * px)
            drawFlowShape(node.shape, rect, palette.nodeFill, palette.accentStroke, px)
            drawCenteredLabel(measurer, node.label, labelStyle, rect)
        }
    }
}

/** 渲染 `sequenceDiagram` 时序图。 */
@Composable
private fun RenderSequenceDiagram(
    diagram: MermaidSequenceDiagram,
    measurer: TextMeasurer,
    palette: MermaidPalette,
) {
    val colWidth = 152f
    val headerHeight = 42f
    val rowHeight = 44f
    val padX = 24f
    val padY = 18f
    val widthDp = max(320f, padX * 2 + diagram.participants.size * colWidth)
    val eventRows = max(1, diagram.events.count { it !is SequenceGroupEnd })
    val heightDp = padY * 2 + headerHeight * 2 + eventRows * rowHeight + 28f
    val indexById = diagram.participants.mapIndexed { i, p -> p.id to i }.toMap()
    val headerStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = palette.text)
    val msgStyle = TextStyle(fontSize = 11.sp, color = palette.text)
    val tagStyle = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = palette.primary)

    Canvas(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
        val px = density
        val topBoxY = padY
        val lifelineStart = (topBoxY + headerHeight) * px
        val bottomBoxY = heightDp - padY - headerHeight
        val lifelineEnd = bottomBoxY * px

        fun centerX(idx: Int): Float = (padX + idx * colWidth + colWidth / 2f) * px

        // 参与者顶框、底框与生命线。
        diagram.participants.forEachIndexed { idx, p ->
            val cx = centerX(idx)
            val boxW = 124f * px
            val boxH = headerHeight * px
            drawLine(
                color = palette.stroke.copy(alpha = 0.45f),
                start = Offset(cx, lifelineStart),
                end = Offset(cx, lifelineEnd),
                strokeWidth = 1.2f * px,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * px, 4f * px)),
            )
            listOf(topBoxY * px, bottomBoxY * px).forEach { y ->
                val rect = Rect(cx - boxW / 2f, y, cx + boxW / 2f, y + boxH)
                drawRoundRect(
                    color = palette.nodeHeaderFill,
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = CornerRadius(if (p.isActor) 20f * px else 7f * px, if (p.isActor) 20f * px else 7f * px),
                )
                drawRoundRect(
                    color = palette.accentStroke,
                    topLeft = rect.topLeft,
                    size = rect.size,
                    cornerRadius = CornerRadius(if (p.isActor) 20f * px else 7f * px, if (p.isActor) 20f * px else 7f * px),
                    style = Stroke(width = 1.4f * px),
                )
                drawCenteredLabel(measurer, p.label, headerStyle, rect)
            }
        }

        // 消息、附注与组合片段。
        var rowIndex = 0
        diagram.events.forEach { event ->
            when (event) {
                is SequenceMessage -> {
                    val fromIdx = indexById[event.fromId] ?: 0
                    val toIdx = indexById[event.toId] ?: 0
                    val y = (topBoxY + headerHeight + 26f + rowIndex * rowHeight) * px
                    val x1 = centerX(fromIdx)
                    val x2 = centerX(toIdx)
                    val dash = if (event.dashed) PathEffect.dashPathEffect(floatArrayOf(6f * px, 4f * px)) else null
                    if (fromIdx == toIdx) {
                        val loopW = 34f * px
                        val loopH = 18f * px
                        val path = Path().apply {
                            moveTo(x1, y)
                            lineTo(x1 + loopW, y)
                            lineTo(x1 + loopW, y + loopH)
                            lineTo(x1, y + loopH)
                        }
                        drawPath(path, palette.accentStroke, style = Stroke(width = 1.5f * px, pathEffect = dash))
                        if (event.hasArrow) drawArrowHead(Offset(x1 + loopW, y + loopH), Offset(x1, y + loopH), palette.accentStroke, 7f * px)
                        drawEdgePillLabel(measurer, event.label, msgStyle, Offset(x1 + loopW + 44f * px, y + loopH / 2f), palette.surface, Color.Transparent)
                    } else {
                        drawLine(palette.accentStroke, Offset(x1, y), Offset(x2, y), strokeWidth = 1.5f * px, pathEffect = dash)
                        if (event.hasArrow) drawArrowHead(Offset(x1, y), Offset(x2, y), palette.accentStroke, 7.5f * px)
                        drawEdgePillLabel(measurer, event.label, msgStyle, Offset((x1 + x2) / 2f, y - 11f * px), palette.surface, Color.Transparent)
                    }
                    rowIndex += 1
                }
                is SequenceNote -> {
                    val indices = event.participantIds.mapNotNull(indexById::get).ifEmpty { listOf(0) }
                    val minX = centerX(indices.min()) - 56f * px
                    val maxX = centerX(indices.max()) + 56f * px
                    val y = (topBoxY + headerHeight + 12f + rowIndex * rowHeight) * px
                    val rect = Rect(minX, y, maxX, y + 28f * px)
                    drawRoundRect(palette.noteFill, rect.topLeft, rect.size, CornerRadius(5f * px, 5f * px))
                    drawRoundRect(palette.stroke.copy(alpha = 0.5f), rect.topLeft, rect.size, CornerRadius(5f * px, 5f * px), style = Stroke(1f * px))
                    drawCenteredLabel(measurer, event.text, msgStyle, rect)
                    rowIndex += 1
                }
                is SequenceGroupStart -> {
                    val y = (topBoxY + headerHeight + 12f + rowIndex * rowHeight) * px
                    val left = padX * px
                    val right = (widthDp - padX) * px
                    drawLine(
                        color = palette.primary.copy(alpha = 0.5f),
                        start = Offset(left, y),
                        end = Offset(right, y),
                        strokeWidth = 1.2f * px,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * px, 3f * px)),
                    )
                    val tagText = "${event.kind.uppercase()} ${event.label}".trim()
                    val res = measurer.measure(tagText, style = tagStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    drawRoundRect(
                        color = palette.nodeHeaderFill,
                        topLeft = Offset(left, y + 2f * px),
                        size = Size(res.size.width + 12f * px, res.size.height + 6f * px),
                        cornerRadius = CornerRadius(4f * px, 4f * px),
                    )
                    drawText(res, topLeft = Offset(left + 6f * px, y + 5f * px))
                    rowIndex += 1
                }
                SequenceGroupEnd -> Unit
            }
        }
    }
}

/** 渲染 `stateDiagram-v2` 状态图（复用拓扑分层引擎）。 */
@Composable
private fun RenderStateDiagram(
    diagram: MermaidStateDiagram,
    measurer: TextMeasurer,
    palette: MermaidPalette,
) {
    val asFlow = remember(diagram) {
        MermaidFlowchart(
            direction = FlowDirection.LEFT_RIGHT,
            nodes = diagram.states.map { s ->
                FlowNode(
                    id = s.id,
                    label = if (s.isStart || s.isEnd) "" else s.label,
                    shape = if (s.isStart || s.isEnd) FlowNodeShape.CIRCLE else FlowNodeShape.ROUNDED,
                )
            },
            edges = diagram.transitions.map { t ->
                com.oruke.tagloom.core.diagram.FlowEdge(t.fromId, t.toId, FlowEdgeStyle.SOLID_ARROW, t.label)
            },
        )
    }
    val layout = remember(asFlow) { computeFlowLayout(asFlow, horizontal = true, reversed = false) }
    val stateMap = remember(diagram) { diagram.states.associateBy { it.id } }
    val labelStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.text)
    val edgeStyle = TextStyle(fontSize = 10.sp, color = palette.mutedText)

    Canvas(modifier = Modifier.size(layout.widthDp.dp, layout.heightDp.dp)) {
        val px = density
        asFlow.edges.forEach { edge ->
            val fromRect = layout.rects[edge.fromId] ?: return@forEach
            val toRect = layout.rects[edge.toId] ?: return@forEach
            val (start, end) = connectRects(fromRect, toRect, horizontal = true)
            val s = Offset(start.x * px, start.y * px)
            val e = Offset(end.x * px, end.y * px)
            drawLine(palette.stroke, s, e, strokeWidth = 1.5f * px)
            drawArrowHead(s, e, palette.stroke, 7.5f * px)
            edge.label?.let { label ->
                drawEdgePillLabel(measurer, label, edgeStyle, Offset((s.x + e.x) / 2f, (s.y + e.y) / 2f), palette.surface, palette.stroke.copy(alpha = 0.25f))
            }
        }
        asFlow.nodes.forEach { node ->
            val rectDp = layout.rects[node.id] ?: return@forEach
            val rect = Rect(rectDp.left * px, rectDp.top * px, rectDp.right * px, rectDp.bottom * px)
            val stateNode = stateMap[node.id]
            when {
                stateNode?.isStart == true -> drawCircle(palette.accentStroke, radius = 10f * px, center = rect.center)
                stateNode?.isEnd == true -> {
                    drawCircle(palette.accentStroke, radius = 12f * px, center = rect.center, style = Stroke(2f * px))
                    drawCircle(palette.accentStroke, radius = 7f * px, center = rect.center)
                }
                else -> {
                    drawFlowShape(FlowNodeShape.ROUNDED, rect, palette.nodeFill, palette.accentStroke, px)
                    drawCenteredLabel(measurer, node.label, labelStyle, rect)
                }
            }
        }
    }
}

/** 渲染 `classDiagram` UML 类图。 */
@Composable
private fun RenderClassDiagram(
    diagram: MermaidClassDiagram,
    measurer: TextMeasurer,
    palette: MermaidPalette,
) {
    val boxW = 176f
    val gapX = 48f
    val gapY = 34f
    val pad = 20f
    val cols = min(3, max(1, diagram.classes.size))
    val rects = linkedMapOf<String, Rect>()
    val heights = diagram.classes.map { c ->
        val headerH = if (c.stereotype != null) 42f else 30f
        val bodyLines = max(1, c.fields.size) + max(1, c.methods.size)
        headerH + bodyLines * 17f + 22f
    }
    val rowHeights = heights.chunked(cols).map { it.maxOrNull() ?: 96f }
    var cursorY = pad
    diagram.classes.forEachIndexed { idx, cls ->
        val row = idx / cols
        val col = idx % cols
        if (col == 0 && row > 0) cursorY += rowHeights[row - 1] + gapY
        val left = pad + col * (boxW + gapX)
        val h = heights[idx]
        rects[cls.name] = Rect(left, cursorY, left + boxW, cursorY + h)
    }
    val widthDp = pad * 2 + cols * boxW + (cols - 1) * gapX
    val heightDp = pad * 2 + rowHeights.sum() + max(0, rowHeights.size - 1) * gapY
    val titleStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.text)
    val stereoStyle = TextStyle(fontSize = 10.sp, color = palette.mutedText)
    val memberStyle = TextStyle(fontSize = 10.sp, color = palette.text)

    Canvas(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
        val px = density
        diagram.relations.forEach { rel ->
            val from = rects[rel.fromName] ?: return@forEach
            val to = rects[rel.toName] ?: return@forEach
            val (start, end) = connectRects(from, to, horizontal = true)
            val s = Offset(start.x * px, start.y * px)
            val e = Offset(end.x * px, end.y * px)
            val dashed = rel.symbol.contains('.')
            drawLine(
                color = palette.stroke,
                start = s,
                end = e,
                strokeWidth = 1.4f * px,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5f * px, 4f * px)) else null,
            )
            drawArrowHead(s, e, palette.stroke, 7.5f * px)
            rel.label?.let { label ->
                drawEdgePillLabel(measurer, label, stereoStyle, Offset((s.x + e.x) / 2f, (s.y + e.y) / 2f), palette.surface, palette.stroke.copy(alpha = 0.2f))
            }
        }
        diagram.classes.forEach { cls ->
            val rDp = rects[cls.name] ?: return@forEach
            val r = Rect(rDp.left * px, rDp.top * px, rDp.right * px, rDp.bottom * px)
            val headerH = (if (cls.stereotype != null) 42f else 30f) * px
            drawRoundRect(palette.surface, r.topLeft, r.size, CornerRadius(7f * px, 7f * px))
            drawRoundRect(palette.nodeHeaderFill, r.topLeft, Size(r.width, headerH), CornerRadius(7f * px, 7f * px))
            drawRoundRect(palette.accentStroke, r.topLeft, r.size, CornerRadius(7f * px, 7f * px), style = Stroke(1.3f * px))
            drawLine(palette.stroke.copy(alpha = 0.45f), Offset(r.left, r.top + headerH), Offset(r.right, r.top + headerH), 1f * px)

            val headerText = if (cls.stereotype != null) "${cls.stereotype}\n${cls.name}" else cls.name
            drawCenteredLabel(measurer, headerText, titleStyle, Rect(r.left, r.top, r.right, r.top + headerH))

            var y = r.top + headerH + 6f * px
            cls.fields.forEach { field ->
                val res = measurer.measure(field, memberStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (r.width - 14f * px).toInt().coerceAtLeast(1)))
                drawText(res, topLeft = Offset(r.left + 8f * px, y))
                y += 17f * px
            }
            if (cls.fields.isNotEmpty() && cls.methods.isNotEmpty()) {
                drawLine(palette.stroke.copy(alpha = 0.3f), Offset(r.left, y + 2f * px), Offset(r.right, y + 2f * px), 1f * px)
                y += 7f * px
            }
            cls.methods.forEach { method ->
                val res = measurer.measure(method, memberStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (r.width - 14f * px).toInt().coerceAtLeast(1)))
                drawText(res, topLeft = Offset(r.left + 8f * px, y))
                y += 17f * px
            }
        }
    }
}

/** 渲染 `erDiagram` 实体关系图。 */
@Composable
private fun RenderErDiagram(
    diagram: MermaidErDiagram,
    measurer: TextMeasurer,
    palette: MermaidPalette,
) {
    val boxW = 172f
    val gapX = 56f
    val gapY = 36f
    val pad = 20f
    val cols = min(3, max(1, diagram.entities.size))
    val rects = linkedMapOf<String, Rect>()
    val heights = diagram.entities.map { e -> 32f + max(1, e.attributes.size) * 17f + 12f }
    val rowHeights = heights.chunked(cols).map { it.maxOrNull() ?: 64f }
    var cursorY = pad
    diagram.entities.forEachIndexed { idx, entity ->
        val row = idx / cols
        val col = idx % cols
        if (col == 0 && row > 0) cursorY += rowHeights[row - 1] + gapY
        val left = pad + col * (boxW + gapX)
        rects[entity.name] = Rect(left, cursorY, left + boxW, cursorY + heights[idx])
    }
    val widthDp = pad * 2 + cols * boxW + (cols - 1) * gapX
    val heightDp = pad * 2 + rowHeights.sum() + max(0, rowHeights.size - 1) * gapY
    val titleStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = palette.text)
    val attrStyle = TextStyle(fontSize = 10.sp, color = palette.text)
    val relStyle = TextStyle(fontSize = 10.sp, color = palette.mutedText)

    Canvas(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
        val px = density
        diagram.relations.forEach { rel ->
            val from = rects[rel.fromEntity] ?: return@forEach
            val to = rects[rel.toEntity] ?: return@forEach
            val (start, end) = connectRects(from, to, horizontal = true)
            val s = Offset(start.x * px, start.y * px)
            val e = Offset(end.x * px, end.y * px)
            drawLine(
                color = palette.stroke,
                start = s,
                end = e,
                strokeWidth = 1.4f * px,
                pathEffect = if (rel.dashed) PathEffect.dashPathEffect(floatArrayOf(5f * px, 4f * px)) else null,
            )
            val badge = buildString {
                append(rel.leftCardinality)
                rel.label?.let { append(" $it ") } ?: append(" ")
                append(rel.rightCardinality)
            }
            drawEdgePillLabel(measurer, badge, relStyle, Offset((s.x + e.x) / 2f, (s.y + e.y) / 2f), palette.surface, palette.stroke.copy(alpha = 0.25f))
        }
        diagram.entities.forEach { entity ->
            val rDp = rects[entity.name] ?: return@forEach
            val r = Rect(rDp.left * px, rDp.top * px, rDp.right * px, rDp.bottom * px)
            val headerH = 30f * px
            drawRoundRect(palette.surface, r.topLeft, r.size, CornerRadius(6f * px, 6f * px))
            drawRoundRect(palette.nodeHeaderFill, r.topLeft, Size(r.width, headerH), CornerRadius(6f * px, 6f * px))
            drawRoundRect(palette.accentStroke, r.topLeft, r.size, CornerRadius(6f * px, 6f * px), style = Stroke(1.3f * px))
            drawCenteredLabel(measurer, entity.name, titleStyle, Rect(r.left, r.top, r.right, r.top + headerH))
            var y = r.top + headerH + 6f * px
            entity.attributes.forEach { attr ->
                val res = measurer.measure(attr, attrStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = (r.width - 14f * px).toInt().coerceAtLeast(1)))
                drawText(res, topLeft = Offset(r.left + 8f * px, y))
                y += 17f * px
            }
        }
    }
}

/** 渲染 `pie` 饼图与彩色图例。 */
@Composable
private fun RenderPieChart(
    diagram: MermaidPieChart,
    palette: MermaidPalette,
) {
    val sliceColors = listOf(
        Color(0xFF4F46E5), Color(0xFF0EA5E9), Color(0xFF10B981), Color(0xFFF59E0B),
        Color(0xFFEF4444), Color(0xFF8B5CF6), Color(0xFFEC4899), Color(0xFF14B8A6),
    )
    val total = diagram.slices.sumOf { it.value }.coerceAtLeast(0.0001)

    Column(modifier = Modifier.padding(14.dp)) {
        diagram.title?.takeIf(String::isNotBlank)?.let { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = palette.text,
                modifier = Modifier.padding(bottom = 10.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(modifier = Modifier.size(164.dp)) {
                var startAngle = -90f
                diagram.slices.forEachIndexed { idx, slice ->
                    val sweep = ((slice.value / total) * 360.0).toFloat()
                    drawArc(
                        color = sliceColors[idx % sliceColors.size],
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = true,
                        topLeft = Offset(8.dp.toPx(), 8.dp.toPx()),
                        size = Size(size.width - 16.dp.toPx(), size.height - 16.dp.toPx()),
                    )
                    startAngle += sweep
                }
            }
            Spacer(Modifier.width(18.dp))
            Column {
                diagram.slices.forEachIndexed { idx, slice ->
                    val pct = ((slice.value / total) * 100.0).toInt()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 3.dp),
                    ) {
                        Surface(
                            modifier = Modifier.size(10.dp),
                            shape = CircleShape,
                            color = sliceColors[idx % sliceColors.size],
                        ) {}
                        Spacer(Modifier.width(8.dp))
                        val valuePart = if (diagram.showData) " (${slice.value})" else ""
                        Text(
                            text = "${slice.label}$valuePart · $pct%",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text,
                        )
                    }
                }
            }
        }
    }
}

/** 渲染 `mindmap` 树状思维导图。 */
@Composable
private fun RenderMindmap(
    diagram: MermaidMindmap,
    measurer: TextMeasurer,
    palette: MermaidPalette,
) {
    val placements = remember(diagram) { layoutMindmapTree(diagram.root) }
    val widthDp = max(320f, placements.maxOf { it.rect.right } + 24f)
    val heightDp = max(120f, placements.maxOf { it.rect.bottom } + 24f)
    val depthColors = listOf(
        palette.primary,
        Color(0xFF0EA5E9),
        Color(0xFF10B981),
        Color(0xFFF59E0B),
        Color(0xFF8B5CF6),
    )
    val labelStyle = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = palette.text)

    Canvas(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
        val px = density
        val byIndex = placements.associateBy { it.index }
        placements.forEach { item ->
            val parent = item.parentIndex?.let(byIndex::get) ?: return@forEach
            val s = Offset(parent.rect.right * px, parent.rect.center.y * px)
            val e = Offset(item.rect.left * px, item.rect.center.y * px)
            val midX = (s.x + e.x) / 2f
            val path = Path().apply {
                moveTo(s.x, s.y)
                cubicTo(midX, s.y, midX, e.y, e.x, e.y)
            }
            drawPath(path, depthColors[item.depth % depthColors.size].copy(alpha = 0.7f), style = Stroke(1.6f * px))
        }
        placements.forEach { item ->
            val r = Rect(item.rect.left * px, item.rect.top * px, item.rect.right * px, item.rect.bottom * px)
            val accent = depthColors[item.depth % depthColors.size]
            val fill = if (item.depth == 0) accent.copy(alpha = 0.18f) else palette.nodeFill
            drawFlowShape(item.node.shape, r, fill, accent, px)
            drawCenteredLabel(measurer, item.node.label, labelStyle, r)
        }
    }
}

/** 计算流程图分层坐标（兼容有环图，保证确定性且无重叠）。 */
private fun computeFlowLayout(
    diagram: MermaidFlowchart,
    horizontal: Boolean,
    reversed: Boolean,
): FlowLayoutResult {
    val nodeW = 132f
    val nodeH = 44f
    val gapMain = 56f
    val gapCross = 32f
    val pad = 32f

    // 用最长路径松弛分层，同时设定步数上限避免环路死循环。
    val layerById = linkedMapOf<String, Int>()
    diagram.nodes.forEach { layerById[it.id] = 0 }
    repeat(diagram.nodes.size) {
        var changed = false
        diagram.edges.forEach { edge ->
            val fromL = layerById[edge.fromId] ?: 0
            val toL = layerById[edge.toId] ?: 0
            if (edge.fromId != edge.toId && toL <= fromL && fromL + 1 < diagram.nodes.size) {
                layerById[edge.toId] = fromL + 1
                changed = true
            }
        }
        if (!changed) return@repeat
    }

    val maxLayer = layerById.values.maxOrNull() ?: 0
    val grouped = (0..maxLayer).map { layer ->
        val effectiveLayer = if (reversed) maxLayer - layer else layer
        diagram.nodes.filter { (layerById[it.id] ?: 0) == effectiveLayer }
    }.filter { it.isNotEmpty() }

    val maxCrossCount = grouped.maxOfOrNull { it.size } ?: 1
    val rects = linkedMapOf<String, Rect>()

    if (horizontal) {
        val totalCross = maxCrossCount * nodeH + (maxCrossCount - 1) * gapCross
        grouped.forEachIndexed { colIdx, nodesInCol ->
            val colCross = nodesInCol.size * nodeH + (nodesInCol.size - 1) * gapCross
            val startY = pad + (totalCross - colCross) / 2f
            val x = pad + colIdx * (nodeW + gapMain)
            nodesInCol.forEachIndexed { rowIdx, node ->
                val y = startY + rowIdx * (nodeH + gapCross)
                rects[node.id] = Rect(x, y, x + nodeW, y + nodeH)
            }
        }
        val width = max(280f, pad * 2 + grouped.size * nodeW + max(0, grouped.size - 1) * gapMain)
        val height = max(140f, pad * 2 + totalCross)
        return FlowLayoutResult(width, height, rects)
    } else {
        val totalCross = maxCrossCount * nodeW + (maxCrossCount - 1) * gapCross
        grouped.forEachIndexed { rowIdx, nodesInRow ->
            val rowCross = nodesInRow.size * nodeW + (nodesInRow.size - 1) * gapCross
            val startX = pad + (totalCross - rowCross) / 2f
            val y = pad + rowIdx * (nodeH + gapMain)
            nodesInRow.forEachIndexed { colIdx, node ->
                val x = startX + colIdx * (nodeW + gapCross)
                rects[node.id] = Rect(x, y, x + nodeW, y + nodeH)
            }
        }
        val width = max(280f, pad * 2 + totalCross)
        val height = max(140f, pad * 2 + grouped.size * nodeH + max(0, grouped.size - 1) * gapMain)
        return FlowLayoutResult(width, height, rects)
    }
}

/** 递归计算思维导图水平树节点坐标。 */
private fun layoutMindmapTree(root: MindmapNode): List<MindmapPlacement> {
    val result = mutableListOf<MindmapPlacement>()
    val nodeW = 128f
    val nodeH = 34f
    val gapX = 48f
    val gapY = 14f
    var nextLeafY = 20f

    fun place(node: MindmapNode, depth: Int, parentIndex: Int?): Int {
        val myIndex = result.size
        val x = 20f + depth * (nodeW + gapX)
        if (node.children.isEmpty()) {
            val y = nextLeafY
            nextLeafY += nodeH + gapY
            result += MindmapPlacement(myIndex, parentIndex, depth, node, Rect(x, y, x + nodeW, y + nodeH))
            return myIndex
        }
        // 先占位，子分支排布完毕后再垂直居中父节点。
        result += MindmapPlacement(myIndex, parentIndex, depth, node, Rect(x, nextLeafY, x + nodeW, nextLeafY + nodeH))
        val childIndices = node.children.map { child -> place(child, depth + 1, myIndex) }
        val minY = childIndices.minOf { result[it].rect.top }
        val maxY = childIndices.maxOf { result[it].rect.bottom }
        val centerY = (minY + maxY) / 2f
        result[myIndex] = result[myIndex].copy(rect = Rect(x, centerY - nodeH / 2f, x + nodeW, centerY + nodeH / 2f))
        return myIndex
    }

    place(root, depth = 0, parentIndex = null)
    return result
}

/** 按两个节点中心相对位置计算边界连接点。 */
private fun connectRects(from: Rect, to: Rect, horizontal: Boolean): Pair<Offset, Offset> {
    val dx = to.center.x - from.center.x
    val dy = to.center.y - from.center.y
    return if (horizontal && kotlin.math.abs(dx) >= kotlin.math.abs(dy) * 0.5f) {
        if (dx >= 0f) Offset(from.right, from.center.y) to Offset(to.left, to.center.y)
        else Offset(from.left, from.center.y) to Offset(to.right, to.center.y)
    } else {
        if (dy >= 0f) Offset(from.center.x, from.bottom) to Offset(to.center.x, to.top)
        else Offset(from.center.x, from.top) to Offset(to.center.x, to.bottom)
    }
}

/** 在 Canvas 上绘制七种 Mermaid 节点形状。 */
private fun DrawScope.drawFlowShape(
    shape: FlowNodeShape,
    rect: Rect,
    fill: Color,
    stroke: Color,
    px: Float,
) {
    val strokeStyle = Stroke(width = 1.5f * px)
    when (shape) {
        FlowNodeShape.RECT -> {
            drawRoundRect(fill, rect.topLeft, rect.size, CornerRadius(4f * px, 4f * px))
            drawRoundRect(stroke, rect.topLeft, rect.size, CornerRadius(4f * px, 4f * px), style = strokeStyle)
        }
        FlowNodeShape.ROUNDED -> {
            drawRoundRect(fill, rect.topLeft, rect.size, CornerRadius(10f * px, 10f * px))
            drawRoundRect(stroke, rect.topLeft, rect.size, CornerRadius(10f * px, 10f * px), style = strokeStyle)
        }
        FlowNodeShape.STADIUM -> {
            val r = rect.height / 2f
            drawRoundRect(fill, rect.topLeft, rect.size, CornerRadius(r, r))
            drawRoundRect(stroke, rect.topLeft, rect.size, CornerRadius(r, r), style = strokeStyle)
        }
        FlowNodeShape.CIRCLE -> {
            val radius = min(rect.width, rect.height) / 2f
            drawCircle(fill, radius, rect.center)
            drawCircle(stroke, radius, rect.center, style = strokeStyle)
        }
        FlowNodeShape.DIAMOND -> {
            val path = Path().apply {
                moveTo(rect.center.x, rect.top - 4f * px)
                lineTo(rect.right + 4f * px, rect.center.y)
                lineTo(rect.center.x, rect.bottom + 4f * px)
                lineTo(rect.left - 4f * px, rect.center.y)
                close()
            }
            drawPath(path, fill)
            drawPath(path, stroke, style = strokeStyle)
        }
        FlowNodeShape.HEXAGON -> {
            val inset = 12f * px
            val path = Path().apply {
                moveTo(rect.left + inset, rect.top)
                lineTo(rect.right - inset, rect.top)
                lineTo(rect.right, rect.center.y)
                lineTo(rect.right - inset, rect.bottom)
                lineTo(rect.left + inset, rect.bottom)
                lineTo(rect.left, rect.center.y)
                close()
            }
            drawPath(path, fill)
            drawPath(path, stroke, style = strokeStyle)
        }
        FlowNodeShape.CYLINDER -> {
            val capH = 10f * px
            drawRoundRect(fill, rect.topLeft, rect.size, CornerRadius(8f * px, 8f * px))
            drawRoundRect(stroke, rect.topLeft, rect.size, CornerRadius(8f * px, 8f * px), style = strokeStyle)
            drawOval(fill, topLeft = rect.topLeft, size = Size(rect.width, capH))
            drawOval(stroke, topLeft = rect.topLeft, size = Size(rect.width, capH), style = strokeStyle)
        }
    }
}

/** 在端点处绘制实心三角箭头。 */
private fun DrawScope.drawArrowHead(from: Offset, to: Offset, color: Color, length: Float) {
    val angle = atan2(to.y - from.y, to.x - from.x)
    val spread = (PI / 6.5).toFloat()
    val p1 = Offset(to.x - length * cos(angle - spread), to.y - length * sin(angle - spread))
    val p2 = Offset(to.x - length * cos(angle + spread), to.y - length * sin(angle + spread))
    val path = Path().apply {
        moveTo(to.x, to.y)
        lineTo(p1.x, p1.y)
        lineTo(p2.x, p2.y)
        close()
    }
    drawPath(path, color)
}

/** 在给定矩形内垂直水平居中绘制节点文案。 */
private fun DrawScope.drawCenteredLabel(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    rect: Rect,
) {
    if (text.isBlank()) return
    val maxW = (rect.width - 12f).toInt().coerceAtLeast(1)
    val res = measurer.measure(
        text = text,
        style = style,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = maxW),
    )
    val tx = rect.center.x - res.size.width / 2f
    val ty = rect.center.y - res.size.height / 2f
    drawText(res, topLeft = Offset(tx, ty))
}

/** 在连线中点绘制带浅底胶囊的边标签。 */
private fun DrawScope.drawEdgePillLabel(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    center: Offset,
    bgColor: Color,
    borderColor: Color,
) {
    if (text.isBlank()) return
    val res = measurer.measure(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val padX = 5f * density
    val padY = 2f * density
    val w = res.size.width + padX * 2
    val h = res.size.height + padY * 2
    val topLeft = Offset(center.x - w / 2f, center.y - h / 2f)
    drawRoundRect(bgColor, topLeft, Size(w, h), CornerRadius(4f * density, 4f * density))
    if (borderColor.alpha > 0f) {
        drawRoundRect(borderColor, topLeft, Size(w, h), CornerRadius(4f * density, 4f * density), style = Stroke(0.8f * density))
    }
    drawText(res, topLeft = Offset(topLeft.x + padX, topLeft.y + padY))
}

/** Mermaid 渲染调色板，绑定 Material3 主题色。 */
private data class MermaidPalette(
    /** 主强调色。 */
    val primary: Color,
    /** 节点背景填充色。 */
    val nodeFill: Color,
    /** 表头/参与框填充色。 */
    val nodeHeaderFill: Color,
    /** 子图背景色。 */
    val subgraphFill: Color,
    /** 通用线条色。 */
    val stroke: Color,
    /** 节点边框强调色。 */
    val accentStroke: Color,
    /** 正文文字色。 */
    val text: Color,
    /** 次要说明文字色。 */
    val mutedText: Color,
    /** 卡片底色。 */
    val surface: Color,
    /** 时序图附注背景色。 */
    val noteFill: Color,
)

/** 流程图分层坐标计算结果。 */
private data class FlowLayoutResult(
    /** 画布总宽（dp）。 */
    val widthDp: Float,
    /** 画布总高（dp）。 */
    val heightDp: Float,
    /** 各节点坐标矩形（dp）。 */
    val rects: Map<String, Rect>,
)

/** 思维导图单个节点布局项。 */
private data class MindmapPlacement(
    /** 列表下标。 */
    val index: Int,
    /** 父节点下标。 */
    val parentIndex: Int?,
    /** 树深度。 */
    val depth: Int,
    /** 原始节点。 */
    val node: MindmapNode,
    /** 矩形坐标（dp）。 */
    val rect: Rect,
)

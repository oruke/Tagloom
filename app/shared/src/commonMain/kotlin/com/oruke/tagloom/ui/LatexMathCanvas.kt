package com.oruke.tagloom.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.math.MathAccent
import com.oruke.tagloom.core.math.MathAccentKind
import com.oruke.tagloom.core.math.MathBigOperator
import com.oruke.tagloom.core.math.MathDelimited
import com.oruke.tagloom.core.math.MathFraction
import com.oruke.tagloom.core.math.MathMatrix
import com.oruke.tagloom.core.math.MathNode
import com.oruke.tagloom.core.math.MathRow
import com.oruke.tagloom.core.math.MathScript
import com.oruke.tagloom.core.math.MathSpace
import com.oruke.tagloom.core.math.MathSqrt
import com.oruke.tagloom.core.math.MathSymbol
import com.oruke.tagloom.core.math.MathSymbolKind
import kotlin.math.max

/**
 * 纯 KMP Compose Canvas 二维基线对齐 LaTeX 数学排版渲染器。
 *
 * 按 TeX 盒模型递归测量每个数学节点的 `(width, ascent, descent)` 并按数学基线精确对齐绘制，
 * 支持分式、根号、上下标、大型运算符（求和/积分/极限）、伸缩定界符、矩阵/分段函数与装饰符。
 *
 * @param root 已解析的 [MathNode] 根节点。
 * @param baseFontSizeSp 基础字号（sp），默认 `18f`。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun LatexMathCanvas(
    root: MathNode,
    baseFontSizeSp: Float = 18f,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val ink = MaterialTheme.colorScheme.onSurface
    val layout = measureMathBox(root, baseFontSizeSp, measurer, ink)
    val padPx = with(density) { 10.dp.toPx() }
    val widthDp = with(density) { (layout.width + padPx * 2f).toDp() }.coerceAtLeast(32.dp)
    val heightDp = with(density) { (layout.height + padPx * 2f).toDp() }.coerceAtLeast(28.dp)

    Box(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .testTag("latex-math-canvas"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.padding(vertical = 2.dp).size(widthDp, heightDp)) {
            drawMathBox(layout, originX = padPx, baselineY = padPx + layout.ascent, ink = ink)
        }
    }
}

/** 测量后的数学排版盒子抽象。 */
private sealed interface MathBox {
    /** 盒子总宽（px）。 */
    val width: Float

    /** 基线以上高度（px）。 */
    val ascent: Float

    /** 基线以下深度（px）。 */
    val descent: Float

    /** 总高度（ascent + descent）。 */
    val height: Float get() = ascent + descent

    /** 纯文字/符号盒。 */
    data class Glyph(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 左内边距。 */
        val padLeft: Float,
        /** 已测量文本布局。 */
        val textLayout: TextLayoutResult,
    ) : MathBox

    /** 水平排列的子盒集合。 */
    data class Row(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 子盒与水平偏移对列表。 */
        val items: List<Pair<Float, MathBox>>,
    ) : MathBox

    /** 上下分式盒。 */
    data class Fraction(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 分子盒。 */
        val num: MathBox,
        /** 分母盒。 */
        val den: MathBox,
        /** 数学中轴距基线高度。 */
        val axisOffset: Float,
        /** 分数线厚度。 */
        val barThickness: Float,
    ) : MathBox

    /** 根号盒。 */
    data class Sqrt(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 被开方盒。 */
        val body: MathBox,
        /** 可选根指数盒。 */
        val index: MathBox?,
        /** 根号左侧勾形区宽度。 */
        val radicalWidth: Float,
        /** 线条粗细。 */
        val strokeWidth: Float,
    ) : MathBox

    /** 上下标盒。 */
    data class Script(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 基底盒。 */
        val base: MathBox,
        /** 可选下标盒。 */
        val sub: MathBox?,
        /** 可选上标盒。 */
        val sup: MathBox?,
        /** 下标相对基线偏移（正值向下）。 */
        val subShift: Float,
        /** 上标相对基线偏移（正值向上）。 */
        val supShift: Float,
    ) : MathBox

    /** 带上下限的大运算符盒。 */
    data class BigOp(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 主算子盒。 */
        val op: MathBox,
        /** 可选下限盒。 */
        val lower: MathBox?,
        /** 可选上限盒。 */
        val upper: MathBox?,
        /** 垂直间距。 */
        val gap: Float,
    ) : MathBox

    /** 自动伸缩定界符盒。 */
    data class Delimited(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 左侧定界符。 */
        val left: String,
        /** 右侧定界符。 */
        val right: String,
        /** 内部主体盒。 */
        val body: MathBox,
        /** 单侧括号占宽。 */
        val delimWidth: Float,
        /** 线宽。 */
        val strokeWidth: Float,
    ) : MathBox

    /** 矩阵/分段函数/多行对齐盒。 */
    data class Matrix(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 环境名称。 */
        val environment: String,
        /** 单元格二维盒矩阵。 */
        val cells: List<List<MathBox>>,
        /** 各列最大宽度。 */
        val colWidths: List<Float>,
        /** 各行 ascent。 */
        val rowAscents: List<Float>,
        /** 各行 descent。 */
        val rowDescents: List<Float>,
        /** 列间距。 */
        val colGap: Float,
        /** 行间距。 */
        val rowGap: Float,
        /** 单侧外括号宽度。 */
        val delimWidth: Float,
        /** 线条粗细。 */
        val strokeWidth: Float,
    ) : MathBox

    /** 上下装饰盒（hat/bar/vec/tilde/dot/underline）。 */
    data class Accent(
        override val width: Float,
        override val ascent: Float,
        override val descent: Float,
        /** 装饰类型。 */
        val kind: MathAccentKind,
        /** 被装饰主体盒。 */
        val body: MathBox,
        /** 装饰垂直高度。 */
        val accentHeight: Float,
        /** 线条粗细。 */
        val strokeWidth: Float,
    ) : MathBox

    /** 纯空白占位盒。 */
    data class Space(
        override val width: Float,
        override val ascent: Float = 0f,
        override val descent: Float = 0f,
    ) : MathBox
}

/** 递归测量 [MathNode] 的精确二维排版尺寸与基线。 */
private fun measureMathBox(
    node: MathNode,
    fontSizeSp: Float,
    measurer: TextMeasurer,
    ink: Color,
): MathBox = when (node) {
    is MathRow -> {
        if (node.children.isEmpty()) {
            MathBox.Space(0f)
        } else {
            val measured = node.children.map { child -> measureMathBox(child, fontSizeSp, measurer, ink) }
            var x = 0f
            var maxAscent = 0f
            var maxDescent = 0f
            val placed = measured.map { box ->
                val pair = x to box
                x += box.width
                maxAscent = max(maxAscent, box.ascent)
                maxDescent = max(maxDescent, box.descent)
                pair
            }
            MathBox.Row(width = x, ascent = maxAscent, descent = maxDescent, items = placed)
        }
    }

    is MathSymbol -> {
        val style = TextStyle(
            fontSize = fontSizeSp.sp,
            fontFamily = when (node.kind) {
                MathSymbolKind.VARIABLE, MathSymbolKind.GREEK -> FontFamily.Serif
                MathSymbolKind.TEXT, MathSymbolKind.NUMBER, MathSymbolKind.BOLD, MathSymbolKind.BLACKBOARD -> FontFamily.Serif
                else -> FontFamily.SansSerif
            },
            fontStyle = if (node.kind == MathSymbolKind.VARIABLE) FontStyle.Italic else FontStyle.Normal,
            fontWeight = if (node.kind == MathSymbolKind.BOLD) FontWeight.Bold else FontWeight.Normal,
            color = ink,
        )
        val layout = measurer.measure(node.text, style = style, maxLines = 1)
        val pad = when (node.kind) {
            MathSymbolKind.RELATION -> fontSizeSp * 0.34f
            MathSymbolKind.OPERATOR -> fontSizeSp * 0.24f
            else -> 0.5f
        }
        val baseline = layout.firstBaseline
        val h = layout.size.height.toFloat()
        MathBox.Glyph(
            width = layout.size.width + pad * 2f,
            ascent = baseline.coerceAtLeast(h * 0.75f),
            descent = (h - baseline).coerceAtLeast(h * 0.2f),
            padLeft = pad,
            textLayout = layout,
        )
    }

    is MathFraction -> {
        val childSize = max(10f, fontSizeSp * 0.82f)
        val num = measureMathBox(node.numerator, childSize, measurer, ink)
        val den = measureMathBox(node.denominator, childSize, measurer, ink)
        val barThickness = max(1.2f, fontSizeSp * 0.075f)
        val gap = fontSizeSp * 0.2f
        val axisOffset = fontSizeSp * 0.34f
        val padX = fontSizeSp * 0.24f
        val w = max(num.width, den.width) + padX * 2f
        MathBox.Fraction(
            width = w,
            ascent = axisOffset + barThickness / 2f + gap + num.height,
            descent = max(0f, den.height + gap + barThickness / 2f - axisOffset),
            num = num,
            den = den,
            axisOffset = axisOffset,
            barThickness = barThickness,
        )
    }

    is MathSqrt -> {
        val body = measureMathBox(node.radicand, fontSizeSp, measurer, ink)
        val idxBox = node.index?.let { measureMathBox(it, max(9f, fontSizeSp * 0.62f), measurer, ink) }
        val stroke = max(1.3f, fontSizeSp * 0.075f)
        val radicalW = max(fontSizeSp * 0.7f, (idxBox?.width ?: 0f) + fontSizeSp * 0.42f)
        val topPad = fontSizeSp * 0.22f
        MathBox.Sqrt(
            width = radicalW + body.width + fontSizeSp * 0.16f,
            ascent = body.ascent + topPad + stroke,
            descent = body.descent + fontSizeSp * 0.06f,
            body = body,
            index = idxBox,
            radicalWidth = radicalW,
            strokeWidth = stroke,
        )
    }

    is MathScript -> {
        val base = measureMathBox(node.base, fontSizeSp, measurer, ink)
        val scriptSize = max(9.5f, fontSizeSp * 0.68f)
        val sub = node.subscript?.let { measureMathBox(it, scriptSize, measurer, ink) }
        val sup = node.superscript?.let { measureMathBox(it, scriptSize, measurer, ink) }
        val supShift = base.ascent * 0.62f
        val subShift = base.descent + fontSizeSp * 0.24f
        val scriptW = max(sub?.width ?: 0f, sup?.width ?: 0f)
        val totalAscent = max(base.ascent, sup?.let { supShift + it.ascent } ?: 0f)
        val totalDescent = max(base.descent, sub?.let { subShift + it.descent } ?: 0f)
        MathBox.Script(
            width = base.width + scriptW + 1.5f,
            ascent = totalAscent,
            descent = totalDescent,
            base = base,
            sub = sub,
            sup = sup,
            subShift = subShift,
            supShift = supShift,
        )
    }

    is MathBigOperator -> {
        val opSize = if (node.isWordOperator) fontSizeSp else fontSizeSp * 1.45f
        val opBox = measureMathBox(
            MathSymbol(node.symbol, if (node.isWordOperator) MathSymbolKind.TEXT else MathSymbolKind.PUNCTUATION),
            opSize,
            measurer,
            ink,
        )
        val limSize = max(9.5f, fontSizeSp * 0.66f)
        val lower = node.lower?.let { measureMathBox(it, limSize, measurer, ink) }
        val upper = node.upper?.let { measureMathBox(it, limSize, measurer, ink) }
        val gap = fontSizeSp * 0.14f
        val w = max(opBox.width, max(lower?.width ?: 0f, upper?.width ?: 0f)) + fontSizeSp * 0.24f
        MathBox.BigOp(
            width = w,
            ascent = opBox.ascent + (upper?.let { it.height + gap } ?: 0f),
            descent = opBox.descent + (lower?.let { it.height + gap } ?: 0f),
            op = opBox,
            lower = lower,
            upper = upper,
            gap = gap,
        )
    }

    is MathDelimited -> {
        val body = measureMathBox(node.body, fontSizeSp, measurer, ink)
        val delimW = fontSizeSp * 0.45f
        val leftW = if (node.left == ".") 0f else delimW
        val rightW = if (node.right == ".") 0f else delimW
        MathBox.Delimited(
            width = leftW + body.width + rightW,
            ascent = body.ascent + fontSizeSp * 0.1f,
            descent = body.descent + fontSizeSp * 0.1f,
            left = node.left,
            right = node.right,
            body = body,
            delimWidth = delimW,
            strokeWidth = max(1.3f, fontSizeSp * 0.08f),
        )
    }

    is MathMatrix -> {
        val cellSize = max(11f, fontSizeSp * 0.9f)
        val measuredRows = node.rows.map { row -> row.map { cell -> measureMathBox(cell, cellSize, measurer, ink) } }
        val colCount = measuredRows.maxOfOrNull { it.size } ?: 0
        val colWidths = (0 until colCount).map { col ->
            measuredRows.maxOfOrNull { row -> row.getOrNull(col)?.width ?: 0f } ?: 0f
        }
        val rowAscents = measuredRows.map { row -> row.maxOfOrNull { it.ascent } ?: (fontSizeSp * 0.7f) }
        val rowDescents = measuredRows.map { row -> row.maxOfOrNull { it.descent } ?: (fontSizeSp * 0.25f) }
        val colGap = fontSizeSp * 0.65f
        val rowGap = fontSizeSp * 0.35f
        val hasLeftDelim = matrixLeftDelim(node.environment) != "."
        val hasRightDelim = matrixRightDelim(node.environment) != "."
        val delimW = fontSizeSp * 0.55f
        val innerW = colWidths.sum() + max(0, colCount - 1) * colGap
        val totalH = rowAscents.indices.sumOf { i -> (rowAscents[i] + rowDescents[i]).toDouble() }.toFloat() +
            max(0, measuredRows.size - 1) * rowGap
        val axisOffset = fontSizeSp * 0.34f
        MathBox.Matrix(
            width = innerW + (if (hasLeftDelim) delimW else 0f) + (if (hasRightDelim) delimW else 0f) + fontSizeSp * 0.2f,
            ascent = totalH / 2f + axisOffset,
            descent = max(0f, totalH / 2f - axisOffset),
            environment = node.environment,
            cells = measuredRows,
            colWidths = colWidths,
            rowAscents = rowAscents,
            rowDescents = rowDescents,
            colGap = colGap,
            rowGap = rowGap,
            delimWidth = delimW,
            strokeWidth = max(1.3f, fontSizeSp * 0.08f),
        )
    }

    is MathAccent -> {
        val body = measureMathBox(node.body, fontSizeSp, measurer, ink)
        val accentH = fontSizeSp * 0.28f
        val stroke = max(1.2f, fontSizeSp * 0.07f)
        MathBox.Accent(
            width = body.width,
            ascent = if (node.accent == MathAccentKind.UNDERLINE) body.ascent else body.ascent + accentH,
            descent = if (node.accent == MathAccentKind.UNDERLINE) body.descent + accentH else body.descent,
            kind = node.accent,
            body = body,
            accentHeight = accentH,
            strokeWidth = stroke,
        )
    }

    is MathSpace -> MathBox.Space(width = (node.emWidth * fontSizeSp).coerceAtLeast(0f))
}

/** 将已测量的 [MathBox] 树按基线递归绘制到 Compose Canvas。 */
private fun DrawScope.drawMathBox(
    box: MathBox,
    originX: Float,
    baselineY: Float,
    ink: Color,
) {
    when (box) {
        is MathBox.Space -> Unit
        is MathBox.Glyph -> {
            val top = baselineY - box.ascent
            drawText(box.textLayout, topLeft = Offset(originX + box.padLeft, top))
        }
        is MathBox.Row -> {
            box.items.forEach { (dx, child) ->
                drawMathBox(child, originX + dx, baselineY, ink)
            }
        }
        is MathBox.Fraction -> {
            val axisY = baselineY - box.axisOffset
            val barMargin = 2f
            drawLine(
                color = ink,
                start = Offset(originX + barMargin, axisY),
                end = Offset(originX + box.width - barMargin, axisY),
                strokeWidth = box.barThickness,
                cap = StrokeCap.Round,
            )
            val gap = (box.ascent - box.axisOffset - box.barThickness / 2f - box.num.height).coerceAtLeast(2f)
            val numX = originX + (box.width - box.num.width) / 2f
            val numBaseline = axisY - box.barThickness / 2f - gap - box.num.descent
            drawMathBox(box.num, numX, numBaseline, ink)

            val denX = originX + (box.width - box.den.width) / 2f
            val denBaseline = axisY + box.barThickness / 2f + gap + box.den.ascent
            drawMathBox(box.den, denX, denBaseline, ink)
        }
        is MathBox.Sqrt -> {
            val bodyX = originX + box.radicalWidth
            drawMathBox(box.body, bodyX, baselineY, ink)
            val topY = baselineY - box.ascent + box.strokeWidth
            val bottomY = baselineY + box.body.descent
            val hookX = originX + box.radicalWidth * 0.25f
            val dipX = originX + box.radicalWidth * 0.62f
            val path = Path().apply {
                moveTo(hookX - 3f, baselineY - box.body.ascent * 0.15f)
                lineTo(hookX, baselineY - box.body.ascent * 0.22f)
                lineTo(dipX, bottomY)
                lineTo(bodyX - 2f, topY)
                lineTo(bodyX + box.body.width + 2f, topY)
            }
            drawPath(path, ink, style = Stroke(width = box.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
            box.index?.let { idxBox ->
                val idxBaseline = baselineY - box.body.ascent * 0.42f
                drawMathBox(idxBox, originX, idxBaseline, ink)
            }
        }
        is MathBox.Script -> {
            drawMathBox(box.base, originX, baselineY, ink)
            val sx = originX + box.base.width + 1f
            box.sup?.let { drawMathBox(it, sx, baselineY - box.supShift, ink) }
            box.sub?.let { drawMathBox(it, sx, baselineY + box.subShift, ink) }
        }
        is MathBox.BigOp -> {
            val opX = originX + (box.width - box.op.width) / 2f
            drawMathBox(box.op, opX, baselineY, ink)
            box.upper?.let { up ->
                val upX = originX + (box.width - up.width) / 2f
                val upBaseline = baselineY - box.op.ascent - box.gap - up.descent
                drawMathBox(up, upX, upBaseline, ink)
            }
            box.lower?.let { low ->
                val lowX = originX + (box.width - low.width) / 2f
                val lowBaseline = baselineY + box.op.descent + box.gap + low.ascent
                drawMathBox(low, lowX, lowBaseline, ink)
            }
        }
        is MathBox.Delimited -> {
            val topY = baselineY - box.ascent
            val bottomY = baselineY + box.descent
            var x = originX
            if (box.left != ".") {
                drawStretchedDelimiter(box.left, x, topY, bottomY, box.delimWidth, box.strokeWidth, ink)
                x += box.delimWidth
            }
            drawMathBox(box.body, x, baselineY, ink)
            x += box.body.width
            if (box.right != ".") {
                drawStretchedDelimiter(box.right, x, topY, bottomY, box.delimWidth, box.strokeWidth, ink)
            }
        }
        is MathBox.Matrix -> {
            val topY = baselineY - box.ascent
            val bottomY = baselineY + box.descent
            val leftDelim = matrixLeftDelim(box.environment)
            val rightDelim = matrixRightDelim(box.environment)
            var xStart = originX + 2f
            if (leftDelim != ".") {
                drawStretchedDelimiter(leftDelim, xStart, topY, bottomY, box.delimWidth, box.strokeWidth, ink)
                xStart += box.delimWidth
            }
            val leftAlign = box.environment == "cases" || box.environment == "aligned" || box.environment == "align"
            var cursorY = topY
            box.cells.forEachIndexed { rowIdx, row ->
                val rowAscent = box.rowAscents[rowIdx]
                val rowDescent = box.rowDescents[rowIdx]
                val rowBaseline = cursorY + rowAscent
                var colX = xStart
                row.forEachIndexed { colIdx, cell ->
                    val colW = box.colWidths.getOrElse(colIdx) { cell.width }
                    val cellX = if (leftAlign) colX else colX + (colW - cell.width) / 2f
                    drawMathBox(cell, cellX, rowBaseline, ink)
                    colX += colW + box.colGap
                }
                cursorY += rowAscent + rowDescent + box.rowGap
            }
            if (rightDelim != ".") {
                val rightX = originX + box.width - box.delimWidth - 2f
                drawStretchedDelimiter(rightDelim, rightX, topY, bottomY, box.delimWidth, box.strokeWidth, ink)
            }
        }
        is MathBox.Accent -> {
            drawMathBox(box.body, originX, baselineY, ink)
            val stroke = Stroke(width = box.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val x1 = originX + 1f
            val x2 = originX + box.body.width - 1f
            val cx = (x1 + x2) / 2f
            val topY = baselineY - box.body.ascent - box.accentHeight * 0.45f
            when (box.kind) {
                MathAccentKind.OVERLINE -> drawLine(ink, Offset(x1, topY), Offset(x2, topY), box.strokeWidth)
                MathAccentKind.UNDERLINE -> {
                    val uy = baselineY + box.body.descent + box.accentHeight * 0.45f
                    drawLine(ink, Offset(x1, uy), Offset(x2, uy), box.strokeWidth)
                }
                MathAccentKind.HAT -> {
                    val path = Path().apply {
                        moveTo(x1, topY + 3f)
                        lineTo(cx, topY - 3f)
                        lineTo(x2, topY + 3f)
                    }
                    drawPath(path, ink, style = stroke)
                }
                MathAccentKind.VEC -> {
                    drawLine(ink, Offset(x1, topY), Offset(x2, topY), box.strokeWidth)
                    val tip = Path().apply {
                        moveTo(x2 - 4f, topY - 2.5f)
                        lineTo(x2, topY)
                        lineTo(x2 - 4f, topY + 2.5f)
                    }
                    drawPath(tip, ink, style = stroke)
                }
                MathAccentKind.TILDE -> {
                    val path = Path().apply {
                        moveTo(x1, topY + 1.5f)
                        quadraticTo((x1 + cx) / 2f, topY - 3.5f, cx, topY)
                        quadraticTo((cx + x2) / 2f, topY + 3.5f, x2, topY - 1.5f)
                    }
                    drawPath(path, ink, style = stroke)
                }
                MathAccentKind.DOT -> drawCircle(ink, radius = max(1.5f, box.strokeWidth), center = Offset(cx, topY))
            }
        }
    }
}

/** 矢量绘制可随高度伸缩的括号/方括号/花括号/绝对值竖线。 */
private fun DrawScope.drawStretchedDelimiter(
    symbol: String,
    leftX: Float,
    topY: Float,
    bottomY: Float,
    width: Float,
    strokeWidth: Float,
    ink: Color,
) {
    val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val midY = (topY + bottomY) / 2f
    val xL = leftX + width * 0.25f
    val xM = leftX + width * 0.5f
    val xR = leftX + width * 0.78f
    when (symbol) {
        "(" -> {
            val path = Path().apply {
                moveTo(xR, topY)
                quadraticTo(xL - width * 0.15f, midY, xR, bottomY)
            }
            drawPath(path, ink, style = stroke)
        }
        ")" -> {
            val path = Path().apply {
                moveTo(xL, topY)
                quadraticTo(xR + width * 0.15f, midY, xL, bottomY)
            }
            drawPath(path, ink, style = stroke)
        }
        "[" -> {
            val path = Path().apply {
                moveTo(xR, topY)
                lineTo(xL, topY)
                lineTo(xL, bottomY)
                lineTo(xR, bottomY)
            }
            drawPath(path, ink, style = stroke)
        }
        "]" -> {
            val path = Path().apply {
                moveTo(xL, topY)
                lineTo(xR, topY)
                lineTo(xR, bottomY)
                lineTo(xL, bottomY)
            }
            drawPath(path, ink, style = stroke)
        }
        "{" -> {
            val path = Path().apply {
                moveTo(xR, topY)
                quadraticTo(xM, topY, xM, topY + (bottomY - topY) * 0.25f)
                lineTo(xM, midY - 4f)
                lineTo(xL, midY)
                lineTo(xM, midY + 4f)
                lineTo(xM, bottomY - (bottomY - topY) * 0.25f)
                quadraticTo(xM, bottomY, xR, bottomY)
            }
            drawPath(path, ink, style = stroke)
        }
        "}" -> {
            val path = Path().apply {
                moveTo(xL, topY)
                quadraticTo(xM, topY, xM, topY + (bottomY - topY) * 0.25f)
                lineTo(xM, midY - 4f)
                lineTo(xR, midY)
                lineTo(xM, midY + 4f)
                lineTo(xM, bottomY - (bottomY - topY) * 0.25f)
                quadraticTo(xM, bottomY, xL, bottomY)
            }
            drawPath(path, ink, style = stroke)
        }
        "|" -> drawLine(ink, Offset(xM, topY), Offset(xM, bottomY), strokeWidth)
        "‖" -> {
            drawLine(ink, Offset(xM - 2.2f, topY), Offset(xM - 2.2f, bottomY), strokeWidth)
            drawLine(ink, Offset(xM + 2.2f, topY), Offset(xM + 2.2f, bottomY), strokeWidth)
        }
        else -> drawLine(ink, Offset(xM, topY), Offset(xM, bottomY), strokeWidth)
    }
}

/** 按矩阵环境名称返回左外定界符。 */
private fun matrixLeftDelim(env: String): String = when (env) {
    "pmatrix" -> "("
    "bmatrix" -> "["
    "Bmatrix", "cases" -> "{"
    "vmatrix" -> "|"
    "Vmatrix" -> "‖"
    else -> "."
}

/** 按矩阵环境名称返回右外定界符。 */
private fun matrixRightDelim(env: String): String = when (env) {
    "pmatrix" -> ")"
    "bmatrix" -> "]"
    "Bmatrix" -> "}"
    "vmatrix" -> "|"
    "Vmatrix" -> "‖"
    else -> "."
}

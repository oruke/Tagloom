package com.oruke.tagloom.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 绘制标准向下箭头（用于下拉选择器等通用展开指示）。
 *
 * @param modifier 外部尺寸与布局修饰符。
 * @param color 线条颜色。
 * @param strokeWidth 线条粗细。
 */
@Composable
fun TagloomChevronDown(
    modifier: Modifier = Modifier.size(12.dp),
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    strokeWidth: Dp = 1.5.dp,
) {
    Canvas(modifier = modifier) {
        val stroke = strokeWidth.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.22f, h * 0.38f)
            lineTo(w * 0.5f, h * 0.66f)
            lineTo(w * 0.78f, h * 0.38f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * 绘制支持折叠/展开平滑旋转的圆角矢量 Chevron 图标。
 *
 * 几何图形以画布正中心为轴对称绘制，折叠态平滑旋转 `-90°` 指向右侧，展开态旋转回 `0°` 指向下方，
 * 避免使用随系统字体变化且尺寸偏小的 Unicode 字符。
 *
 * @param collapsed 当前是否处于折叠状态；为 `true` 时指向右，为 `false` 时指向下。
 * @param modifier 外部布局与缩放修饰符。
 * @param size 图标视觉尺寸，默认 `16.dp`。
 * @param color 线条颜色。
 * @param strokeWidth 线条粗细，默认 `1.85.dp`。
 */
@Composable
fun TagloomFoldChevron(
    collapsed: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    strokeWidth: Dp = 1.85.dp,
) {
    val rotation by animateFloatAsState(
        targetValue = if (collapsed) -90f else 0f,
        animationSpec = tween(durationMillis = 150),
    )
    Canvas(
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation },
    ) {
        val stroke = strokeWidth.toPx()
        val w = this.size.width
        val h = this.size.height
        // 顶点围绕 (0.5w, 0.5h) 对称分布，确保在 0° 与 -90° 旋转时重心均精准居中。
        val path = Path().apply {
            moveTo(w * 0.24f, h * 0.37f)
            lineTo(w * 0.50f, h * 0.63f)
            lineTo(w * 0.76f, h * 0.37f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

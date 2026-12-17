package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.math.LatexMathParser
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.updateMathCaption
import com.oruke.tagloom.editor.updateMathExpression

/**
 * 渲染原生 `math` 块级 LaTeX 数学公式编辑器。
 *
 * 默认居中展示纯 KMP Compose Canvas 矢量排版公式，点击公式区域或「编辑」按钮可展开实时预览的 LaTeX 源码框。
 *
 * @param state 编辑器状态。
 * @param block 当前公式 Block。
 * @param content 公式结构化载荷。
 */
@Composable
internal fun MathBlockEditor(
    state: TagloomEditorState,
    block: Block,
    content: MathBlockContent,
) {
    val parsed = remember(content.expression) { LatexMathParser.parse(content.expression) }
    var editing by remember(block.id) { mutableStateOf(content.expression.isBlank()) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("math-block-${block.id.value}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                ) {
                    Text(
                        text = "LaTeX",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .clickable { editing = !editing }
                        .testTag("math-toggle-edit-${block.id.value}"),
                    shape = RoundedCornerShape(5.dp),
                    color = if (editing) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
                ) {
                    Text(
                        text = if (editing) "完成编辑" else "编辑公式",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (editing) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }

            // 居中渲染的矢量公式画布（点击进入/退出源码编辑）。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { editing = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                MathPreviewSurface(content = content, parsed = parsed)
            }

            if (editing) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                        .padding(12.dp),
                ) {
                    BasicTextField(
                        value = content.expression,
                        onValueChange = { updated -> state.updateMathExpression(block.id, updated) },
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().testTag("math-source-${block.id.value}"),
                        decorationBox = { inner ->
                            if (content.expression.isEmpty()) {
                                Text(
                                    text = "输入 LaTeX 公式，如 \\frac{-b \\pm \\sqrt{b^2-4ac}}{2a}",
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    ),
                                )
                            }
                            inner()
                        },
                    )
                }
            }

            // 可选公式说明输入栏。
            val captionText = content.caption.plainText
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                BasicTextField(
                    value = captionText,
                    onValueChange = { updated -> state.updateMathCaption(block.id, updated) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().testTag("math-caption-${block.id.value}"),
                    decorationBox = { inner ->
                        if (captionText.isEmpty()) {
                            Text(
                                text = "添加公式说明（可选）...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                            )
                        }
                        inner()
                    },
                )
            }
        }
    }
}

/** 渲染纯公式预览视图（同时供编辑器与 AI WYSIWYG 原生 Diff 复用）。 */
@Composable
internal fun MathPreviewSurface(
    content: MathBlockContent,
    parsed: com.oruke.tagloom.core.math.MathParseResult = remember(content.expression) {
        LatexMathParser.parse(content.expression)
    },
    baseFontSizeSp: Float = 19f,
) {
    val root = parsed.root
    if (root != null) {
        LatexMathCanvas(root = root, baseFontSizeSp = baseFontSizeSp)
    } else {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = parsed.errorMessage ?: "公式语法错误",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            if (content.expression.isNotBlank()) {
                Text(
                    text = content.expression,
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant),
                )
            }
        }
    }
}

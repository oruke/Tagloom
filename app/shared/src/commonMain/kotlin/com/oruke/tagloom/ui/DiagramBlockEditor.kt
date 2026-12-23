package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.diagram.MermaidParser
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.DiagramEngines
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.updateDiagramCaption
import com.oruke.tagloom.editor.updateDiagramSource

/** Mermaid 图表块编辑器视图模式。 */
private enum class DiagramViewMode {
    /** 纯渲染图预览。 */
    PREVIEW,

    /** 源码与渲染图分栏对照。 */
    SPLIT,

    /** 纯源码编辑。 */
    SOURCE,
}

/**
 * 渲染原生 `diagram`（Mermaid）交互式编辑器。
 *
 * 支持「预览 / 分栏 / 源码」三态切换、离线矢量渲染 7 类高频 Mermaid 图种、
 * 未知或语法错误时带精确行号降级回源码，以及一键复制源码和可选图注。
 *
 * @param state 编辑器状态。
 * @param block 当前图表 Block。
 * @param content 图表载荷。
 */
@Composable
internal fun DiagramBlockEditor(
    state: TagloomEditorState,
    block: Block,
    content: DiagramBlockContent,
) {
    val parsed = remember(content.engine, content.source) {
        if (content.engine == DiagramEngines.MERMAID) MermaidParser.parse(content.source) else null
    }
    var viewMode by remember(block.id) {
        mutableStateOf(if (content.source.isBlank()) DiagramViewMode.SPLIT else DiagramViewMode.PREVIEW)
    }
    var copied by remember(block.id, content.source) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1_600L)
            copied = false
        }
    }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diagram-block-${block.id.value}"),
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(tagloomPanelContainerColor())
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                ) {
                    Text(
                        text = content.engine.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                parsed?.diagram?.displayTypeName?.let { typeName ->
                    Text(
                        text = typeName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                DiagramModePill("预览", viewMode == DiagramViewMode.PREVIEW, "diagram-mode-preview-${block.id.value}") {
                    viewMode = DiagramViewMode.PREVIEW
                }
                DiagramModePill("分栏", viewMode == DiagramViewMode.SPLIT, "diagram-mode-split-${block.id.value}") {
                    viewMode = DiagramViewMode.SPLIT
                }
                DiagramModePill("源码", viewMode == DiagramViewMode.SOURCE, "diagram-mode-source-${block.id.value}") {
                    viewMode = DiagramViewMode.SOURCE
                }
                Text(
                    text = if (copied) "✓ 已复制" else "复制",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .tagloomHandPointer()
                        .clickable {
                            clipboard.setText(AnnotatedString(content.source))
                            copied = true
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val wideEnoughForSplit = maxWidth >= 560.dp
                when (viewMode) {
                    DiagramViewMode.PREVIEW -> DiagramPreviewSurface(content, parsed)
                    DiagramViewMode.SOURCE -> DiagramSourceField(block, content, state)
                    DiagramViewMode.SPLIT -> {
                        if (wideEnoughForSplit) {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Box(Modifier.weight(0.45f)) {
                                    DiagramSourceField(block, content, state)
                                }
                                Box(Modifier.weight(0.55f)) {
                                    DiagramPreviewSurface(content, parsed)
                                }
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                DiagramSourceField(block, content, state)
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                DiagramPreviewSurface(content, parsed)
                            }
                        }
                    }
                }
            }

            // 可选图注输入栏。
            val captionText = content.caption.plainText
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                BasicTextField(
                    value = captionText,
                    onValueChange = { updated -> state.updateDiagramCaption(block.id, updated) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().testTag("diagram-caption-${block.id.value}"),
                    decorationBox = { inner ->
                        if (captionText.isEmpty()) {
                            Text(
                                text = "添加图表说明（可选）...",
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

/** 渲染图表预览区，解析失败或未知引擎时优雅降级显示源码与精确行号提示。 */
@Composable
internal fun DiagramPreviewSurface(
    content: DiagramBlockContent,
    parsed: com.oruke.tagloom.core.diagram.MermaidParseResult? = remember(content.engine, content.source) {
        if (content.engine == DiagramEngines.MERMAID) MermaidParser.parse(content.source) else null
    },
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val diagram = parsed?.diagram
        if (diagram != null) {
            MermaidDiagramCanvas(diagram = diagram)
        } else {
            val message = when {
                content.engine != DiagramEngines.MERMAID ->
                    "当前离线版本暂不支持 ${content.engine} 引擎渲染，已保留原始源码"
                else -> parsed?.errorMessage ?: "图表语法解析失败，已回退源码展示"
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            if (content.source.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = content.source,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
    }
}

/** 渲染等宽 Mermaid 源码编辑输入框。 */
@Composable
private fun DiagramSourceField(
    block: Block,
    content: DiagramBlockContent,
    state: TagloomEditorState,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
            .padding(12.dp),
    ) {
        BasicTextField(
            value = content.source,
            onValueChange = { updated -> state.updateDiagramSource(block.id, updated) },
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().testTag("diagram-source-${block.id.value}"),
            decorationBox = { inner ->
                if (content.source.isEmpty()) {
                    Text(
                        text = "flowchart LR\n  A[开始] --> B[结束]",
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

/** 渲染模式切换胶囊按钮。 */
@Composable
private fun DiagramModePill(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = RoundedCornerShape(5.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

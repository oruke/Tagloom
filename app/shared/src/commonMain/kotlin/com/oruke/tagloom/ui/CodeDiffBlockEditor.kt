package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.diff.CodeDiffEngine
import com.oruke.tagloom.core.diff.CodeDiffHighlightRange
import com.oruke.tagloom.core.diff.CodeDiffLineKind
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.updateCodeDiffContent

/**
 * 渲染原生 `code-diff` 静态代码/配置对比块。
 *
 * 宽屏（`>= 640.dp`）默认 Split 双栏对照且可随时切换 Unified 单栏；
 * 窄屏（`< 640.dp` / Android 竖屏）自动退化为 Unified 单栏红绿行级+行内高亮对比；
 * 支持点击「编辑原文」维护 Before/After 与双侧标签，以及一键复制改造后完整代码。
 *
 * @param state 编辑器状态。
 * @param block 当前代码对比 Block。
 * @param content 结构化代码对比载荷。
 */
@Composable
internal fun CodeDiffBlockEditor(
    state: TagloomEditorState,
    block: Block,
    content: CodeDiffBlockContent,
) {
    var preferSplit by remember(block.id) { mutableStateOf(true) }
    var editing by remember(block.id) { mutableStateOf(content.before.isEmpty() && content.after.isEmpty()) }
    var copied by remember(block.id, content.after) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1_600L)
            copied = false
        }
    }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val diff = remember(content.before, content.after) { CodeDiffEngine.compute(content.before, content.after) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("code-diff-block-${block.id.value}"),
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val canSplit = maxWidth >= 640.dp
            val useSplit = canSplit && preferSplit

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
                            text = content.language?.takeIf(String::isNotBlank)?.uppercase() ?: "DIFF",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = "+${diff.addedCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF15803D),
                    )
                    Text(
                        text = "-${diff.removedCount}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFB91C1C),
                    )
                    Spacer(Modifier.weight(1f))
                    if (canSplit && !editing) {
                        CodeDiffHeaderPill(
                            label = if (useSplit) "双栏" else "单栏",
                            selected = true,
                            tag = "code-diff-layout-toggle-${block.id.value}",
                            onClick = { preferSplit = !preferSplit },
                        )
                    }
                    CodeDiffHeaderPill(
                        label = if (editing) "完成编辑" else "编辑原文",
                        selected = editing,
                        tag = "code-diff-edit-toggle-${block.id.value}",
                        onClick = { editing = !editing },
                    )
                    CodeDiffHeaderPill(
                        label = if (copied) "✓ 已复制" else "复制新代码",
                        selected = copied,
                        tag = "code-diff-copy-after-${block.id.value}",
                        onClick = {
                            clipboard.setText(AnnotatedString(content.after))
                            copied = true
                        },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                if (editing) {
                    CodeDiffSourceEditors(block, content, state, canSplit)
                } else {
                    CodeDiffRenderedBody(
                        content = content,
                        diff = diff,
                        useSplit = useSplit,
                        blockIdTag = block.id.value,
                    )
                }
            }
        }
    }
}

/**
 * 渲染只读响应式代码差异主体（同时供正文编辑块与 AI 原生 Diff 预览复用）。
 */
@Composable
internal fun CodeDiffRenderedBody(
    content: CodeDiffBlockContent,
    diff: com.oruke.tagloom.core.diff.CodeDiffResult = remember(content.before, content.after) {
        CodeDiffEngine.compute(content.before, content.after)
    },
    useSplit: Boolean,
    blockIdTag: String,
) {
    val isDark = MaterialTheme.colorScheme.surface.red < 0.35f
    val addedRowBg = if (isDark) Color(0x2E22C55E) else Color(0x1F16A34A)
    val addedInlineBg = if (isDark) Color(0x5E22C55E) else Color(0x4516A34A)
    val removedRowBg = if (isDark) Color(0x30EF4444) else Color(0x1FDC2626)
    val removedInlineBg = if (isDark) Color(0x60EF4444) else Color(0x45DC2626)
    val emptySlotBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    val monoStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val lineNumStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 10.5.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        textAlign = TextAlign.End,
    )

    if (useSplit) {
        Column(modifier = Modifier.fillMaxWidth().testTag("code-diff-split-$blockIdTag")) {
            // 双栏标题头（改前 / 改后）。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = content.beforeLabel?.takeIf(String::isNotBlank) ?: "改造前",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = content.afterLabel?.takeIf(String::isNotBlank) ?: "改造后",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            diff.splitRows.forEach { row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    val leftBg = when (row.beforeKind) {
                        CodeDiffLineKind.REMOVED -> removedRowBg
                        null -> emptySlotBg
                        else -> Color.Transparent
                    }
                    val rightBg = when (row.afterKind) {
                        CodeDiffLineKind.ADDED -> addedRowBg
                        null -> emptySlotBg
                        else -> Color.Transparent
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .background(leftBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = row.beforeLineNumber?.toString().orEmpty(),
                            style = lineNumStyle,
                            modifier = Modifier.width(26.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = highlightDiffLine(row.beforeText.orEmpty(), row.beforeHighlights, removedInlineBg),
                            style = monoStyle,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .background(rightBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = row.afterLineNumber?.toString().orEmpty(),
                            style = lineNumStyle,
                            modifier = Modifier.width(26.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = highlightDiffLine(row.afterText.orEmpty(), row.afterHighlights, addedInlineBg),
                            style = monoStyle,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val minUnifiedWidth = maxWidth
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("code-diff-unified-$blockIdTag"),
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(min = minUnifiedWidth)
                        .width(IntrinsicSize.Max),
                ) {
                    if (!content.beforeLabel.isNullOrBlank() || !content.afterLabel.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${content.beforeLabel ?: "旧"} → ${content.afterLabel ?: "新"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    }
                    diff.unifiedRows.forEach { row ->
                        val bg = when (row.kind) {
                            CodeDiffLineKind.ADDED -> addedRowBg
                            CodeDiffLineKind.REMOVED -> removedRowBg
                            CodeDiffLineKind.CONTEXT -> Color.Transparent
                        }
                        val marker = when (row.kind) {
                            CodeDiffLineKind.ADDED -> "+"
                            CodeDiffLineKind.REMOVED -> "-"
                            CodeDiffLineKind.CONTEXT -> " "
                        }
                        val markerColor = when (row.kind) {
                            CodeDiffLineKind.ADDED -> Color(0xFF15803D)
                            CodeDiffLineKind.REMOVED -> Color(0xFFB91C1C)
                            CodeDiffLineKind.CONTEXT -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        }
                        val inlineBg = if (row.kind == CodeDiffLineKind.ADDED) addedInlineBg else removedInlineBg
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(row.beforeLineNumber?.toString().orEmpty(), style = lineNumStyle, modifier = Modifier.width(24.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(row.afterLineNumber?.toString().orEmpty(), style = lineNumStyle, modifier = Modifier.width(24.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = marker,
                                style = monoStyle.copy(fontWeight = FontWeight.Bold, color = markerColor),
                                modifier = Modifier.width(12.dp),
                            )
                            Text(
                                text = highlightDiffLine(row.text, row.highlights, inlineBg),
                                style = monoStyle,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 渲染 Before/After 与可选语言/标签的双源编辑面板。 */
@Composable
private fun CodeDiffSourceEditors(
    block: Block,
    content: CodeDiffBlockContent,
    state: TagloomEditorState,
    wide: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompactDiffInput(
                label = "语言",
                value = content.language.orEmpty(),
                placeholder = "如 bash / kotlin / yaml",
                onValueChange = { v -> state.updateCodeDiffContent(block.id) { it.copy(language = v.trim().ifEmpty { null }) } },
                modifier = Modifier.weight(1f),
            )
            CompactDiffInput(
                label = "改前标签",
                value = content.beforeLabel.orEmpty(),
                placeholder = "改造前",
                onValueChange = { v -> state.updateCodeDiffContent(block.id) { it.copy(beforeLabel = v.ifBlank { null }) } },
                modifier = Modifier.weight(1f),
            )
            CompactDiffInput(
                label = "改后标签",
                value = content.afterLabel.orEmpty(),
                placeholder = "改造后",
                onValueChange = { v -> state.updateCodeDiffContent(block.id) { it.copy(afterLabel = v.ifBlank { null }) } },
                modifier = Modifier.weight(1f),
            )
        }
        val beforeBox: @Composable (Modifier) -> Unit = { mod ->
            DiffMultilineSourceBox(
                title = "改前源码 (Before)",
                value = content.before,
                tag = "code-diff-before-${block.id.value}",
                onValueChange = { updated -> state.updateCodeDiffContent(block.id) { it.copy(before = updated) } },
                modifier = mod,
            )
        }
        val afterBox: @Composable (Modifier) -> Unit = { mod ->
            DiffMultilineSourceBox(
                title = "改后源码 (After)",
                value = content.after,
                tag = "code-diff-after-${block.id.value}",
                onValueChange = { updated -> state.updateCodeDiffContent(block.id) { it.copy(after = updated) } },
                modifier = mod,
            )
        }
        if (wide) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                beforeBox(Modifier.weight(1f))
                afterBox(Modifier.weight(1f))
            }
        } else {
            beforeBox(Modifier.fillMaxWidth())
            afterBox(Modifier.fillMaxWidth())
        }
    }
}

/** 构造带行内精准字符高亮的 AnnotatedString。 */
private fun highlightDiffLine(
    text: String,
    ranges: List<CodeDiffHighlightRange>,
    highlightColor: Color,
): AnnotatedString = buildAnnotatedString {
    append(text)
    ranges.forEach { range ->
        val s = range.start.coerceIn(0, text.length)
        val e = range.endExclusive.coerceIn(s, text.length)
        if (e > s) {
            addStyle(SpanStyle(background = highlightColor, fontWeight = FontWeight.Medium), s, e)
        }
    }
}

/** 渲染紧凑单行元数据输入框。 */
@Composable
private fun CompactDiffInput(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (value.isEmpty()) {
                            Text(placeholder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                        }
                        inner()
                    },
                )
            }
        }
    }
}

/** 渲染多行代码编辑框。 */
@Composable
private fun DiffMultilineSourceBox(
    title: String,
    value: String,
    tag: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(8.dp)) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().testTag(tag),
                )
            }
        }
    }
}

/** 渲染 Diff 头部操作胶囊按钮。 */
@Composable
private fun CodeDiffHeaderPill(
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
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

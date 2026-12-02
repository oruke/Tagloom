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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AgentVerifiedTextSegment
import com.oruke.tagloom.core.ai.SourceLedger
import com.oruke.tagloom.ui.code.CodeLanguageCatalog
import com.oruke.tagloom.ui.code.CodeSyntaxHighlighter
import com.oruke.tagloom.ui.code.CodeSyntaxPalette
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_md_code_copied
import tagloom.app.shared.generated.resources.agent_md_code_copy
import tagloom.app.shared.generated.resources.agent_md_code_plain
import tagloom.app.shared.generated.resources.ic_copy

/**
 * 将 Agent 助手回复的 GFM Markdown 渲染为原生层次化 Compose 视图。
 *
 * 完整支持标题、粗体/斜体/删除线/行内代码/可点击安全超链接、有序/无序/任务列表、引用块、分割线、
 * 可横向滚动的 GFM 表格、复用 [CodeSyntaxHighlighter] 的语法高亮+一键复制围栏代码块、正文划词复制，
 * 并无缝保留 `SourceLedger` `[1]` 防幻觉笔记角标与流式未闭合块平滑渲染。
 *
 * @param messageId 当前消息唯一 ID（用于生成稳定内联组件键与测试标识）。
 * @param markdown 消息完整或流式进行中的 Markdown 文本。
 * @param sources 已登记的防幻觉本地笔记来源台账列表。
 * @param citationStatuses 各来源角标与当前笔记实时核对状态映射。
 * @param isStreaming 当前消息是否正处于流式输出中。
 * @param onJumpToCitation 点击笔记角标跳转到对应笔记或段落的回调。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun AgentMarkdownContent(
    messageId: String,
    markdown: String,
    sources: List<AgentSourceEntry>,
    citationStatuses: Map<Int, AgentCitationStatus>,
    isStreaming: Boolean,
    onJumpToCitation: (AgentSourceEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { AgentMarkdownParser.parseBlocks(markdown) }
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val codePalette = if (isDark) CodeSyntaxPalette.Dark else CodeSyntaxPalette.Light

    SelectionContainer(modifier = modifier.fillMaxWidth().testTag("agent-markdown-body-$messageId")) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            blocks.forEachIndexed { blockIdx, block ->
                val isLastBlock = blockIdx == blocks.lastIndex
                val showTrailingCursor = isStreaming && isLastBlock
                when (block) {
                    is AgentMarkdownBlock.Heading -> {
                        val headingStyle = when (block.level) {
                            1 -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                            2 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                            3 -> MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                            else -> MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        }
                        MarkdownInlineText(
                            keyPrefix = "$messageId-h-$blockIdx",
                            rawMarkdown = block.content,
                            sources = sources,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                            style = headingStyle,
                            showStreamingCursor = showTrailingCursor,
                            modifier = Modifier.padding(top = if (blockIdx == 0) 0.dp else 4.dp),
                        )
                    }

                    is AgentMarkdownBlock.CodeBlock -> {
                        MarkdownFencedCodeCard(
                            blockIndex = blockIdx,
                            messageId = messageId,
                            language = block.language,
                            code = block.code,
                            palette = codePalette,
                            isStreamingUnclosed = isStreaming && !block.closed,
                        )
                    }

                    is AgentMarkdownBlock.BlockQuote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(vertical = 6.dp, horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                            )
                            MarkdownInlineText(
                                keyPrefix = "$messageId-q-$blockIdx",
                                rawMarkdown = block.content,
                                sources = sources,
                                citationStatuses = citationStatuses,
                                onJumpToCitation = onJumpToCitation,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                showStreamingCursor = showTrailingCursor,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    is AgentMarkdownBlock.ListBlock -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            block.items.forEachIndexed { itemIdx, item ->
                                val isLastItem = showTrailingCursor && itemIdx == block.items.lastIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = (item.indentLevel * 14).dp),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = item.marker,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (item.checked == true) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (item.checked == true) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.widthIn(min = 14.dp),
                                    )
                                    MarkdownInlineText(
                                        keyPrefix = "$messageId-l-$blockIdx-$itemIdx",
                                        rawMarkdown = item.content,
                                        sources = sources,
                                        citationStatuses = citationStatuses,
                                        onJumpToCitation = onJumpToCitation,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            textDecoration = if (item.checked == true) {
                                                TextDecoration.LineThrough
                                            } else {
                                                TextDecoration.None
                                            },
                                        ),
                                        showStreamingCursor = isLastItem,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    is AgentMarkdownBlock.Table -> {
                        MarkdownGfmTableCard(
                            keyPrefix = "$messageId-t-$blockIdx",
                            table = block,
                            sources = sources,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                        )
                    }

                    AgentMarkdownBlock.HorizontalRule -> {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }

                    is AgentMarkdownBlock.Paragraph -> {
                        MarkdownInlineText(
                            keyPrefix = "$messageId-p-$blockIdx",
                            rawMarkdown = block.content,
                            sources = sources,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                            style = MaterialTheme.typography.bodyMedium,
                            showStreamingCursor = showTrailingCursor,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染支持语法高亮、语言标签与一键复制按钮的围栏代码块卡片。
 *
 * @param blockIndex 代码块在消息中的序号。
 * @param messageId 所属消息 ID。
 * @param language Markdown 声明的语言别名。
 * @param code 代码正文文本。
 * @param palette 与当前明暗主题匹配的词法高亮配色。
 * @param isStreamingUnclosed 是否处于流式尚未闭合的生成中状态。
 */
@Suppress("DEPRECATION")
@Composable
private fun MarkdownFencedCodeCard(
    blockIndex: Int,
    messageId: String,
    language: String?,
    code: String,
    palette: CodeSyntaxPalette,
    isStreamingUnclosed: Boolean,
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(messageId, blockIndex) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600L)
            copied = false
        }
    }
    val languageLabel = remember(language) {
        CodeLanguageCatalog.displayName(language) ?: language?.takeIf { it.isNotBlank() }
    } ?: stringResource(Res.string.agent_md_code_plain)
    val highlighted = remember(code, language, palette) {
        CodeSyntaxHighlighter.highlight(code, language, palette)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-md-codeblock-$messageId-$blockIndex"),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 顶部极简语言与一键复制栏（使用 DisableSelection 防止划词复制正文时误选语言名与按钮文字）
            DisableSelection {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isStreamingUnclosed) "$languageLabel · …" else languageLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .clickable {
                                runCatching { clipboard.setText(AnnotatedString(code)) }
                                copied = true
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("agent-md-code-copy-$messageId-$blockIndex"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_copy),
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(if (copied) Res.string.agent_md_code_copied else Res.string.agent_md_code_copy),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = highlighted,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            }
        }
    }
}

/**
 * 渲染支持横向滚动与列对齐的 GFM 表格卡片。
 *
 * @param keyPrefix 内联组件键前缀。
 * @param table 已解析的 GFM 表格数据。
 * @param sources 防幻觉本地笔记来源台账。
 * @param citationStatuses 角标实时核对状态映射。
 * @param onJumpToCitation 点击笔记角标回调。
 */
@Composable
private fun MarkdownGfmTableCard(
    keyPrefix: String,
    table: AgentMarkdownBlock.Table,
    sources: List<AgentSourceEntry>,
    citationStatuses: Map<Int, AgentCitationStatus>,
    onJumpToCitation: (AgentSourceEntry) -> Unit,
) {
    // 为每一列计算表头与全部数据行共享的确定性列宽，避免 horizontalScroll 内 IntrinsicSize 坍塌
    val colWidths = remember(table) {
        table.headers.indices.map { col ->
            val maxChars = maxOf(
                table.headers.getOrNull(col)?.length ?: 0,
                table.rows.maxOfOrNull { row -> row.getOrNull(col)?.length ?: 0 } ?: 0,
            )
            (maxChars * 9 + 36).coerceIn(116, 260).dp
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val rawTotal = colWidths.fold(0.dp) { acc, w -> acc + w }
            val scale = if (rawTotal > 0.dp && rawTotal < maxWidth) maxWidth / rawTotal else 1f
            val finalWidths = colWidths.map { it * scale }
            val tableWidth = finalWidths.fold(0.dp) { acc, w -> acc + w }
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Column(Modifier.width(tableWidth)) {
                    // 表头行
                    Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                        table.headers.forEachIndexed { colIdx, headerText ->
                            val textAlign = table.alignments.getOrNull(colIdx).toTextAlign()
                            Box(
                                modifier = Modifier
                                    .width(finalWidths[colIdx])
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                MarkdownInlineText(
                                    keyPrefix = "$keyPrefix-th-$colIdx",
                                    rawMarkdown = headerText,
                                    sources = sources,
                                    citationStatuses = citationStatuses,
                                    onJumpToCitation = onJumpToCitation,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = textAlign,
                                    ),
                                    showStreamingCursor = false,
                                    fillWidth = true,
                                )
                            }
                        }
                    }
                    // 数据行
                    table.rows.forEachIndexed { rowIdx, rowCells ->
                        HorizontalDivider(
                            modifier = Modifier.width(tableWidth),
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        Row(modifier = Modifier.fillMaxWidth()) {
                            rowCells.forEachIndexed { colIdx, cellText ->
                                val textAlign = table.alignments.getOrNull(colIdx).toTextAlign()
                                Box(
                                    modifier = Modifier
                                        .width(finalWidths.getOrElse(colIdx) { 140.dp })
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                ) {
                                    MarkdownInlineText(
                                        keyPrefix = "$keyPrefix-td-$rowIdx-$colIdx",
                                        rawMarkdown = cellText,
                                        sources = sources,
                                        citationStatuses = citationStatuses,
                                        onJumpToCitation = onJumpToCitation,
                                        style = MaterialTheme.typography.bodySmall.copy(textAlign = textAlign),
                                        showStreamingCursor = false,
                                        fillWidth = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 将一段含行内 Markdown 语法与 `[1]` 笔记核验角标的文本渲染为富文本 [Text]。
 *
 * 先通过 [SourceLedger.parseSegments] 拆分受保护的笔记引用角标，再对普通文本片段做行内 Markdown 富文本样式化，
 * 确保行内代码、粗斜体、安全外链与 `[1]` 悬浮核验角标完美共存、互不干扰。
 *
 * @param keyPrefix 内联组件稳定键前缀。
 * @param rawMarkdown 行内 Markdown 原文。
 * @param sources 本回合登记的防幻觉本地笔记来源。
 * @param citationStatuses 角标实时核对状态映射。
 * @param onJumpToCitation 点击笔记角标回调。
 * @param style 基础排版样式。
 * @param showStreamingCursor 是否在末尾附着流式脉冲光标字符。
 * @param modifier 外部修饰符。
 */
@Composable
private fun MarkdownInlineText(
    keyPrefix: String,
    rawMarkdown: String,
    sources: List<AgentSourceEntry>,
    citationStatuses: Map<Int, AgentCitationStatus>,
    onJumpToCitation: (AgentSourceEntry) -> Unit,
    style: TextStyle,
    showStreamingCursor: Boolean,
    fillWidth: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val inlineCodeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val inlineCodeFg = MaterialTheme.colorScheme.onSurface
    val segments = remember(rawMarkdown, sources) { SourceLedger.parseSegments(rawMarkdown, sources) }

    val inlineMap = mutableMapOf<String, InlineTextContent>()
    val annotated = buildAnnotatedString {
        segments.forEachIndexed { segIdx, segment ->
            when (segment) {
                is AgentVerifiedTextSegment.PlainText -> {
                    val parts = AgentMarkdownParser.parseInline(segment.text)
                    parts.forEach { part ->
                        when (part) {
                            is MarkdownInlinePart.Text -> append(part.text)
                            is MarkdownInlinePart.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                append(part.text)
                            }
                            is MarkdownInlinePart.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                                append(part.text)
                            }
                            is MarkdownInlinePart.BoldItalic -> withStyle(
                                SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic),
                            ) {
                                append(part.text)
                            }
                            is MarkdownInlinePart.Strike -> withStyle(
                                SpanStyle(textDecoration = TextDecoration.LineThrough),
                            ) {
                                append(part.text)
                            }
                            is MarkdownInlinePart.InlineCode -> withStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    background = inlineCodeBg,
                                    color = inlineCodeFg,
                                    fontSize = 13.sp,
                                ),
                            ) {
                                append(" ${part.code} ")
                            }
                            is MarkdownInlinePart.Link -> {
                                withLink(
                                    LinkAnnotation.Url(
                                        url = part.url,
                                        styles = TextLinkStyles(
                                            style = SpanStyle(
                                                color = primaryColor,
                                                textDecoration = TextDecoration.Underline,
                                            ),
                                        ),
                                        linkInteractionListener = {
                                            runCatching { uriHandler.openUri(part.url) }
                                        },
                                    ),
                                ) {
                                    append(part.label)
                                }
                            }
                        }
                    }
                }
                is AgentVerifiedTextSegment.VerifiedCitation -> {
                    val inlineId = "cite-$keyPrefix-$segIdx"
                    val widthSp = (22 + segment.sourceIndex.toString().length * 7).sp
                    inlineMap[inlineId] = InlineTextContent(
                        Placeholder(
                            width = widthSp,
                            height = 20.sp,
                            placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
                        ),
                    ) {
                        // 隔离角标及其悬停 Popup，避免外层 SelectionContainer 跨 Popup 层级换算坐标时抛出异常
                        DisableSelection {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CitationBadgeWithPreview(
                                    keySuffix = "$keyPrefix-$segIdx",
                                    entry = segment.entry,
                                    status = citationStatuses[segment.sourceIndex] ?: AgentCitationStatus.VERIFIED,
                                    onJumpToCitation = onJumpToCitation,
                                )
                            }
                        }
                    }
                    appendInlineContent(inlineId, "[${segment.sourceIndex}]")
                }
            }
        }
        if (showStreamingCursor) {
            withStyle(SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)) {
                append(" ▍")
            }
        }
    }

    Text(
        text = annotated,
        inlineContent = inlineMap,
        modifier = if (fillWidth) modifier.fillMaxWidth() else modifier,
        style = style,
        color = if (style.color == androidx.compose.ui.graphics.Color.Unspecified) {
            MaterialTheme.colorScheme.onSurface
        } else {
            style.color
        },
    )
}

/**
 * 将表格列对齐枚举映射为 Compose [TextAlign]。
 *
 * @return 对应的文本对齐属性。
 */
private fun MarkdownTableAlign?.toTextAlign(): TextAlign = when (this) {
    MarkdownTableAlign.CENTER -> TextAlign.Center
    MarkdownTableAlign.RIGHT -> TextAlign.End
    MarkdownTableAlign.LEFT, null -> TextAlign.Start
}

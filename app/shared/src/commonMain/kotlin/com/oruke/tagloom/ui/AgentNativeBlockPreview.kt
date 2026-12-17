package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.BaseTableBooleanCell
import com.oruke.tagloom.core.model.BaseTableColumn
import com.oruke.tagloom.core.model.BaseTableRow
import com.oruke.tagloom.core.model.BaseTableScalarCell
import com.oruke.tagloom.core.model.BaseTableTextCell
import com.oruke.tagloom.core.model.BlockDraft
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.ColumnBlockContent
import com.oruke.tagloom.core.model.ColumnsBlockContent
import com.oruke.tagloom.core.model.DatabaseBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.DividerBlockContent
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.NoteReferenceDisplayModes
import com.oruke.tagloom.core.model.BlockAttributeKeys
import kotlinx.serialization.json.JsonPrimitive
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.TabBlockContent
import com.oruke.tagloom.core.model.TabsBlockContent
import com.oruke.tagloom.core.model.TodoBlockContent
import com.oruke.tagloom.core.model.UnknownBlockContent
import org.jetbrains.compose.resources.stringResource

/**
 * 以 Tagloom 原生块样式所见即所得（WYSIWYG）地渲染只读 [BlockDraft] 树，专供 IDEA 双模原位 Diff 审阅面板使用。
 *
 * 复用编辑器的 [RichText.toAnnotatedString] 与 [rememberCalloutToneStyle]，保证审阅预览与落盘后编辑器视觉 100% 一致，
 * 绝不把原生 `callout`、`tabs`、`base-table` 或 `RichText.runs` 压扁回 Markdown。
 *
 * @param drafts 待渲染的顶层原生块草稿列表。
 * @param mutedOld 是否以旧内容柔和样式呈现（用于 Diff 删除侧对照）。
 * @param modifier 外层布局修饰符。
 */
@Composable
internal fun AgentNativeBlockPreview(
    drafts: List<BlockDraft>,
    mutedOld: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (mutedOld) 0.78f else 1f)
            .testTag(if (mutedOld) "agent-native-diff-old" else "agent-native-diff-new"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NativeBlockDraftList(drafts = drafts, depth = 0)
    }
}

/** 递归渲染同级原生 [BlockDraft] 列表，并自动为连续有序列表维护可读编号。 */
@Composable
private fun NativeBlockDraftList(
    drafts: List<BlockDraft>,
    depth: Int,
) {
    var numberedCounter = 0
    drafts.forEach { draft ->
        if (draft.type == BlockTypes.NUMBERED_LIST) {
            numberedCounter += 1
        } else {
            numberedCounter = 0
        }
        NativeBlockDraftItem(
            draft = draft,
            depth = depth,
            numberedOrdinal = numberedCounter,
        )
    }
}

/** 渲染单个原生 [BlockDraft] 节点及其递归嵌套子块。 */
@Composable
private fun NativeBlockDraftItem(
    draft: BlockDraft,
    depth: Int,
    numberedOrdinal: Int,
) {
    val indentPadding = (depth * 16).dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indentPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (val content = draft.content) {
            is HeadingBlockContent -> {
                val style = when (content.level) {
                    1 -> MaterialTheme.typography.titleLarge
                    2 -> MaterialTheme.typography.titleMedium
                    else -> MaterialTheme.typography.titleSmall
                }
                Text(
                    text = content.richText.toAnnotatedString(),
                    style = style,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            is TodoBlockContent -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = if (content.checked) "☑" else "☐",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (content.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = content.richText.toAnnotatedString(),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            textDecoration = if (content.checked) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = if (content.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            is RichTextBlockContent -> when (draft.type) {
                BlockTypes.BULLETED_LIST -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = content.richText.toAnnotatedString(),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                BlockTypes.NUMBERED_LIST -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "${numberedOrdinal.coerceAtLeast(1)}.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = content.richText.toAnnotatedString(),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                BlockTypes.QUOTE -> {
                    val accent = MaterialTheme.colorScheme.primary
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .drawBehind {
                                drawRect(
                                    color = accent,
                                    topLeft = Offset.Zero,
                                    size = Size(3.dp.toPx(), size.height),
                                )
                            }
                            .padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        Text(
                            text = content.richText.toAnnotatedString(),
                            style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                else -> {
                    Text(
                        text = content.richText.toAnnotatedString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            is CalloutBlockContent -> {
                NativeCalloutDraftCard(content = content, children = draft.children)
                return
            }

            is CodeBlockContent -> {
                NativeCodeDraftCard(content = content)
            }

            is DiagramBlockContent -> {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    DiagramPreviewSurface(content = content)
                }
            }

            is MathBlockContent -> {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
                        MathPreviewSurface(content = content, baseFontSizeSp = 17f)
                    }
                }
            }

            is CodeDiffBlockContent -> {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    CodeDiffRenderedBody(content = content, useSplit = false, blockIdTag = "preview-${draft.hashCode()}")
                }
            }

            ColumnsBlockContent -> {
                NativeColumnsDraftPreview(columns = draft.children)
                return
            }

            is ColumnBlockContent -> {
                NativeBlockDraftList(drafts = draft.children, depth = depth)
                return
            }

            DividerBlockContent -> {
                HorizontalDivider(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }

            TabsBlockContent -> {
                NativeTabsDraftPreview(tabs = draft.children)
                return
            }

            is TabBlockContent -> {
                Text(
                    text = content.title.toAnnotatedString(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            is BaseTableBlockContent -> {
                NativeBaseTableDraftPreview(table = content)
            }

            is NoteReferenceBlockContent -> {
                val mode = (draft.attributes[BlockAttributeKeys.REFERENCE_DISPLAY] as? JsonPrimitive)?.content
                val prefix = if (mode == NoteReferenceDisplayModes.EMBED) "嵌入引用" else "关联笔记"
                NativeBadgeChip(label = "$prefix · ${content.noteId.value.take(10)}")
            }

            is AttachmentBlockContent -> {
                NativeBadgeChip(label = "附件 · ${content.fileName}")
            }

            is DatabaseBlockContent -> {
                NativeBadgeChip(label = "嵌入数据库 · ${content.databaseId.value.take(10)}")
            }

            is UnknownBlockContent -> {
                NativeBadgeChip(label = "扩展块 · ${draft.type}")
            }
        }

        if (draft.children.isNotEmpty()) {
            NativeBlockDraftList(drafts = draft.children, depth = depth + 1)
        }
    }
}

/** 只读原生块草稿预览入口，供 AI Diff 与 `note-reference` `embed` 共同复用。 */
@Composable
internal fun AgentNativeBlockPreviewList(
    drafts: List<BlockDraft>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NativeBlockDraftList(drafts = drafts, depth = 0)
    }
}

/** 按权重以并排样式渲染只读多栏容器草稿。 */
@Composable
private fun NativeColumnsDraftPreview(columns: List<BlockDraft>) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            columns.forEach { col ->
                val weight = ((col.content as? ColumnBlockContent)?.weight ?: ColumnBlockContent.DEFAULT_WEIGHT)
                    .coerceIn(ColumnBlockContent.MIN_WEIGHT, ColumnBlockContent.MAX_WEIGHT)
                Column(modifier = Modifier.weight(weight), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NativeBlockDraftList(drafts = col.children, depth = 0)
                }
            }
        }
    }
}

/** 以与编辑器一致的语义色调样式渲染只读 Callout 提示卡片及其嵌套子块。 */
@Composable
private fun NativeCalloutDraftCard(
    content: CalloutBlockContent,
    children: List<BlockDraft>,
) {
    val style = rememberCalloutToneStyle(content.tone)
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(style.container, shape)
            .border(1.dp, style.border, shape)
            .drawBehind {
                drawRoundRect(
                    color = style.accent,
                    topLeft = Offset.Zero,
                    size = Size(3.5.dp.toPx(), size.height),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                )
            }
            .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
            .testTag("agent-native-callout-${style.tone}"),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(style.accent.copy(alpha = 0.14f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = style.glyph,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = style.accent,
                )
                Text(
                    text = stringResource(style.labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = style.accent,
                )
            }
            if (content.title.plainText.isNotBlank()) {
                Text(
                    text = content.title.toAnnotatedString(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (children.isNotEmpty()) {
            NativeBlockDraftList(drafts = children, depth = 0)
        }
    }
}

/** 渲染带语言标题栏的只读原生代码块卡片。 */
@Composable
private fun NativeCodeDraftCard(content: CodeBlockContent) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape),
    ) {
        val lang = content.language?.trim().orEmpty().ifEmpty { "text" }
        Text(
            text = lang,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = content.text,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 渲染只读原生 `tabs` 容器及其全部 `tab` 页签内容。 */
@Composable
private fun NativeTabsDraftPreview(tabs: List<BlockDraft>) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .background(MaterialTheme.colorScheme.surface, shape)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tabs.forEachIndexed { idx, tab ->
            val title = (tab.content as? TabBlockContent)?.title
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(5.dp),
                ) {
                    Text(
                        text = title?.toAnnotatedString()?.takeIf { it.isNotEmpty() }
                            ?: androidx.compose.ui.text.AnnotatedString("页签 ${idx + 1}"),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (tab.children.isNotEmpty()) {
                    NativeBlockDraftList(drafts = tab.children, depth = 0)
                }
            }
            if (idx < tabs.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

/** 渲染只读原生 `base-table` 局部结构化表格。 */
@Composable
private fun NativeBaseTableDraftPreview(table: BaseTableBlockContent) {
    val activeCols = table.columns.filterNot(BaseTableColumn::deleted).sortedBy(BaseTableColumn::orderKey)
    val activeRows = table.rows.filterNot(BaseTableRow::deleted).sortedBy(BaseTableRow::orderKey)
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .background(MaterialTheme.colorScheme.surface, shape),
    ) {
        if (table.title.plainText.isNotBlank()) {
            Text(
                text = table.title.toAnnotatedString(),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (activeCols.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.7f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                activeCols.forEach { col ->
                    Text(
                        text = col.name.toAnnotatedString(),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            activeRows.forEach { row ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    activeCols.forEach { col ->
                        val cell = row.cells[col.columnId]
                        when (cell) {
                            is BaseTableTextCell -> Text(
                                text = cell.richText.toAnnotatedString(),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            is BaseTableScalarCell -> Text(
                                text = cell.value,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            is BaseTableBooleanCell -> Text(
                                text = if (cell.value) "☑" else "☐",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            else -> Box(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** 渲染引用、附件、数据库等紧凑结构徽标。 */
@Composable
private fun NativeBadgeChip(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

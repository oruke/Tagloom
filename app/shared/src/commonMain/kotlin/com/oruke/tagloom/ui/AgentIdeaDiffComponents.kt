package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.ai.AgentTextDiffEngine
import com.oruke.tagloom.core.ai.DiffLine
import com.oruke.tagloom.core.ai.DiffLineKind
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.extractPlainText
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_diff_apply_single
import tagloom.app.shared.generated.resources.agent_diff_empty_old_value
import tagloom.app.shared.generated.resources.agent_diff_item_accept
import tagloom.app.shared.generated.resources.agent_diff_item_skip
import tagloom.app.shared.generated.resources.agent_diff_kind_append
import tagloom.app.shared.generated.resources.agent_diff_kind_insert
import tagloom.app.shared.generated.resources.agent_diff_kind_prepend
import tagloom.app.shared.generated.resources.agent_diff_kind_property
import tagloom.app.shared.generated.resources.agent_diff_kind_remove
import tagloom.app.shared.generated.resources.agent_diff_kind_replace
import tagloom.app.shared.generated.resources.agent_diff_kind_tag
import tagloom.app.shared.generated.resources.agent_diff_kind_title
import tagloom.app.shared.generated.resources.agent_diff_removed_new_value

/**
 * 标识原位 Diff 审阅视图的展示模式（参考 IntelliJ IDEA 渲染/源码对照体验）。
 */
internal enum class AgentDiffViewMode {
    /** 默认渲染预览模式：使用 Tagloom 富文本/Markdown 真实排版叠加 IDEA 红绿左侧色条。 */
    RENDERED_PREVIEW,

    /** 源码 Diff 模式：展示双侧行号、`+`/`-` 槽、浅红/浅绿行底色及深一阶行内词级高亮。 */
    IDEA_SOURCE,
}

/**
 * 封装适配浅色/深色主题的 IntelliJ IDEA 风格 Diff 语义配色板。
 */
internal data class IdeaDiffPalette(
    /** 新增行/新增块的浅绿底色。 */
    val addBg: Color,
    /** 新增行内变动词元的深绿强调高亮底色。 */
    val addWordBg: Color,
    /** 新增左侧色条与 `+` 标记前景色。 */
    val addAccent: Color,
    /** 删除行/旧内容块的浅红底色。 */
    val removeBg: Color,
    /** 删除行内变动词元的深红强调高亮底色。 */
    val removeWordBg: Color,
    /** 删除左侧色条与 `-` 标记前景色。 */
    val removeAccent: Color,
    /** 修改/替换项的强调蓝紫色。 */
    val modifyAccent: Color,
    /** 源码 Diff 行号槽背景色。 */
    val gutterBg: Color,
    /** 源码 Diff 行号文字颜色。 */
    val gutterText: Color,
)

/** 根据当前主题明暗返回调校过的 IntelliJ IDEA 风格 Diff 配色板。 */
@Composable
internal fun rememberIdeaDiffPalette(): IdeaDiffPalette {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return remember(isDark) {
        if (isDark) {
            IdeaDiffPalette(
                addBg = Color(0xFF1F3828),
                addWordBg = Color(0xFF2D5B3E),
                addAccent = Color(0xFF57C97B),
                removeBg = Color(0xFF3E2226),
                removeWordBg = Color(0xFF6B2F37),
                removeAccent = Color(0xFFF06E76),
                modifyAccent = Color(0xFF7DA8F8),
                gutterBg = Color(0xFF23262E),
                gutterText = Color(0xFF8C94A6),
            )
        } else {
            IdeaDiffPalette(
                addBg = Color(0xFFEAF7EE),
                addWordBg = Color(0xFFBCE9C8),
                addAccent = Color(0xFF1E8E4E),
                removeBg = Color(0xFFFCEDEE),
                removeWordBg = Color(0xFFF6C2C7),
                removeAccent = Color(0xFFC93B43),
                modifyAccent = Color(0xFF3164C4),
                gutterBg = Color(0xFFF4F5F8),
                gutterText = Color(0xFF7A8294),
            )
        }
    }
}

/**
 * 渲染单个细粒度元数据或块级补丁卡片（支持「渲染预览」与「IDEA 源码 Diff」双视图、
 * 100% 本地化类型标题、清晰参与/跳过状态及「应用此块 ✓」立即单块落盘）。
 *
 * @param item 细粒度提案变更项。
 * @param viewMode 当前 Diff 视图模式。
 * @param anchorBlock 可选锚点原始块（用于为历史提案或 UUID 残留自动解析人类可读位置摘录）。
 * @param canCommit 是否允许立即执行单块提交（无冲突且非忙碌时为真）。
 * @param enabled 是否允许交互勾选。
 * @param highlighted 是否为当前上下导航高亮聚焦的变更项。
 * @param onToggleAccepted 切换参与批量提交状态回调。
 * @param onApplySingle 立即原子提交仅此一项变更的回调。
 */
@Composable
internal fun AgentIdeaDiffItemCard(
    item: AgentProposalItem,
    viewMode: AgentDiffViewMode,
    anchorBlock: Block?,
    canCommit: Boolean,
    enabled: Boolean,
    highlighted: Boolean,
    onToggleAccepted: (Boolean) -> Unit,
    onApplySingle: () -> Unit,
) {
    val palette = rememberIdeaDiffPalette()
    val kindBadge = resolveLocalizedKindBadge(item.kind, palette)
    val subtitle = remember(item.id, item.label, item.kind, anchorBlock?.id) {
        sanitizeLocalizedItemSubtitle(item, anchorBlock)
    }

    val borderColor = when {
        highlighted -> MaterialTheme.colorScheme.primary
        !item.accepted -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (item.accepted) 1f else 0.62f)
            .testTag("agent-diff-item-${item.id}"),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(width = if (highlighted) 1.5.dp else 1.dp, color = borderColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 1. 紧凑本地化头部：类型色标 + 可读位置说明 + 参与/跳过切换 + 「应用此块 ✓」直接提交
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = kindBadge.bgColor,
                    contentColor = kindBadge.fgColor,
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = kindBadge.label,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Box(Modifier.weight(1f))
                }

                ItemSelectionControlRow(
                    itemId = item.id,
                    accepted = item.accepted,
                    canCommit = canCommit,
                    enabled = enabled,
                    addAccent = palette.addAccent,
                    onToggleAccepted = onToggleAccepted,
                    onApplySingle = onApplySingle,
                )
            }

            // 2. Diff 主体内容区：根据视图模式渲染「真实排版预览」或「IDEA 行号 + 词级源码 Diff」
            if (viewMode == AgentDiffViewMode.IDEA_SOURCE) {
                IdeaSourceDiffBody(item = item, palette = palette)
            } else {
                RenderedPreviewDiffBody(item = item, palette = palette)
            }
        }
    }
}

/**
 * 渲染卡片右上角操作组：清晰的参与/跳过状态切换 + 独立的「应用此块 ✓」立即落盘按钮。
 */
@Composable
private fun ItemSelectionControlRow(
    itemId: String,
    accepted: Boolean,
    canCommit: Boolean,
    enabled: Boolean,
    addAccent: Color,
    onToggleAccepted: (Boolean) -> Unit,
    onApplySingle: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .clickable(enabled = enabled) { onToggleAccepted(true) }
                .testTag("agent-diff-accept-$itemId"),
            color = if (accepted) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = if (accepted) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            shape = RoundedCornerShape(5.dp),
            border = BorderStroke(
                width = 0.8.dp,
                color = if (accepted) MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Text(
                text = (if (accepted) "☑ " else "☐ ") + stringResource(Res.string.agent_diff_item_accept),
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (accepted) FontWeight.SemiBold else FontWeight.Normal,
            )
        }

        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .clickable(enabled = enabled) { onToggleAccepted(false) }
                .testTag("agent-diff-skip-$itemId"),
            color = if (!accepted) {
                MaterialTheme.colorScheme.surfaceContainerHighest
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = if (!accepted) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            shape = RoundedCornerShape(5.dp),
            border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Text(
                text = stringResource(Res.string.agent_diff_item_skip),
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .clickable(enabled = enabled && canCommit) { onApplySingle() }
                .testTag("agent-diff-apply-single-$itemId"),
            color = if (enabled && canCommit) addAccent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = if (enabled && canCommit) addAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            shape = RoundedCornerShape(5.dp),
            border = BorderStroke(
                width = 0.8.dp,
                color = if (enabled && canCommit) addAccent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            Text(
                text = "✓ ${stringResource(Res.string.agent_diff_apply_single)}",
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * 渲染默认「渲染预览」模式：使用真实 Markdown/富文本样式展示新增内容，叠加 IDEA 红绿左侧色条。
 */
@Composable
private fun RenderedPreviewDiffBody(
    item: AgentProposalItem,
    palette: IdeaDiffPalette,
) {
    val showOld = item.oldPreview.isNotBlank() ||
        item.kind == AgentProposalItemKind.REPLACE_BLOCK ||
        item.kind == AgentProposalItemKind.REMOVE_BLOCK ||
        item.kind == AgentProposalItemKind.PROPERTY ||
        item.kind == AgentProposalItemKind.CUSTOM_TAG
    val showNew = item.kind != AgentProposalItemKind.REMOVE_BLOCK || item.newPreview.isNotBlank()

    Column(
        modifier = Modifier.fillMaxWidth().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.isMetadataChange) {
            // 元数据项（标题 / 笔记类型 / 属性）以清晰单行或双行红绿胶囊对比展示
            if (showOld) {
                LeftAccentDiffBlock(
                    bgColor = palette.removeBg,
                    accentColor = palette.removeAccent,
                    prefixGlyph = "−",
                ) {
                    Text(
                        text = item.oldPreview.ifBlank { stringResource(Res.string.agent_diff_empty_old_value) },
                        style = MaterialTheme.typography.bodySmall.copy(
                            textDecoration = if (item.oldPreview.isNotBlank()) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (showNew) {
                LeftAccentDiffBlock(
                    bgColor = palette.addBg,
                    accentColor = palette.addAccent,
                    prefixGlyph = "+",
                ) {
                    Text(
                        text = item.newPreview.ifBlank { stringResource(Res.string.agent_diff_removed_new_value) },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            return
        }

        if (showOld) {
            LeftAccentDiffBlock(
                bgColor = palette.removeBg,
                accentColor = palette.removeAccent,
                prefixGlyph = "−",
            ) {
                val oldDrafts = item.oldBlocks
                if (!oldDrafts.isNullOrEmpty()) {
                    AgentNativeBlockPreview(drafts = oldDrafts, mutedOld = true)
                } else {
                    val oldText = item.oldPreview.ifBlank { stringResource(Res.string.agent_diff_empty_old_value) }
                    Text(
                        text = oldText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            textDecoration = if (item.oldPreview.isNotBlank()) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (showNew) {
            val nativeBlocks = item.blocks
            val mdContent = item.markdown?.takeIf(String::isNotBlank) ?: item.newPreview
            LeftAccentDiffBlock(
                bgColor = palette.addBg,
                accentColor = palette.addAccent,
                prefixGlyph = "+",
            ) {
                if (!nativeBlocks.isNullOrEmpty()) {
                    AgentNativeBlockPreview(drafts = nativeBlocks, mutedOld = false)
                } else if (mdContent.isNotBlank()) {
                    AgentMarkdownContent(
                        messageId = "diff-preview-${item.id}",
                        markdown = mdContent,
                        sources = emptyList(),
                        citationStatuses = emptyMap(),
                        isStreaming = false,
                        onJumpToCitation = {},
                    )
                } else {
                    Text(
                        text = stringResource(Res.string.agent_diff_removed_new_value),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 带左侧 3dp IDEA 语义色条与 `−`/`+` 符号的预览容器（用 `drawBehind` 避免 Intrinsic 测量与子滚动组件冲突）。 */
@Composable
private fun LeftAccentDiffBlock(
    bgColor: Color,
    accentColor: Color,
    prefixGlyph: String,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .drawBehind {
                drawRect(
                    color = accentColor,
                    topLeft = Offset.Zero,
                    size = Size(width = 3.dp.toPx(), height = size.height),
                )
            },
    ) {
        Text(
            text = prefixGlyph,
            modifier = Modifier.padding(start = 11.dp, top = 8.dp, bottom = 8.dp),
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Bold,
            color = accentColor,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        ) {
            content()
        }
    }
}

/**
 * 渲染 IntelliJ IDEA Git 源码 Diff 视图：双侧行号槽 + `+`/`-` 槽 + 浅绿/浅红整行背景 + 行内词级深浅高亮。
 */
@Composable
private fun IdeaSourceDiffBody(
    item: AgentProposalItem,
    palette: IdeaDiffPalette,
) {
    val hasNativeBlocks = !item.blocks.isNullOrEmpty() || !item.oldBlocks.isNullOrEmpty()
    val oldText = if (hasNativeBlocks) {
        item.oldBlocks?.takeIf { it.isNotEmpty() }?.let(BlockDraftCodec::formatPrettyJson).orEmpty()
    } else {
        item.oldPreview
    }
    val newText = if (hasNativeBlocks) {
        item.blocks?.takeIf { it.isNotEmpty() }?.let(BlockDraftCodec::formatPrettyJson).orEmpty()
    } else {
        item.markdown?.takeIf(String::isNotBlank) ?: item.newPreview
    }
    val diffLines = remember(oldText, newText) {
        AgentTextDiffEngine.computeLineDiff(oldText, newText)
    }
    if (diffLines.isEmpty()) return

    val hScroll = rememberScrollState()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("agent-diff-source-view-${item.id}"),
    ) {
        val minLineWidth = maxWidth
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(hScroll),
        ) {
            diffLines.forEach { line ->
                IdeaSourceDiffLineRow(
                    line = line,
                    palette = palette,
                    minWidth = minLineWidth,
                )
            }
        }
    }
}

/** 渲染 IDEA 源码 Diff 的单行记录（旧行号 | 新行号 | 变更符号 | 行内词级高亮文本），背景铺满整行宽度。 */
@Composable
private fun IdeaSourceDiffLineRow(
    line: DiffLine,
    palette: IdeaDiffPalette,
    minWidth: androidx.compose.ui.unit.Dp,
) {
    val lineBg = when (line.kind) {
        DiffLineKind.ADDED, DiffLineKind.MODIFIED_NEW -> palette.addBg
        DiffLineKind.REMOVED, DiffLineKind.MODIFIED_OLD -> palette.removeBg
        DiffLineKind.CONTEXT -> Color.Transparent
    }
    val wordBg = when (line.kind) {
        DiffLineKind.MODIFIED_NEW -> palette.addWordBg
        DiffLineKind.MODIFIED_OLD -> palette.removeWordBg
        else -> Color.Transparent
    }
    val sign = when (line.kind) {
        DiffLineKind.ADDED, DiffLineKind.MODIFIED_NEW -> "+"
        DiffLineKind.REMOVED, DiffLineKind.MODIFIED_OLD -> "-"
        DiffLineKind.CONTEXT -> " "
    }
    val signColor = when (line.kind) {
        DiffLineKind.ADDED, DiffLineKind.MODIFIED_NEW -> palette.addAccent
        DiffLineKind.REMOVED, DiffLineKind.MODIFIED_OLD -> palette.removeAccent
        DiffLineKind.CONTEXT -> palette.gutterText
    }

    val annotated = buildAnnotatedString {
        if (line.spans.isEmpty()) {
            append(" ")
        } else {
            line.spans.forEach { span ->
                if (span.emphasized && wordBg != Color.Transparent) {
                    withStyle(SpanStyle(background = wordBg, fontWeight = FontWeight.Medium)) {
                        append(span.text)
                    }
                } else {
                    append(span.text)
                }
            }
        }
    }

    Row(
        modifier = Modifier
            .widthIn(min = minWidth)
            .background(lineBg)
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 左侧双栏行号与 +/- 槽
        Row(
            modifier = Modifier
                .background(palette.gutterBg.copy(alpha = 0.72f))
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = line.oldLineNumber?.toString()?.padStart(3, ' ') ?: "   ",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                ),
                color = palette.gutterText,
                softWrap = false,
            )
            Text(
                text = line.newLineNumber?.toString()?.padStart(3, ' ') ?: "   ",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                ),
                color = palette.gutterText,
                softWrap = false,
            )
            Text(
                text = sign,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                ),
                fontWeight = FontWeight.Bold,
                color = signColor,
                softWrap = false,
            )
        }
        Text(
            text = annotated,
            modifier = Modifier.padding(horizontal = 10.dp),
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            softWrap = false,
        )
    }
}

/** 封装单条变更项的类型色标信息。 */
private data class LocalizedKindBadge(
    /** 本地化类型标签。 */
    val label: String,
    /** 色标背景色。 */
    val bgColor: Color,
    /** 色标前景色。 */
    val fgColor: Color,
)

/** 将结构化 [AgentProposalItemKind] 映射为完全本地化的彩色徽标（绝不展示 `patch_note_blocks` 等内部工具名）。 */
@Composable
private fun resolveLocalizedKindBadge(
    kind: AgentProposalItemKind,
    palette: IdeaDiffPalette,
): LocalizedKindBadge = when (kind) {
    AgentProposalItemKind.TITLE -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_title),
        bgColor = palette.modifyAccent.copy(alpha = 0.14f),
        fgColor = palette.modifyAccent,
    )
    AgentProposalItemKind.CUSTOM_TAG -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_tag),
        bgColor = palette.modifyAccent.copy(alpha = 0.14f),
        fgColor = palette.modifyAccent,
    )
    AgentProposalItemKind.PROPERTY -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_property),
        bgColor = palette.modifyAccent.copy(alpha = 0.14f),
        fgColor = palette.modifyAccent,
    )
    AgentProposalItemKind.REPLACE_BLOCK -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_replace),
        bgColor = palette.modifyAccent.copy(alpha = 0.14f),
        fgColor = palette.modifyAccent,
    )
    AgentProposalItemKind.INSERT_AFTER_BLOCK -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_insert),
        bgColor = palette.addAccent.copy(alpha = 0.14f),
        fgColor = palette.addAccent,
    )
    AgentProposalItemKind.PREPEND_BLOCKS -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_prepend),
        bgColor = palette.addAccent.copy(alpha = 0.14f),
        fgColor = palette.addAccent,
    )
    AgentProposalItemKind.APPEND_BLOCKS -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_append),
        bgColor = palette.addAccent.copy(alpha = 0.14f),
        fgColor = palette.addAccent,
    )
    AgentProposalItemKind.REMOVE_BLOCK -> LocalizedKindBadge(
        label = stringResource(Res.string.agent_diff_kind_remove),
        bgColor = palette.removeAccent.copy(alpha = 0.14f),
        fgColor = palette.removeAccent,
    )
}

/** 匹配 UUID 格式字符串，用于在渲染旧快照提案时自动清洗原始内部 BlockId。 */
private val UUID_PATTERN = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

/**
 * 清洗提案项副标题：自动替换旧快照里残留的原始 UUID 为锚点段落可读短摘录，确保界面 100% 本地化。
 *
 * @param item 提案变更项。
 * @param anchorBlock 可选目标锚点块。
 * @return 干净的人类可读中文/本地化副标题。
 */
private fun sanitizeLocalizedItemSubtitle(
    item: AgentProposalItem,
    anchorBlock: Block?,
): String {
    val rawLabel = item.label.trim()
    val anchorSnippet = anchorBlock?.extractPlainText().orEmpty()
        .replace(Regex("\\s+"), " ")
        .trim()
        .takeIf(String::isNotEmpty)
        ?.let { if (it.length <= 22) it else "${it.take(22)}…" }

    if (UUID_PATTERN.containsMatchIn(rawLabel)) {
        return when (item.kind) {
            AgentProposalItemKind.INSERT_AFTER_BLOCK ->
                if (anchorSnippet != null) "在「$anchorSnippet」后插入" else "插入新内容"
            AgentProposalItemKind.REPLACE_BLOCK ->
                if (anchorSnippet != null) "「$anchorSnippet」" else ""
            AgentProposalItemKind.REMOVE_BLOCK ->
                if (anchorSnippet != null) "「$anchorSnippet」" else ""
            else -> rawLabel.replace(UUID_PATTERN, "").trim(' ', '·', '-')
        }
    }
    return rawLabel
}

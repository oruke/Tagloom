package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.editor.DocumentStatisticsCalculator
import com.oruke.tagloom.editor.EditorDocument
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 在编辑器视口右下角渲染扁平微状态胶囊：实时字数、阅读时长（悬停展示详细统计与创建时间）、更新时间及快捷键速查入口。
 *
 * @param document 当前笔记及其权威快照时间。
 * @param onOpenShortcuts 点击右侧 `?` 呼出快捷键指南浮层的可选回调。
 * @param modifier 外部定位修饰符。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocumentTimestamps(
    document: EditorDocument,
    onOpenShortcuts: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val dateTime = currentDateTimeSettings()
    val unsavedText = stringResource(Res.string.editor_timestamp_not_saved)
    val stats = remember(document.note.title, document.note.blocks) {
        DocumentStatisticsCalculator.compute(document.note)
    }
    val createdText = dateTime.format(document.createdAt).ifBlank { unsavedText }
    val updatedText = dateTime.format(document.updatedAt).ifBlank { unsavedText }
    val timestampSummary = stringResource(Res.string.editor_timestamp_line, createdText, updatedText)
    val wordsSummary = stringResource(Res.string.editor_stats_words, stats.wordCount)
    val minutesSummary = if (stats.estimatedReadMinutes > 0) {
        stringResource(Res.string.editor_stats_read_minutes, stats.estimatedReadMinutes)
    } else {
        null
    }
    val statsDetailTooltip = buildString {
        append(stringResource(Res.string.editor_stats_detail, stats.wordCount, stats.characterCount, stats.blockCount))
        if (stats.totalTodos > 0) {
            append(stringResource(Res.string.editor_stats_todos, stats.completedTodos, stats.totalTodos))
        }
        append("\n")
        append(timestampSummary)
    }

    Surface(
        modifier = modifier.testTag("editor-status-capsule"),
        color = tagloomPanelContainerColor().copy(alpha = 0.94f),
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomSubtleDividerColor()),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AgentIconTooltip(
                text = statsDetailTooltip,
                position = TooltipAnchorPosition.Above,
            ) {
                Row(
                    modifier = Modifier.testTag("editor-stats-summary"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = wordsSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (minutesSummary != null) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        Text(
                            text = minutesSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .width(TagloomSurfaceTokens.HairlineBorderWidth)
                    .height(10.dp)
                    .background(tagloomSubtleDividerColor()),
            )

            Text(
                text = timestampSummary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (onOpenShortcuts != null) {
                Box(
                    modifier = Modifier
                        .width(TagloomSurfaceTokens.HairlineBorderWidth)
                        .height(10.dp)
                        .background(tagloomSubtleDividerColor()),
                )
                val helpLabel = stringResource(Res.string.editor_shortcuts_button)
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, onChromeContainer = true)
                AgentIconTooltip(
                    text = helpLabel,
                    position = TooltipAnchorPosition.Above,
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(bg)
                            .hoverable(interaction)
                            .tagloomHandPointer()
                            .clickable(role = Role.Button, onClick = onOpenShortcuts)
                            .semantics { contentDescription = helpLabel }
                            .testTag("editor-shortcuts-trigger"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "?",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

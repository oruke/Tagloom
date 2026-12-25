package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.exchange.SchemaConflictStrategy
import com.oruke.tagloom.core.exchange.TagloomSchemaExchangeBundle
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染笔记类型 Schema JSON 导入预览与冲突策略选择对话框，确保内置类型核心属性始终受「只扩不减」保护。
 *
 * @param bundle 已校验解码的 Schema 交换包。
 * @param busy 是否正在执行写入事务。
 * @param onConfirm 确认按选定策略执行导入。
 * @param onDismiss 取消导入。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SchemaImportPreviewDialog(
    bundle: TagloomSchemaExchangeBundle,
    busy: Boolean,
    onConfirm: (SchemaConflictStrategy) -> Unit,
    onDismiss: () -> Unit,
) {
    var strategy by remember(bundle) { mutableStateOf(SchemaConflictStrategy.OVERWRITE_OR_MERGE) }

    TagloomFlatDialog(
        title = stringResource(Res.string.exchange_schema_import_title),
        onDismissRequest = { if (!busy) onDismiss() },
        maxWidth = 500.dp,
        modifier = Modifier.testTag("schema-import-dialog"),
        actions = {
            TagloomSecondaryButton(
                text = stringResource(Res.string.workspace_action_cancel),
                enabled = !busy,
                onClick = onDismiss,
            )
            TagloomPrimaryButton(
                text = stringResource(Res.string.exchange_schema_import_confirm),
                enabled = !busy,
                modifier = Modifier.testTag("schema-import-confirm"),
                onClick = { onConfirm(strategy) },
            )
        },
    ) {
        Text(
            text = stringResource(
                Res.string.exchange_schema_import_summary,
                bundle.tags.size,
                bundle.properties.size,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )

        if (bundle.tags.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                bundle.tags.take(12).forEach { tag ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(5.dp),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomSubtleDividerColor()),
                    ) {
                        Text(
                            text = tag.name,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(Res.string.exchange_schema_conflict_label),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            listOf(
                Triple(
                    SchemaConflictStrategy.OVERWRITE_OR_MERGE,
                    Res.string.exchange_schema_strategy_merge,
                    Res.string.exchange_schema_strategy_merge_desc,
                ),
                Triple(
                    SchemaConflictStrategy.SKIP_EXISTING,
                    Res.string.exchange_schema_strategy_skip,
                    Res.string.exchange_schema_strategy_skip_desc,
                ),
                Triple(
                    SchemaConflictStrategy.KEEP_COPY,
                    Res.string.exchange_schema_strategy_copy,
                    Res.string.exchange_schema_strategy_copy_desc,
                ),
            ).forEach { (itemStrategy, titleRes, descRes) ->
                val selected = strategy == itemStrategy
                val interaction = remember(itemStrategy) { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val bg by animateFlatInteractiveSurfaceColor(
                    hovered = hovered && !busy,
                    selected = selected,
                    restingColor = MaterialTheme.colorScheme.surfaceContainerLow,
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                        .background(bg)
                        .hoverable(interaction)
                        .tagloomHandPointer(!busy)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            enabled = !busy,
                            role = Role.RadioButton,
                            onClick = { strategy = itemStrategy },
                        )
                        .testTag("schema-import-strategy-${itemStrategy.name.lowercase()}"),
                    color = bg,
                    shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                    border = BorderStroke(
                        width = TagloomSurfaceTokens.HairlineBorderWidth,
                        color = if (selected) MaterialTheme.colorScheme.primary else tagloomPanelBorderColor(),
                    ),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(titleRes),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(descRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(Res.string.exchange_schema_builtin_guard_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

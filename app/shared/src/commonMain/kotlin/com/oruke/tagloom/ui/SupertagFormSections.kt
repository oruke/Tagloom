package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.editor.TagPropertyBindingDraft
import com.oruke.tagloom.editor.TagloomEditorState
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染超级标签的扁平多父继承选择器，用紧凑胶囊与轻动作按钮替代旧式 `TextButton`。
 *
 * @param state 当前 schema 状态，用于把 ID 映射为名称。
 * @param parentTagIds 当前显式父标签。
 * @param candidates 可选择父标签。
 * @param menuOpen 菜单是否展开。
 * @param editable 是否允许修改父超级标签。
 * @param onMenuOpenChange 切换菜单展开状态。
 * @param onToggle 增删一个父标签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagParentEditor(
    state: TagloomEditorState,
    parentTagIds: List<TagId>,
    candidates: List<TagDefinition>,
    menuOpen: Boolean,
    editable: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    onToggle: (TagId) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(Res.string.editor_tag_inherits_from),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (parentTagIds.isEmpty()) {
                SchemaPill(
                    label = if (editable) {
                        stringResource(Res.string.editor_tag_default_parent)
                    } else {
                        stringResource(Res.string.editor_tag_root_type)
                    },
                    emphasized = false,
                    enabled = false,
                    onClick = {},
                )
            } else {
                parentTagIds.forEach { parentId ->
                    val name = state.tagDefinitions.firstOrNull { definition -> definition.id == parentId }?.name
                        ?: parentId.value
                    SchemaPill("$name  ×", emphasized = true, enabled = editable) { onToggle(parentId) }
                }
            }
            if (editable) {
                Box {
                    CompactGhostAction(
                        text = stringResource(Res.string.editor_tag_add_parent),
                        onClick = { onMenuOpenChange(true) },
                    )
                    TagloomDropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { onMenuOpenChange(false) },
                    ) {
                        candidates.forEach { definition ->
                            val selected = definition.id in parentTagIds
                            TagloomMenuItem(
                                text = definition.name,
                                leadingIcon = if (selected) {
                                    {
                                        Text(
                                            "✓",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                } else null,
                                selected = selected,
                                onClick = { onToggle(definition.id) },
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = if (editable) {
                stringResource(Res.string.editor_tag_inheritance_notice)
            } else {
                stringResource(Res.string.editor_tag_root_inheritance_notice)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 以不可交互列表展示超级标签绑定的只读属性摘要（保留供复用场景调用）。
 *
 * @param bindings 目标超级标签当前属性绑定。
 * @param definitions 工作区属性定义目录。
 */
@Composable
internal fun ReadOnlyTypeProperties(
    bindings: List<TagPropertyBindingDraft>,
    definitions: List<PropertyDefinition>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bindings.forEach { binding ->
            val definition = definitions.firstOrNull { property -> property.id == binding.propertyId }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(definition?.name ?: binding.propertyId.value, style = MaterialTheme.typography.bodyMedium)
                Text(
                    definition?.type?.localizedDisplayName()
                        ?: stringResource(Res.string.editor_common_missing_definition),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

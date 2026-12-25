package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.DefaultValuePolicy
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.editor.TagBindingEditorRow
import com.oruke.tagloom.editor.TagPropertyBindingDraft
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染继承、扩展或内置核心属性的扁平紧凑折叠行：
 * 单行标题压紧名称、字段类型徽标、内置锁徽标与来源说明；展开内采用紧凑开关胶囊与扁平输入框。
 *
 * @param row 当前属性、继承来源与本级覆盖状态。
 * @param enabled 保存期间禁止继续修改绑定。
 * @param isCoreLocked 是否为 7 个系统内置类型的核心锁定属性（禁止从类型移除）。
 * @param onChange 更新绑定草稿。
 * @param onRemove 移除本级绑定；继承项由此恢复父级设置。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagBindingDraftEditor(
    row: TagBindingEditorRow,
    enabled: Boolean,
    isCoreLocked: Boolean = false,
    onChange: (TagPropertyBindingDraft) -> Unit,
    onRemove: () -> Unit,
) {
    val draft = row.draft
    val definition = row.definition
    var expanded by remember(draft.propertyId) { mutableStateOf(false) }
    val headerInteraction = remember(draft.propertyId) { MutableInteractionSource() }
    val hovered by headerInteraction.collectIsHoveredAsState()
    val focused by headerInteraction.collectIsFocusedAsState()
    val pressed by headerInteraction.collectIsPressedAsState()
    val headerColor = when {
        pressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
        focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.07f)
        hovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
        else -> Color.Transparent
    }
    val expansionState = stringResource(
        if (expanded) Res.string.supertag_property_expanded else Res.string.supertag_property_collapsed,
    )
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("supertag-property-${draft.propertyId.value}"),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(
            width = TagloomSurfaceTokens.HairlineBorderWidth,
            color = if (focused) MaterialTheme.colorScheme.primary else tagloomSubtleDividerColor(),
        ),
    ) {
        Column(Modifier.fillMaxWidth()) {
            // 单行扁平属性标题栏：名称 + 类型胶囊 + 内置锁徽标 + 来源摘要 + 折叠箭头。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                    .background(headerColor)
                    .hoverable(headerInteraction)
                    .tagloomHandPointer()
                    .clickable(interactionSource = headerInteraction, indication = null, role = Role.Button) {
                        expanded = !expanded
                    }
                    .semantics { stateDescription = expansionState }
                    .testTag("supertag-property-header-${draft.propertyId.value}")
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = definition?.name
                            ?: stringResource(Res.string.editor_tag_missing_property, draft.propertyId.value),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = definition?.type?.localizedDisplayName()
                                ?: stringResource(Res.string.editor_tag_schema_damaged),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isCoreLocked) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(5.dp),
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {}
                                .testTag("supertag-property-locked-${draft.propertyId.value}"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_lock),
                                    contentDescription = null,
                                    modifier = Modifier.size(10.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = stringResource(Res.string.supertag_builtin_core_locked),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    TagBindingOrigin(row)
                }
                TagloomChevronDown(Modifier.size(14.dp).rotate(if (expanded) 180f else 0f))
            }

            if (expanded) {
                HorizontalDivider(
                    thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                    color = tagloomSubtleDividerColor(),
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (row.conflicted && definition != null) {
                        TagBindingConflictChoices(row, enabled, onChange)
                    } else if (definition != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BindingToggle(stringResource(Res.string.editor_tag_required), draft.required, enabled) { checked ->
                                onChange(draft.copy(required = checked))
                            }
                            BindingToggle(stringResource(Res.string.editor_tag_readonly), draft.readonly, enabled) { checked ->
                                onChange(draft.copy(readonly = checked))
                            }
                            BindingToggle(stringResource(Res.string.editor_tag_child_inherit), draft.inheritable, enabled) { checked ->
                                onChange(draft.copy(inheritable = checked))
                            }
                        }
                        DefaultPolicyEditor(draft, definition, enabled, onChange)
                        if (draft.readonly) {
                            Text(
                                text = stringResource(Res.string.supertag_readonly_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (isCoreLocked) {
                        Text(
                            text = stringResource(Res.string.supertag_builtin_core_locked_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (row.declaredLocally) {
                        CompactGhostAction(
                            text = stringResource(
                                if (row.inheritedProperty != null) Res.string.supertag_restore_inheritance
                                else Res.string.editor_action_remove,
                            ),
                            enabled = enabled,
                            destructive = row.inheritedProperty == null,
                            modifier = Modifier.testTag("supertag-property-remove-${draft.propertyId.value}"),
                            onClick = onRemove,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染标签属性的默认策略与按 schema 约束的默认值输入。
 *
 * @param draft 当前绑定草稿。
 * @param definition 属性定义。
 * @param enabled 是否允许修改默认策略。
 * @param onChange 更新绑定草稿。
 */
@Composable
private fun DefaultPolicyEditor(
    draft: TagPropertyBindingDraft,
    definition: PropertyDefinition,
    enabled: Boolean,
    onChange: (TagPropertyBindingDraft) -> Unit,
) {
    var policyMenuOpen by remember(draft.propertyId) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box {
            TagloomSecondaryButton(
                text = stringResource(
                    Res.string.editor_tag_default_value_prefix,
                    draft.defaultPolicy.localizedDisplayName(),
                ),
                onClick = { policyMenuOpen = true },
                enabled = enabled,
            )
            TagloomDropdownMenu(expanded = policyMenuOpen && enabled, onDismissRequest = { policyMenuOpen = false }) {
                DefaultValuePolicy.entries.forEach { policy ->
                    val selected = policy == draft.defaultPolicy
                    TagloomMenuItem(
                        text = policy.localizedDisplayName(),
                        leadingIcon = if (selected) {
                            { Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                        } else null,
                        selected = selected,
                        onClick = {
                            onChange(draft.copy(defaultPolicy = policy))
                            policyMenuOpen = false
                        },
                    )
                }
            }
        }
        if (draft.defaultPolicy != DefaultValuePolicy.NONE) {
            DefaultValueInput(draft, definition, enabled, onChange)
            Text(
                if (draft.defaultPolicy == DefaultValuePolicy.DYNAMIC) {
                    stringResource(Res.string.editor_tag_default_dynamic_description)
                } else {
                    stringResource(Res.string.editor_tag_default_snapshot_description)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 按属性类型渲染默认值输入，选项类属性始终保存稳定选项 ID，文本默认输入统一采用扁平 [TagloomCompactTextField]。
 *
 * @param draft 当前绑定草稿。
 * @param definition 属性定义。
 * @param enabled 是否允许编辑默认值。
 * @param onChange 更新默认值草稿。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DefaultValueInput(
    draft: TagPropertyBindingDraft,
    definition: PropertyDefinition,
    enabled: Boolean,
    onChange: (TagPropertyBindingDraft) -> Unit,
) {
    when (definition.type) {
        PropertyTypes.DATE, PropertyTypes.DATETIME, PropertyTypes.TIME -> TemporalValueField(
            value = draft.defaultValueText,
            kind = when (definition.type) {
                PropertyTypes.DATE -> com.oruke.tagloom.time.TemporalKind.DATE
                PropertyTypes.TIME -> com.oruke.tagloom.time.TemporalKind.TIME
                else -> com.oruke.tagloom.time.TemporalKind.DATETIME
            },
            editable = enabled,
            variant = PropertyFieldVariant.BINDING_DEFAULT,
            onCommit = { onChange(draft.copy(defaultValueText = it)) },
        )
        PropertyTypes.CASCADER -> CascaderValueField(
            definition = definition,
            selectedId = draft.defaultValueText.ifBlank { null },
            editable = enabled,
            state = null,
            variant = PropertyFieldVariant.BINDING_DEFAULT,
            onCommit = { nextId -> onChange(draft.copy(defaultValueText = nextId.orEmpty())) },
        )
        PropertyTypes.RATING -> RatingStarControl(
            rating = draft.defaultValueText.trim().toIntOrNull(),
            editable = enabled,
            variant = PropertyFieldVariant.BINDING_DEFAULT,
            onChange = { next -> onChange(draft.copy(defaultValueText = next?.toString().orEmpty())) },
        )
        PropertyTypes.PROGRESS -> ProgressBarControl(
            percent = draft.defaultValueText.trim().toIntOrNull(),
            editable = enabled,
            variant = PropertyFieldVariant.BINDING_DEFAULT,
            onChange = { next -> onChange(draft.copy(defaultValueText = next?.toString().orEmpty())) },
        )
        PropertyTypes.SELECT -> {
            var menuOpen by remember(draft.propertyId) { mutableStateOf(false) }
            val selected = definition.options.firstOrNull { option -> option.id == draft.defaultValueText }
            Box {
                TagloomSecondaryButton(
                    text = selected?.label ?: stringResource(Res.string.editor_tag_select_default_option),
                    onClick = { menuOpen = true },
                    enabled = enabled,
                )
                TagloomDropdownMenu(expanded = menuOpen && enabled, onDismissRequest = { menuOpen = false }) {
                    definition.options.forEach { option ->
                        val selectedOption = option.id == draft.defaultValueText
                        TagloomMenuItem(
                            text = option.label,
                            leadingIcon = if (selectedOption) {
                                { Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                            } else null,
                            selected = selectedOption,
                            onClick = {
                                onChange(draft.copy(defaultValueText = option.id))
                                menuOpen = false
                            },
                        )
                    }
                }
            }
        }

        PropertyTypes.MULTI_SELECT -> {
            val selectedIds = draft.defaultValueText.split(',').map(String::trim).filter(String::isNotEmpty).toSet()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                definition.options.forEach { option ->
                    val selected = option.id in selectedIds
                    SchemaPill(option.label, emphasized = selected, enabled = enabled) {
                        val next = if (selected) selectedIds - option.id else selectedIds + option.id
                        onChange(draft.copy(defaultValueText = next.sorted().joinToString(",")))
                    }
                }
            }
        }

        PropertyTypes.BOOLEAN -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SchemaPill(stringResource(Res.string.editor_boolean_true), emphasized = draft.defaultValueText == "true", enabled = enabled) {
                onChange(draft.copy(defaultValueText = "true"))
            }
            SchemaPill(stringResource(Res.string.editor_boolean_false), emphasized = draft.defaultValueText == "false", enabled = enabled) {
                onChange(draft.copy(defaultValueText = "false"))
            }
        }

        else -> {
            val defaultLabel = stringResource(Res.string.editor_tag_default_value)
            TagloomCompactTextField(
                value = draft.defaultValueText,
                onValueChange = { value -> onChange(draft.copy(defaultValueText = value)) },
                label = defaultLabel,
                placeholder = defaultLabel,
                enabled = enabled,
            )
        }
    }
}

/**
 * 渲染扁平紧凑开关胶囊（替代原生大号 Material `Checkbox`），完整保留无障碍复选框语义。
 *
 * @param label 约束名称。
 * @param checked 当前状态。
 * @param enabled 是否允许切换约束。
 * @param onCheckedChange 更新状态。
 */
@Composable
private fun BindingToggle(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val containerColor = when {
        checked -> MaterialTheme.colorScheme.primaryContainer
        hovered && enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        checked -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        hovered && enabled -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .hoverable(interaction)
            .tagloomHandPointer(enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onClick = { onCheckedChange(!checked) },
            )
            .semantics { toggleableState = if (checked) ToggleableState.On else ToggleableState.Off },
        color = containerColor,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (checked) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .border(
                        width = 1.dp,
                        color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        shape = RoundedCornerShape(3.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(9.dp),
                        tint = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (checked) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * 渲染继承标签和默认选项使用的紧凑可点击胶囊。
 *
 * @param label 显示文本。
 * @param emphasized 是否使用选中语义色。
 * @param enabled 是否允许点击。
 * @param onClick 点击动作。
 */
@Composable
internal fun SchemaPill(
    label: String,
    emphasized: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .hoverable(interaction)
            .tagloomHandPointer(enabled)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick),
        color = when {
            emphasized -> MaterialTheme.colorScheme.primaryContainer
            hovered && enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        contentColor = if (emphasized) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(
            width = TagloomSurfaceTokens.HairlineBorderWidth,
            color = if (emphasized) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else tagloomSubtleDividerColor(),
        ),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * 返回标签默认值策略的用户可理解名称。
 *
 * @return 无默认、动态或写入快照。
 */
@Composable
private fun DefaultValuePolicy.localizedDisplayName(): String = when (this) {
    DefaultValuePolicy.NONE -> stringResource(Res.string.editor_default_policy_none)
    DefaultValuePolicy.DYNAMIC -> stringResource(Res.string.editor_default_policy_dynamic)
    DefaultValuePolicy.SNAPSHOT -> stringResource(Res.string.editor_default_policy_snapshot)
}

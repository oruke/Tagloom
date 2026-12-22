package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyOptionTree
import com.oruke.tagloom.core.model.PropertyTypes
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.database_group_empty

/**
 * 渲染固定选项单选单元格，并支持在下拉菜单行内直接修改选项颜色。
 *
 * @param property 单选属性定义。
 * @param value 当前选项 ID。
 * @param onCommit 提交新属性值；空值表示清除。
 */
@Composable
internal fun DatabaseSelectCell(
    property: PropertyDefinition,
    value: JsonElement?,
    onCommit: (JsonElement?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val catalog = LocalPropertyOptionCatalog.current
    val scope = rememberCoroutineScope()
    val hoverSource = remember(property.id) { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val selectedOption =
        property.options.firstOrNull { option -> option.id == (value as? JsonPrimitive)?.contentOrNull }
    val colors = resolveTagloomChipColors(selectedOption?.colorToken)
    val label = (if (property.hierarchical) {
        PropertyOptionTree.label(property.options, selectedOption?.id).ifBlank { null }
    } else {
        selectedOption?.label
    }) ?: stringResource(Res.string.database_group_empty)

    Box {
        Surface(
            modifier = Modifier
                .hoverable(hoverSource)
                .tagloomHandPointer()
                .clickable { open = true },
            color = colors.container,
            contentColor = colors.content,
            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
            border = BorderStroke(
                TagloomSurfaceTokens.HairlineBorderWidth,
                if (hovered || open) colors.content.copy(alpha = 0.42f) else colors.border,
            ),
        ) {
            Text(
                text = label,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (open && property.hierarchical) {
            HierarchicalOptionPicker(
                state = null,
                definition = property,
                selectedId = selectedOption?.id,
                onSelect = { id ->
                    onCommit(id?.let(::JsonPrimitive))
                    open = false
                },
                onDismiss = { open = false },
            )
        }
        TagloomDropdownMenu(
            expanded = open && !property.hierarchical,
            onDismissRequest = { open = false },
        ) {
            TagloomMenuItem(
                text = stringResource(Res.string.database_group_empty),
                selected = selectedOption == null,
                onClick = {
                    onCommit(null)
                    open = false
                },
            )
            if (property.options.isNotEmpty()) {
                TagloomMenuDivider()
            }
            property.options.forEach { option ->
                val selected = option.id == (value as? JsonPrimitive)?.contentOrNull
                val optionColors = resolveTagloomChipColors(option.colorToken)
                TagloomMenuItem(
                    selected = selected,
                    leadingIcon = {
                        if (selected) {
                            Text(
                                "✓",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    trailingIcon = catalog?.let { controller ->
                        {
                            InlineColorSwatchTrigger(
                                colorToken = option.colorToken,
                                enabled = !controller.busy,
                                triggerTestTag = "db-option-color-trigger-${option.id}",
                                onSelectColor = { nextColor ->
                                    scope.launch {
                                        controller.updateOptionColor(property, option.id, nextColor)
                                    }
                                },
                            )
                        }
                    },
                    onClick = {
                        onCommit(JsonPrimitive(option.id))
                        open = false
                    },
                ) {
                    Surface(
                        color = optionColors.container,
                        contentColor = optionColors.content,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, optionColors.border),
                    ) {
                        Text(
                            text = option.label,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染固定选项多选单元格，使用柔彩芯片呈现已选项并支持下拉行内直接改色。
 *
 * @param property 多选属性定义。
 * @param value 当前选项 ID 数组。
 * @param onCommit 提交新数组；空集合表示清除。
 */
@Composable
internal fun DatabaseMultiSelectCell(
    property: PropertyDefinition,
    value: JsonElement?,
    onCommit: (JsonElement?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val catalog = LocalPropertyOptionCatalog.current
    val scope = rememberCoroutineScope()
    val hoverSource = remember(property.id) { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val selectedIds = (value as? JsonArray)
        ?.mapNotNull { element -> (element as? JsonPrimitive)?.contentOrNull }
        ?.toSet()
        .orEmpty()
    val selectedOptions = property.options.filter { option -> option.id in selectedIds }

    Box {
        if (selectedOptions.isEmpty()) {
            val emptyBg by animateFlatInteractiveSurfaceColor(hovered = hovered || open)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                    .background(emptyBg)
                    .hoverable(hoverSource)
                    .tagloomHandPointer()
                    .clickable { open = true }
                    .padding(horizontal = 7.dp, vertical = 2.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.database_group_empty),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                    .hoverable(hoverSource)
                    .tagloomHandPointer()
                    .clickable { open = true },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                selectedOptions.take(3).forEach { option ->
                    val colors = resolveTagloomChipColors(option.colorToken)
                    Surface(
                        color = colors.container,
                        contentColor = colors.content,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, colors.border),
                    ) {
                        Text(
                            text = option.label,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (selectedOptions.size > 3) {
                    Text(
                        text = "+${selectedOptions.size - 3}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        TagloomDropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
        ) {
            TagloomMenuItem(
                text = stringResource(Res.string.database_group_empty),
                selected = selectedIds.isEmpty(),
                onClick = {
                    onCommit(null)
                    open = false
                },
            )
            if (property.options.isNotEmpty()) {
                TagloomMenuDivider()
            }
            property.options.forEach { option ->
                val selected = option.id in selectedIds
                val optionColors = resolveTagloomChipColors(option.colorToken)
                TagloomMenuItem(
                    selected = selected,
                    leadingIcon = {
                        if (selected) {
                            Text(
                                "✓",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    trailingIcon = catalog?.let { controller ->
                        {
                            InlineColorSwatchTrigger(
                                colorToken = option.colorToken,
                                enabled = !controller.busy,
                                triggerTestTag = "db-multi-option-color-trigger-${option.id}",
                                onSelectColor = { nextColor ->
                                    scope.launch {
                                        controller.updateOptionColor(property, option.id, nextColor)
                                    }
                                },
                            )
                        }
                    },
                    onClick = {
                        val nextIds = if (selected) selectedIds - option.id else selectedIds + option.id
                        val nextValue = property.options
                            .filter { candidate -> candidate.id in nextIds }
                            .map { candidate -> JsonPrimitive(candidate.id) }
                            .let(::JsonArray)
                            .takeUnless(JsonArray::isEmpty)
                        onCommit(nextValue)
                    },
                ) {
                    Surface(
                        color = optionColors.container,
                        contentColor = optionColors.content,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, optionColors.border),
                    ) {
                        Text(
                            text = option.label,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染带显式确认的文本、数字、日期或日期时间单元格，避免每个按键都创建加密事务。
 *
 * @param value 当前无 Locale 文本值。
 * @param propertyType 属性类型；标题列为空。
 * @param onCommit 提交新 JSON 值；空文本表示清除。
 */
@Composable
internal fun DatabaseTextCell(
    value: String,
    propertyType: String?,
    onCommit: (JsonElement?) -> Unit,
) {
    var draft by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = draft,
            onValueChange = { incoming -> draft = incoming },
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )
        if (draft != value) {
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(24.dp)
                    .tagloomHandPointer()
                    .clickable {
                        val next = when {
                            draft.isBlank() -> null
                            propertyType == PropertyTypes.NUMBER -> draft.toDoubleOrNull()?.let(::JsonPrimitive)
                            else -> JsonPrimitive(draft)
                        }
                        if (draft.isBlank() || next != null) onCommit(next)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

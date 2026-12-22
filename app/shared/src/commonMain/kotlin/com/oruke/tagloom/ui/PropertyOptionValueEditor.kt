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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染单选或多选属性的柔彩芯片、悬停快捷移除、搜索菜单、行内改色与自由创建入口。
 *
 * @param state 当前编辑器状态。
 * @param document 当前 Note 文档。
 * @param definition select 类属性定义。
 * @param effectiveValue 已解析默认值后的当前展示值。
 * @param editable 当前类型约束是否允许编辑。
 * @param multiple 是否允许同时选择多个选项。
 * @param onCreateOption 请求先持久化再选择一个自由输入选项。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MetadataSelectProperty(
    state: TagloomEditorState,
    document: EditorDocument,
    definition: PropertyDefinition,
    effectiveValue: JsonElement?,
    editable: Boolean,
    multiple: Boolean,
    onCreateOption: (PropertyId, String) -> Unit,
) {
    if (definition.hierarchical) {
        HierarchicalPropertyValue(state, document, definition, effectiveValue.stringContent().ifBlank { null }, editable)
        return
    }
    val catalog = LocalPropertyOptionCatalog.current
    val scope = rememberCoroutineScope()
    var menuOpen by remember(document.id, definition.id) { mutableStateOf(false) }
    var query by remember(document.id, definition.id) { mutableStateOf("") }
    val selectedIds = if (multiple) {
        effectiveValue.stringListContent().toSet()
    } else {
        effectiveValue.stringContent().takeIf(String::isNotEmpty)?.let(::setOf).orEmpty()
    }
    val visibleOptions = definition.options.filter { option ->
        query.isBlank() || option.label.contains(query, ignoreCase = true)
    }
    Box {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            selectedIds.forEach { selectedId ->
                val option = definition.options.firstOrNull { current -> current.id == selectedId }
                val chipLabel = option?.label ?: selectedId.take(12)
                PropertyOptionChip(
                    optionId = selectedId,
                    label = chipLabel,
                    colorToken = option?.colorToken,
                    enabled = editable,
                    removableOnHover = multiple && editable,
                    onClick = { menuOpen = true },
                    onRemove = if (multiple && editable) {
                        {
                            val next = (selectedIds - selectedId).sorted()
                            state.propertyEditor.updateMultiSelect(definition.id, next)
                        }
                    } else {
                        null
                    },
                )
            }
            if (selectedIds.isEmpty() || multiple) {
                MetadataInlineAction(
                    label = if (selectedIds.isEmpty()) {
                        stringResource(Res.string.editor_property_select)
                    } else {
                        "+"
                    },
                    enabled = editable,
                ) { menuOpen = true }
            }
        }
        TagloomDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = {
                menuOpen = false
                query = ""
            },
        ) {
            PopoverSearchField(
                value = query,
                placeholder = stringResource(Res.string.editor_property_search_or_enter_option),
                requestFocus = menuOpen,
                onValueChange = { value -> query = value },
            )
            visibleOptions.forEach { option ->
                val selected = option.id in selectedIds
                val chipColors = resolveTagloomChipColors(option.colorToken)
                TagloomMenuItem(
                    onClick = {
                        if (multiple) {
                            val next = if (selected) selectedIds - option.id else selectedIds + option.id
                            state.propertyEditor.updateMultiSelect(definition.id, next.sorted())
                        } else {
                            state.propertyEditor.updateSelect(definition.id, option.id.takeUnless { selected })
                            menuOpen = false
                            query = ""
                        }
                    },
                    selected = selected,
                    leadingIcon = {
                        if (selected) {
                            Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    },
                    trailingIcon = if (catalog != null && editable) {
                        {
                            InlineColorSwatchTrigger(
                                colorToken = option.colorToken,
                                enabled = !catalog.busy,
                                triggerTestTag = "option-color-trigger-${option.id}",
                                onSelectColor = { nextColor ->
                                    scope.launch {
                                        catalog.updateOptionColor(definition, option.id, nextColor)
                                    }
                                },
                            )
                        }
                    } else {
                        null
                    },
                ) {
                    Surface(
                        color = chipColors.container,
                        contentColor = chipColors.content,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, chipColors.border),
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
            val normalized = query.trim()
            val canCreate = definition.optionInputMode == PropertyOptionInputMode.FREE &&
                normalized.isNotEmpty() && definition.options.none { option ->
                    option.label.equals(normalized, ignoreCase = true)
                }
            if (canCreate) {
                TagloomMenuDivider()
                TagloomMenuItem(
                    text = stringResource(Res.string.editor_property_create_option, normalized),
                    leadingIcon = { Text("+", style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        menuOpen = false
                        query = ""
                        onCreateOption(definition.id, normalized)
                    },
                )
            }
            if (visibleOptions.isEmpty() && !canCreate) {
                TagloomMenuItem(
                    text = if (definition.optionInputMode == PropertyOptionInputMode.FIXED && definition.options.isEmpty()) {
                        stringResource(Res.string.editor_property_fixed_options_required)
                    } else {
                        stringResource(Res.string.editor_property_no_matching_options)
                    },
                    enabled = false,
                    onClick = {},
                )
            }
        }
    }
}

/**
 * 渲染一个已选属性柔彩芯片；点击本体打开选择菜单，多选场景下鼠标悬停时显示快捷 `×` 移除按钮。
 *
 * @param optionId 稳定选项 ID，用于自动化测试标识。
 * @param label 选项显示名称。
 * @param colorToken 选项语义色 token。
 * @param enabled 是否允许打开选择菜单。
 * @param removableOnHover 是否在悬停时揭示一键移除按钮。
 * @param onClick 打开菜单动作。
 * @param onRemove 点击快捷 `×` 移除该选项的回调。
 */
@Composable
private fun PropertyOptionChip(
    optionId: String,
    label: String,
    colorToken: String?,
    enabled: Boolean,
    removableOnHover: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val colors = resolveTagloomChipColors(colorToken)
    val interaction = remember(optionId) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val removeDescription = stringResource(Res.string.editor_tag_remove_chip, label)
    val borderColor = if (hovered && enabled) colors.content.copy(alpha = 0.42f) else colors.border

    Surface(
        modifier = Modifier
            .hoverable(interaction, enabled = enabled)
            .tagloomHandPointer(enabled)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .testTag("property-option-chip-$optionId"),
        color = colors.container,
        contentColor = colors.content,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(
                start = 8.dp,
                end = if (removableOnHover && hovered && onRemove != null) 4.dp else 8.dp,
                top = 3.dp,
                bottom = 3.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (removableOnHover && hovered && onRemove != null) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(colors.content.copy(alpha = 0.14f))
                        .tagloomHandPointer()
                        .clickable(role = Role.Button, onClick = onRemove)
                        .semantics { contentDescription = removeDescription }
                        .testTag("multiselect-chip-remove-$optionId"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_close),
                        contentDescription = removeDescription,
                        modifier = Modifier.size(9.dp),
                        tint = colors.content,
                    )
                }
            }
        }
    }
}

/**
 * 把稳定选项色 token 映射为主题内的柔彩背景色与前景色，委托给全局 [resolveTagloomChipColors]。
 *
 * @param colorToken 选项定义中的语义 token。
 * @return chip 背景色与前景色。
 */
@Composable
internal fun optionChipColors(colorToken: String?): Pair<Color, Color> {
    val resolved = resolveTagloomChipColors(colorToken)
    return resolved.container to resolved.content
}

/**
 * 安全读取多选属性中的稳定选项 ID。
 *
 * @return 忽略非字符串成员后的选项 ID。
 */
private fun JsonElement?.stringListContent(): List<String> = runCatching {
    this?.jsonArray?.mapNotNull { element -> element.jsonPrimitive.contentOrNull }.orEmpty()
}.getOrDefault(emptyList())

/**
 * 安全读取单选属性中的稳定选项 ID。
 *
 * @return 字符串选项 ID；类型不匹配时为空。
 */
private fun JsonElement?.stringContent(): String = runCatching {
    this?.jsonPrimitive?.contentOrNull.orEmpty()
}.getOrDefault("")

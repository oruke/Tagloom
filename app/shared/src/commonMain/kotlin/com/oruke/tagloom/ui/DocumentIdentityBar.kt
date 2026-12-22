package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.domain.tag.TagResolution
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.objectTypeState
import com.oruke.tagloom.core.workspace.WorkspaceDefaultSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.resolveEffectiveTags
import com.oruke.tagloom.editor.setAppliedObjectType
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染标题正下方的对象身份条（层级路径开关、柔彩笔记类型徽章与柔彩普通 `#标签` 胶囊组）。
 *
 * @param state 当前编辑器及工作区 schema。
 * @param document 当前笔记。
 * @param onCreateType 请求创建并应用一个对象类型。
 * @param onOpenType 请求查看或编辑对象类型定义。
 * @param onCreateTag 请求持久化并选择一个自由普通标签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DocumentIdentityBar(
    state: TagloomEditorState,
    document: EditorDocument,
    onCreateType: (String) -> Unit,
    onOpenType: (TagDefinition) -> Unit,
    onCreateTag: (PropertyId, String) -> Unit,
) {
    var showHierarchy by remember(document.id) { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("note-identity-bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        HierarchyToggle(
            expanded = showHierarchy,
            onClick = { showHierarchy = !showHierarchy },
        )
        ObjectTypeSelector(
            state = state,
            document = document,
            showHierarchy = showHierarchy,
            onCreate = onCreateType,
            onOpenDefinition = onOpenType,
        )
        OrdinaryTagSelector(
            state = state,
            document = document,
            onCreateTag = onCreateTag,
        )
    }
}

/**
 * 渲染对象类型父级路径的紧凑扁平开关图标。
 *
 * @param expanded 当前是否展示父级路径。
 * @param onClick 切换动作。
 */
@Composable
private fun HierarchyToggle(
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(
        hovered = hovered,
        selected = expanded,
        restingColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
    val iconColor = if (expanded || hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val borderColor = if (expanded) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
    } else if (hovered) {
        MaterialTheme.colorScheme.outline
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val hierarchyDescription = if (expanded) {
        stringResource(Res.string.editor_identity_collapse_hierarchy)
    } else {
        stringResource(Res.string.editor_identity_expand_hierarchy)
    }
    Surface(
        modifier = Modifier
            .size(26.dp)
            .hoverable(interaction)
            .tagloomHandPointer()
            .semantics {
                contentDescription = hierarchyDescription
                role = Role.Button
            }
            .clickable(onClick = onClick),
        color = bg,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
    ) {
        Canvas(Modifier.padding(6.dp)) {
            val stroke = 1.3.dp.toPx()
            drawLine(iconColor, start = center.copy(x = size.width * 0.28f), end = center.copy(x = size.width * 0.72f), strokeWidth = stroke)
            drawLine(
                iconColor,
                start = center.copy(x = size.width * 0.28f),
                end = center.copy(x = size.width * 0.72f, y = size.height * 0.24f),
                strokeWidth = stroke,
            )
            drawLine(
                iconColor,
                start = center.copy(x = size.width * 0.28f),
                end = center.copy(x = size.width * 0.72f, y = size.height * 0.76f),
                strokeWidth = stroke,
            )
            drawCircle(iconColor, radius = 1.7.dp.toPx(), center = center.copy(x = size.width * 0.22f))
            drawCircle(iconColor, radius = 1.7.dp.toPx(), center = center.copy(x = size.width * 0.78f, y = size.height * 0.22f))
            drawCircle(iconColor, radius = 1.7.dp.toPx(), center = center.copy(x = size.width * 0.78f, y = size.height * 0.78f))
        }
    }
}

/**
 * 渲染唯一应用类型柔彩徽章及其单选搜索菜单。
 *
 * @param state 当前编辑器及类型目录。
 * @param document 当前笔记。
 * @param showHierarchy 是否显示完整有效父级路径。
 * @param onCreate 请求创建类型。
 * @param onOpenDefinition 请求查看或编辑类型定义。
 */
@Composable
private fun ObjectTypeSelector(
    state: TagloomEditorState,
    document: EditorDocument,
    showHierarchy: Boolean,
    onCreate: (String) -> Unit,
    onOpenDefinition: (TagDefinition) -> Unit,
) {
    val rootType = state.tagDefinitions.firstOrNull { definition ->
        definition.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID
    } ?: WorkspaceDefaultSchemas.noteTagDefinition()
    val typeState = document.note.objectTypeState(rootType.id)
    val appliedType = typeState.appliedTypeId?.let { appliedId ->
        state.tagDefinitions.firstOrNull { definition -> definition.id == appliedId }
    }
    val effectiveColorToken = appliedType?.colorToken ?: rootType.colorToken
    val hasExplicitColor = TagloomColorPalette.swatchFor(effectiveColorToken) != null
    val typeColors = resolveTagloomChipColors(effectiveColorToken)
    val label = when {
        typeState.requiresResolution -> stringResource(
            Res.string.editor_identity_resolve_type,
            typeState.candidateTypeIds.size,
        )
        showHierarchy && appliedType != null -> state.objectTypePath(appliedType.id)
        else -> appliedType?.name ?: rootType.name
    }
    var expanded by remember(document.id) { mutableStateOf(false) }
    var query by remember(document.id) { mutableStateOf("") }
    val interaction = remember(document.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val containerColor = when {
        typeState.requiresResolution -> MaterialTheme.colorScheme.errorContainer
        hasExplicitColor -> typeColors.container
        hovered || expanded -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        typeState.requiresResolution -> MaterialTheme.colorScheme.onErrorContainer
        hasExplicitColor -> typeColors.content
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        typeState.requiresResolution -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
        hasExplicitColor -> if (hovered || expanded) typeColors.content.copy(alpha = 0.42f) else typeColors.border
        hovered || expanded -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Box {
        Surface(
            modifier = Modifier
                .height(26.dp)
                .hoverable(interaction)
                .tagloomHandPointer()
                .clickable { expanded = true }
                .testTag("note-object-type-selector"),
            color = containerColor,
            contentColor = contentColor,
            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val iconKey = appliedType?.iconKey ?: rootType.iconKey
                if (iconKey != null) {
                    SupertagIcon(
                        key = iconKey,
                        modifier = Modifier.size(14.dp),
                        tint = if (hasExplicitColor) typeColors.content else MaterialTheme.colorScheme.primary,
                    )
                } else if (hasExplicitColor) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(typeColors.dot),
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                TagloomChevronDown(
                    modifier = Modifier.size(10.dp),
                    color = contentColor.copy(alpha = 0.72f),
                )
            }
        }
        TagloomDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                query = ""
            },
        ) {
            PopoverSearchField(
                value = query,
                placeholder = stringResource(Res.string.editor_identity_search_object_types),
                requestFocus = expanded,
                onValueChange = { value -> query = value },
            )
            val candidates = (listOf(rootType) + state.tagDefinitions.filterNot { definition -> definition.id == rootType.id })
                .distinctBy(TagDefinition::id)
                .filter { definition -> query.isBlank() || definition.name.contains(query, ignoreCase = true) }
            candidates.forEach { definition ->
                val selected = if (definition.id == rootType.id) {
                    typeState.appliedTypeId == null && !typeState.requiresResolution
                } else {
                    definition.id == typeState.appliedTypeId
                }
                val defHasColor = TagloomColorPalette.swatchFor(definition.colorToken) != null
                val defColors = resolveTagloomChipColors(definition.colorToken)
                TagloomMenuItem(
                    text = definition.name,
                    leadingIcon = when {
                        definition.iconKey != null -> {
                            {
                                SupertagIcon(
                                    key = definition.iconKey,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (defHasColor) defColors.content else MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        defHasColor -> {
                            {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(defColors.dot),
                                )
                            }
                        }
                        else -> null
                    },
                    trailingText = when {
                        definition.id == rootType.id -> stringResource(Res.string.editor_identity_root_type_readonly)
                        selected -> stringResource(Res.string.editor_identity_applied)
                        else -> null
                    },
                    trailingIcon = {
                        Text(
                            if (definition.id == rootType.id) {
                                stringResource(Res.string.editor_action_view)
                            } else {
                                stringResource(Res.string.editor_action_edit)
                            },
                            modifier = Modifier
                                .tagloomHandPointer()
                                .clickable {
                                    expanded = false
                                    query = ""
                                    onOpenDefinition(definition)
                                },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    selected = selected,
                    onClick = {
                        state.setAppliedObjectType(definition.id.takeUnless { id -> id == rootType.id })
                        expanded = false
                        query = ""
                    },
                )
            }
            TagloomMenuDivider()
            val normalized = query.trim()
            TagloomMenuItem(
                text = if (normalized.isEmpty()) {
                    stringResource(Res.string.editor_identity_create_object_type)
                } else {
                    stringResource(Res.string.editor_identity_create_named_object_type, normalized)
                },
                leadingIcon = { Text("+", style = MaterialTheme.typography.bodyMedium) },
                onClick = {
                    expanded = false
                    query = ""
                    onCreate(normalized)
                },
            )
        }
    }
}

/**
 * 按稳定继承顺序生成应用类型的父级展示路径。
 *
 * @param appliedTypeId 唯一应用类型 ID。
 * @return 可在身份 chip 中直接显示的路径；解析失败时回退到类型名称。
 */
private fun TagloomEditorState.objectTypePath(appliedTypeId: TagId): String {
    val resolution = resolveEffectiveTags(listOf(appliedTypeId))
    if (resolution !is TagResolution.Success) {
        return tagDefinitions.firstOrNull { definition -> definition.id == appliedTypeId }?.name ?: appliedTypeId.value
    }
    val namesById = tagDefinitions.associate { definition -> definition.id to definition.name }
    return resolution.tags.joinToString(" › ") { resolved -> namesById[resolved.tagId] ?: resolved.tagId.value }
}

/**
 * 渲染普通 `#标签` 柔彩胶囊、悬停快捷移除与支持行内改色的自由多选菜单。
 *
 * @param state 当前编辑器及普通标签目录。
 * @param document 当前笔记。
 * @param onCreateTag 请求先持久化再选择新标签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrdinaryTagSelector(
    state: TagloomEditorState,
    document: EditorDocument,
    onCreateTag: (PropertyId, String) -> Unit,
) {
    val catalog = LocalPropertyOptionCatalog.current
    val scope = rememberCoroutineScope()
    val definition = state.propertyDefinitions.firstOrNull { property ->
        property.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID
    } ?: WorkspaceDefaultSchemas.ordinaryTagsPropertyDefinition()
    val selectedIds = state.propertyEditor.stringListValue(document.note, definition.id)
    var expanded by remember(document.id) { mutableStateOf(false) }
    var query by remember(document.id) { mutableStateOf("") }
    Box {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            selectedIds.forEach { optionId ->
                val option = definition.options.firstOrNull { current -> current.id == optionId }
                val label = option?.label ?: optionId.take(12)
                OrdinaryTagChip(
                    optionId = optionId,
                    label = label,
                    colorToken = option?.colorToken,
                    onClick = { expanded = true },
                    onRemove = {
                        val next = selectedIds.filterNot { it == optionId }.sorted()
                        state.propertyEditor.updateMultiSelect(definition.id, next)
                    },
                )
            }
            IdentityAddButton(
                compact = selectedIds.isNotEmpty(),
                onClick = { expanded = true },
            )
        }
        TagloomDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                query = ""
            },
        ) {
            PopoverSearchField(
                value = query,
                placeholder = stringResource(Res.string.editor_identity_search_or_enter_tag),
                requestFocus = expanded,
                onValueChange = { value -> query = value },
            )
            val selectedSet = selectedIds.toSet()
            val candidates = definition.options.filter { option ->
                query.isBlank() || option.label.contains(query, ignoreCase = true)
            }
            candidates.forEach { option ->
                val selected = option.id in selectedSet
                val tagColors = resolveTagloomChipColors(option.colorToken)
                TagloomMenuItem(
                    leadingIcon = {
                        if (selected) {
                            Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    },
                    trailingIcon = catalog?.let { controller ->
                        {
                            InlineColorSwatchTrigger(
                                colorToken = option.colorToken,
                                enabled = !controller.busy,
                                triggerTestTag = "tag-color-trigger-${option.id}",
                                onSelectColor = { nextColor ->
                                    scope.launch {
                                        controller.updateOptionColor(definition, option.id, nextColor)
                                    }
                                },
                            )
                        }
                    },
                    selected = selected,
                    onClick = {
                        val next = if (selected) selectedSet - option.id else selectedSet + option.id
                        state.propertyEditor.updateMultiSelect(definition.id, next.sorted())
                    },
                ) {
                    Surface(
                        color = tagColors.container,
                        contentColor = tagColors.content,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.TagPillCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagColors.border),
                    ) {
                        Text(
                            text = "#${option.label}",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val normalized = query.trim().removePrefix("#").trim()
            val canCreate = definition.optionInputMode == PropertyOptionInputMode.FREE &&
                normalized.isNotEmpty() && definition.options.none { option ->
                    option.label.equals(normalized, ignoreCase = true)
                }
            if (canCreate) {
                TagloomMenuDivider()
                TagloomMenuItem(
                    text = stringResource(Res.string.editor_identity_create_tag, normalized),
                    leadingIcon = { Text("+", style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        expanded = false
                        query = ""
                        onCreateTag(definition.id, normalized)
                    },
                )
            }
            if (candidates.isEmpty() && !canCreate && query.isNotBlank()) {
                TagloomMenuItem(
                    text = stringResource(Res.string.editor_identity_no_matching_tags),
                    enabled = false,
                    onClick = {},
                )
            }
        }
    }
}

/**
 * 渲染支持 Anytype 柔彩与悬停快捷 `×` 移除的普通 `#标签` 胶囊；点击本体仍打开标签多选菜单。
 *
 * @param optionId 稳定标签选项 ID。
 * @param label 标签显示名。
 * @param colorToken 标签语义颜色 token。
 * @param onClick 打开标签选择菜单。
 * @param onRemove 点击悬停出现的 `×` 一键移除该标签。
 */
@Composable
private fun OrdinaryTagChip(
    optionId: String,
    label: String,
    colorToken: String?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = resolveTagloomChipColors(colorToken)
    val interaction = remember(optionId) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val removeDescription = stringResource(Res.string.editor_tag_remove_chip, label)
    val borderColor = if (hovered) colors.content.copy(alpha = 0.42f) else colors.border

    Surface(
        modifier = Modifier
            .height(26.dp)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(onClick = onClick)
            .testTag("ordinary-tag-chip-$optionId"),
        color = colors.container,
        contentColor = colors.content,
        shape = RoundedCornerShape(TagloomSurfaceTokens.TagPillCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(
                start = 9.dp,
                end = if (hovered) 4.dp else 9.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "#$label",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hovered) {
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(colors.content.copy(alpha = 0.14f))
                        .tagloomHandPointer()
                        .clickable(role = Role.Button, onClick = onRemove)
                        .semantics { contentDescription = removeDescription }
                        .testTag("tag-chip-remove-$optionId"),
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
 * 渲染标签组末尾的低干扰扁平添加入口。
 *
 * @param compact 已有标签时收紧为紧凑加号按钮。
 * @param onClick 打开标签多选菜单。
 */
@Composable
private fun IdentityAddButton(
    compact: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(
        hovered = hovered,
        restingColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
    val borderColor = if (hovered) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant

    Surface(
        modifier = Modifier
            .height(26.dp)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(onClick = onClick)
            .testTag("ordinary-tag-add-button"),
        color = bg,
        contentColor = if (hovered) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 7.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_plus),
                contentDescription = if (compact) stringResource(Res.string.editor_identity_add_tag) else null,
                modifier = Modifier.size(12.dp),
            )
            if (!compact) {
                Text(
                    text = stringResource(Res.string.editor_identity_add_tag).removePrefix("+").trim(),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/**
 * 渲染浮层顶部可持续输入并自动聚焦的搜索框。
 *
 * @param value 当前查询。
 * @param placeholder 空查询提示。
 * @param requestFocus 浮层打开后是否请求输入焦点。
 * @param onValueChange 查询更新动作。
 */
@Composable
internal fun PopoverSearchField(
    value: String,
    placeholder: String,
    requestFocus: Boolean,
    onValueChange: (String) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (requestFocus) focusRequester.requestFocus()
    }
    Surface(
        modifier = Modifier.width(300.dp).padding(horizontal = 6.dp, vertical = 6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).padding(horizontal = 10.dp, vertical = 7.dp),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                Box {
                    if (value.isBlank()) {
                        Text(placeholder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    innerTextField()
                }
            },
        )
    }
}

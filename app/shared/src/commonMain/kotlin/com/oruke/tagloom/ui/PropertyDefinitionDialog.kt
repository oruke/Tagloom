package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.editor.PropertyDefinitionDestination
import com.oruke.tagloom.editor.PropertyOptionDraft
import com.oruke.tagloom.editor.requiresPropertyOptions
import com.oruke.tagloom.editor.toEditorDraft
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 保存属性定义对话框的编辑目标与新建初始名称。
 */
internal data class PropertyDialogRequest(
    /** 既有定义；为空表示新建。 */
    val existing: PropertyDefinition?,
    /** 打开对话框时预填名称。 */
    val initialName: String,
)

/**
 * 承载属性定义对话框确认后提交的全部 schema 配置项。
 */
internal data class PropertyDefinitionFormSubmission(
    /** 用户输入的属性名称。 */
    val name: String,
    /** 协议属性类型。 */
    val type: String,
    /** 选项类属性的输入模式。 */
    val optionInputMode: PropertyOptionInputMode,
    /** 选项类属性的有序草稿列表。 */
    val options: List<PropertyOptionDraft>,
    /** 是否启用层级树（单选层级或级联属性）。 */
    val hierarchical: Boolean,
    /** 级联属性是否仅允许选择末级叶子节点。 */
    val cascaderLeafOnly: Boolean,
    /** 关系属性限定的目标笔记类型 ID；为空表示任意笔记。 */
    val relationTargetTagId: TagId?,
    /** 关系属性是否允许关联多篇笔记。 */
    val relationMultiple: Boolean,
    /** 新属性创建落点。 */
    val destination: PropertyDefinitionDestination,
)

/**
 * 渲染属性名称、类型、层级/级联选项、关系约束和创建落点编辑对话框。
 *
 * 选项以独立草稿保留既有 ID，因此新增、重命名或移除一个选项不会改变其他选项的身份。
 *
 * @param request 既有定义或新建初始名称。
 * @param tagDefinitions 可接收新属性 schema 或作为关系目标约束的对象类型目录。
 * @param fixedDestination 宿主固定的创建目标；指定时不显示无关目标选择。
 * @param onDismiss 取消编辑。
 * @param onConfirm 提交完整表单配置。
 */
@Composable
internal fun PropertyDefinitionDialog(
    request: PropertyDialogRequest,
    tagDefinitions: List<TagDefinition>,
    fixedDestination: PropertyDefinitionDestination? = null,
    onDismiss: () -> Unit,
    onConfirm: (PropertyDefinitionFormSubmission) -> Unit,
) {
    var name by remember(request) { mutableStateOf(request.initialName) }
    var type by remember(request) { mutableStateOf(request.existing?.type ?: PropertyTypes.TEXT) }
    var optionDrafts by remember(request) {
        mutableStateOf(request.existing?.options?.map { option -> option.toEditorDraft() }.orEmpty())
    }
    var optionInputMode by remember(request) {
        mutableStateOf(request.existing?.optionInputMode ?: PropertyOptionInputMode.FIXED)
    }
    var typeMenuOpen by remember(request) { mutableStateOf(false) }
    var hierarchical by remember(request) { mutableStateOf(request.existing?.hierarchical == true) }
    var cascaderLeafOnly by remember(request) { mutableStateOf(request.existing?.cascaderLeafOnly == true) }
    var relationTargetTagId by remember(request) { mutableStateOf(request.existing?.relationTargetTagId) }
    var relationMultiple by remember(request) { mutableStateOf(request.existing?.relationMultiple ?: true) }
    var draftSequence by remember(request) { mutableStateOf(0) }
    var creationScope by remember(request) { mutableStateOf(PropertyCreationScope.CURRENT_NOTE) }
    var selectedTagId by remember(request, tagDefinitions) { mutableStateOf(tagDefinitions.firstOrNull()?.id) }

    val effectiveHierarchical = type == PropertyTypes.CASCADER || (type == PropertyTypes.SELECT && hierarchical)
    val effectiveInputMode = if (type == PropertyTypes.CASCADER) PropertyOptionInputMode.FIXED else optionInputMode
    val normalizedLabels = optionDrafts.map { option ->
        (if (effectiveHierarchical) option.parentOptionId.orEmpty() + "\u0000" else "") + option.label.trim().lowercase()
    }
    val hasBlankOption = optionDrafts.any { it.label.trim().isEmpty() }
    val hasDuplicateOption = normalizedLabels.distinct().size != normalizedLabels.size
    val optionsValid = !type.requiresPropertyOptions() || (
        (effectiveInputMode == PropertyOptionInputMode.FREE || optionDrafts.isNotEmpty()) &&
            !hasBlankOption && !hasDuplicateOption
        )
    val nextOptionLabel = nextOptionLabel(optionDrafts)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (request.existing == null) {
                    stringResource(Res.string.editor_property_new)
                } else {
                    stringResource(Res.string.editor_property_edit)
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value -> name = value },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(Res.string.editor_property_name)) },
                    singleLine = true,
                )
                PropertyTypePicker(
                    type = type,
                    expanded = typeMenuOpen,
                    editable = request.existing == null,
                    onExpandedChange = { expanded -> typeMenuOpen = expanded },
                    onTypeSelected = { selected ->
                        type = selected
                        if (selected == PropertyTypes.CASCADER) {
                            hierarchical = true
                            optionInputMode = PropertyOptionInputMode.FIXED
                        }
                    },
                )
                if (request.existing != null) {
                    Text(
                        stringResource(Res.string.editor_property_existing_type_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (type.requiresPropertyOptions()) {
                    if (type == PropertyTypes.SELECT) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = hierarchical,
                                onCheckedChange = { checked ->
                                    hierarchical = checked
                                    if (!checked) optionDrafts = optionDrafts.map { it.copy(parentOptionId = null) }
                                },
                                enabled = request.existing?.id?.let { !BuiltinNoteTypePolicy.requiresHierarchical(it) } ?: true,
                            )
                            Text(stringResource(Res.string.option_hierarchical), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (type == PropertyTypes.CASCADER) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = cascaderLeafOnly,
                                onCheckedChange = { cascaderLeafOnly = it },
                            )
                            Column {
                                Text(
                                    stringResource(Res.string.property_cascader_leaf_only),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    stringResource(Res.string.property_cascader_leaf_only_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        PropertyOptionInputModePicker(
                            mode = optionInputMode,
                            onModeChange = { selected -> optionInputMode = selected },
                        )
                    }
                    PropertyOptionDraftList(
                        options = optionDrafts,
                        inputMode = effectiveInputMode,
                        hasBlankOption = hasBlankOption,
                        hasDuplicateOption = hasDuplicateOption,
                        hierarchical = effectiveHierarchical,
                        onParentChange = { index, parent ->
                            optionDrafts = optionDrafts.mapIndexed { position, option ->
                                if (position == index) option.copy(parentOptionId = parent) else option
                            }
                        },
                        usedOptionIds = request.existing?.let { existingProp ->
                            LocalPropertyOptionCatalog.current?.used(existingProp.id).orEmpty() +
                                BuiltinNoteTypePolicy.protectedOptionIdsFor(existingProp.id)
                        }.orEmpty(),
                        onLabelChange = { index, label ->
                            optionDrafts = optionDrafts.mapIndexed { currentIndex, option ->
                                if (currentIndex == index) option.copy(label = label) else option
                            }
                        },
                        onColorChange = { index, colorToken ->
                            optionDrafts = optionDrafts.mapIndexed { currentIndex, option ->
                                if (currentIndex == index) option.copy(colorToken = colorToken) else option
                            }
                        },
                        onRemove = { index ->
                            optionDrafts = optionDrafts.filterIndexed { currentIndex, _ -> currentIndex != index }
                        },
                        onAdd = {
                            optionDrafts += PropertyOptionDraft(
                                id = null,
                                label = nextOptionLabel,
                                colorToken = com.oruke.tagloom.core.model.SemanticColorTokens.nextAutoColorToken(
                                    optionDrafts.map(PropertyOptionDraft::colorToken),
                                ),
                                draftId = "draft-${draftSequence++}",
                            )
                        },
                    )
                }
                if (type == PropertyTypes.RELATION) {
                    RelationSchemaConfigSection(
                        tagDefinitions = tagDefinitions,
                        targetTagId = relationTargetTagId,
                        multiple = relationMultiple,
                        onTargetTagChange = { relationTargetTagId = it },
                        onMultipleChange = { relationMultiple = it },
                    )
                }
                if (request.existing == null && fixedDestination == null) {
                    PropertyDestinationPicker(
                        scope = creationScope,
                        tagDefinitions = tagDefinitions,
                        selectedTagId = selectedTagId,
                        onScopeChange = { scope -> creationScope = scope },
                        onTagChange = { tagId -> selectedTagId = tagId },
                    )
                }
            }
        },
        confirmButton = {
            val destination = fixedDestination ?: when {
                request.existing != null -> PropertyDefinitionDestination.Workspace
                creationScope == PropertyCreationScope.CURRENT_NOTE -> PropertyDefinitionDestination.CurrentNote
                creationScope == PropertyCreationScope.WORKSPACE -> PropertyDefinitionDestination.Workspace
                else -> selectedTagId?.let(PropertyDefinitionDestination::Tag)
            }
            Button(
                onClick = {
                    onConfirm(
                        PropertyDefinitionFormSubmission(
                            name = name,
                            type = type,
                            optionInputMode = effectiveInputMode,
                            options = optionDrafts,
                            hierarchical = effectiveHierarchical,
                            cascaderLeafOnly = type == PropertyTypes.CASCADER && cascaderLeafOnly,
                            relationTargetTagId = if (type == PropertyTypes.RELATION) relationTargetTagId else null,
                            relationMultiple = if (type == PropertyTypes.RELATION) relationMultiple else true,
                            destination = requireNotNull(destination),
                        ),
                    )
                },
                enabled = name.isNotBlank() && optionsValid && destination != null,
            ) {
                Text(destination.confirmLabel(request.existing != null, tagDefinitions))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.workspace_action_cancel))
            }
        },
    )
}

/**
 * 渲染关系属性（`relation`）的目标笔记类型限定与多选开关。
 *
 * @param tagDefinitions 工作区可用笔记类型列表。
 * @param targetTagId 当前限定的目标笔记类型 ID；为空表示允许关联任意笔记。
 * @param multiple 是否允许关联多篇笔记。
 * @param onTargetTagChange 更新目标笔记类型回调。
 * @param onMultipleChange 更新单/多关联开关回调。
 */
@Composable
private fun RelationSchemaConfigSection(
    tagDefinitions: List<TagDefinition>,
    targetTagId: TagId?,
    multiple: Boolean,
    onTargetTagChange: (TagId?) -> Unit,
    onMultipleChange: (Boolean) -> Unit,
) {
    var targetMenuOpen by remember { mutableStateOf(false) }
    val selectedName = targetTagId?.let { id -> tagDefinitions.firstOrNull { it.id == id }?.name }
        ?: stringResource(Res.string.property_relation_any_type)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.property_relation_target_type), style = MaterialTheme.typography.titleSmall)
        Box {
            OutlinedButton(onClick = { targetMenuOpen = true }) {
                Text(selectedName)
            }
            TagloomDropdownMenu(expanded = targetMenuOpen, onDismissRequest = { targetMenuOpen = false }) {
                TagloomMenuItem(
                    text = stringResource(Res.string.property_relation_any_type),
                    leadingIcon = if (targetTagId == null) {
                        { Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                    } else {
                        null
                    },
                    selected = targetTagId == null,
                    onClick = {
                        onTargetTagChange(null)
                        targetMenuOpen = false
                    },
                )
                tagDefinitions.forEach { tag ->
                    val selected = tag.id == targetTagId
                    TagloomMenuItem(
                        text = tag.name,
                        leadingIcon = if (selected) {
                            { Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                        } else {
                            null
                        },
                        selected = selected,
                        onClick = {
                            onTargetTagChange(tag.id)
                            targetMenuOpen = false
                        },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = multiple, onCheckedChange = onMultipleChange)
            Text(stringResource(Res.string.property_relation_multiple), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * 渲染 select 类属性的固定选项与自由输入策略。
 *
 * @param mode 当前选项输入模式。
 * @param onModeChange 切换输入模式。
 */
@Composable
private fun PropertyOptionInputModePicker(
    mode: PropertyOptionInputMode,
    onModeChange: (PropertyOptionInputMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.editor_property_option_source), style = MaterialTheme.typography.titleSmall)
        OptionInputModeChoice(
            label = stringResource(Res.string.editor_property_option_fixed),
            description = stringResource(Res.string.editor_property_option_fixed_description),
            selected = mode == PropertyOptionInputMode.FIXED,
        ) { onModeChange(PropertyOptionInputMode.FIXED) }
        OptionInputModeChoice(
            label = stringResource(Res.string.editor_property_option_free),
            description = stringResource(Res.string.editor_property_option_free_description),
            selected = mode == PropertyOptionInputMode.FREE,
        ) { onModeChange(PropertyOptionInputMode.FREE) }
    }
}

/**
 * 渲染一个选项输入策略及其影响说明。
 *
 * @param label 策略名称。
 * @param description 策略效果。
 * @param selected 当前是否选中。
 * @param onClick 选择动作。
 */
@Composable
private fun OptionInputModeChoice(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 渲染新属性的三种产品级落点：当前笔记、对象类型或工作区目录。
 *
 * @param scope 当前落点类别。
 * @param tagDefinitions 可选择标签。
 * @param selectedTagId 当前标签目标。
 * @param onScopeChange 切换落点类别。
 * @param onTagChange 选择标签目标。
 */
@Composable
private fun PropertyDestinationPicker(
    scope: PropertyCreationScope,
    tagDefinitions: List<TagDefinition>,
    selectedTagId: TagId?,
    onScopeChange: (PropertyCreationScope) -> Unit,
    onTagChange: (TagId) -> Unit,
) {
    var tagMenuOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.editor_property_create_to), style = MaterialTheme.typography.titleSmall)
        DestinationChoice(
            label = stringResource(Res.string.editor_property_current_note),
            description = stringResource(Res.string.editor_property_current_note_description),
            selected = scope == PropertyCreationScope.CURRENT_NOTE,
            enabled = true,
        ) { onScopeChange(PropertyCreationScope.CURRENT_NOTE) }
        DestinationChoice(
            label = stringResource(Res.string.editor_property_object_type),
            description = stringResource(Res.string.editor_property_object_type_description),
            selected = scope == PropertyCreationScope.TAG,
            enabled = tagDefinitions.isNotEmpty(),
        ) { onScopeChange(PropertyCreationScope.TAG) }
        if (scope == PropertyCreationScope.TAG && tagDefinitions.isNotEmpty()) {
            Box {
                val selectedName = tagDefinitions.firstOrNull { definition -> definition.id == selectedTagId }?.name
                OutlinedButton(onClick = { tagMenuOpen = true }) {
                    Text(selectedName ?: stringResource(Res.string.editor_property_choose_type))
                }
                TagloomDropdownMenu(expanded = tagMenuOpen, onDismissRequest = { tagMenuOpen = false }) {
                    tagDefinitions.forEach { definition ->
                        val selected = definition.id == selectedTagId
                        TagloomMenuItem(
                            text = definition.name,
                            leadingIcon = if (selected) {
                                { Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                            } else {
                                null
                            },
                            selected = selected,
                            onClick = {
                                onTagChange(definition.id)
                                tagMenuOpen = false
                            },
                        )
                    }
                }
            }
        }
        DestinationChoice(
            label = stringResource(Res.string.editor_property_workspace_only),
            description = stringResource(Res.string.editor_property_workspace_only_description),
            selected = scope == PropertyCreationScope.WORKSPACE,
            enabled = true,
        ) { onScopeChange(PropertyCreationScope.WORKSPACE) }
    }
}

/**
 * 渲染一个属性创建落点及其影响说明。
 *
 * @param label 落点名称。
 * @param description 落点影响。
 * @param selected 是否已选择。
 * @param enabled 是否可用。
 * @param onClick 选择动作。
 */
@Composable
private fun DestinationChoice(
    label: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Column {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 返回属性对话框确认按钮应展示的明确结果。
 *
 * @param editing 是否编辑既有定义。
 * @param tags 当前标签目录。
 * @return 面向用户的保存动作文本。
 */
@Composable
private fun PropertyDefinitionDestination?.confirmLabel(
    editing: Boolean,
    tags: List<TagDefinition>,
): String = when {
    editing -> stringResource(Res.string.workspace_action_save)
    this == PropertyDefinitionDestination.CurrentNote -> {
        stringResource(Res.string.editor_property_confirm_current_note)
    }
    this == PropertyDefinitionDestination.Workspace -> {
        stringResource(Res.string.editor_property_confirm_workspace)
    }
    this is PropertyDefinitionDestination.Tag -> {
        val name = tags.firstOrNull { definition -> definition.id == tagId }?.name
            ?: stringResource(Res.string.editor_property_object_type)
        stringResource(Res.string.editor_property_confirm_bind_type, name)
    }
    else -> stringResource(Res.string.editor_property_confirm_choose_destination)
}

/** 区分新属性对话框中的三种创建层级。 */
private enum class PropertyCreationScope {
    /** 只绑定当前笔记。 */
    CURRENT_NOTE,

    /** 绑定一个对象类型。 */
    TAG,

    /** 仅进入工作区属性目录。 */
    WORKSPACE,
}

/**
 * 渲染可切换的属性类型按钮；既有定义只显示当前类型。
 *
 * @param type 当前类型。
 * @param expanded 类型菜单是否展开。
 * @param editable 是否允许改变类型。
 * @param onExpandedChange 请求切换菜单状态。
 * @param onTypeSelected 选择一个新类型。
 */
@Composable
private fun PropertyTypePicker(
    type: String,
    expanded: Boolean,
    editable: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onTypeSelected: (String) -> Unit,
) {
    Box {
        OutlinedButton(
            onClick = { onExpandedChange(true) },
            enabled = editable,
        ) {
            Text(stringResource(Res.string.editor_property_type_prefix, type.localizedDisplayName()))
        }
        TagloomDropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            EDITABLE_PROPERTY_TYPES.forEach { candidate ->
                val selected = candidate == type
                TagloomMenuItem(
                    text = candidate.localizedDisplayName(),
                    leadingIcon = if (selected) {
                        { Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                    } else {
                        null
                    },
                    selected = selected,
                    onClick = {
                        onTypeSelected(candidate)
                        onExpandedChange(false)
                    },
                )
            }
        }
    }
}

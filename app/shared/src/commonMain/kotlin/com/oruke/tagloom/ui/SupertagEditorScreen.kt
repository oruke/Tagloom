package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/** 保存超级标签编辑意图，不在编辑过程中修改已确认定义。 */
internal data class SupertagEditRequest(
    /** 原定义或带稳定 ID 的新建草稿。 */
    val definition: TagDefinition,
    /** 保存成功后是否应用到发起编辑的笔记。 */
    val attachToSelected: Boolean = false,
)

/** 将笔记内维护入口路由到同一独立维护页，避免复制一套编辑与保存状态。 */
internal val LocalSupertagEditor = staticCompositionLocalOf<(TagDefinition, Boolean) -> Unit> { { _, _ -> } }

/**
 * 渲染层次扁平风格的超级标签维护页：置顶扁平操作栏 + 5 组细描边分区卡片，
 * 名称、图标、类型颜色、继承、AI 权限、属性绑定与正文模板均只在确认保存后生效。
 *
 * @param state 当前笔记及 schema 目录。
 * @param request 正在编辑的定义与应用意图。
 * @param controller 维护事务状态。
 * @param onBack 取消未提交草稿并返回来源页面。
 * @param onSave 保存完整定义及本表单新建的属性。
 */
@Composable
internal fun SupertagEditorScreen(
    state: TagloomEditorState,
    request: SupertagEditRequest,
    controller: WorkspaceSupertagController,
    onBack: () -> Unit,
    onSave: (TagDefinition, List<PropertyDefinition>) -> Unit,
) {
    val original = request.definition
    val root = original.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID
    val creating = state.tagDefinitions.none { it.id == original.id }
    var name by remember(original.id) { mutableStateOf(if (creating && original.name == NEW_SUPERTAG_DRAFT_NAME) "" else original.name) }
    var icon by remember(original.id) { mutableStateOf(original.iconKey) }
    var colorToken by remember(original.id) { mutableStateOf(original.colorToken) }
    var parents by remember(original.id) { mutableStateOf(original.parentTagIds) }
    var aiPolicy by remember(original.id) { mutableStateOf(original.aiAccessPolicy) }
    var templateMarkdown by remember(original.id) {
        mutableStateOf(exportTemplateBlocksToMarkdown(original.templateBlocks))
    }
    val parsedTemplateBlocks = remember(templateMarkdown) {
        parseTemplateMarkdownToBlocks(
            markdown = templateMarkdown,
            importedAt = state.currentEditorTimestamp(),
            idFactory = { index -> BlockId("tpl-${original.id.value}-$index") },
        )
    }
    var bindings by remember(original.id) {
        mutableStateOf(
            original.propertyBindings.map { binding ->
                binding.toEditorDraft(state.propertyDefinitions.firstOrNull { it.id == binding.propertyId })
            },
        )
    }
    var newProperties by remember(original.id) { mutableStateOf(emptyList<PropertyDefinition>()) }
    var iconPicker by remember(original.id) { mutableStateOf(false) }
    var parentMenu by remember(original.id) { mutableStateOf(false) }
    var propertyMenu by remember(original.id) { mutableStateOf(false) }
    var newProperty by remember(original.id) { mutableStateOf(false) }
    var invalid by remember(original.id) { mutableStateOf(false) }
    val definitions = (state.propertyDefinitions + newProperties).distinctBy { it.id }
    val tags = state.tagDefinitions.toList()
    val propertyEditor = remember(original, parents, bindings, definitions, tags) {
        resolveTagBindingEditorProperties(original, parents, bindings, tags, definitions)
    }
    val duplicate = state.tagDefinitions.any { it.id != original.id && it.name.equals(name.trim(), true) }
    val busy = controller.busy
    val title = stringResource(
        when {
            root -> Res.string.editor_tag_view_default_type
            creating -> Res.string.editor_tag_create
            else -> Res.string.editor_tag_edit
        },
    )

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            // 置顶扁平操作栏：对齐编辑器顶栏高度与细底线，避免大胶囊按钮漂浮。
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TagloomFlatIconButton(
                    icon = Res.drawable.ic_arrow_back,
                    contentDescription = stringResource(Res.string.supertag_back),
                    onClick = onBack,
                    enabled = !busy,
                    buttonSize = 30.dp,
                    iconSize = 17.dp,
                )
                val previewColors = resolveTagloomChipColors(colorToken)
                val hasColor = TagloomColorPalette.swatchFor(colorToken) != null
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                        .background(if (hasColor) previewColors.container else MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (icon != null) {
                        SupertagIcon(
                            key = icon,
                            modifier = Modifier.size(15.dp),
                            tint = if (hasColor) previewColors.content else MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            painter = painterResource(Res.drawable.ic_supertag),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (hasColor) previewColors.content else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!root) {
                    TagloomSecondaryButton(
                        text = stringResource(Res.string.workspace_action_cancel),
                        onClick = onBack,
                        enabled = !busy,
                    )
                    TagloomPrimaryButton(
                        text = stringResource(
                            if (busy) Res.string.supertag_saving
                            else if (creating) Res.string.editor_tag_create_action
                            else Res.string.workspace_action_save,
                        ),
                        enabled = !busy && name.isNotBlank() && !duplicate && propertyEditor.canSave,
                        modifier = Modifier.testTag("supertag-save"),
                        onClick = {
                            runCatching {
                                state.buildTagDefinitionDraft(
                                    existing = original,
                                    name = name,
                                    parentTagIds = parents,
                                    propertyBindings = bindings.map { draft ->
                                        draft.toConfirmedBinding(definitions.single { it.id == draft.propertyId }, draft.order)
                                    },
                                    iconKey = icon,
                                    availableProperties = definitions,
                                    aiAccessPolicy = aiPolicy,
                                    colorToken = colorToken,
                                    templateBlocks = parsedTemplateBlocks,
                                )
                            }.onSuccess {
                                onSave(
                                    it,
                                    newProperties.filter { property -> bindings.any { it.propertyId == property.id } },
                                )
                            }.onFailure { invalid = true }
                        },
                    )
                }
            }
            HorizontalDivider(
                thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                color = tagloomSubtleDividerColor(),
            )
            // 保存失败反馈常驻顶栏下方，避免长表单滚动后看不到重试提示。
            if (invalid || controller.failed) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth().testTag("supertag-save-error")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(
                        stringResource(Res.string.supertag_save_failed),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 18.dp)
                        .testTag("supertag-editor-form"),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (root) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
                        ) {
                            Text(
                                text = stringResource(Res.string.editor_tag_root_description),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // 分区 1：基础外观（名称 / 图标 / 10 色柔彩色板）
                    TagloomFlatSectionCard(title = stringResource(Res.string.supertag_basics)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it; invalid = false },
                            modifier = Modifier.fillMaxWidth().testTag("supertag-name"),
                            label = { Text(stringResource(Res.string.editor_tag_name)) },
                            singleLine = true,
                            enabled = !root && !busy,
                            placeholder = { Text(stringResource(Res.string.supertag_name_placeholder)) },
                            isError = duplicate,
                            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        )
                        if (duplicate) {
                            Text(
                                stringResource(Res.string.supertag_name_duplicate),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Text(
                            stringResource(Res.string.supertag_icon),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val previewColors = resolveTagloomChipColors(colorToken)
                            val hasColor = TagloomColorPalette.swatchFor(colorToken) != null
                            if (icon == null) {
                                Text(
                                    stringResource(Res.string.supertag_icon_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                                        .background(if (hasColor) previewColors.container else MaterialTheme.colorScheme.surface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    SupertagIcon(
                                        key = icon,
                                        modifier = Modifier.size(20.dp).testTag("supertag-icon-preview"),
                                        tint = if (hasColor) previewColors.content else MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            if (!root) {
                                TagloomSecondaryButton(
                                    text = stringResource(if (icon == null) Res.string.supertag_icon_choose else Res.string.supertag_icon_change),
                                    onClick = { iconPicker = true },
                                    enabled = !busy,
                                )
                                if (icon != null) {
                                    TextButton(onClick = { icon = null }, enabled = !busy) {
                                        Text(stringResource(Res.string.supertag_icon_clear))
                                    }
                                }
                            }
                        }
                        Text(
                            stringResource(Res.string.supertag_icon_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Text(
                            stringResource(Res.string.editor_tag_color),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        TagloomColorSwatchGrid(
                            selectedToken = colorToken,
                            onSelectColor = { next ->
                                colorToken = next
                                invalid = false
                            },
                            enabled = !root && !busy,
                            swatchSize = 24.dp,
                            modifier = Modifier.testTag("supertag-color-grid"),
                        )
                        Text(
                            stringResource(Res.string.editor_tag_color_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // 分区 2：继承与 AI 访问权限
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            TagParentEditor(
                                state,
                                parents,
                                state.tagDefinitions.filterNot { it.id == original.id || it.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID },
                                parentMenu,
                                !root && !busy,
                                { parentMenu = it },
                                { id ->
                                    parents = if (id in parents) parents - id else parents + id
                                    invalid = false
                                },
                            )
                            HorizontalDivider(
                                thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                                color = tagloomSubtleDividerColor(),
                            )
                            SupertagAiAccessPolicySection(
                                state = state,
                                original = original,
                                parentTagIds = parents,
                                selectedPolicy = aiPolicy,
                                enabled = !root && !busy,
                                onSelectPolicy = {
                                    aiPolicy = it
                                    invalid = false
                                },
                            )
                        }
                    }

                    // 分区 3：属性绑定（统一 TagloomDropdownMenu 添加属性）
                    TagloomFlatSectionCard(
                        title = stringResource(Res.string.editor_tag_properties),
                        subtitle = stringResource(Res.string.supertag_properties_hint),
                    ) {
                        if (root) {
                            ReadOnlyTypeProperties(bindings, definitions)
                        } else {
                            SupertagInheritanceNotice(propertyEditor)
                            propertyEditor.rows.forEach { row ->
                                key(row.draft.propertyId) {
                                    TagBindingDraftEditor(
                                        row = row,
                                        enabled = !busy,
                                        onChange = { updated ->
                                            // 重新选择当前值不算修改；解决冲突则必须明确创建本级覆盖。
                                            if (!busy && (row.conflicted || updated != row.draft)) {
                                                bindings = if (bindings.any { it.propertyId == updated.propertyId }) {
                                                    bindings.map { if (it.propertyId == updated.propertyId) updated else it }
                                                } else {
                                                    bindings + updated
                                                }
                                                invalid = false
                                            }
                                        },
                                        onRemove = {
                                            if (!busy) {
                                                bindings = bindings.filterNot { it.propertyId == row.draft.propertyId }
                                                invalid = false
                                            }
                                        },
                                    )
                                }
                            }
                            if (propertyEditor.rows.isEmpty() && propertyEditor.inheritanceErrors.isEmpty()) {
                                Text(
                                    stringResource(Res.string.supertag_properties_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                TagloomSecondaryButton(
                                    text = stringResource(Res.string.supertag_add_property),
                                    onClick = { propertyMenu = true },
                                    enabled = !busy,
                                    leadingIcon = Res.drawable.ic_plus,
                                )
                                TagloomDropdownMenu(
                                    expanded = propertyMenu,
                                    onDismissRequest = { propertyMenu = false },
                                    modifier = Modifier.widthIn(min = 200.dp),
                                ) {
                                    TagloomMenuItem(
                                        text = stringResource(Res.string.supertag_new_property),
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(Res.drawable.ic_plus),
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        },
                                        onClick = {
                                            propertyMenu = false
                                            newProperty = true
                                        },
                                    )
                                    val availableToAdd = definitions.filterNot { property ->
                                        propertyEditor.rows.any { it.draft.propertyId == property.id }
                                    }
                                    if (availableToAdd.isNotEmpty()) {
                                        TagloomMenuDivider()
                                        availableToAdd.forEach { property ->
                                            TagloomMenuItem(
                                                text = property.name,
                                                onClick = {
                                                    bindings += TagPropertyBinding(
                                                        property.id,
                                                        order = (propertyEditor.rows.maxOfOrNull { it.draft.order } ?: -1) + 1,
                                                    ).toEditorDraft(property)
                                                    propertyMenu = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 分区 4：正文模板
                    SupertagTemplateEditorSection(
                        markdown = templateMarkdown,
                        onMarkdownChange = {
                            templateMarkdown = it
                            invalid = false
                        },
                        parsedBlockCount = parsedTemplateBlocks.size,
                        readOnly = root,
                        enabled = !busy,
                    )

                    // 分区 5：使用情况
                    if (!creating) {
                        TagloomFlatSectionCard(title = stringResource(Res.string.supertag_references)) {
                            SupertagUsage(state, original)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
    if (iconPicker) {
        SupertagIconPicker(
            selectedKey = icon,
            onSelect = {
                icon = it
                iconPicker = false
            },
            onDismiss = { iconPicker = false },
        )
    }
    if (newProperty) {
        PropertyDefinitionDialog(
            request = PropertyDialogRequest(null, ""),
            tagDefinitions = state.tagDefinitions.filterNot { it.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID },
            fixedDestination = PropertyDefinitionDestination.Workspace,
            onDismiss = { newProperty = false },
            onConfirm = { form ->
                val property = state.buildPropertyDefinitionDraft(
                    existing = null,
                    name = form.name,
                    type = form.type,
                    optionInputMode = form.optionInputMode,
                    optionDrafts = form.options,
                    hierarchical = form.hierarchical,
                    cascaderLeafOnly = form.cascaderLeafOnly,
                    relationTargetTagId = form.relationTargetTagId,
                    relationMultiple = form.relationMultiple,
                )
                newProperties += property
                bindings += TagPropertyBinding(
                    property.id,
                    order = (propertyEditor.rows.maxOfOrNull { it.draft.order } ?: -1) + 1,
                ).toEditorDraft(property)
                newProperty = false
            },
        )
    }
}

/**
 * 用自然语言和可展开名称列表解释超级标签引用，引用存在时明确删除限制。
 *
 * @param state 笔记和继承目录。
 * @param tag 被维护的超级标签。
 */
@Composable
private fun SupertagUsage(state: TagloomEditorState, tag: TagDefinition) {
    val notes = state.documents.filter { state.referencesSupertag(it.note, tag.id) }
    val children = state.tagDefinitions.filter { tag.id in it.parentTagIds }
    var expanded by remember(tag.id) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
            Text(
                stringResource(
                    Res.string.supertag_reference_summary,
                    notes.size,
                    children.size,
                ),
            )
        }
        if (expanded) {
            notes.forEach { Text(it.note.title, style = MaterialTheme.typography.bodySmall) }
            children.forEach { Text(it.name, style = MaterialTheme.typography.bodySmall) }
        }
        if (notes.isNotEmpty() || children.isNotEmpty()) {
            Text(
                stringResource(Res.string.supertag_delete_blocked),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

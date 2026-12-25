package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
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
 * 渲染对齐设置页扁平紧凑风格的超级标签维护页：
 * 置顶 52dp 操作栏 + 紧凑身份首卡 + 继承与横向三联 AI 策略 + 单行紧凑属性绑定（支持 7 个内置类型「只扩不减」锁定）+ 扁平正文模板。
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
    val builtin = BuiltinNoteTypePolicy.isBuiltinTag(original.id)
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
            creating -> Res.string.editor_tag_create
            else -> Res.string.editor_tag_edit
        },
    )

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            // 置顶 52dp 扁平操作栏：所有类型（含 7 个内置类型）均支持「只扩不减」确认保存。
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
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (builtin) {
                        TagloomMetaPill(text = stringResource(Res.string.supertag_builtin_badge))
                    }
                }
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
                        .widthIn(max = 820.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                        .testTag("supertag-editor-form"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (builtin) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("supertag-builtin-notice"),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_lock),
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = stringResource(
                                        if (root) Res.string.supertag_builtin_root_locked_hint
                                        else Res.string.supertag_builtin_extend_hint,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // 分区 1：紧凑基础身份卡（可点击 44dp 柔彩图标框 + 38dp 紧凑名称输入框 + 柔彩色板）
                    TagloomFlatSectionCard(title = stringResource(Res.string.supertag_basics)) {
                        val previewColors = resolveTagloomChipColors(colorToken)
                        val hasColor = TagloomColorPalette.swatchFor(colorToken) != null
                        val iconTileInteraction = remember { MutableInteractionSource() }
                        val iconTileHovered by iconTileInteraction.collectIsHoveredAsState()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Surface(
                                modifier = Modifier
                                    .size(38.dp)
                                    .hoverable(iconTileInteraction)
                                    .tagloomHandPointer(!busy)
                                    .clickable(
                                        interactionSource = iconTileInteraction,
                                        indication = null,
                                        enabled = !busy,
                                        role = Role.Button,
                                        onClick = { iconPicker = true },
                                    )
                                    .testTag("supertag-icon-tile"),
                                color = if (hasColor) previewColors.container else MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(
                                    width = TagloomSurfaceTokens.HairlineBorderWidth,
                                    color = if (iconTileHovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    if (icon != null) {
                                        SupertagIcon(
                                            key = icon,
                                            modifier = Modifier.size(20.dp).testTag("supertag-icon-preview"),
                                            tint = if (hasColor) previewColors.content else MaterialTheme.colorScheme.primary,
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_supertag),
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = if (hasColor) previewColors.content else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            TagloomCompactTextField(
                                value = name,
                                onValueChange = { name = it; invalid = false },
                                label = stringResource(Res.string.editor_tag_name),
                                placeholder = stringResource(Res.string.supertag_name_placeholder),
                                supportingText = if (duplicate) stringResource(Res.string.supertag_name_duplicate) else null,
                                isError = duplicate,
                                enabled = !root && !busy,
                                fieldTestTag = "supertag-name",
                                modifier = Modifier.weight(1f),
                            )
                        }

                        HorizontalDivider(
                            thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                            color = tagloomSubtleDividerColor(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.supertag_icon),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(64.dp),
                            )
                            TagloomSecondaryButton(
                                text = stringResource(if (icon == null) Res.string.supertag_icon_choose else Res.string.supertag_icon_change),
                                onClick = { iconPicker = true },
                                enabled = !busy,
                            )
                            if (icon != null) {
                                CompactGhostAction(
                                    text = stringResource(Res.string.supertag_icon_clear),
                                    enabled = !busy,
                                    onClick = { icon = null },
                                )
                            } else {
                                Text(
                                    text = stringResource(Res.string.supertag_icon_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.editor_tag_color),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(64.dp),
                            )
                            TagloomColorSwatchGrid(
                                selectedToken = colorToken,
                                onSelectColor = { next ->
                                    colorToken = next
                                    invalid = false
                                },
                                enabled = !busy,
                                swatchSize = 22.dp,
                                modifier = Modifier.weight(1f).testTag("supertag-color-grid"),
                            )
                        }
                    }

                    // 分区 2：继承与横向三联默认 AI 访问策略
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TagParentEditor(
                                state = state,
                                parentTagIds = parents,
                                candidates = state.tagDefinitions.filterNot {
                                    it.id == original.id || it.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID
                                },
                                menuOpen = parentMenu,
                                editable = !root && !busy,
                                onMenuOpenChange = { parentMenu = it },
                                onToggle = { id ->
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
                                enabled = !busy,
                                onSelectPolicy = {
                                    aiPolicy = it
                                    invalid = false
                                },
                            )
                        }
                    }

                    // 分区 3：属性绑定（统一支持 7 个内置类型「只扩不减」锁定与追加扩展属性）
                    TagloomFlatSectionCard(
                        title = stringResource(Res.string.editor_tag_properties),
                        subtitle = stringResource(Res.string.supertag_properties_hint),
                    ) {
                        SupertagInheritanceNotice(propertyEditor)
                        propertyEditor.rows.forEach { row ->
                            val coreLocked = BuiltinNoteTypePolicy.isCorePropertyBinding(original.id, row.draft.propertyId)
                            key(row.draft.propertyId) {
                                TagBindingDraftEditor(
                                    row = row,
                                    enabled = !busy,
                                    isCoreLocked = coreLocked,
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
                                        if (!busy && !coreLocked) {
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

                    // 分区 4：正文模板（所有类型含根 Note 与内置类型均支持自定义正文骨架）
                    SupertagTemplateEditorSection(
                        markdown = templateMarkdown,
                        onMarkdownChange = {
                            templateMarkdown = it
                            invalid = false
                        },
                        parsedBlockCount = parsedTemplateBlocks.size,
                        readOnly = false,
                        enabled = !busy,
                    )

                    // 分区 5：使用情况
                    if (!creating) {
                        TagloomFlatSectionCard(title = stringResource(Res.string.supertag_references)) {
                            SupertagUsage(state, original, builtin)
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
 * 渲染紧凑轻交互文本动作，统一替代老式 Material `TextButton`。
 *
 * @param text 动作文案。
 * @param enabled 是否可点击。
 * @param destructive 是否使用破坏性红字。
 * @param modifier 外部修饰符。
 * @param onClick 点击回调。
 */
@Composable
internal fun CompactGhostAction(
    text: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered && enabled, destructive = destructive)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer(enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                destructive -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.primary
            },
        )
    }
}

/**
 * 用扁平可展开摘要解释超级标签引用，引用或系统内置时明确删除限制。
 *
 * @param state 笔记和继承目录。
 * @param tag 被维护的超级标签。
 * @param builtin 是否为 7 个系统内置类型之一。
 */
@Composable
private fun SupertagUsage(state: TagloomEditorState, tag: TagDefinition, builtin: Boolean) {
    val notes = state.documents.filter { state.referencesSupertag(it.note, tag.id) }
    val children = state.tagDefinitions.filter { tag.id in it.parentTagIds }
    var expanded by remember(tag.id) { mutableStateOf(false) }
    val interaction = remember(tag.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowBg by animateFlatInteractiveSurfaceColor(hovered = hovered)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                .background(rowBg)
                .hoverable(interaction)
                .tagloomHandPointer()
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = { expanded = !expanded },
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.supertag_reference_summary, notes.size, children.size),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (notes.isNotEmpty() || children.isNotEmpty()) {
                TagloomChevronDown(Modifier.size(14.dp).rotate(if (expanded) 180f else 0f))
            }
        }
        if (expanded && (notes.isNotEmpty() || children.isNotEmpty())) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                notes.forEach { Text("· ${it.note.title}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                children.forEach { Text("· ${it.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (builtin || notes.isNotEmpty() || children.isNotEmpty()) {
            Text(
                text = stringResource(
                    if (builtin) Res.string.supertag_builtin_delete_blocked else Res.string.supertag_delete_blocked,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

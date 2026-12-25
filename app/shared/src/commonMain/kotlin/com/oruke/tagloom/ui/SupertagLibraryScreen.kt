package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.findSupertags
import com.oruke.tagloom.editor.referencesSupertag
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染统一层次扁平风格的「笔记类型」管理页：通栏紧凑页眉、34dp 扁平搜索栏，以及宽屏自适应双列的
 * 「已启用类型」与「推荐预置类型」卡片网格，并统一采用 [TagloomDropdownMenu] 与右键快捷菜单。
 *
 * @param state 当前目录与草稿引用。
 * @param controller 事务保存、预置启用和删除入口。
 * @param onCreate 打开新建表单。
 * @param onEdit 打开编辑或只读表单。
 * @param onBack 返回当前笔记。
 * @param onCreateNoteWithTag 可选：从已启用卡片直接新建该类型笔记（含模板与智能默认时间）。
 * @param onPresetEnabled 可选：启用预置类型成功后的轻提示回调。
 * @param onImportSchema 可选：导入笔记类型 Schema JSON。
 * @param onExportAllSchema 可选：导出全部已启用笔记类型 Schema JSON。
 * @param onExportSingleSchema 可选：导出单个笔记类型 Schema JSON。
 */
@Composable
internal fun SupertagLibraryScreen(
    state: TagloomEditorState,
    controller: WorkspaceSupertagController,
    onCreate: () -> Unit,
    onEdit: (TagDefinition) -> Unit,
    onBack: () -> Unit,
    onCreateNoteWithTag: ((TagDefinition) -> Unit)? = null,
    onPresetEnabled: ((String) -> Unit)? = null,
    onImportSchema: (() -> Unit)? = null,
    onExportAllSchema: (() -> Unit)? = null,
    onExportSingleSchema: ((TagDefinition) -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    var enablingPresetId by remember { mutableStateOf<TagId?>(null) }
    var exchangeMenuOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val matches = state.findSupertags(query)
    val presetCatalog = rememberLocalizedPresetBundles()
    val availablePresets = presetCatalog.filter { bundle ->
        state.tagDefinitions.none { it.id == bundle.tag.id } &&
            PresetNoteTypeSchemas.matchesQuery(bundle, query)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val twoColumns = maxWidth >= 780.dp
            val enabledRows = remember(matches, twoColumns) { matches.chunked(if (twoColumns) 2 else 1) }
            val presetRows = remember(availablePresets, twoColumns) { availablePresets.chunked(if (twoColumns) 2 else 1) }

            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
                TagloomPageHeader(
                    icon = Res.drawable.ic_supertag,
                    title = stringResource(Res.string.supertag_library),
                    count = matches.size,
                    subtitle = stringResource(Res.string.supertag_library_description),
                    onBack = onBack,
                    backDescription = stringResource(Res.string.workspace_settings_back),
                    actions = {
                        if (onImportSchema != null || onExportAllSchema != null) {
                            Box {
                                TagloomSecondaryButton(
                                    text = stringResource(Res.string.exchange_import_export),
                                    onClick = { exchangeMenuOpen = true },
                                    enabled = !controller.busy,
                                    modifier = Modifier.testTag("supertag-exchange-menu"),
                                )
                                TagloomDropdownMenu(
                                    expanded = exchangeMenuOpen,
                                    onDismissRequest = { exchangeMenuOpen = false },
                                ) {
                                    if (onImportSchema != null) {
                                        TagloomMenuItem(
                                            text = stringResource(Res.string.exchange_schema_import),
                                            modifier = Modifier.testTag("supertag-import-schema"),
                                            onClick = {
                                                exchangeMenuOpen = false
                                                onImportSchema()
                                            },
                                        )
                                    }
                                    if (onExportAllSchema != null) {
                                        TagloomMenuItem(
                                            text = stringResource(Res.string.exchange_schema_export_all),
                                            enabled = state.tagDefinitions.isNotEmpty(),
                                            modifier = Modifier.testTag("supertag-export-all-schema"),
                                            onClick = {
                                                exchangeMenuOpen = false
                                                onExportAllSchema()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        TagloomPrimaryButton(
                            text = stringResource(Res.string.editor_tag_create),
                            onClick = onCreate,
                            enabled = !controller.busy,
                            leadingIcon = Res.drawable.ic_plus,
                            modifier = Modifier.testTag("supertag-create"),
                        )
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        TagloomFlatSearchField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = stringResource(Res.string.supertag_search),
                            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                            inputModifier = Modifier.testTag("supertag-library-search"),
                        )
                    }
                    Text(
                        text = pluralStringResource(Res.plurals.supertag_count, matches.size, matches.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (controller.failed) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                    ) {
                        Text(
                            text = stringResource(Res.string.supertag_delete_failed),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("supertag-library-list"),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (enabledRows.isNotEmpty()) {
                        item(key = "enabled-section-header") {
                            Text(
                                text = stringResource(Res.string.supertag_picker_enabled_section),
                                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(enabledRows, key = { row -> "enabled-row-${row.first().id.value}" }) { rowTags ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                rowTags.forEach { tag ->
                                    Box(Modifier.weight(1f)) {
                                        EnabledSupertagCard(
                                            state = state,
                                            tag = tag,
                                            controller = controller,
                                            onEdit = onEdit,
                                            onCreateNoteWithTag = onCreateNoteWithTag,
                                            onExportSingleSchema = onExportSingleSchema,
                                        )
                                    }
                                }
                                if (twoColumns && rowTags.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    if (matches.isEmpty() && availablePresets.isEmpty()) {
                        item(key = "empty-all") {
                            Text(
                                text = stringResource(Res.string.supertag_empty_hint),
                                modifier = Modifier.padding(vertical = 28.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (presetRows.isNotEmpty()) {
                        item(key = "presets-section-header") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (enabledRows.isNotEmpty()) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(bottom = 12.dp),
                                        thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                                        color = tagloomSubtleDividerColor(),
                                    )
                                }
                                Text(
                                    text = stringResource(Res.string.supertag_library_presets_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(Res.string.supertag_library_presets_description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        items(presetRows, key = { row -> "preset-row-${row.first().tag.id.value}" }) { rowBundles ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                rowBundles.forEach { bundle ->
                                    Box(Modifier.weight(1f)) {
                                        SupertagPresetShowcaseCard(
                                            bundle = bundle,
                                            busy = controller.busy,
                                            enabling = enablingPresetId == bundle.tag.id,
                                            onEnable = {
                                                scope.launch {
                                                    enablingPresetId = bundle.tag.id
                                                    try {
                                                        val enabled = controller.enablePreset(bundle)
                                                        if (enabled != null) {
                                                            onPresetEnabled?.invoke(enabled.name)
                                                        }
                                                    } finally {
                                                        enablingPresetId = null
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                                if (twoColumns && rowBundles.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染已启用笔记类型的扁平细描边卡片，统一配备 `30dp` 柔彩图标底座、绑定属性芯片、右键菜单与快捷新建笔记入口。
 *
 * @param state 当前目录与笔记快照。
 * @param tag 目标已启用超级标签。
 * @param controller 删除事务控制器。
 * @param onEdit 点击卡片主体进入编辑或只读视图。
 * @param onCreateNoteWithTag 可选快捷新建该类型笔记回调。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnabledSupertagCard(
    state: TagloomEditorState,
    tag: TagDefinition,
    controller: WorkspaceSupertagController,
    onEdit: (TagDefinition) -> Unit,
    onCreateNoteWithTag: ((TagDefinition) -> Unit)?,
    onExportSingleSchema: ((TagDefinition) -> Unit)?,
) {
    val root = tag.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID
    val builtin = BuiltinNoteTypePolicy.isBuiltinTag(tag.id)
    val hasColor = TagloomColorPalette.swatchFor(tag.colorToken) != null
    val tagColors = resolveTagloomChipColors(tag.colorToken)
    val interaction = remember(tag.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var menuOpen by remember(tag.id) { mutableStateOf(false) }
    var deleteConfirmOpen by remember(tag.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val referenced = state.documents.any { state.referencesSupertag(it.note, tag.id) } ||
        state.tagDefinitions.any { tag.id in it.parentTagIds }
    val boundPropertyNames = remember(tag.propertyBindings, state.propertyDefinitions.toList()) {
        val byId = state.propertyDefinitions.associateBy { it.id }
        tag.propertyBindings.sortedBy { it.order }.mapNotNull { byId[it.propertyId]?.name }
    }
    val noteCount = state.documents.count { state.referencesSupertag(it.note, tag.id) }
    val childCount = state.tagDefinitions.count { tag.id in it.parentTagIds }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(interaction)
            .onTagloomSecondaryClick(enabled = !controller.busy) { menuOpen = true }
            .tagloomHandPointer(!controller.busy)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !controller.busy,
                role = Role.Button,
                onClick = { onEdit(tag) },
            )
            .testTag("supertag-library-item-${tag.id.value}"),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        border = BorderStroke(
            width = TagloomSurfaceTokens.HairlineBorderWidth,
            color = if (hovered || menuOpen) MaterialTheme.colorScheme.outline else tagloomPanelBorderColor(),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                        .background(
                            if (hasColor) tagColors.container else MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (tag.iconKey != null) {
                        SupertagIcon(
                            key = tag.iconKey,
                            modifier = Modifier.size(16.dp),
                            tint = if (hasColor) tagColors.content else MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            painter = painterResource(Res.drawable.ic_supertag),
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (hasColor) tagColors.content else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = tag.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (builtin) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.supertag_builtin_badge),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (tag.templateBlocks.isNotEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.supertag_preset_template_badge),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Text(
                        text = if (root) {
                            supertagSummary(state, tag)
                        } else {
                            "${supertagSummary(state, tag)} · ${stringResource(Res.string.supertag_reference_summary, noteCount, childCount)}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onCreateNoteWithTag != null) {
                        val newNoteDesc = stringResource(Res.string.supertag_action_new_note)
                        TagloomTooltipBox(tooltip = newNoteDesc) {
                            TagloomFlatIconButton(
                                icon = Res.drawable.ic_plus,
                                contentDescription = newNoteDesc,
                                onClick = { onCreateNoteWithTag(tag) },
                                enabled = !controller.busy,
                                buttonSize = 26.dp,
                                iconSize = 14.dp,
                                modifier = Modifier.testTag("supertag-card-new-note-${tag.id.value}"),
                            )
                        }
                    }
                    Box {
                        TagloomFlatIconButton(
                            icon = Res.drawable.ic_more,
                            contentDescription = stringResource(Res.string.supertag_manage),
                            onClick = { menuOpen = true },
                            enabled = !controller.busy,
                            buttonSize = 26.dp,
                            iconSize = 15.dp,
                            modifier = Modifier.testTag("supertag-menu-${tag.id.value}"),
                        )
                        TagloomDropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            modifier = Modifier.widthIn(min = 180.dp).testTag("supertag-row-menu-${tag.id.value}"),
                        ) {
                            if (onCreateNoteWithTag != null) {
                                TagloomMenuItem(
                                    text = stringResource(Res.string.supertag_action_new_note),
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_plus),
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    modifier = Modifier.testTag("supertag-menu-new-note-${tag.id.value}"),
                                    onClick = {
                                        menuOpen = false
                                        onCreateNoteWithTag(tag)
                                    },
                                )
                            }
                            TagloomMenuItem(
                                text = stringResource(Res.string.editor_action_edit),
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_settings),
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {
                                    menuOpen = false
                                    onEdit(tag)
                                },
                            )
                            if (onExportSingleSchema != null) {
                                TagloomMenuItem(
                                    text = stringResource(Res.string.exchange_schema_export_single),
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(Res.drawable.ic_export),
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    modifier = Modifier.testTag("supertag-menu-export-${tag.id.value}"),
                                    onClick = {
                                        menuOpen = false
                                        onExportSingleSchema(tag)
                                    },
                                )
                            }
                            TagloomMenuDivider()
                            TagloomMenuItem(
                                text = stringResource(Res.string.supertag_delete),
                                leadingIcon = {
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_trash),
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = if (!builtin && !referenced) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                    )
                                },
                                destructive = true,
                                enabled = !builtin && !referenced,
                                onClick = {
                                    menuOpen = false
                                    controller.clearError()
                                    deleteConfirmOpen = true
                                },
                            )
                            if (referenced || builtin) {
                                Text(
                                    text = stringResource(if (builtin) Res.string.supertag_builtin_delete_blocked else Res.string.supertag_delete_blocked),
                                    modifier = Modifier.widthIn(max = 220.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (boundPropertyNames.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    boundPropertyNames.forEach { propName ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(5.dp),
                            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomSubtleDividerColor()),
                        ) {
                            Text(
                                text = propName,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (deleteConfirmOpen) {
        TagloomFlatDialog(
            title = stringResource(Res.string.supertag_delete),
            onDismissRequest = { if (!controller.busy) deleteConfirmOpen = false },
            actions = {
                TagloomSecondaryButton(
                    text = stringResource(Res.string.workspace_action_cancel),
                    enabled = !controller.busy,
                    onClick = { deleteConfirmOpen = false },
                )
                TagloomDestructiveButton(
                    text = stringResource(Res.string.supertag_delete),
                    enabled = !controller.busy,
                    onClick = {
                        scope.launch {
                            if (controller.delete(tag)) deleteConfirmOpen = false
                        }
                    },
                )
            },
        ) {
            Text(
                text = stringResource(
                    if (controller.failed) Res.string.supertag_delete_failed else Res.string.supertag_delete_confirm,
                    tag.name,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (controller.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

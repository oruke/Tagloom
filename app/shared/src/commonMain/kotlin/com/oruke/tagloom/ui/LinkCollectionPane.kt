package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.*
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.editor.TagloomEditorState
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染统一层次扁平风格的「链接库」页：通栏紧凑页眉、单行 34dp 搜索与层级分组工具条，
 * 以及带悬停态、域名标识与外链直达按钮的扁平链接卡片列表。
 *
 * @param state 当前解锁快照及未保存草稿。
 * @param controller 集合查询与链接应用服务。
 * @param onOpenNote 打开内部笔记并关闭集合。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinkCollectionPane(
    state: TagloomEditorState,
    controller: WorkspaceLinkController,
    onImportBookmarks: (() -> Unit)? = null,
    onExportBookmarksHtml: (() -> Unit)? = null,
    onExportBookmarksJson: (() -> Unit)? = null,
    onOpenNote: (ObjectId) -> Unit,
) {
    val query = controller.collection
    val groupName = stringResource(Res.string.link_group)
    val group = state.propertyDefinitions.firstOrNull { it.id == LinkNoteSchemas.GROUP_ID }
        ?: LinkNoteSchemas.properties(groupName).last()
    var picker by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var exchangeMenuOpen by remember { mutableStateOf(false) }
    val ids = query.groupId?.let {
        if (query.includeChildren) PropertyOptionTree.descendants(group.options, it) else setOf(it)
    }.orEmpty()
    val notes = state.documents.filter { document ->
        if (LinkNoteSchemas.TYPE_ID !in document.note.directTagIds) return@filter false
        val value = (document.note.propertyValues[LinkNoteSchemas.GROUP_ID]?.value as? JsonPrimitive)?.content
        val matchesGroup = !query.filtered || (if (query.groupId == null) value == null else value in ids)
        val searchable = listOf(
            document.note.title,
            LinkNotePolicy.address(document.note)?.value.orEmpty(),
            LinkNotePolicy.description(document.note),
        ).joinToString("\n")
        matchesGroup && (query.query.isBlank() || searchable.contains(query.query.trim(), true))
    }
    val uri = LocalUriHandler.current
    val activeGroupLabel = if (!query.filtered) {
        stringResource(Res.string.link_all_groups)
    } else {
        PropertyOptionTree.label(group.options, query.groupId).ifBlank { stringResource(Res.string.link_ungrouped) }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .testTag("link-library"),
        ) {
            TagloomPageHeader(
                icon = Res.drawable.ic_link,
                title = stringResource(Res.string.link_library),
                count = notes.size,
                onBack = query::close,
                backDescription = stringResource(Res.string.editor_sidebar_all_notes),
                actions = {
                    TagloomPrimaryButton(
                        text = stringResource(Res.string.link_add),
                        onClick = { controller.begin() },
                        leadingIcon = Res.drawable.ic_plus,
                    )
                },
            )

            // 搜索框、层级分组筛选与分组管理收拢至紧凑扁平工具条。
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TagloomFlatSearchField(
                    value = query.query,
                    onValueChange = { query.query = it },
                    placeholder = stringResource(Res.string.link_search),
                    modifier = Modifier.widthIn(min = 220.dp, max = 340.dp),
                    inputModifier = Modifier.testTag("link-library-search"),
                )
                Box {
                    val groupInteraction = remember { MutableInteractionSource() }
                    val groupHovered by groupInteraction.collectIsHoveredAsState()
                    val groupBg by animateFlatInteractiveSurfaceColor(
                        hovered = groupHovered,
                        selected = query.filtered,
                        restingColor = MaterialTheme.colorScheme.surface,
                    )
                    Surface(
                        modifier = Modifier
                            .height(34.dp)
                            .hoverable(groupInteraction)
                            .tagloomHandPointer()
                            .clickable(
                                interactionSource = groupInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { picker = true },
                            )
                            .testTag("link-library-group"),
                        color = groupBg,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(
                            width = TagloomSurfaceTokens.HairlineBorderWidth,
                            color = if (query.filtered) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = activeGroupLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (query.filtered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            TagloomChevronDown(Modifier.size(12.dp))
                        }
                    }
                    if (picker) {
                        HierarchicalOptionPicker(
                            state,
                            group,
                            query.groupId,
                            { query.groupId = it; query.filtered = true; picker = false },
                            { picker = false },
                        )
                    }
                }
                if (query.filtered) {
                    TagloomSecondaryButton(
                        text = stringResource(Res.string.link_all_groups),
                        onClick = { query.filtered = false },
                    )
                }
                if (query.filtered && query.groupId != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Checkbox(
                            checked = query.includeChildren,
                            onCheckedChange = { query.includeChildren = it },
                            modifier = Modifier.testTag("link-include-children"),
                        )
                        Text(
                            text = stringResource(Res.string.link_include_descendants),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TagloomSecondaryButton(
                    text = stringResource(Res.string.option_manage),
                    onClick = { manage = true },
                )
                if (onImportBookmarks != null || onExportBookmarksHtml != null || onExportBookmarksJson != null) {
                    Box {
                        TagloomSecondaryButton(
                            text = stringResource(Res.string.exchange_import_export),
                            onClick = { exchangeMenuOpen = true },
                            modifier = Modifier.testTag("link-exchange-menu"),
                        )
                        TagloomDropdownMenu(
                            expanded = exchangeMenuOpen,
                            onDismissRequest = { exchangeMenuOpen = false },
                        ) {
                            if (onImportBookmarks != null) {
                                TagloomMenuItem(
                                    text = stringResource(Res.string.exchange_bookmarks_import),
                                    modifier = Modifier.testTag("link-import-bookmarks"),
                                    onClick = {
                                        exchangeMenuOpen = false
                                        onImportBookmarks()
                                    },
                                )
                            }
                            if (onExportBookmarksHtml != null || onExportBookmarksJson != null) {
                                TagloomMenuDivider()
                            }
                            if (onExportBookmarksHtml != null) {
                                TagloomMenuItem(
                                    text = stringResource(Res.string.exchange_bookmarks_export_html),
                                    enabled = notes.isNotEmpty(),
                                    modifier = Modifier.testTag("link-export-bookmarks-html"),
                                    onClick = {
                                        exchangeMenuOpen = false
                                        onExportBookmarksHtml()
                                    },
                                )
                            }
                            if (onExportBookmarksJson != null) {
                                TagloomMenuItem(
                                    text = stringResource(Res.string.exchange_bookmarks_export_json),
                                    enabled = notes.isNotEmpty(),
                                    modifier = Modifier.testTag("link-export-bookmarks-json"),
                                    onClick = {
                                        exchangeMenuOpen = false
                                        onExportBookmarksJson()
                                    },
                                )
                            }
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(notes, key = { it.id.value }) { document ->
                    val address = LinkNotePolicy.address(document.note)
                    val description = LinkNotePolicy.description(document.note)
                    val groupId = (document.note.propertyValues[LinkNoteSchemas.GROUP_ID]?.value as? JsonPrimitive)?.content
                    val groupLabel = PropertyOptionTree.label(group.options, groupId)
                        .ifBlank { stringResource(Res.string.link_ungrouped) }
                    val interaction = remember(document.id) { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .hoverable(interaction)
                            .tagloomHandPointer()
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Button,
                                onClick = { onOpenNote(document.id) },
                            )
                            .testTag("link-library-note-${document.id.value}"),
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
                        border = BorderStroke(
                            width = TagloomSurfaceTokens.HairlineBorderWidth,
                            color = if (hovered) MaterialTheme.colorScheme.outline else tagloomPanelBorderColor(),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_link),
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = document.note.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        shape = RoundedCornerShape(5.dp),
                                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomSubtleDividerColor()),
                                    ) {
                                        Text(
                                            text = groupLabel,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.5.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (address != null) {
                                    Text(
                                        text = address.host,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (description.isNotBlank()) {
                                    Text(
                                        text = description,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (address != null) {
                                val openDesc = stringResource(Res.string.link_open_web)
                                TagloomTooltipBox(tooltip = openDesc) {
                                    TagloomFlatIconButton(
                                        icon = Res.drawable.ic_open_external,
                                        contentDescription = openDesc,
                                        onClick = { runCatching { uri.openUri(address.value) } },
                                        buttonSize = 28.dp,
                                        iconSize = 15.dp,
                                    )
                                }
                            }
                        }
                    }
                }
                if (notes.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.link_no_results),
                            modifier = Modifier.padding(vertical = 30.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    if (manage) PropertyOptionManagementDialog(state, group, onDismiss = { manage = false })
}

package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.DatasetProjection
import com.oruke.tagloom.core.model.DatasetProjectionRow
import com.oruke.tagloom.core.model.FieldRef
import com.oruke.tagloom.core.model.FieldRefKinds
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.ViewPresentationKinds
import com.oruke.tagloom.core.query.DatabaseProjectionService
import com.oruke.tagloom.core.query.ProjectionNote
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.TagloomEditorState
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染系统内置且受防误删保护的「记忆中心」Database 投影页。
 *
 * 绑定内置 `记忆` 笔记类型，支持按状态（有效/已过时/已取代）、层级（核心常驻/常规按需/临时）与关键词快速筛选，
 * 原生复用 Table / Kanban / Gallery 多视图展示，并提供一键唤起内置 Agent 执行按需整理去重的入口。
 */
@Composable
internal fun MemoryCenterDatabaseScreen(
    state: TagloomEditorState,
    onOpenNote: (ObjectId) -> Unit,
    onOrganizeWithAgent: ((String) -> Unit)? = null,
    onToggleCompanion: (() -> Unit)? = null,
    companionActive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val dbTitle = stringResource(Res.string.memory_center_title)
    val organizePrompt = stringResource(Res.string.memory_center_organize_prompt)
    var viewKind by rememberSaveable { mutableStateOf(ViewPresentationKinds.TABLE) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf(MemoryNoteSchemas.STATUS_ACTIVE) }
    var tierFilter by rememberSaveable { mutableStateOf("") }
    var sortByUpdatedDesc by rememberSaveable { mutableStateOf(true) }

    val effectiveTags = remember(state.tagDefinitions.toList()) {
        if (state.tagDefinitions.any { it.id == MemoryNoteSchemas.TYPE_ID }) {
            state.tagDefinitions
        } else {
            state.tagDefinitions + MemoryNoteSchemas.tag()
        }
    }
    val effectiveProperties = remember(state.propertyDefinitions.toList()) {
        val existingIds = state.propertyDefinitions.map { it.id }.toSet()
        state.propertyDefinitions + MemoryNoteSchemas.properties().filterNot { it.id in existingIds }
    }

    val projection = remember(
        state.documents.toList(),
        effectiveTags,
        effectiveProperties,
        viewKind,
        searchQuery,
        statusFilter,
        tierFilter,
        sortByUpdatedDesc,
        dbTitle,
    ) {
        val db = SystemDatabaseDefinitions.createMemoryCenterDatabase(name = dbTitle)
        val view = SystemDatabaseDefinitions.createMemoryCenterView(
            presentationKind = viewKind,
            searchQuery = searchQuery,
            statusOptionId = statusFilter.takeIf { it.isNotBlank() },
            tierOptionId = tierFilter.takeIf { it.isNotBlank() },
            sortByUpdatedDescending = sortByUpdatedDesc,
        )
        val notes = state.documents.map { doc ->
            ProjectionNote(doc.id, doc.note, doc.revision, doc.createdAt, doc.updatedAt)
        }
        DatabaseProjectionService(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID).project(
            database = db,
            view = view,
            notes = notes,
            tags = effectiveTags,
            properties = effectiveProperties,
        )
    }

    Surface(modifier = modifier.fillMaxSize().testTag("memory-center-screen"), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(Res.drawable.ic_sparkle),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(dbTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.extraSmall,
                ) {
                    Text(
                        projection.rows.size.toString(),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(Res.string.memory_center_system_badge),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (onOrganizeWithAgent != null) {
                    TagloomSecondaryButton(
                        text = stringResource(Res.string.memory_center_organize_button),
                        onClick = { onOrganizeWithAgent(organizePrompt) },
                        modifier = Modifier.testTag("memory-center-organize-button"),
                    )
                }
                if (onToggleCompanion != null) {
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = onToggleCompanion,
                        modifier = Modifier.size(34.dp).testTag("memory-center-toggle-companion"),
                    ) {
                        Icon(
                            painterResource(Res.drawable.ic_sparkle),
                            contentDescription = stringResource(Res.string.agent_toggle_companion),
                            tint = if (companionActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 视图切换
                listOf(
                    ViewPresentationKinds.TABLE to stringResource(Res.string.all_notes_db_view_table),
                    ViewPresentationKinds.KANBAN to stringResource(Res.string.all_notes_db_view_kanban),
                    ViewPresentationKinds.GALLERY to stringResource(Res.string.all_notes_db_view_gallery),
                ).forEach { (kind, label) ->
                    MemoryFilterChip(
                        label = label,
                        selected = viewKind == kind,
                        onClick = { viewKind = kind },
                        tag = "memory-view-$kind",
                    )
                }

                // 状态筛选
                listOf(
                    MemoryNoteSchemas.STATUS_ACTIVE to stringResource(Res.string.memory_center_status_active),
                    "" to stringResource(Res.string.memory_center_filter_all),
                    MemoryNoteSchemas.STATUS_OUTDATED to stringResource(Res.string.memory_center_status_outdated),
                    MemoryNoteSchemas.STATUS_SUPERSEDED to stringResource(Res.string.memory_center_status_superseded),
                ).forEach { (statusId, label) ->
                    MemoryFilterChip(
                        label = label,
                        selected = statusFilter == statusId,
                        onClick = { statusFilter = statusId },
                        tag = "memory-status-${statusId.ifEmpty { "all" }}",
                    )
                }

                // 层级筛选
                listOf(
                    "" to stringResource(Res.string.memory_center_filter_all),
                    MemoryNoteSchemas.TIER_CORE to stringResource(Res.string.memory_center_tier_core),
                    MemoryNoteSchemas.TIER_REGULAR to stringResource(Res.string.memory_center_tier_regular),
                    MemoryNoteSchemas.TIER_EPHEMERAL to stringResource(Res.string.memory_center_tier_ephemeral),
                ).forEach { (tierId, label) ->
                    MemoryFilterChip(
                        label = label,
                        selected = tierFilter == tierId,
                        onClick = { tierFilter = tierId },
                        tag = "memory-tier-${tierId.ifEmpty { "all" }}",
                    )
                }

                // 搜索框
                Surface(
                    modifier = Modifier.widthIn(min = 200.dp, max = 300.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painterResource(Res.drawable.ic_search),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Box(Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    stringResource(Res.string.memory_center_search_placeholder),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth().testTag("memory-center-search-input"),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Spacer(Modifier.height(10.dp))

            if (projection.rows.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(Res.string.memory_center_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                when (viewKind) {
                    ViewPresentationKinds.KANBAN -> MemoryKanbanList(projection, onOpenNote, Modifier.weight(1f))
                    ViewPresentationKinds.GALLERY -> MemoryGalleryList(projection, onOpenNote, Modifier.weight(1f))
                    else -> MemoryTableList(projection, onOpenNote, Modifier.weight(1f))
                }
            }
        }
    }
}

/** 渲染紧凑单选过滤胶囊按钮。 */
@Composable
private fun MemoryFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick).testTag(tag),
        shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 以表格行渲染记忆中心条目。 */
@Composable
private fun MemoryTableList(
    projection: DatasetProjection,
    onOpenNote: (ObjectId) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(projection.rows, key = { it.noteId.value }) { row ->
            MemoryRowCard(row = row, onOpenNote = onOpenNote)
        }
    }
}

/** 以分类看板列渲染记忆中心条目。 */
@Composable
private fun MemoryKanbanList(
    projection: DatasetProjection,
    onOpenNote: (ObjectId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categoryField = FieldRef(FieldRefKinds.PROPERTY, propertyId = MemoryNoteSchemas.CATEGORY_PROPERTY_ID)
    val grouped = remember(projection.rows) {
        projection.rows.groupBy { row ->
            row.values[categoryField].datasetContentText().ifBlank { "未分类" }
        }
    }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        grouped.forEach { (label, rows) ->
            Surface(
                modifier = Modifier.width(280.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            rows.size.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    rows.forEach { row ->
                        MemoryRowCard(row = row, onOpenNote = onOpenNote)
                    }
                }
            }
        }
    }
}

/** 以卡片流渲染记忆中心画廊视图。 */
@Composable
private fun MemoryGalleryList(
    projection: DatasetProjection,
    onOpenNote: (ObjectId) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(projection.rows.chunked(2)) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { row ->
                    Box(Modifier.weight(1f)) {
                        MemoryRowCard(row = row, onOpenNote = onOpenNote)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** 渲染单条记忆摘要卡片（标题、层级、分类、作用域、状态与来源 Agent）。 */
@Composable
private fun MemoryRowCard(
    row: DatasetProjectionRow,
    onOpenNote: (ObjectId) -> Unit,
) {
    val tierText = row.cellDisplay(MemoryNoteSchemas.TIER_PROPERTY_ID)
    val categoryText = row.cellDisplay(MemoryNoteSchemas.CATEGORY_PROPERTY_ID)
    val scopeText = row.cellDisplay(MemoryNoteSchemas.SCOPE_PROPERTY_ID)
    val statusText = row.cellDisplay(MemoryNoteSchemas.STATUS_PROPERTY_ID)
    val sourceText = row.cellDisplay(MemoryNoteSchemas.SOURCE_AGENT_PROPERTY_ID)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenNote(row.noteId) }
            .testTag("memory-row-${row.noteId.value}"),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = row.title.ifBlank { stringResource(Res.string.editor_sidebar_untitled_note) },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOfNotNull(
                    tierText.takeIf(String::isNotBlank),
                    categoryText.takeIf(String::isNotBlank),
                    scopeText.takeIf(String::isNotBlank),
                    statusText.takeIf(String::isNotBlank),
                    sourceText.takeIf(String::isNotBlank)?.let { "by $it" },
                ).forEach { badge ->
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            badge,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 提取指定属性列在投影行中的格式化显示文本。 */
private fun DatasetProjectionRow.cellDisplay(propertyId: com.oruke.tagloom.core.model.PropertyId): String =
    values[FieldRef(FieldRefKinds.PROPERTY, propertyId = propertyId)].datasetContentText()

package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyDefinition
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 统一关系属性（`relation`）展示与多/单笔记关联选择器。
 *
 * 已关联笔记以紧凑芯片呈现，点击芯片直接跳转打开目标笔记；
 * 点击 `+` 或占位入口展开搜索浮层，自动按 `definition.relationTargetTagId` 过滤候选笔记，
 * 并严格遵守 `definition.relationMultiple` 单/多关联约束。
 *
 * @param definition 关系属性定义。
 * @param selectedNoteIds 当前已关联的目标笔记 ID 列表。
 * @param candidates 当前工作区可供关联的笔记候选列表。
 * @param currentNoteId 当前宿主笔记 ID（自动排除自关联，已存在时不隐藏以便移除）。
 * @param editable 当前是否允许增删关联。
 * @param variant 容器密度变体。
 * @param onCommit 提交新的目标笔记 ID 列表（空列表表示清除）。
 * @param onOpenNote 点击关联芯片时跳转打开目标笔记。
 * @param modifier 外部布局修饰符。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelationPropertyControl(
    definition: PropertyDefinition,
    selectedNoteIds: List<String>,
    candidates: List<RelationNoteOption>,
    currentNoteId: ObjectId? = null,
    editable: Boolean,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onCommit: (List<String>) -> Unit,
    onOpenNote: (ObjectId) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember(definition.id) { mutableStateOf(false) }
    var query by remember(definition.id) { mutableStateOf("") }
    val byId = remember(candidates) { candidates.associateBy { it.id.value } }
    val selectedSet = remember(selectedNoteIds) { selectedNoteIds.toSet() }
    val untitledLabel = stringResource(Res.string.editor_new_note_title)
    val missingNoteLabel = stringResource(Res.string.property_relation_missing_note)

    val filteredCandidates = remember(candidates, definition.relationTargetTagId, currentNoteId, selectedSet, query) {
        val targetTag = definition.relationTargetTagId
        candidates.filter { option ->
            val notSelf = option.id != currentNoteId || option.id.value in selectedSet
            val matchesTag = targetTag == null || targetTag in option.tagIds || option.id.value in selectedSet
            val displayTitle = option.title.ifBlank { untitledLabel }
            val matchesQuery = query.isBlank() || displayTitle.contains(query.trim(), ignoreCase = true)
            notSelf && matchesTag && matchesQuery
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        if (variant == PropertyFieldVariant.TABLE_CELL) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = editable, role = Role.Button) { open = true }
                    .testTag("relation-field-${definition.id.value}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (selectedNoteIds.isEmpty()) {
                    Text(
                        text = "—",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val firstId = selectedNoteIds.first()
                    val firstTitle = byId[firstId]?.title?.ifBlank { untitledLabel } ?: missingNoteLabel
                    RelationChip(
                        label = firstTitle,
                        available = byId.containsKey(firstId),
                        compact = true,
                        removable = false,
                        onOpen = { if (byId.containsKey(firstId)) onOpenNote(ObjectId(firstId)) },
                        onRemove = {},
                    )
                    if (selectedNoteIds.size > 1) {
                        Text(
                            text = "+${selectedNoteIds.size - 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth().testTag("relation-field-${definition.id.value}"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                selectedNoteIds.forEach { noteId ->
                    val candidate = byId[noteId]
                    val label = candidate?.title?.ifBlank { untitledLabel } ?: missingNoteLabel
                    RelationChip(
                        label = label,
                        available = candidate != null,
                        compact = false,
                        removable = editable,
                        onOpen = { if (candidate != null) onOpenNote(candidate.id) },
                        onRemove = { onCommit(selectedNoteIds.filterNot { it == noteId }) },
                    )
                }
                if (editable && (selectedNoteIds.isEmpty() || definition.relationMultiple)) {
                    MetadataInlineAction(
                        label = if (selectedNoteIds.isEmpty()) {
                            stringResource(Res.string.property_relation_placeholder)
                        } else {
                            "+"
                        },
                        enabled = true,
                        onClick = { open = true },
                    )
                } else if (selectedNoteIds.isEmpty()) {
                    Text(
                        text = "—",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (open) {
            val searchFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
            TagloomDropdownMenu(
                expanded = true,
                onDismissRequest = {
                    open = false
                    query = ""
                },
                modifier = Modifier.width(308.dp),
            ) {
                Column(
                    modifier = Modifier.padding(8.dp).testTag("relation-picker"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val searchHint = stringResource(Res.string.property_relation_search)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_search),
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.weight(1f).focusRequester(searchFocus).testTag("relation-search"),
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                decorationBox = { inner ->
                                    Box {
                                        if (query.isEmpty()) {
                                            Text(
                                                text = searchHint,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (filteredCandidates.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.property_relation_empty),
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        filteredCandidates.forEach { option ->
                            val selected = option.id.value in selectedSet
                            val label = option.title.ifBlank { untitledLabel }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primaryContainer
                                        else Color.Transparent,
                                    )
                                    .clickable {
                                        val next = if (definition.relationMultiple) {
                                            if (selected) selectedNoteIds - option.id.value else selectedNoteIds + option.id.value
                                        } else {
                                            if (selected) emptyList() else listOf(option.id.value)
                                        }
                                        onCommit(next)
                                        if (!definition.relationMultiple) {
                                            open = false
                                            query = ""
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("relation-option-${option.id.value}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_link),
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = label,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (selected) {
                                    Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }

                    if (selectedNoteIds.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = {
                                    onCommit(emptyList())
                                    open = false
                                    query = ""
                                },
                            ) {
                                Text(stringResource(Res.string.editor_action_clear))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染单个已关联笔记芯片，支持点击跳转与可选移除按钮。
 *
 * @param label 目标笔记标题或缺失占位文案。
 * @param available 目标笔记在当前工作区是否可见。
 * @param compact 是否用于紧凑表格单元格。
 * @param removable 是否展示移除图标。
 * @param onOpen 点击芯片跳转目标笔记。
 * @param onRemove 点击移除图标解除关联。
 */
@Composable
private fun RelationChip(
    label: String,
    available: Boolean,
    compact: Boolean,
    removable: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        color = if (available) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
        contentColor = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier
                .then(if (available) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
                .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = if (compact) 2.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_link),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Text(
                text = label,
                style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (removable) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.editor_action_remove),
                    modifier = Modifier
                        .size(12.dp)
                        .clickable(role = Role.Button, onClick = onRemove),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.ColumnBlockContent
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.editor.EditorCursorTarget
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.addColumnToColumns
import com.oruke.tagloom.editor.appendBlockToColumn
import com.oruke.tagloom.editor.removeColumnFromColumns
import com.oruke.tagloom.editor.resetColumnsEqualWeights
import com.oruke.tagloom.editor.updateAdjacentColumnWeights
import com.oruke.tagloom.editor.visibleBlockDepth
import com.oruke.tagloom.editor.visibleBlocksInColumn

/**
 * 渲染原生 `columns` / `column` 多栏布局容器编辑器。
 *
 * 宽屏（`>= 640.dp`）按各 `column` 的相对权重 `weight` 并排显示并支持拖拽栏间分隔线实时调宽；
 * 窄屏（`< 640.dp` / Android 竖屏）自动退化为垂直堆叠单列，同时支持 2–4 栏增删与等宽重置。
 */
@Composable
internal fun ColumnsBlockEditor(
    state: TagloomEditorState,
    databaseController: DatabaseEditorController?,
    block: Block,
    cursorRequest: EditorCursorTarget?,
    commandMenuBlockId: BlockId?,
    onCursorRequest: (EditorCursorTarget) -> Unit,
    onCursorConsumed: () -> Unit,
    onCommandMenuRequest: (BlockId) -> Unit,
    onCommandMenuDismiss: () -> Unit,
    onCreateDatabaseBlock: (BlockId) -> Unit,
    onOpenNote: (ObjectId) -> Unit,
    onSaveRequest: () -> Unit,
) {
    val note = state.selectedDocument?.note ?: return
    val columns = note.blocks
        .filter { !it.deleted && it.parentId == block.id && it.type == BlockTypes.COLUMN }
        .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
    val density = LocalDensity.current

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("columns-block-${block.id.value}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 640.dp
            val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val totalWeight = columns.sumOf { col ->
                ((col.content as? ColumnBlockContent)?.weight ?: ColumnBlockContent.DEFAULT_WEIGHT).toDouble()
            }.toFloat().coerceAtLeast(0.4f)

            Column(modifier = Modifier.fillMaxWidth()) {
                // 轻量顶部控制条（增删栏 + 等宽重置 + 窄屏堆叠提示）。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (sideBySide) "多栏布局 · ${columns.size} 栏" else "多栏布局 · ${columns.size} 栏（窄屏堆叠）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    if (columns.size < ColumnBlockContent.MAX_COLUMNS) {
                        Text(
                            text = "+ 添加栏",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { state.addColumnToColumns(block.id)?.let(onCursorRequest) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("columns-add-${block.id.value}"),
                        )
                    }
                    Text(
                        text = "等宽重置",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { state.resetColumnsEqualWeights(block.id) }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("columns-reset-${block.id.value}"),
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                if (sideBySide) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                            .testTag("columns-side-by-side-${block.id.value}"),
                        verticalAlignment = Alignment.Top,
                    ) {
                        columns.forEachIndexed { colIndex, column ->
                            val weight = ((column.content as? ColumnBlockContent)?.weight ?: ColumnBlockContent.DEFAULT_WEIGHT)
                                .coerceIn(ColumnBlockContent.MIN_WEIGHT, ColumnBlockContent.MAX_WEIGHT)
                            ColumnCellPane(
                                state = state,
                                databaseController = databaseController,
                                columnsId = block.id,
                                column = column,
                                columnIndex = colIndex,
                                totalColumns = columns.size,
                                note = note,
                                cursorRequest = cursorRequest,
                                commandMenuBlockId = commandMenuBlockId,
                                onCursorRequest = onCursorRequest,
                                onCursorConsumed = onCursorConsumed,
                                onCommandMenuRequest = onCommandMenuRequest,
                                onCommandMenuDismiss = onCommandMenuDismiss,
                                onCreateDatabaseBlock = onCreateDatabaseBlock,
                                onOpenNote = onOpenNote,
                                onSaveRequest = onSaveRequest,
                                modifier = Modifier.weight(weight),
                            )
                            if (colIndex < columns.lastIndex) {
                                val nextColumn = columns[colIndex + 1]
                                val nextWeight = ((nextColumn.content as? ColumnBlockContent)?.weight
                                    ?: ColumnBlockContent.DEFAULT_WEIGHT)
                                // 栏间可拖拽分隔线：拖动实时按总权重比例重算相邻两栏 weight。
                                Box(
                                    modifier = Modifier
                                        .width(12.dp)
                                        .height(64.dp)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .pointerInput(column.id, nextColumn.id, weight, nextWeight, totalWidthPx) {
                                            detectHorizontalDragGestures { change, dragAmount ->
                                                change.consume()
                                                val deltaWeight = (dragAmount / totalWidthPx) * totalWeight
                                                val pairTotal = weight + nextWeight
                                                val minW = ColumnBlockContent.MIN_WEIGHT
                                                val nextLeft = (weight + deltaWeight).coerceIn(minW, pairTotal - minW)
                                                val nextRight = (pairTotal - nextLeft).coerceIn(minW, ColumnBlockContent.MAX_WEIGHT)
                                                state.updateAdjacentColumnWeights(column.id, nextColumn.id, nextLeft, nextRight)
                                            }
                                        }
                                        .testTag("columns-divider-${block.id.value}-$colIndex"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.dp)
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(1.dp))
                                            .background(MaterialTheme.colorScheme.outlineVariant),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                            .testTag("columns-stacked-${block.id.value}"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        columns.forEachIndexed { colIndex, column ->
                            ColumnCellPane(
                                state = state,
                                databaseController = databaseController,
                                columnsId = block.id,
                                column = column,
                                columnIndex = colIndex,
                                totalColumns = columns.size,
                                note = note,
                                cursorRequest = cursorRequest,
                                commandMenuBlockId = commandMenuBlockId,
                                onCursorRequest = onCursorRequest,
                                onCursorConsumed = onCursorConsumed,
                                onCommandMenuRequest = onCommandMenuRequest,
                                onCommandMenuDismiss = onCommandMenuDismiss,
                                onCreateDatabaseBlock = onCreateDatabaseBlock,
                                onOpenNote = onOpenNote,
                                onSaveRequest = onSaveRequest,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (colIndex < columns.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 渲染多栏容器内单个 `column` 的子块编辑区域。 */
@Composable
private fun ColumnCellPane(
    state: TagloomEditorState,
    databaseController: DatabaseEditorController?,
    columnsId: BlockId,
    column: Block,
    columnIndex: Int,
    totalColumns: Int,
    note: com.oruke.tagloom.core.model.Note,
    cursorRequest: EditorCursorTarget?,
    commandMenuBlockId: BlockId?,
    onCursorRequest: (EditorCursorTarget) -> Unit,
    onCursorConsumed: () -> Unit,
    onCommandMenuRequest: (BlockId) -> Unit,
    onCommandMenuDismiss: () -> Unit,
    onCreateDatabaseBlock: (BlockId) -> Unit,
    onOpenNote: (ObjectId) -> Unit,
    onSaveRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val children = state.visibleBlocksInColumn(column.id, note)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.14f))
            .padding(6.dp)
            .testTag("column-cell-${column.id.value}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (totalColumns > ColumnBlockContent.MIN_COLUMNS) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "栏 ${columnIndex + 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
                Text(
                    text = "移除",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { state.removeColumnFromColumns(columnsId, column.id) }
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .testTag("column-remove-${column.id.value}"),
                )
            }
        }

        if (children.isEmpty()) {
            Text(
                text = "+ 添加内容",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { state.appendBlockToColumn(column.id)?.let(onCursorRequest) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .testTag("column-add-block-${column.id.value}"),
            )
        } else {
            CompositionLocalProvider(LocalBlockDragContainer provides column.id) {
                children.forEach { child ->
                    key(child.id) {
                        EditorBlockRow(
                            state = state,
                            databaseController = databaseController,
                            block = child,
                            depth = state.visibleBlockDepth(child, note),
                            cursorRequest = cursorRequest,
                            commandMenuBlockId = commandMenuBlockId,
                            onCursorRequest = onCursorRequest,
                            onCursorConsumed = onCursorConsumed,
                            onCommandMenuRequest = onCommandMenuRequest,
                            onCommandMenuDismiss = onCommandMenuDismiss,
                            onCreateDatabaseBlock = onCreateDatabaseBlock,
                            onOpenNote = onOpenNote,
                            onSaveRequest = onSaveRequest,
                        )
                    }
                }
            }
        }
    }
}

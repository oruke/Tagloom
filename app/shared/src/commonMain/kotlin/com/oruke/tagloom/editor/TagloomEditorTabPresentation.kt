package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.Note

/**
 * 返回不属于任何 Tab 正文、Callout 容器或 Column 分栏内部的当前可见 Block。
 *
 * Tabs、Callout 与 Columns 容器本身仍在根正文中；其内部子块由各自容器组件在边框内直接渲染。
 *
 * @param note 当前 Note。
 * @return 可由根编辑区直接渲染的 Block。
 */
fun TagloomEditorState.visibleRootEditorBlocks(note: Note): List<Block> =
    visibleEditorBlocks(note).filter { block ->
        nearestTabAncestorId(block, note) == null &&
            nearestCalloutAncestorId(block, note) == null &&
            nearestColumnAncestorId(block, note) == null
    }

/**
 * 返回一个 Tabs 容器当前活动页内、应由该容器直接渲染的 Block（不包含 Callout 或 Column 内部子块）。
 *
 * 嵌套 Tabs、Callout 与 Columns 的正文由各自容器自行渲染，避免外层重复展示。
 *
 * @param tabsId Tabs 容器 ID。
 * @param note 当前 Note。
 * @return 当前活动页内的可见 Block。
 */
fun TagloomEditorState.visibleBlocksInTab(
    tabsId: BlockId,
    note: Note,
): List<Block> {
    val activeTabId = activeTabId(tabsId) ?: return emptyList()
    return visibleEditorBlocks(note).filter { block ->
        nearestTabAncestorId(block, note) == activeTabId &&
            nearestCalloutAncestorId(block, note) == null &&
            nearestColumnAncestorId(block, note) == null
    }
}

/**
 * 返回一个 Callout 容器内部应直接渲染的全部可见子块。
 *
 * @param calloutId Callout 容器 Block ID。
 * @param note 当前 Note。
 * @return 归属于该 Callout 容器的可见子块列表。
 */
fun TagloomEditorState.visibleBlocksInCallout(
    calloutId: BlockId,
    note: Note,
): List<Block> = visibleEditorBlocks(note).filter { block ->
    nearestCalloutAncestorId(block, note) == calloutId
}

/**
 * 返回单个多栏 `column` 容器内部应直接渲染的可见子块（不含嵌套 Callout/Tab 内部子块）。
 *
 * @param columnId 栏目 Block ID。
 * @param note 当前 Note。
 * @return 归属于该栏目的可见子块列表。
 */
fun TagloomEditorState.visibleBlocksInColumn(
    columnId: BlockId,
    note: Note,
): List<Block> = visibleEditorBlocks(note).filter { block ->
    nearestColumnAncestorId(block, note) == columnId &&
        nearestCalloutAncestorId(block, note) == null &&
        nearestTabAncestorId(block, note) == null
}

/**
 * 查找一个 Block 最近的 Column 栏目祖先。
 *
 * @param block 当前 Block。
 * @param note 当前 Note。
 * @return 最近 Column Block ID；不在多栏内时返回空。
 */
internal fun nearestColumnAncestorId(
    block: Block,
    note: Note,
): BlockId? {
    val byId = note.blocks.associateBy(Block::id)
    var parentId = block.parentId
    val visited = mutableSetOf<BlockId>()
    while (parentId != null && visited.add(parentId)) {
        val parent = byId[parentId] ?: return null
        if (!parent.deleted && parent.type == BlockTypes.COLUMN) {
            return parent.id
        }
        parentId = parent.parentId
    }
    return null
}

/**
 * 查找一个 Block 最近的 Callout 容器祖先。
 *
 * @param block 当前 Block。
 * @param note 当前 Note。
 * @return 最近 Callout Block ID；不在 Callout 内时返回空。
 */
internal fun nearestCalloutAncestorId(
    block: Block,
    note: Note,
): BlockId? {
    val byId = note.blocks.associateBy(Block::id)
    var parentId = block.parentId
    val visited = mutableSetOf<BlockId>()
    while (parentId != null && visited.add(parentId)) {
        val parent = byId[parentId] ?: return null
        if (!parent.deleted && parent.type == BlockTypes.CALLOUT) {
            return parent.id
        }
        parentId = parent.parentId
    }
    return null
}

/**
 * 查找一个 Block 最近的 Tab 祖先。
 *
 * @param block 当前 Block。
 * @param note 当前 Note。
 * @return 最近 Tab Block ID；根正文返回空。
 */
internal fun nearestTabAncestorId(
    block: Block,
    note: Note,
): BlockId? {
    val byId = note.blocks.associateBy(Block::id)
    var parentId = block.parentId
    val visited = mutableSetOf<BlockId>()
    while (parentId != null && visited.add(parentId)) {
        val parent = byId[parentId] ?: return null
        if (!parent.deleted && parent.type == BlockTypes.TAB) {
            return parent.id
        }
        parentId = parent.parentId
    }
    return null
}

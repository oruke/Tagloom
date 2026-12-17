package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockAttributeKeys
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.ColumnBlockContent
import com.oruke.tagloom.core.model.ColumnsBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.DiagramEngines
import com.oruke.tagloom.core.model.ImageWidthModes
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.NoteReferenceDisplayModes
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.RichTextEditor
import com.oruke.tagloom.platform.ImportedAttachment
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 更新指定图表块的源码文本或图注。
 *
 * @param blockId 图表块 ID。
 * @param source 新的图表源码。
 * @param engine 可选新引擎标识。
 */
fun TagloomEditorState.updateDiagramSource(
    blockId: BlockId,
    source: String,
    engine: String? = null,
) {
    updateBlock(blockId) { block ->
        val content = block.content as? DiagramBlockContent ?: return@updateBlock block
        val nextEngine = engine?.let(DiagramEngines::normalizeOrDefault) ?: content.engine
        if (content.source == source && content.engine == nextEngine) block
        else block.copy(content = content.copy(engine = nextEngine, source = source))
    }
}

/**
 * 更新指定图表块的富文本图注（保留既有行内样式）。
 *
 * @param blockId 图表块 ID。
 * @param plainCaption 新图注纯文本。
 */
fun TagloomEditorState.updateDiagramCaption(
    blockId: BlockId,
    plainCaption: String,
) {
    updateBlock(blockId) { block ->
        val content = block.content as? DiagramBlockContent ?: return@updateBlock block
        val nextCaption = RichTextEditor.replacePlainTextPreservingStyles(content.caption, plainCaption)
        if (nextCaption == content.caption) block else block.copy(content = content.copy(caption = nextCaption))
    }
}

/**
 * 更新指定数学公式块的 LaTeX 源码。
 *
 * @param blockId 公式块 ID。
 * @param expression 新 LaTeX 表达式。
 */
fun TagloomEditorState.updateMathExpression(
    blockId: BlockId,
    expression: String,
) {
    updateBlock(blockId) { block ->
        val content = block.content as? MathBlockContent ?: return@updateBlock block
        if (content.expression == expression) block else block.copy(content = content.copy(expression = expression))
    }
}

/**
 * 更新指定数学公式块的说明文案。
 *
 * @param blockId 公式块 ID。
 * @param plainCaption 新说明文本。
 */
fun TagloomEditorState.updateMathCaption(
    blockId: BlockId,
    plainCaption: String,
) {
    updateBlock(blockId) { block ->
        val content = block.content as? MathBlockContent ?: return@updateBlock block
        val nextCaption = RichTextEditor.replacePlainTextPreservingStyles(content.caption, plainCaption)
        if (nextCaption == content.caption) block else block.copy(content = content.copy(caption = nextCaption))
    }
}

/**
 * 更新指定代码对比块的语言、改前/改后源码与双侧标签。
 *
 * @param blockId 代码对比块 ID。
 * @param transform 针对 [CodeDiffBlockContent] 的纯转换函数。
 */
fun TagloomEditorState.updateCodeDiffContent(
    blockId: BlockId,
    transform: (CodeDiffBlockContent) -> CodeDiffBlockContent,
) {
    updateBlock(blockId) { block ->
        val content = block.content as? CodeDiffBlockContent ?: return@updateBlock block
        val updated = transform(content)
        if (updated == content) block else block.copy(content = updated)
    }
}

/**
 * 在指定多栏容器内追加一个新分栏（上限 4 栏），并附带一个空段落子块。
 *
 * @param columnsId 多栏容器 ID。
 * @return 新栏内首段光标目标；已达上限或容器无效时返回 null。
 */
fun TagloomEditorState.addColumnToColumns(columnsId: BlockId): EditorCursorTarget? {
    val note = selectedDocument?.note ?: return null
    val activeCols = note.blocks
        .filter { !it.deleted && it.parentId == columnsId && it.type == BlockTypes.COLUMN }
        .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
    if (activeCols.size >= ColumnBlockContent.MAX_COLUMNS) return null

    val newColumnId = BlockId(createEditorId("block"))
    val newParagraphId = BlockId(createEditorId("block"))
    updateSelectedNote { current ->
        val nextOrderKey = EditorBlockFactory.orderKey(activeCols.size)
        val column = Block(
            id = newColumnId,
            type = BlockTypes.COLUMN,
            parentId = columnsId,
            orderKey = nextOrderKey,
            content = ColumnBlockContent(ColumnBlockContent.DEFAULT_WEIGHT),
        )
        val paragraph = Block(
            id = newParagraphId,
            type = BlockTypes.PARAGRAPH,
            parentId = newColumnId,
            orderKey = EditorBlockFactory.orderKey(0),
            content = RichTextBlockContent(RichText()),
        )
        current.copy(blocks = current.blocks + column + paragraph)
    }
    return EditorCursorTarget(newParagraphId, 0)
}

/**
 * 删除多栏容器中的指定栏目（保证剩余不少于 2 栏），并级联标记该栏子块为 tombstone。
 *
 * @param columnsId 多栏容器 ID。
 * @param columnId 待移除的栏目 ID。
 */
fun TagloomEditorState.removeColumnFromColumns(
    columnsId: BlockId,
    columnId: BlockId,
) {
    val note = selectedDocument?.note ?: return
    val activeCols = note.blocks.filter { !it.deleted && it.parentId == columnsId && it.type == BlockTypes.COLUMN }
    if (activeCols.size <= ColumnBlockContent.MIN_COLUMNS) return
    val toDelete = collectSubtreeIds(note.blocks, columnId)
    updateSelectedNote { current ->
        current.copy(
            blocks = current.blocks.map { block ->
                if (block.id in toDelete) block.copy(deleted = true) else block
            },
        )
    }
}

/**
 * 调整相邻两栏的相对列宽权重（自动钳制在 `[0.2, 5.0]` 合法区间并保持总权重稳定）。
 *
 * @param leftColumnId 左侧栏目 ID。
 * @param rightColumnId 右侧栏目 ID。
 * @param leftWeight 新左栏权重。
 * @param rightWeight 新右栏权重。
 */
fun TagloomEditorState.updateAdjacentColumnWeights(
    leftColumnId: BlockId,
    rightColumnId: BlockId,
    leftWeight: Float,
    rightWeight: Float,
) {
    val clampedLeft = leftWeight.coerceIn(ColumnBlockContent.MIN_WEIGHT, ColumnBlockContent.MAX_WEIGHT)
    val clampedRight = rightWeight.coerceIn(ColumnBlockContent.MIN_WEIGHT, ColumnBlockContent.MAX_WEIGHT)
    updateSelectedNote { current ->
        current.copy(
            blocks = current.blocks.map { block ->
                when (block.id) {
                    leftColumnId -> block.copy(content = ColumnBlockContent(clampedLeft))
                    rightColumnId -> block.copy(content = ColumnBlockContent(clampedRight))
                    else -> block
                }
            },
        )
    }
}

/**
 * 将多栏容器内全部活动栏目的宽度重置为等宽（`1.0f`）。
 *
 * @param columnsId 多栏容器 ID。
 */
fun TagloomEditorState.resetColumnsEqualWeights(columnsId: BlockId) {
    updateSelectedNote { current ->
        current.copy(
            blocks = current.blocks.map { block ->
                if (!block.deleted && block.parentId == columnsId && block.type == BlockTypes.COLUMN) {
                    block.copy(content = ColumnBlockContent(ColumnBlockContent.DEFAULT_WEIGHT))
                } else {
                    block
                }
            },
        )
    }
}

/**
 * 在指定分栏末尾追加一个空白正文段落子块。
 *
 * @param columnId 目标分栏 ID。
 * @return 新段落光标目标；分栏不存在时返回 null。
 */
fun TagloomEditorState.appendBlockToColumn(columnId: BlockId): EditorCursorTarget? {
    val note = selectedDocument?.note ?: return null
    if (note.blocks.none { !it.deleted && it.id == columnId && it.type == BlockTypes.COLUMN }) return null
    val newBlockId = BlockId(createEditorId("block"))
    updateSelectedNote { current ->
        val siblings = current.blocks.filter { !it.deleted && it.parentId == columnId }
        val paragraph = Block(
            id = newBlockId,
            type = BlockTypes.PARAGRAPH,
            parentId = columnId,
            orderKey = EditorBlockFactory.orderKey(siblings.size),
            content = RichTextBlockContent(RichText()),
        )
        current.copy(blocks = current.blocks + paragraph)
    }
    return EditorCursorTarget(newBlockId, 0)
}

/**
 * 更新附件块的图注/说明文本。
 *
 * @param blockId 附件块 ID。
 * @param plainCaption 新说明纯文本。
 */
fun TagloomEditorState.updateAttachmentCaption(
    blockId: BlockId,
    plainCaption: String,
) {
    updateBlock(blockId) { block ->
        val content = block.content as? AttachmentBlockContent ?: return@updateBlock block
        val nextCaption = RichTextEditor.replacePlainTextPreservingStyles(content.caption, plainCaption)
        if (nextCaption == content.caption) block else block.copy(content = content.copy(caption = nextCaption))
    }
}

/**
 * 切换图片附件在正文中的展示宽度档位（`compact` / `standard` / `wide`）。
 *
 * @param blockId 图片块 ID。
 * @param widthMode 目标宽度档位编码。
 */
fun TagloomEditorState.updateImageWidthMode(
    blockId: BlockId,
    widthMode: String,
) {
    if (widthMode !in ImageWidthModes.ALL) return
    updateBlock(blockId) { block ->
        block.copy(
            attributes = JsonObject(
                block.attributes + (BlockAttributeKeys.IMAGE_WIDTH to JsonPrimitive(widthMode)),
            ),
        )
    }
}

/**
 * 在指定锚点块位置替换空段落或在下方插入一个或多个已加密导入的附件块（`image` / `file`）。
 *
 * @param anchorBlockId 当前光标所在锚点块 ID。
 * @param attachments 已落盘的加密附件元数据列表。
 */
fun TagloomEditorState.insertImportedAttachments(
    anchorBlockId: BlockId,
    attachments: List<ImportedAttachment>,
) {
    if (attachments.isEmpty()) return
    val note = selectedDocument?.note ?: return
    val anchor = note.blocks.firstOrNull { !it.deleted && it.id == anchorBlockId } ?: return
    val replaceAnchor = anchor.type == BlockTypes.PARAGRAPH &&
        (anchor.content as? RichTextBlockContent)?.richText?.plainText.orEmpty().isBlank()

    updateSelectedNote { current ->
        val newBlocks = attachments.mapIndexed { idx, att ->
            val blockType = if (att.isImage) BlockTypes.IMAGE else BlockTypes.FILE
            val content = AttachmentBlockContent(
                blobId = att.blobId,
                fileName = att.fileName,
                mimeType = att.mimeType,
                caption = RichText(),
            )
            if (replaceAnchor && idx == 0) {
                anchor.copy(type = blockType, content = content)
            } else {
                Block(
                    id = BlockId(createEditorId("block")),
                    type = blockType,
                    parentId = anchor.parentId,
                    orderKey = anchor.orderKey,
                    content = content,
                )
            }
        }
        val activeSiblings = current.blocks
            .filter { !it.deleted && it.parentId == anchor.parentId }
            .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
        val anchorPos = activeSiblings.indexOfFirst { it.id == anchor.id }.coerceAtLeast(0)
        val reorderedSiblings = buildList {
            if (replaceAnchor) {
                addAll(activeSiblings.subList(0, anchorPos))
                addAll(newBlocks)
                if (anchorPos + 1 < activeSiblings.size) {
                    addAll(activeSiblings.subList(anchorPos + 1, activeSiblings.size))
                }
            } else {
                addAll(activeSiblings.subList(0, anchorPos + 1))
                addAll(newBlocks)
                if (anchorPos + 1 < activeSiblings.size) {
                    addAll(activeSiblings.subList(anchorPos + 1, activeSiblings.size))
                }
            }
        }.mapIndexed { idx, sibling -> sibling.copy(orderKey = EditorBlockFactory.orderKey(idx)) }

        val replacedById = reorderedSiblings.associateBy(Block::id)
        val existingIds = current.blocks.map(Block::id).toSet()
        val updatedExisting = current.blocks.map { block -> replacedById[block.id] ?: block }
        val appended = reorderedSiblings.filterNot { it.id in existingIds }
        current.copy(blocks = updatedExisting + appended)
    }
}

/**
 * 将指定块转换为指向站内笔记或具体 Block 的 `note-reference`（支持默认以 `embed` 嵌入预览）。
 *
 * @param anchorBlockId 当前锚点块 ID。
 * @param targetNoteId 目标笔记 ID。
 * @param targetBlockId 可选目标 Block ID（为空时引用整篇笔记）。
 * @param displayMode 初始展示形态，默认 [NoteReferenceDisplayModes.EMBED]。
 */
fun TagloomEditorState.applyNoteReferenceAt(
    anchorBlockId: BlockId,
    targetNoteId: ObjectId,
    targetBlockId: BlockId? = null,
    displayMode: String = NoteReferenceDisplayModes.EMBED,
) {
    updateBlock(anchorBlockId) { block ->
        block.copy(
            type = BlockTypes.NOTE_REFERENCE,
            content = NoteReferenceBlockContent(noteId = targetNoteId, blockId = targetBlockId),
            attributes = JsonObject(
                block.attributes + (BlockAttributeKeys.REFERENCE_DISPLAY to JsonPrimitive(displayMode)),
            ),
        )
    }
}

/** 收集指定根块及其全部活动后代 ID（用于安全级联 tombstone）。 */
private fun collectSubtreeIds(blocks: List<Block>, rootId: BlockId): Set<BlockId> {
    val childrenByParent = blocks.filterNot(Block::deleted).groupBy(Block::parentId)
    val visited = linkedSetOf<BlockId>()
    val queue = ArrayDeque<BlockId>()
    queue.addLast(rootId)
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        if (!visited.add(current)) continue
        childrenByParent[current].orEmpty().forEach { child -> queue.addLast(child.id) }
    }
    return visited
}

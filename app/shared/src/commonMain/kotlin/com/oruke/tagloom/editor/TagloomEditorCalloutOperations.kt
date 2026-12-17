package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.RichTextEditor

/**
 * 切换指定 Callout 提示卡片容器的语义色调（`info` / `tip` / `warning` / `danger`）。
 *
 * @param calloutId 目标 Callout 容器 Block ID。
 * @param tone 目标语义色调编码（必须属于 [CalloutTones.ALL]）。
 */
fun TagloomEditorState.updateCalloutTone(
    calloutId: BlockId,
    tone: String,
) {
    if (!CalloutTones.isSupported(tone)) return
    updateBlock(calloutId) { block ->
        val content = block.content as? CalloutBlockContent ?: return@updateBlock block
        if (content.tone == tone) block else block.copy(content = content.copy(tone = tone))
    }
}

/**
 * 更新指定 Callout 提示卡片的标题文本，并尽可能保留既有行内富文本样式。
 *
 * @param calloutId 目标 Callout 容器 Block ID。
 * @param plainTitle 用户输入的新标题纯文本。
 */
fun TagloomEditorState.updateCalloutTitle(
    calloutId: BlockId,
    plainTitle: String,
) {
    updateBlock(calloutId) { block ->
        val content = block.content as? CalloutBlockContent ?: return@updateBlock block
        val nextTitle = RichTextEditor.replacePlainTextPreservingStyles(content.title, plainTitle)
        if (nextTitle == content.title) block else block.copy(content = content.copy(title = nextTitle))
    }
}

/**
 * 在指定 Callout 容器末尾追加一个新的正文段落子块，并返回可供焦点定位的光标目标。
 *
 * @param calloutId 目标 Callout 容器 Block ID。
 * @return 新段落的光标目标；容器不存在时返回 `null`。
 */
fun TagloomEditorState.appendBlockToCallout(calloutId: BlockId): EditorCursorTarget? {
    val note = selectedDocument?.note ?: return null
    if (note.blocks.none { block -> block.id == calloutId && !block.deleted && block.type == BlockTypes.CALLOUT }) {
        return null
    }
    val newBlockId = BlockId(createEditorId("block"))
    updateSelectedNote { current ->
        val siblings = current.blocks
            .filter { !it.deleted && it.parentId == calloutId }
            .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
        val nextOrderKey = EditorBlockFactory.orderKey(siblings.size)
        val newParagraph = Block(
            id = newBlockId,
            type = BlockTypes.PARAGRAPH,
            parentId = calloutId,
            orderKey = nextOrderKey,
            content = RichTextBlockContent(RichText()),
        )
        current.copy(blocks = current.blocks + newParagraph)
    }
    return EditorCursorTarget(newBlockId, 0)
}

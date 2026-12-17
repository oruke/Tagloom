package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.DatabaseBlockContent
import com.oruke.tagloom.core.model.DividerBlockContent
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.TabBlockContent
import com.oruke.tagloom.core.model.TabsBlockContent
import com.oruke.tagloom.core.model.TodoBlockContent
import com.oruke.tagloom.core.model.extractPlainText

/**
 * 从当前编辑器文档的实时字符选区中精准提取所划选文本（同时支持单块字符切片与跨块多段选区）。
 *
 * 解决以往选区点击「✦ 询问 / 润色」只传 `BlockId` 而不传真实划选文本的问题，使预览卡与模型精准聚焦所选内容。
 *
 * @param state 当前编辑器状态。
 * @return 非空划选文本；无有效选区或无法提取文本时返回 `null`。
 */
internal fun extractSelectedText(state: TagloomEditorState): String? {
    val doc = state.selectedDocument ?: return null
    val selection = state.selection
    if (!selection.isNotEmpty) return null
    val blocksById = doc.note.blocks.filterNot(Block::deleted).associateBy(Block::id)

    if (!selection.isCrossBlock) {
        val block = selection.blockId?.let(blocksById::get) ?: return null
        val fullText = blockEditableText(block)
        if (fullText.isEmpty()) return null
        val from = minOf(selection.start, selection.end).coerceIn(0, fullText.length)
        val to = maxOf(selection.start, selection.end).coerceIn(0, fullText.length)
        if (from >= to) return null
        return fullText.substring(from, to).trim().takeIf(String::isNotEmpty)
    }

    val ids = selection.ids
    val segments = mutableListOf<String>()
    ids.forEachIndexed { idx, id ->
        val block = blocksById[id] ?: return@forEachIndexed
        val fullText = blockEditableText(block)
        if (fullText.isEmpty()) return@forEachIndexed
        val slice = when (idx) {
            0 -> fullText.substring(selection.start.coerceIn(0, fullText.length))
            ids.lastIndex -> fullText.substring(0, selection.end.coerceIn(0, fullText.length))
            else -> fullText
        }.trim()
        if (slice.isNotEmpty()) {
            segments += slice
        }
    }
    return segments.joinToString("\n").trim().takeIf(String::isNotEmpty)
}

/**
 * 为块句柄、多段合并或实时反查提取所选块列表的完整可读摘录（覆盖纯文本、空正文代码块、表格、附件、页签等全部块类型）。
 *
 * @param state 当前编辑器状态。
 * @param noteId 目标笔记对象 ID。
 * @param blockIds 待提取的稳定段落 ID 列表。
 * @return 拼接后的原文摘录；文档或块完全不存在时返回 `null`。
 */
internal fun extractBlocksQuoteText(
    state: TagloomEditorState,
    noteId: ObjectId,
    blockIds: List<BlockId>,
): String? {
    val doc = state.documents.firstOrNull { it.id == noteId } ?: return null
    val blocksById = doc.note.blocks.filterNot(Block::deleted).associateBy(Block::id)
    val joined = blockIds.mapNotNull { id ->
        blocksById[id]?.let(::formatBlockReadableQuote)?.trim()?.takeIf(String::isNotEmpty)
    }.joinToString("\n").trim()
    return joined.takeIf(String::isNotEmpty)
}

/**
 * 提取单个块面向用户展示的可读摘录，确保空白代码块、表格、附件或空行均不会静默丢失预览文本。
 *
 * @param block 目标段落块。
 * @return 非空人类可读摘录文本。
 */
internal fun formatBlockReadableQuote(block: Block): String = when (val content = block.content) {
    is CodeBlockContent -> {
        val code = content.text.trim()
        val lang = content.language?.trim().orEmpty()
        when {
            code.isNotEmpty() && lang.isNotEmpty() -> "[$lang] $code"
            code.isNotEmpty() -> code
            lang.isNotEmpty() -> "代码块（$lang）"
            else -> "（空白代码块）"
        }
    }
    is HeadingBlockContent -> {
        val title = content.richText.plainText.trim()
        if (title.isNotEmpty()) "${"#".repeat(content.level)} $title" else "（空白标题）"
    }
    is TodoBlockContent -> {
        val mark = if (content.checked) "[x]" else "[ ]"
        val text = content.richText.plainText.trim()
        if (text.isNotEmpty()) "$mark $text" else "$mark （空白待办）"
    }
    is BaseTableBlockContent -> {
        val name = content.title.plainText.trim().ifEmpty { "数据表格" }
        "表格 · $name（${content.rows.size} 行）"
    }
    is AttachmentBlockContent -> {
        val caption = content.caption.plainText.trim().ifEmpty { block.type }
        "附件 · $caption"
    }
    is DatabaseBlockContent -> "数据库视图"
    DividerBlockContent -> "——— 分割线 ———"
    is NoteReferenceBlockContent -> "笔记引用"
    TabsBlockContent -> "页签容器"
    is TabBlockContent -> "页签 · ${content.title.plainText.trim().ifEmpty { "未命名" }}"
    is com.oruke.tagloom.core.model.CalloutBlockContent -> {
        val title = content.title.plainText.trim()
        if (title.isNotEmpty()) "提示卡片 · $title" else "提示卡片 (${content.tone})"
    }
    is com.oruke.tagloom.core.model.DiagramBlockContent -> {
        val cap = content.caption.plainText.trim()
        if (cap.isNotEmpty()) "图表 · $cap" else "Mermaid 图表"
    }
    is com.oruke.tagloom.core.model.MathBlockContent -> {
        val expr = content.expression.lineSequence().firstOrNull()?.take(40).orEmpty()
        if (expr.isNotEmpty()) "公式 · $expr" else "数学公式"
    }
    is com.oruke.tagloom.core.model.CodeDiffBlockContent -> "代码对比"
    com.oruke.tagloom.core.model.ColumnsBlockContent -> "多栏布局"
    is com.oruke.tagloom.core.model.ColumnBlockContent -> "分栏"
    else -> blockEditableText(block).trim().ifEmpty { "（空白段落）" }
}

/** 提取单个块的可编辑或可读纯文本。 */
private fun blockEditableText(block: Block): String =
    (block.content as? CodeBlockContent)?.text
        ?: block.editableRichText()?.plainText
        ?: block.extractPlainText().orEmpty()

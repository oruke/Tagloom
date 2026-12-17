package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentContextRefKind
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.extractBlocksQuoteText

/**
 * 描述经过实时反查补全后的段落/划选引用展示模型，供作曲框与用户消息气泡统一渲染预览卡。
 */
internal data class ResolvedContextRefDisplay(
    /** 原始上下文引用对象。 */
    val ref: AgentContextRef,
    /** 主标题（通常为干净的笔记名，不含冗长重复后缀）。 */
    val noteTitle: String,
    /** 精确位置元信息（如 `Rclone 设置 · 第 6 段`、`划选文本 · Rclone 设置`、`共 3 段`）。 */
    val locationBadge: String?,
    /** 面向用户展示的真实原文或块摘要文本。 */
    val previewText: String,
    /** 点击「定位原文」时应滚动聚焦的首个稳定段落 ID；整篇或无块 ID 时为空。 */
    val primaryBlockId: BlockId?,
    /** 目标笔记当前是否存在于编辑器文档列表中，决定是否允许点击定位跳转。 */
    val canLocate: Boolean,
)

/**
 * 负责将任意段落/划选 [AgentContextRef] 解析为带真实原文摘录、所在最近小节与段落序号的可视化展示模型。
 *
 * 解决历史旧快照、`@` 选段弹窗或块句柄合并产生的 `BLOCKS` 引用缺少 `quotedText` 导致退化成纯标题胶囊的问题。
 */
internal object AgentContextRefDisplayResolver {
    /**
     * 判断给定引用是否应当以可展开的预览卡展示（而非纯文字胶囊）。
     *
     * @param ref 待判断的上下文引用。
     * @return 为划选引用或指定段落引用时返回 `true`。
     */
    fun shouldRenderAsPreviewCard(ref: AgentContextRef): Boolean =
        !ref.quotedText.isNullOrBlank() ||
            (ref.kind == AgentContextRefKind.BLOCKS && ref.blockIds.isNotEmpty())

    /**
     * 基于当前编辑器内存文档反查引用的真实原文摘录、最近所属小节标题与 1-based 段落序号。
     *
     * @param ref 原始上下文引用。
     * @param editorState 可选编辑器状态（为空时仅使用引用自身携带的 `quotedText` 与 `label`）。
     * @return 完整的展示模型 [ResolvedContextRefDisplay]。
     */
    fun resolve(
        ref: AgentContextRef,
        editorState: TagloomEditorState?,
    ): ResolvedContextRefDisplay {
        val doc = ref.noteId?.let { id -> editorState?.documents?.firstOrNull { it.id == id } }
        val cleanTitle = doc?.note?.title?.trim()?.takeIf(String::isNotEmpty)
            ?: stripAutoSuffixFromLabel(ref.label)
        val orderedBlocks = doc?.note?.blocks
            ?.filterNot(Block::deleted)
            ?.sortedWith(compareBy<Block> { it.parentId?.value.orEmpty() }.thenBy { it.orderKey }.thenBy { it.id.value })
            .orEmpty()

        val primaryBlockId = ref.blockIds.firstOrNull()
        val firstIndex = primaryBlockId?.let { target -> orderedBlocks.indexOfFirst { it.id == target } }
            ?.takeIf { it >= 0 }
        val nearestHeading = firstIndex?.let { findNearestHeadingBefore(orderedBlocks, it) }

        val liveText = if (editorState != null && doc != null && ref.blockIds.isNotEmpty()) {
            extractBlocksQuoteText(editorState, doc.id, ref.blockIds)
        } else {
            null
        }
        val explicitQuote = ref.quotedText?.trim()?.takeIf(String::isNotEmpty)
        val previewText = explicitQuote
            ?: liveText
            ?: if (ref.blockIds.isNotEmpty()) "引用了 ${ref.blockIds.size} 个段落（原文已移除或不可见）" else ""

        val isExactSubstringSelection = explicitQuote != null &&
            liveText != null &&
            explicitQuote.length < liveText.length
        val locationBadge = buildLocationBadge(
            nearestHeading = nearestHeading,
            firstBlockIndex = firstIndex,
            blockCount = ref.blockIds.size,
            isExactSelection = isExactSubstringSelection,
        )

        return ResolvedContextRefDisplay(
            ref = ref,
            noteTitle = cleanTitle,
            locationBadge = locationBadge,
            previewText = previewText,
            primaryBlockId = primaryBlockId,
            canLocate = doc != null && ref.noteId != null,
        )
    }

    /** 向上回溯查找首个目标块之前最近的一条非空标题块文本作为「所在小节」定位线索。 */
    private fun findNearestHeadingBefore(orderedBlocks: List<Block>, targetIndex: Int): String? {
        for (i in targetIndex downTo 0) {
            val heading = orderedBlocks[i].content as? HeadingBlockContent ?: continue
            val text = heading.richText.plainText.replace(Regex("\\s+"), " ").trim()
            if (text.isNotEmpty()) {
                return if (text.length <= 20) text else "${text.take(20)}…"
            }
        }
        return null
    }

    /** 组合紧凑清晰的位置副标（如 `Rclone 设置 · 第 6 段`、`划选文本 · Rclone 设置`）。 */
    private fun buildLocationBadge(
        nearestHeading: String?,
        firstBlockIndex: Int?,
        blockCount: Int,
        isExactSelection: Boolean,
    ): String? {
        val parts = mutableListOf<String>()
        if (isExactSelection) {
            parts += "划选文本"
        }
        if (!nearestHeading.isNullOrBlank()) {
            parts += nearestHeading
        }
        when {
            firstBlockIndex != null && blockCount <= 1 -> parts += "第 ${firstBlockIndex + 1} 段"
            firstBlockIndex != null && blockCount > 1 -> parts += "第 ${firstBlockIndex + 1} 段起 · 共 $blockCount 段"
            blockCount > 0 -> parts += "共 $blockCount 段"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** 去掉历史 `label` 末尾拼接的 ` · 1 段` / ` · 划选片段` 冗余后缀，避免与位置副标重复。 */
    private fun stripAutoSuffixFromLabel(label: String): String {
        val trimmed = label.trim()
        val cut = trimmed.lastIndexOf(" · ")
        if (cut <= 0) return trimmed.ifEmpty { "未命名笔记" }
        val suffix = trimmed.substring(cut + 3)
        val isAutoSuffix = suffix == "划选片段" || (suffix.endsWith("段") && suffix.dropLast(1).trim().all(Char::isDigit))
        return if (isAutoSuffix) trimmed.substring(0, cut).trim().ifEmpty { trimmed } else trimmed
    }
}

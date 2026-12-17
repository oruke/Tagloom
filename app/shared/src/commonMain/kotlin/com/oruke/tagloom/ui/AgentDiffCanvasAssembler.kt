package com.oruke.tagloom.ui

import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalItem
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.ColumnBlockContent
import com.oruke.tagloom.core.model.ColumnsBlockContent
import com.oruke.tagloom.core.model.DatabaseBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.DividerBlockContent
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.TabBlockContent
import com.oruke.tagloom.core.model.TabsBlockContent
import com.oruke.tagloom.core.model.TodoBlockContent
import com.oruke.tagloom.core.model.UnknownBlockContent
import com.oruke.tagloom.editor.EditorDocument

/** 变更块前后默认保留展示的未改动上下文段落半径（类似 Git/IDEA Diff 的上下文行数）。 */
private const val DIFF_CONTEXT_RADIUS: Int = 2

/** 仅当连续冗余未改动段落达到该阈值时折叠为可点击展开的收纳条。 */
private const val MIN_FOLDABLE_UNTOUCHED_RUN: Int = 2

/**
 * 表示双方位共享原位 Diff 画布中的有序渲染条目（确保全屏右侧面板与编辑页左侧正文 100% 复用同一结构）。
 */
internal sealed interface DiffCanvasRow {
    /** 列表稳定键。 */
    val key: String

    /** 单个可逐项「采纳 / 跳过」及「应用此块」的元数据或块级补丁卡片。 */
    data class PatchItemRow(
        /** 对应的细粒度变更项。 */
        val item: AgentProposalItem,
        /** 在当前提案变更导航列表中的 0-based 序号。 */
        val changeIndex: Int,
    ) : DiffCanvasRow {
        override val key: String = "patch-${item.id}"
    }

    /** 紧邻变更的未改动上下文段落（原样保留稳定 `BlockId`）。 */
    data class UntouchedBlockRow(
        /** 未改动的原始段落。 */
        val block: Block,
    ) : DiffCanvasRow {
        override val key: String = "untouched-${block.id.value}"
    }

    /** 远离变更的长段连续未改动上下文折叠组，点击可就地展开。 */
    data class CollapsedUntouchedGroup(
        /** 折叠组稳定标识。 */
        val id: String,
        /** 被折叠收纳的连续未改动段落列表。 */
        val blocks: List<Block>,
    ) : DiffCanvasRow {
        override val key: String = "collapsed-$id"
    }
}

/**
 * 将提案中的元数据变更、前插/替换/后插/追加块补丁与原文档未触碰的活动段落按真实文档顺序拼装成统一序列，
 * 并自动将远离变更区域的大段未改动上下文折叠收纳（类似 IntelliJ IDEA Git Diff 上下文折叠）。
 *
 * @param proposal 当前审阅提案。
 * @param targetDocument 编辑器中的目标文档快照。
 * @param expandedGroupIds 用户已手动点击展开的折叠组 ID 集合。
 * @param titleChangeCount 顶部单独渲染的标题变更数量（用于对齐变更导航序号）。
 * @return 按阅读顺序排列的 [DiffCanvasRow] 列表。
 */
internal fun buildDiffCanvasRows(
    proposal: AgentMutationProposal,
    targetDocument: EditorDocument?,
    expandedGroupIds: Set<String> = emptySet(),
    titleChangeCount: Int = 0,
): List<DiffCanvasRow> {
    var nextChangeIndex = titleChangeCount
    val flatRows = buildList<DiffCanvasRow> {
        val metadataItems = proposal.items.filter { it.isMetadataChange && it.kind != AgentProposalItemKind.TITLE }
        metadataItems.forEach { add(DiffCanvasRow.PatchItemRow(it, nextChangeIndex++)) }

        val blockItems = proposal.items.filter { it.isBlockChange }
        val consumedIds = hashSetOf<String>()

        blockItems.filter { it.kind == AgentProposalItemKind.PREPEND_BLOCKS }.forEach {
            consumedIds += it.id
            add(DiffCanvasRow.PatchItemRow(it, nextChangeIndex++))
        }

        val activeBlocks = targetDocument?.note?.blocks
            ?.filterNot { it.deleted }
            ?.sortedWith(compareBy<Block> { it.parentId?.value.orEmpty() }.thenBy { it.orderKey }.thenBy { it.id.value })
            .orEmpty()

        for (block in activeBlocks) {
            val directReplacements = blockItems.filter {
                it.id !in consumedIds &&
                    (it.kind == AgentProposalItemKind.REPLACE_BLOCK || it.kind == AgentProposalItemKind.REMOVE_BLOCK) &&
                    it.targetBlockId == block.id
            }
            if (directReplacements.isNotEmpty()) {
                directReplacements.forEach {
                    consumedIds += it.id
                    add(DiffCanvasRow.PatchItemRow(it, nextChangeIndex++))
                }
            } else {
                add(DiffCanvasRow.UntouchedBlockRow(block))
            }

            blockItems.filter {
                it.id !in consumedIds &&
                    it.kind == AgentProposalItemKind.INSERT_AFTER_BLOCK &&
                    it.targetBlockId == block.id
            }.forEach {
                consumedIds += it.id
                add(DiffCanvasRow.PatchItemRow(it, nextChangeIndex++))
            }
        }

        blockItems.filter { it.id !in consumedIds }.forEach {
            consumedIds += it.id
            add(DiffCanvasRow.PatchItemRow(it, nextChangeIndex++))
        }
    }

    return foldDistantUntouchedBlocks(flatRows, expandedGroupIds)
}

/**
 * 折叠距离任意 [DiffCanvasRow.PatchItemRow] 超过 [DIFF_CONTEXT_RADIUS] 段的连续未改动上下文。
 *
 * @param flatRows 未折叠前的完整顺序行列表。
 * @param expandedGroupIds 用户已展开的折叠组 ID 集合。
 * @return 折叠处理后的行列表。
 */
private fun foldDistantUntouchedBlocks(
    flatRows: List<DiffCanvasRow>,
    expandedGroupIds: Set<String>,
): List<DiffCanvasRow> {
    val patchIndices = flatRows.mapIndexedNotNull { idx, row ->
        if (row is DiffCanvasRow.PatchItemRow) idx else null
    }
    if (patchIndices.isEmpty()) return flatRows

    val keepVisible = BooleanArray(flatRows.size)
    for (idx in flatRows.indices) {
        if (flatRows[idx] is DiffCanvasRow.PatchItemRow) {
            val start = (idx - DIFF_CONTEXT_RADIUS).coerceAtLeast(0)
            val end = (idx + DIFF_CONTEXT_RADIUS).coerceAtMost(flatRows.lastIndex)
            for (k in start..end) keepVisible[k] = true
        }
    }

    val folded = mutableListOf<DiffCanvasRow>()
    var i = 0
    while (i < flatRows.size) {
        val row = flatRows[i]
        if (keepVisible[i] || row !is DiffCanvasRow.UntouchedBlockRow) {
            folded += row
            i += 1
            continue
        }
        val runStart = i
        val hiddenBlocks = mutableListOf<Block>()
        while (i < flatRows.size && !keepVisible[i] && flatRows[i] is DiffCanvasRow.UntouchedBlockRow) {
            hiddenBlocks += (flatRows[i] as DiffCanvasRow.UntouchedBlockRow).block
            i += 1
        }
        val groupId = "g-${hiddenBlocks.first().id.value}-$runStart"
        if (hiddenBlocks.size >= MIN_FOLDABLE_UNTOUCHED_RUN && groupId !in expandedGroupIds) {
            folded += DiffCanvasRow.CollapsedUntouchedGroup(id = groupId, blocks = hiddenBlocks)
        } else {
            hiddenBlocks.forEach { folded += DiffCanvasRow.UntouchedBlockRow(it) }
        }
    }
    return folded
}

/**
 * 提取未改动段落的可读上下文摘要文本。
 *
 * @param block 待展示段落。
 * @return 格式化后的纯文本摘要。
 */
internal fun formatBlockContextText(block: Block): String = when (val content = block.content) {
    is RichTextBlockContent -> content.richText.plainText.ifBlank { " " }
    is HeadingBlockContent -> "#".repeat(content.level) + " " + content.richText.plainText
    is TodoBlockContent -> (if (content.checked) "[x] " else "[ ] ") + content.richText.plainText
    is CodeBlockContent -> content.text
    is AttachmentBlockContent -> "[${block.type}] ${content.caption.plainText}".trim()
    is BaseTableBlockContent -> "[BaseTable] ${content.title.plainText} (${content.rows.size} rows)"
    is DatabaseBlockContent -> "[Database] ${content.databaseId.value}"
    DividerBlockContent -> "---"
    is NoteReferenceBlockContent -> "[[${content.noteId.value}]]"
    TabsBlockContent -> "[Tabs]"
    is TabBlockContent -> "[Tab] ${content.title.plainText}"
    is CalloutBlockContent -> "[Callout:${content.tone}] ${content.title.plainText}"
    is DiagramBlockContent -> "[Diagram:${content.engine}] ${content.caption.plainText.ifBlank { content.source.lineSequence().firstOrNull().orEmpty() }}"
    is MathBlockContent -> "[Math] ${content.expression.lineSequence().firstOrNull().orEmpty()}"
    ColumnsBlockContent -> "[Columns]"
    is ColumnBlockContent -> "[Column:${content.weight}]"
    is CodeDiffBlockContent -> "[CodeDiff:${content.language.orEmpty()}]"
    is UnknownBlockContent -> "[${block.type}]"
}

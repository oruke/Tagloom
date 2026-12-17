package com.oruke.tagloom.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockAttributeKeys
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.isDefaultCollapsed
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 表示从当前笔记实时扫描出的单个大纲标题条目（纯派生 UI 投影，不持久化）。
 */
internal data class OutlineHeadingItem(
    /** 标题自身的稳定 Block ID。 */
    val blockId: BlockId,
    /** 用于根级列表定位滚动的顶层容器或自身 Block ID。 */
    val rootBlockId: BlockId,
    /** 标题级别（1 到 6）。 */
    val level: Int,
    /** 去除首尾空白后的展示标题（空白时给默认兜底提示）。 */
    val title: String,
    /** 该标题章节当前是否处于折叠态。 */
    val collapsed: Boolean,
    /** 该标题章节下方是否包含可折叠的子内容块。 */
    val hasChildren: Boolean = false,
)

/**
 * 保存单篇文档在当前编辑会话内的临时折叠/展开覆盖状态。
 *
 * 日常展开与折叠属于本地视图状态，不修改 Note 快照 revision、不触发多设备同步冲突；
 * 若 Block 持久化属性中存在 `attributes["defaultCollapsed"] == true`，初始未操作时默认按折叠渲染。
 */
@Stable
internal class EditorFoldState {
    /** 本地会话覆写表：仅记录用户显式点击过的 Block 折叠状态。 */
    private val localOverrides = mutableStateMapOf<BlockId, Boolean>()

    /**
     * 查询给定 Block 当前是否应呈现为折叠态。
     *
     * @param block 目标 Block。
     * @return 优先返回本地会话覆写值，未覆写时回退为 `block.isDefaultCollapsed()`。
     */
    fun isCollapsed(block: Block): Boolean = localOverrides[block.id] ?: block.isDefaultCollapsed()

    /**
     * 切换单个 Block 的本地折叠状态。
     *
     * @param block 目标 Block。
     */
    fun toggle(block: Block) {
        localOverrides[block.id] = !isCollapsed(block)
    }

    /**
     * 显式展开指定 Block。
     *
     * @param blockId 目标 Block ID。
     */
    fun expand(blockId: BlockId) {
        localOverrides[blockId] = false
    }

    /**
     * 显式折叠指定 Block。
     *
     * @param blockId 目标 Block ID。
     */
    fun collapse(blockId: BlockId) {
        localOverrides[blockId] = true
    }

    /**
     * 一键折叠当前有序块列表中的全部标题章节。
     *
     * @param blocks 当前可见 Block 列表。
     */
    fun collapseAllHeadings(blocks: List<Block>) {
        blocks.forEach { block ->
            if (block.content is HeadingBlockContent) {
                localOverrides[block.id] = true
            }
        }
    }

    /**
     * 一键展开当前笔记中的全部折叠块（含标题章节、容器与长代码块）。
     *
     * @param blocks 当前笔记全部活动 Block。
     */
    fun expandAll(blocks: List<Block>) {
        blocks.forEach { block ->
            if (isCollapsed(block)) {
                localOverrides[block.id] = false
            }
        }
    }

    /**
     * 定位跳转前自动展开遮挡目标 Block 的全部祖先标题与父容器，确保目标必然可见。
     *
     * @param targetBlockId 需要揭示的目标 Block ID。
     * @param orderedBlocks 同一容器内按阅读顺序排列的 Block 列表。
     * @param allActiveBlocks 笔记全部活动 Block（用于沿 `parentId` 追溯容器祖先）。
     */
    fun revealBlock(
        targetBlockId: BlockId,
        orderedBlocks: List<Block>,
        allActiveBlocks: List<Block>,
    ) {
        val byId = allActiveBlocks.associateBy(Block::id)

        // 1. 沿 parentId 链展开所有祖先容器（例如 callout、嵌套列表）。
        var cursor = byId[targetBlockId]?.parentId
        val visited = hashSetOf(targetBlockId)
        while (cursor != null && visited.add(cursor)) {
            val parent = byId[cursor] ?: break
            if (isCollapsed(parent)) {
                localOverrides[parent.id] = false
            }
            cursor = parent.parentId
        }

        // 2. 沿同级顺序回溯展开所有涵盖目标块的折叠标题章节。
        val targetIndex = orderedBlocks.indexOfFirst { it.id == targetBlockId }
        if (targetIndex <= 0) return
        val targetParentId = orderedBlocks[targetIndex].parentId
        var minSeenLevel = (orderedBlocks[targetIndex].content as? HeadingBlockContent)?.level ?: Int.MAX_VALUE
        for (i in targetIndex - 1 downTo 0) {
            val candidate = orderedBlocks[i]
            if (candidate.parentId != targetParentId) continue
            val heading = candidate.content as? HeadingBlockContent ?: continue
            if (heading.level < minSeenLevel) {
                if (isCollapsed(candidate)) {
                    localOverrides[candidate.id] = false
                }
                minSeenLevel = heading.level
                if (minSeenLevel == 1) break
            }
        }
    }
}

/**
 * 计算通用折叠可折叠性、隐藏集合、折叠摘要与实时大纲条目的纯确定性引擎。
 */
internal object EditorFoldingEngine {
    /**
     * 判断给定 Block 是否支持展示折叠控制按钮。
     *
     * @param block 待判断 Block。
     * @param orderedSiblings 同容器按顺序排列的兄弟/平坦列表。
     * @param activeChildrenByParent 按父 ID 分组的活动子块映射。
     * @return 支持折叠时返回 `true`。
     */
    fun canFold(
        block: Block,
        orderedSiblings: List<Block>,
        activeChildrenByParent: Map<BlockId?, List<Block>>,
    ): Boolean = when (block.content) {
        is HeadingBlockContent -> countHeadingSectionBlocks(block, orderedSiblings) > 0
        is CalloutBlockContent,
        is CodeBlockContent,
        is CodeDiffBlockContent,
        is BaseTableBlockContent,
        is DiagramBlockContent,
        is MathBlockContent,
        -> true
        else -> activeChildrenByParent[block.id].orEmpty().isNotEmpty()
    }

    /**
     * 判断给定 Block 折叠后是否是单块内部摘要（自身仍显示，只隐藏内部主体），
     * 还是隐藏后续兄弟/子块（如标题与嵌套列表）。
     *
     * @param block 待判断 Block。
     * @return 属于内部折叠摘要块时返回 `true`。
     */
    fun isSelfSummaryFoldable(block: Block): Boolean = when (block.content) {
        is CodeBlockContent,
        is CodeDiffBlockContent,
        is BaseTableBlockContent,
        is DiagramBlockContent,
        is MathBlockContent,
        -> true
        else -> false
    }

    /**
     * 计算当前有序可见列表中被折叠标题或折叠父节点隐藏的 Block ID 集合。
     *
     * @param orderedBlocks 同一编辑流内按阅读顺序排列的可见 Block。
     * @param allActiveBlocks 完整活动 Block 集合（用于沿 `parentId` 判定树隐藏）。
     * @param foldState 本地折叠状态。
     * @return 应当从当前渲染流中隐藏的 Block ID 集合。
     */
    fun computeHiddenBlockIds(
        orderedBlocks: List<Block>,
        allActiveBlocks: List<Block>,
        foldState: EditorFoldState,
    ): Set<BlockId> {
        val hidden = hashSetOf<BlockId>()
        val byId = allActiveBlocks.associateBy(Block::id)

        // 1. 树父节点折叠：隐藏其所有子孙（Callout 自身组件内部处理，此处兜底平坦渲染流中的嵌套列表）。
        orderedBlocks.forEach { block ->
            var parentId = block.parentId
            val visited = hashSetOf(block.id)
            while (parentId != null && visited.add(parentId)) {
                val parent = byId[parentId] ?: break
                if (foldState.isCollapsed(parent)) {
                    hidden += block.id
                    break
                }
                parentId = parent.parentId
            }
        }

        // 2. 标题按层级折叠：每个 parentId 分组独立维护当前激活的折叠标题级别栈。
        val collapsedHeadingLevelByParent = hashMapOf<BlockId?, Int>()
        orderedBlocks.forEach { block ->
            if (block.id in hidden) return@forEach
            val activeFoldLevel = collapsedHeadingLevelByParent[block.parentId]
            val heading = block.content as? HeadingBlockContent
            if (activeFoldLevel != null) {
                if (heading != null && heading.level <= activeFoldLevel) {
                    // 遇到同级或更高级标题，退出上一章节折叠区间。
                    collapsedHeadingLevelByParent.remove(block.parentId)
                } else {
                    hidden += block.id
                    return@forEach
                }
            }
            if (heading != null && foldState.isCollapsed(block)) {
                collapsedHeadingLevelByParent[block.parentId] = heading.level
            }
        }
        return hidden
    }

    /**
     * 统计指定 Heading 章节下方（直到下一个同级或更高级标题之前）包含的块数量。
     *
     * @param headingBlock 标题 Block。
     * @param orderedBlocks 同流按顺序排列的块列表。
     * @return 属于该标题章节的后续块数量。
     */
    fun countHeadingSectionBlocks(
        headingBlock: Block,
        orderedBlocks: List<Block>,
    ): Int {
        val heading = headingBlock.content as? HeadingBlockContent ?: return 0
        val startIdx = orderedBlocks.indexOfFirst { it.id == headingBlock.id }
        if (startIdx < 0) return 0
        var count = 0
        for (i in startIdx + 1 until orderedBlocks.size) {
            val next = orderedBlocks[i]
            if (next.parentId != headingBlock.parentId) {
                // 跳过嵌套子项或跨父节点。
                if (next.parentId == null) break
                count += 1
                continue
            }
            val nextHeading = next.content as? HeadingBlockContent
            if (nextHeading != null && nextHeading.level <= heading.level) break
            count += 1
        }
        return count
    }

    /**
     * 为折叠后的叶子块生成紧凑单行摘要文案。
     *
     * @param block 处于折叠态的 Block。
     * @return 单行摘要描述。
     */
    fun collapsedSummaryText(block: Block): String = when (val content = block.content) {
        is CodeBlockContent -> {
            val lang = content.language?.takeIf(String::isNotBlank) ?: "代码"
            val lines = if (content.text.isEmpty()) 0 else content.text.count { it == '\n' } + 1
            "$lang · $lines 行"
        }
        is CodeDiffBlockContent -> {
            val lang = content.language?.takeIf(String::isNotBlank)?.let { "$it · " }.orEmpty()
            val label = listOfNotNull(content.beforeLabel, content.afterLabel)
                .filter(String::isNotBlank)
                .joinToString(" → ")
                .ifBlank { "代码对比" }
            "$lang$label"
        }
        is BaseTableBlockContent -> {
            val title = content.title.plainText.trim().ifEmpty { "局部表格" }
            val rows = content.rows.count { !it.deleted }
            "$title · $rows 行"
        }
        is DiagramBlockContent -> {
            val cap = content.caption.plainText.trim()
            val head = content.engine.uppercase()
            if (cap.isNotEmpty()) "$head 图表 · $cap" else "$head 图表"
        }
        is MathBlockContent -> {
            val cap = content.caption.plainText.trim()
            val preview = content.expression.lineSequence().firstOrNull()?.take(36).orEmpty()
            if (cap.isNotEmpty()) "公式 · $cap" else "公式 · $preview"
        }
        else -> "已折叠"
    }

    /**
     * 实时扫描笔记中的可见 `heading` 块，构建大纲条目列表。
     *
     * @param state 编辑器状态。
     * @param note 当前笔记。
     * @param foldState 本地折叠状态。
     * @return 按阅读顺序排列的大纲条目列表。
     */
    fun extractOutline(
        state: TagloomEditorState,
        note: Note,
        foldState: EditorFoldState,
    ): List<OutlineHeadingItem> {
        val visible = state.visibleEditorBlocks(note)
        val rootBlocks = state.visibleRootEditorBlocks(note)
        val rootIds = rootBlocks.map(Block::id).toSet()
        val visibleByParent = visible.groupBy(Block::parentId)
        val byId = note.blocks.associateBy(Block::id)

        return visible.mapNotNull { block ->
            val heading = block.content as? HeadingBlockContent ?: return@mapNotNull null
            val rootId = resolveRootBlockId(block, rootIds, byId)
            val containerBlocks = if (block.id in rootIds) rootBlocks else visibleByParent[block.parentId].orEmpty()
            val hasChildren = countHeadingSectionBlocks(block, containerBlocks) > 0
            OutlineHeadingItem(
                blockId = block.id,
                rootBlockId = rootId,
                level = heading.level,
                title = heading.richText.plainText.trim().ifEmpty { "未命名标题" },
                collapsed = foldState.isCollapsed(block),
                hasChildren = hasChildren,
            )
        }
    }

    /** 向上查找属于根列表的顶层容器 ID，确保页签/分栏/提示卡片内的标题也能准确滚动定位。 */
    private fun resolveRootBlockId(
        block: Block,
        rootIds: Set<BlockId>,
        byId: Map<BlockId, Block>,
    ): BlockId {
        if (block.id in rootIds) return block.id
        var cursor = block.parentId
        val visited = hashSetOf(block.id)
        while (cursor != null && visited.add(cursor)) {
            if (cursor in rootIds) return cursor
            cursor = byId[cursor]?.parentId
        }
        return block.id
    }
}

/**
 * 切换指定 Block 的持久化属性 `attributes["defaultCollapsed"]`，表达打开笔记时默认收起语义。
 *
 * @param blockId 目标 Block ID。
 */
internal fun TagloomEditorState.toggleBlockDefaultCollapsed(blockId: BlockId) {
    updateBlock(blockId) { block ->
        val next = !block.isDefaultCollapsed()
        val updatedAttrs = if (next) {
            JsonObject(block.attributes + (BlockAttributeKeys.DEFAULT_COLLAPSED to JsonPrimitive(true)))
        } else {
            JsonObject(block.attributes - BlockAttributeKeys.DEFAULT_COLLAPSED)
        }
        block.copy(attributes = updatedAttrs)
    }
}

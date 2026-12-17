package com.oruke.tagloom.core.model

import kotlinx.serialization.Serializable

/**
 * 定义笔记结构校验返回的稳定错误码。
 */
object NoteValidationCodes {
    /** Block 的父节点不存在。 */
    const val MISSING_PARENT: String = "missing_parent"

    /** Block 直接或间接把自己作为祖先。 */
    const val PARENT_CYCLE: String = "parent_cycle"

    /** 同一父节点下的活动 Block 存在重复排序键。 */
    const val DUPLICATE_SIBLING_ORDER: String = "duplicate_sibling_order"

    /** Tabs 容器包含了非 tab 直接子节点。 */
    const val INVALID_TABS_CHILD: String = "invalid_tabs_child"

    /** tab Block 没有位于 tabs 容器下。 */
    const val INVALID_TAB_PARENT: String = "invalid_tab_parent"

    /** Callout 容器包含了不允许嵌套的子块类型（如 callout、tabs、tab、columns、column 或 database）。 */
    const val INVALID_CALLOUT_CHILD: String = "invalid_callout_child"

    /** 多栏容器包含了非 column 直接子节点。 */
    const val INVALID_COLUMNS_CHILD: String = "invalid_columns_child"

    /** column Block 没有位于活动 columns 容器下。 */
    const val INVALID_COLUMN_PARENT: String = "invalid_column_parent"

    /** 多栏容器的活动栏目数量不在 2 到 4 之间。 */
    const val INVALID_COLUMNS_COUNT: String = "invalid_columns_count"

    /** 多栏容器不允许嵌套在另一个多栏容器内部。 */
    const val NESTED_COLUMNS_FORBIDDEN: String = "nested_columns_forbidden"

    /** 叶子 Block 错误拥有活动子节点。 */
    const val LEAF_BLOCK_HAS_CHILDREN: String = "leaf_block_has_children"

    /** Note 默认页签不存在或已经删除。 */
    const val INVALID_DEFAULT_TAB: String = "invalid_default_tab"

    /** InlineRun 引用了笔记中不存在的加注。 */
    const val MISSING_ANNOTATION: String = "missing_annotation"

    /** 加注仍被正文引用，却被错误标记为孤立。 */
    const val REFERENCED_ANNOTATION_ORPHANED: String = "referenced_annotation_orphaned"

    /** 加注已经没有正文锚点，却尚未进入待清理状态。 */
    const val UNREFERENCED_ANNOTATION_ACTIVE: String = "unreferenced_annotation_active"
}

/**
 * 描述笔记树、Block payload 或加注引用中的单个结构问题。
 */
@Serializable
data class NoteValidationIssue(
    /** 稳定错误码，供恢复界面和调用方分支判断。 */
    val code: String,
    /** 关联 Block；问题不属于具体 Block 时为空。 */
    val blockId: BlockId? = null,
    /** 关联加注；问题不属于具体加注时为空。 */
    val annotationId: AnnotationId? = null,
    /** 面向开发者和恢复界面的中文说明。 */
    val message: String,
)

/**
 * 校验笔记 Block 树、payload 匹配关系和行内加注引用完整性。
 *
 * 校验器不修改输入。写入流程必须先规范化，再校验，并在存在任何问题时拒绝发布权威快照。
 */
object NoteValidator {
    /**
     * 对笔记执行完整的本地结构校验。
     *
     * @param note 待验证的笔记 payload。
     * @return 按笔记 Block 和加注顺序稳定排列的问题列表；空列表表示结构有效。
     */
    fun validate(note: Note): List<NoteValidationIssue> {
        val issues = mutableListOf<NoteValidationIssue>()
        val blocksById = note.blocks.associateBy(Block::id)

        // 先校验单个节点，避免后续树遍历把不存在的父节点误判为循环。
        note.blocks.forEach { block ->
            issues += BlockValidator.validate(block).map { issue ->
                NoteValidationIssue(
                    code = issue.code,
                    blockId = issue.blockId,
                    message = issue.message,
                )
            }
            if (block.parentId != null && block.parentId !in blocksById) {
                issues += NoteValidationIssue(
                    code = NoteValidationCodes.MISSING_PARENT,
                    blockId = block.id,
                    message = "Block ${block.id.value} 的父节点 ${block.parentId.value} 不存在",
                )
            }
        }

        issues += findParentCycles(note.blocks, blocksById)
        issues += findDuplicateSiblingOrders(note.blocks)
        issues += validateStructuredBlocks(note, blocksById)
        issues += validateAnnotations(note)
        return issues
    }

    /**
     * 校验 Tabs/Tab 父子边界、BaseTable 叶子约束和局部表格内容。
     *
     * @param note 待检查 Note。
     * @param blocksById Block ID 映射。
     * @return 结构化 Block 问题。
     */
    private fun validateStructuredBlocks(
        note: Note,
        blocksById: Map<BlockId, Block>,
    ): List<NoteValidationIssue> {
        val issues = mutableListOf<NoteValidationIssue>()
        val activeChildren = note.blocks
            .filterNot(Block::deleted)
            .groupBy(Block::parentId)

        note.blocks.filterNot(Block::deleted).forEach { block ->
            val parent = block.parentId?.let(blocksById::get)
            if (parent?.type == BlockTypes.TABS && block.type != BlockTypes.TAB) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.INVALID_TABS_CHILD,
                    block.id,
                    message = "Tabs 容器的直接活动子节点只能是 tab",
                )
            }
            if (block.type == BlockTypes.TAB && (parent?.type != BlockTypes.TABS || parent.deleted)) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.INVALID_TAB_PARENT,
                    block.id,
                    message = "tab 必须位于活动 tabs 容器下",
                )
            }
            if (parent?.type == BlockTypes.CALLOUT && block.type in FORBIDDEN_CALLOUT_CHILD_TYPES) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.INVALID_CALLOUT_CHILD,
                    block.id,
                    message = "Callout 容器不允许直接嵌套 ${block.type} 块",
                )
            }
            if (parent?.type == BlockTypes.COLUMNS && block.type != BlockTypes.COLUMN) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.INVALID_COLUMNS_CHILD,
                    block.id,
                    message = "多栏容器的直接活动子节点只能是 column",
                )
            }
            if (block.type == BlockTypes.COLUMN && (parent?.type != BlockTypes.COLUMNS || parent.deleted)) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.INVALID_COLUMN_PARENT,
                    block.id,
                    message = "column 必须位于活动 columns 容器下",
                )
            }
            if (block.type == BlockTypes.COLUMNS) {
                val columnCount = activeChildren[block.id].orEmpty().count { child -> child.type == BlockTypes.COLUMN }
                if (columnCount !in ColumnBlockContent.MIN_COLUMNS..ColumnBlockContent.MAX_COLUMNS) {
                    issues += NoteValidationIssue(
                        NoteValidationCodes.INVALID_COLUMNS_COUNT,
                        block.id,
                        message = "多栏容器必须包含 ${ColumnBlockContent.MIN_COLUMNS} 到 ${ColumnBlockContent.MAX_COLUMNS} 个活动 column，当前为 $columnCount 个",
                    )
                }
                if (hasColumnAncestor(block, blocksById)) {
                    issues += NoteValidationIssue(
                        NoteValidationCodes.NESTED_COLUMNS_FORBIDDEN,
                        block.id,
                        message = "多栏容器不允许嵌套在另一个多栏容器内部",
                    )
                }
            }
            if (block.type in STRICT_LEAF_BLOCK_TYPES && activeChildren[block.id].orEmpty().isNotEmpty()) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.LEAF_BLOCK_HAS_CHILDREN,
                    block.id,
                    message = "${block.type} 是叶子 Block，不能拥有子 Block",
                )
            }
            val table = block.content as? BaseTableBlockContent
            if (table != null) {
                issues += BaseTableValidator.validate(table).map { tableIssue ->
                    NoteValidationIssue(
                        code = "base_table_${tableIssue.code}",
                        blockId = block.id,
                        message = tableIssue.message,
                    )
                }
            }
        }

        val defaultTabId = note.defaultTabId
        if (defaultTabId != null) {
            val defaultTab = blocksById[defaultTabId]
            if (defaultTab == null || defaultTab.deleted || defaultTab.type != BlockTypes.TAB) {
                issues += NoteValidationIssue(
                    NoteValidationCodes.INVALID_DEFAULT_TAB,
                    defaultTabId,
                    message = "默认页签必须指向活动 tab Block",
                )
            }
        }
        return issues
    }

    /**
     * 沿父边检测 Block 树中的直接和间接循环。
     *
     * @param blocks 按快照顺序排列的 Block。
     * @param blocksById 用于解析父节点的 Block 映射。
     * @return 每个参与循环的 Block 对应一个稳定问题。
     */
    private fun findParentCycles(
        blocks: List<Block>,
        blocksById: Map<BlockId, Block>,
    ): List<NoteValidationIssue> {
        val cyclicIds = mutableSetOf<BlockId>()

        blocks.forEach { origin ->
            val path = mutableListOf<BlockId>()
            val pathIndexes = mutableMapOf<BlockId, Int>()
            var current: Block? = origin

            // 父边每个节点最多只有一条；记录本次路径即可精确找出环成员，不把指向环的前缀误报为环。
            while (current != null) {
                val repeatedAt = pathIndexes[current.id]
                if (repeatedAt != null) {
                    cyclicIds += path.subList(repeatedAt, path.size)
                    break
                }
                pathIndexes[current.id] = path.size
                path += current.id
                current = current.parentId?.let(blocksById::get)
            }
        }

        return blocks
            .filter { block -> block.id in cyclicIds }
            .map { block ->
                NoteValidationIssue(
                    code = NoteValidationCodes.PARENT_CYCLE,
                    blockId = block.id,
                    message = "Block ${block.id.value} 位于父子循环中",
                )
            }
    }

    /**
     * 检测同一父节点下会导致非确定性显示顺序的活动 Block 重复 orderKey。
     *
     * tombstone 保留删除前的排序键用于历史解释，但不会参与活动树渲染；后续活动 Block
     * 可以复用该位置，因此不能把 tombstone 与活动 Block 的键相同判定为结构损坏。
     *
     * @param blocks 待检查的全部 Block。
     * @return 对每个重复排序键中的 Block 生成的问题列表。
     */
    private fun findDuplicateSiblingOrders(blocks: List<Block>): List<NoteValidationIssue> =
        blocks
            .filterNot(Block::deleted)
            .groupBy { block -> block.parentId to block.orderKey }
            .values
            .filter { siblings -> siblings.size > 1 }
            .flatten()
            .map { block ->
                NoteValidationIssue(
                    code = NoteValidationCodes.DUPLICATE_SIBLING_ORDER,
                    blockId = block.id,
                    message = "Block ${block.id.value} 与同级 Block 使用了重复 orderKey ${block.orderKey}",
                )
            }

    /**
     * 校验 InlineRun 的加注引用与 Annotation 的孤立状态一致。
     *
     * @param note 待检查的笔记。
     * @return 缺失引用和孤立状态不一致的问题列表。
     */
    private fun validateAnnotations(note: Note): List<NoteValidationIssue> {
        val references = collectAnnotationReferences(note.blocks)
        val issues = mutableListOf<NoteValidationIssue>()

        references.forEach { reference ->
            if (reference.annotationId !in note.annotations) {
                issues += NoteValidationIssue(
                    code = NoteValidationCodes.MISSING_ANNOTATION,
                    blockId = reference.blockId,
                    annotationId = reference.annotationId,
                    message = "Block ${reference.blockId.value} 引用了不存在的加注 ${reference.annotationId.value}",
                )
            }
        }

        val referencedIds = references.mapTo(mutableSetOf(), AnnotationReference::annotationId)
        note.annotations.values.forEach { annotation ->
            when {
                annotation.id in referencedIds && annotation.orphaned -> {
                    issues += NoteValidationIssue(
                        code = NoteValidationCodes.REFERENCED_ANNOTATION_ORPHANED,
                        annotationId = annotation.id,
                        message = "加注 ${annotation.id.value} 仍有正文锚点，不能标记为孤立",
                    )
                }

                annotation.id !in referencedIds && !annotation.orphaned -> {
                    issues += NoteValidationIssue(
                        code = NoteValidationCodes.UNREFERENCED_ANNOTATION_ACTIVE,
                        annotationId = annotation.id,
                        message = "加注 ${annotation.id.value} 已无正文锚点，应进入待清理状态",
                    )
                }
            }
        }
        return issues
    }

    /**
     * 从所有支持 RichText 的 Block 内容中收集加注引用。
     *
     * @param blocks 笔记中的全部 Block。
     * @return 保留 Block 来源的加注引用列表。
     */
    private fun collectAnnotationReferences(blocks: List<Block>): List<AnnotationReference> =
        blocks.flatMap { block ->
            val richTexts = when (val content = block.content) {
                is RichTextBlockContent -> listOf(content.richText)
                is HeadingBlockContent -> listOf(content.richText)
                is TodoBlockContent -> listOf(content.richText)
                is AttachmentBlockContent -> listOf(content.caption)
                is TabBlockContent -> listOf(content.title)
                is CalloutBlockContent -> listOf(content.title)
                is DiagramBlockContent -> listOf(content.caption)
                is MathBlockContent -> listOf(content.caption)
                is BaseTableBlockContent -> buildList {
                    add(content.title)
                    addAll(content.columns.map(BaseTableColumn::name))
                    addAll(
                        content.rows.flatMap { row ->
                            row.cells.values.mapNotNull { cell -> (cell as? BaseTableTextCell)?.richText }
                        },
                    )
                }
                is CodeBlockContent,
                is CodeDiffBlockContent,
                ColumnsBlockContent,
                is ColumnBlockContent,
                is DatabaseBlockContent,
                DividerBlockContent,
                is NoteReferenceBlockContent,
                TabsBlockContent,
                is UnknownBlockContent,
                -> emptyList()
            }
            richTexts
                .flatMap(RichText::runs)
                .flatMap { run -> run.annotationIds }
                .distinct()
                .map { annotationId -> AnnotationReference(block.id, annotationId) }
        }

    /**
     * 检查目标 Block 向上沿父链是否存在多栏容器祖先，防止嵌套多栏导致极窄排版。
     *
     * @param block 待检查 Block。
     * @param blocksById 笔记全部 Block 索引。
     * @return 祖先链包含 `columns` 或 `column` 时返回 `true`。
     */
    private fun hasColumnAncestor(
        block: Block,
        blocksById: Map<BlockId, Block>,
    ): Boolean {
        val visited = hashSetOf(block.id)
        var cursor = block.parentId?.let(blocksById::get)
        while (cursor != null && visited.add(cursor.id)) {
            if (cursor.type == BlockTypes.COLUMNS || cursor.type == BlockTypes.COLUMN) {
                return true
            }
            cursor = cursor.parentId?.let(blocksById::get)
        }
        return false
    }

    /**
     * 保存加注引用及其来源 Block，便于生成可定位的校验问题。
     */
    private data class AnnotationReference(
        /** 引用所在的 Block。 */
        val blockId: BlockId,
        /** 被引用的加注。 */
        val annotationId: AnnotationId,
    )

    /** Callout 容器禁止直接嵌套的重型容器或页签块类型集合。 */
    private val FORBIDDEN_CALLOUT_CHILD_TYPES: Set<String> = setOf(
        BlockTypes.CALLOUT,
        BlockTypes.TABS,
        BlockTypes.TAB,
        BlockTypes.COLUMNS,
        BlockTypes.COLUMN,
        BlockTypes.DATABASE,
    )

    /** 严格禁止挂载活动子节点的叶子块类型集合。 */
    private val STRICT_LEAF_BLOCK_TYPES: Set<String> = setOf(
        BlockTypes.BASE_TABLE,
        BlockTypes.DATABASE,
        BlockTypes.DIAGRAM,
        BlockTypes.MATH,
        BlockTypes.CODE_DIFF,
    )
}

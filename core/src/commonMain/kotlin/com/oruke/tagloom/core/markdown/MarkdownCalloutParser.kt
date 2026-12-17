package com.oruke.tagloom.core.markdown

import com.oruke.tagloom.core.model.AnnotationId
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones

/**
 * 封装 Markdown Callout 块解析结果（容器 Block、子 Block 列表、后续行索引及分配后的序号）。
 */
internal data class ParsedMarkdownCallout(
    /** 解析出的 Callout 容器及其全部直接/嵌套子 Block（容器位于首位）。 */
    val blocks: List<Block>,
    /** Callout 结束后的下一个物理行索引。 */
    val nextLineIndex: Int,
    /** 本次解析消耗掉的 Block 序号数量（用于推进外层 ID 分配器）。 */
    val consumedBlockCount: Int,
    /** 解析子块过程中产生的非阻断警告。 */
    val warnings: List<String>,
)

/**
 * 负责解析 GitHub / Obsidian 风格的 `> [!info|tip|warning|danger]` Callout 提示卡片容器语法。
 */
internal object MarkdownCalloutParser {
    /** 匹配 Callout 首行标记，例如 `> [!tip] 提示标题`。 */
    private val CALLOUT_HEADER: Regex = Regex("^>\\s*\\[!([A-Za-z0-9_-]+)]\\s*(.*)$")

    /** 匹配 Callout 后续引用行，提取 `>` 之后的内层正文。 */
    private val QUOTE_PREFIX: Regex = Regex("^>\\s?(.*)$")

    /**
     * 判断给定物理行是否为 Callout 提示卡片首行。
     *
     * @param line 待检测物理行。
     * @return 符合 `> [!tone]` 格式时返回 `true`。
     */
    fun startsCallout(line: String): Boolean = CALLOUT_HEADER.matches(line)

    /**
     * 从 [startIndex] 开始解析完整的 Callout 容器块及内部嵌套子块。
     *
     * @param lines Markdown 全文物理行列表。
     * @param startIndex Callout 起始行索引。
     * @param startBlockIndex 外层当前已分配的 Block 序号起点。
     * @param orderKey 外层为 Callout 容器分配的同级排序键。
     * @param options 当前导入选项（复用 ID 工厂与时间戳）。
     * @param definitions 文档内可引用的行内加注定义映射。
     * @return 若首行不匹配 Callout 返回 `null`，否则返回完整容器与子块解析结果。
     */
    fun parse(
        lines: List<String>,
        startIndex: Int,
        startBlockIndex: Int,
        orderKey: String,
        options: MarkdownImportOptions,
        definitions: Map<AnnotationId, String>,
    ): ParsedMarkdownCallout? {
        val headerMatch = CALLOUT_HEADER.matchEntire(lines[startIndex]) ?: return null
        val tone = CalloutTones.normalizeOrDefault(headerMatch.groupValues[1])
        val warnings = mutableListOf<String>()
        val titleRichText = MarkdownInlineCodec.parse(
            text = headerMatch.groupValues[2].trim(),
            definitions = definitions,
            warnings = warnings,
        )

        var lineIndex = startIndex + 1
        val innerLines = mutableListOf<String>()
        while (lineIndex < lines.size) {
            val quoteMatch = QUOTE_PREFIX.matchEntire(lines[lineIndex]) ?: break
            innerLines += quoteMatch.groupValues[1]
            lineIndex += 1
        }

        val calloutId: BlockId = options.blockIdFactory(startBlockIndex)
        val calloutBlock = Block(
            id = calloutId,
            type = BlockTypes.CALLOUT,
            orderKey = orderKey,
            content = CalloutBlockContent(tone = tone, title = titleRichText),
        )

        val innerMarkdown = innerLines.joinToString("\n").trim()
        if (innerMarkdown.isEmpty()) {
            return ParsedMarkdownCallout(
                blocks = listOf(calloutBlock),
                nextLineIndex = lineIndex,
                consumedBlockCount = 1,
                warnings = warnings,
            )
        }

        var nextAllocated = startBlockIndex + 1
        val childOptions = MarkdownImportOptions(
            defaultTitle = options.defaultTitle,
            firstHeadingAsTitle = false,
            importedAt = options.importedAt,
            blockIdFactory = { offset ->
                val id = options.blockIdFactory(startBlockIndex + 1 + offset)
                if (startBlockIndex + 2 + offset > nextAllocated) {
                    nextAllocated = startBlockIndex + 2 + offset
                }
                id
            },
            tableIdFactory = options.tableIdFactory,
        )
        val innerResult = MarkdownImporter.import(innerMarkdown, childOptions)
        warnings += innerResult.warnings

        // Callout 领域校验禁止直接嵌套 callout；若内层 Markdown 嵌套写出 `[!tone]`，将其降级为普通引用并把其子块提升到外层 Callout。
        val nestedCalloutIds = innerResult.note.blocks
            .filter { it.type == BlockTypes.CALLOUT }
            .mapTo(hashSetOf(), Block::id)
        val childBlocks = innerResult.note.blocks.mapIndexed { idx, child ->
            val sanitized = if (child.content is CalloutBlockContent) {
                child.copy(
                    type = BlockTypes.QUOTE,
                    content = com.oruke.tagloom.core.model.RichTextBlockContent(child.content.title),
                )
            } else {
                child
            }
            val resolvedParent = when {
                sanitized.parentId == null -> calloutId
                sanitized.parentId in nestedCalloutIds -> calloutId
                else -> sanitized.parentId
            }
            sanitized.copy(
                parentId = resolvedParent,
                orderKey = if (resolvedParent == calloutId) idx.toString().padStart(10, '0') else sanitized.orderKey,
            )
        }

        return ParsedMarkdownCallout(
            blocks = listOf(calloutBlock) + childBlocks,
            nextLineIndex = lineIndex,
            consumedBlockCount = (nextAllocated - startBlockIndex).coerceAtLeast(1 + childBlocks.size),
            warnings = warnings,
        )
    }
}

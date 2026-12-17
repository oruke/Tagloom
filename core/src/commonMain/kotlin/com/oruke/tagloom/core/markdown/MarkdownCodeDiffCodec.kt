package com.oruke.tagloom.core.markdown

import com.oruke.tagloom.core.diff.CodeDiffEngine
import com.oruke.tagloom.core.diff.CodeDiffLineKind
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.MathBlockContent

/**
 * 封装从 Markdown `diff` 围栏解析出的改前/改后文本及可选文件标签。
 */
internal data class ParsedUnifiedDiff(
    /** 修改前代码文本。 */
    val before: String,
    /** 修改后代码文本。 */
    val after: String,
    /** 可选改前侧标签（来自 `--- ` 头部）。 */
    val beforeLabel: String?,
    /** 可选改后侧标签（来自 `+++ ` 头部）。 */
    val afterLabel: String?,
)

/**
 * 封装 Markdown 块级 `$$...$$` 数学公式的解析结果。
 */
internal data class ParsedDisplayMath(
    /** 已解析的 `math` Block。 */
    val block: Block,
    /** 下一个待处理的物理行索引。 */
    val nextLineIndex: Int,
    /** 未闭合围栏等非阻断警告。 */
    val warnings: List<String>,
)

/**
 * 负责 `code-diff` 与标准 Unified Diff 围栏互转，以及块级 `$$...$$` 数学公式解析。
 */
internal object MarkdownCodeDiffCodec {
    /**
     * 将 `diff` 代码围栏文本拆解为结构化 `before` / `after` 与可选双侧标签。
     *
     * 兼容带或不带 `---`/`+++` 文件头及 `@@ ... @@` hunk 头的常见 diff 片段。
     *
     * @param raw `diff` 围栏内部原文。
     * @return 解析后的双侧文本与标签。
     */
    fun parseUnifiedDiff(raw: String): ParsedUnifiedDiff {
        val lines = if (raw.isEmpty()) emptyList() else raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val beforeLines = mutableListOf<String>()
        val afterLines = mutableListOf<String>()
        var beforeLabel: String? = null
        var afterLabel: String? = null

        lines.forEach { line ->
            when {
                line.startsWith("--- ") && beforeLines.isEmpty() && afterLines.isEmpty() && beforeLabel == null -> {
                    beforeLabel = line.removePrefix("--- ").trim().ifBlank { null }
                }

                line.startsWith("+++ ") && beforeLines.isEmpty() && afterLines.isEmpty() && afterLabel == null -> {
                    afterLabel = line.removePrefix("+++ ").trim().ifBlank { null }
                }

                line.startsWith("@@") && line.indexOf("@@", startIndex = 2) >= 2 -> Unit
                line == "\\ No newline at end of file" -> Unit
                line.startsWith("-") -> beforeLines += line.substring(1)
                line.startsWith("+") -> afterLines += line.substring(1)
                line.startsWith(" ") -> {
                    val content = line.substring(1)
                    beforeLines += content
                    afterLines += content
                }

                else -> {
                    beforeLines += line
                    afterLines += line
                }
            }
        }
        return ParsedUnifiedDiff(
            before = beforeLines.joinToString("\n"),
            after = afterLines.joinToString("\n"),
            beforeLabel = beforeLabel,
            afterLabel = afterLabel,
        )
    }

    /**
     * 将结构化 [CodeDiffBlockContent] 导出为标准 Unified Diff 文本（不含外层围栏）。
     *
     * @param content 结构化代码对比载荷。
     * @return 带 `-`/`+`/` ` 前缀的 Unified Diff 文本。
     */
    fun exportUnifiedDiff(content: CodeDiffBlockContent): String {
        val diff = CodeDiffEngine.compute(content.before, content.after)
        val lines = mutableListOf<String>()
        content.beforeLabel?.takeIf(String::isNotBlank)?.let { label -> lines += "--- $label" }
        content.afterLabel?.takeIf(String::isNotBlank)?.let { label -> lines += "+++ $label" }
        diff.unifiedRows.forEach { row ->
            val prefix = when (row.kind) {
                CodeDiffLineKind.CONTEXT -> " "
                CodeDiffLineKind.REMOVED -> "-"
                CodeDiffLineKind.ADDED -> "+"
            }
            lines += prefix + row.text
        }
        return lines.joinToString("\n")
    }

    /**
     * 判断当前物理行是否启动了一个 `$$...$$` 块级数学公式。
     *
     * @param line 待检查 Markdown 物理行。
     * @return 以 `$$` 开头时返回 `true`。
     */
    fun startsDisplayMath(line: String): Boolean = line.trimStart().startsWith("$$")

    /**
     * 解析单行 `$$ expr $$` 或多行 `$$\nexpr\n$$` 块级数学公式。
     *
     * @param lines Markdown 全部物理行。
     * @param startIndex 当前起始行索引。
     * @param blockId 分配的 Block ID。
     * @param orderKey 稳定排序键。
     * @return 解析结果；当前行不以 `$$` 启动时返回 null。
     */
    fun parseDisplayMath(
        lines: List<String>,
        startIndex: Int,
        blockId: BlockId,
        orderKey: String,
    ): ParsedDisplayMath? {
        val trimmed = lines[startIndex].trim()
        if (!trimmed.startsWith("$$")) return null

        // 单行块级公式：`$$ E = mc^2 $$`
        if (trimmed.length >= 4 && trimmed.endsWith("$$")) {
            val expr = trimmed.removePrefix("$$").removeSuffix("$$").trim()
            return ParsedDisplayMath(
                block = Block(
                    id = blockId,
                    type = BlockTypes.MATH,
                    orderKey = orderKey,
                    content = MathBlockContent(expression = expr),
                ),
                nextLineIndex = startIndex + 1,
                warnings = emptyList(),
            )
        }

        val body = mutableListOf<String>()
        val firstRemainder = trimmed.removePrefix("$$").trim()
        if (firstRemainder.isNotEmpty()) body += firstRemainder
        var lineIndex = startIndex + 1
        var closed = false
        while (lineIndex < lines.size) {
            val current = lines[lineIndex]
            val currentTrimmed = current.trim()
            if (currentTrimmed.endsWith("$$")) {
                val beforeClose = currentTrimmed.removeSuffix("$$").trim()
                if (beforeClose.isNotEmpty()) body += beforeClose
                closed = true
                lineIndex += 1
                break
            }
            body += current
            lineIndex += 1
        }
        val warnings = if (closed) emptyList() else listOf("块级公式 $$ 缺少结束标记，已导入到文档末尾")
        return ParsedDisplayMath(
            block = Block(
                id = blockId,
                type = BlockTypes.MATH,
                orderKey = orderKey,
                content = MathBlockContent(expression = body.joinToString("\n").trim()),
            ),
            nextLineIndex = lineIndex,
            warnings = warnings,
        )
    }
}

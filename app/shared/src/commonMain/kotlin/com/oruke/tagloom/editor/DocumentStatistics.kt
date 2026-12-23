package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.BaseTableScalarCell
import com.oruke.tagloom.core.model.BaseTableTextCell
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.TodoBlockContent
import kotlin.math.ceil

/**
 * 封装单篇笔记的实时阅读与结构统计指标，供编辑器右下角轻状态胶囊与悬停明细展示。
 */
internal data class DocumentStatistics(
    /** 估算字/词数（中日韩字符按字计数，拉丁/数字按词计数）。 */
    val wordCount: Int,
    /** 非空白可见字符总数。 */
    val characterCount: Int,
    /** 活跃未删除内容块数量。 */
    val blockCount: Int,
    /** 待办项总数。 */
    val totalTodos: Int,
    /** 已完成待办项数量。 */
    val completedTodos: Int,
    /** 预计阅读时长（分钟，有内容时最少 1 分钟）。 */
    val estimatedReadMinutes: Int,
)

/**
 * 计算单篇笔记的字数、字符数、块数、待办进度与预计阅读时长（纯函数，无 UI 或平台依赖）。
 */
internal object DocumentStatisticsCalculator {
    /** 综合中英文阅读速度（字/分钟）。 */
    private const val WORDS_PER_MINUTE = 280.0

    /**
     * 从当前权威 [Note] 快照计算统计摘要。
     *
     * @param note 待统计笔记。
     * @return 结构化统计指标。
     */
    fun compute(note: Note): DocumentStatistics {
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        var words = countMixedWords(note.title)
        var chars = countVisibleChars(note.title)
        var totalTodos = 0
        var completedTodos = 0

        activeBlocks.forEach { block ->
            val text = extractBlockText(block)
            if (text.isNotEmpty()) {
                words += countMixedWords(text)
                chars += countVisibleChars(text)
            }
            val todo = block.content as? TodoBlockContent
            if (todo != null) {
                totalTodos += 1
                if (todo.checked) completedTodos += 1
            }
        }

        val minutes = if (words == 0) 0 else ceil(words / WORDS_PER_MINUTE).toInt().coerceAtLeast(1)
        return DocumentStatistics(
            wordCount = words,
            characterCount = chars,
            blockCount = activeBlocks.size,
            totalTodos = totalTodos,
            completedTodos = completedTodos,
            estimatedReadMinutes = minutes,
        )
    }

    /**
     * 提取单个内容块中面向阅读的文本内容。
     *
     * @param block 单个活跃 Block。
     * @return 聚合后的纯文本。
     */
    private fun extractBlockText(block: Block): String = when (val content = block.content) {
        is CodeBlockContent -> content.text
        is CalloutBlockContent -> content.title.plainText
        is DiagramBlockContent -> content.caption.plainText
        is MathBlockContent -> content.expression
        is CodeDiffBlockContent -> content.after
        is BaseTableBlockContent -> buildString {
            content.columns.filterNot { it.deleted }.forEach { col ->
                append(col.name.plainText)
                append(' ')
            }
            content.rows.filterNot { it.deleted }.forEach { row ->
                row.cells.values.forEach { cell ->
                    when (cell) {
                        is BaseTableTextCell -> append(cell.richText.plainText)
                        is BaseTableScalarCell -> append(cell.value)
                        else -> Unit
                    }
                    append(' ')
                }
            }
        }
        else -> block.editableRichText()?.plainText.orEmpty()
    }

    /**
     * 统计中英混排字/词数：每个 CJK 汉字/假名/谚文计 1，连续拉丁字母/数字序列计 1。
     *
     * @param text 待统计文本。
     * @return 混合字/词数。
     */
    internal fun countMixedWords(text: String): Int {
        var count = 0
        var inWord = false
        for (ch in text) {
            when {
                isCjkChar(ch) -> {
                    if (inWord) inWord = false
                    count += 1
                }
                ch.isLetterOrDigit() || ch == '_' || ch == '-' -> {
                    if (!inWord) {
                        count += 1
                        inWord = true
                    }
                }
                else -> inWord = false
            }
        }
        return count
    }

    /**
     * 统计非空白字符总数。
     *
     * @param text 待统计文本。
     * @return 非空白字符数。
     */
    private fun countVisibleChars(text: String): Int = text.count { !it.isWhitespace() }

    /**
     * 判断字符是否属于常见中日韩表意文字或假名/谚文区间。
     *
     * @param ch 目标字符。
     * @return 属于 CJK 字符时返回 `true`。
     */
    private fun isCjkChar(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF ||
            code in 0x3400..0x4DBF ||
            code in 0x3040..0x30FF ||
            code in 0xAC00..0xD7AF
    }
}

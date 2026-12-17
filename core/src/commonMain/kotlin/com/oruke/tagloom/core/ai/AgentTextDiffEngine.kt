package com.oruke.tagloom.core.ai

/**
 * 标识 IDEA 风格行级 Diff 中单行的变更类型。
 */
enum class DiffLineKind {
    /** 前后未变动的上下文行。 */
    CONTEXT,

    /** 整行删除（浅红底 + 左侧红色 `-` 槽）。 */
    REMOVED,

    /** 整行新增（浅绿底 + 左侧绿色 `+` 槽）。 */
    ADDED,

    /** 被修改行的旧版本（浅红底 + 变更词深红高亮）。 */
    MODIFIED_OLD,

    /** 被修改行的新版本（浅绿底 + 变更词深绿高亮）。 */
    MODIFIED_NEW,
}

/**
 * 描述单行 Diff 文本中的单个词级/片段渲染单元。
 */
data class DiffInlineSpan(
    /** 片段文本内容。 */
    val text: String,
    /** 是否为行内实际增删变化的重点高亮片段。 */
    val emphasized: Boolean,
)

/**
 * 描述 IDEA 风格统一 Diff 视图中的单行记录（含双侧行号与词级高亮片段）。
 */
data class DiffLine(
    /** 行级变更类型。 */
    val kind: DiffLineKind,
    /** 旧版本 1-based 行号；新增行时为空。 */
    val oldLineNumber: Int?,
    /** 新版本 1-based 行号；删除行时为空。 */
    val newLineNumber: Int?,
    /** 行内词级高亮分段列表。 */
    val spans: List<DiffInlineSpan>,
)

/**
 * 纯跨平台行级与行内词级 Diff 计算引擎（对标 IntelliJ IDEA Git Diff 高亮模型）。
 *
 * 采用确定性 LCS 算法：
 * 1. 先计算新旧文本的行级增/删/保持序列；
 * 2. 对相邻的删行块与增行块按顺序配对为 `MODIFIED_OLD` / `MODIFIED_NEW` 并进一步执行词级（中文单字 + 英文标识符 + 空白/标点）LCS，
 *    让局部修改行精确高亮被改动的词句而非整行一片涂红涂绿；
 * 3. 对极端超长文本自动降级保护，避免在 UI 线程产生平方级耗时。
 */
object AgentTextDiffEngine {
    /** 启用完整行级 LCS 的最大行乘积预算，超出时回退紧凑整块对比。 */
    private const val MAX_LINE_DP_CELLS: Int = 160_000

    /** 启用行内词级 LCS 的单行最大词元数上限。 */
    private const val MAX_INLINE_TOKENS: Int = 240

    /**
     * 计算旧文本与新文本的统一行级 + 词级 Diff 行序列。
     *
     * @param oldText 修改前文本（为空表示纯新增）。
     * @param newText 修改后文本（为空表示纯删除）。
     * @return 按展示顺序排列的 [DiffLine] 列表。
     */
    fun computeLineDiff(oldText: String, newText: String): List<DiffLine> {
        val oldNormalized = oldText.replace("\r\n", "\n")
        val newNormalized = newText.replace("\r\n", "\n")
        if (oldNormalized.isEmpty() && newNormalized.isEmpty()) return emptyList()
        val oldLines = if (oldNormalized.isEmpty()) emptyList() else oldNormalized.split('\n')
        val newLines = if (newNormalized.isEmpty()) emptyList() else newNormalized.split('\n')

        if (oldLines.isEmpty()) {
            return newLines.mapIndexed { idx, line ->
                DiffLine(
                    kind = DiffLineKind.ADDED,
                    oldLineNumber = null,
                    newLineNumber = idx + 1,
                    spans = listOf(DiffInlineSpan(line, emphasized = false)),
                )
            }
        }
        if (newLines.isEmpty()) {
            return oldLines.mapIndexed { idx, line ->
                DiffLine(
                    kind = DiffLineKind.REMOVED,
                    oldLineNumber = idx + 1,
                    newLineNumber = null,
                    spans = listOf(DiffInlineSpan(line, emphasized = false)),
                )
            }
        }

        val rawOps = if (oldLines.size.toLong() * newLines.size.toLong() <= MAX_LINE_DP_CELLS) {
            computeLineLcsOps(oldLines, newLines)
        } else {
            buildFallbackBlockOps(oldLines, newLines)
        }
        return pairModifiedRunsWithInlineHighlights(rawOps)
    }

    /**
     * 计算两行文本的词级 Diff 高亮片段对（旧行片段列表 + 新行片段列表）。
     *
     * @param oldLine 旧文本单行。
     * @param newLine 新文本单行。
     * @return `Pair(oldSpans, newSpans)`，相邻同类片段已合并。
     */
    fun computeInlineWordSpans(
        oldLine: String,
        newLine: String,
    ): Pair<List<DiffInlineSpan>, List<DiffInlineSpan>> {
        if (oldLine == newLine) {
            val same = listOf(DiffInlineSpan(oldLine, emphasized = false))
            return same to same
        }
        val oldTokens = tokenizeForInlineDiff(oldLine)
        val newTokens = tokenizeForInlineDiff(newLine)
        if (oldTokens.size > MAX_INLINE_TOKENS || newTokens.size > MAX_INLINE_TOKENS) {
            return listOf(DiffInlineSpan(oldLine, emphasized = true)) to listOf(DiffInlineSpan(newLine, emphasized = true))
        }

        val m = oldTokens.size
        val n = newTokens.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldTokens[i] == newTokens[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val oldSpans = mutableListOf<DiffInlineSpan>()
        val newSpans = mutableListOf<DiffInlineSpan>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldTokens[i] == newTokens[j] -> {
                    appendMergedSpan(oldSpans, oldTokens[i], emphasized = false)
                    appendMergedSpan(newSpans, newTokens[j], emphasized = false)
                    i += 1
                    j += 1
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    appendMergedSpan(oldSpans, oldTokens[i], emphasized = true)
                    i += 1
                }
                else -> {
                    appendMergedSpan(newSpans, newTokens[j], emphasized = true)
                    j += 1
                }
            }
        }
        while (i < m) {
            appendMergedSpan(oldSpans, oldTokens[i], emphasized = true)
            i += 1
        }
        while (j < n) {
            appendMergedSpan(newSpans, newTokens[j], emphasized = true)
            j += 1
        }
        return oldSpans to newSpans
    }

    /** 内部行级编辑操作类型。 */
    private enum class RawOpKind { KEEP, DELETE, INSERT }

    /** 内部单行操作记录。 */
    private data class RawLineOp(
        val kind: RawOpKind,
        val text: String,
        val oldLineNum: Int?,
        val newLineNum: Int?,
    )

    /** 基于经典动态规划 LCS 生成行级操作序列。 */
    private fun computeLineLcsOps(oldLines: List<String>, newLines: List<String>): List<RawLineOp> {
        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val out = mutableListOf<RawLineOp>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    out += RawLineOp(RawOpKind.KEEP, oldLines[i], i + 1, j + 1)
                    i += 1
                    j += 1
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out += RawLineOp(RawOpKind.DELETE, oldLines[i], i + 1, null)
                    i += 1
                }
                else -> {
                    out += RawLineOp(RawOpKind.INSERT, newLines[j], null, j + 1)
                    j += 1
                }
            }
        }
        while (i < m) {
            out += RawLineOp(RawOpKind.DELETE, oldLines[i], i + 1, null)
            i += 1
        }
        while (j < n) {
            out += RawLineOp(RawOpKind.INSERT, newLines[j], null, j + 1)
            j += 1
        }
        return out
    }

    /** 超长文本降级：裁剪共同前后缀后将中间差异按整块删增输出，确保线性耗时。 */
    private fun buildFallbackBlockOps(oldLines: List<String>, newLines: List<String>): List<RawLineOp> {
        var prefix = 0
        val minSize = minOf(oldLines.size, newLines.size)
        while (prefix < minSize && oldLines[prefix] == newLines[prefix]) {
            prefix += 1
        }
        var suffix = 0
        while (suffix < minSize - prefix &&
            oldLines[oldLines.lastIndex - suffix] == newLines[newLines.lastIndex - suffix]
        ) {
            suffix += 1
        }
        val out = mutableListOf<RawLineOp>()
        for (idx in 0 until prefix) {
            out += RawLineOp(RawOpKind.KEEP, oldLines[idx], idx + 1, idx + 1)
        }
        for (idx in prefix until (oldLines.size - suffix)) {
            out += RawLineOp(RawOpKind.DELETE, oldLines[idx], idx + 1, null)
        }
        for (idx in prefix until (newLines.size - suffix)) {
            out += RawLineOp(RawOpKind.INSERT, newLines[idx], null, idx + 1)
        }
        for (s in suffix downTo 1) {
            val oldIdx = oldLines.size - s
            val newIdx = newLines.size - s
            out += RawLineOp(RawOpKind.KEEP, oldLines[oldIdx], oldIdx + 1, newIdx + 1)
        }
        return out
    }

    /** 将紧邻的连续删除块与新增块配对执行行内词级高亮。 */
    private fun pairModifiedRunsWithInlineHighlights(ops: List<RawLineOp>): List<DiffLine> {
        val result = mutableListOf<DiffLine>()
        var idx = 0
        while (idx < ops.size) {
            val op = ops[idx]
            if (op.kind == RawOpKind.KEEP) {
                result += DiffLine(
                    kind = DiffLineKind.CONTEXT,
                    oldLineNumber = op.oldLineNum,
                    newLineNumber = op.newLineNum,
                    spans = listOf(DiffInlineSpan(op.text, emphasized = false)),
                )
                idx += 1
                continue
            }
            val deletes = mutableListOf<RawLineOp>()
            val inserts = mutableListOf<RawLineOp>()
            while (idx < ops.size && ops[idx].kind == RawOpKind.DELETE) {
                deletes += ops[idx]
                idx += 1
            }
            while (idx < ops.size && ops[idx].kind == RawOpKind.INSERT) {
                inserts += ops[idx]
                idx += 1
            }
            val paired = minOf(deletes.size, inserts.size)
            val oldPairedLines = mutableListOf<DiffLine>()
            val newPairedLines = mutableListOf<DiffLine>()
            for (k in 0 until paired) {
                val (oldSpans, newSpans) = computeInlineWordSpans(deletes[k].text, inserts[k].text)
                oldPairedLines += DiffLine(DiffLineKind.MODIFIED_OLD, deletes[k].oldLineNum, null, oldSpans)
                newPairedLines += DiffLine(DiffLineKind.MODIFIED_NEW, null, inserts[k].newLineNum, newSpans)
            }
            result += oldPairedLines
            for (k in paired until deletes.size) {
                result += DiffLine(
                    kind = DiffLineKind.REMOVED,
                    oldLineNumber = deletes[k].oldLineNum,
                    newLineNumber = null,
                    spans = listOf(DiffInlineSpan(deletes[k].text, emphasized = false)),
                )
            }
            result += newPairedLines
            for (k in paired until inserts.size) {
                result += DiffLine(
                    kind = DiffLineKind.ADDED,
                    oldLineNumber = null,
                    newLineNumber = inserts[k].newLineNum,
                    spans = listOf(DiffInlineSpan(inserts[k].text, emphasized = false)),
                )
            }
        }
        return result
    }

    /** 将单行按中文字、英文词/数字、连续空白与单符号切分，兼顾中英文精确词级高亮。 */
    private fun tokenizeForInlineDiff(line: String): List<String> {
        if (line.isEmpty()) return emptyList()
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch.isWhitespace() -> {
                    val start = i
                    while (i < line.length && line[i].isWhitespace()) i += 1
                    tokens += line.substring(start, i)
                }
                ch.isAsciiWordChar() -> {
                    val start = i
                    while (i < line.length && line[i].isAsciiWordChar()) i += 1
                    tokens += line.substring(start, i)
                }
                else -> {
                    tokens += ch.toString()
                    i += 1
                }
            }
        }
        return tokens
    }

    /** 判断字符是否为 ASCII 字母、数字或下划线/连字符。 */
    private fun Char.isAsciiWordChar(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '_' || this == '-'

    /** 合并相邻同高亮状态的文本片段，避免 Compose `AnnotatedString` 碎片化。 */
    private fun appendMergedSpan(
        target: MutableList<DiffInlineSpan>,
        text: String,
        emphasized: Boolean,
    ) {
        if (text.isEmpty()) return
        val last = target.lastOrNull()
        if (last != null && last.emphasized == emphasized) {
            target[target.lastIndex] = last.copy(text = last.text + text)
        } else {
            target += DiffInlineSpan(text = text, emphasized = emphasized)
        }
    }
}

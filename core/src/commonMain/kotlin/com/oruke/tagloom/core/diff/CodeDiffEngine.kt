package com.oruke.tagloom.core.diff

/**
 * 标识代码差异行在 Unified 视图中的变更类型。
 */
enum class CodeDiffLineKind {
    /** 改前与改后相同的上下文行。 */
    CONTEXT,

    /** 仅存在于改前文本的删除行。 */
    REMOVED,

    /** 仅存在于改后文本的新增行。 */
    ADDED,
}

/**
 * 表示行内发生增删变化的高亮字符区间（半开区间 `[start, endExclusive)`）。
 */
data class CodeDiffHighlightRange(
    /** 高亮起始字符索引（含）。 */
    val start: Int,
    /** 高亮结束字符索引（不含）。 */
    val endExclusive: Int,
)

/**
 * 表示 Unified 对比视图中的单行记录。
 */
data class CodeDiffUnifiedRow(
    /** 行变更类型。 */
    val kind: CodeDiffLineKind,
    /** 改前 1-based 行号；新增行时为空。 */
    val beforeLineNumber: Int?,
    /** 改后 1-based 行号；删除行时为空。 */
    val afterLineNumber: Int?,
    /** 当前行文本内容（不含前缀 `-`/`+`）。 */
    val text: String,
    /** 与配对修改行对比出的行内精准增删高亮区间。 */
    val highlights: List<CodeDiffHighlightRange> = emptyList(),
)

/**
 * 表示 Split 双栏视图中左右对齐的一行记录。
 */
data class CodeDiffSplitRow(
    /** 左侧（改前）行号；右侧纯新增补空时为空。 */
    val beforeLineNumber: Int?,
    /** 左侧（改前）行文本；补空时为空。 */
    val beforeText: String?,
    /** 左侧行类型；补空时为空。 */
    val beforeKind: CodeDiffLineKind?,
    /** 左侧行内删除高亮区间。 */
    val beforeHighlights: List<CodeDiffHighlightRange> = emptyList(),
    /** 右侧（改后）行号；左侧纯删除补空时为空。 */
    val afterLineNumber: Int?,
    /** 右侧（改后）行文本；补空时为空。 */
    val afterText: String?,
    /** 右侧行类型；补空时为空。 */
    val afterKind: CodeDiffLineKind?,
    /** 右侧行内新增高亮区间。 */
    val afterHighlights: List<CodeDiffHighlightRange> = emptyList(),
)

/**
 * 封装一次 `before` / `after` 文本计算得到的 Unified 与 Split 视图数据及变更统计。
 */
data class CodeDiffResult(
    /** Unified 单栏对比行列表。 */
    val unifiedRows: List<CodeDiffUnifiedRow>,
    /** Split 双栏左右对齐行列表。 */
    val splitRows: List<CodeDiffSplitRow>,
    /** 新增行数统计。 */
    val addedCount: Int,
    /** 删除行数统计。 */
    val removedCount: Int,
)

/**
 * 纯 KMP 代码差异引擎，负责从结构化 `before` / `after` 文本确定性地计算行级与行内差异。
 *
 * 为防止超大文件触发平方级内存开销，当两侧行数乘积超过阈值时退化为首尾公共前后缀收缩对比。
 */
object CodeDiffEngine {
    /**
     * 计算改前与改后文本的行级差异、行内变更区间及 Split 双栏对齐结果。
     *
     * @param before 修改前原文。
     * @param after 修改后目标文。
     * @return Unified 行、Split 行与增删统计。
     */
    fun compute(before: String, after: String): CodeDiffResult {
        val beforeLines = splitNormalizedLines(before)
        val afterLines = splitNormalizedLines(after)
        val rawOps = computeLineOps(beforeLines, afterLines)

        val unified = mutableListOf<CodeDiffUnifiedRow>()
        val split = mutableListOf<CodeDiffSplitRow>()
        var addedCount = 0
        var removedCount = 0

        var index = 0
        while (index < rawOps.size) {
            val op = rawOps[index]
            if (op.kind == CodeDiffLineKind.CONTEXT) {
                unified += CodeDiffUnifiedRow(
                    kind = CodeDiffLineKind.CONTEXT,
                    beforeLineNumber = op.beforeLineNumber,
                    afterLineNumber = op.afterLineNumber,
                    text = op.text,
                )
                split += CodeDiffSplitRow(
                    beforeLineNumber = op.beforeLineNumber,
                    beforeText = op.text,
                    beforeKind = CodeDiffLineKind.CONTEXT,
                    afterLineNumber = op.afterLineNumber,
                    afterText = op.text,
                    afterKind = CodeDiffLineKind.CONTEXT,
                )
                index += 1
                continue
            }

            // 将连续的删/增块归组，以便按位置配对生成行内字符高亮和 Split 双栏对齐。
            val removedGroup = mutableListOf<RawLineOp>()
            val addedGroup = mutableListOf<RawLineOp>()
            while (index < rawOps.size && rawOps[index].kind != CodeDiffLineKind.CONTEXT) {
                val current = rawOps[index]
                if (current.kind == CodeDiffLineKind.REMOVED) {
                    removedGroup += current
                    removedCount += 1
                } else {
                    addedGroup += current
                    addedCount += 1
                }
                index += 1
            }

            val pairCount = minOf(removedGroup.size, addedGroup.size)
            val removedHighlights = MutableList<List<CodeDiffHighlightRange>>(removedGroup.size) { emptyList() }
            val addedHighlights = MutableList<List<CodeDiffHighlightRange>>(addedGroup.size) { emptyList() }
            for (pair in 0 until pairCount) {
                val (beforeRanges, afterRanges) = computeInlineHighlights(
                    removedGroup[pair].text,
                    addedGroup[pair].text,
                )
                removedHighlights[pair] = beforeRanges
                addedHighlights[pair] = afterRanges
            }

            removedGroup.forEachIndexed { idx, removed ->
                unified += CodeDiffUnifiedRow(
                    kind = CodeDiffLineKind.REMOVED,
                    beforeLineNumber = removed.beforeLineNumber,
                    afterLineNumber = null,
                    text = removed.text,
                    highlights = removedHighlights[idx],
                )
            }
            addedGroup.forEachIndexed { idx, added ->
                unified += CodeDiffUnifiedRow(
                    kind = CodeDiffLineKind.ADDED,
                    beforeLineNumber = null,
                    afterLineNumber = added.afterLineNumber,
                    text = added.text,
                    highlights = addedHighlights[idx],
                )
            }

            val maxGroup = maxOf(removedGroup.size, addedGroup.size)
            for (row in 0 until maxGroup) {
                val rem = removedGroup.getOrNull(row)
                val add = addedGroup.getOrNull(row)
                split += CodeDiffSplitRow(
                    beforeLineNumber = rem?.beforeLineNumber,
                    beforeText = rem?.text,
                    beforeKind = rem?.kind,
                    beforeHighlights = removedHighlights.getOrElse(row) { emptyList() },
                    afterLineNumber = add?.afterLineNumber,
                    afterText = add?.text,
                    afterKind = add?.kind,
                    afterHighlights = addedHighlights.getOrElse(row) { emptyList() },
                )
            }
        }

        return CodeDiffResult(
            unifiedRows = unified,
            splitRows = split,
            addedCount = addedCount,
            removedCount = removedCount,
        )
    }

    /**
     * 将输入文本统一换行符并拆分为行列表；空字符串返回空列表避免多出伪空行。
     *
     * @param text 原始代码文本。
     * @return 规范化后的物理行列表。
     */
    private fun splitNormalizedLines(text: String): List<String> =
        if (text.isEmpty()) emptyList() else text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

    /**
     * 计算两段行列表的最长公共子序列操作序列。
     *
     * @param before 改前行列表。
     * @param after 改后行列表。
     * @return 按原文顺序排列的原始差异操作列表。
     */
    private fun computeLineOps(before: List<String>, after: List<String>): List<RawLineOp> {
        var prefix = 0
        val minLen = minOf(before.size, after.size)
        while (prefix < minLen && before[prefix] == after[prefix]) {
            prefix += 1
        }
        var suffix = 0
        while (
            suffix < (minLen - prefix) &&
            before[before.size - 1 - suffix] == after[after.size - 1 - suffix]
        ) {
            suffix += 1
        }

        val ops = mutableListOf<RawLineOp>()
        for (i in 0 until prefix) {
            ops += RawLineOp(CodeDiffLineKind.CONTEXT, i + 1, i + 1, before[i])
        }

        val midBefore = before.subList(prefix, before.size - suffix)
        val midAfter = after.subList(prefix, after.size - suffix)
        val m = midBefore.size
        val n = midAfter.size

        if (m.toLong() * n.toLong() > MAX_LCS_CELLS) {
            // 超大规模文本回退为整段删增，避免分配超大 DP 表导致 OOM。
            for (i in 0 until m) {
                ops += RawLineOp(CodeDiffLineKind.REMOVED, prefix + i + 1, null, midBefore[i])
            }
            for (j in 0 until n) {
                ops += RawLineOp(CodeDiffLineKind.ADDED, null, prefix + j + 1, midAfter[j])
            }
        } else {
            val dp = Array(m + 1) { IntArray(n + 1) }
            for (i in m - 1 downTo 0) {
                for (j in n - 1 downTo 0) {
                    dp[i][j] = if (midBefore[i] == midAfter[j]) {
                        dp[i + 1][j + 1] + 1
                    } else {
                        maxOf(dp[i + 1][j], dp[i][j + 1])
                    }
                }
            }
            var i = 0
            var j = 0
            while (i < m && j < n) {
                when {
                    midBefore[i] == midAfter[j] -> {
                        ops += RawLineOp(CodeDiffLineKind.CONTEXT, prefix + i + 1, prefix + j + 1, midBefore[i])
                        i += 1
                        j += 1
                    }

                    dp[i + 1][j] >= dp[i][j + 1] -> {
                        ops += RawLineOp(CodeDiffLineKind.REMOVED, prefix + i + 1, null, midBefore[i])
                        i += 1
                    }

                    else -> {
                        ops += RawLineOp(CodeDiffLineKind.ADDED, null, prefix + j + 1, midAfter[j])
                        j += 1
                    }
                }
            }
            while (i < m) {
                ops += RawLineOp(CodeDiffLineKind.REMOVED, prefix + i + 1, null, midBefore[i])
                i += 1
            }
            while (j < n) {
                ops += RawLineOp(CodeDiffLineKind.ADDED, null, prefix + j + 1, midAfter[j])
                j += 1
            }
        }

        val beforeTailStart = before.size - suffix
        val afterTailStart = after.size - suffix
        for (k in 0 until suffix) {
            ops += RawLineOp(
                kind = CodeDiffLineKind.CONTEXT,
                beforeLineNumber = beforeTailStart + k + 1,
                afterLineNumber = afterTailStart + k + 1,
                text = before[beforeTailStart + k],
            )
        }
        return ops
    }

    /**
     * 对配对的旧行与新行执行首尾公共前后缀收缩，返回行内高亮区间。
     *
     * @param before 改前行文本。
     * @param after 改后行文本。
     * @return `(旧行高亮区间, 新行高亮区间)`。
     */
    private fun computeInlineHighlights(
        before: String,
        after: String,
    ): Pair<List<CodeDiffHighlightRange>, List<CodeDiffHighlightRange>> {
        if (before == after) return emptyList<CodeDiffHighlightRange>() to emptyList()
        var prefix = 0
        val minLen = minOf(before.length, after.length)
        while (prefix < minLen && before[prefix] == after[prefix]) {
            prefix += 1
        }
        var suffix = 0
        while (
            suffix < (minLen - prefix) &&
            before[before.length - 1 - suffix] == after[after.length - 1 - suffix]
        ) {
            suffix += 1
        }
        val beforeEnd = before.length - suffix
        val afterEnd = after.length - suffix
        val beforeRange = if (beforeEnd > prefix) listOf(CodeDiffHighlightRange(prefix, beforeEnd)) else emptyList()
        val afterRange = if (afterEnd > prefix) listOf(CodeDiffHighlightRange(prefix, afterEnd)) else emptyList()
        return beforeRange to afterRange
    }

    /** 内部行差异单步操作。 */
    private data class RawLineOp(
        /** 变更类型。 */
        val kind: CodeDiffLineKind,
        /** 改前行号。 */
        val beforeLineNumber: Int?,
        /** 改后行号。 */
        val afterLineNumber: Int?,
        /** 行正文。 */
        val text: String,
    )

    /** 精确 LCS 动态规划允许的最大单元格数量（约 250k）。 */
    private const val MAX_LCS_CELLS: Long = 250_000L
}

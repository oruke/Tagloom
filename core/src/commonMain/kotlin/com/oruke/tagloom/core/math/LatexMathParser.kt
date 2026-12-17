package com.oruke.tagloom.core.math

/**
 * 纯 KMP LaTeX 数学表达式递归下降解析器与行内 Unicode 友好格式化器。
 *
 * 支持核心数学语法：`\frac`、`\sqrt`、上下标 `^`/`_`、大型运算符（`\sum`/`\int`/`\prod`/`\lim` 等）、
 * `\left...\right` 自动伸缩定界符、矩阵与分段对齐环境（`matrix`/`pmatrix`/`bmatrix`/`cases`/`aligned`）、
 * 上下装饰（`\hat`/`\bar`/`\overline`/`\underline`/`\vec`/`\tilde`/`\dot`）、
 * `\text`/`\mathbf`/`\mathbb` 及全套常用希腊字母与数理逻辑符号。
 */
object LatexMathParser {
    /**
     * 将 LaTeX 数学表达式解析为可排版的 [MathNode] AST。
     *
     * @param source 原始 LaTeX 公式源码（不含外层 `$` 或 `$$`）。
     * @return 解析结果；若表达式空白或存在未闭合大括号/环境则返回中文定位错误。
     */
    fun parse(source: String): MathParseResult {
        val trimmed = source.trim()
        if (trimmed.isEmpty()) {
            return MathParseResult(errorOffset = 0, errorMessage = "数学公式内容为空")
        }
        val state = ParserState(trimmed)
        return try {
            val node = state.parseSequence(stopAtBrace = false, stopAtRight = false, stopEnv = null)
            MathParseResult(root = node)
        } catch (ex: MathSyntaxError) {
            MathParseResult(errorOffset = ex.offset, errorMessage = ex.message)
        }
    }

    /**
     * 将简短行内 LaTeX 公式（如 `E = mc^2`、`\alpha + \beta \le \gamma`）轻量转为可读 Unicode 文本，
     * 供行内预览摘要与无障碍辅助文本复用（不修改原始 LaTeX 持久化源码）。
     *
     * @param latex 原始行内 LaTeX 公式。
     * @return 适合单行展示的 Unicode 数学文本。
     */
    fun formatInlineUnicode(latex: String): String {
        val parsed = parse(latex)
        val root = parsed.root ?: return latex
        return renderUnicode(root).ifBlank { latex }
    }

    /**
     * 将数学 AST 递归折叠为单行 Unicode 表达（用于行内紧凑摘要）。
     *
     * @param node 数学节点。
     * @return Unicode 文本。
     */
    private fun renderUnicode(node: MathNode): String = when (node) {
        is MathRow -> node.children.joinToString(separator = "", transform = ::renderUnicode)
        is MathSymbol -> when (node.kind) {
            MathSymbolKind.OPERATOR, MathSymbolKind.RELATION -> " ${node.text} "
            else -> node.text
        }
        is MathFraction -> "(${renderUnicode(node.numerator)})/(${renderUnicode(node.denominator)})"
        is MathSqrt -> {
            val idx = node.index?.let { toSuperscript(renderUnicode(it)) }.orEmpty()
            "${idx}√(${renderUnicode(node.radicand)})"
        }
        is MathScript -> buildString {
            append(renderUnicode(node.base))
            node.subscript?.let { sub ->
                val raw = renderUnicode(sub)
                append(toSubscript(raw) ?: "_($raw)")
            }
            node.superscript?.let { sup ->
                val raw = renderUnicode(sup)
                append(toSuperscript(raw) ?: "^($raw)")
            }
        }
        is MathBigOperator -> buildString {
            append(node.symbol)
            node.lower?.let { append("_(").append(renderUnicode(it)).append(')') }
            node.upper?.let { append("^(").append(renderUnicode(it)).append(')') }
        }
        is MathDelimited -> buildString {
            if (node.left != ".") append(node.left)
            append(renderUnicode(node.body))
            if (node.right != ".") append(node.right)
        }
        is MathMatrix -> node.rows.joinToString(separator = "; ") { row ->
            row.joinToString(separator = ", ", transform = ::renderUnicode)
        }
        is MathAccent -> renderUnicode(node.body)
        is MathSpace -> " "
    }.replace(Regex("\\s{2,}"), " ").trim()

    /** 将可映射字符转为 Unicode 上标；包含不可映射字符时返回 null。 */
    private fun toSuperscript(text: String): String? {
        if (text.isEmpty()) return null
        val mapped = text.map { ch -> SUPERSCRIPT_MAP[ch] ?: return null }
        return mapped.joinToString("")
    }

    /** 将可映射字符转为 Unicode 下标；包含不可映射字符时返回 null。 */
    private fun toSubscript(text: String): String? {
        if (text.isEmpty()) return null
        val mapped = text.map { ch -> SUBSCRIPT_MAP[ch] ?: return null }
        return mapped.joinToString("")
    }

    /** 内部递归下降解析状态机。 */
    private class ParserState(
        /** 完整源码字符串。 */
        private val input: String,
    ) {
        /** 当前字符下标。 */
        var pos: Int = 0

        /**
         * 解析连续数学项序列，直到触发指定的终止条件（`}`、`\right`、`\end{env}`、单元格分隔 `&` 或换行 `\\`）。
         *
         * @param stopAtBrace 遇到 `}` 时停止。
         * @param stopAtRight 遇到 `\right` 时停止。
         * @param stopEnv 矩阵环境名称；非空时在 `&`、`\\` 或 `\end{env}` 处停止。
         * @return 聚合后的 [MathNode]。
         */
        fun parseSequence(
            stopAtBrace: Boolean,
            stopAtRight: Boolean,
            stopEnv: String?,
        ): MathNode {
            val items = mutableListOf<MathNode>()
            while (pos < input.length) {
                skipWhitespace()
                if (pos >= input.length) break
                val ch = input[pos]
                if (ch == '}') {
                    if (stopAtBrace) break
                    throw MathSyntaxError(pos, "位置 ${pos + 1} 出现多余的闭合花括号 '}'")
                }
                if (stopEnv != null) {
                    if (ch == '&') break
                    if (input.startsWith("\\\\", pos)) break
                    if (input.startsWith("\\end{$stopEnv}", pos)) break
                }
                if (stopAtRight && input.startsWith("\\right", pos)) {
                    break
                }
                items += parseScriptedAtom()
            }
            return when (items.size) {
                0 -> MathRow(emptyList())
                1 -> items.first()
                else -> MathRow(items)
            }
        }

        /**
         * 解析带可选 `_` / `^` 上下标的单个原子表达式。
         *
         * @return 原子节点或带上下标的 [MathScript] / [MathBigOperator]。
         */
        private fun parseScriptedAtom(): MathNode {
            val base = parseAtom()
            var sub: MathNode? = null
            var sup: MathNode? = null

            while (pos < input.length) {
                skipWhitespace()
                if (pos >= input.length) break
                when (input[pos]) {
                    '_' -> {
                        pos += 1
                        sub = parseGroupOrSingleAtom()
                    }
                    '^' -> {
                        pos += 1
                        sup = parseGroupOrSingleAtom()
                    }
                    else -> break
                }
            }

            if (sub == null && sup == null) return base
            return if (base is MathBigOperator && base.lower == null && base.upper == null) {
                base.copy(lower = sub, upper = sup)
            } else {
                MathScript(base = base, subscript = sub, superscript = sup)
            }
        }

        /**
         * 解析单个原子表达式（分组、命令、数字、变量或标点运算符）。
         *
         * @return 解析出的数学原子节点。
         */
        private fun parseAtom(): MathNode {
            skipWhitespace()
            if (pos >= input.length) throw MathSyntaxError(pos, "表达式意外结束")
            return when (val ch = input[pos]) {
                '{' -> parseBraceGroup()
                '\\' -> parseCommand()
                in '0'..'9' -> parseNumber()
                in 'a'..'z', in 'A'..'Z' -> {
                    pos += 1
                    MathSymbol(ch.toString(), MathSymbolKind.VARIABLE)
                }
                '+', '-', '*' -> {
                    pos += 1
                    MathSymbol(if (ch == '-') "−" else ch.toString(), MathSymbolKind.OPERATOR)
                }
                '=', '<', '>' -> {
                    pos += 1
                    MathSymbol(ch.toString(), MathSymbolKind.RELATION)
                }
                '\'' -> {
                    pos += 1
                    MathSymbol("′", MathSymbolKind.PUNCTUATION)
                }
                else -> {
                    pos += 1
                    MathSymbol(ch.toString(), MathSymbolKind.PUNCTUATION)
                }
            }
        }

        /**
         * 解析一个花括号参数 `{...}`；若无花括号则解析单个原子（支持 `x^2` 或 `\frac 1 2`）。
         *
         * @return 参数节点。
         */
        private fun parseGroupOrSingleAtom(): MathNode {
            skipWhitespace()
            if (pos >= input.length) throw MathSyntaxError(pos, "命令缺少必要参数")
            return if (input[pos] == '{') parseBraceGroup() else parseAtom()
        }

        /**
         * 解析 `{ ... }` 花括号分组。
         *
         * @return 分组内数学节点。
         */
        private fun parseBraceGroup(): MathNode {
            val openPos = pos
            pos += 1 // 消耗 '{'
            val content = parseSequence(stopAtBrace = true, stopAtRight = false, stopEnv = null)
            if (pos >= input.length || input[pos] != '}') {
                throw MathSyntaxError(openPos, "位置 ${openPos + 1} 处的 '{' 缺少闭合 '}'")
            }
            pos += 1 // 消耗 '}'
            return content
        }

        /**
         * 解析连续数字常量（含小数点）。
         *
         * @return 数字节点。
         */
        private fun parseNumber(): MathNode {
            val start = pos
            while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) {
                pos += 1
            }
            return MathSymbol(input.substring(start, pos), MathSymbolKind.NUMBER)
        }

        /**
         * 解析以反斜杠开头的 LaTeX 命令或符号转义。
         *
         * @return 对应结构化数学节点。
         */
        private fun parseCommand(): MathNode {
            val cmdStart = pos
            pos += 1 // 消耗 '\'
            if (pos >= input.length) throw MathSyntaxError(cmdStart, "末尾存在孤立的反斜杠")

            // 单符号转义命令（如 `\,` `\;` `\{` `\}` `\%`）
            if (!input[pos].isLetter()) {
                val sym = input[pos]
                pos += 1
                return when (sym) {
                    ',' -> MathSpace(0.22f)
                    ';', ':' -> MathSpace(0.32f)
                    '!' -> MathSpace(-0.12f)
                    ' ' -> MathSpace(0.30f)
                    '{', '}', '%', '$', '&', '#', '_' -> MathSymbol(sym.toString(), MathSymbolKind.PUNCTUATION)
                    '|' -> MathSymbol("‖", MathSymbolKind.PUNCTUATION)
                    else -> MathSymbol(sym.toString(), MathSymbolKind.PUNCTUATION)
                }
            }

            val nameStart = pos
            while (pos < input.length && input[pos].isLetter()) {
                pos += 1
            }
            val name = input.substring(nameStart, pos)
            return when (name) {
                "frac", "dfrac", "tfrac" -> {
                    val num = parseGroupOrSingleAtom()
                    val den = parseGroupOrSingleAtom()
                    MathFraction(num, den)
                }
                "sqrt" -> {
                    skipWhitespace()
                    val indexNode = if (pos < input.length && input[pos] == '[') {
                        pos += 1
                        val bracketEnd = input.indexOf(']', pos)
                        if (bracketEnd < 0) throw MathSyntaxError(cmdStart, "\\sqrt 可选根指数缺少 ']'")
                        val rawIdx = input.substring(pos, bracketEnd)
                        pos = bracketEnd + 1
                        ParserState(rawIdx).parseSequence(stopAtBrace = false, stopAtRight = false, stopEnv = null)
                    } else {
                        null
                    }
                    MathSqrt(radicand = parseGroupOrSingleAtom(), index = indexNode)
                }
                "left" -> parseDelimited(cmdStart)
                "begin" -> parseEnvironment(cmdStart)
                "text", "mathrm", "operatorname" -> MathSymbol(readRawBracedText(cmdStart), MathSymbolKind.TEXT)
                "mathbf", "boldsymbol", "bm" -> MathSymbol(readRawBracedText(cmdStart), MathSymbolKind.BOLD)
                "mathbb" -> {
                    val raw = readRawBracedText(cmdStart)
                    val mapped = raw.map { ch -> BLACKBOARD_MAP[ch] ?: ch.toString() }.joinToString("")
                    MathSymbol(mapped, MathSymbolKind.BLACKBOARD)
                }
                "hat", "widehat" -> MathAccent(MathAccentKind.HAT, parseGroupOrSingleAtom())
                "bar", "overline" -> MathAccent(MathAccentKind.OVERLINE, parseGroupOrSingleAtom())
                "underline" -> MathAccent(MathAccentKind.UNDERLINE, parseGroupOrSingleAtom())
                "vec" -> MathAccent(MathAccentKind.VEC, parseGroupOrSingleAtom())
                "tilde", "widetilde" -> MathAccent(MathAccentKind.TILDE, parseGroupOrSingleAtom())
                "dot" -> MathAccent(MathAccentKind.DOT, parseGroupOrSingleAtom())
                "quad" -> MathSpace(0.9f)
                "qquad" -> MathSpace(1.6f)
                "limits", "nolimits", "displaystyle", "textstyle" -> MathSpace(0f)
                in BIG_SYMBOL_OPERATORS -> MathBigOperator(BIG_SYMBOL_OPERATORS.getValue(name), isWordOperator = false)
                in BIG_WORD_OPERATORS -> MathBigOperator(name, isWordOperator = true)
                in FUNCTION_NAMES -> MathSymbol(name, MathSymbolKind.TEXT)
                in GREEK_LETTERS -> MathSymbol(GREEK_LETTERS.getValue(name), MathSymbolKind.GREEK)
                in BINARY_OPERATORS -> MathSymbol(BINARY_OPERATORS.getValue(name), MathSymbolKind.OPERATOR)
                in RELATION_SYMBOLS -> MathSymbol(RELATION_SYMBOLS.getValue(name), MathSymbolKind.RELATION)
                in MISC_SYMBOLS -> MathSymbol(MISC_SYMBOLS.getValue(name), MathSymbolKind.PUNCTUATION)
                else -> MathSymbol("\\$name", MathSymbolKind.TEXT)
            }
        }

        /**
         * 解析 `\left <delim> ... \right <delim>` 伸缩定界符。
         *
         * @param startOffset `\left` 起始字符偏移。
         * @return [MathDelimited] 节点。
         */
        private fun parseDelimited(startOffset: Int): MathDelimited {
            val left = readDelimiter(startOffset)
            val body = parseSequence(stopAtBrace = false, stopAtRight = true, stopEnv = null)
            if (!input.startsWith("\\right", pos)) {
                throw MathSyntaxError(startOffset, "位置 ${startOffset + 1} 处的 \\left 缺少配对的 \\right")
            }
            pos += "\\right".length
            val right = readDelimiter(pos)
            return MathDelimited(left = left, right = right, body = body)
        }

        /**
         * 读取紧跟在 `\left` 或 `\right` 后的单个定界符。
         *
         * @param errorOffset 报错参考位置。
         * @return 标准化定界符字符串。
         */
        private fun readDelimiter(errorOffset: Int): String {
            skipWhitespace()
            if (pos >= input.length) throw MathSyntaxError(errorOffset, "定界符命令后缺少符号")
            return if (input[pos] == '\\') {
                pos += 1
                if (pos >= input.length) throw MathSyntaxError(errorOffset, "定界符转义不完整")
                if (!input[pos].isLetter()) {
                    val ch = input[pos]
                    pos += 1
                    if (ch == '|') "‖" else ch.toString()
                } else {
                    val start = pos
                    while (pos < input.length && input[pos].isLetter()) pos += 1
                    when (val token = input.substring(start, pos)) {
                        "langle" -> "⟨"
                        "rangle" -> "⟩"
                        "lfloor" -> "⌊"
                        "rfloor" -> "⌋"
                        "lceil" -> "⌈"
                        "rceil" -> "⌉"
                        "lbrace" -> "{"
                        "rbrace" -> "}"
                        "vert" -> "|"
                        "Vert" -> "‖"
                        else -> token
                    }
                }
            } else {
                val ch = input[pos]
                pos += 1
                ch.toString()
            }
        }

        /**
         * 解析 `\begin{env} ... \end{env}` 矩阵、分段函数与对齐环境。
         *
         * @param startOffset `\begin` 起始偏移。
         * @return [MathMatrix] 节点。
         */
        private fun parseEnvironment(startOffset: Int): MathMatrix {
            val envName = readRawBracedText(startOffset).trim()
            val rows = mutableListOf<List<MathNode>>()
            var currentRow = mutableListOf<MathNode>()

            while (pos < input.length) {
                skipWhitespace()
                if (input.startsWith("\\end{$envName}", pos)) {
                    pos += "\\end{$envName}".length
                    rows += currentRow
                    return MathMatrix(environment = envName, rows = rows)
                }
                val cell = parseSequence(stopAtBrace = false, stopAtRight = false, stopEnv = envName)
                currentRow += cell
                skipWhitespace()
                when {
                    pos < input.length && input[pos] == '&' -> pos += 1
                    input.startsWith("\\\\", pos) -> {
                        pos += 2
                        rows += currentRow
                        currentRow = mutableListOf()
                    }
                    input.startsWith("\\end{$envName}", pos) -> Unit
                    else -> throw MathSyntaxError(startOffset, "环境 \\begin{$envName} 缺少闭合 \\end{$envName}")
                }
            }
            throw MathSyntaxError(startOffset, "环境 \\begin{$envName} 未找到闭合 \\end{$envName}")
        }

        /**
         * 读取紧跟命令后的原始花括号文本（支持 `\text{hello}` 或 `\mathbb R`）。
         *
         * @param cmdOffset 命令起始偏移。
         * @return 去除外层花括号的原始文本。
         */
        private fun readRawBracedText(cmdOffset: Int): String {
            skipWhitespace()
            if (pos >= input.length) throw MathSyntaxError(cmdOffset, "命令缺少参数内容")
            if (input[pos] != '{') {
                val single = input[pos].toString()
                pos += 1
                return single
            }
            pos += 1
            val start = pos
            var depth = 1
            while (pos < input.length && depth > 0) {
                when (input[pos]) {
                    '{' -> depth += 1
                    '}' -> depth -= 1
                }
                if (depth > 0) pos += 1
            }
            if (depth != 0) throw MathSyntaxError(cmdOffset, "命令参数花括号未闭合")
            val text = input.substring(start, pos)
            pos += 1
            return text
        }

        /** 跳过空白字符。 */
        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) pos += 1
        }
    }

    /** 内部语法错误异常，仅在解析器边界内捕获转换。 */
    private class MathSyntaxError(
        /** 错误字符偏移。 */
        val offset: Int,
        /** 中文错误描述。 */
        override val message: String,
    ) : Exception(message)

    private val BIG_SYMBOL_OPERATORS: Map<String, String> = mapOf(
        "sum" to "∑",
        "prod" to "∏",
        "coprod" to "∐",
        "int" to "∫",
        "iint" to "∬",
        "iiint" to "∭",
        "oint" to "∮",
        "bigcup" to "⋃",
        "bigcap" to "⋂",
        "bigoplus" to "⨁",
        "bigotimes" to "⨂",
    )

    private val BIG_WORD_OPERATORS: Set<String> = setOf("lim", "limsup", "liminf", "max", "min", "sup", "inf", "argmax", "argmin")

    private val FUNCTION_NAMES: Set<String> = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan",
        "sinh", "cosh", "tanh", "log", "ln", "exp", "det", "dim", "gcd", "ker", "Pr", "mod",
    )

    private val GREEK_LETTERS: Map<String, String> = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ", "varepsilon" to "ε",
        "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
        "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "varpi" to "ϖ",
        "rho" to "ρ", "varrho" to "ϱ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ",
        "phi" to "ϕ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ",
        "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    )

    private val BINARY_OPERATORS: Map<String, String> = mapOf(
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓",
        "circ" to "∘", "oplus" to "⊕", "otimes" to "⊗", "cup" to "∪", "cap" to "∩",
        "wedge" to "∧", "vee" to "∨", "setminus" to "∖", "ast" to "∗",
    )

    private val RELATION_SYMBOLS: Map<String, String> = mapOf(
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠",
        "approx" to "≈", "equiv" to "≡", "sim" to "∼", "simeq" to "≃", "cong" to "≅", "propto" to "∝",
        "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆",
        "supset" to "⊃", "supseteq" to "⊇", "to" to "→", "rightarrow" to "→", "leftarrow" to "←",
        "leftrightarrow" to "↔", "Rightarrow" to "⇒", "Leftarrow" to "⇐", "Leftrightarrow" to "⇔",
        "iff" to "⟺", "implies" to "⟹", "mapsto" to "↦", "perp" to "⊥", "parallel" to "∥", "mid" to "∣",
    )

    private val MISC_SYMBOLS: Map<String, String> = mapOf(
        "infty" to "∞", "partial" to "∂", "nabla" to "∇", "forall" to "∀", "exists" to "∃",
        "neg" to "¬", "lnot" to "¬", "emptyset" to "∅", "varnothing" to "∅",
        "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱",
        "angle" to "∠", "triangle" to "△", "degree" to "°", "hbar" to "ℏ", "ell" to "ℓ",
        "Re" to "ℜ", "Im" to "ℑ", "aleph" to "ℵ", "prime" to "′",
    )

    private val BLACKBOARD_MAP: Map<Char, String> = mapOf(
        'C' to "ℂ", 'H' to "ℍ", 'N' to "ℕ", 'P' to "ℙ", 'Q' to "ℚ", 'R' to "ℝ", 'Z' to "ℤ", 'E' to "𝔼",
    )

    private val SUPERSCRIPT_MAP: Map<Char, String> = mapOf(
        '0' to "⁰", '1' to "¹", '2' to "²", '3' to "³", '4' to "⁴", '5' to "⁵", '6' to "⁶", '7' to "⁷",
        '8' to "⁸", '9' to "⁹", '+' to "⁺", '-' to "⁻", '−' to "⁻", '=' to "⁼", '(' to "⁽", ')' to "⁾",
        'n' to "ⁿ", 'i' to "ⁱ",
    )

    private val SUBSCRIPT_MAP: Map<Char, String> = mapOf(
        '0' to "₀", '1' to "₁", '2' to "₂", '3' to "₃", '4' to "₄", '5' to "₅", '6' to "₆", '7' to "₇",
        '8' to "₈", '9' to "₉", '+' to "₊", '-' to "₋", '−' to "₋", '=' to "₌", '(' to "₍", ')' to "₎",
        'a' to "ₐ", 'e' to "ₑ", 'i' to "ᵢ", 'j' to "ⱼ", 'k' to "ₖ", 'n' to "ₙ", 'x' to "ₓ",
    )
}

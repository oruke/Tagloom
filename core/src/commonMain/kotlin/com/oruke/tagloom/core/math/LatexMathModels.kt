package com.oruke.tagloom.core.math

/**
 * 封装一次 LaTeX 数学公式解析结果。
 */
data class MathParseResult(
    /** 解析成功的数学排版 AST 根节点；失败时为空。 */
    val root: MathNode? = null,
    /** 解析出错位置（0-based 字符偏移）；成功时为空。 */
    val errorOffset: Int? = null,
    /** 中文解析错误提示；成功时为空。 */
    val errorMessage: String? = null,
) {
    /** 当前公式是否成功解析。 */
    val isSuccess: Boolean get() = root != null && errorMessage == null
}

/**
 * 数学符号语义分类，用于决定斜体、粗体、黑板粗体与间距。
 */
enum class MathSymbolKind {
    /** 普通数学变量（默认斜体）。 */
    VARIABLE,

    /** 数字常量（正体）。 */
    NUMBER,

    /** 二元运算符（如 `+` `-` `×` `·`，左右加中等间距）。 */
    OPERATOR,

    /** 关系符号（如 `=` `≤` `≈` `∈` `→`，左右加较宽间距）。 */
    RELATION,

    /** 标点或括号（如 `,` `;` `(` `)`）。 */
    PUNCTUATION,

    /** 正体文本与函数名（如 `\text{...}`、`sin`、`log`）。 */
    TEXT,

    /** 粗体数学符号（如 `\mathbf{x}`）。 */
    BOLD,

    /** 黑板粗体（如 `\mathbb{R}`）。 */
    BLACKBOARD,

    /** 希腊字母符号。 */
    GREEK,
}

/**
 * 数学上标/下划线修饰符种类。
 */
enum class MathAccentKind {
    /** 尖帽 `\hat`。 */
    HAT,

    /** 上横线 `\bar` / `\overline`。 */
    OVERLINE,

    /** 下划线 `\underline`。 */
    UNDERLINE,

    /** 向量箭头 `\vec`。 */
    VEC,

    /** 波浪线 `\tilde`。 */
    TILDE,

    /** 上点 `\dot`。 */
    DOT,
}

/**
 * 定义 Tagloom 纯 KMP 数学公式排版抽象语法树。
 */
sealed interface MathNode

/**
 * 水平顺序排布的数学节点行。
 */
data class MathRow(
    /** 按阅读顺序排列的子节点列表。 */
    val children: List<MathNode>,
) : MathNode

/**
 * 单个符号、数字、变量或文本段。
 */
data class MathSymbol(
    /** 渲染用 Unicode 文本。 */
    val text: String,
    /** 符号语义类别。 */
    val kind: MathSymbolKind,
) : MathNode

/**
 * 上下分式 `\frac{numerator}{denominator}`。
 */
data class MathFraction(
    /** 分子节点。 */
    val numerator: MathNode,
    /** 分母节点。 */
    val denominator: MathNode,
) : MathNode

/**
 * 根号 `\sqrt[index]{radicand}`。
 */
data class MathSqrt(
    /** 被开方表达式。 */
    val radicand: MathNode,
    /** 可选根指数（如立方根的 `3`）。 */
    val index: MathNode? = null,
) : MathNode

/**
 * 上下标组合 `base_{sub}^{sup}`。
 */
data class MathScript(
    /** 基底表达式。 */
    val base: MathNode,
    /** 可选下标节点。 */
    val subscript: MathNode? = null,
    /** 可选上标节点。 */
    val superscript: MathNode? = null,
) : MathNode

/**
 * 带上下限的大运算符（如 `\sum_{i=1}^{n}`、`\int_0^\infty`、`\lim_{x\to 0}`）。
 */
data class MathBigOperator(
    /** 大运算符符号文本（如 `∑`、`∫`、`∏`、`lim`）。 */
    val symbol: String,
    /** 是否属于文字型极限算子（如 `lim` / `max` / `min`）。 */
    val isWordOperator: Boolean = false,
    /** 可选下限节点。 */
    val lower: MathNode? = null,
    /** 可选上限节点。 */
    val upper: MathNode? = null,
) : MathNode

/**
 * 自动伸缩定界符 `\left( body \right)`。
 */
data class MathDelimited(
    /** 左侧定界符（`.` 表示空）。 */
    val left: String,
    /** 右侧定界符（`.` 表示空）。 */
    val right: String,
    /** 内部表达式。 */
    val body: MathNode,
) : MathNode

/**
 * 矩阵、分段函数与多行对齐环境（`matrix`/`pmatrix`/`bmatrix`/`cases`/`aligned` 等）。
 */
data class MathMatrix(
    /** LaTeX 环境名称。 */
    val environment: String,
    /** 按行再按列组织的多维单元格矩阵。 */
    val rows: List<List<MathNode>>,
) : MathNode

/**
 * 装饰上标或下划线节点（如 `\hat{y}`、`\vec{v}`、`\overline{x}`）。
 */
data class MathAccent(
    /** 修饰类型。 */
    val accent: MathAccentKind,
    /** 被修饰表达式。 */
    val body: MathNode,
) : MathNode

/**
 * 显式水平空白间距节点（`\,` / `\;` / `\quad` / `\qquad`）。
 */
data class MathSpace(
    /** 相对字号的宽度比例（单位 `em`）。 */
    val emWidth: Float,
) : MathNode

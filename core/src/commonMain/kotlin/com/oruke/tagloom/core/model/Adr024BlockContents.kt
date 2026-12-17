package com.oruke.tagloom.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * 定义图表 Block 支持的渲染引擎标识常量。
 */
object DiagramEngines {
    /** Mermaid 图表语法（默认且当前唯一原生离线渲染引擎）。 */
    const val MERMAID: String = "mermaid"

    /** 当前客户端已知的图表引擎列表。 */
    val KNOWN: List<String> = listOf(MERMAID)

    /**
     * 判断给定引擎标识是否受当前客户端原生支持。
     *
     * @param engine 待检查引擎标识。
     * @return 受支持时返回 `true`。
     */
    fun isSupported(engine: String): Boolean = engine in KNOWN

    /**
     * 将外部输入归一化为合法引擎编码；空白时回退为 [MERMAID]。
     *
     * @param raw 原始引擎字符串。
     * @return 规范化后的小写引擎标识。
     */
    fun normalizeOrDefault(raw: String?): String = raw?.trim()?.lowercase()?.takeIf(String::isNotBlank) ?: MERMAID
}

/**
 * 定义 Block.attributes 中受协议约定的常用属性键。
 */
object BlockAttributeKeys {
    /** 指示打开笔记时该块是否默认折叠为单行摘要（`Boolean`）。 */
    const val DEFAULT_COLLAPSED: String = "defaultCollapsed"

    /** 指示 `note-reference` 的展示形态（`preview` / `inline` / `embed`）。 */
    const val REFERENCE_DISPLAY: String = "referenceDisplay"

    /** 指示图片附件在正文中的显示宽度档位（`compact` / `standard` / `wide`）。 */
    const val IMAGE_WIDTH: String = "imageWidth"
}

/**
 * 定义 `note-reference` Block 支持的展示形态常量。
 */
object NoteReferenceDisplayModes {
    /** 完整卡片预览模式（默认）。 */
    const val PREVIEW: String = "preview"

    /** 单行紧凑引用模式。 */
    const val INLINE: String = "inline"

    /** 原位只读实时内容嵌入模式（Transclusion）。 */
    const val EMBED: String = "embed"

    /** 全部受支持的展示形态列表。 */
    val ALL: List<String> = listOf(PREVIEW, INLINE, EMBED)

    /**
     * 判断给定展示形态编码是否受支持。
     *
     * @param mode 展示形态字符串。
     * @return 合法时返回 `true`。
     */
    fun isSupported(mode: String): Boolean = mode in ALL
}

/**
 * 定义图片附件在编辑器正文中的宽度档位常量。
 */
object ImageWidthModes {
    /** 紧凑宽度（约 50% 正文栏宽）。 */
    const val COMPACT: String = "compact"

    /** 标准宽度（约 80% 正文栏宽，默认）。 */
    const val STANDARD: String = "standard"

    /** 铺满正文栏宽度（100%）。 */
    const val WIDE: String = "wide"

    /** 全部受支持的宽度档位列表。 */
    val ALL: List<String> = listOf(COMPACT, STANDARD, WIDE)
}

/**
 * 表示原生图表块（如 Mermaid 流程图/时序图/架构图）的结构化载荷。
 *
 * 图表为叶子 Block，不允许包含子块；未知引擎值允许保存并在客户端以源码只读降级显示。
 */
@Serializable
@SerialName("diagram")
data class DiagramBlockContent(
    /** 图表引擎标识，默认 [DiagramEngines.MERMAID]。 */
    val engine: String = DiagramEngines.MERMAID,
    /** 图表源码文本。 */
    val source: String,
    /** 可选图注富文本。 */
    val caption: RichText = RichText(),
) : BlockContent {
    init {
        require(engine.isNotBlank()) { "图表引擎标识不能为空" }
    }
}

/**
 * 表示块级 LaTeX 数学公式的结构化载荷。
 *
 * 块级公式为叶子 Block，与行内 [InlineMarkTypes.MATH] 形成双层对称表示。
 */
@Serializable
@SerialName("math")
data class MathBlockContent(
    /** 原始 LaTeX 数学表达式（不含外层 `$$` 定界符）。 */
    val expression: String,
    /** 可选公式说明富文本。 */
    val caption: RichText = RichText(),
) : BlockContent

/**
 * 表示多栏布局容器的结构化载荷。
 *
 * 容器本身不保存列宽或排版状态，其直接活动子节点必须为 2 到 4 个 [BlockTypes.COLUMN]。
 */
@Serializable
@SerialName("columns")
data object ColumnsBlockContent : BlockContent

/**
 * 表示多栏容器内单个栏目的结构化载荷。
 */
@Serializable
@SerialName("column")
data class ColumnBlockContent(
    /** 该栏在宽屏并排布局中的相对宽度权重，默认 `1.0f`，范围 `[0.2f, 5.0f]`。 */
    val weight: Float = DEFAULT_WEIGHT,
) : BlockContent {
    init {
        require(weight.isFinite() && weight in MIN_WEIGHT..MAX_WEIGHT) {
            "多栏列宽权重必须位于 $MIN_WEIGHT 到 $MAX_WEIGHT 之间，当前为：$weight"
        }
    }

    companion object {
        /** 允许的最小相对列宽权重。 */
        const val MIN_WEIGHT: Float = 0.2f

        /** 允许的最大相对列宽权重。 */
        const val MAX_WEIGHT: Float = 5.0f

        /** 默认均分相对列宽权重。 */
        const val DEFAULT_WEIGHT: Float = 1.0f

        /** 多栏容器允许的最少栏目数。 */
        const val MIN_COLUMNS: Int = 2

        /** 多栏容器允许的最多栏目数。 */
        const val MAX_COLUMNS: Int = 4
    }
}

/**
 * 表示静态代码/配置前后对比块的结构化载荷。
 *
 * 协议分别保存修改前与修改后文本，由渲染层按容器宽度自适应呈现 Split 双栏或 Unified 单栏高亮对比，
 * 并支持一键复制改造后完整代码。
 */
@Serializable
@SerialName("code-diff")
data class CodeDiffBlockContent(
    /** 代码语言标识（供词法高亮使用），可为空。 */
    val language: String? = null,
    /** 修改前的原文代码或配置。 */
    val before: String,
    /** 修改后的目标代码或配置。 */
    val after: String,
    /** 可选的改前侧标题标签（如 `改造前` 或旧文件名）。 */
    val beforeLabel: String? = null,
    /** 可选的改后侧标题标签（如 `改造后` 或新文件名）。 */
    val afterLabel: String? = null,
) : BlockContent

/**
 * 读取 Block 是否通过持久化属性标记为“打开笔记时默认折叠”。
 *
 * @return `attributes["defaultCollapsed"] == true` 时返回 `true`。
 */
fun Block.isDefaultCollapsed(): Boolean =
    (attributes[BlockAttributeKeys.DEFAULT_COLLAPSED] as? JsonPrimitive)?.booleanOrNull == true

/**
 * 读取 `note-reference` Block 的规范化展示形态，缺省或非法值回退为 [NoteReferenceDisplayModes.PREVIEW]。
 *
 * @return 合法展示形态编码（`preview` / `inline` / `embed`）。
 */
fun Block.noteReferenceDisplayMode(): String {
    val raw = (attributes[BlockAttributeKeys.REFERENCE_DISPLAY] as? JsonPrimitive)?.content
    return raw?.takeIf(NoteReferenceDisplayModes::isSupported) ?: NoteReferenceDisplayModes.PREVIEW
}

/**
 * 读取图片附件 Block 的展示宽度档位，缺省回退为 [ImageWidthModes.STANDARD]。
 *
 * @return 合法宽度档位编码（`compact` / `standard` / `wide`）。
 */
fun Block.imageWidthMode(): String {
    val raw = (attributes[BlockAttributeKeys.IMAGE_WIDTH] as? JsonPrimitive)?.content
    return raw?.takeIf { it in ImageWidthModes.ALL } ?: ImageWidthModes.STANDARD
}

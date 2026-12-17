package com.oruke.tagloom.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * 承载 ADR-024 新增块类型（`diagram` / `math` / `columns` / `column` / `code-diff`）与约定扩展属性的
 * [BlockDraftCodec] 严格解析与校验逻辑，避免主编解码器单文件膨胀。
 */
internal object BlockDraftAdr024Parsers {
    /**
     * 解析并校验 `diagram` 块载荷（`_contentType = "diagram"`）。
     *
     * @param contentObj 原始 JSON 对象。
     * @param path 当前 JSON 字段路径前缀。
     * @param parseRichText 委托的富文本解析函数。
     * @param issues 收集字段级校验问题的可变列表。
     * @return 规范化后的 [DiagramBlockContent]；失败返回 null。
     */
    fun parseDiagram(
        contentObj: JsonObject,
        path: String,
        parseRichText: (kotlinx.serialization.json.JsonElement?, String) -> RichText?,
        issues: MutableList<BlockDraftValidationIssue>,
    ): DiagramBlockContent? {
        val rawEngine = when (val el = contentObj["engine"]) {
            null -> DiagramEngines.MERMAID
            is JsonPrimitive -> if (el.isString) DiagramEngines.normalizeOrDefault(el.content) else {
                issues += BlockDraftValidationIssue(
                    path = "$path.engine",
                    code = "invalid_diagram_engine",
                    message = "diagram 的 engine 必须是字符串（当前支持 mermaid）",
                )
                return null
            }
            else -> {
                issues += BlockDraftValidationIssue(
                    path = "$path.engine",
                    code = "invalid_diagram_engine",
                    message = "diagram 的 engine 必须是字符串（当前支持 mermaid）",
                )
                return null
            }
        }
        val source = (contentObj["source"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (source == null || source.isBlank()) {
            issues += BlockDraftValidationIssue(
                path = "$path.source",
                code = "missing_diagram_source",
                message = "diagram 块必须提供非空字符串字段 source（如 Mermaid 源码）",
            )
            return null
        }
        val caption = if ("caption" in contentObj) {
            parseRichText(contentObj["caption"], "$path.caption") ?: return null
        } else {
            RichText()
        }
        return DiagramBlockContent(
            engine = rawEngine,
            source = source,
            caption = RichTextNormalizer.normalize(caption),
        )
    }

    /**
     * 解析并校验 `math` 块载荷（`_contentType = "math"`）。
     *
     * @param contentObj 原始 JSON 对象。
     * @param path 当前 JSON 字段路径前缀。
     * @param parseRichText 委托的富文本解析函数。
     * @param issues 收集字段级校验问题的可变列表。
     * @return 规范化后的 [MathBlockContent]；失败返回 null。
     */
    fun parseMath(
        contentObj: JsonObject,
        path: String,
        parseRichText: (kotlinx.serialization.json.JsonElement?, String) -> RichText?,
        issues: MutableList<BlockDraftValidationIssue>,
    ): MathBlockContent? {
        val expression = (contentObj["expression"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (expression == null || expression.isBlank()) {
            issues += BlockDraftValidationIssue(
                path = "$path.expression",
                code = "missing_math_expression",
                message = "math 块必须提供非空 LaTeX 字符串字段 expression",
            )
            return null
        }
        val caption = if ("caption" in contentObj) {
            parseRichText(contentObj["caption"], "$path.caption") ?: return null
        } else {
            RichText()
        }
        return MathBlockContent(
            expression = expression.trim(),
            caption = RichTextNormalizer.normalize(caption),
        )
    }

    /**
     * 解析并校验 `column` 单栏载荷（`_contentType = "column"`）。
     *
     * @param contentObj 原始 JSON 对象。
     * @param path 当前 JSON 字段路径前缀。
     * @param issues 收集字段级校验问题的可变列表。
     * @return 合法的 [ColumnBlockContent]；失败返回 null。
     */
    fun parseColumn(
        contentObj: JsonObject,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ): ColumnBlockContent? {
        val weightEl = contentObj["weight"]
        val weight = when (weightEl) {
            null -> ColumnBlockContent.DEFAULT_WEIGHT
            is JsonPrimitive -> {
                val parsed = weightEl.doubleOrNull?.toFloat()
                if (parsed == null || !parsed.isFinite() ||
                    parsed !in ColumnBlockContent.MIN_WEIGHT..ColumnBlockContent.MAX_WEIGHT
                ) {
                    issues += BlockDraftValidationIssue(
                        path = "$path.weight",
                        code = "invalid_column_weight",
                        message = "column 的 weight 必须是 ${ColumnBlockContent.MIN_WEIGHT} 到 ${ColumnBlockContent.MAX_WEIGHT} 之间的数字",
                    )
                    return null
                }
                parsed
            }
            else -> {
                issues += BlockDraftValidationIssue(
                    path = "$path.weight",
                    code = "invalid_column_weight",
                    message = "column 的 weight 必须是数字",
                )
                return null
            }
        }
        return ColumnBlockContent(weight = weight)
    }

    /**
     * 解析并校验 `code-diff` 代码对比块载荷（`_contentType = "code-diff"`）。
     *
     * @param contentObj 原始 JSON 对象。
     * @param path 当前 JSON 字段路径前缀。
     * @param issues 收集字段级校验问题的可变列表。
     * @return 合法的 [CodeDiffBlockContent]；失败返回 null。
     */
    fun parseCodeDiff(
        contentObj: JsonObject,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ): CodeDiffBlockContent? {
        val language = readOptionalString(contentObj, "language", "$path.language", issues)
            ?: return null
        val beforeLabel = readOptionalString(contentObj, "beforeLabel", "$path.beforeLabel", issues)
            ?: return null
        val afterLabel = readOptionalString(contentObj, "afterLabel", "$path.afterLabel", issues)
            ?: return null

        val before = (contentObj["before"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (before == null) {
            issues += BlockDraftValidationIssue(
                path = "$path.before",
                code = "missing_code_diff_before",
                message = "code-diff 块必须提供字符串字段 before（修改前文本）",
            )
            return null
        }
        val after = (contentObj["after"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (after == null) {
            issues += BlockDraftValidationIssue(
                path = "$path.after",
                code = "missing_code_diff_after",
                message = "code-diff 块必须提供字符串字段 after（修改后文本）",
            )
            return null
        }
        return CodeDiffBlockContent(
            language = language.value,
            before = before,
            after = after,
            beforeLabel = beforeLabel.value,
            afterLabel = afterLabel.value,
        )
    }

    /**
     * 校验已知协议扩展属性的类型合法性（`defaultCollapsed`、`referenceDisplay`、`imageWidth`）。
     *
     * @param blockType 当前块类型。
     * @param attributes 块扩展属性对象。
     * @param path 属性字段路径前缀。
     * @param issues 收集字段级校验问题的可变列表。
     */
    fun validateKnownAttributes(
        blockType: String,
        attributes: JsonObject,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ) {
        attributes[BlockAttributeKeys.DEFAULT_COLLAPSED]?.let { el ->
            val bool = (el as? JsonPrimitive)?.booleanOrNull
            if (bool == null) {
                issues += BlockDraftValidationIssue(
                    path = "$path.${BlockAttributeKeys.DEFAULT_COLLAPSED}",
                    code = "invalid_default_collapsed",
                    message = "${BlockAttributeKeys.DEFAULT_COLLAPSED} 必须是布尔值 true 或 false",
                )
            }
        }
        if (blockType == BlockTypes.NOTE_REFERENCE) {
            attributes[BlockAttributeKeys.REFERENCE_DISPLAY]?.let { el ->
                val mode = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (mode == null || !NoteReferenceDisplayModes.isSupported(mode)) {
                    issues += BlockDraftValidationIssue(
                        path = "$path.${BlockAttributeKeys.REFERENCE_DISPLAY}",
                        code = "invalid_reference_display",
                        message = "${BlockAttributeKeys.REFERENCE_DISPLAY} 必须是 ${NoteReferenceDisplayModes.ALL.joinToString("/")} 之一",
                    )
                }
            }
        }
    }

    /** 读取可选字符串属性，用包裹对象区分「合法缺失」与「类型错误」。 */
    private fun readOptionalString(
        obj: JsonObject,
        key: String,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ): OptionalString? {
        val el = obj[key] ?: return OptionalString(null)
        if (el is JsonPrimitive && el.isString) {
            return OptionalString(el.content.trim().ifEmpty { null })
        }
        issues += BlockDraftValidationIssue(
            path = path,
            code = "invalid_string_field",
            message = "$key 必须是字符串或省略",
        )
        return null
    }

    /** 区分可选字符串省略与解析失败的轻量值包装。 */
    private data class OptionalString(
        /** 归一化后的可选字符串。 */
        val value: String?,
    )
}

package com.oruke.tagloom.core.model

import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull

/**
 * 负责严格解析、校验、展开与回显 Tagloom 原生 [BlockDraft] 树结构。
 *
 * 设计约束：
 * 1. 零 Markdown/行内语法解析，所有文本与样式必须严格按底层 `BlockContent` 与 `RichText.runs` 表达；
 * 2. 任何字段缺失、类型错配或容器嵌套违规均返回精确路径级 [BlockDraftValidationIssue]，便于模型当轮自修正；
 * 3. 展开为权威 [Block] 时由调用方注入不透明 ID 生成器，严禁信任模型传入的块 ID。
 */
object BlockDraftCodec {
    /** 单次写操作允许展开的原生 Block 总数上限，防止递归炸弹。 */
    const val MAX_EXPANDED_BLOCKS: Int = 500

    /** 单棵块草稿树允许的最大递归嵌套深度。 */
    const val MAX_NESTING_DEPTH: Int = 10

    /** 草稿节点顶层允许出现的 JSON 键白名单。 */
    private val ALLOWED_DRAFT_KEYS: Set<String> = setOf("type", "content", "attributes", "children")

    /** 允许由 AI 与外部写工具直接编写的 Block 类型白名单（排除需真实加密 Blob/Database ID 的资源块）。 */
    val AUTHORABLE_BLOCK_TYPES: Set<String> = setOf(
        BlockTypes.PARAGRAPH,
        BlockTypes.HEADING,
        BlockTypes.BULLETED_LIST,
        BlockTypes.NUMBERED_LIST,
        BlockTypes.TODO,
        BlockTypes.QUOTE,
        BlockTypes.CALLOUT,
        BlockTypes.CODE,
        BlockTypes.CODE_DIFF,
        BlockTypes.DIAGRAM,
        BlockTypes.MATH,
        BlockTypes.DIVIDER,
        BlockTypes.NOTE_REFERENCE,
        BlockTypes.TABS,
        BlockTypes.TAB,
        BlockTypes.COLUMNS,
        BlockTypes.COLUMN,
        BlockTypes.BASE_TABLE,
    )

    /** 叶子 Block 类型集合（禁止携带非空 `children`）。 */
    private val LEAF_BLOCK_TYPES: Set<String> = setOf(
        BlockTypes.CODE,
        BlockTypes.CODE_DIFF,
        BlockTypes.DIAGRAM,
        BlockTypes.MATH,
        BlockTypes.DIVIDER,
        BlockTypes.NOTE_REFERENCE,
        BlockTypes.BASE_TABLE,
        BlockTypes.DATABASE,
        BlockTypes.IMAGE,
        BlockTypes.FILE,
    )

    /** Callout 容器禁止直接嵌套的重型块类型集合（与 [NoteValidator] 保持一致）。 */
    private val FORBIDDEN_CALLOUT_CHILDREN: Set<String> = setOf(
        BlockTypes.CALLOUT,
        BlockTypes.TABS,
        BlockTypes.TAB,
        BlockTypes.COLUMNS,
        BlockTypes.COLUMN,
        BlockTypes.DATABASE,
    )

    /** 供 IDEA 源码 Diff 与工具回显使用的缩进 JSON 格式化器。 */
    private val prettyJson: Json = Json(CanonicalJson.format) {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    /**
     * 严格解析并校验 JSON 数组格式的原生 `BlockDraft` 列表。
     *
     * @param element 待解析的 `blocks` JSON 元素（必须为非空 `JsonArray`）。
     * @param pathPrefix 错误路径前缀，默认 `blocks`。
     * @param allowEmpty 是否允许空数组（`patch_note_blocks` 为 `false`，`create_note` 可按需传入）。
     * @return 解析并规范化成功返回 [BlockDraftParseResult.Success]，否则返回含全部字段问题的失败对象。
     */
    fun parseDraftList(
        element: JsonElement?,
        pathPrefix: String = "blocks",
        allowEmpty: Boolean = false,
    ): BlockDraftParseResult {
        val array = unwrapJsonArray(element)
            ?: return BlockDraftParseResult.Failure(
                listOf(
                    BlockDraftValidationIssue(
                        path = pathPrefix,
                        code = "blocks_not_array",
                        message = "必须传入原生 Block 草稿 JSON 数组",
                    ),
                ),
            )
        if (!allowEmpty && array.isEmpty()) {
            return BlockDraftParseResult.Failure(
                listOf(
                    BlockDraftValidationIssue(
                        path = pathPrefix,
                        code = "blocks_empty",
                        message = "blocks 数组不能为空，请至少提供一个原生块对象",
                    ),
                ),
            )
        }

        val issues = mutableListOf<BlockDraftValidationIssue>()
        val counter = intArrayOf(0)
        val drafts = array.mapIndexedNotNull { index, item ->
            parseDraftNode(
                element = item,
                path = "$pathPrefix[$index]",
                parentType = null,
                insideColumns = false,
                depth = 0,
                totalCounter = counter,
                issues = issues,
            )
        }
        return if (issues.isEmpty()) {
            BlockDraftParseResult.Success(drafts)
        } else {
            BlockDraftParseResult.Failure(issues)
        }
    }

    /**
     * 将规范化后的 [BlockDraft] 树递归展开为扁平权威 [Block] 列表，并自动分配不透明 ID 与十位排序键。
     *
     * @param drafts 规范化后的顶层草稿列表。
     * @param parentId 顶层草稿挂载的目标父节点 ID；挂在笔记根级时为 `null`。
     * @param startingOrderIndex 顶层起始排序下标（默认 0）。
     * @param blockIdFactory 分配不透明稳定 [BlockId] 的工厂函数。
     * @param tableElementIdFactory 分配新表格列/行不透明标识的工厂函数（防止不同表格复用 `c1`/`r1`）。
     * @return 按前序遍历排列的完整扁平权威 [Block] 列表。
     */
    fun expandToBlocks(
        drafts: List<BlockDraft>,
        parentId: BlockId? = null,
        startingOrderIndex: Int = 0,
        blockIdFactory: () -> BlockId,
        tableElementIdFactory: (() -> String)? = null,
    ): List<Block> {
        val expanded = mutableListOf<Block>()
        fun appendLevel(
            nodes: List<BlockDraft>,
            currentParentId: BlockId?,
            startIndex: Int,
        ) {
            nodes.forEachIndexed { idx, draft ->
                val blockId = blockIdFactory()
                val content = if (draft.content is BaseTableBlockContent && tableElementIdFactory != null) {
                    remapBaseTableIds(draft.content, tableElementIdFactory)
                } else {
                    draft.content
                }
                expanded += Block(
                    id = blockId,
                    type = draft.type,
                    parentId = currentParentId,
                    orderKey = formatOrderKey(startIndex + idx),
                    content = content,
                    attributes = draft.attributes,
                )
                if (draft.children.isNotEmpty()) {
                    appendLevel(
                        nodes = draft.children,
                        currentParentId = blockId,
                        startIndex = 0,
                    )
                }
            }
        }
        appendLevel(drafts, parentId, startingOrderIndex)
        return expanded
    }

    /**
     * 将已有笔记中以 [rootParentId] 为父节点的活动 [Block] 还原为递归嵌套的 [BlockDraft] 树。
     *
     * @param blocks 笔记全部块列表（自动过滤已删除 tombstone）。
     * @param rootParentId 起始父节点 ID；默认 `null` 表示整篇笔记顶层。
     * @return 还原后的递归 [BlockDraft] 树。
     */
    fun fromBlocks(
        blocks: List<Block>,
        rootParentId: BlockId? = null,
    ): List<BlockDraft> {
        val activeByParent = blocks
            .filterNot(Block::deleted)
            .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
            .groupBy(Block::parentId)

        fun buildTree(parentId: BlockId?, visited: Set<BlockId>): List<BlockDraft> =
            activeByParent[parentId].orEmpty().mapNotNull { block ->
                if (block.id in visited) return@mapNotNull null
                BlockDraft(
                    type = block.type,
                    content = block.content,
                    attributes = block.attributes,
                    children = buildTree(block.id, visited + block.id),
                )
            }

        return buildTree(rootParentId, emptySet())
    }

    /**
     * 将单个既有 [Block] 及其全部活动后代打包为单元素 [BlockDraft] 树（用于原位 Diff 旧值展示）。
     *
     * @param rootBlock 目标根块。
     * @param allBlocks 所属笔记全部块列表。
     * @return 包含该根块及其活动子树的 [BlockDraft]。
     */
    fun subtreeFromBlock(
        rootBlock: Block,
        allBlocks: List<Block>,
    ): BlockDraft = BlockDraft(
        type = rootBlock.type,
        content = rootBlock.content,
        attributes = rootBlock.attributes,
        children = fromBlocks(allBlocks, rootParentId = rootBlock.id),
    )

    /**
     * 将原生 [BlockDraft] 列表格式化为缩进清晰的权威 JSON 文本（用于 IDEA 源码 Diff 对照）。
     *
     * @param drafts 待格式化的原生块草稿列表。
     * @return 带 2 空格缩进的稳定 JSON 字符串。
     */
    fun formatPrettyJson(drafts: List<BlockDraft>): String =
        prettyJson.encodeToString(drafts)

    /**
     * 提取原生 [BlockDraft] 树的可读纯文本摘要（用于折叠提案卡片、剪贴板复制及向后兼容展示）。
     *
     * @param drafts 原生块草稿列表。
     * @return 按文档阅读顺序拼接的多行可读纯文本。
     */
    fun toPlainSummary(drafts: List<BlockDraft>): String {
        val lines = mutableListOf<String>()
        fun walk(nodes: List<BlockDraft>, indent: Int) {
            val pad = "  ".repeat(indent)
            nodes.forEach { draft ->
                val line = when (val c = draft.content) {
                    is HeadingBlockContent -> "${"#".repeat(c.level)} ${c.richText.plainText}".trim()
                    is TodoBlockContent -> "- [${if (c.checked) "x" else " "}] ${c.richText.plainText}"
                    is RichTextBlockContent -> when (draft.type) {
                        BlockTypes.BULLETED_LIST -> "- ${c.richText.plainText}"
                        BlockTypes.NUMBERED_LIST -> "1. ${c.richText.plainText}"
                        BlockTypes.QUOTE -> "> ${c.richText.plainText}"
                        else -> c.richText.plainText
                    }
                    is CalloutBlockContent -> {
                        val title = c.title.plainText.trim()
                        if (title.isEmpty()) "[${c.tone.uppercase()}]" else "[${c.tone.uppercase()}] $title"
                    }
                    is CodeBlockContent -> "```${c.language.orEmpty()}\n${c.text}\n```"
                    is CodeDiffBlockContent -> "[代码对比${c.language?.let { "($it)" }.orEmpty()}]"
                    is DiagramBlockContent -> "```${c.engine}\n${c.source}\n```"
                    is MathBlockContent -> "$$\n${c.expression}\n$$"
                    ColumnsBlockContent -> "[多栏布局]"
                    is ColumnBlockContent -> "[分栏]"
                    DividerBlockContent -> "---"
                    is NoteReferenceBlockContent -> "[引用笔记 ${c.noteId.value}]"
                    TabsBlockContent -> "[页签组]"
                    is TabBlockContent -> "[页签: ${c.title.plainText}]"
                    is BaseTableBlockContent -> {
                        val title = c.title.plainText.trim().ifEmpty { "表格" }
                        val activeRows = c.rows.count { !it.deleted }
                        "[表格: $title ($activeRows 行)]"
                    }
                    is AttachmentBlockContent -> "[附件: ${c.fileName}]"
                    is DatabaseBlockContent -> "[数据库: ${c.databaseId.value}]"
                    is UnknownBlockContent -> "[块: ${draft.type}]"
                }
                if (line.isNotBlank()) {
                    lines += if (pad.isEmpty()) line else line.lines().joinToString("\n") { "$pad$it" }
                }
                if (draft.children.isNotEmpty()) {
                    walk(draft.children, indent + 1)
                }
            }
        }
        walk(drafts, 0)
        return lines.joinToString("\n")
    }

    /** 递归校验并解析单个草稿对象节点。 */
    private fun parseDraftNode(
        element: JsonElement,
        path: String,
        parentType: String?,
        insideColumns: Boolean,
        depth: Int,
        totalCounter: IntArray,
        issues: MutableList<BlockDraftValidationIssue>,
    ): BlockDraft? {
        totalCounter[0] += 1
        if (totalCounter[0] > MAX_EXPANDED_BLOCKS) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "block_count_exceeded",
                message = "单次展开 Block 总数超过上限 $MAX_EXPANDED_BLOCKS",
            )
            return null
        }
        if (depth > MAX_NESTING_DEPTH) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "nesting_depth_exceeded",
                message = "块嵌套深度超过上限 $MAX_NESTING_DEPTH 层",
            )
            return null
        }
        val obj = unwrapJsonObject(element)
        if (obj == null) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "block_not_object",
                message = "每个块必须是 JSON 对象，包含 type 与 content",
            )
            return null
        }

        // 严格拦截未知字段（例如误传 markdown / text / id / parentId / orderKey），给出明确修正指引。
        val unknownKeys = obj.keys - ALLOWED_DRAFT_KEYS
        if (unknownKeys.isNotEmpty()) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "unknown_block_fields",
                message = "包含未允许字段 ${unknownKeys.sorted().joinToString(", ")}；仅支持 type、content、attributes、children（禁止手写 id/parentId/orderKey 或 markdown/text）",
            )
        }

        val typePrimitive = obj["type"] as? JsonPrimitive
        val type = typePrimitive?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (type.isEmpty()) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = "missing_type",
                message = "缺少必填字符串字段 type",
            )
            return null
        }
        if (type !in AUTHORABLE_BLOCK_TYPES) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = "unsupported_block_type",
                message = "不支持的块类型 '$type'；可选类型：${AUTHORABLE_BLOCK_TYPES.sorted().joinToString(", ")}",
            )
            return null
        }

        // 校验父子容器约束。
        if (parentType == BlockTypes.TABS && type != BlockTypes.TAB) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = NoteValidationCodes.INVALID_TABS_CHILD,
                message = "tabs 容器的直接子节点只能是 tab，不能是 '$type'",
            )
        }
        if (type == BlockTypes.TAB && parentType != BlockTypes.TABS) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = NoteValidationCodes.INVALID_TAB_PARENT,
                message = "tab 块必须作为 tabs 容器的直接子节点",
            )
        }
        if (parentType == BlockTypes.CALLOUT && type in FORBIDDEN_CALLOUT_CHILDREN) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = NoteValidationCodes.INVALID_CALLOUT_CHILD,
                message = "callout 容器内禁止直接嵌套 '$type' 块",
            )
        }
        if (parentType == BlockTypes.COLUMNS && type != BlockTypes.COLUMN) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = NoteValidationCodes.INVALID_COLUMNS_CHILD,
                message = "columns 容器的直接子节点只能是 column，不能是 '$type'",
            )
        }
        if (type == BlockTypes.COLUMN && parentType != BlockTypes.COLUMNS) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = NoteValidationCodes.INVALID_COLUMN_PARENT,
                message = "column 块必须作为 columns 容器的直接子节点",
            )
        }
        if (type == BlockTypes.COLUMNS && insideColumns) {
            issues += BlockDraftValidationIssue(
                path = "$path.type",
                code = NoteValidationCodes.NESTED_COLUMNS_FORBIDDEN,
                message = "columns 容器不允许嵌套在另一个 columns 内部",
            )
        }

        val contentEl = obj["content"]
        val parsedContent = parseAndValidateContent(type, contentEl, "$path.content", issues)

        val attributesEl = obj["attributes"]
        val attributes: JsonObject = if (attributesEl == null) {
            buildJsonObject { }
        } else {
            unwrapJsonObject(attributesEl) ?: run {
                issues += BlockDraftValidationIssue(
                    path = "$path.attributes",
                    code = "invalid_attributes",
                    message = "attributes 必须是 JSON 对象",
                )
                buildJsonObject { }
            }
        }
        BlockDraftAdr024Parsers.validateKnownAttributes(type, attributes, "$path.attributes", issues)

        val childrenEl = obj["children"]
        val nextInsideColumns = insideColumns || type == BlockTypes.COLUMNS || type == BlockTypes.COLUMN
        val parsedChildren: List<BlockDraft> = if (childrenEl == null) {
            emptyList()
        } else {
            val childrenArray = unwrapJsonArray(childrenEl)
            if (childrenArray == null) {
                issues += BlockDraftValidationIssue(
                    path = "$path.children",
                    code = "invalid_children",
                    message = "children 必须是 BlockDraft JSON 数组",
                )
                emptyList()
            } else if (type in LEAF_BLOCK_TYPES && childrenArray.isNotEmpty()) {
                issues += BlockDraftValidationIssue(
                    path = "$path.children",
                    code = NoteValidationCodes.LEAF_BLOCK_HAS_CHILDREN,
                    message = "叶子块类型 '$type' 不允许包含 children 子块",
                )
                emptyList()
            } else {
                childrenArray.mapIndexedNotNull { childIdx, childItem ->
                    parseDraftNode(
                        element = childItem,
                        path = "$path.children[$childIdx]",
                        parentType = type,
                        insideColumns = nextInsideColumns,
                        depth = depth + 1,
                        totalCounter = totalCounter,
                        issues = issues,
                    )
                }
            }
        }

        if (type == BlockTypes.TABS && parsedChildren.isEmpty()) {
            issues += BlockDraftValidationIssue(
                path = "$path.children",
                code = "empty_tabs_children",
                message = "tabs 容器必须至少包含一个 tab 子块",
            )
        }
        if (type == BlockTypes.COLUMNS &&
            parsedChildren.size !in ColumnBlockContent.MIN_COLUMNS..ColumnBlockContent.MAX_COLUMNS
        ) {
            issues += BlockDraftValidationIssue(
                path = "$path.children",
                code = NoteValidationCodes.INVALID_COLUMNS_COUNT,
                message = "columns 容器必须包含 ${ColumnBlockContent.MIN_COLUMNS} 到 ${ColumnBlockContent.MAX_COLUMNS} 个 column 子块",
            )
        }

        return parsedContent?.let { content ->
            BlockDraft(
                type = type,
                content = content,
                attributes = attributes,
                children = parsedChildren,
            )
        }
    }

    /** 校验单个块的 `content` 对象及 `_contentType` 与外层 `type` 的严格匹配关系。 */
    private fun parseAndValidateContent(
        blockType: String,
        contentEl: JsonElement?,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ): BlockContent? {
        val contentObj = unwrapJsonObject(contentEl)
        if (contentObj == null) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "missing_content",
                message = "缺少必填 content JSON 对象（须包含 _contentType）",
            )
            return null
        }

        val expectedContentType = expectedContentTypeFor(blockType)
        val actualContentType = (contentObj["_contentType"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (actualContentType != expectedContentType) {
            issues += BlockDraftValidationIssue(
                path = "$path._contentType",
                code = "content_type_mismatch",
                message = "type='$blockType' 的 content._contentType 必须为 '$expectedContentType'，当前为 '${actualContentType ?: "(缺失)"}'",
            )
            return null
        }

        return when (expectedContentType) {
            "rich-text" -> {
                val rt = parseRichText(contentObj["richText"], "$path.richText", issues) ?: return null
                RichTextBlockContent(RichTextNormalizer.normalize(rt))
            }
            "heading" -> {
                val level = (contentObj["level"] as? JsonPrimitive)?.intOrNull
                if (level == null || level !in 1..6) {
                    issues += BlockDraftValidationIssue(
                        path = "$path.level",
                        code = "invalid_heading_level",
                        message = "heading 的 level 必须是 1 到 6 的整数",
                    )
                    return null
                }
                val rt = parseRichText(contentObj["richText"], "$path.richText", issues) ?: return null
                HeadingBlockContent(level = level, richText = RichTextNormalizer.normalize(rt))
            }
            "todo" -> {
                val checked = (contentObj["checked"] as? JsonPrimitive)?.booleanOrNull ?: false
                val rt = parseRichText(contentObj["richText"], "$path.richText", issues) ?: return null
                TodoBlockContent(checked = checked, richText = RichTextNormalizer.normalize(rt))
            }
            "callout" -> {
                val rawTone = (contentObj["tone"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: CalloutTones.INFO
                if (!CalloutTones.isSupported(rawTone)) {
                    issues += BlockDraftValidationIssue(
                        path = "$path.tone",
                        code = "invalid_callout_tone",
                        message = "callout 的 tone 必须是 ${CalloutTones.ALL.joinToString("/")} 之一，当前为 '$rawTone'",
                    )
                    return null
                }
                val title = if ("title" in contentObj) {
                    parseRichText(contentObj["title"], "$path.title", issues) ?: return null
                } else {
                    RichText()
                }
                CalloutBlockContent(tone = rawTone, title = RichTextNormalizer.normalize(title))
            }
            "code" -> {
                val langEl = contentObj["language"]
                val language = when (langEl) {
                    null -> null
                    is JsonPrimitive -> if (langEl.isString) langEl.content.trim().ifEmpty { null } else null
                    else -> {
                        issues += BlockDraftValidationIssue(
                            path = "$path.language",
                            code = "invalid_code_language",
                            message = "code 的 language 必须是字符串或省略",
                        )
                        return null
                    }
                }
                val text = (contentObj["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (text == null) {
                    issues += BlockDraftValidationIssue(
                        path = "$path.text",
                        code = "missing_code_text",
                        message = "code 块必须提供字符串字段 text",
                    )
                    return null
                }
                CodeBlockContent(language = language, text = text)
            }
            "divider" -> DividerBlockContent
            "note-reference" -> {
                val noteIdStr = (contentObj["noteId"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                if (noteIdStr.isNullOrEmpty()) {
                    issues += BlockDraftValidationIssue(
                        path = "$path.noteId",
                        code = "missing_note_reference_id",
                        message = "note-reference 必须提供目标笔记的稳定 noteId",
                    )
                    return null
                }
                val blockIdStr = (contentObj["blockId"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                    ?.takeIf(String::isNotEmpty)
                runCatching {
                    NoteReferenceBlockContent(
                        noteId = ObjectId(noteIdStr),
                        blockId = blockIdStr?.let(::BlockId),
                    )
                }.getOrElse { err ->
                    issues += BlockDraftValidationIssue(
                        path = path,
                        code = "invalid_note_reference",
                        message = err.message ?: "note-reference 标识格式不合法",
                    )
                    null
                }
            }
            "tabs" -> TabsBlockContent
            "tab" -> {
                val title = parseRichText(contentObj["title"], "$path.title", issues) ?: return null
                TabBlockContent(title = RichTextNormalizer.normalize(title))
            }
            "diagram" -> BlockDraftAdr024Parsers.parseDiagram(
                contentObj = contentObj,
                path = path,
                parseRichText = { el, p -> parseRichText(el, p, issues) },
                issues = issues,
            )
            "math" -> BlockDraftAdr024Parsers.parseMath(
                contentObj = contentObj,
                path = path,
                parseRichText = { el, p -> parseRichText(el, p, issues) },
                issues = issues,
            )
            "columns" -> ColumnsBlockContent
            "column" -> BlockDraftAdr024Parsers.parseColumn(contentObj, path, issues)
            "code-diff" -> BlockDraftAdr024Parsers.parseCodeDiff(contentObj, path, issues)
            "base-table" -> {
                val payload = JsonObject(contentObj.filterKeys { it != "_contentType" })
                val decoded = runCatching {
                    CanonicalJson.format.decodeFromJsonElement(BaseTableBlockContent.serializer(), payload)
                }.getOrElse { err ->
                    issues += BlockDraftValidationIssue(
                        path = path,
                        code = "invalid_base_table",
                        message = "base-table 解析失败：${err.message ?: "字段不符合 BaseTableBlockContent 协议"}",
                    )
                    return null
                }
                val normalized = BaseTableNormalizer.normalize(decoded)
                val tableIssues = BaseTableValidator.validate(normalized)
                if (tableIssues.isNotEmpty()) {
                    tableIssues.forEach { tableIssue ->
                        issues += BlockDraftValidationIssue(
                            path = path,
                            code = "base_table_${tableIssue.code}",
                            message = tableIssue.message,
                        )
                    }
                    return null
                }
                normalized
            }
            else -> {
                issues += BlockDraftValidationIssue(
                    path = path,
                    code = "unsupported_content_type",
                    message = "暂不支持写入 _contentType='$expectedContentType'",
                )
                null
            }
        }
    }

    /** 严格校验 `RichText`（`{ runs: [{ text, marks?: [{ type, attributes? }] }] }`）。 */
    private fun parseRichText(
        element: JsonElement?,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ): RichText? {
        val obj = element as? JsonObject
        if (obj == null) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "invalid_rich_text",
                message = "必须提供对象 { \"runs\": [ { \"text\": \"...\", \"marks\": [...] } ] }",
            )
            return null
        }
        val runsArray = obj["runs"] as? JsonArray
        if (runsArray == null) {
            issues += BlockDraftValidationIssue(
                path = "$path.runs",
                code = "missing_rich_text_runs",
                message = "RichText 必须包含 runs 数组",
            )
            return null
        }

        val runs = mutableListOf<InlineRun>()
        runsArray.forEachIndexed { idx, runEl ->
            val runPath = "$path.runs[$idx]"
            val runObj = runEl as? JsonObject
            if (runObj == null) {
                issues += BlockDraftValidationIssue(
                    path = runPath,
                    code = "invalid_inline_run",
                    message = "每个 run 必须是 JSON 对象 { \"text\": \"...\", \"marks\"?: [...] }",
                )
                return@forEachIndexed
            }
            val text = (runObj["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (text == null) {
                issues += BlockDraftValidationIssue(
                    path = "$runPath.text",
                    code = "missing_run_text",
                    message = "InlineRun 必须包含字符串字段 text",
                )
                return@forEachIndexed
            }
            val marks = parseMarks(runObj["marks"], "$runPath.marks", issues)
            runs += InlineRun(text = text, marks = marks)
        }
        return RichText(runs = runs)
    }

    /** 严格校验可选 `marks` 数组。 */
    private fun parseMarks(
        element: JsonElement?,
        path: String,
        issues: MutableList<BlockDraftValidationIssue>,
    ): List<InlineMark> {
        if (element == null) return emptyList()
        val array = element as? JsonArray
        if (array == null) {
            issues += BlockDraftValidationIssue(
                path = path,
                code = "invalid_marks_array",
                message = "marks 必须是对象数组 [{ \"type\": \"bold\" }]",
            )
            return emptyList()
        }
        val result = mutableListOf<InlineMark>()
        array.forEachIndexed { idx, markEl ->
            val markPath = "$path[$idx]"
            val markObj = markEl as? JsonObject
            if (markObj == null) {
                issues += BlockDraftValidationIssue(
                    path = markPath,
                    code = "invalid_mark",
                    message = "每个 mark 必须是对象 { \"type\": \"...\", \"attributes\"?: {...} }",
                )
                return@forEachIndexed
            }
            val markType = (markObj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (markType.isEmpty()) {
                issues += BlockDraftValidationIssue(
                    path = "$markPath.type",
                    code = "missing_mark_type",
                    message = "InlineMark 必须提供非空 type（如 bold/italic/code/highlight/text-color/link）",
                )
                return@forEachIndexed
            }
            val attrs = linkedMapOf<String, String>()
            val rawAttrs = markObj["attributes"]
            if (rawAttrs != null) {
                val attrObj = rawAttrs as? JsonObject
                if (attrObj == null) {
                    issues += BlockDraftValidationIssue(
                        path = "$markPath.attributes",
                        code = "invalid_mark_attributes",
                        message = "mark.attributes 必须是字符串键值映射对象",
                    )
                } else {
                    attrObj.forEach { (k, v) ->
                        val strVal = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
                        if (strVal == null) {
                            issues += BlockDraftValidationIssue(
                                path = "$markPath.attributes.$k",
                                code = "invalid_mark_attribute_value",
                                message = "mark.attributes 的属性值必须是字符串",
                            )
                        } else {
                            attrs[k] = strVal
                        }
                    }
                }
            }
            if (markType == InlineMarkTypes.LINK && attrs["href"].isNullOrBlank()) {
                issues += BlockDraftValidationIssue(
                    path = "$markPath.attributes.href",
                    code = "missing_link_href",
                    message = "link Mark 必须提供非空 attributes.href",
                )
            }
            result += InlineMark(type = markType, attributes = attrs)
        }
        return result
    }

    /** 将新建 `BaseTableBlockContent` 中的草稿列/行标识重映射为全局不透明 ID，防止不同表格冲突。 */
    private fun remapBaseTableIds(
        table: BaseTableBlockContent,
        idFactory: () -> String,
    ): BaseTableBlockContent {
        val columnMap = linkedMapOf<BaseTableColumnId, BaseTableColumnId>()
        val remappedColumns = table.columns.map { column ->
            val nextId = BaseTableColumnId(idFactory())
            columnMap[column.columnId] = nextId
            column.copy(columnId = nextId)
        }
        val remappedRows = table.rows.map { row ->
            row.copy(
                rowId = BaseTableRowId(idFactory()),
                cells = row.cells.entries.mapNotNull { (oldColId, cell) ->
                    val newColId = columnMap[oldColId] ?: return@mapNotNull null
                    newColId to cell
                }.toMap(),
            )
        }
        return BaseTableNormalizer.normalize(
            table.copy(
                columns = remappedColumns,
                rows = remappedRows,
            ),
        )
    }

    /** 返回已知外层 `Block.type` 对应的权威 `_contentType` 编码。 */
    private fun expectedContentTypeFor(blockType: String): String = when (blockType) {
        BlockTypes.PARAGRAPH,
        BlockTypes.BULLETED_LIST,
        BlockTypes.NUMBERED_LIST,
        BlockTypes.QUOTE,
        -> "rich-text"
        BlockTypes.HEADING -> "heading"
        BlockTypes.TODO -> "todo"
        BlockTypes.CALLOUT -> "callout"
        BlockTypes.CODE -> "code"
        BlockTypes.CODE_DIFF -> "code-diff"
        BlockTypes.DIAGRAM -> "diagram"
        BlockTypes.MATH -> "math"
        BlockTypes.DIVIDER -> "divider"
        BlockTypes.NOTE_REFERENCE -> "note-reference"
        BlockTypes.TABS -> "tabs"
        BlockTypes.TAB -> "tab"
        BlockTypes.COLUMNS -> "columns"
        BlockTypes.COLUMN -> "column"
        BlockTypes.BASE_TABLE -> "base-table"
        else -> blockType
    }

    /** 将从零开始的同级序号格式化为十位零填充字典序排序键。 */
    private fun formatOrderKey(index: Int): String = index.toString().padStart(10, '0')

    /**
     * 解包原生 JSON 对象（兼容 Gemini 原生协议将无固定属性的嵌套 `object` 序列化为 JSON 字符串的场景）。
     *
     * @param element 原始 JSON 元素。
     * @return 解析出的 [JsonObject]；既不是对象也不是合法对象 JSON 串时返回 `null`。
     */
    private fun unwrapJsonObject(element: JsonElement?): JsonObject? = when (element) {
        is JsonObject -> element
        is JsonPrimitive -> if (element.isString && element.content.trimStart().startsWith("{")) {
            runCatching { CanonicalJson.format.parseToJsonElement(element.content) as? JsonObject }.getOrNull()
        } else {
            null
        }
        else -> null
    }

    /**
     * 解包原生 JSON 数组（兼容协议适配器将嵌套数组序列化为 JSON 字符串的场景）。
     *
     * @param element 原始 JSON 元素。
     * @return 解析出的 [JsonArray]；既不是数组也不是合法数组 JSON 串时返回 `null`。
     */
    private fun unwrapJsonArray(element: JsonElement?): JsonArray? = when (element) {
        is JsonArray -> element
        is JsonPrimitive -> if (element.isString && element.content.trimStart().startsWith("[")) {
            runCatching { CanonicalJson.format.parseToJsonElement(element.content) as? JsonArray }.getOrNull()
        } else {
            null
        }
        else -> null
    }
}

package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AgentRawSourceCandidate
import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.BaseTableBooleanCell
import com.oruke.tagloom.core.model.BaseTableColumn
import com.oruke.tagloom.core.model.BaseTableRow
import com.oruke.tagloom.core.model.BaseTableScalarCell
import com.oruke.tagloom.core.model.BaseTableTextCell
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.CodeDiffBlockContent
import com.oruke.tagloom.core.model.ColumnBlockContent
import com.oruke.tagloom.core.model.ColumnsBlockContent
import com.oruke.tagloom.core.model.DatabaseBlockContent
import com.oruke.tagloom.core.model.DiagramBlockContent
import com.oruke.tagloom.core.model.DividerBlockContent
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.MathBlockContent
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.TabBlockContent
import com.oruke.tagloom.core.model.TabsBlockContent
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.TodoBlockContent
import com.oruke.tagloom.core.model.UnknownBlockContent
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.core.protocol.CanonicalJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 承载单次分页紧凑读取的结构化 JSON、来源候选与统计摘要。
 */
internal data class CompactNotePageResult(
    /** 返回给模型的紧凑 JSON 载荷（含分页元信息与带 `[#序号 blockId=...]` 锚点的 Markdown 正文）。 */
    val payload: JsonObject,
    /** 本页真实读取到的本地笔记段落来源候选。 */
    val sources: List<AgentRawSourceCandidate>,
    /** 本页实际返回的正文段落数量。 */
    val returnedBlocks: Int,
    /** 该笔记全部未删除活动段落总数。 */
    val totalBlocks: Int,
)

/**
 * 承载单篇笔记大纲读取结果。
 */
internal data class CompactNoteOutlineResult(
    /** 返回给模型的轻量元数据与标题大纲 JSON 载荷。 */
    val payload: JsonObject,
    /** 笔记标题/大纲级来源候选。 */
    val sources: List<AgentRawSourceCandidate>,
    /** 标题大纲条目数。 */
    val headingCount: Int,
    /** 全部活动段落总数。 */
    val totalBlocks: Int,
)

/**
 * 承载单篇笔记关键词精搜（含上下文窗口）的返回结果。
 */
internal data class CompactInNoteSearchResult(
    /** 返回给模型的匹配片段与上下文 JSON 载荷。 */
    val payload: JsonObject,
    /** 命中及上下文段落对应的真实来源候选。 */
    val sources: List<AgentRawSourceCandidate>,
    /** 命中段落条数。 */
    val matchCount: Int,
)

/**
 * 为内置 Agent 提供 Codex 风格的高信息密度笔记阅读器：
 *
 * 1. 将 `Note.blocks` 渲染为带 `[#<1-based序号> blockId=<id>]` 锚点的紧凑 Markdown，彻底取代冗余的原始 `RichText.runs` JSON；
 * 2. 支持 `offset` / `limit` 无损分页（默认每页 `80` 段，按字符预算自适应翻页返回精确 `nextOffset`），让长文档逐页完整读完；
 * 3. 提供 `buildOutline`、`formatLightHint` 与 `searchInNote(query, contextBlocks)` 支持渐进式长文探索。
 */
internal object DesktopAgentCompactReader {
    /** 默认单页读取段落数。 */
    const val DEFAULT_PAGE_LIMIT: Int = 80

    /** 单页读取段落上限。 */
    const val MAX_PAGE_LIMIT: Int = 200

    /** 短笔记直接内联的段落上限。 */
    const val SHORT_NOTE_INLINE_MAX_BLOCKS: Int = 28

    /** 短笔记直接内联的紧凑正文字符上限。 */
    const val SHORT_NOTE_INLINE_MAX_CHARS: Int = 2_400

    /**
     * 按 `offset` / `limit` 与字符上限分页读取单篇笔记的高信息密度 Markdown 内容。
     *
     * @param stored 已确认的权威笔记快照包装。
     * @param tagsById 当前工作区笔记类型目录。
     * @param offset 起始活动段落 0-based 偏移量。
     * @param limit 本页最大返回段落数（`1..200`，默认 `80`）。
     * @param maxContentChars 正文文本可用字符预算（防止超长代码块撑爆工具输出）。
     * @return 紧凑分页 JSON 载荷、来源候选与返回统计。
     */
    fun readPaginated(
        stored: DesktopStoredNote,
        tagsById: Map<TagId, TagDefinition>,
        offset: Int = 0,
        limit: Int = DEFAULT_PAGE_LIMIT,
        maxContentChars: Int = 28_000,
    ): CompactNotePageResult {
        val note = stored.snapshot.payload
        val revision = stored.snapshot.header.revision.externalText()
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        val totalBlocks = activeBlocks.size
        val safeOffset = offset.coerceIn(0, totalBlocks)
        val safeLimit = limit.coerceIn(1, MAX_PAGE_LIMIT)
        val effectiveCharCap = maxContentChars.coerceAtLeast(1_500)

        val contentBuilder = StringBuilder()
        val sources = mutableListOf<AgentRawSourceCandidate>()
        var consumed = 0

        for (idx in safeOffset until minOf(totalBlocks, safeOffset + safeLimit)) {
            val block = activeBlocks[idx]
            val line = renderAnchoredBlock(index1Based = idx + 1, block = block)
            if (consumed > 0 && contentBuilder.length + line.length + 1 > effectiveCharCap) {
                break
            }
            if (contentBuilder.isNotEmpty()) contentBuilder.append('\n')
            contentBuilder.append(line)
            consumed += 1
            val plain = block.extractPlainText().orEmpty().trim()
            if (plain.isNotEmpty()) {
                sources += AgentRawSourceCandidate(
                    noteId = stored.id,
                    noteTitle = note.title,
                    blockId = block.id,
                    revision = revision,
                    excerpt = plain.take(240),
                )
            }
        }
        if (sources.isEmpty()) {
            sources += AgentRawSourceCandidate(stored.id, note.title, null, revision, note.title)
        }

        val nextOffsetVal = safeOffset + consumed
        val hasMore = nextOffsetVal < totalBlocks
        val payload = buildJsonObject {
            put("noteId", stored.id.value)
            put("title", note.title)
            put("revision", revision)
            put("format", "compact")
            put("noteTypes", buildNoteTypeNamesArray(note.directTagIds, tagsById))
            put("properties", buildPropertiesJson(note.propertyValues))
            put("totalBlocks", totalBlocks)
            put("offset", safeOffset)
            put("returnedBlocks", consumed)
            put("hasMore", hasMore)
            put("nextOffset", if (hasMore) JsonPrimitive(nextOffsetVal) else JsonNull)
            put("content", contentBuilder.toString())
        }
        return CompactNotePageResult(
            payload = payload,
            sources = sources,
            returnedBlocks = consumed,
            totalBlocks = totalBlocks,
        )
    }

    /**
     * 按 `offset` / `limit` 与字符上限分页读取单篇笔记的精确底层原生 `Block` + `RichText.runs` JSON 数组（`format="blocks"`）。
     *
     * 专供 Agent 在执行细粒度样式修改、编辑 `callout` / `tabs` / `base-table` 之前无损查看真实底层结构。
     *
     * @param stored 已确认权威笔记快照包装。
     * @param tagsById 当前工作区笔记类型目录。
     * @param offset 起始活动段落 0-based 偏移量。
     * @param limit 本页最大返回段落数（`1..200`，默认 `80`）。
     * @param maxContentChars 序列化 JSON 字符预算保护上限。
     * @return 精确底层块分页 JSON 载荷、来源候选与返回统计。
     */
    fun readPaginatedBlocks(
        stored: DesktopStoredNote,
        tagsById: Map<TagId, TagDefinition>,
        offset: Int = 0,
        limit: Int = DEFAULT_PAGE_LIMIT,
        maxContentChars: Int = 28_000,
    ): CompactNotePageResult {
        val note = stored.snapshot.payload
        val revision = stored.snapshot.header.revision.externalText()
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        val totalBlocks = activeBlocks.size
        val safeOffset = offset.coerceIn(0, totalBlocks)
        val safeLimit = limit.coerceIn(1, MAX_PAGE_LIMIT)
        val effectiveCharCap = maxContentChars.coerceAtLeast(2_000)

        val encodedBlocks = mutableListOf<kotlinx.serialization.json.JsonElement>()
        val sources = mutableListOf<AgentRawSourceCandidate>()
        var accumulatedChars = 0
        var consumed = 0

        for (idx in safeOffset until minOf(totalBlocks, safeOffset + safeLimit)) {
            val block = activeBlocks[idx]
            val jsonEl = CanonicalJson.format.encodeToJsonElement(Block.serializer(), block)
            val serializedLen = jsonEl.toString().length + 2
            if (consumed > 0 && accumulatedChars + serializedLen > effectiveCharCap) {
                break
            }
            encodedBlocks += jsonEl
            accumulatedChars += serializedLen
            consumed += 1
            val plain = block.extractPlainText().orEmpty().trim()
            if (plain.isNotEmpty()) {
                sources += AgentRawSourceCandidate(
                    noteId = stored.id,
                    noteTitle = note.title,
                    blockId = block.id,
                    revision = revision,
                    excerpt = plain.take(240),
                )
            }
        }
        if (sources.isEmpty()) {
            sources += AgentRawSourceCandidate(stored.id, note.title, null, revision, note.title)
        }

        val nextOffsetVal = safeOffset + consumed
        val hasMore = nextOffsetVal < totalBlocks
        val payload = buildJsonObject {
            put("noteId", stored.id.value)
            put("title", note.title)
            put("revision", revision)
            put("format", "blocks")
            put("noteTypes", buildNoteTypeNamesArray(note.directTagIds, tagsById))
            put("properties", buildPropertiesJson(note.propertyValues))
            put("totalBlocks", totalBlocks)
            put("offset", safeOffset)
            put("returnedBlocks", consumed)
            put("hasMore", hasMore)
            put("nextOffset", if (hasMore) JsonPrimitive(nextOffsetVal) else JsonNull)
            put("blocks", JsonArray(encodedBlocks))
        }
        return CompactNotePageResult(
            payload = payload,
            sources = sources,
            returnedBlocks = consumed,
            totalBlocks = totalBlocks,
        )
    }

    /**
     * 提取单篇笔记的轻量元数据与全部标题大纲（无标题时回退前 3 段简短预览）。
     *
     * @param stored 目标权威笔记快照包装。
     * @param tagsById 当前工作区笔记类型目录。
     * @return 结构化大纲 JSON 载荷与来源候选。
     */
    fun buildOutline(
        stored: DesktopStoredNote,
        tagsById: Map<TagId, TagDefinition>,
    ): CompactNoteOutlineResult {
        val note = stored.snapshot.payload
        val revision = stored.snapshot.header.revision.externalText()
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        val headings = mutableListOf<JsonObject>()
        val sources = mutableListOf<AgentRawSourceCandidate>()

        activeBlocks.forEachIndexed { idx, block ->
            val heading = block.content as? HeadingBlockContent ?: return@forEachIndexed
            val text = heading.richText.plainText.trim()
            if (text.isEmpty()) return@forEachIndexed
            headings += buildJsonObject {
                put("index", idx + 1)
                put("offset", idx)
                put("blockId", block.id.value)
                put("level", heading.level)
                put("text", text.take(180))
            }
            if (sources.size < 16) {
                sources += AgentRawSourceCandidate(stored.id, note.title, block.id, revision, text.take(180))
            }
        }
        val previews = if (headings.isEmpty()) {
            activeBlocks.mapIndexedNotNull { idx, block ->
                val text = block.extractPlainText().orEmpty().trim()
                if (text.isEmpty()) {
                    null
                } else {
                    buildJsonObject {
                        put("index", idx + 1)
                        put("offset", idx)
                        put("blockId", block.id.value)
                        put("preview", text.take(120))
                    }
                }
            }.take(4)
        } else {
            emptyList()
        }
        if (sources.isEmpty()) {
            sources += AgentRawSourceCandidate(stored.id, note.title, null, revision, note.title)
        }

        val payload = buildJsonObject {
            put("noteId", stored.id.value)
            put("title", note.title)
            put("revision", revision)
            put("noteTypes", buildNoteTypeNamesArray(note.directTagIds, tagsById))
            put("properties", buildPropertiesJson(note.propertyValues))
            put("totalBlocks", activeBlocks.size)
            put("outline", JsonArray(headings))
            if (previews.isNotEmpty()) {
                put("openingPreviews", JsonArray(previews))
            }
            put("hint", "如需阅读具体章节，可调用 get_note(noteId, offset, limit) 或 search_in_note(noteId, query)。")
        }
        return CompactNoteOutlineResult(
            payload = payload,
            sources = sources,
            headingCount = headings.size,
            totalBlocks = activeBlocks.size,
        )
    }

    /**
     * 生成单篇笔记的紧凑文本轻量定位提示（供当前打开笔记提示与超长 `@` 笔记懒加载注入使用）。
     *
     * @param stored 目标笔记快照包装。
     * @param tagsById 笔记类型目录。
     * @return 仅包含元数据与标题大纲的轻量提示文本（绝不含整篇正文）。
     */
    fun formatLightHint(
        stored: DesktopStoredNote,
        tagsById: Map<TagId, TagDefinition>,
    ): String {
        val note = stored.snapshot.payload
        val revision = stored.snapshot.header.revision.externalText()
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        val typeNames = note.directTagIds.mapNotNull { tagsById[it]?.name }.distinct()
        val typePart = if (typeNames.isNotEmpty()) "，笔记类型=${typeNames.joinToString("/")}" else ""
        return buildString {
            appendLine("- 笔记：《${note.title}》(noteId=${stored.id.value}, revision=$revision$typePart, 共 ${activeBlocks.size} 段)")
            val headings = activeBlocks.mapIndexedNotNull { idx, block ->
                val h = block.content as? HeadingBlockContent ?: return@mapIndexedNotNull null
                val text = h.richText.plainText.trim().take(100)
                if (text.isEmpty()) null else "  [#${idx + 1} offset=$idx blockId=${block.id.value}] ${"#".repeat(h.level)} $text"
            }
            if (headings.isNotEmpty()) {
                appendLine("  标题大纲（可用 get_note(offset, limit) 或 search_in_note 按需精读）：")
                headings.take(18).forEach(::appendLine)
                if (headings.size > 18) {
                    appendLine("  …（其余 ${headings.size - 18} 个标题可调用 get_note_outline 查看）")
                }
            } else {
                appendLine("  （无显式标题，可调用 get_note(noteId=\"${stored.id.value}\", offset=0, limit=80) 或 search_in_note 按需读取）")
            }
        }.trim()
    }

    /**
     * 判断单篇笔记是否足够短小以直接内联紧凑 Markdown 正文（否则返回轻量元数据 + 大纲由工具按需分页读取）。
     *
     * @param stored 目标笔记快照包装。
     * @return 若紧凑正文在短文内联预算内则返回格式化正文及来源；否则返回 `null`。
     */
    fun renderShortNoteInlineOrNull(stored: DesktopStoredNote): Pair<String, List<AgentRawSourceCandidate>>? {
        val note = stored.snapshot.payload
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        if (activeBlocks.size > SHORT_NOTE_INLINE_MAX_BLOCKS) return null
        val revision = stored.snapshot.header.revision.externalText()
        val sb = StringBuilder()
        val sources = mutableListOf<AgentRawSourceCandidate>()
        for (idx in activeBlocks.indices) {
            val block = activeBlocks[idx]
            val line = renderAnchoredBlock(idx + 1, block)
            if (sb.length + line.length + 1 > SHORT_NOTE_INLINE_MAX_CHARS) {
                return null
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
            val plain = block.extractPlainText().orEmpty().trim()
            if (plain.isNotEmpty()) {
                sources += AgentRawSourceCandidate(stored.id, note.title, block.id, revision, plain.take(240))
            }
        }
        if (sources.isEmpty()) {
            sources += AgentRawSourceCandidate(stored.id, note.title, null, revision, note.title)
        }
        return sb.toString() to sources
    }

    /**
     * 在单篇笔记内按关键词精准搜索并返回合并后的上下文段落窗口（类似 `rg -C N`）。
     *
     * @param stored 目标笔记快照包装。
     * @param query 搜索关键词（支持多词空格分隔）。
     * @param contextBlocks 每个命中点前后附带的上下文段落数（`0..10`，默认 `2`）。
     * @param maxContentChars 输出文本字符预算保护。
     * @return 结构化匹配窗口 JSON 与来源候选。
     */
    fun searchInNote(
        stored: DesktopStoredNote,
        query: String,
        contextBlocks: Int = 2,
        maxContentChars: Int = 24_000,
    ): CompactInNoteSearchResult {
        val note = stored.snapshot.payload
        val revision = stored.snapshot.header.revision.externalText()
        val activeBlocks = note.blocks.filterNot(Block::deleted)
        val trimmedQuery = query.trim()
        val safeContext = contextBlocks.coerceIn(0, 10)
        val tokens = trimmedQuery.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }.map { it.lowercase() }

        // 先尝试整串/全词命中，若无命中则降级任意词命中，提升长文定位成功率
        var matchedIndices = activeBlocks.indices.filter { idx ->
            val text = activeBlocks[idx].extractPlainText().orEmpty().lowercase()
            text.isNotEmpty() && (text.contains(trimmedQuery.lowercase()) || tokens.all { token -> text.contains(token) })
        }
        if (matchedIndices.isEmpty() && tokens.size > 1) {
            matchedIndices = activeBlocks.indices.filter { idx ->
                val text = activeBlocks[idx].extractPlainText().orEmpty().lowercase()
                text.isNotEmpty() && tokens.any { token -> text.contains(token) }
            }
        }

        val mergedRanges = mergeContextRanges(matchedIndices, activeBlocks.size, safeContext)
        val snippets = mutableListOf<JsonObject>()
        val sources = mutableListOf<AgentRawSourceCandidate>()
        var totalChars = 0
        val effectiveCap = maxContentChars.coerceAtLeast(1_500)

        for (range in mergedRanges) {
            val chunk = StringBuilder()
            for (idx in range.first..range.last) {
                val block = activeBlocks[idx]
                val marker = if (idx in matchedIndices) "* " else "  "
                val line = marker + renderAnchoredBlock(idx + 1, block)
                if (chunk.isNotEmpty()) chunk.append('\n')
                chunk.append(line)
                if (idx in matchedIndices) {
                    val plain = block.extractPlainText().orEmpty().trim()
                    if (plain.isNotEmpty()) {
                        sources += AgentRawSourceCandidate(stored.id, note.title, block.id, revision, plain.take(240))
                    }
                }
            }
            if (snippets.isNotEmpty() && totalChars + chunk.length > effectiveCap) {
                break
            }
            totalChars += chunk.length
            snippets += buildJsonObject {
                put("startIndex", range.first + 1)
                put("endIndex", range.last + 1)
                put("startOffset", range.first)
                put("content", chunk.toString())
            }
        }

        val payload = buildJsonObject {
            put("noteId", stored.id.value)
            put("title", note.title)
            put("revision", revision)
            put("query", trimmedQuery)
            put("totalBlocks", activeBlocks.size)
            put("matchCount", matchedIndices.size)
            put("windows", JsonArray(snippets))
        }
        return CompactInNoteSearchResult(
            payload = payload,
            sources = sources,
            matchCount = matchedIndices.size,
        )
    }

    /**
     * 将单个活动 `Block` 渲染为带 `[#<1-based序号> blockId=<id>]` 锚点的高信息密度紧凑 Markdown 行。
     *
     * @param index1Based 从 1 开始的段落序号。
     * @param block 活动段落对象。
     * @return 单行或多行（代码块/表格）紧凑 Markdown 文本。
     */
    fun renderAnchoredBlock(index1Based: Int, block: Block): String {
        val anchor = "[#$index1Based blockId=${block.id.value}]"
        return when (val content = block.content) {
            is HeadingBlockContent -> "$anchor ${"#".repeat(content.level)} ${content.richText.plainText.trim()}"
            is TodoBlockContent -> {
                val box = if (content.checked) "[x]" else "[ ]"
                "$anchor - $box ${content.richText.plainText.trim()}"
            }
            is CodeBlockContent -> {
                val lang = content.language.orEmpty().trim()
                "$anchor ```$lang\n${content.text}\n```"
            }
            is RichTextBlockContent -> {
                val text = content.richText.plainText.trim()
                when (block.type) {
                    BlockTypes.BULLETED_LIST -> "$anchor - $text"
                    BlockTypes.NUMBERED_LIST -> "$anchor 1. $text"
                    BlockTypes.QUOTE -> "$anchor > $text"
                    else -> "$anchor $text"
                }
            }
            DividerBlockContent -> "$anchor ---"
            is AttachmentBlockContent -> {
                val cap = content.caption.plainText.trim()
                val capPart = if (cap.isNotEmpty()) " ($cap)" else ""
                "$anchor [附件: ${content.fileName}$capPart]"
            }
            is NoteReferenceBlockContent -> {
                val blkPart = content.blockId?.value?.let { "#$it" }.orEmpty()
                "$anchor [关联笔记: noteId=${content.noteId.value}$blkPart]"
            }
            TabsBlockContent -> "$anchor [标签页容器]"
            is TabBlockContent -> "$anchor [页签: ${content.title.plainText.trim()}]"
            is CalloutBlockContent -> {
                val title = content.title.plainText.trim()
                val titlePart = if (title.isNotEmpty()) " $title" else ""
                "$anchor [提示卡片(${content.tone})$titlePart]"
            }
            is DiagramBlockContent -> {
                val cap = content.caption.plainText.trim()
                val capPart = if (cap.isNotEmpty()) " $cap" else ""
                "$anchor [图表(${content.engine})$capPart]\n```${content.engine}\n${content.source}\n```"
            }
            is MathBlockContent -> {
                val cap = content.caption.plainText.trim()
                val capPart = if (cap.isNotEmpty()) " ($cap)" else ""
                "$anchor [公式$capPart] $$ ${content.expression} $$"
            }
            ColumnsBlockContent -> "$anchor [多栏容器]"
            is ColumnBlockContent -> "$anchor [分栏(weight=${content.weight})]"
            is CodeDiffBlockContent -> {
                val lang = content.language.orEmpty().trim()
                "$anchor [代码对比${if (lang.isNotEmpty()) "($lang)" else ""}]\n--- ${content.beforeLabel ?: "before"}\n${content.before}\n+++ ${content.afterLabel ?: "after"}\n${content.after}"
            }
            is DatabaseBlockContent -> "$anchor [嵌入数据库: databaseId=${content.databaseId.value}]"
            is BaseTableBlockContent -> renderCompactTable(anchor, content)
            is UnknownBlockContent -> "$anchor [未知块类型: ${block.type}]"
        }
    }

    /** 将内嵌 `BaseTableBlockContent` 压缩渲染为可读 Markdown 表格摘要。 */
    private fun renderCompactTable(anchor: String, table: BaseTableBlockContent): String {
        val activeCols = table.columns.filterNot(BaseTableColumn::deleted)
        val activeRows = table.rows.filterNot(BaseTableRow::deleted)
        val title = table.title.plainText.trim()
        return buildString {
            append("$anchor [表格${if (title.isNotEmpty()) ": $title" else ""} · ${activeRows.size} 行]")
            if (activeCols.isNotEmpty()) {
                append('\n')
                append("| ").append(activeCols.joinToString(" | ") { it.name.plainText.trim().ifEmpty { it.columnId.value } }).append(" |")
                activeRows.take(20).forEach { row ->
                    append('\n')
                    val cells = activeCols.joinToString(" | ") { col ->
                        when (val cell = row.cells[col.columnId]) {
                            is BaseTableTextCell -> cell.richText.plainText.trim().replace("\n", " ")
                            is BaseTableScalarCell -> cell.value.trim()
                            is BaseTableBooleanCell -> if (cell.value) "是" else "否"
                            else -> ""
                        }
                    }
                    append("| $cells |")
                }
                if (activeRows.size > 20) {
                    append("\n…（其余 ${activeRows.size - 20} 行略）")
                }
            }
        }
    }

    /** 合并重叠或相邻的命中上下文索引区间。 */
    private fun mergeContextRanges(
        matchedIndices: List<Int>,
        totalSize: Int,
        contextBlocks: Int,
    ): List<IntRange> {
        if (matchedIndices.isEmpty() || totalSize <= 0) return emptyList()
        val ranges = mutableListOf<IntRange>()
        for (hit in matchedIndices) {
            val start = (hit - contextBlocks).coerceAtLeast(0)
            val end = (hit + contextBlocks).coerceAtMost(totalSize - 1)
            val last = ranges.lastOrNull()
            if (last != null && start <= last.last + 1) {
                ranges[ranges.lastIndex] = last.first..maxOf(last.last, end)
            } else {
                ranges += start..end
            }
        }
        return ranges
    }

    /** 将笔记类型 ID 列表解析为可读名称 JSON 数组。 */
    private fun buildNoteTypeNamesArray(
        directTagIds: List<TagId>,
        tagsById: Map<TagId, TagDefinition>,
    ): JsonArray = JsonArray(
        directTagIds.mapNotNull { id -> tagsById[id]?.name?.let(::JsonPrimitive) },
    )

    /** 提取结构化属性键值紧凑 JSON 对象。 */
    private fun buildPropertiesJson(
        propertyValues: Map<com.oruke.tagloom.core.model.PropertyId, com.oruke.tagloom.core.model.NotePropertyValue>,
    ): JsonObject = buildJsonObject {
        propertyValues.forEach { (propId, propVal) ->
            put(propId.value, propVal.value)
        }
    }

    /** 空白分词正则。 */
    private val WHITESPACE_REGEX: Regex = Regex("\\s+")
}

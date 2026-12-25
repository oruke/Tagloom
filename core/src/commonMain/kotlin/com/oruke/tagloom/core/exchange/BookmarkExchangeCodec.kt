package com.oruke.tagloom.core.exchange

import com.oruke.tagloom.core.model.LinkNotePolicy
import com.oruke.tagloom.core.model.LinkUrl
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionTree
import com.oruke.tagloom.core.model.SemanticColorTokens
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/**
 * 表示一条与浏览器书签 HTML / JSON 互通的扁平书签记录。
 */
@Serializable
data class BookmarkExchangeEntry(
    /** 书签标题。 */
    val title: String,
    /** 原始或规范化网址。 */
    val url: String,
    /** 由外到内的书签文件夹层级路径（映射为 `链接.分组` 层级选项）。 */
    val folderPath: List<String> = emptyList(),
    /** 可选简介说明。 */
    val description: String = "",
)

/**
 * 表示 Tagloom 结构化书签 JSON 交换包。
 */
@Serializable
data class TagloomBookmarkExchangeBundle(
    /** 固定协议格式标识。 */
    val format: String = FORMAT_ID,
    /** 交换包协议版本。 */
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    /** 导出时间戳（UTC ISO-8601）。 */
    val exportedAt: String,
    /** 书签条目列表。 */
    val bookmarks: List<BookmarkExchangeEntry>,
) {
    companion object {
        /** 书签 JSON 交换包标识。 */
        const val FORMAT_ID: String = "tagloom-bookmarks-bundle"

        /** 当前书签 JSON 协议版本。 */
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

/**
 * 描述待新建的书签链接条目（已绑定到解析好的分组选项 ID）。
 */
data class PlannedBookmarkCreation(
    /** 规范化后的合法网址。 */
    val canonicalUrl: String,
    /** 书签标题。 */
    val title: String,
    /** 可选书签描述。 */
    val description: String,
    /** 解析映射后的 `链接.分组` 选项 ID；根目录为空。 */
    val groupOptionId: String?,
)

/**
 * 描述一次书签导入的完整规划（分组树增量 + 待新建链接 + 跳过重复统计）。
 */
data class BookmarkImportPlan(
    /** 若有新增书签文件夹，返回更新后的 `链接.分组` 属性定义；无需新增时为 `null`。 */
    val updatedGroupProperty: PropertyDefinition?,
    /** 去重后待创建的链接笔记清单。 */
    val linksToCreate: List<PlannedBookmarkCreation>,
    /** 已有重复链接但此前未分组、可按需补充分组的 `(noteId, groupOptionId)` 列表。 */
    val existingGroupBackfills: List<Pair<ObjectId, String>>,
    /** 因 URL 已存在而跳过的重复书签数量。 */
    val skippedDuplicateCount: Int,
    /** 因非 http/https（如 `javascript:` / `chrome://`）忽略的无效书签数量。 */
    val invalidUrlCount: Int,
)

/**
 * 提供 Chrome / Edge / Firefox 标准 Netscape Bookmark HTML 与结构化 JSON 的纯跨平台双向编解码。
 */
object BookmarkExchangeCodec {
    /** 书签 JSON 编解码器。 */
    private val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /** 匹配 Netscape 书签 HTML 中的关键标签令牌（`<DL>`, `</DL>`, `<H3>...</H3>`, `<A ...>...</A>`, `<DD>...`）。 */
    private val htmlTokenRegex: Regex = Regex(
        pattern = """(?is)(</?dl\b[^>]*>|<h3\b[^>]*>(.*?)</h3\s*>|<a\b([^>]*)>(.*?)</a\s*>|<dd\b[^>]*>([^<\r\n]*))""",
    )

    /** 匹配 HTML `<A>` 标签中的 `HREF` 属性值。 */
    private val hrefAttrRegex: Regex = Regex(
        pattern = """(?is)\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""",
    )

    /**
     * 自动识别 JSON 或 Netscape Bookmark HTML 并解析为统一书签条目列表。
     *
     * @param rawText 原始文本。
     * @return 解析得到的书签列表。
     */
    fun parseAuto(rawText: String): List<BookmarkExchangeEntry> {
        val trimmed = rawText.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            parseJson(trimmed)
        } else {
            parseNetscapeHtml(trimmed)
        }
    }

    /**
     * 解析标准 Netscape Bookmark HTML 文件，保留任意深度的文件夹嵌套路径与 `<DD>` 说明。
     *
     * @param html Chrome / Edge / Firefox / Safari 导出的书签 HTML 文本。
     * @return 按出现顺序提取的书签条目列表。
     */
    fun parseNetscapeHtml(html: String): List<BookmarkExchangeEntry> {
        val folderStack = mutableListOf<String?>()
        var pendingFolder: String? = null
        val results = mutableListOf<BookmarkExchangeEntry>()

        htmlTokenRegex.findAll(html).forEach { match ->
            val token = match.groupValues[1]
            val lower = token.lowercase()
            when {
                lower.startsWith("<dl") -> {
                    folderStack += pendingFolder
                    pendingFolder = null
                }

                lower.startsWith("</dl") -> {
                    if (folderStack.isNotEmpty()) folderStack.removeAt(folderStack.lastIndex)
                    pendingFolder = null
                }

                lower.startsWith("<h3") -> {
                    pendingFolder = decodeHtmlEntities(stripHtmlTags(match.groupValues[2])).trim()
                        .takeIf(String::isNotEmpty)
                }

                lower.startsWith("<a") -> {
                    val attrs = match.groupValues[3]
                    val hrefMatch = hrefAttrRegex.find(attrs)
                    val rawHref = hrefMatch?.let { m ->
                        m.groupValues[1].ifEmpty { m.groupValues[2].ifEmpty { m.groupValues[3] } }
                    }?.let(::decodeHtmlEntities)?.trim().orEmpty()
                    val title = decodeHtmlEntities(stripHtmlTags(match.groupValues[4])).trim()
                    if (rawHref.isNotEmpty()) {
                        results += BookmarkExchangeEntry(
                            title = title.ifEmpty { rawHref },
                            url = rawHref,
                            folderPath = folderStack.filterNotNull(),
                        )
                    }
                    pendingFolder = null
                }

                lower.startsWith("<dd") -> {
                    val desc = decodeHtmlEntities(match.groupValues[5]).trim()
                    if (desc.isNotEmpty() && results.isNotEmpty() && results.last().description.isEmpty()) {
                        results[results.lastIndex] = results.last().copy(description = desc)
                    }
                }
            }
        }
        return results
    }

    /**
     * 解析结构化书签 JSON 文本（支持完整交换包或直接数组）。
     *
     * @param rawJson JSON 文本。
     * @return 书签条目列表。
     */
    fun parseJson(rawJson: String): List<BookmarkExchangeEntry> {
        val trimmed = rawJson.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.startsWith("[")) {
            json.decodeFromString<List<BookmarkExchangeEntry>>(trimmed)
        } else {
            val bundle = json.decodeFromString(TagloomBookmarkExchangeBundle.serializer(), trimmed)
            require(bundle.format == TagloomBookmarkExchangeBundle.FORMAT_ID) { "bookmark-bundle-invalid-format" }
            require(bundle.schemaVersion == TagloomBookmarkExchangeBundle.CURRENT_SCHEMA_VERSION) {
                "bookmark-bundle-unsupported-version"
            }
            bundle.bookmarks
        }
    }

    /**
     * 从工作区链接笔记集合提取结构化书签条目列表，保留完整分组层级路径。
     *
     * @param linkNotes 工作区中的链接笔记集合。
     * @param groupProperty 链接分组属性定义（用于还原层级文件夹路径）。
     * @return 按分组路径与标题有序排列的书签列表。
     */
    fun extractFromLinkNotes(
        linkNotes: List<Note>,
        groupProperty: PropertyDefinition?,
    ): List<BookmarkExchangeEntry> = linkNotes
        .filter { LinkNoteSchemas.TYPE_ID in it.directTagIds }
        .mapNotNull { note ->
            val url = LinkNotePolicy.address(note)?.value ?: return@mapNotNull null
            val groupId = (note.propertyValues[LinkNoteSchemas.GROUP_ID]?.value as? JsonPrimitive)?.content
            val folderPath = if (groupProperty != null && !groupId.isNullOrBlank()) {
                PropertyOptionTree.path(groupProperty.options, groupId).map { it.label }
            } else {
                emptyList()
            }
            BookmarkExchangeEntry(
                title = note.title.trim().ifEmpty { url },
                url = url,
                folderPath = folderPath,
                description = LinkNotePolicy.description(note).trim(),
            )
        }
        .sortedWith(compareBy<BookmarkExchangeEntry> { it.folderPath.joinToString("/") }.thenBy { it.title.lowercase() })

    /**
     * 将书签列表编码为标准 Netscape Bookmark HTML（可直接导入 Chrome / Edge / Firefox）。
     *
     * @param bookmarks 待导出书签条目。
     * @param rootTitle 书签文档根标题。
     * @return 标准 UTF-8 HTML 文本。
     */
    fun exportNetscapeHtml(
        bookmarks: List<BookmarkExchangeEntry>,
        rootTitle: String = "Tagloom Bookmarks",
    ): String {
        val rootNode = FolderTreeNode(name = rootTitle)
        bookmarks.forEach { entry ->
            var cursor = rootNode
            entry.folderPath.filter(String::isNotBlank).forEach { segment ->
                cursor = cursor.children.getOrPut(segment) { FolderTreeNode(name = segment) }
            }
            cursor.entries += entry
        }

        val sb = StringBuilder()
        sb.appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
        sb.appendLine("<!-- This is an automatically generated file. -->")
        sb.appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
        sb.appendLine("<TITLE>${escapeHtml(rootTitle)}</TITLE>")
        sb.appendLine("<H1>${escapeHtml(rootTitle)}</H1>")
        sb.appendLine("<DL><p>")
        writeFolderNode(sb, rootNode, indent = "    ")
        sb.appendLine("</DL><p>")
        return sb.toString()
    }

    /**
     * 将书签列表编码为 Tagloom 结构化 JSON 交换包。
     *
     * @param bookmarks 待导出书签条目。
     * @param exportedAt UTC ISO-8601 导出时间。
     * @return 带缩进的 JSON 文本。
     */
    fun exportJson(
        bookmarks: List<BookmarkExchangeEntry>,
        exportedAt: String,
    ): String = json.encodeToString(
        TagloomBookmarkExchangeBundle.serializer(),
        TagloomBookmarkExchangeBundle(
            exportedAt = exportedAt,
            bookmarks = bookmarks,
        ),
    )

    /**
     * 基于现有分组树与已有链接笔记规划本次书签导入：自动创建缺失层级分组、按规范化 URL 去重。
     *
     * @param entries 待导入书签条目。
     * @param existingGroupProperty 当前 `链接.分组` 属性定义。
     * @param existingLinkNotes 工作区已有链接笔记 `(objectId, note)` 列表。
     * @param idFactory 为新分组选项生成不透明 ID 的工厂。
     * @return 可直接顺序落盘的 [BookmarkImportPlan]。
     */
    fun planImport(
        entries: List<BookmarkExchangeEntry>,
        existingGroupProperty: PropertyDefinition,
        existingLinkNotes: List<Pair<ObjectId, Note>>,
        idFactory: () -> String,
    ): BookmarkImportPlan {
        val options = existingGroupProperty.options.toMutableList()
        var groupMutated = false

        val existingByUrl = linkedMapOf<String, Pair<ObjectId, Note>>()
        existingLinkNotes.forEach { pair ->
            val url = LinkNotePolicy.address(pair.second)?.value
            if (url != null) existingByUrl.putIfAbsent(url, pair)
        }

        val plannedUrls = hashSetOf<String>()
        val toCreate = mutableListOf<PlannedBookmarkCreation>()
        val backfills = mutableListOf<Pair<ObjectId, String>>()
        val backfilledNoteIds = hashSetOf<ObjectId>()
        var skippedDuplicates = 0
        var invalidUrls = 0

        entries.forEach { entry ->
            val parsedUrl = LinkUrl.parse(entry.url)
            if (parsedUrl == null) {
                invalidUrls += 1
                return@forEach
            }
            val canonical = parsedUrl.value
            val groupId = ensureFolderPath(
                path = entry.folderPath,
                options = options,
                idFactory = idFactory,
                onAdded = { groupMutated = true },
            )
            val existing = existingByUrl[canonical]
            if (existing != null) {
                skippedDuplicates += 1
                val existingGroup = (existing.second.propertyValues[LinkNoteSchemas.GROUP_ID]?.value as? JsonPrimitive)?.content
                if (existingGroup.isNullOrBlank() && groupId != null && backfilledNoteIds.add(existing.first)) {
                    backfills += existing.first to groupId
                }
                return@forEach
            }
            if (!plannedUrls.add(canonical)) {
                skippedDuplicates += 1
                return@forEach
            }
            toCreate += PlannedBookmarkCreation(
                canonicalUrl = canonical,
                title = entry.title.trim().ifEmpty { canonical },
                description = entry.description.trim(),
                groupOptionId = groupId,
            )
        }

        return BookmarkImportPlan(
            updatedGroupProperty = if (groupMutated) {
                existingGroupProperty.copy(hierarchical = true, options = options)
            } else {
                null
            },
            linksToCreate = toCreate,
            existingGroupBackfills = backfills,
            skippedDuplicateCount = skippedDuplicates,
            invalidUrlCount = invalidUrls,
        )
    }

    /** 递归确保书签文件夹路径映射到层级选项树，返回末级选项 ID。 */
    private fun ensureFolderPath(
        path: List<String>,
        options: MutableList<PropertyOption>,
        idFactory: () -> String,
        onAdded: () -> Unit,
    ): String? {
        var parentId: String? = null
        path.map(String::trim).filter(String::isNotEmpty).forEach { segment ->
            val existing = options.firstOrNull { opt ->
                opt.parentOptionId == parentId && opt.label.equals(segment, ignoreCase = true)
            }
            if (existing != null) {
                parentId = existing.id
            } else {
                val created = PropertyOption(
                    id = "bm-group-${idFactory()}",
                    label = segment.take(80),
                    colorToken = SemanticColorTokens.nextAutoColorToken(options.map(PropertyOption::colorToken)),
                    parentOptionId = parentId,
                )
                options += created
                onAdded()
                parentId = created.id
            }
        }
        return parentId
    }

    /** 递归写入 Netscape HTML 书签文件夹与链接节点。 */
    private fun writeFolderNode(sb: StringBuilder, node: FolderTreeNode, indent: String) {
        node.entries.forEach { entry ->
            sb.appendLine("$indent<DT><A HREF=\"${escapeHtml(entry.url)}\">${escapeHtml(entry.title)}</A>")
            if (entry.description.isNotBlank()) {
                sb.appendLine("$indent<DD>${escapeHtml(entry.description)}")
            }
        }
        node.children.values.forEach { child ->
            sb.appendLine("$indent<DT><H3>${escapeHtml(child.name)}</H3>")
            sb.appendLine("$indent<DL><p>")
            writeFolderNode(sb, child, "$indent    ")
            sb.appendLine("$indent</DL><p>")
        }
    }

    /** 去除 HTML 文本中的内联子标签。 */
    private fun stripHtmlTags(raw: String): String = raw.replace(Regex("<[^>]+>"), "")

    /** 还原常见 HTML 命名实体与十进制/十六进制字符实体。 */
    private fun decodeHtmlEntities(raw: String): String = raw
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace(Regex("&#x([0-9a-fA-F]+);")) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
        }
        .replace(Regex("&#([0-9]+);")) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
        }

    /** 对 HTML 属性和文本内容做最小安全转义。 */
    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    /** 内部用于 HTML 导出构造层级文件夹树的节点。 */
    private class FolderTreeNode(
        /** 文件夹显示名称。 */
        val name: String,
        /** 当前文件夹直属书签。 */
        val entries: MutableList<BookmarkExchangeEntry> = mutableListOf(),
        /** 保序子文件夹映射。 */
        val children: LinkedHashMap<String, FolderTreeNode> = linkedMapOf(),
    )
}

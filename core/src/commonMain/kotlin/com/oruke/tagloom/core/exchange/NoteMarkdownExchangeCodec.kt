package com.oruke.tagloom.core.exchange

import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.core.markdown.MarkdownImportOptions
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteNormalizer
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOptionTree
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 表示一篇已编码为带 Frontmatter 的 Markdown 文件条目，供批量 ZIP 导出使用。
 */
data class ExportedMarkdownFile(
    /** 已去重且脱敏的文件名（含 `.md` 后缀）。 */
    val fileName: String,
    /** 包含 YAML Frontmatter 与扩展 Markdown 正文的完整 UTF-8 内容。 */
    val content: String,
)

/**
 * 表示从外部 Markdown 文件解析得到的待写入新笔记计划。
 */
data class ImportedMarkdownNotePlan(
    /** 已规范化且可直接持久化的新 [Note] 对象。 */
    val note: Note,
    /** Frontmatter 中提及但当前普通 `#标签` 目录尚未收录的标签显示名。 */
    val missingOrdinaryTags: List<String>,
    /** Frontmatter 中未能匹配到工作区属性定义而被忽略的属性名。 */
    val unmatchedProperties: List<String>,
    /** Markdown 正文解析产生的非阻断警告。 */
    val warnings: List<String>,
)

/**
 * 提供笔记与带 YAML Frontmatter Markdown 之间的纯跨平台导入导出编解码。
 */
object NoteMarkdownExchangeCodec {
    /**
     * 将单篇笔记导出为带 YAML Frontmatter 的 Tagloom 扩展 Markdown，保留类型、置顶、普通标签与属性元数据。
     *
     * @param note 待导出笔记。
     * @param tags 工作区超级标签目录。
     * @param properties 工作区属性定义目录。
     * @return 完整 UTF-8 Markdown 文本。
     */
    fun exportWithFrontmatter(
        note: Note,
        tags: List<TagDefinition>,
        properties: List<PropertyDefinition>,
    ): String {
        val tagsById = tags.associateBy { it.id }
        val propsById = properties.associateBy { it.id }
        val body = MarkdownCodec.export(note, MarkdownExportMode.TAGLOOM_EXTENDED).markdown
        val frontmatterLines = mutableListOf<String>()
        frontmatterLines += "---"
        if (note.title.isNotBlank()) {
            frontmatterLines += "title: ${quoteYamlScalar(note.title)}"
        }
        val primaryType = note.directTagIds.firstOrNull { it != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
            ?.let { tagsById[it]?.name }
        if (!primaryType.isNullOrBlank()) {
            frontmatterLines += "type: ${quoteYamlScalar(primaryType)}"
        }
        if (note.pinned) {
            frontmatterLines += "pinned: true"
        }

        // 普通 #标签 单独输出到顶层 tags 字段，便于与 Obsidian / 常见笔记工具互通。
        val ordinaryTagDef = propsById[WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID]
        val ordinaryTagLabels = resolveOptionLabels(
            value = note.propertyValues[WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID]?.value,
            definition = ordinaryTagDef,
        )
        if (ordinaryTagLabels.isNotEmpty()) {
            frontmatterLines += "tags:"
            ordinaryTagLabels.forEach { label ->
                frontmatterLines += "  - ${quoteYamlScalar(label)}"
            }
        }

        val extraProperties = note.propertyValues
            .filterKeys { it != WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID }
            .entries
            .mapNotNull { (propId, propVal) ->
                val def = propsById[propId] ?: return@mapNotNull null
                val formatted = formatPropertyValueForYaml(propVal.value, def) ?: return@mapNotNull null
                def.name to formatted
            }
            .sortedBy { it.first }

        if (extraProperties.isNotEmpty()) {
            frontmatterLines += "properties:"
            extraProperties.forEach { (propName, yamlValue) ->
                when (yamlValue) {
                    is YamlValue.Scalar -> frontmatterLines += "  ${quoteYamlKey(propName)}: ${yamlValue.encoded}"
                    is YamlValue.StringList -> {
                        frontmatterLines += "  ${quoteYamlKey(propName)}:"
                        yamlValue.items.forEach { item ->
                            frontmatterLines += "    - ${quoteYamlScalar(item)}"
                        }
                    }
                }
            }
        }
        frontmatterLines += "---"
        return frontmatterLines.joinToString("\n") + "\n\n" + body
    }

    /**
     * 批量导出多篇笔记为带唯一文件名的 Markdown 文件清单，可直接写入 ZIP 压缩包。
     *
     * @param notes 待导出笔记列表。
     * @param tags 工作区超级标签目录。
     * @param properties 工作区属性定义目录。
     * @return 文件名互不冲突的 Markdown 导出清单。
     */
    fun exportBatch(
        notes: List<Note>,
        tags: List<TagDefinition>,
        properties: List<PropertyDefinition>,
    ): List<ExportedMarkdownFile> {
        val usedNames = hashSetOf<String>()
        return notes.mapIndexed { index, note ->
            val base = sanitizeFileBaseName(note.title.ifBlank { "note-${index + 1}" })
            var candidate = "$base.md"
            var suffix = 2
            while (!usedNames.add(candidate.lowercase())) {
                candidate = "$base-$suffix.md"
                suffix += 1
            }
            ExportedMarkdownFile(
                fileName = candidate,
                content = exportWithFrontmatter(note, tags, properties),
            )
        }
    }

    /**
     * 解析外部 Markdown 文本（含可选 YAML Frontmatter）并生成待保存的新笔记计划。
     *
     * @param rawMarkdown 原始 Markdown 文本。
     * @param fallbackFileName 无标题时回退使用的文件名（自动剥离 `.md` 后缀）。
     * @param importedAt 导入时间戳（UTC ISO-8601）。
     * @param tags 工作区当前超级标签目录。
     * @param properties 工作区当前属性定义目录。
     * @param blockIdFactory 稳定块 ID 工厂。
     * @return 解析后的新笔记计划与缺失标签/告警清单。
     */
    fun importFromMarkdown(
        rawMarkdown: String,
        fallbackFileName: String,
        importedAt: String,
        tags: List<TagDefinition>,
        properties: List<PropertyDefinition>,
        blockIdFactory: (Int) -> BlockId,
    ): ImportedMarkdownNotePlan {
        val cleaned = rawMarkdown.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val split = splitFrontmatter(cleaned)
        val meta = split.frontmatter?.let(::parseFrontmatter) ?: ParsedFrontmatter()
        val fallbackTitle = fallbackFileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .removeSuffix(".md")
            .removeSuffix(".markdown")
            .trim()
            .ifEmpty { "导入笔记" }

        val imported = MarkdownCodec.import(
            markdown = split.body,
            options = MarkdownImportOptions(
                defaultTitle = meta.title?.takeIf(String::isNotBlank) ?: fallbackTitle,
                firstHeadingAsTitle = true,
                importedAt = importedAt,
                blockIdFactory = blockIdFactory,
            ),
        )

        val resolvedTitle = meta.title?.takeIf(String::isNotBlank) ?: imported.note.title
        val matchedType = meta.type?.let { typeKey ->
            tags.firstOrNull { it.id.value.equals(typeKey, ignoreCase = true) }
                ?: tags.firstOrNull { it.name.equals(typeKey, ignoreCase = true) }
        }
        val directTagIds = buildList {
            add(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID)
            if (matchedType != null && matchedType.id != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID) {
                add(matchedType.id)
            }
        }

        val propertyValues = linkedMapOf<PropertyId, NotePropertyValue>()
        val missingOrdinaryTags = mutableListOf<String>()
        if (meta.tags.isNotEmpty()) {
            val ordinaryDef = properties.firstOrNull { it.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID }
            val resolvedTagIds = mutableListOf<String>()
            meta.tags.distinct().forEach { tagLabel ->
                val matchedOpt = ordinaryDef?.options?.firstOrNull {
                    it.id.equals(tagLabel, ignoreCase = true) || it.label.equals(tagLabel, ignoreCase = true)
                }
                if (matchedOpt != null) {
                    resolvedTagIds += matchedOpt.id
                } else {
                    missingOrdinaryTags += tagLabel
                }
            }
            if (resolvedTagIds.isNotEmpty()) {
                propertyValues[WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID] = NotePropertyValue(
                    value = JsonArray(resolvedTagIds.distinct().map(::JsonPrimitive)),
                    source = PropertyValueSource.USER,
                    updatedAt = importedAt,
                )
            }
        }

        val unmatchedProperties = mutableListOf<String>()
        meta.properties.forEach { (rawKey, rawVal) ->
            val definition = properties.firstOrNull { it.id.value.equals(rawKey, ignoreCase = true) }
                ?: properties.firstOrNull { it.name.equals(rawKey, ignoreCase = true) }
            if (definition == null) {
                unmatchedProperties += rawKey
            } else {
                val converted = convertFrontmatterValue(rawVal, definition)
                if (converted != null) {
                    propertyValues[definition.id] = NotePropertyValue(
                        value = converted,
                        source = PropertyValueSource.USER,
                        updatedAt = importedAt,
                    )
                }
            }
        }

        val note = NoteNormalizer.normalize(
            imported.note.copy(
                title = resolvedTitle,
                directTagIds = directTagIds,
                propertyValues = propertyValues,
                pinned = meta.pinned,
                pinnedOrder = if (meta.pinned) 0L else null,
            ),
        )
        return ImportedMarkdownNotePlan(
            note = note,
            missingOrdinaryTags = missingOrdinaryTags.distinct(),
            unmatchedProperties = unmatchedProperties.distinct(),
            warnings = imported.warnings,
        )
    }

    /**
     * 清理文件名中的非法路径字符并限制合理长度。
     *
     * @param raw 原始标题或文件名基名。
     * @return 适用于跨平台文件系统与 ZIP 条目的安全基名。
     */
    fun sanitizeFileBaseName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ', '_')
            .take(64)
        return cleaned.ifEmpty { "untitled" }
    }

    /** 拆分前导 `--- ... ---` YAML Frontmatter 与正文。 */
    private fun splitFrontmatter(markdown: String): SplitMarkdown {
        val lines = markdown.split('\n')
        if (lines.isEmpty() || lines[0].trim() != "---") {
            return SplitMarkdown(frontmatter = null, body = markdown)
        }
        val endIndex = (1 until lines.size).firstOrNull { idx ->
            val trimmed = lines[idx].trim()
            trimmed == "---" || trimmed == "..."
        } ?: return SplitMarkdown(frontmatter = null, body = markdown)
        val fm = lines.subList(1, endIndex).joinToString("\n")
        val body = lines.subList(endIndex + 1, lines.size).joinToString("\n").trimStart('\n')
        return SplitMarkdown(frontmatter = fm, body = body)
    }

    /** 解析受支持的轻量 YAML Frontmatter 子集（顶层标量、数组与 `properties:` 映射）。 */
    private fun parseFrontmatter(frontmatter: String): ParsedFrontmatter {
        var title: String? = null
        var type: String? = null
        var pinned = false
        val tags = mutableListOf<String>()
        val props = linkedMapOf<String, FrontmatterRawValue>()

        val lines = frontmatter.split('\n')
        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                idx += 1
                continue
            }
            val indent = line.takeWhile { it == ' ' }.length
            if (indent > 0) {
                idx += 1
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) {
                idx += 1
                continue
            }
            val key = unquoteYaml(line.substring(0, colon).trim())
            val rest = line.substring(colon + 1).trim()
            when (key.lowercase()) {
                "title" -> {
                    title = unquoteYaml(rest)
                    idx += 1
                }
                "type" -> {
                    type = unquoteYaml(rest)
                    idx += 1
                }
                "pinned" -> {
                    pinned = rest.equals("true", ignoreCase = true)
                    idx += 1
                }
                "tags" -> {
                    if (rest.startsWith("[") && rest.endsWith("]")) {
                        tags += parseInlineYamlArray(rest)
                        idx += 1
                    } else if (rest.isNotEmpty()) {
                        tags += rest.split(',').map(::unquoteYaml).filter(String::isNotBlank)
                        idx += 1
                    } else {
                        idx += 1
                        while (idx < lines.size && lines[idx].startsWith(" ") && lines[idx].trim().startsWith("- ")) {
                            tags += unquoteYaml(lines[idx].trim().removePrefix("- ").trim())
                            idx += 1
                        }
                    }
                }
                "properties" -> {
                    idx += 1
                    while (idx < lines.size) {
                        val sub = lines[idx]
                        val subTrim = sub.trim()
                        if (subTrim.isEmpty() || subTrim.startsWith("#")) {
                            idx += 1
                            continue
                        }
                        val subIndent = sub.takeWhile { it == ' ' }.length
                        if (subIndent == 0) break
                        val subColon = sub.indexOf(':')
                        if (subColon > 0) {
                            val propKey = unquoteYaml(sub.substring(0, subColon).trim())
                            val propRest = sub.substring(subColon + 1).trim()
                            if (propRest.startsWith("[") && propRest.endsWith("]")) {
                                props[propKey] = FrontmatterRawValue.Items(parseInlineYamlArray(propRest))
                                idx += 1
                            } else if (propRest.isNotEmpty()) {
                                props[propKey] = FrontmatterRawValue.Text(unquoteYaml(propRest))
                                idx += 1
                            } else {
                                val items = mutableListOf<String>()
                                idx += 1
                                while (idx < lines.size) {
                                    val itemLine = lines[idx]
                                    val itemIndent = itemLine.takeWhile { it == ' ' }.length
                                    if (itemIndent > subIndent && itemLine.trim().startsWith("- ")) {
                                        items += unquoteYaml(itemLine.trim().removePrefix("- ").trim())
                                        idx += 1
                                    } else {
                                        break
                                    }
                                }
                                if (items.isNotEmpty()) {
                                    props[propKey] = FrontmatterRawValue.Items(items)
                                }
                            }
                        } else {
                            idx += 1
                        }
                    }
                }
                else -> {
                    // 顶层其它非保留字段也尝试按同名属性映射（兼容 Obsidian 等工具直接把属性放在顶层）。
                    if (rest.startsWith("[") && rest.endsWith("]")) {
                        props[key] = FrontmatterRawValue.Items(parseInlineYamlArray(rest))
                        idx += 1
                    } else if (rest.isNotEmpty()) {
                        props[key] = FrontmatterRawValue.Text(unquoteYaml(rest))
                        idx += 1
                    } else {
                        val items = mutableListOf<String>()
                        idx += 1
                        while (idx < lines.size && lines[idx].startsWith(" ") && lines[idx].trim().startsWith("- ")) {
                            items += unquoteYaml(lines[idx].trim().removePrefix("- ").trim())
                            idx += 1
                        }
                        if (items.isNotEmpty()) {
                            props[key] = FrontmatterRawValue.Items(items)
                        }
                    }
                }
            }
        }
        return ParsedFrontmatter(title = title, type = type, pinned = pinned, tags = tags, properties = props)
    }

    /** 将 Frontmatter 原始文本或列表按目标属性类型转为合法 JSON 值。 */
    private fun convertFrontmatterValue(
        raw: FrontmatterRawValue,
        definition: PropertyDefinition,
    ): JsonElement? = when (definition.type) {
        PropertyTypes.TEXT,
        PropertyTypes.URL,
        PropertyTypes.EMAIL,
        PropertyTypes.DATE,
        PropertyTypes.DATETIME,
        PropertyTypes.TIME,
        -> raw.asSingleText()?.takeIf(String::isNotBlank)?.let(::JsonPrimitive)

        PropertyTypes.NUMBER -> raw.asSingleText()?.toDoubleOrNull()?.let(::JsonPrimitive)
        PropertyTypes.PROGRESS -> raw.asSingleText()?.removeSuffix("%")?.trim()?.toIntOrNull()?.coerceIn(0, 100)?.let(::JsonPrimitive)
        PropertyTypes.RATING -> raw.asSingleText()?.toIntOrNull()?.coerceIn(0, 5)?.let(::JsonPrimitive)
        PropertyTypes.BOOLEAN -> raw.asSingleText()?.lowercase()?.let { text ->
            when (text) {
                "true", "yes", "1" -> JsonPrimitive(true)
                "false", "no", "0" -> JsonPrimitive(false)
                else -> null
            }
        }

        PropertyTypes.SELECT,
        PropertyTypes.CASCADER,
        -> raw.asSingleText()?.let { token ->
            matchOptionId(token, definition)?.let(::JsonPrimitive)
        }

        PropertyTypes.MULTI_SELECT -> {
            val matched = raw.asList().mapNotNull { token -> matchOptionId(token, definition) }.distinct()
            if (matched.isNotEmpty()) JsonArray(matched.map(::JsonPrimitive)) else null
        }

        else -> null
    }

    /** 按稳定 ID、显示名称或层级路径匹配属性选项 ID。 */
    private fun matchOptionId(token: String, definition: PropertyDefinition): String? {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return null
        return definition.options.firstOrNull { it.id.equals(trimmed, ignoreCase = true) }?.id
            ?: definition.options.firstOrNull { it.label.equals(trimmed, ignoreCase = true) }?.id
            ?: definition.options.firstOrNull {
                PropertyOptionTree.label(definition.options, it.id).equals(trimmed, ignoreCase = true)
            }?.id
    }

    /** 将属性值转为可读 YAML 标量或列表。 */
    private fun formatPropertyValueForYaml(value: JsonElement, definition: PropertyDefinition): YamlValue? = when (definition.type) {
        PropertyTypes.SELECT,
        PropertyTypes.CASCADER,
        -> (value as? JsonPrimitive)?.content?.let { optId ->
            val label = PropertyOptionTree.label(definition.options, optId).ifBlank { optId }
            YamlValue.Scalar(quoteYamlScalar(label))
        }

        PropertyTypes.MULTI_SELECT -> {
            val labels = resolveOptionLabels(value, definition)
            if (labels.isNotEmpty()) YamlValue.StringList(labels) else null
        }

        PropertyTypes.BOOLEAN -> (value as? JsonPrimitive)?.booleanOrNull?.let { YamlValue.Scalar(it.toString()) }
        PropertyTypes.RATING,
        PropertyTypes.PROGRESS,
        -> (value as? JsonPrimitive)?.intOrNull?.let { YamlValue.Scalar(it.toString()) }
        PropertyTypes.NUMBER -> (value as? JsonPrimitive)?.doubleOrNull?.let { num ->
            val text = if (num % 1.0 == 0.0) num.toLong().toString() else num.toString()
            YamlValue.Scalar(text)
        }

        PropertyTypes.RELATION -> null
        else -> (value as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)?.let { YamlValue.Scalar(quoteYamlScalar(it)) }
    }

    /** 解析多选属性值为可读标签列表。 */
    private fun resolveOptionLabels(value: JsonElement?, definition: PropertyDefinition?): List<String> {
        val array = value as? JsonArray ?: return emptyList()
        return array.mapNotNull { elem ->
            val id = (elem as? JsonPrimitive)?.content?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            definition?.let { def -> PropertyOptionTree.label(def.options, id).ifBlank { id } } ?: id
        }
    }

    /** 解析形如 `[a, "b, c"]` 的内联 YAML 数组。 */
    private fun parseInlineYamlArray(raw: String): List<String> = raw
        .removePrefix("[")
        .removeSuffix("]")
        .split(',')
        .map(::unquoteYaml)
        .filter(String::isNotBlank)

    /** 剥离 YAML 双引号或单引号并还原常见转义。 */
    private fun unquoteYaml(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length - 1)
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\\\", "\\")
        }
        if (trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'")) {
            return trimmed.substring(1, trimmed.length - 1).replace("''", "'")
        }
        return trimmed
    }

    /** 对 YAML 标量进行安全转义编码。 */
    private fun quoteYamlScalar(value: String): String {
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
        return "\"$escaped\""
    }

    /** 对包含特殊字符的 YAML 键名加引号保护。 */
    private fun quoteYamlKey(key: String): String =
        if (key.all { it.isLetterOrDigit() || it == '_' || it == '-' || it.code >= 0x4E00 }) key else quoteYamlScalar(key)

    /** 内部 Frontmatter 拆分结果。 */
    private data class SplitMarkdown(
        /** 原始 Frontmatter 内容（不含分隔符）。 */
        val frontmatter: String?,
        /** 去除 Frontmatter 后的正文内容。 */
        val body: String,
    )

    /** 解析后的 Frontmatter 结构化字段。 */
    private data class ParsedFrontmatter(
        /** 显式标题。 */
        val title: String? = null,
        /** 笔记类型名或 ID。 */
        val type: String? = null,
        /** 置顶标记。 */
        val pinned: Boolean = false,
        /** 普通 `#标签` 列表。 */
        val tags: List<String> = emptyList(),
        /** 其他键值对属性。 */
        val properties: Map<String, FrontmatterRawValue> = emptyMap(),
    )

    /** Frontmatter 中属性原始值形态。 */
    private sealed interface FrontmatterRawValue {
        /** 提取单个文本值。 */
        fun asSingleText(): String?
        /** 提取多值列表。 */
        fun asList(): List<String>

        /** 标量文本。 */
        data class Text(
            /** 原始标量文本。 */
            val value: String,
        ) : FrontmatterRawValue {
            override fun asSingleText(): String = value
            override fun asList(): List<String> = listOf(value)
        }

        /** 字符串列表。 */
        data class Items(
            /** 原始列表项。 */
            val values: List<String>,
        ) : FrontmatterRawValue {
            override fun asSingleText(): String? = values.firstOrNull()
            override fun asList(): List<String> = values
        }
    }

    /** YAML 导出属性值形态。 */
    private sealed interface YamlValue {
        /** 单行已编码标量。 */
        data class Scalar(
            /** 已完成转义的 YAML 标量。 */
            val encoded: String,
        ) : YamlValue

        /** 多行字符串数组。 */
        data class StringList(
            /** 原始项列表。 */
            val items: List<String>,
        ) : YamlValue
    }
}

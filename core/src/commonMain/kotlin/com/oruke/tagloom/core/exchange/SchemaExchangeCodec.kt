package com.oruke.tagloom.core.exchange

import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 笔记类型 Schema 导入遇到已有同 ID 或同名类型时的冲突解决策略。
 */
enum class SchemaConflictStrategy {
    /** 跳过已存在的类型（仅导入全新的类型与缺失属性）。 */
    SKIP_EXISTING,

    /** 覆盖自定义类型；对内置类型仅按「只扩不减」原则安全合入扩展属性、选项、样式与模板。 */
    OVERWRITE_OR_MERGE,

    /** 为冲突的自定义类型分配新 ID 并追加副本后缀保留；内置类型仍按安全扩展合并处理。 */
    KEEP_COPY,
}

/**
 * 承载可跨工作区分享与迁移的笔记类型 Schema JSON 交换包（版本化协议）。
 */
@Serializable
data class TagloomSchemaExchangeBundle(
    /** 固定协议格式标识。 */
    val format: String = FORMAT_ID,
    /** 交换包协议版本号。 */
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    /** 导出时间戳（UTC ISO-8601）。 */
    val exportedAt: String,
    /** 导出的超级标签定义列表（含颜色、图标、属性绑定与正文模板块）。 */
    val tags: List<TagDefinition>,
    /** 上述标签直接依赖的属性定义列表（含选项与颜色）。 */
    val properties: List<PropertyDefinition>,
) {
    companion object {
        /** Schema 交换包协议标识。 */
        const val FORMAT_ID: String = "tagloom-schema-bundle"

        /** 当前 Schema 交换包协议版本。 */
        const val CURRENT_SCHEMA_VERSION: Int = 1
    }
}

/**
 * 描述一次 Schema JSON 导入经冲突策略与内置保护裁剪后的确定性落盘计划。
 */
data class SchemaImportPlan(
    /** 待按顺序持久化（新建或安全扩展）的属性定义列表。 */
    val propertiesToSave: List<PropertyDefinition>,
    /** 待按顺序持久化（新建、覆写或安全合入）的超级标签定义列表。 */
    val tagsToSave: List<TagDefinition>,
    /** 因跳过策略未导入的类型名称。 */
    val skippedTagNames: List<String>,
    /** 按「内置只扩不减」安全合入扩展能力的内置类型名称。 */
    val mergedBuiltinTagNames: List<String>,
    /** 导入过程中触发的保护性告警文案。 */
    val warnings: List<String>,
)

/**
 * 提供笔记类型 Schema JSON 交换包的序列化、校验与带内置保护的导入规划能力。
 */
object SchemaExchangeCodec {
    /** 面向用户导出与跨版本导入的容错 JSON 编解码器。 */
    private val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /**
     * 按选定类型列表构造自包含 Schema 交换包，自动收集所有直接依赖的属性定义。
     *
     * @param selectedTags 待导出的超级标签定义集合。
     * @param allProperties 工作区完整属性定义目录。
     * @param exportedAt UTC ISO-8601 导出时间。
     * @return 自包含的 Schema 交换包。
     */
    fun exportBundle(
        selectedTags: List<TagDefinition>,
        allProperties: List<PropertyDefinition>,
        exportedAt: String,
    ): TagloomSchemaExchangeBundle {
        val propsById = allProperties.associateBy { it.id }
        val referencedIds = selectedTags
            .flatMap { it.propertyBindings }
            .map { it.propertyId }
            .distinct()
        val exportedProperties = referencedIds.mapNotNull(propsById::get)
        return TagloomSchemaExchangeBundle(
            exportedAt = exportedAt,
            tags = selectedTags,
            properties = exportedProperties,
        )
    }

    /**
     * 将交换包编码为带缩进的 UTF-8 JSON 字符串。
     *
     * @param bundle 待编码交换包。
     * @return JSON 文本。
     */
    fun encodeJson(bundle: TagloomSchemaExchangeBundle): String =
        json.encodeToString(TagloomSchemaExchangeBundle.serializer(), bundle)

    /**
     * 解码并校验外部 Schema JSON 文本；格式或版本不合法时抛出 [IllegalArgumentException]。
     *
     * @param rawJson 待解码 JSON 字符串。
     * @return 已校验协议头的交换包。
     */
    fun decodeJson(rawJson: String): TagloomSchemaExchangeBundle {
        val cleaned = rawJson.removePrefix("\uFEFF").trim()
        require(cleaned.isNotEmpty()) { "schema-bundle-empty" }
        val bundle = json.decodeFromString(TagloomSchemaExchangeBundle.serializer(), cleaned)
        require(bundle.format == TagloomSchemaExchangeBundle.FORMAT_ID) { "schema-bundle-invalid-format" }
        require(bundle.schemaVersion == TagloomSchemaExchangeBundle.CURRENT_SCHEMA_VERSION) { "schema-bundle-unsupported-version" }
        return bundle
    }

    /**
     * 基于目标工作区现状与冲突策略计算安全的导入落盘计划，严格守护 7 个系统内置类型的核心属性与选项。
     *
     * @param bundle 已解码的交换包。
     * @param existingTags 工作区当前超级标签目录。
     * @param existingProperties 工作区当前属性定义目录。
     * @param strategy 冲突解决策略。
     * @param idFactory 为副本策略分配新不透明 ID 的工厂。
     * @return 可直接交由工作区事务逐项写入的 [SchemaImportPlan]。
     */
    fun planImport(
        bundle: TagloomSchemaExchangeBundle,
        existingTags: List<TagDefinition>,
        existingProperties: List<PropertyDefinition>,
        strategy: SchemaConflictStrategy,
        idFactory: () -> String,
    ): SchemaImportPlan {
        val existingPropsById = existingProperties.associateBy { it.id }
        val existingTagsById = existingTags.associateBy { it.id }
        val existingTagNamesLower = existingTags.mapTo(hashSetOf()) { it.name.trim().lowercase() }

        val propertiesToSave = linkedMapOf<PropertyId, PropertyDefinition>()
        val warnings = mutableListOf<String>()

        // 步骤 1：先规划属性导入；内置核心属性绝不允许更改类型或删除系统选项，只允许安全追加新选项。
        bundle.properties.forEach { incoming ->
            val current = existingPropsById[incoming.id]
            if (current == null) {
                val violations = BuiltinNoteTypePolicy.validatePropertySave(null, incoming)
                if (violations.isEmpty()) {
                    propertiesToSave[incoming.id] = incoming
                } else {
                    warnings += "属性「${incoming.name}」不符合内置约束，已忽略"
                }
            } else if (BuiltinNoteTypePolicy.isProtectedBuiltinProperty(incoming.id)) {
                val extraOptions = incoming.options.filter { opt -> current.options.none { it.id == opt.id } }
                if (extraOptions.isNotEmpty() && current.type == incoming.type) {
                    propertiesToSave[current.id] = current.copy(options = current.options + extraOptions)
                }
            } else if (strategy == SchemaConflictStrategy.OVERWRITE_OR_MERGE && current.type == incoming.type) {
                val mergedOptions = current.options + incoming.options.filter { opt ->
                    current.options.none { it.id == opt.id }
                }
                propertiesToSave[current.id] = current.copy(
                    name = incoming.name,
                    options = mergedOptions,
                    optionInputMode = incoming.optionInputMode,
                    hierarchical = current.hierarchical || incoming.hierarchical,
                    cascaderLeafOnly = incoming.cascaderLeafOnly,
                    relationTargetTagId = incoming.relationTargetTagId,
                    relationMultiple = incoming.relationMultiple,
                )
            }
        }

        val knownPropertyIds = existingPropsById.keys + propertiesToSave.keys
        val tagsToSave = mutableListOf<TagDefinition>()
        val skippedTagNames = mutableListOf<String>()
        val mergedBuiltinTagNames = mutableListOf<String>()

        // 步骤 2：规划类型导入，确保自定义类型按策略处理、内置类型只做安全增量扩展。
        val idRemap = mutableMapOf<TagId, TagId>()
        val stagedTagCandidates = mutableListOf<Pair<TagDefinition, Boolean>>()

        bundle.tags.forEach { incoming ->
            val existingById = existingTagsById[incoming.id]
            val existingByName = existingTags.firstOrNull {
                it.id != incoming.id && it.name.equals(incoming.name.trim(), ignoreCase = true)
            }
            val safeBindings = incoming.propertyBindings.filter { it.propertyId in knownPropertyIds }

            if (BuiltinNoteTypePolicy.isBuiltinTag(incoming.id)) {
                if (existingById != null) {
                    if (strategy == SchemaConflictStrategy.SKIP_EXISTING) {
                        skippedTagNames += incoming.name
                    } else {
                        val merged = mergeIntoBuiltinTag(existingById, incoming.copy(propertyBindings = safeBindings))
                        if (merged != existingById && BuiltinNoteTypePolicy.validateTagSave(existingById, merged).isEmpty()) {
                            stagedTagCandidates += merged to true
                            mergedBuiltinTagNames += existingById.name
                        }
                    }
                } else {
                    val violations = BuiltinNoteTypePolicy.validateTagSave(null, incoming.copy(propertyBindings = safeBindings))
                    if (violations.isEmpty()) {
                        stagedTagCandidates += incoming.copy(propertyBindings = safeBindings) to true
                    } else {
                        warnings += "内置类型「${incoming.name}」缺少核心属性，已跳过"
                    }
                }
                return@forEach
            }

            val hasConflict = existingById != null || existingByName != null
            if (!hasConflict) {
                existingTagNamesLower += incoming.name.trim().lowercase()
                stagedTagCandidates += incoming.copy(propertyBindings = safeBindings) to false
                return@forEach
            }

            when (strategy) {
                SchemaConflictStrategy.SKIP_EXISTING -> {
                    skippedTagNames += incoming.name
                }
                SchemaConflictStrategy.OVERWRITE_OR_MERGE -> {
                    val targetId = existingById?.id ?: existingByName!!.id
                    if (BuiltinNoteTypePolicy.isBuiltinTag(targetId)) {
                        val targetBuiltin = existingTagsById.getValue(targetId)
                        val merged = mergeIntoBuiltinTag(targetBuiltin, incoming.copy(propertyBindings = safeBindings))
                        if (merged != targetBuiltin) {
                            stagedTagCandidates += merged to true
                            mergedBuiltinTagNames += targetBuiltin.name
                        }
                    } else {
                        idRemap[incoming.id] = targetId
                        stagedTagCandidates += incoming.copy(id = targetId, propertyBindings = safeBindings) to false
                    }
                }
                SchemaConflictStrategy.KEEP_COPY -> {
                    val newId = TagId("tag-${idFactory()}")
                    val uniqueName = resolveUniqueName(incoming.name.trim(), existingTagNamesLower)
                    existingTagNamesLower += uniqueName.lowercase()
                    idRemap[incoming.id] = newId
                    stagedTagCandidates += incoming.copy(
                        id = newId,
                        name = uniqueName,
                        propertyBindings = safeBindings,
                    ) to false
                }
            }
        }

        // 步骤 3：修正父级引用，过滤不存在或可能制造自环的父 ID。
        val validTagIds = existingTagsById.keys + stagedTagCandidates.map { it.first.id }
        stagedTagCandidates.forEach { (candidate, isBuiltin) ->
            val remappedParents = if (candidate.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID) {
                emptyList()
            } else {
                candidate.parentTagIds
                    .map { parentId -> idRemap[parentId] ?: parentId }
                    .filter { parentId -> parentId != candidate.id && parentId in validTagIds }
                    .distinct()
            }
            val finalized = candidate.copy(parentTagIds = remappedParents)
            if (isBuiltin && BuiltinNoteTypePolicy.validateTagSave(existingTagsById[finalized.id], finalized).isNotEmpty()) {
                warnings += "内置类型「${finalized.name}」校验未通过，已跳过"
            } else {
                tagsToSave += finalized
            }
        }

        return SchemaImportPlan(
            propertiesToSave = propertiesToSave.values.toList(),
            tagsToSave = tagsToSave,
            skippedTagNames = skippedTagNames.distinct(),
            mergedBuiltinTagNames = mergedBuiltinTagNames.distinct(),
            warnings = warnings.distinct(),
        )
    }

    /** 按「只扩不减」原则将外部导入的扩展属性、外观与模板安全合入既有内置类型。 */
    private fun mergeIntoBuiltinTag(
        existing: TagDefinition,
        incoming: TagDefinition,
    ): TagDefinition {
        val existingIds = existing.propertyBindings.mapTo(hashSetOf()) { it.propertyId }
        val nextOrderStart = (existing.propertyBindings.maxOfOrNull { it.order } ?: -1) + 1
        val extraBindings = incoming.propertyBindings
            .filter { it.propertyId !in existingIds }
            .mapIndexed { index, binding -> binding.copy(order = nextOrderStart + index) }
        return existing.copy(
            iconKey = existing.iconKey ?: incoming.iconKey,
            colorToken = existing.colorToken ?: incoming.colorToken,
            propertyBindings = existing.propertyBindings + extraBindings,
            templateBlocks = if (existing.templateBlocks.isEmpty()) incoming.templateBlocks else existing.templateBlocks,
        )
    }

    /** 为保留副本策略生成不重名的显示名称。 */
    private fun resolveUniqueName(baseName: String, usedLower: Set<String>): String {
        val importedName = "$baseName (导入)"
        if (importedName.lowercase() !in usedLower) return importedName
        var index = 2
        while (true) {
            val candidate = "$baseName ($index)"
            if (candidate.lowercase() !in usedLower) return candidate
            index += 1
        }
    }
}

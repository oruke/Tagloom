package com.oruke.tagloom.core.workspace

import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId

/**
 * 封装系统默认启用的全部内置笔记类型及其依赖核心属性定义。
 */
data class BuiltinNoteTypeCatalog(
    /** 按固定顺序排列的系统内置超级标签定义（含根 Note 与 6 个系统功能类型）。 */
    val tags: List<TagDefinition>,
    /** 全部内置类型所依赖的核心属性定义（按稳定 ID 去重）。 */
    val properties: List<PropertyDefinition>,
)

/**
 * 集中定义 Tagloom 7 个默认启用的系统内置笔记类型及其「内置只扩不减」保护契约。
 *
 * - 系统内置类型：`Note`、`链接`、`记忆`、`任务`、`日记`、`灵感`、`人物`。
 * - 受保护能力：内置类型不可删除；内置核心属性不可从对应类型移除、不可更改字段类型、不可删除系统内置选项 ID。
 * - 允许扩展能力：所有内置类型均可新增/删除自定义扩展属性、给内置选项属性追加选项或调整配色、定制图标/主题色/正文模板与默认 AI 策略；
 *   根类型 `Note` 仅额外锁定名称（`Note`）与无父类型约束，以保障全局根继承链稳定。
 */
object BuiltinNoteTypePolicy {
    /** 由原预置升级为系统默认内置的 4 个核心类型稳定 ID。 */
    val PROMOTED_PRESET_TAG_IDS: Set<TagId> = setOf(
        PresetNoteTypeSchemas.TASK_TYPE_ID,
        PresetNoteTypeSchemas.DAILY_TYPE_ID,
        PresetNoteTypeSchemas.IDEA_TYPE_ID,
        PresetNoteTypeSchemas.PERSON_TYPE_ID,
    )

    /** 仍保留在「推荐预置类型」区、按需启用且完全自由增删改的 5 个可选预置 ID。 */
    val OPTIONAL_PRESET_TAG_IDS: Set<TagId> = setOf(
        PresetNoteTypeSchemas.PROJECT_TYPE_ID,
        PresetNoteTypeSchemas.MEETING_TYPE_ID,
        PresetNoteTypeSchemas.DESIGN_DOC_TYPE_ID,
        PresetNoteTypeSchemas.ISSUE_TYPE_ID,
        PresetNoteTypeSchemas.READING_TYPE_ID,
    )

    /** 全部 7 个系统默认内置笔记类型稳定 ID（按展示与初始化优先级有序排列）。 */
    val BUILTIN_TAG_IDS: Set<TagId> = linkedSetOf(
        WorkspaceDefaults.DEFAULT_NOTE_TAG_ID,
        LinkNoteSchemas.TYPE_ID,
        MemoryNoteSchemas.TYPE_ID,
        PresetNoteTypeSchemas.TASK_TYPE_ID,
        PresetNoteTypeSchemas.DAILY_TYPE_ID,
        PresetNoteTypeSchemas.IDEA_TYPE_ID,
        PresetNoteTypeSchemas.PERSON_TYPE_ID,
    )

    /** 静态基线目录，用于与语言无关的结构身份、字段类型与系统选项 ID 校验。 */
    private val baselineCatalog: BuiltinNoteTypeCatalog by lazy {
        defaultCatalog()
    }

    /** 每个内置类型对应的核心锁定属性 ID 集合。 */
    private val corePropertiesByTagId: Map<TagId, Set<PropertyId>> by lazy {
        baselineCatalog.tags.associate { tag ->
            tag.id to tag.propertyBindings.mapTo(linkedSetOf()) { it.propertyId }
        }
    }

    /** 按属性 ID 索引的全部内置核心属性基线定义。 */
    private val baselinePropertiesById: Map<PropertyId, PropertyDefinition> by lazy {
        baselineCatalog.properties.associateBy { it.id }
    }

    /**
     * 判断指定标签是否属于 7 个默认启用的系统内置笔记类型。
     *
     * @param tagId 待检查超级标签稳定 ID。
     * @return 为系统内置类型时返回 `true`。
     */
    fun isBuiltinTag(tagId: TagId): Boolean = tagId in BUILTIN_TAG_IDS

    /**
     * 查询指定系统内置类型的核心锁定属性 ID 集合；非内置类型返回空集合。
     *
     * @param tagId 目标超级标签 ID。
     * @return 不可从该类型移除的核心属性 ID 集合。
     */
    fun corePropertyIdsFor(tagId: TagId): Set<PropertyId> = corePropertiesByTagId[tagId].orEmpty()

    /**
     * 判断某条属性绑定是否属于目标内置类型的核心锁定绑定。
     *
     * @param tagId 所属超级标签 ID。
     * @param propertyId 被绑定的属性 ID。
     * @return 为核心锁定绑定时返回 `true`。
     */
    fun isCorePropertyBinding(tagId: TagId, propertyId: PropertyId): Boolean =
        propertyId in corePropertyIdsFor(tagId)

    /**
     * 判断指定属性定义是否受任一系统内置类型核心保护。
     *
     * @param propertyId 待检查属性 ID。
     * @return 受核心保护时返回 `true`。
     */
    fun isProtectedBuiltinProperty(propertyId: PropertyId): Boolean = propertyId in baselinePropertiesById

    /**
     * 返回系统内置属性期望保持的协议字段类型；非内置属性返回 `null`。
     *
     * @param propertyId 目标属性 ID。
     * @return 不可变更的协议类型标识或 `null`。
     */
    fun expectedPropertyTypeFor(propertyId: PropertyId): String? = baselinePropertiesById[propertyId]?.type

    /**
     * 判断指定内置属性是否必须保持层级树模式（例如 `链接.分组`）。
     *
     * @param propertyId 目标属性 ID。
     * @return 必须开启层级模式时返回 `true`。
     */
    fun requiresHierarchical(propertyId: PropertyId): Boolean = baselinePropertiesById[propertyId]?.hierarchical == true

    /**
     * 返回指定内置属性不可删除的系统选项 ID 集合（允许用户修改显示文案、调整颜色或追加新选项）。
     *
     * @param propertyId 目标属性 ID。
     * @return 不可删除的稳定选项 ID 集合。
     */
    fun protectedOptionIdsFor(propertyId: PropertyId): Set<String> =
        baselinePropertiesById[propertyId]?.options?.mapTo(linkedSetOf()) { it.id }.orEmpty()

    /**
     * 校验删除超级标签请求是否违反系统内置保护。
     *
     * @param tagId 待删除的超级标签 ID。
     * @return 错误原因列表；空列表表示允许进入常规引用检查并删除。
     */
    fun validateTagDelete(tagId: TagId): List<String> =
        if (isBuiltinTag(tagId)) listOf("builtin-supertag-protected") else emptyList()

    /**
     * 按「内置只扩不减」原则校验超级标签更新是否合法。
     *
     * @param existing 工作区当前已确认的同 ID 标签定义（新建或首次补齐时可为空）。
     * @param candidate 待保存的候选标签定义。
     * @return 违反保护约束的错误原因列表；空列表表示合法。
     */
    fun validateTagSave(
        existing: TagDefinition?,
        candidate: TagDefinition,
    ): List<String> {
        if (!isBuiltinTag(candidate.id)) return emptyList()
        val errors = mutableListOf<String>()
        if (candidate.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID) {
            val expectedName = existing?.name ?: WorkspaceDefaultSchemas.noteTagDefinition().name
            if (candidate.name.trim() != expectedName) {
                errors += "builtin-root-name-locked"
            }
            if (candidate.parentTagIds.isNotEmpty()) {
                errors += "builtin-root-parents-locked"
            }
        }
        val candidatePropertyIds = candidate.propertyBindings.mapTo(hashSetOf()) { it.propertyId }
        val missingCore = corePropertyIdsFor(candidate.id).filter { it !in candidatePropertyIds }
        if (missingCore.isNotEmpty()) {
            errors += "builtin-core-property-required:${missingCore.joinToString(",") { it.value }}"
        }
        return errors
    }

    /**
     * 按「内置只扩不减」原则校验属性定义更新是否合法。
     *
     * 允许重命名属性显示名称、修改系统选项文案与颜色、追加新自定义选项；
     * 禁止变更核心属性字段类型、关闭必需层级属性，或删除任何系统内置选项 ID。
     *
     * @param existing 工作区当前已确认的同 ID 属性定义（首次写入时可为空）。
     * @param candidate 待保存的候选属性定义。
     * @return 违反保护约束的错误原因列表；空列表表示合法。
     */
    fun validatePropertySave(
        existing: PropertyDefinition?,
        candidate: PropertyDefinition,
    ): List<String> {
        val baseline = baselinePropertiesById[candidate.id] ?: return emptyList()
        val errors = mutableListOf<String>()
        if (candidate.type != baseline.type) {
            errors += "builtin-property-type-locked:${candidate.id.value}"
        }
        if (baseline.hierarchical && !candidate.hierarchical) {
            errors += "builtin-property-hierarchy-locked:${candidate.id.value}"
        }
        val requiredOptionIds = baseline.options.mapTo(linkedSetOf()) { it.id }
        if (requiredOptionIds.isNotEmpty()) {
            val presentIds = candidate.options.mapTo(hashSetOf()) { it.id }
            val removedCoreOptions = requiredOptionIds.filter { it !in presentIds }
            if (removedCoreOptions.isNotEmpty()) {
                errors += "builtin-property-option-locked:${removedCoreOptions.joinToString(",")}"
            }
        }
        if (existing != null && existing.type != candidate.type) {
            errors += "property-type-immutable:${candidate.id.value}"
        }
        return errors.distinct()
    }

    /**
     * 构造全部 7 个系统默认内置类型与核心属性定义，供新工作区引导与旧工作区自动补齐复用。
     *
     * @param workspaceLabels 根类型基础属性的本地化名称。
     * @param linkTypeName 链接类型的本地化显示名称。
     * @param linkGroupName 链接分组属性的本地化名称。
     * @param memoryLabels 记忆类型及属性的本地化名称。
     * @param presetLabels 4 个升级为内置的原预置类型（任务/日记/灵感/人物）的本地化文案。
     * @return 有序的 7 个内置类型及去重后的全部核心属性定义。
     */
    fun defaultCatalog(
        workspaceLabels: WorkspaceSchemaLabels? = null,
        linkTypeName: String = "链接",
        linkGroupName: String = "分组",
        memoryLabels: MemorySchemaLabels = MemorySchemaLabels(),
        presetLabels: PresetNoteTypeLabels = PresetNoteTypeLabels(),
    ): BuiltinNoteTypeCatalog {
        val promotedBundles = PresetNoteTypeSchemas.catalog(presetLabels)
            .filter { it.tag.id in PROMOTED_PRESET_TAG_IDS }
        val tags = buildList {
            add(WorkspaceDefaultSchemas.noteTagDefinition())
            add(LinkNoteSchemas.tag(linkTypeName))
            add(MemoryNoteSchemas.tag(memoryLabels))
            promotedBundles.forEach { add(it.tag) }
        }
        val propertiesById = linkedMapOf<PropertyId, PropertyDefinition>()
        WorkspaceDefaultSchemas.propertyDefinitions(workspaceLabels).forEach { propertiesById.putIfAbsent(it.id, it) }
        LinkNoteSchemas.properties(linkGroupName).forEach { propertiesById.putIfAbsent(it.id, it) }
        MemoryNoteSchemas.properties(memoryLabels).forEach { propertiesById.putIfAbsent(it.id, it) }
        promotedBundles.forEach { bundle ->
            bundle.properties.forEach { propertiesById.putIfAbsent(it.id, it) }
        }
        return BuiltinNoteTypeCatalog(
            tags = tags,
            properties = propertiesById.values.toList(),
        )
    }

    /**
     * 返回仍保持按需启用的 5 个推荐预置类型定义包（项目、会议纪要、技术方案、问题排查、书影音）。
     *
     * @param labels 当前语言对应的预置文案集合。
     * @return 按推荐顺序排列的 5 个可选预置定义包。
     */
    fun optionalPresetCatalog(
        labels: PresetNoteTypeLabels = PresetNoteTypeLabels(),
    ): List<PresetNoteTypeBundle> = PresetNoteTypeSchemas.catalog(labels)
        .filter { it.tag.id in OPTIONAL_PRESET_TAG_IDS }
}

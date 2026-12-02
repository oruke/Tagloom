package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import com.oruke.tagloom.core.workspace.MemorySchemaLabels
import com.oruke.tagloom.core.workspace.WorkspaceDefaultSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults

/**
 * 幂等补齐工作区的内置「记忆」笔记类型与 7 项结构化属性定义。
 *
 * 仅在缺失时创建稳定预置身份；保留用户对显示名称与自由作用域选项的自定义修改，
 * 绝不触碰同名自定义类型。
 *
 * @param labels 首次初始化时使用的本地化标签和属性名称。
 */
internal suspend fun DesktopWorkspaceSession.ensureMemoryNoteSchema(
    labels: MemorySchemaLabels = MemorySchemaLabels(),
) {
    requireWritable()
    val catalog = schemaStore.load(unlocked)
    require(catalog.issues.isEmpty()) { "schema-integrity-failure" }

    MemoryNoteSchemas.properties(labels).forEach { expected ->
        val existing = catalog.properties.singleOrNull { it.payload.id == expected.id }?.payload
        if (existing == null) {
            val saved = schemaStore.saveProperty(unlocked, expected, nextSchemaWriteContext())
            refreshManifest(saved.encryptedManifest)
        } else {
            require(existing.type == expected.type) { "memory-schema-incompatible" }
            val mergedOptions = mergeMissingPresetOptions(existing, expected)
            if (mergedOptions != null) {
                val saved = schemaStore.saveProperty(unlocked, mergedOptions, nextSchemaWriteContext())
                refreshManifest(saved.encryptedManifest)
            }
        }
    }

    if (catalog.tags.none { it.payload.id == MemoryNoteSchemas.TYPE_ID }) {
        val saved = schemaStore.saveTag(unlocked, MemoryNoteSchemas.tag(labels), nextSchemaWriteContext())
        refreshManifest(saved.encryptedManifest)
    }
}

/**
 * 幂等确保自由单选「作用域」属性包含指定项目选项，避免外部或内置 Agent 写入新项目作用域时受阻。
 *
 * @param optionId 规范化后的作用域选项稳定 ID。
 * @param displayName 作用域人类可读名称。
 */
internal suspend fun DesktopWorkspaceSession.ensureMemoryScopeOption(
    optionId: String,
    displayName: String,
) {
    requireWritable()
    val catalog = schemaStore.load(unlocked)
    val current = catalog.properties.singleOrNull { it.payload.id == MemoryNoteSchemas.SCOPE_PROPERTY_ID }?.payload
        ?: return
    if (current.options.any { it.id == optionId }) return
    val updated = current.copy(
        optionInputMode = PropertyOptionInputMode.FREE,
        options = current.options + PropertyOption(
            id = optionId,
            label = displayName.ifBlank { optionId },
            colorToken = "accent-secondary",
        ),
    )
    val saved = schemaStore.saveProperty(unlocked, updated, nextSchemaWriteContext())
    refreshManifest(saved.encryptedManifest)
}

/**
 * 幂等确保内置普通 `#标签` 自由多选属性包含全部指定标签名，并返回对应稳定选项 ID 列表。
 *
 * @param rawTagNames 记忆附带的普通标签显示名称列表。
 * @return 规范化后的普通标签选项 ID 列表。
 */
internal suspend fun DesktopWorkspaceSession.ensureOrdinaryTagOptions(
    rawTagNames: List<String>,
): List<String> {
    val cleaned = rawTagNames.map(String::trim).filter(String::isNotEmpty).distinct()
    if (cleaned.isEmpty()) return emptyList()
    requireWritable()
    val catalog = schemaStore.load(unlocked)
    var current = catalog.properties.singleOrNull { it.payload.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID }?.payload
    if (current == null) {
        val created = WorkspaceDefaultSchemas.ordinaryTagsPropertyDefinition()
        val saved = schemaStore.saveProperty(unlocked, created, nextSchemaWriteContext())
        refreshManifest(saved.encryptedManifest)
        current = created
    }
    val existingOptions = current.options.toMutableList()
    val resolvedIds = mutableListOf<String>()
    var mutated = false
    for (name in cleaned) {
        val matched = existingOptions.firstOrNull {
            it.id.equals(name, ignoreCase = true) || it.label.equals(name, ignoreCase = true)
        }
        if (matched != null) {
            resolvedIds += matched.id
        } else {
            val baseId = MemoryNoteSchemas.normalizeScopeOption(name).first
            val uniqueId = if (existingOptions.none { it.id == baseId }) baseId else "$baseId-${idFactory().take(6)}"
            existingOptions += PropertyOption(id = uniqueId, label = name.take(64), colorToken = "status-neutral")
            resolvedIds += uniqueId
            mutated = true
        }
    }
    if (mutated) {
        val saved = schemaStore.saveProperty(
            unlocked,
            current.copy(optionInputMode = PropertyOptionInputMode.FREE, options = existingOptions),
            nextSchemaWriteContext(),
        )
        refreshManifest(saved.encryptedManifest)
    }
    return resolvedIds.distinct()
}

/**
 * 若旧工作区已有该内置属性但缺少新增的预设选项 ID，仅补齐缺失选项而不修改已有选项名称。
 *
 * @param existing 工作区当前属性定义。
 * @param expected 当前协议期望的内置属性定义。
 * @return 需要补齐时返回更新后的属性定义；无需改动时返回空。
 */
private fun mergeMissingPresetOptions(
    existing: PropertyDefinition,
    expected: PropertyDefinition,
): PropertyDefinition? {
    val missing = expected.options.filter { preset -> existing.options.none { it.id == preset.id } }
    if (missing.isEmpty()) return null
    return existing.copy(options = existing.options + missing)
}

/**
 * 便捷读取当前工作区记忆属性的稳定 ID 集合。
 */
internal val MEMORY_BUILTIN_PROPERTY_IDS: Set<PropertyId> = setOf(
    MemoryNoteSchemas.TIER_PROPERTY_ID,
    MemoryNoteSchemas.CATEGORY_PROPERTY_ID,
    MemoryNoteSchemas.SCOPE_PROPERTY_ID,
    MemoryNoteSchemas.STATUS_PROPERTY_ID,
    MemoryNoteSchemas.IMPORTANCE_PROPERTY_ID,
    MemoryNoteSchemas.MEMORY_KEY_PROPERTY_ID,
    MemoryNoteSchemas.SOURCE_AGENT_PROPERTY_ID,
)

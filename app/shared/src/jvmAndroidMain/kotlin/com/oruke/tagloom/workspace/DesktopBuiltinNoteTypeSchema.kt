package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.MemorySchemaLabels
import com.oruke.tagloom.core.workspace.PresetNoteTypeLabels
import com.oruke.tagloom.platform.localizedWorkspaceSchemaLabels
import org.jetbrains.compose.resources.getString
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.link_group
import tagloom.app.shared.generated.resources.link_type
import java.util.Locale

/**
 * 幂等补齐工作区全部 7 个系统默认内置笔记类型（Note、链接、记忆、任务、日记、灵感、人物）及其核心属性定义。
 *
 * - 新建工作区与旧工作区打开时均可安全重复调用；
 * - 仅补齐缺失的属性、缺失的系统选项 ID 与缺失的内置类型定义，绝不覆盖用户对已有内置类型所做的重命名、改色、扩展属性或正文模板定制；
 * - 仅在工作区可写且 schema 无完整性异常时执行。
 */
internal suspend fun DesktopWorkspaceSession.ensureBuiltinNoteTypes() {
    requireWritable()
    val catalog = schemaStore.load(unlocked)
    if (catalog.issues.isNotEmpty()) return

    val chineseLocale = Locale.getDefault().language.equals("zh", ignoreCase = true)
    val workspaceLabels = runCatching { localizedWorkspaceSchemaLabels() }.getOrNull()
    val linkTypeName = runCatching { getString(Res.string.link_type) }
        .getOrElse { if (chineseLocale) "链接" else "Link" }
    val linkGroupName = runCatching { getString(Res.string.link_group) }
        .getOrElse { if (chineseLocale) "分组" else "Group" }
    val memoryLabels = if (chineseLocale) MemorySchemaLabels() else englishMemorySchemaLabels()
    val presetLabels = if (chineseLocale) PresetNoteTypeLabels() else PresetNoteTypeLabels.english()

    val expectedCatalog = BuiltinNoteTypePolicy.defaultCatalog(
        workspaceLabels = workspaceLabels,
        linkTypeName = linkTypeName,
        linkGroupName = linkGroupName,
        memoryLabels = memoryLabels,
        presetLabels = presetLabels,
    )

    // 步骤 1：先补齐缺失的核心属性定义，并为既有内置属性补齐遗漏的系统选项 ID（不动用户选项文案与颜色）。
    val existingProperties = catalog.properties.associateBy { it.payload.id }.toMutableMap()
    expectedCatalog.properties.forEach { expected ->
        val existing = existingProperties[expected.id]?.payload
        if (existing == null) {
            val saved = schemaStore.saveProperty(unlocked, expected, nextSchemaWriteContext())
            refreshManifest(saved.encryptedManifest)
            existingProperties[expected.id] = saved.snapshot
        } else if (existing.type == expected.type) {
            val merged = mergeMissingSystemOptions(existing, expected)
            if (merged != null) {
                val saved = schemaStore.saveProperty(unlocked, merged, nextSchemaWriteContext())
                refreshManifest(saved.encryptedManifest)
                existingProperties[expected.id] = saved.snapshot
            }
        }
    }

    // 步骤 2：补齐缺失的内置类型；若已有该内置类型但缺少核心绑定，仅追加缺失核心绑定并保留全部用户扩展。
    val existingTags = catalog.tags.associateBy { it.payload.id }
    expectedCatalog.tags.forEach { expected ->
        val existing = existingTags[expected.id]?.payload
        if (existing == null) {
            val saved = schemaStore.saveTag(unlocked, expected, nextSchemaWriteContext())
            refreshManifest(saved.encryptedManifest)
        } else {
            val existingBindingIds = existing.propertyBindings.mapTo(hashSetOf()) { it.propertyId }
            val missingCoreBindings = expected.propertyBindings.filter { it.propertyId !in existingBindingIds }
            if (missingCoreBindings.isNotEmpty()) {
                val nextOrderStart = (existing.propertyBindings.maxOfOrNull { it.order } ?: -1) + 1
                val appended = missingCoreBindings.mapIndexed { index, binding ->
                    binding.copy(order = nextOrderStart + index)
                }
                val healed = existing.copy(propertyBindings = existing.propertyBindings + appended)
                val saved = schemaStore.saveTag(unlocked, healed, nextSchemaWriteContext())
                refreshManifest(saved.encryptedManifest)
            }
        }
    }
}

/**
 * 为已存在的内置属性补齐缺失的系统选项 ID，不修改用户已定制的选项名称或颜色。
 *
 * @param existing 工作区当前属性定义。
 * @param expected 当前基线期望的内置属性定义。
 * @return 需要补齐时返回新定义，否则返回 `null`。
 */
private fun mergeMissingSystemOptions(
    existing: PropertyDefinition,
    expected: PropertyDefinition,
): PropertyDefinition? {
    val missing = expected.options.filter { preset -> existing.options.none { it.id == preset.id } }
    if (missing.isEmpty() && (!expected.hierarchical || existing.hierarchical)) return null
    return existing.copy(
        hierarchical = existing.hierarchical || expected.hierarchical,
        options = existing.options + missing,
    )
}

/**
 * 构造英文环境下「记忆」内置类型的初始化文案。
 *
 * @return 英文记忆类型与核心属性文案集合。
 */
private fun englishMemorySchemaLabels(): MemorySchemaLabels = MemorySchemaLabels(
    typeName = "Memory",
    tier = "Memory Tier",
    tierCore = "Core",
    tierRegular = "Regular",
    tierEphemeral = "Ephemeral",
    category = "Category",
    categoryPreference = "Preference",
    categoryFact = "Fact",
    categoryDecision = "Decision",
    categoryLesson = "Lesson",
    categoryProject = "Project",
    categoryPerson = "Person",
    scope = "Scope",
    scopeGlobal = "Global",
    status = "Status",
    statusActive = "Active",
    statusOutdated = "Outdated",
    statusSuperseded = "Superseded",
    memoryKey = "Memory Key",
    sourceAgent = "Source Agent",
    importance = "Importance",
    importanceHigh = "High",
    importanceMedium = "Medium",
    importanceLow = "Low",
)

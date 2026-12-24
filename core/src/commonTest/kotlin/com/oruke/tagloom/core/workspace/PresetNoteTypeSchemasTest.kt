package com.oruke.tagloom.core.workspace

import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteValidator
import com.oruke.tagloom.core.model.SemanticColorTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 验证系统推荐的 9 类预置笔记类型定义、模板块合法性、共享属性去重与中英文别名检索。
 */
class PresetNoteTypeSchemasTest {

    /** 验证中英文两套预置目录均含 9 个唯一类型、合法颜色与零校验错误的模板块。 */
    @Test
    fun catalogProducesNineValidBundlesInChineseAndEnglish() {
        listOf(PresetNoteTypeLabels(), PresetNoteTypeLabels.english()).forEach { labels ->
            val catalog = PresetNoteTypeSchemas.catalog(labels)
            assertEquals(9, catalog.size)
            assertEquals(9, catalog.map { it.tag.id }.distinct().size)
            assertEquals(9, catalog.map { it.tag.name.lowercase() }.distinct().size)

            catalog.forEach { bundle ->
                assertTrue(bundle.tag.iconKey?.isNotBlank() == true, "${bundle.key} must have an iconKey")
                assertTrue(
                    SemanticColorTokens.normalize(bundle.tag.colorToken) != null,
                    "${bundle.key} must use a valid SemanticColorToken",
                )
                assertEquals(listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID), bundle.tag.parentTagIds)

                val providedPropertyIds = bundle.properties.mapTo(mutableSetOf()) { it.id }
                bundle.tag.propertyBindings.forEach { binding ->
                    assertTrue(
                        binding.propertyId in providedPropertyIds,
                        "${bundle.key} binding ${binding.propertyId} must be included in bundle.properties",
                    )
                }

                assertTrue(bundle.tag.templateBlocks.isNotEmpty(), "${bundle.key} should define starter templateBlocks")
                val validationErrors = NoteValidator.validate(
                    Note(title = "", directTagIds = emptyList(), blocks = bundle.tag.templateBlocks),
                )
                assertTrue(
                    validationErrors.isEmpty(),
                    "${bundle.key} templateBlocks invalid: ${validationErrors.joinToString()}",
                )
            }
        }
    }

    /** 验证按需启用多个类型时，共享属性自动跳过已有定义且绝不重复写入。 */
    @Test
    fun resolveMissingPropertiesSkipsAlreadyPersistedSharedProperties() {
        val catalog = PresetNoteTypeSchemas.catalog()
        val task = catalog.single { it.key == PresetNoteTypeKey.TASK }
        val issue = catalog.single { it.key == PresetNoteTypeKey.ISSUE }
        val daily = catalog.single { it.key == PresetNoteTypeKey.DAILY }

        val workspacePropIds = WorkspaceDefaultSchemas.propertyDefinitions().mapTo(mutableSetOf()) { it.id }

        // 日记复用工作区内置日期属性，不应重复下发 DEFAULT_DATE_PROPERTY_ID。
        val missingForDaily = PresetNoteTypeSchemas.resolveMissingProperties(daily, workspacePropIds)
        assertFalse(missingForDaily.any { it.id == WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID })
        assertTrue(missingForDaily.any { it.id == PresetNoteTypeSchemas.DAILY_MOOD_PROPERTY_ID })
        assertTrue(missingForDaily.any { it.id == PresetNoteTypeSchemas.RATING_PROPERTY_ID })

        // 先启用任务后，再启用问题排查不应重复下发共享的「优先级」和「关联项目」。
        val missingForTask = PresetNoteTypeSchemas.resolveMissingProperties(task, workspacePropIds)
        workspacePropIds += missingForTask.map { it.id }

        val missingForIssue = PresetNoteTypeSchemas.resolveMissingProperties(issue, workspacePropIds)
        assertFalse(missingForIssue.any { it.id == PresetNoteTypeSchemas.PRIORITY_PROPERTY_ID })
        assertFalse(missingForIssue.any { it.id == PresetNoteTypeSchemas.RELATED_PROJECT_PROPERTY_ID })
        assertTrue(missingForIssue.any { it.id == PresetNoteTypeSchemas.ISSUE_STATUS_PROPERTY_ID })
        assertTrue(missingForIssue.any { it.id == PresetNoteTypeSchemas.ISSUE_ENV_PROPERTY_ID })
    }

    /** 验证中英文关键词与常用缩写别名均可精准命中对应预置类型。 */
    @Test
    fun matchesQuerySupportsChineseEnglishAndCommonAliases() {
        val catalog = PresetNoteTypeSchemas.catalog()
        val design = catalog.single { it.key == PresetNoteTypeKey.DESIGN_DOC }
        val daily = catalog.single { it.key == PresetNoteTypeKey.DAILY }
        val issue = catalog.single { it.key == PresetNoteTypeKey.ISSUE }

        assertTrue(PresetNoteTypeSchemas.matchesQuery(design, "ADR"))
        assertTrue(PresetNoteTypeSchemas.matchesQuery(design, "架构"))
        assertTrue(PresetNoteTypeSchemas.matchesQuery(daily, "daily"))
        assertTrue(PresetNoteTypeSchemas.matchesQuery(daily, "日记"))
        assertTrue(PresetNoteTypeSchemas.matchesQuery(issue, "bug"))
        assertFalse(PresetNoteTypeSchemas.matchesQuery(issue, "unmatched-xyz"))
    }
}

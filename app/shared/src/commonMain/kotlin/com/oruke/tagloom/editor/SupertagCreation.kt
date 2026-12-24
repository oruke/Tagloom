package com.oruke.tagloom.editor

import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import kotlinx.serialization.json.JsonPrimitive

/**
 * 按名称检索超级标签，并始终将内置 Note 放在首位。
 *
 * @param query 用户输入；忽略首尾空白和大小写。
 * @return 排序稳定的匹配目录，不推断任何图标。
 */
internal fun TagloomEditorState.findSupertags(query: String): List<TagDefinition> = tagDefinitions
    .filter { it.name.contains(query.trim(), ignoreCase = true) }
    .sortedWith(
        compareBy<TagDefinition> { it.id != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
            .thenBy { it.name.lowercase() }
            .thenBy { it.id.value },
    )

/**
 * 只在用户确认超级标签后创建笔记，依次应用类型绑定、正文模板块实例化与智能时间初始值；取消选择不经过此入口。
 *
 * 1. 创建空白草稿并绑定对象类型（触发 `SNAPSHOT` 默认值物化）。
 * 2. 若目标类型声明了 [TagDefinition.templateBlocks]，深拷贝并分配全新不透明 [BlockId]（同步重映射父子引用）。
 * 3. 对「日记」自动预填今天日期及当天标题，对「会议纪要」自动预填当前日期时间。
 * 以上初始化步骤均不压入用户撤销栈，确保新建后按 `Ctrl+Z` 不会误清空模板。
 *
 * @param tagId 已确认目录中的超级标签 ID。
 * @param initialLocalDate 当前用户时区本地日期（`YYYY-MM-DD`），用于日记自动填日期与标题；为空则跳过。
 * @param initialDateTimeIso 当前时刻的规范 UTC ISO-8601 时间戳，用于会议纪要自动填会议时间；为空则跳过。
 */
internal fun TagloomEditorState.createDocumentWithSupertag(
    tagId: TagId,
    initialLocalDate: String? = null,
    initialDateTimeIso: String? = null,
) {
    val definition = tagDefinitions.firstOrNull { it.id == tagId } ?: throw IllegalArgumentException("missing-supertag")
    createDocument()
    if (tagId != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID) {
        setAppliedObjectType(tagId)
    }

    val instantiatedBlocks = instantiateTemplateBlocks(definition.templateBlocks)
    val boundPropertyIds = definition.propertyBindings.mapTo(mutableSetOf()) { it.propertyId }
    val normalizedLocalDate = initialLocalDate?.trim()?.takeIf { it.isNotEmpty() }
    val normalizedDateTime = initialDateTimeIso?.trim()?.takeIf { it.isNotEmpty() }

    if (instantiatedBlocks != null || normalizedLocalDate != null || normalizedDateTime != null) {
        val nowStamp = currentEditorTimestamp()
        updateSelectedNote(recordHistory = false) { note ->
            val updatedProps = note.propertyValues.toMutableMap()
            var updatedTitle = note.title

            if (tagId == PresetNoteTypeSchemas.DAILY_TYPE_ID && normalizedLocalDate != null) {
                if (updatedTitle.isBlank() || updatedTitle == contentNames.untitledNote) {
                    updatedTitle = normalizedLocalDate
                }
                if (WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID in boundPropertyIds &&
                    WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID !in updatedProps
                ) {
                    updatedProps[WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID] = NotePropertyValue(
                        value = JsonPrimitive(normalizedLocalDate),
                        source = PropertyValueSource.USER,
                        updatedAt = nowStamp,
                    )
                }
            }

            if (tagId == PresetNoteTypeSchemas.MEETING_TYPE_ID && normalizedDateTime != null) {
                if (PresetNoteTypeSchemas.MEETING_TIME_PROPERTY_ID in boundPropertyIds &&
                    PresetNoteTypeSchemas.MEETING_TIME_PROPERTY_ID !in updatedProps
                ) {
                    updatedProps[PresetNoteTypeSchemas.MEETING_TIME_PROPERTY_ID] = NotePropertyValue(
                        value = JsonPrimitive(normalizedDateTime),
                        source = PropertyValueSource.USER,
                        updatedAt = nowStamp,
                    )
                }
            }

            note.copy(
                title = updatedTitle,
                blocks = instantiatedBlocks ?: note.blocks,
                propertyValues = updatedProps,
            )
        }
    }

    // 新建初始化产生的撤销记录全部清空，保证新文档以干净撤销起点开始编辑。
    selectedDocumentId?.let(undoHistory::removeDocument)
    filterText = ""
}

/**
 * 深拷贝超级标签的正文模板块并为每个活跃块重新生成唯一不透明 [BlockId]，同时保持嵌套父子关系一致。
 *
 * @param templateBlocks 类型定义中保存的模板块列表。
 * @return 新生成的独立块列表；模板为空或无活跃块时返回 `null`。
 */
private fun TagloomEditorState.instantiateTemplateBlocks(templateBlocks: List<Block>): List<Block>? {
    val active = templateBlocks.filterNot(Block::deleted)
    if (active.isEmpty()) return null
    val idMap = active.associate { block -> block.id to BlockId(createEditorId("block")) }
    return active.map { block ->
        block.copy(
            id = requireNotNull(idMap[block.id]),
            parentId = block.parentId?.let { parent -> idMap[parent] },
            deleted = false,
        )
    }
}

/**
 * 判断笔记是否直接或经父级继承引用超级标签。
 *
 * @param note 待检查笔记。
 * @param tagId 被引用的超级标签。
 * @return 笔记的可达继承闭包包含目标时为 true。
 */
internal fun TagloomEditorState.referencesSupertag(note: Note, tagId: TagId): Boolean {
    val visited = mutableSetOf<TagId>()
    val pending = note.directTagIds.toMutableList()
    while (pending.isNotEmpty()) {
        val current = pending.removeAt(pending.lastIndex)
        if (!visited.add(current)) continue
        if (current == tagId) return true
        pending += tagDefinitions.firstOrNull { it.id == current }?.parentTagIds.orEmpty()
    }
    return tagId == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID
}

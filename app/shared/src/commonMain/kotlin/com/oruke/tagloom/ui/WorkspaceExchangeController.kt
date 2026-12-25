package com.oruke.tagloom.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.oruke.tagloom.core.exchange.BookmarkExchangeCodec
import com.oruke.tagloom.core.exchange.BookmarkImportPlan
import com.oruke.tagloom.core.exchange.NoteMarkdownExchangeCodec
import com.oruke.tagloom.core.exchange.SchemaConflictStrategy
import com.oruke.tagloom.core.exchange.SchemaExchangeCodec
import com.oruke.tagloom.core.exchange.SchemaImportPlan
import com.oruke.tagloom.core.exchange.TagloomSchemaExchangeBundle
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.LinkNotePolicy
import com.oruke.tagloom.core.model.LinkUrl
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.SemanticColorTokens
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaultSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.upsertPropertyDefinition
import com.oruke.tagloom.editor.upsertTagDefinition
import com.oruke.tagloom.platform.DocumentFileGateway
import com.oruke.tagloom.platform.ExportedTextFile
import com.oruke.tagloom.platform.WorkspaceGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** 承载 Markdown 导入完成后的统计摘要。 */
internal data class MarkdownBatchImportSummary(
    /** 成功导入新建的笔记篇数。 */
    val importedCount: Int,
    /** 自动补充的普通 `#标签` 数量。 */
    val createdTagCount: Int,
    /** 非阻断解析警告数量。 */
    val warningCount: Int,
)

/** 承载浏览器书签导入完成后的统计摘要。 */
internal data class BookmarkBatchImportSummary(
    /** 本次新建的链接条数。 */
    val createdCount: Int,
    /** 因 URL 重复跳过的书签条数。 */
    val skippedDuplicateCount: Int,
    /** 忽略的非法协议（如 javascript:）条数。 */
    val invalidUrlCount: Int,
    /** 为已有重复链接补充分组的条数。 */
    val backfilledGroupCount: Int,
)

/**
 * 统一编排 Markdown 笔记、笔记类型 Schema JSON 与浏览器书签 HTML/JSON 三类导入导出流程。
 *
 * 所有工作区写入均严格通过 [WorkspaceGateway] 权威事务通道落盘，绝不绕过单写入者锁直接操作文件。
 */
internal class WorkspaceExchangeController(
    /** 当前解锁工作区的权威事务网关；纯内存预览模式下可为空。 */
    private val gateway: WorkspaceGateway?,
    /** 当前会话的编辑器文档与目录状态。 */
    private val editor: TagloomEditorState,
) {
    /** 当前是否有导入或导出事务正在执行，用于防止并发重入。 */
    var busy by mutableStateOf(false)
        private set

    /**
     * 通过系统文件选择器多选 `.md` 文件并逐篇导入为新笔记（含 YAML Frontmatter 类型/属性/标签映射）。
     *
     * @param files 平台文档交换网关。
     * @param pickerTitle 选择器标题。
     * @return 成功导入统计；用户取消或未选中文件返回 `null`。
     */
    suspend fun importMarkdownNotes(
        files: DocumentFileGateway,
        pickerTitle: String,
    ): MarkdownBatchImportSummary? {
        if (busy) return null
        busy = true
        return try {
            val selected = files.pickTextFiles(
                title = pickerTitle,
                extensions = listOf("md", "markdown"),
                allowMultiple = true,
            )
            if (selected.isEmpty()) return null

            val timestamp = editor.currentEditorTimestamp()
            var importedCount = 0
            var createdTagCount = 0
            var warningCount = 0
            var firstImportedId: ObjectId? = null

            for (file in selected) {
                val plan = NoteMarkdownExchangeCodec.importFromMarkdown(
                    rawMarkdown = file.content,
                    fallbackFileName = file.fileName,
                    importedAt = timestamp,
                    tags = editor.tagDefinitions.toList(),
                    properties = editor.propertyDefinitions.toList(),
                    blockIdFactory = { index -> BlockId(editor.createEditorId("blk-$index")) },
                )
                warningCount += plan.warnings.size

                // 若 Frontmatter 携带新的普通 #标签，先通过权威属性事务追加选项，再补入新笔记属性值。
                var finalNote = plan.note
                if (plan.missingOrdinaryTags.isNotEmpty()) {
                    val (addedIds, newlyCreated) = ensureOrdinaryTagOptions(plan.missingOrdinaryTags)
                    createdTagCount += newlyCreated
                    val existingIds = (finalNote.propertyValues[WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID]?.value as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content }
                        .orEmpty()
                    val mergedIds = (existingIds + addedIds).distinct()
                    if (mergedIds.isNotEmpty()) {
                        finalNote = finalNote.copy(
                            propertyValues = finalNote.propertyValues + (
                                WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID to NotePropertyValue(
                                    value = JsonArray(mergedIds.map(::JsonPrimitive)),
                                    source = PropertyValueSource.USER,
                                    updatedAt = timestamp,
                                )
                                ),
                        )
                    }
                }

                val saved = persistNewNote(finalNote, timestamp)
                if (firstImportedId == null) firstImportedId = saved.id
                importedCount += 1
            }

            firstImportedId?.let(editor::selectDocument)
            MarkdownBatchImportSummary(
                importedCount = importedCount,
                createdTagCount = createdTagCount,
                warningCount = warningCount,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            busy = false
        }
    }

    /**
     * 将选定或全部非系统笔记批量导出为含 YAML Frontmatter 的 Markdown ZIP 压缩包。
     *
     * @param files 平台文档交换网关。
     * @param targetNotes 待导出的笔记列表；为空时默认导出全部非系统笔记。
     * @return 用户确认并写出成功返回导出篇数；取消返回 `0`。
     */
    suspend fun exportMarkdownZip(
        files: DocumentFileGateway,
        targetNotes: List<Note>? = null,
    ): Int {
        if (busy) return 0
        busy = true
        return try {
            val notesToExport = targetNotes ?: editor.documents
                .filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.id) }
                .map { it.note }
            if (notesToExport.isEmpty()) return 0
            val exported = NoteMarkdownExchangeCodec.exportBatch(
                notes = notesToExport,
                tags = editor.tagDefinitions.toList(),
                properties = editor.propertyDefinitions.toList(),
            )
            val saved = files.saveTextFilesZip(
                suggestedFileName = "tagloom-notes.zip",
                files = exported.map { ExportedTextFile(it.fileName, it.content) },
            )
            if (saved) exported.size else 0
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            busy = false
        }
    }

    /**
     * 导出指定（或全部）笔记类型 Schema 与依赖属性为版本化 JSON 文件。
     *
     * @param files 平台文档交换网关。
     * @param selectedTags 待导出的超级标签列表。
     * @param suggestedBaseName 建议文件基名（不含 `.json`）。
     * @return 写出成功返回 `true`，取消返回 `false`。
     */
    suspend fun exportSchemaJson(
        files: DocumentFileGateway,
        selectedTags: List<TagDefinition>,
        suggestedBaseName: String = "tagloom-note-types",
    ): Boolean {
        if (busy || selectedTags.isEmpty()) return false
        busy = true
        return try {
            val bundle = SchemaExchangeCodec.exportBundle(
                selectedTags = selectedTags,
                allProperties = editor.propertyDefinitions.toList(),
                exportedAt = editor.currentEditorTimestamp(),
            )
            val encoded = SchemaExchangeCodec.encodeJson(bundle)
            val safeBase = NoteMarkdownExchangeCodec.sanitizeFileBaseName(suggestedBaseName)
            files.saveTextFile(
                suggestedFileName = "$safeBase.json",
                content = encoded,
                extension = "json",
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            busy = false
        }
    }

    /**
     * 从文件选择器读取并校验一份 Schema JSON 交换包，供导入预览弹窗展示。
     *
     * @param files 平台文档交换网关。
     * @param pickerTitle 选择器标题。
     * @return 合法的交换包；取消返回 `null`，格式不合法抛出异常由调用方提示。
     */
    suspend fun pickSchemaBundle(
        files: DocumentFileGateway,
        pickerTitle: String,
    ): TagloomSchemaExchangeBundle? {
        val picked = files.pickTextFiles(
            title = pickerTitle,
            extensions = listOf("json"),
            allowMultiple = false,
        ).firstOrNull() ?: return null
        return SchemaExchangeCodec.decodeJson(picked.content)
    }

    /**
     * 按用户选定的冲突策略执行 Schema 交换包落盘，严格遵守 7 个系统内置类型的「只扩不减」保护。
     *
     * @param bundle 已校验的 Schema 交换包。
     * @param strategy 冲突解决策略。
     * @return 实际落盘后的规划摘要。
     */
    suspend fun commitSchemaImport(
        bundle: TagloomSchemaExchangeBundle,
        strategy: SchemaConflictStrategy,
    ): SchemaImportPlan {
        busy = true
        return try {
            val plan = SchemaExchangeCodec.planImport(
                bundle = bundle,
                existingTags = editor.tagDefinitions.toList(),
                existingProperties = editor.propertyDefinitions.toList(),
                strategy = strategy,
                idFactory = { editor.createEditorId("imp") },
            )
            for (property in plan.propertiesToSave) {
                val saved = gateway?.savePropertyDefinition(property)?.definition ?: property
                editor.upsertPropertyDefinition(saved)
            }
            for (tag in plan.tagsToSave) {
                val saved = gateway?.saveTagDefinition(tag)?.definition ?: tag
                editor.upsertTagDefinition(saved)
            }
            plan
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            busy = false
        }
    }

    /**
     * 导入 Chrome / Edge / Firefox 导出的 Netscape Bookmark HTML 或 Tagloom 书签 JSON，
     * 自动创建嵌套分组树并按规范化 URL 去重。
     *
     * @param files 平台文档交换网关。
     * @param pickerTitle 选择器标题。
     * @param defaultGroupName 缺失分组属性时使用的默认分组名称。
     * @return 导入统计摘要；取消返回 `null`。
     */
    suspend fun importBookmarks(
        files: DocumentFileGateway,
        pickerTitle: String,
        defaultGroupName: String,
    ): BookmarkBatchImportSummary? {
        if (busy) return null
        busy = true
        return try {
            val picked = files.pickTextFiles(
                title = pickerTitle,
                extensions = listOf("html", "htm", "json"),
                allowMultiple = false,
            ).firstOrNull() ?: return null
            val entries = BookmarkExchangeCodec.parseAuto(picked.content)
            val existingGroup = editor.propertyDefinitions.firstOrNull { it.id == LinkNoteSchemas.GROUP_ID }
                ?: LinkNoteSchemas.properties(defaultGroupName).last()
            val existingLinkDocs = editor.documents.filter { LinkNoteSchemas.TYPE_ID in it.note.directTagIds }
            val plan: BookmarkImportPlan = BookmarkExchangeCodec.planImport(
                entries = entries,
                existingGroupProperty = existingGroup,
                existingLinkNotes = existingLinkDocs.map { it.id to it.note },
                idFactory = { editor.createEditorId("bm") },
            )

            // 步骤 1：若有新文件夹分组，先提交层级分组目录属性。
            plan.updatedGroupProperty?.let { updatedGroup ->
                val savedGroup = gateway?.savePropertyDefinition(updatedGroup)?.definition ?: updatedGroup
                editor.upsertPropertyDefinition(savedGroup)
            }

            // 步骤 2：逐条新建去重后的链接笔记。
            val timestamp = editor.currentEditorTimestamp()
            for (item in plan.linksToCreate) {
                val parsedUrl = LinkUrl.parse(item.canonicalUrl) ?: continue
                var linkNote = LinkNotePolicy.create(
                    url = parsedUrl,
                    groupId = item.groupOptionId,
                    timestamp = timestamp,
                ).copy(title = item.title)
                if (item.description.isNotBlank()) {
                    linkNote = linkNote.copy(
                        propertyValues = linkNote.propertyValues + (
                            WorkspaceDefaults.DEFAULT_TEXT_PROPERTY_ID to NotePropertyValue(
                                value = JsonPrimitive(item.description),
                                source = PropertyValueSource.USER,
                                updatedAt = timestamp,
                            )
                            ),
                    )
                }
                persistNewNote(linkNote, timestamp)
            }

            // 步骤 3：为已存在但未分组的重复链接补充分组。
            for ((noteId, groupOptionId) in plan.existingGroupBackfills) {
                val doc = editor.documents.firstOrNull { it.id == noteId } ?: continue
                val updatedNote = doc.note.copy(
                    propertyValues = doc.note.propertyValues + (
                        LinkNoteSchemas.GROUP_ID to NotePropertyValue(
                            value = JsonPrimitive(groupOptionId),
                            source = PropertyValueSource.USER,
                            updatedAt = timestamp,
                        )
                        ),
                )
                val saved = gateway?.saveNote(doc.id, updatedNote, doc.revision)
                val idx = editor.documents.indexOfFirst { it.id == noteId }
                if (idx >= 0) {
                    editor.documents[idx] = doc.copy(
                        note = saved?.note ?: updatedNote,
                        revision = saved?.revision ?: doc.revision,
                        updatedAt = saved?.updatedAt ?: timestamp,
                        dirty = false,
                        persisted = true,
                    )
                }
            }

            BookmarkBatchImportSummary(
                createdCount = plan.linksToCreate.size,
                skippedDuplicateCount = plan.skippedDuplicateCount,
                invalidUrlCount = plan.invalidUrlCount,
                backfilledGroupCount = plan.existingGroupBackfills.size,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            busy = false
        }
    }

    /**
     * 将当前工作区所有链接笔记导出为标准浏览器 Netscape HTML 或结构化 JSON 书签文件。
     *
     * @param files 平台文档交换网关。
     * @param asJson `true` 导出 JSON，`false` 导出标准 Netscape HTML。
     * @return 导出条数；取消或无链接返回 `0`。
     */
    suspend fun exportBookmarks(
        files: DocumentFileGateway,
        asJson: Boolean,
    ): Int {
        if (busy) return 0
        busy = true
        return try {
            val groupProp = editor.propertyDefinitions.firstOrNull { it.id == LinkNoteSchemas.GROUP_ID }
            val entries = BookmarkExchangeCodec.extractFromLinkNotes(
                linkNotes = editor.documents.map { it.note },
                groupProperty = groupProp,
            )
            if (entries.isEmpty()) return 0
            val saved = if (asJson) {
                files.saveTextFile(
                    suggestedFileName = "tagloom-bookmarks.json",
                    content = BookmarkExchangeCodec.exportJson(entries, editor.currentEditorTimestamp()),
                    extension = "json",
                )
            } else {
                files.saveTextFile(
                    suggestedFileName = "tagloom-bookmarks.html",
                    content = BookmarkExchangeCodec.exportNetscapeHtml(entries),
                    extension = "html",
                )
            }
            if (saved) entries.size else 0
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            busy = false
        }
    }

    /** 确保缺失的普通 `#标签` 选项落盘到 `DEFAULT_TAGS_PROPERTY_ID`，返回 `(全部目标选项ID, 新增数)`。 */
    private suspend fun ensureOrdinaryTagOptions(labels: List<String>): Pair<List<String>, Int> {
        val current = editor.propertyDefinitions.firstOrNull { it.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID }
            ?: WorkspaceDefaultSchemas.ordinaryTagsPropertyDefinition()
        val updatedOptions = current.options.toMutableList()
        val resolvedIds = mutableListOf<String>()
        var addedCount = 0
        labels.map(String::trim).filter(String::isNotEmpty).distinct().forEach { label ->
            val existing = updatedOptions.firstOrNull {
                it.id.equals(label, ignoreCase = true) || it.label.equals(label, ignoreCase = true)
            }
            if (existing != null) {
                resolvedIds += existing.id
            } else {
                val created = PropertyOption(
                    id = "tag-opt-${editor.createEditorId("opt")}",
                    label = label.take(64),
                    colorToken = SemanticColorTokens.nextAutoColorToken(updatedOptions.map(PropertyOption::colorToken)),
                )
                updatedOptions += created
                resolvedIds += created.id
                addedCount += 1
            }
        }
        if (addedCount > 0) {
            val nextDef = current.copy(
                optionInputMode = PropertyOptionInputMode.FREE,
                options = updatedOptions,
            )
            val saved = gateway?.savePropertyDefinition(nextDef)?.definition ?: nextDef
            editor.upsertPropertyDefinition(saved)
        }
        return resolvedIds to addedCount
    }

    /** 通过工作区权威事务新建一篇笔记并立即加入内存文档集合。 */
    private suspend fun persistNewNote(note: Note, timestamp: String): EditorDocument {
        val saved = gateway?.saveNote(null, note, null)
        val document = EditorDocument(
            id = saved?.id ?: ObjectId(editor.createEditorId("note")),
            note = saved?.note ?: note,
            revision = saved?.revision,
            createdAt = saved?.createdAt ?: timestamp,
            updatedAt = saved?.updatedAt ?: timestamp,
            dirty = false,
            persisted = saved != null,
        )
        editor.documents.add(0, document)
        return document
    }
}

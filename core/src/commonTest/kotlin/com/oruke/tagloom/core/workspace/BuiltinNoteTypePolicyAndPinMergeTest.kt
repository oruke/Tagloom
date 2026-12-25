package com.oruke.tagloom.core.workspace

import com.oruke.tagloom.core.domain.property.PropertyOptionChangePolicy
import com.oruke.tagloom.core.model.ActorId
import com.oruke.tagloom.core.model.ChangeId
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.SemanticColorTokens
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.model.TransactionId
import com.oruke.tagloom.core.protocol.CanonicalJson
import com.oruke.tagloom.core.sync.ChangeKind
import com.oruke.tagloom.core.sync.ChangeOperation
import com.oruke.tagloom.core.sync.HybridLogicalTime
import com.oruke.tagloom.core.sync.MergeSide
import com.oruke.tagloom.core.sync.NoteMergeVersion
import com.oruke.tagloom.core.sync.NoteReplicaPayloadMerge
import com.oruke.tagloom.core.sync.NoteThreeWayMergeService
import com.oruke.tagloom.core.sync.ObjectChange
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 验证 7 个内置类型的「只扩不减」规则以及 Note 置顶字段的序列化与三方合并行为。 */
class BuiltinNoteTypePolicyAndPinMergeTest {
    /** 验证内置 7 个类型与可选 5 个预置互补且核心属性均不可删改，但允许扩展。 */
    @Test
    fun enforcesSevenBuiltinTypesExtendOnlyRules() {
        val catalog = BuiltinNoteTypePolicy.defaultCatalog()
        assertEquals(7, catalog.tags.size)
        assertEquals(BuiltinNoteTypePolicy.BUILTIN_TAG_IDS, catalog.tags.mapTo(linkedSetOf()) { it.id })
        assertEquals(5, BuiltinNoteTypePolicy.optionalPresetCatalog().size)

        // 7 个内置类型全部禁止删除。
        catalog.tags.forEach { tag ->
            assertTrue(BuiltinNoteTypePolicy.validateTagDelete(tag.id).isNotEmpty(), "内置类型 ${tag.id.value} 不应允许删除")
        }

        // 根 Note 允许新增扩展属性、修改颜色和模板，但锁定名称与父类型。
        val root = catalog.tags.first { it.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
        val customPropId = PropertyId("custom-ext-prop")
        val extendedRoot = root.copy(
            colorToken = SemanticColorTokens.BLUE,
            propertyBindings = root.propertyBindings + TagPropertyBinding(customPropId, order = 99),
        )
        assertTrue(BuiltinNoteTypePolicy.validateTagSave(root, extendedRoot).isEmpty())
        assertTrue(BuiltinNoteTypePolicy.validateTagSave(root, root.copy(name = "Other")).isNotEmpty())
        assertTrue(BuiltinNoteTypePolicy.validateTagSave(root, root.copy(parentTagIds = listOf(LinkNoteSchemas.TYPE_ID))).isNotEmpty())
        assertTrue(BuiltinNoteTypePolicy.validateTagSave(root, root.copy(propertyBindings = emptyList())).isNotEmpty())

        // 链接类型核心属性不可移除，但允许新增自定义属性。
        val link = catalog.tags.first { it.id == LinkNoteSchemas.TYPE_ID }
        assertTrue(BuiltinNoteTypePolicy.validateTagSave(link, link.copy(propertyBindings = link.propertyBindings.drop(1))).isNotEmpty())
        val extendedLink = link.copy(
            colorToken = SemanticColorTokens.TEAL,
            propertyBindings = link.propertyBindings + TagPropertyBinding(customPropId, order = 5),
        )
        assertTrue(BuiltinNoteTypePolicy.validateTagSave(link, extendedLink).isEmpty())

        // 内置属性允许追加选项与重命名，但禁止更改字段类型或删除系统选项 ID。
        val taskStatus = catalog.properties.first { it.id == PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID }
        val expandedStatus = taskStatus.copy(
            name = "当前进度",
            options = taskStatus.options.map { opt ->
                if (opt.id == "done") opt.copy(label = "已完结", colorToken = SemanticColorTokens.TEAL) else opt
            } + PropertyOption("review", "待验收", SemanticColorTokens.PURPLE),
        )
        assertTrue(BuiltinNoteTypePolicy.validatePropertySave(taskStatus, expandedStatus).isEmpty())
        assertTrue(BuiltinNoteTypePolicy.validatePropertySave(taskStatus, taskStatus.copy(type = PropertyTypes.TEXT)).isNotEmpty())
        assertFailsWith<IllegalArgumentException> {
            PropertyOptionChangePolicy.requireSafeUpdate(
                previous = taskStatus,
                next = taskStatus.copy(options = taskStatus.options.filterNot { it.id == "done" }),
                notes = emptyList(),
                tags = catalog.tags,
            )
        }
    }

    /** 验证 Note.pinned 与 pinnedOrder 向后兼容反序列化及并发三方合并。 */
    @Test
    fun supportsPinnedBackwardsCompatAndThreeWayMerge() {
        val legacyJson = """{"title":"Legacy","directTagIds":["default-note-tag"]}"""
        val decoded = CanonicalJson.decodeFromString(Note.serializer(), legacyJson)
        assertFalse(decoded.pinned)
        assertNull(decoded.pinnedOrder)

        val objectId = ObjectId("note-pin-merge")
        val base = Note(title = "Dashboard", directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID))
        val localNote = base.copy(pinned = true, pinnedOrder = 10L)
        val remoteNote = base.copy(title = "Home Dashboard")
        val baseChange = sampleChange(objectId, "chg-base", emptyList(), "actor-a", 1_000L)
        val localChange = sampleChange(objectId, "chg-local", listOf(baseChange.changeId), "actor-a", 2_000L)
        val remoteChange = sampleChange(objectId, "chg-remote", listOf(baseChange.changeId), "actor-b", 2_100L)

        val merged = NoteThreeWayMergeService.merge(
            objectId = objectId,
            base = base,
            local = NoteMergeVersion(localNote, localChange),
            remote = NoteMergeVersion(remoteNote, remoteChange),
            knownChanges = listOf(baseChange, localChange, remoteChange),
            mergedAt = "2026-12-24T12:00:00Z",
        )
        assertEquals("Home Dashboard", merged.note.title)
        assertTrue(merged.note.pinned)
        assertEquals(10L, merged.note.pinnedOrder)
        assertTrue(merged.conflicts.isEmpty())

        val replicaMerged = NoteReplicaPayloadMerge.merge(
            objectId = objectId,
            basePayload = CanonicalJson.format.encodeToJsonElement(Note.serializer(), base),
            localPayload = CanonicalJson.format.encodeToJsonElement(Note.serializer(), localNote),
            remotePayload = CanonicalJson.format.encodeToJsonElement(Note.serializer(), remoteNote),
            localChange = localChange,
            remoteChange = remoteChange,
            history = listOf(baseChange, localChange, remoteChange),
            mergedAt = "2026-12-24T12:00:00Z",
            winner = MergeSide.REMOTE,
        )
        val replicaDecoded = CanonicalJson.format.decodeFromJsonElement(Note.serializer(), replicaMerged.payload)
        assertFalse(replicaMerged.conflicted)
        assertEquals("Home Dashboard", replicaDecoded.title)
        assertTrue(replicaDecoded.pinned)
        assertEquals(10L, replicaDecoded.pinnedOrder)
    }

    /** 构造最小合法 Change 用于三方合并单元测试。 */
    private fun sampleChange(
        objectId: ObjectId,
        id: String,
        parents: List<ChangeId>,
        actor: String,
        millis: Long,
    ): ObjectChange = ObjectChange(
        changeId = ChangeId(id),
        objectId = objectId,
        parentChangeIds = parents,
        actorId = ActorId(actor),
        hybridLogicalTime = HybridLogicalTime(millis, 0, ActorId(actor)),
        baseSnapshotRevision = null,
        transactionId = TransactionId("tx-$id"),
        kind = if (parents.isEmpty()) ChangeKind.CREATE else ChangeKind.UPDATE,
        operations = listOf(ChangeOperation(type = "test-op", payload = JsonPrimitive(id))),
    )
}

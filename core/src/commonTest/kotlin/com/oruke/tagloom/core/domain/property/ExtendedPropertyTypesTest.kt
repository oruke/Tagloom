package com.oruke.tagloom.core.domain.property

import com.oruke.tagloom.core.model.ActorId
import com.oruke.tagloom.core.model.BaseTableBlockContent
import com.oruke.tagloom.core.model.BaseTableColumn
import com.oruke.tagloom.core.model.BaseTableColumnId
import com.oruke.tagloom.core.model.BaseTableColumnTypes
import com.oruke.tagloom.core.model.BaseTableEditor
import com.oruke.tagloom.core.model.BaseTableRow
import com.oruke.tagloom.core.model.BaseTableRowId
import com.oruke.tagloom.core.model.BaseTableScalarCell
import com.oruke.tagloom.core.model.BaseTableTextCell
import com.oruke.tagloom.core.model.DatabaseDefinition
import com.oruke.tagloom.core.model.DatabaseId
import com.oruke.tagloom.core.model.FieldRef
import com.oruke.tagloom.core.model.FieldRefKinds
import com.oruke.tagloom.core.model.FilterExpr
import com.oruke.tagloom.core.model.FilterExprKinds
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionTree
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.PropertyValueSource
import com.oruke.tagloom.core.model.QueryPredicateOperators
import com.oruke.tagloom.core.model.QuerySpec
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.model.ViewDefinition
import com.oruke.tagloom.core.model.ViewId
import com.oruke.tagloom.core.query.DatabaseProjectionService
import com.oruke.tagloom.core.query.ProjectionNote
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 验证扩展属性类型（cascader/time/relation/rating/progress）的模型不变式、值校验、BaseTable 与数据集子树筛选。 */
class ExtendedPropertyTypesTest {
    /** 验证级联属性的任意层级模式与仅末级叶子模式约束。 */
    @Test
    fun validatesCascaderOptionsAndLeafOnlyConstraint() {
        val options = listOf(
            PropertyOption("china", "中国"),
            PropertyOption("zj", "浙江", parentOptionId = "china"),
            PropertyOption("hz", "杭州", parentOptionId = "zj"),
            PropertyOption("nb", "宁波", parentOptionId = "zj"),
        )
        assertFalse(PropertyOptionTree.isLeaf(options, "china"))
        assertFalse(PropertyOptionTree.isLeaf(options, "zj"))
        assertTrue(PropertyOptionTree.isLeaf(options, "hz"))
        assertEquals(listOf("hz", "nb"), PropertyOptionTree.childrenOf(options, "zj").map { it.id })

        val anyLevel = PropertyDefinition(
            id = PropertyId("prop-region"),
            name = "地区",
            type = PropertyTypes.CASCADER,
            options = options,
            hierarchical = true,
            cascaderLeafOnly = false,
        )
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("china"), anyLevel))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("zj"), anyLevel))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("hz"), anyLevel))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("unknown"), anyLevel))

        val leafOnly = anyLevel.copy(cascaderLeafOnly = true)
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("china"), leafOnly))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("zj"), leafOnly))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("hz"), leafOnly))

        assertFailsWith<IllegalArgumentException> {
            PropertyDefinition(
                id = PropertyId("bad-leaf-flag"),
                name = "非级联开启末级限制",
                type = PropertyTypes.TEXT,
                cascaderLeafOnly = true,
            )
        }
    }

    /** 验证 time、rating、progress 与 relation 的严格合法与非法值边界。 */
    @Test
    fun validatesTimeRatingProgressAndRelationValues() {
        val timeDef = PropertyDefinition(PropertyId("prop-time"), "开始时间", PropertyTypes.TIME)
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("00:00"), timeDef))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("09:30"), timeDef))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive("23:59:59"), timeDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("24:00"), timeDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("9:30"), timeDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("12:60"), timeDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(930), timeDef))

        val ratingDef = PropertyDefinition(PropertyId("prop-rating"), "评分", PropertyTypes.RATING)
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive(1), ratingDef))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive(5), ratingDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(0), ratingDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(6), ratingDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(3.5), ratingDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("3"), ratingDef))

        val progressDef = PropertyDefinition(PropertyId("prop-progress"), "进度", PropertyTypes.PROGRESS)
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive(0), progressDef))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive(75), progressDef))
        assertTrue(PropertyValueValidator.accepts(JsonPrimitive(100), progressDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(-1), progressDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(101), progressDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive(50.5), progressDef))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("50"), progressDef))

        val multiRel = PropertyDefinition(
            id = PropertyId("prop-rel-multi"),
            name = "相关项目",
            type = PropertyTypes.RELATION,
            relationMultiple = true,
        )
        assertTrue(PropertyValueValidator.accepts(JsonArray(listOf(JsonPrimitive("n1"), JsonPrimitive("n2"))), multiRel))
        assertFalse(PropertyValueValidator.accepts(JsonArray(listOf(JsonPrimitive("n1"), JsonPrimitive("n1"))), multiRel))
        assertFalse(PropertyValueValidator.accepts(JsonArray(listOf(JsonPrimitive("  "))), multiRel))
        assertFalse(PropertyValueValidator.accepts(JsonPrimitive("n1"), multiRel))

        val singleRel = multiRel.copy(relationMultiple = false)
        assertTrue(PropertyValueValidator.accepts(JsonArray(listOf(JsonPrimitive("n1"))), singleRel))
        assertFalse(PropertyValueValidator.accepts(JsonArray(listOf(JsonPrimitive("n1"), JsonPrimitive("n2"))), singleRel))
    }

    /** 验证 BaseTable 支持 TIME 列校验与文本/时间列类型转换。 */
    @Test
    fun supportsTimeColumnInBaseTable() {
        val colId = BaseTableColumnId("col-time")
        val rowId = BaseTableRowId("row-1")
        val table = BaseTableBlockContent(
            columns = listOf(
                BaseTableColumn(colId, "a0", RichText(listOf(InlineRun("时间"))), BaseTableColumnTypes.TEXT),
            ),
            rows = listOf(
                BaseTableRow(rowId, "a0", mapOf(colId to BaseTableTextCell(RichText(listOf(InlineRun("14:30")))))),
            ),
        )
        val converted = BaseTableEditor.changeColumnType(table, colId, BaseTableColumnTypes.TIME)
        assertEquals(BaseTableColumnTypes.TIME, converted.columns.single().type)
        assertEquals(BaseTableScalarCell(BaseTableColumnTypes.TIME, "14:30"), converted.rows.single().cells[colId])
        assertTrue(com.oruke.tagloom.core.model.BaseTableValidator.validate(converted).isEmpty())

        val invalidTimeTable = converted.copy(
            rows = listOf(BaseTableRow(rowId, "a0", mapOf(colId to BaseTableScalarCell(BaseTableColumnTypes.TIME, "25:99")))),
        )
        assertEquals(
            listOf("invalid_scalar_value"),
            com.oruke.tagloom.core.model.BaseTableValidator.validate(invalidTimeTable).map { it.code },
        )
    }

    /** 验证数据集投影对 cascader 子树筛选（IS_DESCENDANT_OF）及 rating/progress/time/relation 过滤生效。 */
    @Test
    fun projectsCascaderSubtreeAndExtendedPropertyFilters() {
        val rootTagId = TagId("tag-note")
        val taskTagId = TagId("tag-task")
        val deptId = PropertyId("prop-dept")
        val ratingId = PropertyId("prop-rating")
        val timeId = PropertyId("prop-time")
        val relId = PropertyId("prop-rel")

        val deptProp = PropertyDefinition(
            id = deptId,
            name = "部门",
            type = PropertyTypes.CASCADER,
            hierarchical = true,
            options = listOf(
                PropertyOption("eng", "技术部"),
                PropertyOption("backend", "后端组", parentOptionId = "eng"),
                PropertyOption("sync", "同步引擎", parentOptionId = "backend"),
                PropertyOption("design", "设计部"),
            ),
        )
        val ratingProp = PropertyDefinition(ratingId, "评分", PropertyTypes.RATING)
        val timeProp = PropertyDefinition(timeId, "站会时间", PropertyTypes.TIME)
        val relProp = PropertyDefinition(relId, "依赖任务", PropertyTypes.RELATION)

        val tags = listOf(
            TagDefinition(rootTagId, "Note"),
            TagDefinition(
                id = taskTagId,
                name = "Task",
                parentTagIds = listOf(rootTagId),
                propertyBindings = listOf(
                    TagPropertyBinding(deptId, order = 0),
                    TagPropertyBinding(ratingId, order = 1),
                    TagPropertyBinding(timeId, order = 2),
                    TagPropertyBinding(relId, order = 3),
                ),
            ),
        )
        val properties = listOf(deptProp, ratingProp, timeProp, relProp)
        val notes = listOf(
            ProjectionNote(
                id = ObjectId("note-1"),
                note = Note(
                    title = "同步协议改造",
                    directTagIds = listOf(taskTagId),
                    propertyValues = mapOf(
                        deptId to NotePropertyValue(JsonPrimitive("sync"), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        ratingId to NotePropertyValue(JsonPrimitive(5), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        timeId to NotePropertyValue(JsonPrimitive("10:00"), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        relId to NotePropertyValue(JsonArray(listOf(JsonPrimitive("note-2"))), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                    ),
                ),
                revision = ObjectRevision(ActorId("dev-1"), 1),
                createdAt = "2026-09-16T00:00:00Z",
                updatedAt = "2026-09-16T00:00:00Z",
            ),
            ProjectionNote(
                id = ObjectId("note-2"),
                note = Note(
                    title = "后端基础库",
                    directTagIds = listOf(taskTagId),
                    propertyValues = mapOf(
                        deptId to NotePropertyValue(JsonPrimitive("backend"), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        ratingId to NotePropertyValue(JsonPrimitive(3), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        timeId to NotePropertyValue(JsonPrimitive("09:00"), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                    ),
                ),
                revision = ObjectRevision(ActorId("dev-1"), 1),
                createdAt = "2026-09-16T00:00:00Z",
                updatedAt = "2026-09-16T00:00:00Z",
            ),
            ProjectionNote(
                id = ObjectId("note-3"),
                note = Note(
                    title = "视觉规范",
                    directTagIds = listOf(taskTagId),
                    propertyValues = mapOf(
                        deptId to NotePropertyValue(JsonPrimitive("design"), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        ratingId to NotePropertyValue(JsonPrimitive(4), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                        timeId to NotePropertyValue(JsonPrimitive("15:30"), PropertyValueSource.USER, updatedAt = "2026-09-16T00:00:00Z"),
                    ),
                ),
                revision = ObjectRevision(ActorId("dev-1"), 1),
                createdAt = "2026-09-16T00:00:00Z",
                updatedAt = "2026-09-16T00:00:00Z",
            ),
        )
        val database = DatabaseDefinition(
            id = DatabaseId("db-1"),
            name = "任务库",
            sourceTypeId = taskTagId,
            creationTypeId = taskTagId,
            defaultViewId = ViewId("view-1"),
        )
        val service = DatabaseProjectionService(rootTagId)

        // 1. 级联子树筛选：选择父级 "eng" 命中 "sync" 与 "backend"，排除 "design"
        val subtreeView = ViewDefinition(
            id = ViewId("view-1"),
            databaseId = database.id,
            name = "技术部视角",
            orderKey = "a0",
            query = QuerySpec(
                filter = FilterExpr(
                    kind = FilterExprKinds.PREDICATE,
                    field = FieldRef(FieldRefKinds.PROPERTY, propertyId = deptId),
                    operator = QueryPredicateOperators.IS_DESCENDANT_OF,
                    value = JsonPrimitive("eng"),
                ),
            ),
        )
        val subtreeResult = service.project(database, subtreeView, notes, tags, properties)
        assertEquals(setOf(ObjectId("note-1"), ObjectId("note-2")), subtreeResult.rows.map { it.noteId }.toSet())

        // 2. 评分数值过滤 > 3
        val ratingView = subtreeView.copy(
            query = QuerySpec(
                filter = FilterExpr(
                    kind = FilterExprKinds.PREDICATE,
                    field = FieldRef(FieldRefKinds.PROPERTY, propertyId = ratingId),
                    operator = QueryPredicateOperators.GT,
                    value = JsonPrimitive(3),
                ),
            ),
        )
        val ratingResult = service.project(database, ratingView, notes, tags, properties)
        assertEquals(setOf(ObjectId("note-1"), ObjectId("note-3")), ratingResult.rows.map { it.noteId }.toSet())

        // 3. 关系包含过滤
        val relView = subtreeView.copy(
            query = QuerySpec(
                filter = FilterExpr(
                    kind = FilterExprKinds.PREDICATE,
                    field = FieldRef(FieldRefKinds.PROPERTY, propertyId = relId),
                    operator = QueryPredicateOperators.CONTAINS_ANY,
                    values = listOf(JsonPrimitive("note-2")),
                ),
            ),
        )
        val relResult = service.project(database, relView, notes, tags, properties)
        assertEquals(listOf(ObjectId("note-1")), relResult.rows.map { it.noteId })
    }
}

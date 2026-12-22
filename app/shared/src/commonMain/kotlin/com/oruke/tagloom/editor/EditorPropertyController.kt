package com.oruke.tagloom.editor

import com.oruke.tagloom.core.domain.property.PropertyValueValidator
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NotePropertyValue
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyValueSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * 编排编辑器中全部可写属性类型（文本、数值、布尔、日期/时间/日期时间、单选、多选、级联、关联、评分与进度）的读取与用户覆盖写入。
 *
 * @param timestampProvider 提供属性更新时间。
 * @param updateNote 把纯 Note 转换交回编辑器状态。
 */
class EditorPropertyController(
    private val timestampProvider: () -> String,
    private val updateNote: (((Note) -> Note) -> Unit),
) {
    /**
     * 读取字符串型属性值；非字符串或未设置时返回空文本。
     *
     * @param note 当前笔记。
     * @param propertyId 属性 ID。
     * @return 可直接放入文本控件的值。
     */
    fun stringValue(
        note: Note,
        propertyId: PropertyId,
    ): String = note.propertyValues[propertyId]?.value?.jsonPrimitive?.contentOrNull.orEmpty()

    /**
     * 读取布尔属性值；未设置或类型不匹配时为空。
     *
     * @param note 当前笔记。
     * @param propertyId 属性 ID。
     * @return 已保存布尔值或 null。
     */
    fun booleanValue(
        note: Note,
        propertyId: PropertyId,
    ): Boolean? = note.propertyValues[propertyId]?.value?.jsonPrimitive?.booleanOrNull

    /**
     * 读取整数型属性值（如评分或进度）；未设置或非整数时为空。
     *
     * @param note 当前笔记。
     * @param propertyId 属性 ID。
     * @return 已保存整数值或 null。
     */
    fun intValue(
        note: Note,
        propertyId: PropertyId,
    ): Int? = runCatching {
        val primitive = note.propertyValues[propertyId]?.value?.jsonPrimitive ?: return@runCatching null
        if (primitive.isString) null else primitive.intOrNull
    }.getOrNull()

    /**
     * 读取多选或关系属性的稳定字符串 ID 列表。
     *
     * @param note 当前笔记。
     * @param propertyId 属性 ID。
     * @return 忽略非字符串成员后的稳定 ID 列表。
     */
    fun stringListValue(
        note: Note,
        propertyId: PropertyId,
    ): List<String> = runCatching {
        note.propertyValues[propertyId]?.value?.jsonArray
            ?.mapNotNull { element -> element.jsonPrimitive.contentOrNull }
            .orEmpty()
    }.getOrDefault(emptyList())

    /**
     * 写入或清除文本、URL 或邮箱属性。
     *
     * @param propertyId 文本属性 ID。
     * @param value 用户输入文本；空白会移除显式值。
     */
    fun updateText(
        propertyId: PropertyId,
        value: String,
    ) {
        updateString(propertyId, value)
    }

    /**
     * 写入或清除单选与级联属性的稳定选项 ID。
     *
     * @param propertyId 单选或级联属性 ID。
     * @param optionId 稳定选项 ID；为空时清除。
     */
    fun updateSelect(
        propertyId: PropertyId,
        optionId: String?,
    ) {
        updateString(propertyId, optionId.orEmpty())
    }

    /**
     * 写入或清除级联属性的稳定节点 ID。
     *
     * @param propertyId 级联属性 ID。
     * @param optionId 稳定节点 ID；为空时清除。
     */
    fun updateCascader(
        propertyId: PropertyId,
        optionId: String?,
    ) {
        updateSelect(propertyId, optionId)
    }

    /**
     * 写入 ISO `YYYY-MM-DD` 日期，空白表示清除。
     *
     * @param propertyId 日期属性 ID。
     * @param value 用户日期文本。
     */
    fun updateDate(
        propertyId: PropertyId,
        value: String,
    ) {
        val normalized = value.trim()
        require(normalized.isEmpty() || PropertyValueValidator.acceptsDate(normalized)) {
            "日期必须使用合法的 YYYY-MM-DD"
        }
        updateValue(propertyId, normalized.takeIf(String::isNotEmpty)?.let(::JsonPrimitive))
    }

    /**
     * 写入 UTC 或带偏移的 ISO-8601 日期时间，空白表示清除。
     *
     * @param propertyId 日期时间属性 ID。
     * @param value 规范日期时间文本。
     */
    fun updateDateTime(
        propertyId: PropertyId,
        value: String,
    ) {
        val normalized = value.trim()
        require(normalized.isEmpty() || PropertyValueValidator.acceptsDateTime(normalized)) {
            "日期时间必须包含合法日期、时间与时区偏移"
        }
        updateValue(propertyId, normalized.takeIf(String::isNotEmpty)?.let(::JsonPrimitive))
    }

    /**
     * 写入无时区本地时间（`HH:mm` 或 `HH:mm:ss`），空白表示清除。
     *
     * @param propertyId 时间属性 ID。
     * @param value 规范本地时间文本。
     */
    fun updateTime(
        propertyId: PropertyId,
        value: String,
    ) {
        val normalized = value.trim()
        require(normalized.isEmpty() || PropertyValueValidator.acceptsTime(normalized)) {
            "时间必须使用合法的 HH:mm 或 HH:mm:ss"
        }
        updateValue(propertyId, normalized.takeIf(String::isNotEmpty)?.let(::JsonPrimitive))
    }

    /**
     * 写入有限数值或在空白时清除属性。
     *
     * @param propertyId 数值属性 ID。
     * @param value 用户数值文本。
     */
    fun updateNumber(
        propertyId: PropertyId,
        value: String,
    ) {
        val normalized = value.trim()
        if (normalized.isEmpty()) {
            updateValue(propertyId, null)
            return
        }
        val number = normalized.toDoubleOrNull()
        require(number != null && number.isFinite()) { "请输入有效数值" }
        updateValue(propertyId, JsonPrimitive(number))
    }

    /**
     * 写入或清除 1–5 整数评分属性。
     *
     * @param propertyId 评分属性 ID。
     * @param stars 1 到 5 之间的星级；为空时清除。
     */
    fun updateRating(
        propertyId: PropertyId,
        stars: Int?,
    ) {
        require(stars == null || stars in 1..5) { "评分必须位于 1 到 5 之间" }
        updateValue(propertyId, stars?.let(::JsonPrimitive))
    }

    /**
     * 写入或清除 0–100 整数百分比进度属性。
     *
     * @param propertyId 进度属性 ID。
     * @param percent 0 到 100 之间的整数百分比；为空时清除。
     */
    fun updateProgress(
        propertyId: PropertyId,
        percent: Int?,
    ) {
        require(percent == null || percent in 0..100) { "进度百分比必须位于 0 到 100 之间" }
        updateValue(propertyId, percent?.let(::JsonPrimitive))
    }

    /**
     * 写入或清除布尔属性。
     *
     * @param propertyId 布尔属性 ID。
     * @param value 用户选择；为空时清除显式值。
     */
    fun updateBoolean(
        propertyId: PropertyId,
        value: Boolean?,
    ) {
        updateValue(propertyId, value?.let(::JsonPrimitive))
    }

    /**
     * 写入多选属性的稳定选项 ID 列表。
     *
     * @param propertyId 多选属性 ID。
     * @param optionIds 当前全部已选选项 ID；空列表表示清除。
     */
    fun updateMultiSelect(
        propertyId: PropertyId,
        optionIds: List<String>,
    ) {
        val values = optionIds.filter(String::isNotBlank).distinct()
        updateValue(propertyId, values.takeIf(List<String>::isNotEmpty)?.let { ids ->
            JsonArray(ids.map(::JsonPrimitive))
        })
    }

    /**
     * 写入关系属性的稳定关联笔记 ID 列表。
     *
     * @param propertyId 关系属性 ID。
     * @param noteIds 关联目标笔记稳定 ID 列表；空列表表示清除。
     */
    fun updateRelation(
        propertyId: PropertyId,
        noteIds: List<String>,
    ) {
        val values = noteIds.map(String::trim).filter(String::isNotEmpty).distinct()
        updateValue(propertyId, values.takeIf(List<String>::isNotEmpty)?.let { ids ->
            JsonArray(ids.map(::JsonPrimitive))
        })
    }

    /**
     * 以用户来源写入规范字符串值，或在空值时移除属性。
     *
     * @param propertyId 目标属性。
     * @param rawValue 未规范用户输入。
     */
    private fun updateString(
        propertyId: PropertyId,
        rawValue: String,
    ) {
        val value = rawValue.trim()
        updateValue(propertyId, value.takeIf(String::isNotEmpty)?.let(::JsonPrimitive))
    }

    /**
     * 以用户来源写入任意已校验 JSON 值，或在空值时移除属性。
     *
     * @param propertyId 目标属性。
     * @param value 已按属性类型校验的 JSON 值；为空时清除。
     */
    private fun updateValue(
        propertyId: PropertyId,
        value: JsonElement?,
    ) {
        updateNote { note ->
            val values = note.propertyValues.toMutableMap()
            if (value == null) {
                values.remove(propertyId)
            } else {
                values[propertyId] = NotePropertyValue(
                    value = value,
                    source = PropertyValueSource.USER,
                    overridden = true,
                    updatedAt = timestampProvider(),
                )
            }
            note.copy(propertyValues = values)
        }
    }
}

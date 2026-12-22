package com.oruke.tagloom.ui

import androidx.compose.runtime.Composable
import com.oruke.tagloom.core.model.PropertyTypes
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 全应用统一的可创建、可编辑属性类型列表。
 *
 * 属性定义弹窗与渐进式新增属性浮层共享此常量，确保所有入口暴露的能力完全一致。
 */
internal val EDITABLE_PROPERTY_TYPES: List<String> = listOf(
    PropertyTypes.TEXT,
    PropertyTypes.NUMBER,
    PropertyTypes.BOOLEAN,
    PropertyTypes.DATE,
    PropertyTypes.DATETIME,
    PropertyTypes.TIME,
    PropertyTypes.SELECT,
    PropertyTypes.MULTI_SELECT,
    PropertyTypes.CASCADER,
    PropertyTypes.RELATION,
    PropertyTypes.RATING,
    PropertyTypes.PROGRESS,
    PropertyTypes.URL,
    PropertyTypes.EMAIL,
)

/**
 * 返回属性 schema 类型在当前 Locale 下的紧凑展示名称。
 *
 * @return 用户可识别的属性类型。
 */
@Composable
internal fun String.localizedDisplayName(): String = when (this) {
    PropertyTypes.TEXT -> stringResource(Res.string.editor_property_type_text)
    PropertyTypes.NUMBER -> stringResource(Res.string.editor_property_type_number)
    PropertyTypes.BOOLEAN -> stringResource(Res.string.editor_property_type_boolean)
    PropertyTypes.DATE -> stringResource(Res.string.editor_property_type_date)
    PropertyTypes.DATETIME -> stringResource(Res.string.editor_property_type_datetime)
    PropertyTypes.TIME -> stringResource(Res.string.editor_property_type_time)
    PropertyTypes.SELECT -> stringResource(Res.string.editor_property_type_select)
    PropertyTypes.MULTI_SELECT -> stringResource(Res.string.editor_property_type_multi_select)
    PropertyTypes.CASCADER -> stringResource(Res.string.editor_property_type_cascader)
    PropertyTypes.URL -> stringResource(Res.string.editor_property_type_url)
    PropertyTypes.EMAIL -> stringResource(Res.string.editor_property_type_email)
    PropertyTypes.RELATION -> stringResource(Res.string.editor_property_type_relation)
    PropertyTypes.RATING -> stringResource(Res.string.editor_property_type_rating)
    PropertyTypes.PROGRESS -> stringResource(Res.string.editor_property_type_progress)
    PropertyTypes.FILE -> stringResource(Res.string.editor_property_type_file)
    PropertyTypes.FORMULA -> stringResource(Res.string.editor_property_type_formula)
    else -> this
}

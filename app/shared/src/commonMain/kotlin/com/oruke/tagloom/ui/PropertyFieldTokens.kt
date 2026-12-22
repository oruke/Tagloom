package com.oruke.tagloom.ui

import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.TagId

/**
 * 统一属性编辑控件在不同业务容器中的密度与呈现变体。
 *
 * 同一属性类型在笔记属性行、数据集表格和超级标签默认值编辑中复用同一套交互逻辑，
 * 仅通过该枚举区分紧凑度、字号和内边距。
 */
internal enum class PropertyFieldVariant {
    /** 笔记标题下方元数据属性行。 */
    METADATA_ROW,

    /** Database 表格或正文 BaseTable 单元格。 */
    TABLE_CELL,

    /** Supertag 属性绑定的默认值编辑器。 */
    BINDING_DEFAULT,
}

/**
 * 供 `relation` 关系属性选择器展示和过滤的轻量笔记候选摘要。
 */
internal data class RelationNoteOption(
    /** 目标笔记稳定 ID。 */
    val id: ObjectId,
    /** 目标笔记当前标题；空标题由 UI 回退为未命名文案。 */
    val title: String,
    /** 目标笔记已应用的直接标签 ID 列表，用于按 `relationTargetTagId` 过滤。 */
    val tagIds: List<TagId>,
)

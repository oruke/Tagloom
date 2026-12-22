package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.domain.property.EffectiveProperty
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.setPropertyAttached
import com.oruke.tagloom.time.TemporalKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 在标题下方元数据区渲染一项紧凑属性值。
 *
 * @param state 编辑器状态。
 * @param document 当前文档。
 * @param property 已完成标签继承、手动绑定和默认值解析的有效属性。
 * @param onEditDefinition 请求编辑工作区级 schema。
 * @param onEditSourceTag 请求编辑提供当前约束的对象类型。
 * @param onCreateOption 请求持久化并选择自由输入选项。
 * @param modifier 外部属性网格布局修饰符。
 */
@Composable
internal fun WorkspacePropertyValueEditor(
    state: TagloomEditorState,
    document: EditorDocument,
    property: EffectiveProperty,
    onEditDefinition: (PropertyDefinition) -> Unit,
    onEditSourceTag: (TagDefinition) -> Unit,
    onCreateOption: (PropertyId, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val definition = requireNotNull(property.definition)
    var menuOpen by remember(document.id, definition.id) { mutableStateOf(false) }
    val hoverSource = remember(document.id, definition.id) { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val manuallyAttached = document.note.manualPropertyBindings.any { binding -> binding.propertyId == definition.id }
    val required = property.binding?.required == true
    val rowBg by animateFlatInteractiveSurfaceColor(
        hovered = hovered || menuOpen,
        onChromeContainer = true,
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp)
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(rowBg)
            .hoverable(hoverSource)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (required) "${definition.name} *" else definition.name,
            modifier = Modifier
                .width(76.dp)
                .padding(end = 6.dp)
                .tagloomHandPointer()
                .clickable { menuOpen = true },
            style = MaterialTheme.typography.bodySmall,
            color = if (hovered || menuOpen) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.weight(1f)) {
            PropertyValueControl(state, document, property, onCreateOption)
        }
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
            if (hovered || menuOpen) {
                val moreInteraction = remember(document.id, definition.id) { MutableInteractionSource() }
                val moreHovered by moreInteraction.collectIsHoveredAsState()
                val moreBg by animateFlatInteractiveSurfaceColor(
                    hovered = moreHovered,
                    selected = menuOpen,
                    onChromeContainer = true,
                )
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(moreBg)
                        .hoverable(moreInteraction)
                        .tagloomHandPointer()
                        .clickable { menuOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "⋯",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (moreHovered || menuOpen) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            TagloomDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                TagloomMenuItem(
                    text = stringResource(Res.string.editor_property_edit_definition),
                    onClick = {
                        menuOpen = false
                        onEditDefinition(definition)
                    },
                )
                property.sourceTagId?.let { sourceTagId ->
                    state.tagDefinitions.firstOrNull { tag -> tag.id == sourceTagId }?.let { sourceTag ->
                        TagloomMenuItem(
                            text = stringResource(
                                Res.string.editor_property_edit_source_type,
                                sourceTag.name,
                            ),
                            onClick = {
                                menuOpen = false
                                onEditSourceTag(sourceTag)
                            },
                        )
                    }
                }
                if (manuallyAttached) {
                    TagloomMenuDivider()
                    TagloomMenuItem(
                        text = stringResource(Res.string.editor_property_remove_from_note),
                        destructive = true,
                        onClick = {
                            menuOpen = false
                            state.setPropertyAttached(definition.id, attached = false)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 按属性类型分发到对应的统一值编辑控件。
 *
 * @param state 编辑器状态。
 * @param document 当前文档。
 * @param property 完整有效属性。
 * @param onCreateOption 请求持久化并选择自由输入选项。
 */
@Composable
private fun PropertyValueControl(
    state: TagloomEditorState,
    document: EditorDocument,
    property: EffectiveProperty,
    onCreateOption: (PropertyId, String) -> Unit,
) {
    val definition = requireNotNull(property.definition)
    val editable = property.binding?.readonly != true
    when (definition.type) {
        PropertyTypes.TEXT -> MetadataTextProperty(state, definition, property.value, editable)

        PropertyTypes.URL -> UrlEmailPropertyControl(
            value = property.value.stringContent(),
            isUrl = true,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onValueChange = { next -> state.propertyEditor.updateText(definition.id, next) },
        )

        PropertyTypes.EMAIL -> UrlEmailPropertyControl(
            value = property.value.stringContent(),
            isUrl = false,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onValueChange = { next -> state.propertyEditor.updateText(definition.id, next) },
        )

        PropertyTypes.NUMBER -> NumberStepperControl(
            valueText = property.value.stringContent(),
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onCommit = { raw -> runCatching { state.propertyEditor.updateNumber(definition.id, raw) }.isSuccess },
        )

        PropertyTypes.DATE -> TemporalValueField(
            value = property.value.stringContent(),
            kind = TemporalKind.DATE,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onCommit = { next -> state.propertyEditor.updateDate(definition.id, next) },
        )

        PropertyTypes.DATETIME -> TemporalValueField(
            value = property.value.stringContent(),
            kind = TemporalKind.DATETIME,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onCommit = { next -> state.propertyEditor.updateDateTime(definition.id, next) },
        )

        PropertyTypes.TIME -> TemporalValueField(
            value = property.value.stringContent(),
            kind = TemporalKind.TIME,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onCommit = { next -> state.propertyEditor.updateTime(definition.id, next) },
        )

        PropertyTypes.BOOLEAN -> CompactBooleanSwitchControl(
            value = (property.value as? JsonPrimitive)?.booleanOrNull,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onChange = { next -> state.propertyEditor.updateBoolean(definition.id, next) },
        )

        PropertyTypes.SELECT -> MetadataSelectProperty(
            state, document, definition, property.value, editable, multiple = false, onCreateOption,
        )

        PropertyTypes.MULTI_SELECT -> MetadataSelectProperty(
            state, document, definition, property.value, editable, multiple = true, onCreateOption,
        )

        PropertyTypes.CASCADER -> CascaderValueField(
            definition = definition,
            selectedId = property.value.stringContent().ifBlank { null },
            editable = editable,
            state = state,
            variant = PropertyFieldVariant.METADATA_ROW,
            onCommit = { nextId -> state.propertyEditor.updateCascader(definition.id, nextId) },
        )

        PropertyTypes.RELATION -> {
            val candidates = remember(state.documents.toList()) {
                state.documents.map { doc ->
                    RelationNoteOption(doc.id, doc.note.title, doc.note.directTagIds)
                }
            }
            RelationPropertyControl(
                definition = definition,
                selectedNoteIds = property.value.stringListContent(),
                candidates = candidates,
                currentNoteId = document.id,
                editable = editable,
                variant = PropertyFieldVariant.METADATA_ROW,
                onCommit = { ids -> state.propertyEditor.updateRelation(definition.id, ids) },
                onOpenNote = { noteId -> state.selectDocument(noteId) },
            )
        }

        PropertyTypes.RATING -> RatingStarControl(
            rating = (property.value as? JsonPrimitive)?.intOrNull,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onChange = { next -> state.propertyEditor.updateRating(definition.id, next) },
        )

        PropertyTypes.PROGRESS -> ProgressBarControl(
            percent = (property.value as? JsonPrimitive)?.intOrNull,
            editable = editable,
            variant = PropertyFieldVariant.METADATA_ROW,
            onChange = { next -> state.propertyEditor.updateProgress(definition.id, next) },
        )

        else -> Column {
            Text(
                property.value?.toString()?.take(120).orEmpty().ifBlank { "—" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(
                    Res.string.editor_property_readonly_preserved,
                    definition.type.localizedDisplayName(),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 渲染纯文本属性的无边框输入。
 *
 * @param state 编辑器状态。
 * @param definition 属性定义。
 * @param effectiveValue 解析标签默认值后的当前展示值。
 * @param editable 当前标签约束是否允许编辑。
 */
@Composable
private fun MetadataTextProperty(
    state: TagloomEditorState,
    definition: PropertyDefinition,
    effectiveValue: JsonElement?,
    editable: Boolean,
) {
    val value = effectiveValue.stringContent()
    MetadataTextField(
        value = value,
        placeholder = if (editable) "—" else stringResource(Res.string.editor_property_readonly_placeholder),
        onValueChange = { next -> state.propertyEditor.updateText(definition.id, next) },
        readOnly = !editable,
    )
}

/**
 * 安全读取属性 JSON 值的标量文本。
 *
 * @return 字符串、数字或布尔值文本；类型不匹配时为空。
 */
private fun JsonElement?.stringContent(): String = runCatching {
    this?.jsonPrimitive?.contentOrNull.orEmpty()
}.getOrDefault("")

/**
 * 安全读取属性 JSON 数组中的非空字符串列表。
 *
 * @return 关联笔记 ID 或多选 ID 列表。
 */
private fun JsonElement?.stringListContent(): List<String> = (this as? JsonArray)
    ?.mapNotNull { element -> (element as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
    .orEmpty()

/**
 * 渲染元数据值使用的紧凑输入表面。
 *
 * @param value 当前文本。
 * @param placeholder 空值提示。
 * @param onValueChange 文本更新动作。
 * @param readOnly 是否禁止创建笔记覆盖值。
 * @param modifier 外部布局修饰符。
 */
@Composable
private fun MetadataTextField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    readOnly: Boolean = false,
    modifier: Modifier = Modifier,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        readOnly = readOnly,
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { innerTextField ->
            Box {
                if (value.isBlank()) {
                    Text(
                        placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                innerTextField()
            }
        },
    )
}

/**
 * 渲染属性值旁的低强调文字动作。
 *
 * @param label 动作文案。
 * @param enabled 是否响应点击。
 * @param onClick 点击动作。
 */
@Composable
internal fun MetadataInlineAction(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered && enabled, onChromeContainer = true)
    Text(
        label,
        modifier = Modifier
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(bg)
            .hoverable(interaction, enabled = enabled)
            .tagloomHandPointer(enabled)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        style = MaterialTheme.typography.bodySmall,
        color = when {
            !enabled -> MaterialTheme.colorScheme.outline
            hovered -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

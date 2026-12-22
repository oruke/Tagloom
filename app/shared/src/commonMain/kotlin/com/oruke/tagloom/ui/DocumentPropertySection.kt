package com.oruke.tagloom.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.domain.property.EffectiveProperty
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.PropertyDefinitionDestination
import com.oruke.tagloom.editor.TagloomEditorState
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染笔记描述下方的独立扁平属性卡片：支持一键折叠/展开、两列清晰分栏以及紧凑 `+ 添加属性` 入口。
 *
 * 当当前笔记尚未挂载任何属性时，不绘制空白大卡片，只展示轻量扁平的 `+ 添加属性` 触发按钮。
 *
 * @param state 当前编辑器状态。
 * @param document 当前笔记。
 * @param properties 已过滤内置描述和普通标签的有效属性。
 * @param onEditDefinition 请求编辑属性定义。
 * @param onEditSourceType 请求编辑属性来源类型。
 * @param onCreateOption 请求持久化自由选项。
 * @param onCreateProperty 请求持久化新属性及目标绑定。
 * @param onAttachExisting 请求把既有属性绑定到当前笔记或应用类型。
 */
@Composable
internal fun DocumentPropertySection(
    state: TagloomEditorState,
    document: EditorDocument,
    properties: List<EffectiveProperty>,
    onEditDefinition: (PropertyDefinition) -> Unit,
    onEditSourceType: (TagDefinition) -> Unit,
    onCreateOption: (PropertyId, String) -> Unit,
    onCreateProperty: (PropertyDefinition, PropertyDefinitionDestination) -> Unit,
    onAttachExisting: (PropertyDefinition, PropertyDefinitionDestination) -> Unit,
) {
    val effectiveIds = properties.map(EffectiveProperty::propertyId).toSet()
    if (properties.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AddPropertyPopover(
                state = state,
                document = document,
                effectivePropertyIds = effectiveIds,
                onCreateProperty = onCreateProperty,
                onAttachExisting = onAttachExisting,
            )
            HorizontalDivider(
                thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                color = tagloomSubtleDividerColor().copy(alpha = 0.55f),
            )
        }
        return
    }

    val primary = properties.filter { property -> property.documentPlacement() == DocumentPropertyPlacement.PRIMARY }
    val more = properties.filter { property -> property.documentPlacement() == DocumentPropertyPlacement.MORE }
    var cardExpanded by remember(document.id) { mutableStateOf(true) }
    var moreExpanded by remember(document.id) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("note-properties-card"),
        color = tagloomPanelContainerColor(),
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            PropertiesCardHeader(
                propertyCount = properties.size,
                expanded = cardExpanded,
                onToggleExpanded = { cardExpanded = !cardExpanded },
                trailingAction = {
                    AddPropertyPopover(
                        state = state,
                        document = document,
                        effectivePropertyIds = effectiveIds,
                        onCreateProperty = onCreateProperty,
                        onAttachExisting = onAttachExisting,
                        compactTrigger = true,
                    )
                },
            )
            AnimatedVisibility(
                visible = cardExpanded,
                enter = expandVertically(tween(150)) + fadeIn(tween(130)),
                exit = shrinkVertically(tween(130)) + fadeOut(tween(100)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                        color = tagloomSubtleDividerColor(),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        PropertyGrid(
                            state = state,
                            document = document,
                            properties = primary,
                            onEditDefinition = onEditDefinition,
                            onEditSourceType = onEditSourceType,
                            onCreateOption = onCreateOption,
                        )
                        if (more.isNotEmpty()) {
                            MorePropertiesToggle(
                                hiddenCount = more.size,
                                expanded = moreExpanded,
                                onToggle = { moreExpanded = !moreExpanded },
                            )
                            if (moreExpanded) {
                                PropertyGrid(
                                    state = state,
                                    document = document,
                                    properties = more,
                                    onEditDefinition = onEditDefinition,
                                    onEditSourceType = onEditSourceType,
                                    onCreateOption = onCreateOption,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染属性卡片顶部紧凑头栏，左侧提供一键折叠/展开开关与数量摘要，右侧放置快捷新增属性入口。
 *
 * @param propertyCount 当前笔记有效属性总数。
 * @param expanded 当前面板是否展开。
 * @param onToggleExpanded 切换折叠/展开回调。
 * @param trailingAction 右侧 `+ 添加属性` 入口组件。
 */
@Composable
private fun PropertiesCardHeader(
    propertyCount: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    trailingAction: @Composable () -> Unit,
) {
    val toggleInteraction = remember { MutableInteractionSource() }
    val toggleHovered by toggleInteraction.collectIsHoveredAsState()
    val toggleBg by animateFlatInteractiveSurfaceColor(
        hovered = toggleHovered,
        onChromeContainer = true,
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 0f else -90f,
        animationSpec = tween(140),
        label = "propertiesChevronRotation",
    )
    val toggleDescription = stringResource(
        if (expanded) Res.string.editor_properties_collapse else Res.string.editor_properties_expand,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                .background(toggleBg)
                .hoverable(toggleInteraction)
                .tagloomHandPointer()
                .clickable(role = Role.Button, onClick = onToggleExpanded)
                .semantics { contentDescription = toggleDescription }
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .testTag("note-properties-toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TagloomChevronDown(
                modifier = Modifier.size(10.dp).rotate(chevronRotation),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(Res.string.editor_properties_count, propertyCount),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = if (toggleHovered) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        trailingAction()
    }
}

/**
 * 渲染卡片内用于展开/收起次要（`MORE`）属性组的轻量按钮。
 *
 * @param hiddenCount 更多属性数量。
 * @param expanded 当前是否已展开。
 * @param onToggle 切换展开状态。
 */
@Composable
private fun MorePropertiesToggle(
    hiddenCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, onChromeContainer = true)

    Row(
        modifier = Modifier
            .padding(start = 2.dp, top = 2.dp)
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (expanded) {
                stringResource(Res.string.editor_properties_hide_more)
            } else {
                stringResource(Res.string.editor_properties_show_more, hiddenCount)
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 在宽编辑器中按两列带细竖线分割、窄编辑器中按一列渲染紧凑属性行。
 *
 * @param state 当前编辑器状态。
 * @param document 当前笔记。
 * @param properties 当前展示组属性。
 * @param onEditDefinition 请求编辑属性定义。
 * @param onEditSourceType 请求编辑来源类型。
 * @param onCreateOption 请求持久化自由选项。
 */
@Composable
private fun PropertyGrid(
    state: TagloomEditorState,
    document: EditorDocument,
    properties: List<EffectiveProperty>,
    onEditDefinition: (PropertyDefinition) -> Unit,
    onEditSourceType: (TagDefinition) -> Unit,
    onCreateOption: (PropertyId, String) -> Unit,
) {
    if (properties.isEmpty()) return
    val columnDividerColor = tagloomSubtleDividerColor().copy(alpha = 0.55f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columnCount = if (maxWidth >= 620.dp) 2 else 1
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (columnCount == 2) {
                        Modifier.drawBehind {
                            val centerX = size.width / 2f
                            val insetY = 4.dp.toPx()
                            drawLine(
                                color = columnDividerColor,
                                start = Offset(centerX, insetY),
                                end = Offset(centerX, (size.height - insetY).coerceAtLeast(insetY)),
                                strokeWidth = TagloomSurfaceTokens.HairlineBorderWidth.toPx(),
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            properties.chunked(columnCount).forEach { rowProperties ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(if (columnCount == 2) 16.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowProperties.forEach { property ->
                        WorkspacePropertyValueEditor(
                            state = state,
                            document = document,
                            property = property,
                            onEditDefinition = onEditDefinition,
                            onEditSourceTag = onEditSourceType,
                            onCreateOption = onCreateOption,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowProperties.size < columnCount) {
                        repeat(columnCount - rowProperties.size) { Spacer(Modifier.weight(1f).height(1.dp)) }
                    }
                }
            }
        }
    }
}

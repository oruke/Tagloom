package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionTree
import com.oruke.tagloom.editor.TagloomEditorState
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 统一级联属性（`cascader`）值展示与编辑控件。
 *
 * 宽屏使用横向多列联级面板 + 顶部完整路径模糊搜索；窄屏（`< 720.dp`）自动切换为底部面包屑钻取面板。
 * 支持 schema 级联约束 `cascaderLeafOnly`：关闭时允许直接选中任意父节点，开启时仅末级叶子可选。
 *
 * @param definition 级联属性定义。
 * @param selectedId 当前选中的稳定选项 ID；为空表示未选择。
 * @param editable 当前容器是否允许修改。
 * @param state 当前编辑器状态；非空时提供“管理级联目录”入口，数据集单元可传 null。
 * @param variant 容器密度变体。
 * @param onCommit 提交新选项 ID；null 表示清除。
 * @param modifier 外部布局与测试修饰符。
 */
@Composable
internal fun CascaderValueField(
    definition: PropertyDefinition,
    selectedId: String?,
    editable: Boolean,
    state: TagloomEditorState? = null,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onCommit: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember(definition.id) { mutableStateOf(false) }
    var manageOpen by remember(definition.id) { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pathText = remember(definition.options, selectedId) {
        PropertyOptionTree.label(definition.options, selectedId)
    }
    val selectedOption = remember(definition.options, selectedId) {
        definition.options.firstOrNull { it.id == selectedId }
    }
    val placeholder = if (variant == PropertyFieldVariant.TABLE_CELL || !editable) {
        "—"
    } else {
        stringResource(Res.string.property_cascader_placeholder)
    }

    val compactSnug = variant == PropertyFieldVariant.METADATA_ROW
    Box(modifier = modifier.then(if (compactSnug) Modifier else Modifier.fillMaxWidth())) {
        Row(
            modifier = Modifier
                .then(if (compactSnug) Modifier else Modifier.fillMaxWidth())
                .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                .background(
                    when {
                        open -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                        hovered && editable -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
                        else -> Color.Transparent
                    },
                )
                .hoverable(interaction)
                .tagloomHandPointer(editable)
                .clickable(enabled = editable, role = Role.Button) { open = true }
                .padding(
                    start = if (variant == PropertyFieldVariant.TABLE_CELL) 2.dp else 0.dp,
                    end = 4.dp,
                    top = 3.dp,
                    bottom = 3.dp,
                )
                .testTag("cascader-field-${definition.id.value}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = if (compactSnug) Modifier else Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (pathText.isNotBlank()) {
                    val chipColors = resolveTagloomChipColors(selectedOption?.colorToken)
                    Surface(
                        color = chipColors.container,
                        contentColor = chipColors.content,
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, chipColors.border),
                    ) {
                        Text(
                            text = pathText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp),
                            style = if (variant == PropertyFieldVariant.TABLE_CELL) {
                                MaterialTheme.typography.labelSmall
                            } else {
                                MaterialTheme.typography.labelMedium
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = placeholder,
                        style = if (variant == PropertyFieldVariant.TABLE_CELL) {
                            MaterialTheme.typography.bodySmall
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (editable && selectedId != null && (hovered || open)) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.editor_action_clear),
                    modifier = Modifier
                        .size(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .tagloomHandPointer()
                        .clickable { onCommit(null) }
                        .testTag("cascader-clear-${definition.id.value}"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (editable) {
                TagloomChevronDown(
                    modifier = Modifier.size(12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }

        if (open) {
            CascaderPickerPopover(
                definition = definition,
                selectedId = selectedId,
                canManage = state != null,
                onSelect = { nextId ->
                    onCommit(nextId)
                    open = false
                },
                onManage = {
                    open = false
                    manageOpen = true
                },
                onDismiss = { open = false },
            )
        }
    }

    if (manageOpen && state != null) {
        PropertyOptionManagementDialog(
            state = state,
            definition = definition,
            onDismiss = { manageOpen = false },
        )
    }
}

/**
 * 渲染自适应级联选择器弹层：宽屏横向多列级联，窄屏底部面包屑钻取。
 *
 * @param definition 级联属性定义。
 * @param selectedId 当前已选选项 ID。
 * @param canManage 是否允许打开级联目录管理弹窗。
 * @param onSelect 确认选中或清除后的回调。
 * @param onManage 打开目录管理弹窗的回调。
 * @param onDismiss 关闭选择器。
 */
@Composable
private fun CascaderPickerPopover(
    definition: PropertyDefinition,
    selectedId: String?,
    canManage: Boolean,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val compact = windowWidth < 720.dp
    if (compact) {
        Dialog(onDismissRequest = onDismiss) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 0.dp,
                    shadowElevation = 10.dp,
                ) {
                    CascaderCompactSheetContent(
                        definition = definition,
                        selectedId = selectedId,
                        canManage = canManage,
                        onSelect = onSelect,
                        onManage = onManage,
                    )
                }
            }
        }
    } else {
        TagloomDropdownMenu(
            expanded = true,
            onDismissRequest = onDismiss,
            modifier = Modifier.widthIn(min = 240.dp, max = 580.dp),
        ) {
            CascaderMultiColumnContent(
                definition = definition,
                selectedId = selectedId,
                canManage = canManage,
                onSelect = onSelect,
                onManage = onManage,
            )
        }
    }
}

/**
 * 桌面端横向多列级联面板与顶部完整路径模糊搜索。
 *
 * @param definition 级联属性定义。
 * @param selectedId 当前选中 ID。
 * @param canManage 是否显示目录管理入口。
 * @param onSelect 确认选择回调。
 * @param onManage 打开目录管理回调。
 */
@Composable
private fun CascaderMultiColumnContent(
    definition: PropertyDefinition,
    selectedId: String?,
    canManage: Boolean,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
) {
    var query by remember(definition.id) { mutableStateOf("") }
    var activePath by remember(definition.id, selectedId) {
        mutableStateOf(PropertyOptionTree.path(definition.options, selectedId).map { it.id })
    }
    val columns = remember(definition.options, activePath) {
        buildCascaderColumns(definition.options, activePath)
    }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }

    Column(
        modifier = Modifier.padding(8.dp).testTag("cascader-popover"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CascaderSearchBar(
            query = query,
            onQueryChange = { query = it },
            focusRequester = searchFocus,
        )

        if (query.isNotBlank()) {
            CascaderSearchResultList(
                definition = definition,
                query = query,
                selectedId = selectedId,
                onSelect = onSelect,
            )
        } else if (definition.options.isEmpty()) {
            Text(
                text = stringResource(Res.string.property_cascader_empty_children),
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                modifier = Modifier
                    .height(256.dp)
                    .horizontalScroll(rememberScrollState()),
            ) {
                columns.forEachIndexed { level, levelOptions ->
                    if (level > 0) {
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                    val expandedId = activePath.getOrNull(level)
                    Column(
                        modifier = Modifier
                            .width(176.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        levelOptions.forEach { option ->
                            val isLeaf = PropertyOptionTree.isLeaf(definition.options, option.id)
                            val isSelected = option.id == selectedId
                            val isExpanded = option.id == expandedId
                            CascaderColumnOptionRow(
                                option = option,
                                isLeaf = isLeaf,
                                leafOnly = definition.cascaderLeafOnly,
                                selected = isSelected,
                                expanded = isExpanded,
                                onExpand = {
                                    activePath = activePath.take(level) + option.id
                                },
                                onSelect = { onSelect(option.id) },
                            )
                        }
                    }
                }
            }
        }

        CascaderFooterBar(
            hasValue = selectedId != null,
            canManage = canManage,
            onClear = { onSelect(null) },
            onManage = onManage,
        )
    }
}

/**
 * 渲染横向级联单列中的一项选项行。
 *
 * - 末级叶子节点：整行点击即选中并关闭。
 * - 非末级父节点且允许选任意层级（`!leafOnly`）：左侧单选圆点可直接选中该父节点，点击行文字展开下级列。
 * - 非末级父节点且仅允许选末级（`leafOnly`）：整行点击仅展开下级列，展示右箭头指示。
 *
 * @param option 当前选项节点。
 * @param isLeaf 是否为末级叶子。
 * @param leafOnly 是否仅允许选择末级叶子。
 * @param selected 是否为当前已保存值。
 * @param expanded 是否位于当前展开路径中。
 * @param onExpand 展开该节点的下一级列。
 * @param onSelect 选中该节点为最终值。
 */
@Composable
private fun CascaderColumnOptionRow(
    option: PropertyOption,
    isLeaf: Boolean,
    leafOnly: Boolean,
    selected: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onSelect: () -> Unit,
) {
    val background = when {
        selected -> MaterialTheme.colorScheme.primaryContainer
        expanded -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .clickable {
                if (isLeaf) onSelect() else onExpand()
            }
            .padding(horizontal = 8.dp, vertical = 7.dp)
            .testTag("cascader-option-${option.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!leafOnly && !isLeaf) {
            RadioButton(
                selected = selected,
                onClick = onSelect,
                modifier = Modifier.size(18.dp).testTag("cascader-select-${option.id}"),
            )
        }
        Text(
            text = option.label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = if (selected || expanded) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!isLeaf) {
            TagloomChevronDown(
                modifier = Modifier.size(11.dp).rotate(-90f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (selected) {
            Text(
                text = "✓",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * 窄屏底部面包屑钻取式级联选择器主体。
 *
 * @param definition 级联属性定义。
 * @param selectedId 当前选中 ID。
 * @param canManage 是否允许打开目录管理弹窗。
 * @param onSelect 确认选择回调。
 * @param onManage 打开目录管理回调。
 */
@Composable
private fun CascaderCompactSheetContent(
    definition: PropertyDefinition,
    selectedId: String?,
    canManage: Boolean,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
) {
    var query by remember(definition.id) { mutableStateOf("") }
    var trailIds by remember(definition.id, selectedId) {
        mutableStateOf(PropertyOptionTree.path(definition.options, selectedId).dropLast(1).map { it.id })
    }
    val currentParentId = trailIds.lastOrNull()
    val currentChildren = remember(definition.options, currentParentId) {
        PropertyOptionTree.childrenOf(definition.options, currentParentId)
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("cascader-popover"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CascaderSearchBar(
            query = query,
            onQueryChange = { query = it },
            focusRequester = null,
        )

        if (query.isNotBlank()) {
            CascaderSearchResultList(
                definition = definition,
                query = query,
                selectedId = selectedId,
                onSelect = onSelect,
            )
        } else {
            // 交互式面包屑路径条（全部 › 父级 › 当前层）
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(Res.string.property_cascader_root),
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { trailIds = emptyList() }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (trailIds.isEmpty()) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (trailIds.isEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                trailIds.forEachIndexed { index, nodeId ->
                    val label = definition.options.firstOrNull { it.id == nodeId }?.label ?: return@forEachIndexed
                    Text("›", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = label,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { trailIds = trailIds.take(index + 1) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (index == trailIds.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (index == trailIds.lastIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (currentChildren.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.property_cascader_empty_children),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                currentChildren.forEach { option ->
                    val isLeaf = PropertyOptionTree.isLeaf(definition.options, option.id)
                    CascaderColumnOptionRow(
                        option = option,
                        isLeaf = isLeaf,
                        leafOnly = definition.cascaderLeafOnly,
                        selected = option.id == selectedId,
                        expanded = false,
                        onExpand = { trailIds = trailIds + option.id },
                        onSelect = { onSelect(option.id) },
                    )
                }
            }
        }

        CascaderFooterBar(
            hasValue = selectedId != null,
            canManage = canManage,
            onClear = { onSelect(null) },
            onManage = onManage,
        )
    }
}

/**
 * 渲染级联选择器顶部的路径搜索框。
 *
 * @param query 当前搜索文本。
 * @param onQueryChange 搜索文本变更回调。
 * @param focusRequester 可选焦点请求器。
 */
@Composable
private fun CascaderSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester?,
) {
    val placeholder = stringResource(Res.string.property_cascader_search)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_search),
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .weight(1f)
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                    .testTag("cascader-search"),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
            )
        }
    }
}

/**
 * 渲染完整路径模糊匹配结果列表，受 `cascaderLeafOnly` 约束自动过滤不可选父节点。
 *
 * @param definition 级联属性定义。
 * @param query 非空搜索词。
 * @param selectedId 当前选中 ID。
 * @param onSelect 选择某项结果回调。
 */
@Composable
private fun CascaderSearchResultList(
    definition: PropertyDefinition,
    query: String,
    selectedId: String?,
    onSelect: (String?) -> Unit,
) {
    val matches = remember(definition.options, definition.cascaderLeafOnly, query) {
        definition.options
            .filter { option -> !definition.cascaderLeafOnly || PropertyOptionTree.isLeaf(definition.options, option.id) }
            .map { option -> option to PropertyOptionTree.label(definition.options, option.id) }
            .filter { (_, fullPath) -> fullPath.contains(query.trim(), ignoreCase = true) }
    }
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (matches.isEmpty()) {
            Text(
                text = stringResource(Res.string.option_no_matches),
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        matches.forEach { (option, fullPath) ->
            val selected = option.id == selectedId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onSelect(option.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("cascader-search-result-${option.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = fullPath,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected) {
                    Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/**
 * 渲染级联选择器底部清除与目录管理动作栏。
 *
 * @param hasValue 当前是否存在已选值。
 * @param canManage 是否展示目录管理按钮。
 * @param onClear 清除选中值。
 * @param onManage 打开级联目录管理弹窗。
 */
@Composable
private fun CascaderFooterBar(
    hasValue: Boolean,
    canManage: Boolean,
    onClear: () -> Unit,
    onManage: () -> Unit,
) {
    if (!hasValue && !canManage) return
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (hasValue) {
            TextButton(onClick = onClear) {
                Text(stringResource(Res.string.editor_action_clear))
            }
        } else {
            Spacer(Modifier.width(1.dp))
        }
        if (canManage) {
            TextButton(onClick = onManage) {
                Text(stringResource(Res.string.property_cascader_manage))
            }
        }
    }
}

/**
 * 根据当前展开的父级路径依次计算需要展示的级联列集合。
 *
 * @param options 完整层级选项列表。
 * @param activePath 当前已展开的节点 ID 链路。
 * @return 从根列到最深非空子列的有序列表。
 */
private fun buildCascaderColumns(
    options: List<PropertyOption>,
    activePath: List<String>,
): List<List<PropertyOption>> = buildList {
    val roots = PropertyOptionTree.childrenOf(options, null)
    if (roots.isNotEmpty()) add(roots)
    for (nodeId in activePath) {
        val children = PropertyOptionTree.childrenOf(options, nodeId)
        if (children.isEmpty()) break
        add(children)
    }
}

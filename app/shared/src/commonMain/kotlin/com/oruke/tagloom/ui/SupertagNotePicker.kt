package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.workspace.PresetNoteTypeBundle
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.findSupertags
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 统一表示「新建笔记」弹窗内的键盘可选项：已启用类型或待按需启用的推荐预置。
 */
private sealed interface PickerCandidate {
    /** 稳定列表 key。 */
    val key: String

    /** 已在工作区启用的笔记类型（含内置 Note 与按需链接）。 */
    data class Enabled(
        /** 目标超级标签定义。 */
        val tag: TagDefinition,
    ) : PickerCandidate {
        override val key: String = tag.id.value
    }

    /** 尚未启用的系统推荐预置类型，选中后自动落盘并带模板新建笔记。 */
    data class Preset(
        /** 目标预置类型定义包。 */
        val bundle: PresetNoteTypeBundle,
    ) : PickerCandidate {
        override val key: String = "preset-${bundle.tag.id.value}"
    }
}

/**
 * 在窗口正中或窄屏底部渲染对齐全局命令面板风格的「新建笔记」类型选择器，确认之前不创建任何笔记。
 *
 * @param state 已解锁目录。
 * @param compact 窄屏时使用底部面板。
 * @param onSelect 确认选择已启用类型并创建笔记。
 * @param onCreate 创建新超级标签，预填检索词。
 * @param onManage 打开管理页。
 * @param onDismiss 取消本次新建。
 * @param onSelectPreset 可选：选中尚未启用的推荐预置，自动启用并创建带模板的新笔记。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SupertagNotePicker(
    state: TagloomEditorState,
    compact: Boolean,
    onSelect: (TagDefinition) -> Unit,
    onCreate: (String) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
    onSelectPreset: ((PresetNoteTypeBundle) -> Unit)? = null,
) {
    if (compact) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            SupertagPickerContent(state, compact, onSelect, onSelectPreset, onCreate, onManage, onDismiss)
        }
    } else {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                Modifier.padding(horizontal = 24.dp).widthIn(max = 580.dp).fillMaxWidth().testTag("supertag-picker"),
                shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 12.dp,
            ) {
                SupertagPickerContent(state, compact, onSelect, onSelectPreset, onCreate, onManage, onDismiss)
            }
        }
    }
}

/**
 * 渲染桌面与窄屏共用的极简顶栏搜索、分区列表、键盘导航与底部操作条。
 *
 * @param state 已解锁目录。
 * @param compact 是否隐藏桌面快捷键说明。
 * @param onSelect 确认已启用候选。
 * @param onSelectPreset 确认推荐预置候选（为空时不展示推荐预置区）。
 * @param onCreate 创建匹配名称的超级标签。
 * @param onManage 打开目录管理。
 * @param onDismiss 取消创建。
 */
@Composable
private fun SupertagPickerContent(
    state: TagloomEditorState,
    compact: Boolean,
    onSelect: (TagDefinition) -> Unit,
    onSelectPreset: ((PresetNoteTypeBundle) -> Unit)?,
    onCreate: (String) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember(query) { mutableStateOf(0) }
    var keyboardScrollTick by remember { mutableIntStateOf(0) }
    val linkPreset = if (LocalWorkspaceLinks.current?.available == true && state.tagDefinitions.none { it.id == com.oruke.tagloom.core.workspace.LinkNoteSchemas.TYPE_ID }) {
        listOf(com.oruke.tagloom.core.workspace.LinkNoteSchemas.tag(stringResource(Res.string.link_type)))
            .filter { query.isBlank() || it.name.contains(query, true) || "link".contains(query, true) }
    } else emptyList()
    val enabledMatches = state.findSupertags(query) + linkPreset
    val presetCatalog = rememberLocalizedPresetBundles()
    val presetMatches = if (onSelectPreset != null) {
        presetCatalog.filter { bundle ->
            state.tagDefinitions.none { it.id == bundle.tag.id } &&
                PresetNoteTypeSchemas.matchesQuery(bundle, query)
        }
    } else {
        emptyList()
    }
    val candidates = remember(enabledMatches, presetMatches) {
        enabledMatches.map { PickerCandidate.Enabled(it) } + presetMatches.map { PickerCandidate.Preset(it) }
    }

    /** 触发指定候选项对应的创建动作。 */
    fun confirmCandidate(candidate: PickerCandidate) {
        when (candidate) {
            is PickerCandidate.Enabled -> onSelect(candidate.tag)
            is PickerCandidate.Preset -> onSelectPreset?.invoke(candidate.bundle)
        }
    }

    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        if (candidates.isNotEmpty()) {
            list.scrollToItem(0)
        }
    }
    // 仅在键盘上下方向键导航时自动将游标滚入可见区，避免鼠标悬停或点击瞬间把列表项从指针下方拉走。
    LaunchedEffect(keyboardScrollTick) {
        if (keyboardScrollTick > 0 && candidates.isNotEmpty()) {
            val clamped = selected.coerceAtMost(candidates.lastIndex)
            val lazyIndex = when {
                clamped == 0 -> 0
                enabledMatches.isEmpty() -> clamped + if (presetMatches.isNotEmpty()) 1 else 0
                presetMatches.isEmpty() -> clamped
                clamped < enabledMatches.size -> clamped + 1
                else -> clamped + 2
            }
            list.animateScrollToItem(lazyIndex)
        }
    }
    val inputKeys = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) false else when (event.key) {
            Key.Escape -> {
                onDismiss(); true
            }
            Key.DirectionDown -> {
                selected = (selected + 1).coerceAtMost((candidates.size - 1).coerceAtLeast(0))
                keyboardScrollTick += 1
                true
            }
            Key.DirectionUp -> {
                selected = (selected - 1).coerceAtLeast(0)
                keyboardScrollTick += 1
                true
            }
            Key.Enter -> {
                candidates.getOrNull(selected)?.let(::confirmCandidate); true
            }
            else -> false
        }
    }

    Column(Modifier.fillMaxWidth()) {
        // 对齐全局命令面板的极简无框顶部搜索条（标题与搜索紧凑合一）
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_search),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "${stringResource(Res.string.editor_action_new_note)} · ${stringResource(Res.string.supertag_search)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .then(inputKeys)
                        .testTag("supertag-picker-search"),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            }
            if (query.isNotEmpty()) {
                TagloomFlatIconButton(
                    icon = Res.drawable.ic_close,
                    contentDescription = stringResource(Res.string.supertag_search_clear),
                    onClick = { query = "" },
                    buttonSize = 22.dp,
                    iconSize = 13.dp,
                )
            }
            if (!compact) {
                KeycapBadge(text = "ESC")
            } else {
                TagloomFlatIconButton(
                    icon = Res.drawable.ic_close,
                    contentDescription = stringResource(Res.string.editor_action_close),
                    onClick = onDismiss,
                    buttonSize = 26.dp,
                    iconSize = 15.dp,
                )
            }
        }
        HorizontalDivider(
            thickness = TagloomSurfaceTokens.HairlineBorderWidth,
            color = tagloomSubtleDividerColor(),
        )

        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = if (compact) 440.dp else 480.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (enabledMatches.isNotEmpty() && presetMatches.isNotEmpty()) {
                item(key = "section-enabled") {
                    Text(
                        text = stringResource(Res.string.supertag_picker_enabled_section),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(enabledMatches, key = { _, tag -> tag.id.value }) { index, tag ->
                PickerEnabledTypeRow(
                    state = state,
                    tag = tag,
                    selected = index == selected,
                    onHover = { selected = index },
                    onClick = { onSelect(tag) },
                )
            }
            if (presetMatches.isNotEmpty()) {
                item(key = "section-presets") {
                    Column(Modifier.fillMaxWidth()) {
                        if (enabledMatches.isNotEmpty()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                                color = tagloomSubtleDividerColor(),
                            )
                        }
                        Text(
                            text = stringResource(Res.string.supertag_picker_presets_section),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                itemsIndexed(presetMatches, key = { _, bundle -> "preset-${bundle.tag.id.value}" }) { offset, bundle ->
                    val globalIndex = enabledMatches.size + offset
                    PickerPresetTypeRow(
                        bundle = bundle,
                        selected = globalIndex == selected,
                        onHover = { selected = globalIndex },
                        onClick = { onSelectPreset?.invoke(bundle) },
                    )
                }
            }
            if (candidates.isEmpty()) {
                item {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(Res.string.supertag_empty), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(Res.string.supertag_empty_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        HorizontalDivider(
            thickness = TagloomSurfaceTokens.HairlineBorderWidth,
            color = tagloomSubtleDividerColor(),
        )
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PickerFooterAction(
                    icon = Res.drawable.ic_plus,
                    label = stringResource(Res.string.editor_tag_create),
                    onClick = { onCreate(query.trim()) },
                )
                PickerFooterAction(
                    icon = Res.drawable.ic_supertag,
                    label = stringResource(Res.string.supertag_manage),
                    onClick = onManage,
                )
                Spacer(Modifier.weight(1f))
                if (!compact) {
                    Text(
                        text = stringResource(Res.string.supertag_keyboard_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 渲染新建弹窗中的单条已启用类型选项行，带统一柔彩图标底座与悬停高亮。 */
@Composable
private fun PickerEnabledTypeRow(
    state: TagloomEditorState,
    tag: TagDefinition,
    selected: Boolean,
    onHover: () -> Unit,
    onClick: () -> Unit,
) {
    val hasColor = TagloomColorPalette.swatchFor(tag.colorToken) != null
    val tagColors = resolveTagloomChipColors(tag.colorToken)
    val interaction = remember(tag.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onHover() }
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, selected = selected)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("supertag-picker-item-${tag.id.value}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (hasColor) tagColors.container else MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (tag.iconKey != null) {
                SupertagIcon(
                    key = tag.iconKey,
                    modifier = Modifier.size(15.dp),
                    tint = if (hasColor) tagColors.content else MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_supertag),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = if (hasColor) tagColors.content else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = tag.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = supertagSummary(state, tag),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 渲染新建弹窗中的单条推荐预置选项行，带统一柔彩图标底座、预置/模板徽标与悬停高亮。 */
@Composable
private fun PickerPresetTypeRow(
    bundle: PresetNoteTypeBundle,
    selected: Boolean,
    onHover: () -> Unit,
    onClick: () -> Unit,
) {
    val tag = bundle.tag
    val hasColor = TagloomColorPalette.swatchFor(tag.colorToken) != null
    val tagColors = resolveTagloomChipColors(tag.colorToken)
    val interaction = remember(tag.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onHover() }
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, selected = selected)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("supertag-picker-preset-${tag.id.value}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (hasColor) tagColors.container else MaterialTheme.colorScheme.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            SupertagIcon(
                key = tag.iconKey,
                modifier = Modifier.size(15.dp),
                tint = if (hasColor) tagColors.content else MaterialTheme.colorScheme.primary,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = tag.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    color = if (hasColor) tagColors.container else MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.supertag_picker_preset_badge),
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasColor) tagColors.content else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (tag.templateBlocks.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.supertag_preset_template_badge),
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                text = bundle.description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 渲染新建弹窗底部轻量扁平操作项。 */
@Composable
private fun PickerFooterAction(
    icon: org.jetbrains.compose.resources.DrawableResource,
    label: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, onChromeContainer = true)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 根据实际属性绑定与父级生成一行摘要。
 *
 * @param state 当前目录。
 * @param tag 待展示超级标签。
 * @return 本地化摘要，Note 明确不附带状态和日期。
 */
@Composable
internal fun supertagSummary(state: TagloomEditorState, tag: TagDefinition): String =
    if (tag.id == WorkspaceDefaults.DEFAULT_NOTE_TAG_ID) stringResource(Res.string.supertag_plain_summary)
    else stringResource(
        Res.string.supertag_summary,
        tag.propertyBindings.size,
        tag.parentTagIds.mapNotNull { id -> state.tagDefinitions.firstOrNull { it.id == id }?.name }
            .joinToString(" / ")
            .ifEmpty { "Note" },
    )

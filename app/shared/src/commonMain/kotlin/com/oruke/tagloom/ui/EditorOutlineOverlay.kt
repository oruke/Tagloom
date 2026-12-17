package com.oruke.tagloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.editor.EditorFoldState
import com.oruke.tagloom.editor.OutlineHeadingItem
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.editor_outline_close
import tagloom.app.shared.generated.resources.editor_outline_collapse_all
import tagloom.app.shared.generated.resources.editor_outline_expand_all
import tagloom.app.shared.generated.resources.editor_outline_fold_section
import tagloom.app.shared.generated.resources.editor_outline_pin
import tagloom.app.shared.generated.resources.editor_outline_title
import tagloom.app.shared.generated.resources.editor_outline_unfold_section
import tagloom.app.shared.generated.resources.editor_topbar_outline_empty
import tagloom.app.shared.generated.resources.editor_topbar_outline_open
import tagloom.app.shared.generated.resources.ic_close
import tagloom.app.shared.generated.resources.ic_fold_all
import tagloom.app.shared.generated.resources.ic_outline
import tagloom.app.shared.generated.resources.ic_pin
import tagloom.app.shared.generated.resources.ic_unfold_all

/** 悬浮刻度条悬停进入防抖时长（毫秒），避免鼠标掠过右缘时误触弹出。 */
private const val OUTLINE_HOVER_ENTER_DELAY_MS = 180L

/** 悬浮大纲浮层鼠标离开宽限时长（毫秒），避免指针跨边时闪烁关闭。 */
private const val OUTLINE_HOVER_EXIT_GRACE_MS = 220L

/** 常驻停靠与悬浮大纲卡片的统一宽度。 */
private val OUTLINE_PANEL_WIDTH = 240.dp

/** 大纲工具栏紧凑图标按钮尺寸。 */
private val OUTLINE_TOOLBAR_ICON_BUTTON_SIZE = 26.dp

/**
 * 向编辑器所有嵌套容器与单行组件提供当前笔记的会话级折叠状态。
 */
internal val LocalEditorFoldState = staticCompositionLocalOf<EditorFoldState?> { null }

/**
 * 渲染宽屏正文右侧边缘的极简悬浮刻度大纲条（未钉住态）。
 *
 * 悬停进入具备 180ms 防抖，悬停离开具备 220ms 宽限防抖；直接点击刻度条可即时展开浮层，
 * 并可一键钉住为通高停靠侧栏。
 *
 * @param items 实时扫描出的全部标题条目。
 * @param activeHeadingId 当前视口最靠前的活跃章节标题 ID。
 * @param onPinOutline 请求将浮层提升为右侧常驻通高停靠大纲面板。
 * @param onSelectHeading 点击某标题请求展开并平滑定位。
 * @param onToggleHeadingFold 点击大纲行内折叠图标直接折叠或展开该标题章节。
 * @param onCollapseAllHeadings 一键折叠全部标题章节。
 * @param onExpandAll 一键展开全部折叠块。
 * @param modifier 外部对齐修饰符。
 */
@Composable
internal fun EditorFloatingOutlineRail(
    items: List<OutlineHeadingItem>,
    activeHeadingId: BlockId?,
    onPinOutline: () -> Unit,
    onSelectHeading: (OutlineHeadingItem) -> Unit,
    onToggleHeadingFold: (BlockId) -> Unit,
    onCollapseAllHeadings: () -> Unit,
    onExpandAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    val railInteraction = remember { MutableInteractionSource() }
    val railHovered by railInteraction.collectIsHoveredAsState()
    var hoverExpanded by remember { mutableStateOf(false) }
    var clickExpanded by remember { mutableStateOf(false) }

    // 悬停防抖与离开宽限：掠过边缘不误弹，指针移入卡片或微移不闪烁收起。
    LaunchedEffect(railHovered) {
        if (railHovered) {
            delay(OUTLINE_HOVER_ENTER_DELAY_MS)
            hoverExpanded = true
        } else {
            delay(OUTLINE_HOVER_EXIT_GRACE_MS)
            hoverExpanded = false
        }
    }

    val showCard = hoverExpanded || clickExpanded

    Box(
        modifier = modifier
            .hoverable(railInteraction)
            .testTag("editor-outline-rail"),
        contentAlignment = Alignment.TopEnd,
    ) {
        if (showCard) {
            Surface(
                modifier = Modifier
                    .width(OUTLINE_PANEL_WIDTH)
                    .heightIn(max = 460.dp)
                    .testTag("editor-outline-panel"),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                tonalElevation = 2.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)),
            ) {
                OutlinePanelContent(
                    items = items,
                    activeHeadingId = activeHeadingId,
                    docked = false,
                    showPinOrCloseButton = true,
                    onPinOrClose = {
                        clickExpanded = false
                        hoverExpanded = false
                        onPinOutline()
                    },
                    onSelectHeading = { item ->
                        onSelectHeading(item)
                        clickExpanded = false
                    },
                    onToggleHeadingFold = onToggleHeadingFold,
                    onCollapseAllHeadings = onCollapseAllHeadings,
                    onExpandAll = onExpandAll,
                )
            }
        } else {
            // 极简悬浮刻度线：宽度按 H1/H2/H3+ 递减，当前章节以主色高亮，悬停时轻微浮起提示可展开。
            val tickBg by animateColorAsState(
                targetValue = if (railHovered) {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                },
                animationSpec = tween(120),
            )
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { clickExpanded = true }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .testTag("editor-outline-ticks"),
                color = tickBg,
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    items.take(28).forEach { item ->
                        val isActive = item.blockId == activeHeadingId
                        val tickWidth = when (item.level) {
                            1 -> 20.dp
                            2 -> 14.dp
                            else -> 9.dp
                        }
                        Box(
                            modifier = Modifier
                                .width(tickWidth)
                                .height(if (isActive) 3.dp else 2.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (isActive) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.50f),
                                ),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染位于置顶顶栏下方、与右侧伴随栏视觉同级的通高停靠大纲侧栏。
 *
 * @param items 实时扫描出的全部标题条目。
 * @param activeHeadingId 当前活跃章节标题 ID。
 * @param onClose 关闭并取消钉住停靠侧栏回调。
 * @param onSelectHeading 点击标题跳转回调。
 * @param onToggleHeadingFold 点击行内折叠箭头切换该章节折叠态回调。
 * @param onCollapseAllHeadings 一键折叠全部标题回调。
 * @param onExpandAll 一键展开全部块回调。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun EditorDockedOutlinePanel(
    items: List<OutlineHeadingItem>,
    activeHeadingId: BlockId?,
    onClose: () -> Unit,
    onSelectHeading: (OutlineHeadingItem) -> Unit,
    onToggleHeadingFold: (BlockId) -> Unit,
    onCollapseAllHeadings: () -> Unit,
    onExpandAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxHeight()
            .testTag("editor-outline-panel"),
    ) {
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f))
        Surface(
            modifier = Modifier
                .width(OUTLINE_PANEL_WIDTH)
                .fillMaxHeight(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            OutlinePanelContent(
                items = items,
                activeHeadingId = activeHeadingId,
                docked = true,
                showPinOrCloseButton = true,
                onPinOrClose = onClose,
                onSelectHeading = onSelectHeading,
                onToggleHeadingFold = onToggleHeadingFold,
                onCollapseAllHeadings = onCollapseAllHeadings,
                onExpandAll = onExpandAll,
            )
        }
    }
}

/**
 * 渲染窄屏（`< 600.dp` / Android 竖屏）置顶顶栏中的大纲纯图标弹窗按钮。
 *
 * @param items 实时扫描出的标题条目。
 * @param activeHeadingId 当前活跃章节标题 ID。
 * @param onSelectHeading 点击标题定位回调。
 * @param onToggleHeadingFold 点击行内折叠图标切换该章节折叠态回调。
 * @param onCollapseAllHeadings 一键折叠全部标题回调。
 * @param onExpandAll 一键展开全部块回调。
 */
@Composable
internal fun EditorNarrowOutlineButton(
    items: List<OutlineHeadingItem>,
    activeHeadingId: BlockId?,
    onSelectHeading: (OutlineHeadingItem) -> Unit,
    onToggleHeadingFold: (BlockId) -> Unit,
    onCollapseAllHeadings: () -> Unit,
    onExpandAll: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val hasOutline = items.isNotEmpty()
    val tooltip = if (hasOutline) {
        stringResource(Res.string.editor_topbar_outline_open)
    } else {
        stringResource(Res.string.editor_topbar_outline_empty)
    }

    Box {
        EditorTopBarIconButton(
            tooltip = tooltip,
            contentDescription = tooltip,
            enabled = hasOutline,
            active = expanded && hasOutline,
            onClick = { expanded = true },
            modifier = Modifier.testTag("editor-outline-toggle"),
        ) { tint ->
            Icon(
                painter = painterResource(Res.drawable.ic_outline),
                contentDescription = null,
                modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                tint = tint,
            )
        }
        TagloomDropdownMenu(
            expanded = expanded && hasOutline,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(256.dp),
        ) {
            OutlinePanelContent(
                items = items,
                activeHeadingId = activeHeadingId,
                docked = false,
                showPinOrCloseButton = false,
                onPinOrClose = {},
                onSelectHeading = { item ->
                    expanded = false
                    onSelectHeading(item)
                },
                onToggleHeadingFold = onToggleHeadingFold,
                onCollapseAllHeadings = onCollapseAllHeadings,
                onExpandAll = onExpandAll,
            )
        }
    }
}

/**
 * 宽屏浮层、通高停靠侧栏与窄屏下拉菜单共用的大纲目录正文。
 *
 * 顶部采用纯图标+提示工具栏，条目列表内置层级引导竖线、活跃项左侧主色指示条、自动滚入视口与行内折叠控制。
 *
 * @param items 实时扫描出的全部标题条目。
 * @param activeHeadingId 当前视口对应的活跃标题 ID。
 * @param docked 当前是否为通高停靠侧栏模式。
 * @param showPinOrCloseButton 是否显示钉住或关闭按钮。
 * @param onPinOrClose 浮层模式下钉住大纲，停靠模式下关闭侧栏。
 * @param onSelectHeading 点击标题文字跳转定位的回调。
 * @param onToggleHeadingFold 点击行内折叠箭头切换该章节折叠态的回调。
 * @param onCollapseAllHeadings 一键折叠全部标题的回调。
 * @param onExpandAll 一键展开全部折叠块的回调。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutlinePanelContent(
    items: List<OutlineHeadingItem>,
    activeHeadingId: BlockId?,
    docked: Boolean,
    showPinOrCloseButton: Boolean,
    onPinOrClose: () -> Unit,
    onSelectHeading: (OutlineHeadingItem) -> Unit,
    onToggleHeadingFold: (BlockId) -> Unit,
    onCollapseAllHeadings: () -> Unit,
    onExpandAll: () -> Unit,
) {
    val minLevel = items.minOfOrNull(OutlineHeadingItem::level) ?: 1
    val outlineListState = rememberLazyListState()

    // 当长文档正文滚动切换活跃标题时，自动把活跃大纲条目滚动回大纲列表可见区域内。
    LaunchedEffect(activeHeadingId, items) {
        val targetId = activeHeadingId ?: return@LaunchedEffect
        val index = items.indexOfFirst { it.blockId == targetId }
        if (index < 0) return@LaunchedEffect
        val visibleIndices = outlineListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (visibleIndices.isNotEmpty() && index !in visibleIndices) {
            outlineListState.animateScrollToItem((index - 2).coerceAtLeast(0))
        }
    }

    Column(
        modifier = if (docked) Modifier.fillMaxWidth().fillMaxHeight() else Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "${stringResource(Res.string.editor_outline_title)} · ${items.size}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            EditorTopBarIconButton(
                tooltip = stringResource(Res.string.editor_outline_collapse_all),
                contentDescription = stringResource(Res.string.editor_outline_collapse_all),
                buttonSize = OUTLINE_TOOLBAR_ICON_BUTTON_SIZE,
                tooltipPosition = TooltipAnchorPosition.Below,
                onClick = onCollapseAllHeadings,
                modifier = Modifier.testTag("outline-collapse-all"),
            ) { tint ->
                Icon(
                    painter = painterResource(Res.drawable.ic_fold_all),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = tint,
                )
            }
            EditorTopBarIconButton(
                tooltip = stringResource(Res.string.editor_outline_expand_all),
                contentDescription = stringResource(Res.string.editor_outline_expand_all),
                buttonSize = OUTLINE_TOOLBAR_ICON_BUTTON_SIZE,
                tooltipPosition = TooltipAnchorPosition.Below,
                onClick = onExpandAll,
                modifier = Modifier.testTag("outline-expand-all"),
            ) { tint ->
                Icon(
                    painter = painterResource(Res.drawable.ic_unfold_all),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = tint,
                )
            }
            if (showPinOrCloseButton) {
                val pinOrCloseTooltip = stringResource(
                    if (docked) Res.string.editor_outline_close else Res.string.editor_outline_pin,
                )
                EditorTopBarIconButton(
                    tooltip = pinOrCloseTooltip,
                    contentDescription = pinOrCloseTooltip,
                    buttonSize = OUTLINE_TOOLBAR_ICON_BUTTON_SIZE,
                    tooltipPosition = TooltipAnchorPosition.Below,
                    onClick = onPinOrClose,
                    modifier = Modifier.testTag("outline-pin-toggle"),
                ) { tint ->
                    Icon(
                        painter = painterResource(if (docked) Res.drawable.ic_close else Res.drawable.ic_pin),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = tint,
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        if (docked) {
            LazyColumn(
                state = outlineListState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(
                    items = items,
                    key = { it.blockId.value },
                ) { item ->
                    OutlineHeadingRow(
                        item = item,
                        depth = (item.level - minLevel).coerceIn(0, 4),
                        isActive = item.blockId == activeHeadingId,
                        onSelectHeading = { onSelectHeading(item) },
                        onToggleHeadingFold = { onToggleHeadingFold(item.blockId) },
                    )
                }
            }
        } else {
            // 悬浮卡片与窄屏 DropdownMenu 需支持父级固有尺寸测量，不能嵌套 SubcomposeLayout（LazyColumn）。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 368.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items.forEach { item ->
                    OutlineHeadingRow(
                        item = item,
                        depth = (item.level - minLevel).coerceIn(0, 4),
                        isActive = item.blockId == activeHeadingId,
                        onSelectHeading = { onSelectHeading(item) },
                        onToggleHeadingFold = { onToggleHeadingFold(item.blockId) },
                    )
                }
            }
        }
    }
}

/**
 * 渲染大纲树中的单条标题行，支持层级引导竖线、活跃主色指示条以及行内章节折叠/展开按钮。
 *
 * @param item 标题大纲条目。
 * @param depth 相对顶层标题的层级深度（`0..4`）。
 * @param isActive 当前条目是否为视口活跃章节。
 * @param onSelectHeading 点击标题跳转定位的回调。
 * @param onToggleHeadingFold 点击折叠箭头直接折叠/展开该章节的回调。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutlineHeadingRow(
    item: OutlineHeadingItem,
    depth: Int,
    isActive: Boolean,
    onSelectHeading: () -> Unit,
    onToggleHeadingFold: () -> Unit,
) {
    val itemInteraction = remember(item.blockId) { MutableInteractionSource() }
    val itemHovered by itemInteraction.collectIsHoveredAsState()
    val guideColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.50f)
    val activeAccentColor = MaterialTheme.colorScheme.primary
    val itemBackground by animateColorAsState(
        targetValue = when {
            isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            itemHovered -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.62f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 120),
    )
    val indentDp = (depth * 12).dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(itemBackground)
            .drawBehind {
                // 为缩进子标题绘制轻淡层级引导竖线（x=18dp+tier*12dp 精准对齐父级折叠箭头中心）。
                val lineWidth = 1.dp.toPx()
                for (tier in 0 until depth) {
                    val x = (18.dp + (tier * 12).dp).toPx()
                    drawLine(
                        color = guideColor,
                        start = Offset(x, 2.dp.toPx()),
                        end = Offset(x, size.height - 2.dp.toPx()),
                        strokeWidth = lineWidth,
                    )
                }
                // 活跃标题在行最左侧绘制 2.5dp 主色竖条，视线扫过即可锁定当前位置。
                if (isActive) {
                    val barWidth = 2.5.dp.toPx()
                    val barHeight = (size.height - 8.dp.toPx()).coerceAtLeast(10.dp.toPx())
                    val topY = (size.height - barHeight) / 2f
                    drawRoundRect(
                        color = activeAccentColor,
                        topLeft = Offset(2.dp.toPx(), topY),
                        size = Size(barWidth, barHeight),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    )
                }
            }
            .hoverable(itemInteraction)
            .clickable(interactionSource = itemInteraction, indication = null, onClick = onSelectHeading)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(start = 8.dp + indentDp, end = 8.dp, top = 4.dp, bottom = 4.dp)
            .testTag("outline-item-${item.blockId.value}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (item.hasChildren) {
            val foldInteraction = remember(item.blockId) { MutableInteractionSource() }
            val foldHovered by foldInteraction.collectIsHoveredAsState()
            val foldBg by animateColorAsState(
                targetValue = if (foldHovered) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    Color.Transparent
                },
                animationSpec = tween(100),
            )
            val foldLabel = stringResource(
                if (item.collapsed) Res.string.editor_outline_unfold_section else Res.string.editor_outline_fold_section,
            )
            AgentIconTooltip(text = foldLabel, position = TooltipAnchorPosition.Below) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(foldBg)
                        .hoverable(foldInteraction)
                        .clickable(
                            interactionSource = foldInteraction,
                            indication = null,
                            onClick = onToggleHeadingFold,
                        )
                        .pointerHoverIcon(PointerIcon.Hand)
                        .semantics {
                            contentDescription = foldLabel
                            role = Role.Button
                        }
                        .testTag("outline-item-fold-${item.blockId.value}"),
                    contentAlignment = Alignment.Center,
                ) {
                    TagloomFoldChevron(
                        collapsed = item.collapsed,
                        size = 13.dp,
                        color = when {
                            foldHovered || isActive -> MaterialTheme.colorScheme.primary
                            item.collapsed -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        },
                        strokeWidth = 1.65.dp,
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier.size(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (isActive) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        ),
                )
            }
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = when {
                isActive -> FontWeight.SemiBold
                depth == 0 -> FontWeight.Medium
                else -> FontWeight.Normal
            },
            color = when {
                isActive -> MaterialTheme.colorScheme.primary
                depth == 0 -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

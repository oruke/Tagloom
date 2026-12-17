package com.oruke.tagloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 块左侧折叠按钮尺寸；桌面端 `26.dp`，触控端 `32.dp`。 */
internal val BLOCK_FOLD_BUTTON_SIZE: Dp get() = if (PlatformUsesTouchTargets) 32.dp else 26.dp

/**
 * 编辑器块左侧通用折叠/展开图标按钮。
 *
 * 与六点拖拽手柄保持统一的圆角、焦点环与交互反馈，使用居中旋转的 `16.dp` 矢量箭头，
 * 并在悬停、按下、键盘聚焦与已折叠状态下提供平滑的底色、描边、主色高亮与微幅缩放反馈。
 *
 * @param collapsed 当前是否已折叠。
 * @param rowEmphasized 所在块行是否正被悬停或处于输入焦点态。
 * @param onToggle 点击或键盘触发折叠状态切换的回调。
 * @param testTag 自动化测试标签。
 * @param modifier 外部位置与偏移修饰符。
 */
@Composable
internal fun EditorBlockFoldButton(
    collapsed: Boolean,
    rowEmphasized: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()

    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant

    val containerColor by animateColorAsState(
        targetValue = when {
            pressed -> primary.copy(alpha = 0.18f)
            hovered -> primary.copy(alpha = 0.12f)
            focused -> onSurfaceVariant.copy(alpha = 0.10f)
            collapsed -> surfaceVariant.copy(alpha = 0.62f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 120),
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> primary
            pressed -> primary.copy(alpha = 0.36f)
            hovered -> primary.copy(alpha = 0.26f)
            collapsed -> outlineVariant.copy(alpha = 0.65f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 120),
    )
    val iconColor by animateColorAsState(
        targetValue = when {
            hovered || pressed -> primary
            collapsed -> onSurface.copy(alpha = 0.88f)
            rowEmphasized -> onSurfaceVariant.copy(alpha = 0.90f)
            else -> onSurfaceVariant.copy(alpha = 0.50f)
        },
        animationSpec = tween(durationMillis = 120),
    )
    val iconScale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.92f
            hovered -> 1.08f
            else -> 1f
        },
        animationSpec = tween(durationMillis = 120),
    )

    val shape = RoundedCornerShape(6.dp)
    val buttonSize = BLOCK_FOLD_BUTTON_SIZE
    val iconSize = if (PlatformUsesTouchTargets) 18.dp else 16.dp
    val description = if (collapsed) "展开块内容" else "折叠块内容"

    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onToggle,
            )
            .semantics { contentDescription = description }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        TagloomFoldChevron(
            collapsed = collapsed,
            size = iconSize,
            color = iconColor,
            strokeWidth = 1.9.dp,
            modifier = Modifier.graphicsLayer {
                scaleX = iconScale
                scaleY = iconScale
            },
        )
    }
}

/**
 * 卡片头部（Callout、嵌入笔记等）复用的行内折叠切换胶囊按钮。
 *
 * 统一使用 `TagloomFoldChevron` 矢量箭头与柔和悬停/按压底色反馈，可选附带简短状态文字（如 `展开 (3)` / `收起`）。
 *
 * @param collapsed 当前是否已折叠。
 * @param label 可选文案；为空时仅展示更大的居中矢量箭头按钮。
 * @param accentColor 主强调色，默认使用主题主色。
 * @param onToggle 点击切换折叠状态的回调。
 * @param testTag 自动化测试标签。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun EditorInlineFoldChip(
    collapsed: Boolean,
    label: String?,
    onToggle: () -> Unit,
    testTag: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()

    val containerColor by animateColorAsState(
        targetValue = when {
            pressed -> accentColor.copy(alpha = 0.18f)
            hovered -> accentColor.copy(alpha = 0.12f)
            collapsed -> accentColor.copy(alpha = 0.08f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 120),
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> accentColor
            hovered || pressed -> accentColor.copy(alpha = 0.30f)
            collapsed -> accentColor.copy(alpha = 0.22f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 120),
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            hovered || pressed || collapsed -> accentColor
            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
        },
        animationSpec = tween(durationMillis = 120),
    )

    val shape = RoundedCornerShape(6.dp)
    val description = if (collapsed) "展开内容" else "收起内容"

    Row(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onToggle,
            )
            .padding(
                horizontal = if (label.isNullOrBlank()) 5.dp else 7.dp,
                vertical = 4.dp,
            )
            .semantics { contentDescription = description }
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TagloomFoldChevron(
            collapsed = collapsed,
            size = 15.dp,
            color = contentColor,
            strokeWidth = 1.85.dp,
        )
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = contentColor,
            )
        }
    }
}

/**
 * 标题折叠后显示在行尾的隐藏块数量胶囊（点击可直接展开该标题小节）。
 *
 * @param hiddenCount 被隐藏的子块数量。
 * @param onExpand 点击展开回调。
 * @param testTag 自动化测试标签。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun EditorFoldedHeadingBadge(
    hiddenCount: Int,
    onExpand: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val containerColor by animateColorAsState(
        targetValue = when {
            pressed -> primary.copy(alpha = 0.22f)
            hovered -> primary.copy(alpha = 0.16f)
            else -> primaryContainer.copy(alpha = 0.65f)
        },
        animationSpec = tween(durationMillis = 120),
    )
    val borderColor by animateColorAsState(
        targetValue = if (hovered || pressed) primary.copy(alpha = 0.38f) else primary.copy(alpha = 0.14f),
        animationSpec = tween(durationMillis = 120),
    )

    val shape = RoundedCornerShape(6.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onExpand,
            )
            .testTag(testTag),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = "+$hiddenCount",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = primary,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

/**
 * 叶子大块（代码块、Diff、图表、公式、表格）折叠后的单行摘要卡片，支持悬停高亮与一键展开。
 *
 * @param summaryText 折叠态展示的单行摘要信息。
 * @param onExpand 点击整张摘要卡片展开原块的回调。
 * @param testTag 自动化测试标签。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun EditorFoldedSummaryCard(
    summaryText: String,
    onExpand: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()

    val primary = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant

    val containerColor by animateColorAsState(
        targetValue = when {
            pressed -> primary.copy(alpha = 0.10f)
            hovered -> surfaceVariant.copy(alpha = 0.72f)
            else -> surfaceVariant.copy(alpha = 0.42f)
        },
        animationSpec = tween(durationMillis = 120),
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            pressed -> primary.copy(alpha = 0.48f)
            hovered -> primary.copy(alpha = 0.34f)
            else -> outlineVariant.copy(alpha = 0.72f)
        },
        animationSpec = tween(durationMillis = 120),
    )

    val shape = RoundedCornerShape(8.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onExpand,
            )
            .testTag(testTag),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "点击展开",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (hovered) FontWeight.SemiBold else FontWeight.Medium,
                color = primary,
            )
        }
    }
}

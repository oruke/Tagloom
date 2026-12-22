package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties

/**
 * Tagloom 全局统一的扁平层次下拉菜单容器。
 *
 * 规范要求：
 * - `8dp` 面板圆角；
 * - `1dp` `outlineVariant` 细描边；
 * - 纯净 Surface 底色与克制 `4dp` 轻阴影；
 * - 内衬 `4dp` 边距。
 *
 * @param expanded 菜单是否展开。
 * @param onDismissRequest 关闭菜单回调。
 * @param modifier 外部布局修饰符。
 * @param offset 弹出位置偏移。
 * @param scrollState 滚动状态。
 * @param properties 弹窗属性。
 * @param content 菜单子项内容。
 */
@Composable
fun TagloomDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shadowElevation = 4.dp,
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            content()
        }
    }
}

/**
 * Tagloom 全局统一扁平菜单项（纯文本标题 + 可选副标题、图标与快捷键）。
 *
 * @param text 菜单主标题文本。
 * @param onClick 点击回调。
 * @param modifier 外部布局修饰符。
 * @param description 菜单副标题/用途说明（非空时渲染为 46dp 双行项）。
 * @param leadingIcon 前置图标组件。
 * @param trailingText 后置快捷键或辅助文本。
 * @param trailingIcon 后置图标组件。
 * @param selected 是否为选中/激活状态。
 * @param destructive 是否为危险动作（如删除、清空等）。
 * @param enabled 是否可交互。
 */
@Composable
fun TagloomMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingText: String? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val backgroundColor by animateFlatInteractiveSurfaceColor(
        hovered = hovered && enabled,
        pressed = pressed && enabled,
        selected = selected && enabled,
        destructive = destructive && enabled,
    )

    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.outline
        destructive -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    val itemHeight = if (description.isNullOrBlank()) 32.dp else 46.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(itemHeight)
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(backgroundColor)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .tagloomHandPointer(enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                leadingIcon()
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailingIcon != null) {
            Box(
                contentAlignment = Alignment.Center,
            ) {
                trailingIcon()
            }
        }
    }
}

/**
 * Tagloom 全局统一扁平自定义内容菜单项（支持芯片、色点触发器等自定义槽位）。
 *
 * @param onClick 点击回调。
 * @param modifier 外部布局修饰符。
 * @param leadingIcon 前置图标组件。
 * @param trailingText 后置快捷键或辅助文本。
 * @param trailingIcon 后置图标或动作组件（如行内改色触发器）。
 * @param selected 是否为选中/激活状态。
 * @param destructive 是否为危险动作。
 * @param enabled 是否可交互。
 * @param height 菜单项高度。
 * @param content 主体内容组件。
 */
@Composable
fun TagloomMenuItem(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingText: String? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 32.dp,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val backgroundColor by animateFlatInteractiveSurfaceColor(
        hovered = hovered && enabled,
        pressed = pressed && enabled,
        selected = selected && enabled,
        destructive = destructive && enabled,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(backgroundColor)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .tagloomHandPointer(enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                leadingIcon()
            }
        }
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            content()
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailingIcon != null) {
            Box(
                contentAlignment = Alignment.Center,
            ) {
                trailingIcon()
            }
        }
    }
}

/**
 * Tagloom 全局统一 1dp 菜单分割线。
 *
 * @param modifier 外部布局修饰符。
 */
@Composable
fun TagloomMenuDivider(
    modifier: Modifier = Modifier,
) {
    HorizontalDivider(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        thickness = TagloomSurfaceTokens.HairlineBorderWidth,
        color = tagloomSubtleDividerColor(),
    )
}

/**
 * Tagloom 全局统一菜单分组小标题。
 *
 * @param title 分组标题文本。
 * @param modifier 外部布局修饰符。
 */
@Composable
fun TagloomMenuSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

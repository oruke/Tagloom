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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染全站统一的 `34dp` 紧凑扁平细描边搜索框，内置悬停/聚焦描边反馈与非空一键清空按钮。
 *
 * 将 [inputModifier] 直接施加于内部 [BasicTextField]，确保自动化测试 `testTag`、焦点请求与键盘拦截行为完整可用。
 *
 * @param value 当前搜索文本。
 * @param onValueChange 文本变更回调。
 * @param placeholder 空态提示文案。
 * @param modifier 外层容器布局修饰符。
 * @param inputModifier 直接作用于输入框的修饰符（如 `testTag`、`focusRequester`、`onPreviewKeyEvent`）。
 * @param trailing 可选尾标（如快捷键键帽）。
 */
@Composable
internal fun TagloomFlatSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
            hovered -> MaterialTheme.colorScheme.outline
            else -> MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = tween(TagloomSurfaceTokens.INTERACTION_ANIMATION_MS),
        label = "flatSearchBorder",
    )

    Surface(
        modifier = modifier.height(34.dp).hoverable(interaction),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(
            width = if (focused) 1.25.dp else TagloomSurfaceTokens.HairlineBorderWidth,
            color = borderColor,
        ),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = inputModifier
                .fillMaxWidth()
                .height(34.dp)
                .onFocusChanged { focused = it.isFocused },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    if (value.isNotEmpty()) {
                        TagloomFlatIconButton(
                            icon = Res.drawable.ic_close,
                            contentDescription = stringResource(Res.string.supertag_search_clear),
                            onClick = { onValueChange("") },
                            buttonSize = 20.dp,
                            iconSize = 12.dp,
                        )
                    }
                    trailing?.invoke()
                }
            },
        )
    }
}

/**
 * 渲染紧凑扁平无边框图标按钮，提供顺滑悬停/按压柔光底与手型光标，统一替代大体积 Material `IconButton`。
 *
 * @param icon 矢量图标资源。
 * @param contentDescription 无障碍与语义说明。
 * @param onClick 点击动作回调。
 * @param enabled 当前是否允许交互。
 * @param buttonSize 命中热区尺寸，默认 `28.dp`。
 * @param iconSize 内部图标尺寸，默认 `16.dp`。
 * @param tint 可选强制图标着色（如激活/置顶高亮）；为空时遵循默认悬停/常规中性色。
 * @param modifier 外部布局与测试标识修饰符。
 */
@Composable
internal fun TagloomFlatIconButton(
    icon: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    buttonSize: Dp = 28.dp,
    iconSize: Dp = 16.dp,
    tint: androidx.compose.ui.graphics.Color? = null,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background by animateFlatInteractiveSurfaceColor(hovered = hovered && enabled)
    Box(
        modifier = modifier
            .size(buttonSize)
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(background)
            .hoverable(interaction)
            .tagloomHandPointer(enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                tint != null -> tint
                hovered -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/**
 * 渲染对齐「全部笔记 / 记忆中心」的通栏紧凑主功能页眉。
 *
 * 单行收拢返回图标、功能图标、页面标题、数量徽标、副标题摘要与右侧主操作按钮，彻底消除老式多行留白。
 *
 * @param icon 主功能矢量图标。
 * @param title 页面主标题。
 * @param count 可选右侧计数徽标。
 * @param subtitle 可选一行简洁说明。
 * @param onBack 可选返回回调；非空时在最左侧渲染紧凑扁平返回图标。
 * @param backDescription 返回按钮无障碍与悬停提示文案。
 * @param actions 右侧操作区插槽（如 `TagloomPrimaryButton`）。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun TagloomPageHeader(
    icon: DrawableResource,
    title: String,
    count: Int? = null,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backDescription: String = "",
    actions: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onBack != null) {
            TagloomTooltipBox(tooltip = backDescription) {
                TagloomFlatIconButton(
                    icon = Res.drawable.ic_arrow_back,
                    contentDescription = backDescription,
                    onClick = onBack,
                    buttonSize = 28.dp,
                    iconSize = 16.dp,
                )
            }
        }
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(5.dp),
            ) {
                Text(
                    text = count.toString(),
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!subtitle.isNullOrBlank()) {
            // 使用唯一 weight(1f) 占位避免与 Spacer 双重分权，保证右侧操作区始终紧贴页眉右缘。
            Text(
                text = subtitle,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        actions()
    }
}

/**
 * 渲染表单与配置页复用的扁平细描边分区卡片容器，统一外观、间距与标题层次。
 *
 * @param title 分区标题。
 * @param subtitle 可选分区辅助说明。
 * @param trailing 可选标题行右侧动作区。
 * @param modifier 外部布局修饰符。
 * @param content 分区内部表单项。
 */
@Composable
internal fun TagloomFlatSectionCard(
    title: String,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomPanelBorderColor()),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    trailing?.invoke(this)
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content()
        }
    }
}

/**
 * 渲染全站统一的 `1dp` 细描边扁平弹窗壳，替代厚重圆角和默认阴影的原生 `AlertDialog`。
 *
 * @param title 弹窗标题。
 * @param onDismissRequest 关闭弹窗回调。
 * @param maxWidth 弹窗最大宽度，默认 `460.dp`。
 * @param modifier 弹窗主体修饰符（如 `testTag`）。
 * @param actions 底部右对齐操作按钮区。
 * @param content 弹窗主体内容区。
 */
@Composable
internal fun TagloomFlatDialog(
    title: String,
    onDismissRequest: () -> Unit,
    maxWidth: Dp = 460.dp,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = modifier.padding(horizontal = 24.dp).widthIn(max = maxWidth).fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 12.dp,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    TagloomFlatIconButton(
                        icon = Res.drawable.ic_close,
                        contentDescription = stringResource(Res.string.editor_action_close),
                        onClick = onDismissRequest,
                        buttonSize = 26.dp,
                        iconSize = 15.dp,
                    )
                }
                HorizontalDivider(
                    thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                    color = tagloomSubtleDividerColor(),
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
                HorizontalDivider(
                    thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                    color = tagloomSubtleDividerColor(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

/**
 * 为任意图标或操作控件附加统一风格的悬停提示浮层。
 *
 * @param tooltip 悬停提示文案；空白时直接透传内容不包裹浮层。
 * @param position 提示锚定方向，默认位于目标下方。
 * @param content 被包裹的目标控件。
 */
@Composable
internal fun TagloomTooltipBox(
    tooltip: String,
    position: TooltipAnchorPosition = TooltipAnchorPosition.Below,
    content: @Composable () -> Unit,
) {
    if (tooltip.isBlank()) {
        content()
    } else {
        AgentIconTooltip(
            text = tooltip,
            position = position,
            content = content,
        )
    }
}

/**
 * 渲染紧凑型破坏性操作按钮（`34dp` 高度、`8dp` 圆角、语义错误色调），用于删除确认对话框。
 *
 * @param text 按钮文案。
 * @param onClick 点击回调。
 * @param enabled 是否启用。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun TagloomDestructiveButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
        modifier = modifier.height(34.dp),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

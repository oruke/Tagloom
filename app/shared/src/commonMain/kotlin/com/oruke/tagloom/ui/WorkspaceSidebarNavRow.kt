package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 渲染工作区左侧栏统一的扁平导航行，封装「默认 → 悬停 → 按下 → 选中」四态反馈、手型光标与左侧主色选中指示条。
 *
 * 复用于顶部功能导航（全部笔记、记忆中心、链接、笔记类型）、最近会话、最近笔记与底部设置入口，
 * 保证整条侧边栏拥有完全一致的密度、圆角与视觉反馈。
 *
 * @param selected 当前导航项是否处于选中态。
 * @param onClick 点击动作回调。
 * @param modifier 外部布局与测试标识修饰符。
 * @param height 导航行固定高度，默认 `32.dp`。
 * @param horizontalPadding 内部左右内边距。
 * @param content 行内图标、标题与尾标内容，参数 `isHovered` 与 `isSelected` 可供子组件调整文字与图标色。
 */
@Composable
internal fun SidebarNavRow(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 32.dp,
    horizontalPadding: Dp = 10.dp,
    content: @Composable RowScope.(isHovered: Boolean, isSelected: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val background by animateFlatInteractiveSurfaceColor(
        hovered = hovered,
        pressed = pressed,
        selected = selected,
        onChromeContainer = true,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(background)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.selected = selected },
        contentAlignment = Alignment.CenterStart,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 2.dp)
                    .width(2.5.dp)
                    .height(15.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content(hovered, selected)
        }
    }
}

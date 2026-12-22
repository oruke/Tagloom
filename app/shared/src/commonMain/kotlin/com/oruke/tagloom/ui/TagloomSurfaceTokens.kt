package com.oruke.tagloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Tagloom 全局层次扁平风（Linear / Anytype 风格）的表面层级、细描边与交互反馈 Token。
 *
 * 所有导航栏、置顶工具栏、属性卡片、下拉菜单与正文结构化功能块共用同一套圆角、边框与悬停/选中规则，
 * 避免各页面散落硬编码色值或出现相互冲突的交互手感。
 */
internal object TagloomSurfaceTokens {
    /** 独立功能面板圆角（属性面板、代码块、Callout、Tabs、Database、Diagram、Diff）。 */
    val PanelCornerRadius: Dp = 8.dp

    /** 常规交互控件圆角（导航行、菜单项、工具栏图标按钮、输入框、对象类型徽章）。 */
    val ControlCornerRadius: Dp = 6.dp

    /** 普通标签胶囊圆角，与 6dp 对象类型徽章形成清晰视觉区分。 */
    val TagPillCornerRadius: Dp = 10.dp

    /** 统一 1dp 细描边线宽。 */
    val HairlineBorderWidth: Dp = 1.dp

    /** 键盘聚焦与激活态强调描边线宽。 */
    val FocusRingWidth: Dp = 1.5.dp

    /** 悬停与选中底色过渡动画时长（毫秒）。 */
    const val INTERACTION_ANIMATION_MS: Int = 120
}

/**
 * 判断当前 Compose 主题是否处于深色模式。
 *
 * 通过 [MaterialTheme.colorScheme] 主画布亮度自动判定，无需额外透传暗色布尔参数即可保证浅深色双端准确适配。
 *
 * @return 当前表面亮度低于 0.5 时返回 `true`。
 */
@Composable
internal fun isTagloomDarkTheme(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/**
 * 返回独立扁平功能区块的柔和底色（与中央纯白/深曜石正文画布拉开克制的层次阶梯）。
 *
 * @return 面板填充色。
 */
@Composable
internal fun tagloomPanelContainerColor(): Color = MaterialTheme.colorScheme.surfaceContainerLow

/**
 * 返回独立扁平功能区块的 1dp 细描边色。
 *
 * @param active 是否处于聚焦或展开激活态。
 * @return 描边色。
 */
@Composable
internal fun tagloomPanelBorderColor(active: Boolean = false): Color = if (active) {
    MaterialTheme.colorScheme.primary.copy(alpha = 0.68f)
} else {
    MaterialTheme.colorScheme.outlineVariant
}

/**
 * 返回卡片内部、面板头部分区与分栏之间使用的极细分割线颜色。
 *
 * @return 细分割线颜色。
 */
@Composable
internal fun tagloomSubtleDividerColor(): Color {
    val dark = isTagloomDarkTheme()
    return MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.78f else 0.72f)
}

/**
 * 计算并平滑过渡交互元素的扁平状态底色（默认 → 悬停 → 按下 → 选中 → 危险悬停）。
 *
 * 仅改变背景与边框而不改变内边距，确保悬停、按下与选中态切换全程零布局抖动。
 *
 * @param hovered 当前是否处于鼠标悬停态。
 * @param pressed 当前是否处于按压态。
 * @param selected 当前是否处于选中/激活态。
 * @param destructive 是否为危险破坏性动作。
 * @param onChromeContainer 当前元素是否位于 `surfaceContainerLow` 这类次级底色容器内（如侧边栏或属性卡片）。
 * @param restingColor 非悬停、非选中时的静止底色。
 * @return 平滑动画化的背景色状态。
 */
@Composable
internal fun animateFlatInteractiveSurfaceColor(
    hovered: Boolean,
    pressed: Boolean = false,
    selected: Boolean = false,
    destructive: Boolean = false,
    onChromeContainer: Boolean = false,
    restingColor: Color = Color.Transparent,
): State<Color> {
    val dark = isTagloomDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val target = when {
        destructive && pressed -> scheme.error.copy(alpha = if (dark) 0.22f else 0.14f)
        destructive && hovered -> scheme.error.copy(alpha = if (dark) 0.15f else 0.09f)
        selected && pressed -> scheme.primaryContainer.copy(alpha = if (dark) 0.92f else 0.96f)
        selected && hovered -> scheme.primaryContainer.copy(alpha = if (dark) 0.86f else 0.92f)
        selected -> scheme.primaryContainer.copy(alpha = if (dark) 0.72f else 0.80f)
        pressed -> scheme.onSurface.copy(alpha = if (dark) 0.13f else 0.09f)
        hovered -> if (onChromeContainer) {
            scheme.onSurface.copy(alpha = if (dark) 0.08f else 0.055f)
        } else {
            scheme.surfaceContainerHigh.copy(alpha = if (dark) 0.68f else 0.62f)
        }
        else -> restingColor
    }
    return animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = TagloomSurfaceTokens.INTERACTION_ANIMATION_MS),
        label = "flatInteractiveSurfaceColor",
    )
}

/**
 * 为桌面端可点击交互区域统一附加手型悬停光标。
 *
 * @param enabled 控件当前是否可交互；禁用时不显示手型光标。
 * @return 附加光标提示后的修饰符。
 */
internal fun Modifier.tagloomHandPointer(enabled: Boolean = true): Modifier =
    if (enabled) pointerHoverIcon(PointerIcon.Hand) else this

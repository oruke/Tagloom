package com.oruke.tagloom.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.theme.LocalAppearanceSettings
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.editor_width_toggle_to_standard_tooltip
import tagloom.app.shared.generated.resources.editor_width_toggle_to_wide_tooltip
import tagloom.app.shared.generated.resources.workspace_divider_drag_tooltip

/**
 * 返回当前平台用于水平拖拽调整分栏宽度的鼠标指针样式（桌面端返回系统双向箭头，移动端安全回退默认）。
 *
 * @return 平台对应的 [PointerIcon]。
 */
internal expect fun horizontalResizePointerIcon(): PointerIcon

/**
 * 统一管理工作区三类可拖拽分栏的默认宽度、合法拖拽上下限与动态视口安全钳制计算。
 *
 * 保障无论用户怎么拖拽或缩小窗口，中间主编辑区/主对话区始终保留至少 [MIN_CENTER_STAGE_DP] 的舒适空间。
 */
internal object WorkspacePaneWidthCalculator {
    /** 中间主内容区最低保护宽度（dp）。 */
    const val MIN_CENTER_STAGE_DP: Float = 360f

    /** 左侧导航栏默认宽屏宽度（dp）。 */
    const val DEFAULT_SIDEBAR_WIDE_DP: Float = 236f

    /** 左侧导航栏默认中屏宽度（dp）。 */
    const val DEFAULT_SIDEBAR_MEDIUM_DP: Float = 224f

    /** 左侧导航栏最小宽度（dp）。 */
    const val MIN_SIDEBAR_DP: Float = 180f

    /** 左侧导航栏最大宽度（dp）。 */
    const val MAX_SIDEBAR_DP: Float = 420f

    /** 右侧 Agent 伴随栏默认宽屏宽度（dp）。 */
    const val DEFAULT_COMPANION_WIDE_DP: Float = 388f

    /** 右侧 Agent 伴随栏默认中屏宽度（dp）。 */
    const val DEFAULT_COMPANION_MEDIUM_DP: Float = 356f

    /** 右侧 Agent 伴随栏最小宽度（dp）。 */
    const val MIN_COMPANION_DP: Float = 300f

    /** 右侧 Agent 伴随栏最大宽度（dp）。 */
    const val MAX_COMPANION_DP: Float = 680f

    /** 全屏工作台右侧 Diff 面板默认宽屏宽度（dp）。 */
    const val DEFAULT_HUB_DIFF_WIDE_DP: Float = 460f

    /** 全屏工作台右侧 Diff 面板默认中屏宽度（dp）。 */
    const val DEFAULT_HUB_DIFF_MEDIUM_DP: Float = 400f

    /** 全屏工作台右侧 Diff 面板最小宽度（dp）。 */
    const val MIN_HUB_DIFF_DP: Float = 340f

    /** 全屏工作台右侧 Diff 面板最大宽度（dp）。 */
    const val MAX_HUB_DIFF_DP: Float = 760f

    /**
     * 计算左侧导航栏在当前视口下的安全生效宽度（dp）。
     *
     * @param savedWidthDp 本机保存的用户自定义宽度；为空时取自适应默认值。
     * @param totalWidthDp 当前窗口总可用宽度。
     * @param isWide 是否处于宽屏档位。
     * @param companionVisible 右侧伴随栏是否同时展开。
     * @param reservedCompanionDp 右侧伴随栏期望占用的宽度。
     * @return 经上下限与中间主区保护钳制后的安全宽度（dp）。
     */
    fun resolveSidebarWidth(
        savedWidthDp: Float?,
        totalWidthDp: Float,
        isWide: Boolean,
        companionVisible: Boolean,
        reservedCompanionDp: Float,
    ): Float {
        val defaultWidth = if (isWide) DEFAULT_SIDEBAR_WIDE_DP else DEFAULT_SIDEBAR_MEDIUM_DP
        val rightReserved = if (companionVisible) reservedCompanionDp else 0f
        val dynamicMax = (totalWidthDp - MIN_CENTER_STAGE_DP - rightReserved).coerceAtLeast(MIN_SIDEBAR_DP)
        val upper = minOf(MAX_SIDEBAR_DP, dynamicMax)
        return (savedWidthDp ?: defaultWidth).coerceIn(MIN_SIDEBAR_DP, upper)
    }

    /**
     * 计算右侧 Agent 伴随栏在当前视口下的安全生效宽度（dp）。
     *
     * @param savedWidthDp 本机保存的用户自定义宽度；为空时取自适应默认值。
     * @param totalWidthDp 当前窗口总可用宽度。
     * @param isWide 是否处于宽屏档位。
     * @param sidebarVisible 左侧导航栏是否同时展开。
     * @param resolvedSidebarDp 左侧导航栏当前实际宽度。
     * @return 经上下限与中间主区保护钳制后的安全宽度（dp）。
     */
    fun resolveCompanionWidth(
        savedWidthDp: Float?,
        totalWidthDp: Float,
        isWide: Boolean,
        sidebarVisible: Boolean,
        resolvedSidebarDp: Float,
    ): Float {
        val defaultWidth = if (isWide) DEFAULT_COMPANION_WIDE_DP else DEFAULT_COMPANION_MEDIUM_DP
        val leftReserved = if (sidebarVisible) resolvedSidebarDp else 0f
        val dynamicMax = (totalWidthDp - MIN_CENTER_STAGE_DP - leftReserved).coerceAtLeast(MIN_COMPANION_DP)
        val upper = minOf(MAX_COMPANION_DP, dynamicMax)
        return (savedWidthDp ?: defaultWidth).coerceIn(MIN_COMPANION_DP, upper)
    }

    /**
     * 计算全屏 Agent 工作台右侧 Diff 审阅面板在当前内容区宽度下的安全生效宽度（dp）。
     *
     * @param savedWidthDp 本机保存的用户自定义宽度；为空时取自适应默认值。
     * @param hubContentWidthDp 全屏工作台内容区总宽度（不含左侧导航栏）。
     * @param isWide 是否处于宽屏档位。
     * @return 经上下限与左侧对话流保护钳制后的安全宽度（dp）。
     */
    fun resolveHubDiffWidth(
        savedWidthDp: Float?,
        hubContentWidthDp: Float,
        isWide: Boolean,
    ): Float {
        val defaultWidth = if (isWide) DEFAULT_HUB_DIFF_WIDE_DP else DEFAULT_HUB_DIFF_MEDIUM_DP
        val dynamicMax = (hubContentWidthDp - MIN_CENTER_STAGE_DP).coerceAtLeast(MIN_HUB_DIFF_DP)
        val upper = minOf(MAX_HUB_DIFF_DP, dynamicMax)
        return (savedWidthDp ?: defaultWidth).coerceIn(MIN_HUB_DIFF_DP, upper)
    }
}

/**
 * 渲染支持鼠标拖拽调整相邻面板宽度与双击恢复默认宽度的极简分隔条。
 *
 * 视觉上保持 `1.dp` 纤细中性线，提供 `8.dp` 隐藏命中热区，悬停与拖动时高亮为 `2.dp` 主题色微光并切换水平调整光标。
 *
 * @param currentWidthDp 当前面板生效宽度（dp）。
 * @param minWidthDp 允许拖动的最小宽度（dp）。
 * @param maxWidthDp 允许拖动的最大宽度（dp）。
 * @param dragDirection 水平拖拽方向系数：左侧栏右边界传 `+1f`（右拖变宽），右侧栏左边界传 `-1f`（左拖变宽）。
 * @param testTag 自动化测试与语义定位标识。
 * @param onWidthPreview 拖拽进行中实时预览宽度回调（仅更新内存状态，零写盘）。
 * @param onWidthCommit 拖拽结束时持久化最终宽度的回调。
 * @param onResetDefault 双击分隔条恢复默认宽度的回调。
 * @param leadingSurfaceColor 左侧相邻面板背景色，用于消除 8dp 命中热区在交界处透底。
 * @param trailingSurfaceColor 右侧相邻面板背景色，使 1dp 细线精确压在双面板交界像素上。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun WorkspaceResizableDivider(
    currentWidthDp: Float,
    minWidthDp: Float,
    maxWidthDp: Float,
    dragDirection: Float,
    testTag: String,
    onWidthPreview: (Float) -> Unit,
    onWidthCommit: (Float) -> Unit,
    onResetDefault: () -> Unit,
    leadingSurfaceColor: Color = Color.Transparent,
    trailingSurfaceColor: Color = Color.Transparent,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }

    val latestWidth by rememberUpdatedState(currentWidthDp)
    val latestMin by rememberUpdatedState(minWidthDp)
    val latestMax by rememberUpdatedState(maxWidthDp)
    val latestPreview by rememberUpdatedState(onWidthPreview)
    val latestCommit by rememberUpdatedState(onWidthCommit)
    val latestReset by rememberUpdatedState(onResetDefault)

    val active = hovered || dragging
    val lineColor = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = if (dragging) 0.85f else 0.55f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val lineWidth: Dp = if (active) 2.dp else 1.dp
    val dragDescription = stringResource(Res.string.workspace_divider_drag_tooltip)

    // 分隔条占满整列高度，左右各半填充相邻面板色使 1dp 细线严格落在像素交界处，同时保持 8dp 隐藏拖拽热区。
    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(8.dp)
            .drawBehind {
                val half = size.width / 2f
                if (leadingSurfaceColor != Color.Transparent) {
                    drawRect(leadingSurfaceColor, topLeft = Offset.Zero, size = Size(half, size.height))
                }
                if (trailingSurfaceColor != Color.Transparent) {
                    drawRect(trailingSurfaceColor, topLeft = Offset(half, 0f), size = Size(size.width - half, size.height))
                }
            }
            .semantics { contentDescription = dragDescription }
            .hoverable(interactionSource)
            .pointerHoverIcon(horizontalResizePointerIcon())
            .pointerInput(dragDirection) {
                detectTapGestures(
                    onDoubleTap = { latestReset() },
                )
            }
            .pointerInput(dragDirection) {
                var workingWidth = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        workingWidth = latestWidth
                    },
                    onDragEnd = {
                        dragging = false
                        val finalClamped = workingWidth.coerceIn(latestMin, latestMax.coerceAtLeast(latestMin))
                        latestCommit(finalClamped)
                    },
                    onDragCancel = {
                        dragging = false
                        val finalClamped = workingWidth.coerceIn(latestMin, latestMax.coerceAtLeast(latestMin))
                        latestCommit(finalClamped)
                    },
                    onHorizontalDrag = { change, dragAmountPx ->
                        change.consume()
                        val deltaDp = with(density) { dragAmountPx.toDp().value } * dragDirection
                        val upper = latestMax.coerceAtLeast(latestMin)
                        workingWidth = (workingWidth + deltaDp).coerceIn(latestMin, upper)
                        latestPreview(workingWidth)
                    },
                )
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(lineWidth)
                .background(lineColor),
        )
    }
}

/**
 * 渲染编辑区置顶顶栏中的「标准宽 / 宽幅」纯矢量图标切换按钮，并附带下方悬停提示。
 *
 * 状态通过 [LocalAppearanceSettings] 实时同步并持久化到本机设备外观偏好，与设置页完全一致。
 *
 * @param modifier 外部修饰符。
 */
@Composable
internal fun EditorWidthToggleButton(
    modifier: Modifier = Modifier,
) {
    val appearance = LocalAppearanceSettings.current
    val scope = rememberCoroutineScope()
    val fullWidth = appearance.preferences.editorFullWidth
    val tooltip = stringResource(
        if (fullWidth) Res.string.editor_width_toggle_to_standard_tooltip
        else Res.string.editor_width_toggle_to_wide_tooltip,
    )
    EditorTopBarIconButton(
        tooltip = tooltip,
        contentDescription = tooltip,
        active = fullWidth,
        onClick = { scope.launch { appearance.setEditorFullWidth(!fullWidth) } },
        modifier = modifier.testTag("editor-width-toggle"),
    ) { tint ->
        EditorWidthGlyph(
            fullWidth = fullWidth,
            color = tint,
        )
    }
}

/**
 * 绘制不依赖系统字体的清晰水平矢量宽幅图标（标准态为向外展开双箭头，宽幅态为带两侧标尺的宽幅双箭头）。
 *
 * @param fullWidth 当前是否处于宽幅铺满模式。
 * @param color 线条颜色。
 */
@Composable
private fun EditorWidthGlyph(
    fullWidth: Boolean,
    color: Color,
) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.45.dp.toPx()
        val cy = size.height / 2f
        val leftX = 1.4.dp.toPx()
        val rightX = size.width - 1.4.dp.toPx()
        val arrowLen = 3.0.dp.toPx()

        if (fullWidth) {
            // 宽幅态：左右边界竖线 + 内部水平双箭头
            drawLine(color, Offset(leftX, 3.0.dp.toPx()), Offset(leftX, size.height - 3.0.dp.toPx()), stroke, StrokeCap.Round)
            drawLine(color, Offset(rightX, 3.0.dp.toPx()), Offset(rightX, size.height - 3.0.dp.toPx()), stroke, StrokeCap.Round)
            val innerL = leftX + 2.8.dp.toPx()
            val innerR = rightX - 2.8.dp.toPx()
            drawLine(color, Offset(innerL, cy), Offset(innerR, cy), stroke, StrokeCap.Round)
            drawLine(color, Offset(innerL, cy), Offset(innerL + 2.3.dp.toPx(), cy - 2.3.dp.toPx()), stroke, StrokeCap.Round)
            drawLine(color, Offset(innerL, cy), Offset(innerL + 2.3.dp.toPx(), cy + 2.3.dp.toPx()), stroke, StrokeCap.Round)
            drawLine(color, Offset(innerR, cy), Offset(innerR - 2.3.dp.toPx(), cy - 2.3.dp.toPx()), stroke, StrokeCap.Round)
            drawLine(color, Offset(innerR, cy), Offset(innerR - 2.3.dp.toPx(), cy + 2.3.dp.toPx()), stroke, StrokeCap.Round)
        } else {
            // 标准态：横向展开双箭头
            drawLine(color, Offset(leftX, cy), Offset(rightX, cy), stroke, StrokeCap.Round)
            drawLine(color, Offset(leftX, cy), Offset(leftX + arrowLen, cy - arrowLen), stroke, StrokeCap.Round)
            drawLine(color, Offset(leftX, cy), Offset(leftX + arrowLen, cy + arrowLen), stroke, StrokeCap.Round)
            drawLine(color, Offset(rightX, cy), Offset(rightX - arrowLen, cy - arrowLen), stroke, StrokeCap.Round)
            drawLine(color, Offset(rightX, cy), Offset(rightX - arrowLen, cy + arrowLen), stroke, StrokeCap.Round)
        }
    }
}
